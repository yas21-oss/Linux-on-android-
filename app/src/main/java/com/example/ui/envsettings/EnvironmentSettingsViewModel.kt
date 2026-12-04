package com.example.ui.envsettings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import com.example.firebase.CloudEnvironmentSyncRepository
import com.example.logging.AppLogger
import com.example.model.AutoOpenTarget
import com.example.model.DesktopResolutionPreset
import com.example.model.EnvironmentSettings
import com.example.runtime.RootCapabilityDetector
import com.example.runtime.RootCapabilityInfo
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EnvironmentSettingsUiState(
  val environmentId: String = "",
  val distroSummary: String = "",
  val settings: EnvironmentSettings = EnvironmentSettings(),
  val rootCapability: RootCapabilityInfo = RootCapabilityDetector.detect(),
)

class EnvironmentSettingsViewModel(application: Application) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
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
          if (env != null) "${env.distroDisplayName} ${env.distroVersionTag} (${env.targetArch})" else "",
        settings = initialSettings,
        rootCapability = RootCapabilityDetector.detect(),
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

  fun onToggleRootChroot(enabled: Boolean) {
    if (enabled && !_uiState.value.rootCapability.isRootDetected) return
    _uiState.update { it.copy(settings = it.settings.copy(useRootChroot = enabled)) }
  }

  fun saveEnvironmentSettings(id: String, settings: EnvironmentSettings) {
    viewModelScope.launch(Dispatchers.IO) {
      val repo = EnvironmentRepository.get()
      repo.saveSettings(id, settings)
      val currentUser =
        runCatching {
          if (FirebaseApp.getApps(appContext).isNotEmpty()) Firebase.auth.currentUser else null
        }.getOrNull()
      if (currentUser != null) {
        val syncRepo = CloudEnvironmentSyncRepository(appContext)
        val updateResult = syncRepo.updateEnvironmentSettings(id, settings)
        if (updateResult.isFailure) {
          val localEnv = repo.get(id)
          if (localEnv != null) {
            syncRepo.createEnvironmentRecord(
              env = localEnv,
              settings = settings.copy(name = localEnv.name),
              extraPackages = repo.getExtraPackages(id),
            )
          }
        }
      }
    }
  }
}
