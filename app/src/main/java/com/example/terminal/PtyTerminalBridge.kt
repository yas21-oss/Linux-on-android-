package com.example.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.example.data.EnvironmentRepository
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.model.EnvironmentInstallStatus
import com.example.model.EnvironmentSettings
import com.example.runtime.EnvironmentRuntimeManager
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.ProotCommandBuilder
import com.example.runtime.ResilientHttp
import com.example.runtime.RootfsInstallState
import com.example.runtime.RootfsInstaller
import com.example.runtime.Sanitizer
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

sealed interface PtyConnectionState {
  data object Idle : PtyConnectionState

  data object Connecting : PtyConnectionState

  data class Active(
    val session: TerminalSession,
    val shellPath: String,
    val pid: Int,
  ) : PtyConnectionState

  data class MissingBinaries(val status: ProotBinaryStatus.Missing) : PtyConnectionState

  data class Installing(
    val environmentName: String,
    val installState: RootfsInstallState?,
    val installStatus: EnvironmentInstallStatus,
  ) : PtyConnectionState

  data class NotInstalled(val environmentName: String) : PtyConnectionState

  data class Exited(
    val exitCode: Int,
    val targetCommand: String = "/bin/sh",
  ) : PtyConnectionState

  data class Error(val message: String) : PtyConnectionState
}

class PtyTerminalBridge(context: Context) {
  private val appContext = context.applicationContext
  private val runtimeManager = EnvironmentRuntimeManager.getInstance(appContext)
  private val installer = RootfsInstaller.getInstance(appContext)

  private val _state = MutableStateFlow<PtyConnectionState>(PtyConnectionState.Idle)
  val state: StateFlow<PtyConnectionState> = _state.asStateFlow()

  private val _title = MutableStateFlow("")
  val title: StateFlow<String> = _title.asStateFlow()

  @Volatile var ctrlArmed: Boolean = false
  @Volatile var altArmed: Boolean = false

  private var boundEnvId: String? = null
  private var lastTargetCommand: String = "/bin/sh"
  private var activeSession: TerminalSession? = null
  private var attachedTerminalView: TerminalView? = null
  private var onClearModifiers: (() -> Unit)? = null
  private var onFontScaleRequested: ((Float) -> Float)? = null

  fun setUiHooks(
    clearModifiers: () -> Unit,
    onScaleRequested: (Float) -> Float,
  ) {
    onClearModifiers = clearModifiers
    onFontScaleRequested = onScaleRequested
  }

  fun attachView(view: TerminalView?) {
    attachedTerminalView = view
    val session = activeSession
    if (view != null && session != null) {
      view.attachSession(session)
      view.onScreenUpdated()
    }
  }

  suspend fun connect(environmentId: String) {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(environmentId) }.getOrNull()
    if (safeId == null) {
      _state.value = PtyConnectionState.Error("Invalid environment identifier")
      return
    }

    if (boundEnvId == safeId && activeSession?.isRunning == true) {
      return
    }

