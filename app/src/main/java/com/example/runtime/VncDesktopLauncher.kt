package com.example.runtime

import android.content.Context
import android.os.Build
import com.example.data.EnvironmentRepository
import com.example.logging.AppLogger
import com.example.model.DesktopOption
import com.example.model.DesktopResolutionPreset
import com.example.model.EnvironmentSettings
import com.example.model.LinuxEnvironment
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed interface DesktopLaunchResult {
  data class Ready(
    val novncUrl: String,
    val vncPort: Int,
    val novncPort: Int,
    val geometry: String,
    val desktopName: String,
  ) : DesktopLaunchResult

  data class PackagesMissing(
    val desktopName: String,
    val packageManager: String,
    val estimatedDownloadMb: Int,
    val packageCommandPreview: String,
  ) : DesktopLaunchResult

  data class MissingBinaries(val status: ProotBinaryStatus.Missing) : DesktopLaunchResult

  data class NotReady(
    val environmentName: String,
    val installState: RootfsInstallState?,
  ) : DesktopLaunchResult

  data class Error(
    val message: String,
    val isNetworkDnsError: Boolean = false,
    val detailLog: String = "",
  ) : DesktopLaunchResult
}

private data class DesktopPackagePlan(
  val managerName: String,
  val previewCommand: String,
  val script: String,
)

private data class DesktopInstallOutcome(
  val success: Boolean,
  val exitCode: Int,
  val isNetworkDnsError: Boolean,
  val errorMessage: String,
  val fullLog: String,
)

class VncDesktopLauncher(private val context: Context) {
  private val appContext = context.applicationContext
  private val envsRoot = File(appContext.filesDir, "envs")

  suspend fun launchDesktop(
    environmentId: String,
    confirmInstall: Boolean = false,
    forceReinstall: Boolean = false,
    onProgress: (String) -> Unit = {},
    onLogLine: (String) -> Unit = {},
  ): DesktopLaunchResult =
    withContext(Dispatchers.IO) {
      val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
      val repo = EnvironmentRepository.get()
      val env = repo.get(safeId) ?: return@withContext DesktopLaunchResult.Error("Environment not found")

      val binaryStatus = ProotBinaryResolver.resolve(appContext)
      if (binaryStatus is ProotBinaryStatus.Missing) {
        return@withContext DesktopLaunchResult.MissingBinaries(binaryStatus)
      }
      val ready = binaryStatus as ProotBinaryStatus.Ready

      val installer = RootfsInstaller.getInstance(appContext)
      val activeInstall = installer.installStates.value[safeId]
      if (!env.isReady || !installer.isEnvironmentReady(safeId)) {
        return@withContext DesktopLaunchResult.NotReady(env.name, activeInstall)
      }

      val runtimeManager = EnvironmentRuntimeManager.getInstance(appContext)
      val startResult = runtimeManager.ensureStartedForDesktop(safeId)
      if (startResult.isFailure) {
        return@withContext DesktopLaunchResult.Error(
          startResult.exceptionOrNull()?.message ?: "Failed to start container runtime"
        )
      }

      val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)
      val effectiveDesktop =
        if (env.desktop == DesktopOption.NONE) DesktopOption.XFCE else env.desktop
      val displayNum = ((safeId.hashCode() and 0x7FFFFFFF) % 40) + 1
      val vncPort = 5900 + displayNum
      val novncPort = 6080 + displayNum
      val geometry = resolveGeometry(settings.desktopResolution)
      val rootfs = repo.rootfsDir(safeId)
      val novncEntryFile = resolveNovncEntryFileName(rootfs)
      val novncUrl =
        "http://127.0.0.1:$novncPort/$novncEntryFile?autoconnect=true&resize=scale&host=127.0.0.1&port=$novncPort&path=websockify&encrypt=0"

      if (!forceReinstall && isLoopbackPortOpen(vncPort) && isLoopbackPortOpen(novncPort)) {
        runtimeManager.registerDesktopRunning(safeId)
        return@withContext DesktopLaunchResult.Ready(
          novncUrl = novncUrl,
          vncPort = vncPort,
          novncPort = novncPort,
          geometry = geometry,
          desktopName = effectiveDesktop.displayName,
        )
      }

