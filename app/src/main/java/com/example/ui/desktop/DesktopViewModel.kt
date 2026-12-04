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
  val isBlockedNotReady: Boolean = false,
  val activeInstallState: RootfsInstallState? = null,
  val missingBinaries: ProotBinaryStatus.Missing? = null,
  val errorMessage: String? = null,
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
            launchSession(id)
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
    launchSession(environmentId)
  }

  fun retryLaunch() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    launchSession(targetId)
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

  private fun launchSession(environmentId: String) {
    boundId = environmentId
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
        launchProgress = "Checking PRoot runtime & display configuration...",
        isBlockedNotReady = false,
        activeInstallState = null,
        missingBinaries = null,
        errorMessage = null,
        disconnected = false,
      )
    }

    launchJob =
      viewModelScope.launch {
        val result =
          desktopLauncher.launchDesktop(environmentId) { progress ->
            _uiState.update { it.copy(launchProgress = progress) }
          }

        when (result) {
          is DesktopLaunchResult.Ready -> {
            _uiState.update {
              it.copy(
                desktopName = result.desktopName,
                url = result.novncUrl,
                isLaunching = false,
                launchProgress = "",
                isBlockedNotReady = false,
                activeInstallState = null,
                missingBinaries = null,
                errorMessage = null,
                disconnected = false,
                statusLabel = "127.0.0.1:${result.novncPort} • ${result.desktopName} • ${result.geometry}",
              )
            }
          }

          is DesktopLaunchResult.MissingBinaries -> {
            _uiState.update {
              it.copy(
                url = "about:blank",
                isLaunching = false,
                launchProgress = "",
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
                isBlockedNotReady = false,
                missingBinaries = null,
                errorMessage = result.message,
                statusLabel = "Desktop error",
              )
            }
          }
        }
      }
  }

  fun toggleFullscreen() {
    _uiState.update { it.copy(isFullscreen = !it.isFullscreen) }
  }

  fun exitFullscreen() {
    _uiState.update { it.copy(isFullscreen = false) }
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
    _uiState.update { it.copy(reloadNonce = it.reloadNonce + 1) }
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
        disconnected = true,
        errorMessage = null,
        statusLabel = "Disconnected • about:blank",
      )
    }
  }
}
