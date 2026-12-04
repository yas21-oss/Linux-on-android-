package com.example.ui.home

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import com.example.firebase.CloudEnvironmentSyncRepository
import com.example.logging.AppLogger
import com.example.model.EnvironmentStatus
import com.example.model.LinuxEnvironment
import com.example.runtime.AutoOpenEvent
import com.example.runtime.EnvironmentRuntimeManager
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.RootCapabilityDetector
import com.example.runtime.RootfsInstallState
import com.example.runtime.RootfsInstaller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeUiState(
  val environments: List<LinuxEnvironment> = emptyList(),
  val selectedEnvironmentId: String = "",
  val selectedStatusFilter: String = "All",
  val prootBinaryStatus: ProotBinaryStatus? = null,
  val isRootDetected: Boolean = false,
  val installStates: Map<String, RootfsInstallState> = emptyMap(),
  val runtimeErrors: Map<String, String> = emptyMap(),
  val cloudSyncError: String? = null,
)

class HomeViewModel(
  application: Application,
  private val currentUserId: String = "",
  private val syncRepo: CloudEnvironmentSyncRepository? = null,
) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
  private val repo = EnvironmentRepository.get()
  private val installer = RootfsInstaller.getInstance(appContext)
  private val runtimeManager = EnvironmentRuntimeManager.getInstance(appContext)

  private val _uiState =
    MutableStateFlow(
      HomeUiState(
        prootBinaryStatus = ProotBinaryResolver.resolve(appContext),
        isRootDetected = RootCapabilityDetector.isRootAvailable(),
      )
    )
  val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

  val autoOpenEvents: SharedFlow<AutoOpenEvent> = runtimeManager.autoOpenEvents

  init {
    viewModelScope.launch {
      combine(repo.environments, installer.installStates, runtimeManager.runtimeStates) {
        envs,
        installs,
        runtimes ->
        val merged =
          envs.map { env ->
            val runtime = runtimes[env.id]
            val installState = installs[env.id]
            if (runtime != null) {
              env.copy(
                status = runtime.status,
                uptimeLabel = runtime.uptimeLabel,
              )
            } else {
              env.copy(
                status = EnvironmentStatus.STOPPED,
                uptimeLabel =
                  when {
                    installState?.isActive == true -> installState.stage.label
                    env.isReady -> "Stopped"
                    else -> env.installStatus.label
                  },
              )
            }
          }
        val errors =
          runtimes.mapNotNull { (id, snap) -> snap.lastError?.let { id to it } }.toMap()
        Triple(merged, installs, errors)
      }.collect { (merged, installs, errors) ->
        _uiState.update { state ->
          val keep = merged.any { it.id == state.selectedEnvironmentId }
          state.copy(
            environments = merged,
            selectedEnvironmentId =
              if (keep) state.selectedEnvironmentId else merged.firstOrNull()?.id.orEmpty(),
            installStates = installs,
            runtimeErrors = errors,
          )
        }
      }
    }

    if (syncRepo != null && currentUserId.isNotBlank()) {
      viewModelScope.launch {
        syncRepo.observeEnvironments(currentUserId)
          .catch { error ->
            if (error is CancellationException) throw error
            _uiState.update {
              it.copy(cloudSyncError = error.localizedMessage ?: "Cloud sync unavailable")
            }
          }
          .collect { cloudEnvs ->
            _uiState.update { it.copy(cloudSyncError = null) }
            withContext(Dispatchers.IO) {
              cloudEnvs.forEach { cloud ->
                val local = repo.get(cloud.id)
                if (local == null) {
                  repo.importCloudProfileIfMissing(
                    id = cloud.id,
                    name = cloud.name,
                    distro = cloud.resolvedDistro(),
                    desktop = cloud.resolvedDesktop(),
                    username = cloud.username,
                    hostname = cloud.hostname,
                    extraPackages = cloud.extraPackages,
                    settings = cloud.toSettings(),
                  )
                } else {
                  val cloudSettings = cloud.toSettings()
                  val localSettings = repo.getSettings(cloud.id)?.copy(name = local.name)
                  if (localSettings != cloudSettings) {
                    repo.saveSettings(cloud.id, cloudSettings)
                  }
                }
              }
            }
          }
      }
    }
  }

  fun selectEnvironment(environmentId: String) {
    _uiState.update { it.copy(selectedEnvironmentId = environmentId) }
  }

  fun recheckProotBinaries() {
    val status = ProotBinaryResolver.resolve(appContext)
    _uiState.update { it.copy(prootBinaryStatus = status) }
    AppLogger.info("Home", "Re-checked PRoot binaries: ${status::class.java.simpleName}")
  }

  fun installHttps(environmentId: String) {
    installer.startHttpsInstall(environmentId)
  }

  fun importLocalTarball(environmentId: String, uri: Uri) {
    installer.startLocalTarballInstall(environmentId, uri)
  }

  fun cancelInstall(environmentId: String) {
    installer.cancelInstall(environmentId)
  }

  fun dismissRuntimeError(environmentId: String) {
    runtimeManager.clearError(environmentId)
  }

  fun dismissCloudSyncError() {
    _uiState.update { it.copy(cloudSyncError = null) }
  }

  fun startEnvironment(environmentId: String) {
    runtimeManager.startEnvironment(environmentId)
  }

  fun stopEnvironment(environmentId: String) {
    runtimeManager.stopEnvironment(environmentId)
  }

  fun restartEnvironment(environmentId: String) {
    runtimeManager.restartEnvironment(environmentId)
  }

  fun deleteEnvironment(environmentId: String) {
    runtimeManager.deleteEnvironment(environmentId)
    if (syncRepo != null && currentUserId.isNotBlank()) {
      viewModelScope.launch(Dispatchers.IO) {
        syncRepo.deleteEnvironmentRecord(environmentId).onFailure { err ->
          _uiState.update {
            it.copy(cloudSyncError = err.localizedMessage ?: "Failed to delete cloud record")
          }
        }
      }
    }
  }

  fun refreshEnvironments() {
    viewModelScope.launch(Dispatchers.IO) {
      repo.refresh()
      recheckProotBinaries()
    }
  }

  companion object {
    fun factory(
      context: Context,
      currentUserId: String,
      enableCloudSync: Boolean = true,
    ): ViewModelProvider.Factory {
      val app = context.applicationContext as Application
      return object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
          val sync =
            if (enableCloudSync && currentUserId.isNotBlank()) {
              CloudEnvironmentSyncRepository(app)
            } else {
              null
            }
          return HomeViewModel(
            application = app,
            currentUserId = currentUserId,
            syncRepo = sync,
          ) as T
        }
      }
    }
  }
}