      val plan = buildPackagePlan(rootfs, effectiveDesktop)

      if (forceReinstall || !areDesktopPackagesInstalled(rootfs, effectiveDesktop)) {
        if (!confirmInstall) {
          val preview =
            plan?.previewCommand
              ?: "Install ${effectiveDesktop.displayName}, TigerVNC, noVNC, and websockify"
          return@withContext DesktopLaunchResult.PackagesMissing(
            desktopName = effectiveDesktop.displayName,
            packageManager = plan?.managerName ?: "package manager",
            estimatedDownloadMb = effectiveDesktop.extraDownloadMb,
            packageCommandPreview = preview,
          )
        }

        if (plan == null) {
          return@withContext DesktopLaunchResult.Error(
            "Could not detect a supported package manager (apt-get, pacman, apk, dnf, zypper, xbps) inside ${env.name}."
          )
        }

        onProgress("Updating package index & installing ${effectiveDesktop.displayName}...")
        val installOutcome =
          installDesktopPackagesWithRetries(
            repo = repo,
            ready = ready,
            env = env,
            settings = settings,
            plan = plan,
            onProgress = onProgress,
            onLogLine = onLogLine,
          )
        if (!installOutcome.success) {
          return@withContext DesktopLaunchResult.Error(
            message = installOutcome.errorMessage,
            isNetworkDnsError = installOutcome.isNetworkDnsError,
            detailLog = installOutcome.fullLog,
          )
        }
      }

      if (!hasVncServerBinary(rootfs) || !hasNovncWebAssets(rootfs)) {
        val missingMsg =
          buildString {
            append("Required VNC components are still missing inside ${env.name}: ")
            val missing = ArrayList<String>()
            if (!hasVncServerBinary(rootfs)) missing.add("Xtigervnc/Xvnc")
            if (!hasNovncWebAssets(rootfs)) missing.add("noVNC web files")
            append(missing.joinToString(", "))
          }
        return@withContext DesktopLaunchResult.Error(message = missingMsg)
      }

      onProgress("Starting TigerVNC (:$displayNum on port $vncPort) & noVNC (port $novncPort)...")
      val spawnResult =
        startVncAndNovncProcesses(
          repo = repo,
          ready = ready,
          env = env,
          settings = settings,
          desktop = effectiveDesktop,
          displayNum = displayNum,
          vncPort = vncPort,
          novncPort = novncPort,
          geometry = geometry,
        )
      if (spawnResult.errorMessage != null) {
        return@withContext DesktopLaunchResult.Error(
          message = spawnResult.errorMessage,
          detailLog = collectVncLogs(repo.rootfsDir(safeId).parentFile?.let { File(it, "tmp") }, displayNum),
        )
      }

      val tmpDir = repo.rootfsDir(safeId).parentFile?.let { File(it, "tmp") }
      var vncOpen = false
      var novncOpen = false
      repeat(30) { step ->
        vncOpen = isLoopbackPortOpen(vncPort)
        novncOpen = isLoopbackPortOpen(novncPort)
        if (vncOpen && novncOpen) {
          return@repeat
        }
        val alive = spawnResult.process?.isProcessAlive() ?: true
        if (!alive && step >= 2) {
          return@repeat
        }
        delay(500L)
      }

      if (vncOpen && novncOpen) {
        // Re-verify after xstartup has a moment to connect to Xvnc so transient startup crashes are caught.
        delay(650L)
        vncOpen = isLoopbackPortOpen(vncPort)
        novncOpen = isLoopbackPortOpen(novncPort)
      }

      if (!vncOpen || !novncOpen || spawnResult.process?.isProcessAlive() == false) {
        val exitInfo =
          spawnResult.process?.let { proc ->
            if (!proc.isProcessAlive()) " (process exited with code ${runCatching { proc.exitValue() }.getOrDefault(-1)})"
            else " (timed out or port closed)"
          }.orEmpty()
        val combinedLogs = collectVncLogs(tmpDir, displayNum)
        stopDesktop(safeId)
        val diagSummary =
          "VNC/noVNC failed to stay active on 127.0.0.1:$vncPort (open=$vncOpen) / 127.0.0.1:$novncPort (open=$novncOpen)$exitInfo."
        AppLogger.error("Desktop", "$diagSummary\n$combinedLogs")
        return@withContext DesktopLaunchResult.Error(
          message = diagSummary,
          detailLog = combinedLogs,
        )
      }

