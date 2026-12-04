package com.example.ui.desktop

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.model.DesktopOption
import com.example.runtime.DesktopLaunchResult
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.RootfsInstallState
import com.example.runtime.RootfsInstaller
import com.example.runtime.VncDesktopLauncher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DesktopUiState(
  val environmentId: String = "",
  val environmentName: String = "ubuntu-dev",
  val desktopName: String = "XFCE",
  val url: String = "about:blank",
  val isFullscreen: Boolean = false,
  val statusLabel: String = "Standby • about:blank",
  val touchModeLabel: String = "Trackpad",
  val hardwareAcceleration: Boolean = true,
  val isLaunching: Boolean = false,
  val launchProgress: String = "",
  val installLogLines: List<String> = emptyList(),
  val pendingInstallPrompt: DesktopLaunchResult.PackagesMissing? = null,
  val isBlockedNotReady: Boolean = false,
  val activeInstallState: RootfsInstallState? = null,
  val missingBinaries: ProotBinaryStatus.Missing? = null,
  val errorMessage: String? = null,
  val isNetworkDnsError: Boolean = false,
  val errorDetailLog: String = "",
  val novncConnectionError: String? = null,
  val novncDiagnosticLog: String = "",
  val disconnected: Boolean = false,
  val reloadNonce: Int = 0,
  val keyboardTriggerNonce: Int = 0,
)

