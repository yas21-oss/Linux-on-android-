package com.example.model

enum class EnvironmentStatus(val label: String) {
  RUNNING("Running"),
  STOPPED("Stopped"),
}

enum class EnvironmentInstallStatus(val label: String) {
  NOT_INSTALLED("Not installed"),
  DOWNLOADING("Downloading"),
  VERIFYING("Verifying"),
  EXTRACTING("Extracting"),
  CONFIGURING("Configuring"),
  FAILED("Failed"),
  READY("Ready"),
}

enum class RootfsSourceType(val label: String) {
  OFFICIAL_CATALOG("Official Mirror"),
  CUSTOM_URL("Custom URL"),
  LOCAL_TARBALL("Local Tarball"),
}

enum class DistroOption(
  val id: String,
  val displayName: String,
  val versionTag: String,
  val baseDownloadMb: Int,
  val baseDiskMb: Int,
  val badgeCode: String,
  val tagline: String,
) {
  UBUNTU(
    id = "ubuntu",
    displayName = "Ubuntu",
    versionTag = "24.04 LTS",
    baseDownloadMb = 310,
    baseDiskMb = 1150,
    badgeCode = "UB",
    tagline = "General development & APT tooling",
  ),
  DEBIAN(
    id = "debian",
    displayName = "Debian",
    versionTag = "12 Bookworm",
    baseDownloadMb = 240,
    baseDiskMb = 890,
    badgeCode = "DB",
    tagline = "Stable upstream APT packages",
  ),
  KALI(
    id = "kali",
    displayName = "Kali Linux",
    versionTag = "Rolling",
    baseDownloadMb = 480,
    baseDiskMb = 1850,
    badgeCode = "KL",
    tagline = "Security & auditing toolkit",
  ),
  ARCH(
    id = "arch",
    displayName = "Arch Linux ARM",
    versionTag = "Rolling",
    baseDownloadMb = 360,
    baseDiskMb = 1350,
    badgeCode = "AR",
    tagline = "Rolling release with pacman",
  ),
  ALPINE(
    id = "alpine",
    displayName = "Alpine Linux",
    versionTag = "3.20",
    baseDownloadMb = 42,
    baseDiskMb = 180,
    badgeCode = "AL",
    tagline = "Minimal musl rootfs with apk",
  ),
  FEDORA(
    id = "fedora",
    displayName = "Fedora",
    versionTag = "41",
    baseDownloadMb = 320,
    baseDiskMb = 1280,
    badgeCode = "FD",
    tagline = "Modern RPM & DNF workstation",
  ),
  OPENSUSE(
    id = "opensuse",
    displayName = "openSUSE",
    versionTag = "Tumbleweed",
    baseDownloadMb = 290,
    baseDiskMb = 1180,
    badgeCode = "OS",
    tagline = "Rolling RPM & Zypper toolchain",
  ),
  VOID(
    id = "void",
    displayName = "Void Linux",
    versionTag = "Rolling",
    baseDownloadMb = 135,
    baseDiskMb = 520,
    badgeCode = "VD",
    tagline = "Independent XBPS rolling distribution",
  ),
  CUSTOM(
    id = "custom",
    displayName = "Custom Rootfs",
    versionTag = "User Archive",
    baseDownloadMb = 250,
    baseDiskMb = 900,
    badgeCode = "CU",
    tagline = "Custom URL or local rootfs tarball",
  );

  companion object {
    fun fromId(id: String): DistroOption =
      entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: CUSTOM
  }
}

data class DistroArchArchive(
  val abi: String,
  val url: String,
  val fileName: String,
  val sha256: String? = null,
  val sizeMb: Int? = null,
  val fallbackUrls: List<String> = emptyList(),
)

