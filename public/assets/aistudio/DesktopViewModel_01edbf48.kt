package com.example.ui.desktop

import androidx.lifecycle.ViewModel
import com.example.logging.AppLogger
import com.example.data.EnvironmentRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DesktopUiState(
  val environmentId: String = "",
  val environmentName: String = "ubuntu-dev",
  val url: String = "about:blank",
  val isFullscreen: Boolean = false,
  val statusLabel: String = "Standby • about:blank",
  val touchModeLabel: String = "Trackpad",
)

class DesktopViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(DesktopUiState())
  val uiState: StateFlow<DesktopUiState> = _uiState.asStateFlow()

  fun bindEnvironment(environmentId: String) {
    val env = EnvironmentRepository.get().get(environmentId) ?: return
    _uiState.update {
      it.copy(
        environmentId = env.id,
        environmentName = env.name,
      )
    }
  }

  fun toggleFullscreen() {
    _uiState.update { it.copy(isFullscreen = !it.isFullscreen) }
  }

  fun exitFullscreen() {
    _uiState.update { it.copy(isFullscreen = false) }
  }

  fun toggleVirtualKeyboard() {
    AppLogger.info("Desktop", "TODO action: toggleVirtualKeyboard(env=${_uiState.value.environmentId})")
    // TODO: Toggle soft keyboard / floating shortcut bar over desktop WebView
  }

  fun toggleTouchMode() {
    AppLogger.info("Desktop", "TODO action: toggleTouchMode(env=${_uiState.value.environmentId})")
    // TODO: Toggle between trackpad cursor emulation and direct touch input
  }

  fun reloadDesktop() {
    AppLogger.info("Desktop", "TODO action: reloadDesktop(env=${_uiState.value.environmentId})")
    // TODO: Reload local desktop display URL inside WebView
  }

  fun disconnectSession() {
    AppLogger.info("Desktop", "TODO action: disconnectSession(env=${_uiState.value.environmentId})")
    // TODO: Disconnect desktop display bridge and release local session
  }
}