class DesktopViewModel(application: Application) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
  private val desktopLauncher = VncDesktopLauncher(appContext)
  private val settingsRepository = SettingsRepository.getInstance(appContext)
  private val installer = RootfsInstaller.getInstance(appContext)
  private val repo = EnvironmentRepository.get()

  private val _uiState = MutableStateFlow(DesktopUiState())
  val uiState: StateFlow<DesktopUiState> = _uiState.asStateFlow()

  private var boundId: String = ""
  private var launchJob: Job? = null
  private var lastConfirmInstall: Boolean = false

  init {
    viewModelScope.launch {
      settingsRepository.settingsFlow.collect { saved ->
        _uiState.update { it.copy(hardwareAcceleration = saved.hardwareAcceleration) }
      }
    }

    viewModelScope.launch {
      installer.installStates.collect { states ->
        val id = boundId
        if (id.isBlank()) return@collect
        val installState = states[id]
        val env = repo.get(id)
        if (_uiState.value.isBlockedNotReady) {
          _uiState.update { it.copy(activeInstallState = installState) }
          if (installState == null && env?.isReady == true && installer.isEnvironmentReady(id)) {
            launchSession(id, confirmInstall = false)
          }
        }
      }
    }
  }

  fun bindEnvironment(environmentId: String) {
    if (environmentId.isBlank()) return
    if (boundId == environmentId && (_uiState.value.isLaunching || _uiState.value.url.startsWith("http://127.0.0.1:"))) {
      return
    }
    launchSession(environmentId, confirmInstall = false)
  }

  fun confirmDesktopInstall() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    launchSession(targetId, confirmInstall = true, forceReinstall = false)
  }

  fun reinstallDesktopPackages() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    desktopLauncher.stopDesktop(targetId)
    launchSession(targetId, confirmInstall = true, forceReinstall = true)
  }

  fun retryLaunch() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    launchSession(targetId, confirmInstall = lastConfirmInstall, forceReinstall = false)
  }

  fun retryInstall() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    installer.startHttpsInstall(targetId)
  }

  fun cancelInstall() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    installer.cancelInstall(targetId)
  }

  private fun launchSession(
    environmentId: String,
    confirmInstall: Boolean,
    forceReinstall: Boolean = false,
  ) {
    boundId = environmentId
    lastConfirmInstall = confirmInstall
    val env = repo.get(environmentId)
    val envName = env?.name ?: environmentId
    val desktopName =
      if (env == null || env.desktop == DesktopOption.NONE) DesktopOption.XFCE.displayName
      else env.desktop.displayName

    launchJob?.cancel()
    _uiState.update {
      it.copy(
        environmentId = environmentId,
        environmentName = envName,
        desktopName = desktopName,
        url = "about:blank",
        statusLabel = "Launching $desktopName / noVNC...",
        isLaunching = true,
        launchProgress = "Checking PRoot runtime & display packages...",
        installLogLines = emptyList(),
        pendingInstallPrompt = null,
        isBlockedNotReady = false,
        activeInstallState = null,
        missingBinaries = null,
        errorMessage = null,
        isNetworkDnsError = false,
        errorDetailLog = "",
        novncConnectionError = null,
        novncDiagnosticLog = "",
        disconnected = false,
      )
    }

    launchJob =
      viewModelScope.launch {
        val result =
          desktopLauncher.launchDesktop(
            environmentId = environmentId,
            confirmInstall = confirmInstall,
            forceReinstall = forceReinstall,
            onProgress = { progress ->
              _uiState.update { it.copy(launchProgress = progress) }
            },
            onLogLine = { line ->
              _uiState.update { current ->
                val trimmed = (current.installLogLines + line).takeLast(160)
                current.copy(installLogLines = trimmed)
              }
            },
          )

        when (result) {
          is DesktopLaunchResult.Ready -> {
            _uiState.update {
              it.copy(
                desktopName = result.desktopName,
                url = result.novncUrl,
                isLaunching = false,
                launchProgress = "",
                pendingInstallPrompt = null,
                isBlockedNotReady = false,
                activeInstallState = null,
                missingBinaries = null,
                errorMessage = null,
                isNetworkDnsError = false,
                errorDetailLog = "",
                disconnected = false,
                statusLabel = "127.0.0.1:${result.novncPort} • ${result.desktopName} • ${result.geometry}",
              )
            }
          }

          is DesktopLaunchResult.PackagesMissing -> {
            _uiState.update {
              it.copy(
                url = "about:blank",
                desktopName = result.desktopName,
                isLaunching = false,
                launchProgress = "",
                pendingInstallPrompt = result,
                isBlockedNotReady = false,
                missingBinaries = null,
                errorMessage = null,
                statusLabel = "Desktop packages required (~${result.estimatedDownloadMb} MB)",
              )
            }
          }

          is DesktopLaunchResult.MissingBinaries -> {
            _uiState.update {
              it.copy(
                url = "about:blank",
                isLaunching = false,
                launchProgress = "",
                pendingInstallPrompt = null,
                isBlockedNotReady = false,
                missingBinaries = result.status,
                errorMessage = null,
                statusLabel = "PRoot binaries missing",
              )
            }
          }

          is DesktopLaunchResult.NotReady -> {
            _uiState.update {
              it.copy(
                url = "about:blank",
                isLaunching = false,
                launchProgress = "",
                pendingInstallPrompt = null,
                isBlockedNotReady = true,
                activeInstallState = result.installState,
                missingBinaries = null,
                errorMessage = null,
                statusLabel =
                  if (result.installState?.isActive == true) {
                    "${result.installState.stage.label} • Blocked until READY"
                  } else {
                    "Rootfs not ready"
                  },
              )
            }
          }

          is DesktopLaunchResult.Error -> {
            _uiState.update {
              it.copy(
                url = "about:blank",
                isLaunching = false,
                launchProgress = "",
                pendingInstallPrompt = null,
                isBlockedNotReady = false,
                missingBinaries = null,
                errorMessage = result.message,
                isNetworkDnsError = result.isNetworkDnsError,
                errorDetailLog = result.detailLog,
                statusLabel =
                  if (result.isNetworkDnsError) "Network/DNS problem"
                  else "Desktop error",
              )
            }
          }
        }
      }
  }

  fun toggleFullscreen() {
    _uiState.update { it.copy(isFullscreen = !it.isFullscreen) }
  }

  fun setFullscreen(enabled: Boolean) {
    _uiState.update { it.copy(isFullscreen = enabled) }
  }

  fun exitFullscreen() {
    _uiState.update { it.copy(isFullscreen = false) }
  }

  fun onNoVncConnectionError(message: String) {
    val cleanMsg = message.trim().ifBlank { "Failed to connect to server" }
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    viewModelScope.launch {
      val diag = desktopLauncher.readLiveDiagnostics(targetId)
      AppLogger.error("Desktop", "noVNC reported '$cleanMsg' for $targetId:\n$diag")
      _uiState.update {
        it.copy(
          novncConnectionError = cleanMsg,
          novncDiagnosticLog = diag,
        )
      }
    }
  }

  fun dismissNoVncConnectionError() {
    _uiState.update { it.copy(novncConnectionError = null, novncDiagnosticLog = "") }
  }

  fun toggleVirtualKeyboard() {
    _uiState.update { it.copy(keyboardTriggerNonce = it.keyboardTriggerNonce + 1) }
    AppLogger.info("Desktop", "Triggered virtual keyboard focus (env=${_uiState.value.environmentId})")
  }

  fun toggleTouchMode() {
    _uiState.update { current ->
      val next = if (current.touchModeLabel == "Trackpad") "Direct Touch" else "Trackpad"
      AppLogger.info("Desktop", "Touch mode switched to $next (env=${current.environmentId})")
      current.copy(touchModeLabel = next)
    }
  }

  fun reloadDesktop() {
    _uiState.update { it.copy(novncConnectionError = null, reloadNonce = it.reloadNonce + 1) }
    AppLogger.info("Desktop", "Reloaded desktop WebView (env=${_uiState.value.environmentId})")
  }

  fun disconnectSession() {
    val envId = _uiState.value.environmentId
    launchJob?.cancel()
    if (envId.isNotBlank()) {
      desktopLauncher.stopDesktop(envId)
    }
    _uiState.update {
      it.copy(
        url = "about:blank",
        isLaunching = false,
        launchProgress = "",
        pendingInstallPrompt = null,
        disconnected = true,
        errorMessage = null,
        errorDetailLog = "",
        novncConnectionError = null,
        novncDiagnosticLog = "",
        statusLabel = "Disconnected • about:blank",
      )
    }
  }
}
