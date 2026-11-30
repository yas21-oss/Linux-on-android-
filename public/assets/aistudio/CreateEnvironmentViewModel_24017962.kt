package com.example.ui.create

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.example.logging.AppLogger
import com.example.model.DefaultExtraPackages
import com.example.model.DesktopOption
import com.example.model.DistroOption
import com.example.model.EnvironmentConfig
import com.example.model.ExtraPackageOption
import com.example.model.formatMbSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
  val createdEnvironmentId: String? = null,
  val errorMessage: String? = null,
)

class CreateEnvironmentViewModel : ViewModel() {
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

  fun createEnvironment(config: EnvironmentConfig) {
    viewModelScope.launch(Dispatchers.IO) {
      try {
        val env = EnvironmentRepository.get().create(config)
        AppLogger.info("CreateEnvironment", "Environment record created: ${env.id}")
        // Download + unpack of the Linux rootfs is added in step 3.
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
      )
    }
  }
}