    disconnect()
    boundEnvId = safeId
    _state.value = PtyConnectionState.Connecting

    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId)
    if (env == null) {
      _state.value = PtyConnectionState.Error("Environment not found")
      return
    }

    val binaryStatus = ProotBinaryResolver.resolve(appContext)
    if (binaryStatus is ProotBinaryStatus.Missing) {
      _state.value = PtyConnectionState.MissingBinaries(binaryStatus)
      return
    }
    val ready = binaryStatus as ProotBinaryStatus.Ready

    val liveInstall = installer.installStates.value[safeId]
    if (liveInstall != null && liveInstall.isActive) {
      _state.value = PtyConnectionState.Installing(env.name, liveInstall, liveInstall.toInstallStatus())
      return
    }

    if (!env.isReady) {
      if (env.installStatus == EnvironmentInstallStatus.DOWNLOADING ||
        env.installStatus == EnvironmentInstallStatus.VERIFYING ||
        env.installStatus == EnvironmentInstallStatus.EXTRACTING ||
        env.installStatus == EnvironmentInstallStatus.CONFIGURING
      ) {
        _state.value = PtyConnectionState.Installing(env.name, liveInstall, env.installStatus)
      } else {
        _state.value = PtyConnectionState.NotInstalled(env.name)
      }
      return
    }

    val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)
    val appSettings = SettingsRepository.getInstance(appContext).settingsFlow.first()

    val spec =
      try {
        withContext(Dispatchers.IO) {
          ProotCommandBuilder.buildSpec(
            repo = repo,
            binaryStatus = ready,
            env = env,
            settings = settings,
            preferredShell = appSettings.defaultShell,
            cacheDir = appContext.cacheDir,
          ).also { built ->
            ProotCommandBuilder.logPreLaunchDiagnostics("TerminalPTY", built, ready)
            ResilientHttp.logRuntimeDnsCheck(Sanitizer.sanitizeDnsServers(settings.dnsServers))
          }
        }
      } catch (t: Throwable) {
        AppLogger.error("TerminalPTY", "Failed preparing proot spec for $safeId: ${t.message}", t)
        _state.value = PtyConnectionState.Error(t.message ?: "Unable to prepare PRoot command")
        return
      }
    lastTargetCommand = spec.resolvedShell

    // Verify Termux native PTY library can be loaded before creating TerminalSession.
    val jniLoad = runCatching { System.loadLibrary("termux") }
    if (jniLoad.isFailure) {
      val msg =
        "Termux PTY native library (libtermux.so) is unavailable for this device ABI: " +
          "${jniLoad.exceptionOrNull()?.message ?: "UnsatisfiedLinkError"}"
      AppLogger.error("TerminalPTY", msg, jniLoad.exceptionOrNull())
      _state.value = PtyConnectionState.Error(msg)
      return
    }

    try {
      val sessionClient = buildSessionClient(safeId, spec.resolvedShell)
      val session =
        TerminalSession(
          spec.executable,
          spec.workingDir.absolutePath,
          spec.argv.toTypedArray(),
          spec.envArray(),
          TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS,
          sessionClient,
        )
      session.initializeEmulator(80, 24)
      activeSession = session
      val pid = runCatching { session.pid }.getOrDefault(-1)
      runtimeManager.registerTerminalSession(safeId, pid) {
        runCatching { session.finishIfRunning() }
      }
      _state.value = PtyConnectionState.Active(session, spec.resolvedShell, pid)
      attachedTerminalView?.let { tv ->
        tv.attachSession(session)
        tv.onScreenUpdated()
      }
      AppLogger.info(
        "TerminalPTY",
        "Connected real PTY for $safeId (shell=${spec.resolvedShell}, pid=$pid, qemu=${spec.qemuBinaryUsed?.name ?: "none"}, root=${spec.usingRootChroot})",
      )
    } catch (t: Throwable) {
      val msg = "Failed starting Termux PTY session: ${t.message ?: t::class.java.simpleName}"
      AppLogger.error("TerminalPTY", msg, t)
      _state.value = PtyConnectionState.Error(msg)
    }
  }

  fun writeLine(commandText: String) {
    val session = activeSession ?: return
    AppLogger.info("TerminalPTY", "Submitted command line to PTY (length=${commandText.length})")
    val payload = "$commandText\r"
    val bytes = payload.toByteArray(Charsets.UTF_8)
    session.write(bytes, 0, bytes.size)
  }

  fun writeControlBytes(bytes: ByteArray) {
    val session = activeSession ?: return
    session.write(bytes, 0, bytes.size)
  }

  fun sendExtraKey(keyLabel: String) {
    val session = activeSession ?: return
    when (keyLabel) {
      "ESC" -> writeControlBytes(byteArrayOf(0x1B))
      "TAB" -> writeControlBytes(byteArrayOf('\t'.code.toByte()))
      "↑" -> writeControlBytes("\u001B[A".toByteArray())
      "↓" -> writeControlBytes("\u001B[B".toByteArray())
      "→" -> writeControlBytes("\u001B[C".toByteArray())
      "←" -> writeControlBytes("\u001B[D".toByteArray())
      "CTRL+C" -> writeControlBytes(byteArrayOf(0x03))
      else -> {
        if (keyLabel.length == 1) {
          val ch = keyLabel[0]
          val out =
            if (ctrlArmed && ch.uppercaseChar() in 'A'..'Z') {
              byteArrayOf((ch.uppercaseChar().code - 'A'.code + 1).toByte())
            } else if (altArmed) {
              byteArrayOf(0x1B, ch.code.toByte())
            } else {
              keyLabel.toByteArray(Charsets.UTF_8)
            }
          session.write(out, 0, out.size)
          if (ctrlArmed || altArmed) {
            ctrlArmed = false
            altArmed = false
            onClearModifiers?.invoke()
          }
        }
      }
    }
    attachedTerminalView?.onScreenUpdated()
  }

  fun clearScrollback() {
    val session = activeSession ?: return
    runCatching {
      val clearBytes = "\u001B[3J\u001B[2J\u001B[H".toByteArray(Charsets.UTF_8)
      session.emulator?.append(clearBytes, clearBytes.size)
      writeControlBytes("\u000C".toByteArray())
    }
    attachedTerminalView?.onScreenUpdated()
  }

  fun pasteFromClipboard(): Boolean {
    val session = activeSession ?: return false
    val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    val clip: ClipData = clipboard.primaryClip ?: return false
    if (clip.itemCount <= 0) return false
    val text = clip.getItemAt(0).coerceToText(appContext)?.toString() ?: return false
    if (text.isEmpty()) return false
    val bytes = text.toByteArray(Charsets.UTF_8)
    session.write(bytes, 0, bytes.size)
    AppLogger.info("TerminalPTY", "Pasted clipboard text to PTY (length=${text.length})")
    return true
  }

  fun disconnect() {
    val envId = boundEnvId
    val session = activeSession
    activeSession = null
    boundEnvId = null
    if (session != null) {
      runCatching { session.finishIfRunning() }
    }
    if (envId != null) {
      runtimeManager.unregisterTerminalSession(envId)
    }
    _state.value = PtyConnectionState.Idle
  }

  fun createViewClient(): TerminalViewClient =
    object : TerminalViewClient {
      override fun onScale(scale: Float): Float = onFontScaleRequested?.invoke(scale) ?: 1.0f

      override fun onSingleTapUp(e: MotionEvent) {
        val view = attachedTerminalView ?: return
        view.requestFocus()
        val imm = appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
      }

      override fun shouldBackButtonBeMappedToEscape(): Boolean = false

      override fun shouldEnforceCharBasedInput(): Boolean = true

      override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

      override fun isTerminalViewSelected(): Boolean = true

      override fun copyModeChanged(copyMode: Boolean) {}

      override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENTER && !e.isShiftPressed) {
          return false
        }
        return false
      }

      override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

      override fun onLongPress(event: MotionEvent): Boolean = false

      override fun readControlKey(): Boolean = ctrlArmed

      override fun readAltKey(): Boolean = altArmed

      override fun readShiftKey(): Boolean = false

      override fun readFnKey(): Boolean = false

      override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean {
        if (altArmed && codePoint > 0 && codePoint < 128) {
          session.write(byteArrayOf(0x1B, codePoint.toByte()), 0, 2)
          altArmed = false
          onClearModifiers?.invoke()
          return true
        }
        if (ctrlArmed) {
          ctrlArmed = false
          onClearModifiers?.invoke()
        }
        return false
      }

      override fun onEmulatorSet() {
        attachedTerminalView?.onScreenUpdated()
      }

      override fun logError(tag: String?, message: String?) {
        AppLogger.error(tag ?: "TermuxView", message.orEmpty())
      }

      override fun logWarn(tag: String?, message: String?) {
        AppLogger.warn(tag ?: "TermuxView", message.orEmpty())
      }

      override fun logInfo(tag: String?, message: String?) {
        AppLogger.info(tag ?: "TermuxView", message.orEmpty())
      }

      override fun logDebug(tag: String?, message: String?) {
        AppLogger.debug(tag ?: "TermuxView", message.orEmpty())
      }

      override fun logVerbose(tag: String?, message: String?) {
        AppLogger.debug(tag ?: "TermuxView", message.orEmpty())
      }

      override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
        AppLogger.error(tag ?: "TermuxView", message.orEmpty(), e)
      }

      override fun logStackTrace(tag: String?, e: Exception?) {
        AppLogger.error(tag ?: "TermuxView", "TerminalView exception", e)
      }
    }

  private fun buildSessionClient(envId: String, targetCommand: String): TerminalSessionClient =
    object : TerminalSessionClient {
      override fun onTextChanged(changedSession: TerminalSession) {
        attachedTerminalView?.onScreenUpdated()
      }

      override fun onTitleChanged(updatedSession: TerminalSession) {
        val nextTitle = updatedSession.title.orEmpty()
        _title.value = nextTitle
      }

      override fun onSessionFinished(finishedSession: TerminalSession) {
        val exitCode = finishedSession.exitStatus
        val levelLog =
          when (exitCode) {
            0 -> "PTY session finished cleanly for $envId (shell=$targetCommand, exitCode=0)"
            127 -> "PTY session failed for $envId (exitCode=127 Command not found: $targetCommand)"
            126 -> "PTY session failed for $envId (exitCode=126 Permission denied: $targetCommand)"
            else -> "PTY session exited abnormally for $envId (shell=$targetCommand, exitCode=$exitCode)"
          }
        if (exitCode == 0) {
          AppLogger.info("TerminalPTY", levelLog)
        } else {
          AppLogger.error("TerminalPTY", levelLog)
        }
        runtimeManager.unregisterTerminalSession(envId)
        _state.value = PtyConnectionState.Exited(exitCode, targetCommand)
      }

      override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
        if (text.isNullOrEmpty()) return
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("YAS Terminal", text))
      }

      override fun onPasteTextFromClipboard(session: TerminalSession?) {
        pasteFromClipboard()
      }

      override fun onBell(session: TerminalSession) {}

      override fun onColorsChanged(session: TerminalSession) {
        attachedTerminalView?.onScreenUpdated()
      }

      override fun onTerminalCursorStateChange(state: Boolean) {
        attachedTerminalView?.setTerminalCursorBlinkerState(state, true)
      }

      override fun getTerminalCursorStyle(): Int = TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK

      override fun logError(tag: String?, message: String?) {
        AppLogger.error(tag ?: "TermuxSession", message.orEmpty())
      }

      override fun logWarn(tag: String?, message: String?) {
        AppLogger.warn(tag ?: "TermuxSession", message.orEmpty())
      }

      override fun logInfo(tag: String?, message: String?) {
        AppLogger.info(tag ?: "TermuxSession", message.orEmpty())
      }

      override fun logDebug(tag: String?, message: String?) {
        AppLogger.debug(tag ?: "TermuxSession", message.orEmpty())
      }

      override fun logVerbose(tag: String?, message: String?) {
        AppLogger.debug(tag ?: "TermuxSession", message.orEmpty())
      }

      override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
        AppLogger.error(tag ?: "TermuxSession", message.orEmpty(), e)
      }

      override fun logStackTrace(tag: String?, e: Exception?) {
        AppLogger.error(tag ?: "TermuxSession", "TerminalSession exception", e)
      }
    }
}
