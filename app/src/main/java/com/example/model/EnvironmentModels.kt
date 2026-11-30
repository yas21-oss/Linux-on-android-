package com.example.model

enum class EnvironmentStatus(val label: String) {
  RUNNING("Running"),
  STOPPED("Stopped"),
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
    tagline = "General development & tooling",
  ),
  ALPINE(
    id = "alpine",
    displayName = "Alpine Linux",
    versionTag = "3.20",
    baseDownloadMb = 42,
    baseDiskMb = 180,
    badgeCode = "AL",
    tagline = "Minimal lightweight rootfs",
  ),
  DEBIAN(
    id = "debian",
    displayName = "Debian",
    versionTag = "12 Bookworm",
    baseDownloadMb = 240,
    baseDiskMb = 890,
    badgeCode = "DB",
    tagline = "Stable upstream packages",
  ),
  KALI(
    id = "kali",
    displayName = "Kali Linux",
    versionTag = "Rolling",
    baseDownloadMb = 480,
    baseDiskMb = 1850,
    badgeCode = "KL",
    tagline = "Security & auditing toolkit",
  );

  companion object {
    fun fromId(id: String): DistroOption = entries.firstOrNull { it.id == id } ?: UBUNTU
  }
}

enum class DesktopOption(
  val displayName: String,
  val extraDownloadMb: Int,
  val extraDiskMb: Int,
) {
  NONE("None", extraDownloadMb = 0, extraDiskMb = 0),
  XFCE("XFCE", extraDownloadMb = 460, extraDiskMb = 1420),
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
  val name: String = "ubuntu-dev",
  val username: String = "dev",
  val password: String = "",
  val hostname: String = "linuxbox",
  val desktop: DesktopOption = DesktopOption.NONE,
  val extraPackages: Set<String> = setOf("git", "curl"),
)

data class LinuxEnvironment(
  val id: String,
  val name: String,
  val distro: DistroOption,
  val status: EnvironmentStatus,
  val desktop: DesktopOption,
  val username: String,
  val hostname: String,
  val diskUsageLabel: String,
  val uptimeLabel: String,
  val installed: Boolean = false,
)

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
)