      runtimeManager.registerDesktopRunning(safeId)
      AppLogger.info(
        "Desktop",
        "${effectiveDesktop.displayName}/noVNC active for $safeId at 127.0.0.1:$novncPort (VNC :$vncPort, $geometry)",
      )
      DesktopLaunchResult.Ready(
        novncUrl = novncUrl,
        vncPort = vncPort,
        novncPort = novncPort,
        geometry = geometry,
        desktopName = effectiveDesktop.displayName,
      )
    }

  suspend fun readLiveDiagnostics(environmentId: String): String =
    withContext(Dispatchers.IO) {
      val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(environmentId) }.getOrNull()
        ?: return@withContext "Invalid environment ID"
      val displayNum = ((safeId.hashCode() and 0x7FFFFFFF) % 40) + 1
      val vncPort = 5900 + displayNum
      val novncPort = 6080 + displayNum
      val vncOpen = isLoopbackPortOpen(vncPort)
      val novncOpen = isLoopbackPortOpen(novncPort)
      val tmpDir = File(envsRoot, "$safeId/tmp")
      val logs = collectVncLogs(tmpDir, displayNum)
      buildString {
        appendLine("Display :$displayNum | VNC 127.0.0.1:$vncPort open=$vncOpen | noVNC 127.0.0.1:$novncPort open=$novncOpen")
        appendLine()
        append(logs)
      }.trim()
    }

  fun stopDesktop(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    activeBridges.remove(safeId)?.stop()
    PidFileManager.stopPidFile(envsRoot, safeId, PidFileManager.PID_WEBSOCKIFY)
    PidFileManager.stopPidFile(envsRoot, safeId, PidFileManager.PID_VNC)
    AppLogger.info("Desktop", "Stopped VNC/noVNC processes for $safeId")
  }

  private fun hasVncServerBinary(rootfs: File): Boolean =
    listOf("usr/bin/Xtigervnc", "usr/bin/Xvnc", "usr/bin/vncserver").any {
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/$it")
    }

  private fun resolveNovncGuestDir(rootfs: File): String? =
    when {
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/webapps/novnc/vnc.html") ||
        ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/webapps/novnc/vnc_lite.html") ->
        "/usr/share/webapps/novnc"
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/novnc/vnc.html") ||
        ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/novnc/vnc_lite.html") ->
        "/usr/share/novnc"
      else -> null
    }

  private fun resolveNovncEntryFileName(rootfs: File): String =
    when {
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/webapps/novnc/vnc.html") ||
        ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/novnc/vnc.html") -> "vnc.html"
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/webapps/novnc/vnc_lite.html") ||
        ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/share/novnc/vnc_lite.html") -> "vnc_lite.html"
      else -> "vnc.html"
    }

  private fun hasNovncWebAssets(rootfs: File): Boolean = resolveNovncGuestDir(rootfs) != null

  private fun areDesktopPackagesInstalled(rootfs: File, desktop: DesktopOption): Boolean {
    val hasDe =
      when (desktop) {
        DesktopOption.LXDE ->
          listOf("usr/bin/startlxde", "usr/bin/lxsession", "usr/bin/openbox").any {
            ProotCommandBuilder.guestBinaryPresent(rootfs, "/$it")
          }
        DesktopOption.XFCE,
        DesktopOption.NONE ->
          listOf("usr/bin/xfce4-session", "usr/bin/startxfce4").any {
            ProotCommandBuilder.guestBinaryPresent(rootfs, "/$it")
          }
      }
    return hasVncServerBinary(rootfs) && hasDe && hasNovncWebAssets(rootfs)
  }

  private fun buildPackagePlan(rootfs: File, desktop: DesktopOption): DesktopPackagePlan? {
    val isLxde = desktop == DesktopOption.LXDE
    return when {
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/bin/apt-get") -> {
        val dePkgs = if (isLxde) "lxde-core lxterminal openbox" else "xfce4 xfce4-terminal"
        val cmd = "apt-get update && apt-get install -y --no-install-recommends $dePkgs dbus-x11 tigervnc-standalone-server novnc websockify"
        DesktopPackagePlan(
          managerName = "apt-get",
          previewCommand = cmd,
          script = "export DEBIAN_FRONTEND=noninteractive\n$cmd",
        )
      }
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/bin/pacman") -> {
        val dePkgs = if (isLxde) "lxde lxterminal" else "xfce4 xfce4-terminal"
        val cmd = "pacman -Sy --noconfirm $dePkgs tigervnc novnc python-websockify dbus"
        DesktopPackagePlan(managerName = "pacman", previewCommand = cmd, script = cmd)
      }
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/sbin/apk") ||
        ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/bin/apk") -> {
        val dePkgs = if (isLxde) "lxpanel pcmanfm openbox lxterminal" else "xfce4 xfce4-terminal"
        val cmd = "apk update && apk add --no-cache $dePkgs dbus dbus-x11 tigervnc novnc py3-websockify font-misc-misc font-cursor-misc"
        val script =
          """
          if [ -f /etc/apk/repositories ]; then
            sed -i '/community/s/^#//' /etc/apk/repositories 2>/dev/null || true
          fi
          apk update || exit $?
          apk add --no-cache $dePkgs dbus tigervnc novnc && \
            (apk add --no-cache py3-websockify || apk add --no-cache websockify) && \
            (apk add --no-cache dbus-x11 2>/dev/null || true) && \
            (apk add --no-cache font-misc-misc font-cursor-misc font-dejavu 2>/dev/null || true)
          """.trimIndent()
        DesktopPackagePlan(managerName = "apk", previewCommand = cmd, script = script)
      }
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/bin/dnf") -> {
        val dePkgs = if (isLxde) "lxde-common lxpanel lxsession lxterminal" else "xfce4-session xfce4-panel xfwm4 xfce4-terminal"
        val cmd = "dnf install -y $dePkgs tigervnc-server novnc python3-websockify dbus-x11"
        DesktopPackagePlan(managerName = "dnf", previewCommand = cmd, script = cmd)
      }
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/bin/zypper") -> {
        val dePkgs = if (isLxde) "lxde-common lxpanel lxsession lxterminal" else "xfce4-session xfce4-panel xfwm4 xfce4-terminal"
        val cmd = "zypper --non-interactive install $dePkgs tigervnc novnc python3-websockify dbus-1-x11"
        DesktopPackagePlan(managerName = "zypper", previewCommand = cmd, script = cmd)
      }
      ProotCommandBuilder.guestBinaryPresent(rootfs, "/usr/bin/xbps-install") -> {
        val dePkgs = if (isLxde) "lxde lxterminal" else "xfce4 xfce4-terminal"
        val cmd = "xbps-install -Syu && xbps-install -y $dePkgs tigervnc novnc websockify dbus"
        DesktopPackagePlan(managerName = "xbps", previewCommand = cmd, script = cmd)
      }
      else -> null
    }
  }

  private suspend fun installDesktopPackagesWithRetries(
    repo: EnvironmentRepository,
    ready: ProotBinaryStatus.Ready,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    plan: DesktopPackagePlan,
    onProgress: (String) -> Unit,
    onLogLine: (String) -> Unit,
  ): DesktopInstallOutcome {
    val rootfs = repo.rootfsDir(env.id)
    val logBuffer = StringBuilder()
    var lastExitCode = -1
    var lastErrorMsg = "Desktop package installation failed"
    val maxAttempts = 3

    for (attempt in 1..maxAttempts) {
      val banner = "=== [${plan.managerName}] Attempt $attempt/$maxAttempts ==="
      onLogLine(banner)
      onProgress("${plan.managerName} (attempt $attempt/$maxAttempts)...")
      AppLogger.info("Desktop", banner)
      logBuffer.appendLine(banner)

      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = ready,
          env = env,
          settings = settings,
          preferredShell = "/bin/sh",
          guestCommand = ProotCommandBuilder.buildShellScriptCommand(rootfs, plan.script),
          cacheDir = appContext.cacheDir,
        )
      ProotCommandBuilder.logPreLaunchDiagnostics("DesktopInstall", spec, ready)
      ResilientHttp.logRuntimeDnsCheck(Sanitizer.sanitizeDnsServers(settings.dnsServers))

      val pb = ProcessBuilder(spec.argv)
      pb.directory(spec.workingDir)
      pb.redirectErrorStream(true)
      pb.environment().putAll(spec.envMap)

      try {
        val proc = pb.start()
        proc.inputStream.bufferedReader().useLines { lines ->
          lines.forEach { rawLine ->
            logBuffer.appendLine(rawLine)
            onLogLine(rawLine)
            AppLogger.info("DesktopPkg", rawLine)
            val trimmed = rawLine.trim()
            if (trimmed.isNotEmpty()) {
              onProgress(trimmed.take(72))
            }
          }
        }
        val finished =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            proc.waitFor(10, TimeUnit.MINUTES)
          } else {
            runCatching {
              proc.waitFor()
              true
            }.getOrDefault(false)
          }
        lastExitCode = if (finished) proc.exitValue() else -1
        AppLogger.info("Desktop", "${plan.managerName} attempt $attempt/$maxAttempts finished with exitCode=$lastExitCode")
        if (finished && lastExitCode == 0) {
          return DesktopInstallOutcome(
            success = true,
            exitCode = 0,
            isNetworkDnsError = false,
            errorMessage = "",
            fullLog = logBuffer.toString(),
          )
        }
        if (!finished) {
          proc.destroyProcessForcibly()
          lastErrorMsg = "Timed out waiting for ${plan.managerName} (attempt $attempt/$maxAttempts)"
        } else {
          lastErrorMsg = "${plan.managerName} exited with code $lastExitCode (attempt $attempt/$maxAttempts)"
        }
      } catch (e: Exception) {
        lastExitCode = -1
        lastErrorMsg = "Failed starting ${plan.managerName}: ${e.message}"
        onLogLine("ERROR: $lastErrorMsg")
        logBuffer.appendLine("ERROR: $lastErrorMsg")
        AppLogger.error("Desktop", lastErrorMsg, e)
      }

      if (attempt < maxAttempts) {
        onLogLine("Retrying in 2 seconds...")
        delay(2000L)
      }
    }

    val fullText = logBuffer.toString()
    val looksLikeDnsOrNetwork =
      lastExitCode == 4 ||
        fullText.contains("DNS", ignoreCase = true) ||
        fullText.contains("temporary error", ignoreCase = true) ||
        fullText.contains("network", ignoreCase = true) ||
        fullText.contains("could not resolve", ignoreCase = true)

    val finalMessage =
      if (lastExitCode == 4) {
        "Network/DNS problem during ${plan.managerName} package install (exit=4). Tap Retry or run Network Test in Settings."
      } else if (looksLikeDnsOrNetwork) {
        "Network/DNS problem during ${plan.managerName} package install (exit=$lastExitCode). Tap Retry or check connectivity."
      } else {
        "Desktop package installation failed after $maxAttempts attempts (exit=$lastExitCode)."
      }

    return DesktopInstallOutcome(
      success = false,
      exitCode = lastExitCode,
      isNetworkDnsError = looksLikeDnsOrNetwork || lastExitCode == 4,
      errorMessage = finalMessage,
      fullLog = fullText.takeLast(6000),
    )
  }

  private data class VncSpawnOutcome(
    val process: Process? = null,
    val errorMessage: String? = null,
  )

  private fun startVncAndNovncProcesses(
    repo: EnvironmentRepository,
    ready: ProotBinaryStatus.Ready,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    desktop: DesktopOption,
    displayNum: Int,
    vncPort: Int,
    novncPort: Int,
    geometry: String,
  ): VncSpawnOutcome {
    stopDesktop(env.id)

    val rootfs = repo.rootfsDir(env.id)
    val envBase = rootfs.parentFile ?: return VncSpawnOutcome(errorMessage = "Missing environment directory")
    val tmpDir = File(envBase, "tmp").apply { mkdirs() }
    val prootStdoutLog = File(tmpDir, "proot_vnc_${displayNum}.log")
    runCatching { prootStdoutLog.delete() }

    val deStartCmd =
      when (desktop) {
        DesktopOption.LXDE -> "if command -v startlxde >/dev/null 2>&1; then exec startlxde; else openbox-session & exec lxpanel; fi"
        DesktopOption.XFCE,
        DesktopOption.NONE -> "exec startxfce4"
      }

    val launchScript =
      """
      mkdir -p "${'$'}HOME/.vnc" /tmp/.X11-unix /tmp/runtime-root
      chmod 1777 /tmp/.X11-unix 2>/dev/null || true
      chmod 700 /tmp/runtime-root 2>/dev/null || true
      export XDG_RUNTIME_DIR=/tmp/runtime-root
      command -v dbus-uuidgen >/dev/null 2>&1 && dbus-uuidgen --ensure 2>/dev/null || true
      rm -f "/tmp/.X${displayNum}-lock" "/tmp/.X11-unix/X${displayNum}"
      cat > "${'$'}HOME/.vnc/xstartup" << 'EOF'
#!/bin/sh
unset SESSION_MANAGER
unset DBUS_SESSION_BUS_ADDRESS
export XDG_RUNTIME_DIR=/tmp/runtime-root
if command -v dbus-launch >/dev/null 2>&1; then
  eval $(dbus-launch --sh-syntax 2>/dev/null)
fi
$deStartCmd
EOF
      chmod +x "${'$'}HOME/.vnc/xstartup"
      XVNC_BIN=$(command -v Xtigervnc || command -v Xvnc || true)
      if [ -z "${'$'}XVNC_BIN" ]; then
        echo "ERROR: Xtigervnc / Xvnc binary not found in PATH" > /tmp/xvnc_${displayNum}.log
        exit 127
      fi
      "${'$'}XVNC_BIN" :$displayNum -rfbport $vncPort -interface 127.0.0.1 -SecurityTypes None -AlwaysShared -geometry $geometry -depth 24 >/tmp/xvnc_${displayNum}.log 2>&1 &
      XVNC_PID=${'$'}!
      echo "${'$'}XVNC_PID" > /run/yas-pids/${PidFileManager.PID_VNC}
      sleep 1
      if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        rm -f "/tmp/.X${displayNum}-lock" "/tmp/.X11-unix/X${displayNum}"
        "${'$'}XVNC_BIN" :$displayNum -rfbport $vncPort -localhost -SecurityTypes None -AlwaysShared -geometry $geometry -depth 24 >>/tmp/xvnc_${displayNum}.log 2>&1 &
        XVNC_PID=${'$'}!
        echo "${'$'}XVNC_PID" > /run/yas-pids/${PidFileManager.PID_VNC}
        sleep 1
      fi
      if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        rm -f "/tmp/.X${displayNum}-lock" "/tmp/.X11-unix/X${displayNum}"
        "${'$'}XVNC_BIN" :$displayNum -rfbport $vncPort -localhost -SecurityTypes None -fp built-ins -geometry $geometry -depth 24 >>/tmp/xvnc_${displayNum}.log 2>&1 &
        XVNC_PID=${'$'}!
        echo "${'$'}XVNC_PID" > /run/yas-pids/${PidFileManager.PID_VNC}
        sleep 1
      fi
      if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        rm -f "/tmp/.X${displayNum}-lock" "/tmp/.X11-unix/X${displayNum}"
        "${'$'}XVNC_BIN" :$displayNum -rfbport $vncPort -localhost -geometry $geometry -depth 24 >>/tmp/xvnc_${displayNum}.log 2>&1 &
        XVNC_PID=${'$'}!
        echo "${'$'}XVNC_PID" > /run/yas-pids/${PidFileManager.PID_VNC}
        sleep 1
      fi
      if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        echo "ERROR: Xvnc failed to stay running" >> /tmp/xvnc_${displayNum}.log
        exit 1
      fi
      DISPLAY=:$displayNum "${'$'}HOME/.vnc/xstartup" >/tmp/de_${displayNum}.log 2>&1 &
      wait "${'$'}XVNC_PID"
      """.trimIndent()

    return try {
      val novncGuestDir =
        resolveNovncGuestDir(rootfs)
          ?: return VncSpawnOutcome(errorMessage = "noVNC web directory not found in rootfs")
      val bridge =
        LocalNovncBridge(
          rootfsDir = rootfs,
          novncGuestDir = novncGuestDir,
          listenPort = novncPort,
          targetVncPort = vncPort,
        )
      bridge.start()
      activeBridges[env.id] = bridge

      val wrappedScript =
        "echo \$\$ > /run/yas-pids/${PidFileManager.PID_WEBSOCKIFY}; $launchScript"
      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = ready,
          env = env,
          settings = settings,
          preferredShell = "/bin/sh",
          guestCommand = ProotCommandBuilder.buildShellScriptCommand(rootfs, wrappedScript),
          displayPort = displayNum,
          cacheDir = appContext.cacheDir,
        )
      ProotCommandBuilder.logPreLaunchDiagnostics("Desktop", spec, ready)
      ResilientHttp.logRuntimeDnsCheck(Sanitizer.sanitizeDnsServers(settings.dnsServers))

      val pb = ProcessBuilder(spec.argv)
      pb.directory(spec.workingDir)
      pb.redirectErrorStream(true)
      pb.environment().putAll(spec.envMap)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        pb.redirectOutput(prootStdoutLog)
      }
      val process = pb.start()
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        Thread(
          {
            runCatching {
              process.inputStream.use { input ->
                prootStdoutLog.outputStream().use { output ->
                  input.copyTo(output)
                }
              }
            }
          },
          "vnc-proot-log-drain",
        ).apply {
          isDaemon = true
          start()
        }
      }
      VncSpawnOutcome(process = process)
    } catch (e: IOException) {
      activeBridges.remove(env.id)?.stop()
      VncSpawnOutcome(errorMessage = "Failed starting VNC/noVNC: ${e.message}")
    }
  }

  private fun Process.isProcessAlive(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      isAlive
    } else {
      runCatching {
        exitValue()
        false
      }.getOrDefault(true)
    }

  private fun Process.destroyProcessForcibly() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      destroyForcibly()
    } else {
      destroy()
    }
  }

  private fun collectVncLogs(tmpDir: File?, displayNum: Int): String {
    if (tmpDir == null) return "No temporary log directory available."
    val candidates =
      listOf(
        "proot_vnc_${displayNum}.log" to File(tmpDir, "proot_vnc_${displayNum}.log"),
        "xvnc_${displayNum}.log" to File(tmpDir, "xvnc_${displayNum}.log"),
        "websockify_${displayNum}.log" to File(tmpDir, "websockify_${displayNum}.log"),
        "de_${displayNum}.log" to File(tmpDir, "de_${displayNum}.log"),
      )
    val sb = StringBuilder()
    candidates.forEach { (label, file) ->
      if (file.exists() && file.length() > 0L) {
        val text = runCatching { file.readText().trim() }.getOrDefault("")
        if (text.isNotEmpty()) {
          sb.appendLine("--- /tmp/$label ---")
          sb.appendLine(text.takeLast(1200))
        }
      }
    }
    return sb.toString().trim().ifEmpty { "No output written to /tmp/xvnc_${displayNum}.log or /tmp/websockify_${displayNum}.log." }
  }

  private fun resolveGeometry(preset: DesktopResolutionPreset): String =
    when (preset) {
      DesktopResolutionPreset.RES_1280X720 -> "1280x720"
      DesktopResolutionPreset.RES_1600X900 -> "1600x900"
      DesktopResolutionPreset.RES_1920X1080 -> "1920x1080"
      DesktopResolutionPreset.AUTO -> "1280x720"
    }

  private fun isLoopbackPortOpen(port: Int): Boolean {
    return runCatching {
        Socket().use { socket ->
          socket.connect(InetSocketAddress("127.0.0.1", port), 350)
          true
        }
      }
      .getOrDefault(false)
  }

  companion object {
    private val activeBridges = ConcurrentHashMap<String, LocalNovncBridge>()
  }
}
