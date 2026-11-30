package com.example.ui.create

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import com.example.firebase.CloudEnvironmentSyncRepository
import com.example.logging.AppLogger
import com.example.model.DefaultExtraPackages
import com.example.model.DesktopOption
import com.example.model.DistroOption
import com.example.model.EnvironmentConfig
import com.example.model.EnvironmentSettings
import com.example.model.ExtraPackageOption
import com.example.model.formatMbSize
import com.example.runtime.DistroCatalog
import com.example.runtime.RootfsInstaller
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RootfsSourceMode {
  OFFICIAL_HTTPS,
  LOCAL_TARBALL,
}

data class CreateEnvironmentUiState(
  val config: EnvironmentConfig = EnvironmentConfig(),
  val passwordVisible: Boolean = false,
  val availableDistros: List<DistroOption> = DistroOption.entries,
  val availableDesktops: List<DesktopOption> = DesktopOption.entries,
  val availablePackages: List<ExtraPackageOption> = DefaultExtraPackages,
  val estimatedDownloadSize: String =
    formatMbSize(DistroOption.UBUNTU.baseDownloadMb + DesktopOption.NONE.extraDownloadMb),
  val estimatedDiskSize: String =
    formatMbSize(DistroOption.UBUNTU.baseDiskMb + DesktopOption.NONE.extraDiskMb),
  val sourceMode: RootfsSourceMode = RootfsSourceMode.OFFICIAL_HTTPS,
  val selectedTarballUri: Uri? = null,
  val selectedTarballName: String? = null,
  val isDesktopSupportedForDistro: Boolean = true,
  val createdEnvironmentId: String? = null,
  val errorMessage: String? = null,
)

class CreateEnvironmentViewModel(application: Application) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
  private val _uiState = MutableStateFlow(CreateEnvironmentUiState())
  val uiState: StateFlow<CreateEnvironmentUiState> = _uiState.asStateFlow()

  fun onSelectDistro(distro: DistroOption) {
    updateConfig { it.copy(distro = distro) }
  }

  fun onNameChange(name: String) {
    updateConfig { it.copy(name = name) }
  }

  fun onUsernameChange(username: String) {
    updateConfig { it.copy(username = username) }
  }

  fun onPasswordChange(password: String) {
    updateConfig { it.copy(password = password) }
  }

  fun onTogglePasswordVisibility() {
    _uiState.update { it.copy(passwordVisible = !it.passwordVisible) }
  }

  fun onHostnameChange(hostname: String) {
    updateConfig { it.copy(hostname = hostname) }
  }

  fun onSelectDesktop(desktop: DesktopOption) {
    updateConfig { it.copy(desktop = desktop) }
  }

  fun onTogglePackage(packageId: String) {
    updateConfig { current ->
      val updated =
        if (packageId in current.extraPackages) {
          current.extraPackages - packageId
        } else {
          current.extraPackages + packageId
        }
      current.copy(extraPackages = updated)
    }
  }

  fun onSelectSourceMode(mode: RootfsSourceMode) {
    _uiState.update { it.copy(sourceMode = mode, errorMessage = null) }
  }

  fun onLocalTarballSelected(uri: Uri?, displayName: String?) {
    _uiState.update {
      it.copy(
        sourceMode = RootfsSourceMode.LOCAL_TARBALL,
        selectedTarballUri = uri,
        selectedTarballName = displayName,
        errorMessage = null,
      )
    }
  }

  fun createEnvironment(config: EnvironmentConfig) {
    val snapshot = _uiState.value
    if (snapshot.sourceMode == RootfsSourceMode.LOCAL_TARBALL && snapshot.selectedTarballUri == null) {
      _uiState.update {
        it.copy(errorMessage = "Please select a local rootfs tarball (.tar, .tar.gz, .tar.xz)")
      }
      return
    }

    viewModelScope.launch(Dispatchers.IO) {
      try {
        val repo = EnvironmentRepository.get()
        val env = repo.create(config)
        AppLogger.info(
          "CreateEnvironment",
          "Environment record created: ${env.id} (distro=${env.distro.id}, source=${snapshot.sourceMode})",
        )
        val installer = RootfsInstaller.getInstance(appContext)
        when (snapshot.sourceMode) {
          RootfsSourceMode.OFFICIAL_HTTPS -> installer.startHttpsInstall(env.id)
          RootfsSourceMode.LOCAL_TARBALL -> {
            val uri = snapshot.selectedTarballUri
            if (uri != null) {
              installer.startLocalTarballInstall(env.id, uri)
            }
          }
        }
        val currentUser =
          runCatching {
            if (FirebaseApp.getApps(appContext).isNotEmpty()) Firebase.auth.currentUser else null
          }.getOrNull()
        if (currentUser != null) {
          val initialSettings =
            repo.getSettings(env.id)?.copy(name = env.name) ?: EnvironmentSettings(name = env.name)
          viewModelScope.launch(Dispatchers.IO) {
            CloudEnvironmentSyncRepository(appContext).createEnvironmentRecord(
              env = env,
              settings = initialSettings,
              extraPackages = config.extraPackages.toList(),
            )
          }
        }
        _uiState.update { it.copy(createdEnvironmentId = env.id, errorMessage = null) }
      } catch (e: Exception) {
        AppLogger.info("CreateEnvironment", "Create failed: ${e.message}")
        _uiState.update { it.copy(errorMessage = e.message ?: "Create failed") }
      }
    }
  }

  fun resetDefaults() {
    _uiState.update {
      CreateEnvironmentUiState(passwordVisible = it.passwordVisible)
    }
  }

  private fun updateConfig(transform: (EnvironmentConfig) -> EnvironmentConfig) {
    _uiState.update { state ->
      val nextConfig = transform(state.config)
      val downloadMb = nextConfig.distro.baseDownloadMb + nextConfig.desktop.extraDownloadMb
      val diskMb = nextConfig.distro.baseDiskMb + nextConfig.desktop.extraDiskMb
      state.copy(
        config = nextConfig,
        estimatedDownloadSize = formatMbSize(downloadMb),
        estimatedDiskSize = formatMbSize(diskMb),
        isDesktopSupportedForDistro = DistroCatalog.isDesktopOfficiallySupported(nextConfig.distro),
        errorMessage = null,
      )
    }
  }
}
