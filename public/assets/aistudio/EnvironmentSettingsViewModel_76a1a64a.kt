package com.example.ui.envsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.example.logging.AppLogger
import com.example.model.AutoOpenTarget
import com.example.model.DesktopResolutionPreset
import com.example.model.EnvironmentSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EnvironmentSettingsUiState(
  val environmentId: String = "",
  val distroSummary: String = "",
  val settings: EnvironmentSettings = EnvironmentSettings(),
)

class EnvironmentSettingsViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(EnvironmentSettingsUiState())
  val uiState: StateFlow<EnvironmentSettingsUiState> = _uiState.asStateFlow()

  private var boundEnvironmentId: String? = null

  fun bindEnvironment(environmentId: String) {
    if (boundEnvironmentId == environmentId) return
    boundEnvironmentId = environmentId

    val repo = EnvironmentRepository.get()
    val env = repo.get(environmentId)
    val initialSettings =
      repo.getSettings(environmentId)?.copy(name = env?.name.orEmpty())
        ?: EnvironmentSettings(name = env?.name.orEmpty())

    _uiState.value =
      EnvironmentSettingsUiState(
        environmentId = environmentId,
        distroSummary =
          if (env != null) "${env.distro.displayName} ${env.distro.versionTag}" else "",
        settings = initialSettings,
      )
  }

  fun onNameChange(name: String) {
    _uiState.update { it.copy(settings = it.settings.copy(name = name)) }
  }

  fun onDnsServersChange(dnsServers: String) {
    _uiState.update { it.copy(settings = it.settings.copy(dnsServers = dnsServers)) }
  }

  fun onSelectDesktopResolution(preset: DesktopResolutionPreset) {
    _uiState.update { it.copy(settings = it.settings.copy(desktopResolution = preset)) }
  }

  fun onStartupCommandChange(command: String) {
    AppLogger.debug("EnvironmentSettings", "Startup command changed (length=${command.length})")
    _uiState.update { it.copy(settings = it.settings.copy(startupCommand = command)) }
  }

  fun onSelectAutoOpenTarget(target: AutoOpenTarget) {
    _uiState.update { it.copy(settings = it.settings.copy(autoOpenOnStart = target)) }
  }

  fun saveEnvironmentSettings(id: String, settings: EnvironmentSettings) {
    viewModelScope.launch(Dispatchers.IO) { EnvironmentRepository.get().saveSettings(id, settings) }
  }
}