data class DistroCatalogEntry(
  val id: String,
  val displayName: String,
  val versionTag: String,
  val badgeCode: String,
  val tagline: String,
  val packageManager: String = "apt",
  val defaultShell: String = "/bin/bash",
  val desktopSupport: Set<String> = setOf("xfce", "lxde"),
  val baseDownloadMb: Int = 250,
  val baseDiskMb: Int = 900,
  val resolverType: String = "static",
  val resolverParam: String = "",
  val mirrors: List<String> = emptyList(),
  val supportedArchs: List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86_64"),
  val archives: Map<String, DistroArchArchive> = emptyMap(),
) {
  fun toLegacyDistroOption(): DistroOption = DistroOption.fromId(id)

  fun supportsDesktop(desktop: DesktopOption): Boolean {
    if (desktop == DesktopOption.NONE) return true
    return desktop.name.lowercase() in desktopSupport || desktopSupport.isNotEmpty()
  }
}

enum class DesktopOption(
  val displayName: String,
  val extraDownloadMb: Int,
  val extraDiskMb: Int,
) {
  NONE("None", extraDownloadMb = 0, extraDiskMb = 0),
  XFCE("XFCE", extraDownloadMb = 460, extraDiskMb = 1420),
  LXDE("LXDE", extraDownloadMb = 280, extraDiskMb = 860),
}

data class ExtraPackageOption(
  val id: String,
  val label: String,
)

val DefaultExtraPackages =
  listOf(
    ExtraPackageOption(id = "git", label = "git"),
    ExtraPackageOption(id = "python3", label = "python3"),
    ExtraPackageOption(id = "nmap", label = "nmap"),
    ExtraPackageOption(id = "curl", label = "curl"),
    ExtraPackageOption(id = "vim", label = "vim"),
  )

data class EnvironmentConfig(
  val distro: DistroOption = DistroOption.UBUNTU,
  val distroId: String = distro.id,
  val distroDisplayName: String = distro.displayName,
  val distroVersionTag: String = distro.versionTag,
  val distroBadgeCode: String = distro.badgeCode,
  val targetArch: String = "arm64-v8a",
  val name: String = "ubuntu-dev",
  val username: String = "dev",
  val password: String = "",
  val hostname: String = "linuxbox",
  val desktop: DesktopOption = DesktopOption.NONE,
  val extraPackages: Set<String> = setOf("git", "curl"),
  val customRootfsUrl: String = "",
  val customSha256: String = "",
)

data class LinuxEnvironment(
  val id: String,
  val name: String,
  val distro: DistroOption,
  val distroId: String = distro.id,
  val distroDisplayName: String = distro.displayName,
  val distroVersionTag: String = distro.versionTag,
  val distroBadgeCode: String = distro.badgeCode,
  val targetArch: String = "arm64-v8a",
  val customRootfsUrl: String = "",
  val customSha256: String = "",
  val status: EnvironmentStatus,
  val installStatus: EnvironmentInstallStatus = EnvironmentInstallStatus.NOT_INSTALLED,
  val desktop: DesktopOption,
  val username: String,
  val hostname: String,
  val diskUsageLabel: String,
  val uptimeLabel: String,
  val installed: Boolean = false,
) {
  val isReady: Boolean
    get() = installed && installStatus == EnvironmentInstallStatus.READY
}

fun formatMbSize(totalMb: Int): String {
  return if (totalMb >= 1000) {
    val gb = totalMb / 1024.0
    String.format("%.2f GB", gb)
  } else {
    "$totalMb MB"
  }
}

enum class DesktopResolutionPreset(val label: String) {
  RES_1280X720("1280x720"),
  RES_1600X900("1600x900"),
  RES_1920X1080("1920x1080"),
  AUTO("Auto"),
}

enum class AutoOpenTarget(val label: String) {
  TERMINAL("Terminal"),
  DESKTOP("Desktop"),
  NOTHING("Nothing"),
}

data class EnvironmentSettings(
  val name: String = "",
  val dnsServers: String = "1.1.1.1, 8.8.8.8",
  val desktopResolution: DesktopResolutionPreset = DesktopResolutionPreset.AUTO,
  val startupCommand: String = "",
  val autoOpenOnStart: AutoOpenTarget = AutoOpenTarget.NOTHING,
  val useRootChroot: Boolean = false,
)
