package com.example.runtime

import android.content.Context
import com.example.data.EnvironmentRepository
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.model.AutoOpenTarget
import com.example.model.EnvironmentSettings
import com.example.model.EnvironmentStatus
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class EnvironmentRuntimeSnapshot(
  val status: EnvironmentStatus = EnvironmentStatus.STOPPED,
  val startedAtMs: Long? = null,
  val uptimeLabel: String = "Stopped",
  val lastError: String? = null,
)

data class AutoOpenEvent(
  val environmentId: String,
  val target: AutoOpenTarget,
)

class EnvironmentRuntimeManager private constructor(context: Context) {
  private val appContext = context.applicationContext
  private val envsRoot = File(appContext.filesDir, "envs")
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val activeProcesses = ConcurrentHashMap<String, Process>()
  private val processWatchers = ConcurrentHashMap<String, Job>()
  private val activeTerminalClosers = ConcurrentHashMap<String, () -> Unit>()

  private val _runtimeStates = MutableStateFlow<Map<String, EnvironmentRuntimeSnapshot>>(emptyMap())
  val runtimeStates: StateFlow<Map<String, EnvironmentRuntimeSnapshot>> = _runtimeStates.asStateFlow()

  private val _autoOpenEvents = MutableSharedFlow<AutoOpenEvent>(extraBufferCapacity = 4)
  val autoOpenEvents: SharedFlow<AutoOpenEvent> = _autoOpenEvents.asSharedFlow()

  init {
    reconcileExistingPids()
    startUptimeTicker()
  }

