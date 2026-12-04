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
import com.example.model.DistroCatalogEntry
import com.example.model.EnvironmentConfig
import com.example.model.EnvironmentSettings
import com.example.model.ExtraPackageOption
import com.example.model.formatMbSize
import com.example.runtime.DistroCatalog
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.RootfsInstaller
import com.example.runtime.Sanitizer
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
  CUSTOM_URL,
  LOCAL_TARBALL,
}

data class CreateEnvironmentUiState(
  val config: EnvironmentConfig = EnvironmentConfig(),
  val passwordVisible: Boolean = false,
  val availableCatalogDistros: List<DistroCatalogEntry> = emptyList(),
  val availableArchs: List<String> = DistroCatalog.availableGuestArchs(),
  val hostAbis: List<String> = ProotBinaryResolver.orderedHostAbis(),
  val availableDesktops: List<DesktopOption> = DesktopOption.entries,
  val availablePackages: List<ExtraPackageOption> = DefaultExtraPackages,
  val estimatedDownloadSize: String = formatMbSize(310),
  val estimatedDiskSize: String = formatMbSize(1150),
  val sourceMode: RootfsSourceMode = RootfsSourceMode.OFFICIAL_HTTPS,
  val selectedTarballUri: Uri? = null,
  val selectedTarballName: String? = null,
  val isDesktopSupportedForSelected: Boolean = true,
  val qemuNotice: String? = null,
  val createdEnvironmentId: String? = null,
  val errorMessage: String? = null,
)