  fun registerTerminalSession(environmentId: String, pid: Int, onKill: () -> Unit) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    if (pid > 0) {
      PidFileManager.writePid(envsRoot, safeId, PidFileManager.PID_TERMINAL, pid)
    }
    activeTerminalClosers[safeId] = onKill
    markRunningIfNeeded(safeId)
  }

  fun unregisterTerminalSession(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    activeTerminalClosers.remove(safeId)
    PidFileManager.pidFile(envsRoot, safeId, PidFileManager.PID_TERMINAL).delete()
    recheckEnvironmentRunningState(safeId)
  }

  fun registerDesktopRunning(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    markRunningIfNeeded(safeId)
  }

  fun clearError(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    _runtimeStates.update { map ->
      val prev = map[safeId] ?: return@update map
      map + (safeId to prev.copy(lastError = null))
    }
  }

  fun startEnvironment(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    scope.launch { startEnvironmentInternal(safeId, triggerAutoOpen = true) }
  }

  fun stopEnvironment(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    scope.launch { stopEnvironmentInternal(safeId) }
  }

  fun restartEnvironment(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    scope.launch {
      stopEnvironmentInternal(safeId)
      delay(250L)
      startEnvironmentInternal(safeId, triggerAutoOpen = false)
    }
  }

  fun deleteEnvironment(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    scope.launch {
      RootfsInstaller.getInstance(appContext).cancelInstall(safeId)
      stopEnvironmentInternal(safeId)
      EnvironmentRepository.get().delete(safeId)
      _runtimeStates.update { it - safeId }
    }
  }

  suspend fun ensureStartedForDesktop(environmentId: String): Result<ProotBinaryStatus.Ready> {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    val binaryStatus = ProotBinaryResolver.resolve(appContext)
    if (binaryStatus is ProotBinaryStatus.Missing) {
      val msg = binaryStatus.toErrorMessage()
      setError(safeId, msg)
      return Result.failure(IllegalStateException(msg))
    }
    val ready = binaryStatus as ProotBinaryStatus.Ready
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId) ?: return Result.failure(IllegalStateException("Environment $safeId not found"))
    if (!env.isReady || !RootfsInstaller.getInstance(appContext).isEnvironmentReady(safeId)) {
      val msg = "Environment \"${env.name}\" is not ready (${env.installStatus.label}). Finish rootfs installation first."
      setError(safeId, msg)
      return Result.failure(IllegalStateException(msg))
    }
    val current = _runtimeStates.value[safeId]
    if (current?.status != EnvironmentStatus.RUNNING) {
      val started = startEnvironmentInternal(safeId, triggerAutoOpen = false)
      if (!started) {
        val err = _runtimeStates.value[safeId]?.lastError ?: "Failed to start $safeId"
        return Result.failure(IllegalStateException(err))
      }
    }
    return Result.success(ready)
  }

  private suspend fun startEnvironmentInternal(safeId: String, triggerAutoOpen: Boolean): Boolean {
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId) ?: return false

    if (!env.isReady || !RootfsInstaller.getInstance(appContext).isEnvironmentReady(safeId)) {
      setError(safeId, "Rootfs state is ${env.installStatus.label} for \"${env.name}\". Wait until READY before launching.")
      return false
    }

    val binaryStatus = ProotBinaryResolver.resolve(appContext)
    if (binaryStatus is ProotBinaryStatus.Missing) {
      setError(safeId, binaryStatus.toErrorMessage())
      return false
    }
    val ready = binaryStatus as ProotBinaryStatus.Ready

    val currentPid = PidFileManager.readPid(envsRoot, safeId, PidFileManager.PID_RUNTIME)
    if (currentPid != null && PidFileManager.isPidAlive(currentPid)) {
      markRunningIfNeeded(safeId)
      return true
    }

    val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)
    val appSettings = SettingsRepository.getInstance(appContext).settingsFlow.first()

    return try {
      val startupTrimmed = settings.startupCommand.trim()
      val rootfsDir = repo.rootfsDir(safeId)
      val shell = ProotCommandBuilder.resolveContainerShell(rootfsDir, appSettings.defaultShell)

      val bootstrapScript = buildString {
        append("echo $$ > /run/yas-pids/")
        append(PidFileManager.PID_RUNTIME)
        append("; ")
        if (startupTrimmed.isNotEmpty()) {
          AppLogger.info(
            "Runtime",
            "Executing startup command for $safeId (length=${startupTrimmed.length})",
          )
          append(startupTrimmed)
          append("; ")
        }
        append("while true; do sleep 60; done")
      }

      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = ready,
          env = env,
          settings = settings,
          preferredShell = shell,
          guestCommand = ProotCommandBuilder.buildShellScriptCommand(rootfsDir, bootstrapScript),
          cacheDir = appContext.cacheDir,
        )
      ProotCommandBuilder.logPreLaunchDiagnostics("Runtime", spec, ready)
      scope.launch {
        ResilientHttp.logRuntimeDnsCheck(Sanitizer.sanitizeDnsServers(settings.dnsServers))
      }

      val pb = ProcessBuilder(spec.argv)
      pb.directory(spec.workingDir)
      pb.redirectErrorStream(true)
      pb.environment().putAll(spec.envMap)

      val process = pb.start()
      activeProcesses[safeId] = process
      val now = System.currentTimeMillis()
      _runtimeStates.update { map ->
        map +
          (safeId to
            EnvironmentRuntimeSnapshot(
              status = EnvironmentStatus.RUNNING,
              startedAtMs = now,
              uptimeLabel = "0s",
              lastError = null,
            ))
      }

      AppLogger.info(
        "Runtime",
        "Started runtime for $safeId (shell=$shell, rootChroot=${spec.usingRootChroot}, qemu=${spec.qemuBinaryUsed?.name ?: "none"})",
      )

      processWatchers[safeId]?.cancel()
      processWatchers[safeId] =
        scope.launch {
          val outputBuffer = StringBuilder()
          runCatching {
            process.inputStream.bufferedReader().useLines { lines ->
              lines.forEach { line ->
                if (outputBuffer.length < 2000) {
                  outputBuffer.appendLine(line)
                }
              }
            }
          }
          val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
          activeProcesses.remove(safeId)
          PidFileManager.pidFile(envsRoot, safeId, PidFileManager.PID_RUNTIME).delete()

          val stillHasOtherPids = hasActiveChildPids(safeId)
          if (!stillHasOtherPids) {
            val tail = outputBuffer.toString().trim().takeLast(320)
            val errorNote =
              if (exitCode != 0 && exitCode != 143 && exitCode != 137) {
                if (tail.isNotEmpty()) "PRoot exited ($exitCode): $tail" else "PRoot exited with code $exitCode"
              } else {
                null
              }
            _runtimeStates.update { map ->
              map +
                (safeId to
                  EnvironmentRuntimeSnapshot(
                    status = EnvironmentStatus.STOPPED,
                    startedAtMs = null,
                    uptimeLabel = "Stopped",
                    lastError = errorNote,
                  ))
            }
            AppLogger.info("Runtime", "PRoot runtime stopped for $safeId (exitCode=$exitCode, output=${tail.ifEmpty { "<empty>" }})")
          }
        }

      if (triggerAutoOpen && settings.autoOpenOnStart != AutoOpenTarget.NOTHING) {
        _autoOpenEvents.tryEmit(AutoOpenEvent(safeId, settings.autoOpenOnStart))
      }
      true
    } catch (t: Throwable) {
      AppLogger.error("Runtime", "Failed to start $safeId: ${t.message}", t)
      setError(safeId, t.message ?: "Failed to start PRoot runtime")
      false
    }
  }

  private fun stopEnvironmentInternal(safeId: String) {
    processWatchers.remove(safeId)?.cancel()
    activeTerminalClosers.remove(safeId)?.invoke()
    activeProcesses.remove(safeId)?.let { proc ->
      runCatching {
        proc.destroy()
      }
    }
    PidFileManager.stopAllForEnvironment(envsRoot, safeId)
    _runtimeStates.update { map ->
      map +
        (safeId to
          EnvironmentRuntimeSnapshot(
            status = EnvironmentStatus.STOPPED,
            startedAtMs = null,
            uptimeLabel = "Stopped",
            lastError = null,
          ))
    }
    AppLogger.info("Runtime", "Stopped environment $safeId via PID files")
  }

  private fun markRunningIfNeeded(safeId: String) {
    _runtimeStates.update { map ->
      val current = map[safeId]
      if (current?.status == EnvironmentStatus.RUNNING) {
        map
      } else {
        map +
          (safeId to
            EnvironmentRuntimeSnapshot(
              status = EnvironmentStatus.RUNNING,
              startedAtMs = System.currentTimeMillis(),
              uptimeLabel = "0s",
              lastError = null,
            ))
      }
    }
  }

  private fun recheckEnvironmentRunningState(safeId: String) {
    if (!hasActiveChildPids(safeId) && !activeProcesses.containsKey(safeId)) {
      _runtimeStates.update { map ->
        map +
          (safeId to
            EnvironmentRuntimeSnapshot(
              status = EnvironmentStatus.STOPPED,
              startedAtMs = null,
              uptimeLabel = "Stopped",
              lastError = map[safeId]?.lastError,
            ))
      }
    }
  }

  private fun hasActiveChildPids(safeId: String): Boolean {
    return listOf(
        PidFileManager.PID_RUNTIME,
        PidFileManager.PID_TERMINAL,
        PidFileManager.PID_VNC,
        PidFileManager.PID_WEBSOCKIFY,
      )
      .any { name ->
        val pid = PidFileManager.readPid(envsRoot, safeId, name)
        pid != null && PidFileManager.isPidAlive(pid)
      }
  }

  private fun reconcileExistingPids() {
    val dirs = envsRoot.listFiles { f -> f.isDirectory }.orEmpty()
    dirs.forEach { dir ->
      val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(dir.name) }.getOrNull() ?: return@forEach
      if (hasActiveChildPids(safeId)) {
        markRunningIfNeeded(safeId)
      }
    }
  }

  private fun startUptimeTicker() {
    scope.launch {
      while (isActive) {
        delay(1000L)
        val now = System.currentTimeMillis()
        _runtimeStates.update { current ->
          var changed = false
          val updated =
            current.mapValues { (_, snap) ->
              val started = snap.startedAtMs
              if (snap.status == EnvironmentStatus.RUNNING && started != null) {
                val formatted = formatUptime((now - started).coerceAtLeast(0L) / 1000L)
                if (formatted != snap.uptimeLabel) {
                  changed = true
                  snap.copy(uptimeLabel = formatted)
                } else {
                  snap
                }
              } else {
                snap
              }
            }
          if (changed) updated else current
        }
      }
    }
  }

  private fun setError(safeId: String, message: String) {
    _runtimeStates.update { map ->
      val existing = map[safeId] ?: EnvironmentRuntimeSnapshot()
      map + (safeId to existing.copy(status = EnvironmentStatus.STOPPED, startedAtMs = null, uptimeLabel = "Stopped", lastError = message))
    }
  }

  private fun formatUptime(seconds: Long): String {
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return when {
      hrs > 0 -> "${hrs}h ${mins}m ${secs}s"
      mins > 0 -> "${mins}m ${secs}s"
      else -> "${secs}s"
    }
  }

  companion object {
    @Volatile private var instance: EnvironmentRuntimeManager? = null

    fun getInstance(context: Context): EnvironmentRuntimeManager {
      return instance
        ?: synchronized(this) {
          instance
            ?: EnvironmentRuntimeManager(context.applicationContext).also { instance = it }
        }
    }
  }
}