class CreateEnvironmentViewModel(application: Application) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
  private val catalog = DistroCatalog.loadCatalog(appContext)
  private val binaryStatus = ProotBinaryResolver.resolve(appContext)
  private val defaultHostAbi = DistroCatalog.primarySupportedAbi()

  private val _uiState = MutableStateFlow(buildInitialState())
  val uiState: StateFlow<CreateEnvironmentUiState> = _uiState.asStateFlow()

  private fun buildInitialState(passwordVisible: Boolean = false): CreateEnvironmentUiState {
    val firstEntry = catalog.firstOrNull()
    val hostAbis = ProotBinaryResolver.orderedHostAbis()
    val defaultArch =
      firstEntry?.supportedArchs?.firstOrNull { it in hostAbis }
        ?: firstEntry?.supportedArchs?.firstOrNull()
        ?: defaultHostAbi
    val initialConfig =
      EnvironmentConfig(
        distro = firstEntry?.toLegacyDistroOption() ?: com.example.model.DistroOption.UBUNTU,
        distroId = firstEntry?.id ?: "ubuntu",
        distroDisplayName = firstEntry?.displayName ?: "Ubuntu",
        distroVersionTag = firstEntry?.versionTag ?: "24.04 LTS",
        distroBadgeCode = firstEntry?.badgeCode ?: "UB",
        targetArch = defaultArch,
      )
    return CreateEnvironmentUiState(
      config = initialConfig,
      passwordVisible = passwordVisible,
      availableCatalogDistros = catalog,
      availableArchs = firstEntry?.supportedArchs ?: DistroCatalog.availableGuestArchs(),
      hostAbis = hostAbis,
      estimatedDownloadSize = formatMbSize((firstEntry?.baseDownloadMb ?: 310)),
      estimatedDiskSize = formatMbSize((firstEntry?.baseDiskMb ?: 1150)),
      isDesktopSupportedForSelected = firstEntry?.desktopSupport?.isNotEmpty() ?: true,
      qemuNotice = computeQemuNotice(defaultArch),
    )
  }

  private fun computeQemuNotice(targetArch: String): String? {
    val hostAbis = ProotBinaryResolver.orderedHostAbis()
    if (!ProotBinaryResolver.requiresQemu(hostAbis, targetArch)) return null
    val expectedLib = ProotBinaryResolver.expectedQemuLibName(targetArch)
    val hasQemu = (binaryStatus as? ProotBinaryStatus.Ready)?.qemuBinaryFor(targetArch) != null
    return if (hasQemu) {
      "Cross-arch execution ($targetArch on ${hostAbis.firstOrNull() ?: "host"}) will invoke proot -q with bundled $expectedLib."
    } else {
      "$targetArch is not native to this device (${hostAbis.joinToString(", ")}). Bundle $expectedLib in jniLibs to enable proot -q emulation."
    }
  }

  fun onSelectCatalogDistro(entry: DistroCatalogEntry) {
    val hostAbis = ProotBinaryResolver.orderedHostAbis()
    val chosenArch =
      if (_uiState.value.config.targetArch in entry.supportedArchs) {
        _uiState.value.config.targetArch
      } else {
        entry.supportedArchs.firstOrNull { it in hostAbis } ?: entry.supportedArchs.firstOrNull() ?: defaultHostAbi
      }
    updateConfig(entry) { current ->
      val currentNameWasAuto =
        current.name == "ubuntu-dev" ||
          catalog.any { "${it.id}-dev" == current.name }
      val nextName = if (currentNameWasAuto) "${entry.id}-dev" else current.name
      current.copy(
        name = nextName,
        distro = entry.toLegacyDistroOption(),
        distroId = entry.id,
        distroDisplayName = entry.displayName,
        distroVersionTag = entry.versionTag,
        distroBadgeCode = entry.badgeCode,
        targetArch = chosenArch,
      )
    }
  }

  fun onSelectTargetArch(arch: String) {
    val entry = catalog.firstOrNull { it.id == _uiState.value.config.distroId }
    updateConfig(entry) { it.copy(targetArch = Sanitizer.sanitizeTargetArch(arch, defaultHostAbi)) }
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

  fun onCustomUrlChange(url: String) {
    updateConfig { it.copy(customRootfsUrl = url) }
  }

  fun onCustomSha256Change(sha: String) {
    updateConfig { it.copy(customSha256 = sha) }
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
    if (snapshot.sourceMode == RootfsSourceMode.CUSTOM_URL) {
      val cleanUrl = Sanitizer.sanitizeOptionalHttpUrl(config.customRootfsUrl)
      if (cleanUrl.isEmpty()) {
        _uiState.update {
          it.copy(errorMessage = "Please enter a valid https:// (or http://) rootfs archive URL")
        }
        return
      }
    }

    val effectiveConfig =
      if (snapshot.sourceMode == RootfsSourceMode.CUSTOM_URL) {
        config.copy(
          customRootfsUrl = Sanitizer.sanitizeOptionalHttpUrl(config.customRootfsUrl),
          customSha256 = Sanitizer.sanitizeOptionalSha256(config.customSha256),
        )
      } else {
        config.copy(customRootfsUrl = "", customSha256 = "")
      }

    viewModelScope.launch(Dispatchers.IO) {
      try {
        val repo = EnvironmentRepository.get()
        val env = repo.create(effectiveConfig)
        AppLogger.info(
          "CreateEnvironment",
          "Environment record created: ${env.id} (distro=${env.distroId}, arch=${env.targetArch}, source=${snapshot.sourceMode})",
        )
        val installer = RootfsInstaller.getInstance(appContext)
        when (snapshot.sourceMode) {
          RootfsSourceMode.OFFICIAL_HTTPS -> installer.startHttpsInstall(env.id)
          RootfsSourceMode.CUSTOM_URL ->
            installer.startHttpsInstall(
              environmentId = env.id,
              customUrlOverride = effectiveConfig.customRootfsUrl,
              customSha256Override = effectiveConfig.customSha256.takeIf { it.isNotBlank() },
            )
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
              extraPackages = effectiveConfig.extraPackages.toList(),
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
    _uiState.update { buildInitialState(passwordVisible = it.passwordVisible) }
  }

  private fun updateConfig(
    catalogOverride: DistroCatalogEntry? = null,
    transform: (EnvironmentConfig) -> EnvironmentConfig,
  ) {
    _uiState.update { state ->
      val nextConfig = transform(state.config)
      val entry =
        catalogOverride ?: state.availableCatalogDistros.firstOrNull { it.id == nextConfig.distroId }
      val baseDl = entry?.baseDownloadMb ?: nextConfig.distro.baseDownloadMb
      val baseDisk = entry?.baseDiskMb ?: nextConfig.distro.baseDiskMb
      val downloadMb = baseDl + nextConfig.desktop.extraDownloadMb
      val diskMb = baseDisk + nextConfig.desktop.extraDiskMb
      state.copy(
        config = nextConfig,
        availableArchs = entry?.supportedArchs ?: DistroCatalog.availableGuestArchs(),
        estimatedDownloadSize = formatMbSize(downloadMb),
        estimatedDiskSize = formatMbSize(diskMb),
        isDesktopSupportedForSelected = entry?.desktopSupport?.isNotEmpty() ?: true,
        qemuNotice = computeQemuNotice(nextConfig.targetArch),
        errorMessage = null,
      )
    }
  }
}
