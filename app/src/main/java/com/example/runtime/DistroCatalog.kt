package com.example.runtime

import android.os.Build
import com.example.model.DistroOption
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

data class ResolvedDistroArchive(
  val distro: DistroOption,
  val abi: String,
  val url: String,
  val fileName: String,
  val expectedSha256: String? = null,
)

object DistroCatalog {
  private const val USER_AGENT = "YAS-Android-LinuxManager/1.0"

  fun isDesktopOfficiallySupported(distro: DistroOption): Boolean =
    distro == DistroOption.UBUNTU || distro == DistroOption.DEBIAN

  fun primarySupportedAbi(): String =
    Build.SUPPORTED_ABIS?.firstOrNull()?.takeIf { it.isNotBlank() } ?: "arm64-v8a"

  @Throws(IOException::class)
  fun resolveOfficialArchive(
    client: OkHttpClient,
    distro: DistroOption,
    abi: String = primarySupportedAbi(),
  ): ResolvedDistroArchive {
    return when (distro) {
      DistroOption.UBUNTU -> resolveUbuntuBase2404(client, abi)
      DistroOption.DEBIAN -> resolveDebianBookworm(client, abi)
      DistroOption.ALPINE -> resolveAlpine320(client, abi)
      DistroOption.KALI -> resolveKaliCurrent(client, abi)
    }
  }

  private fun resolveUbuntuBase2404(
    client: OkHttpClient,
    abi: String,
  ): ResolvedDistroArchive {
    val ubuntuArch =
      when (abi) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a" -> "armhf"
        "x86_64" -> "amd64"
        else -> throw IOException("Unsupported ABI for Ubuntu Base: $abi")
      }
    val baseUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/"
    val sumsBody = fetchText(client, "${baseUrl}SHA256SUMS")
    val lineRegex = Regex("""^([0-9a-fA-F]{64})\s+\*?(ubuntu-base-24\.04(?:\.\d+)?-base-$ubuntuArch\.tar\.gz)$""")
    val match =
      sumsBody
        .lineSequence()
        .mapNotNull { line -> lineRegex.find(line.trim()) }
        .lastOrNull()
        ?: throw IOException("Could not locate Ubuntu 24.04 ($ubuntuArch) tarball in SHA256SUMS")

    val sha256 = match.groupValues[1].lowercase()
    val fileName = match.groupValues[2]
    return ResolvedDistroArchive(
      distro = DistroOption.UBUNTU,
      abi = abi,
      url = "$baseUrl$fileName",
      fileName = fileName,
      expectedSha256 = sha256,
    )
  }

  private fun resolveDebianBookworm(
    client: OkHttpClient,
    abi: String,
  ): ResolvedDistroArchive {
    return resolveLxcRootfs(
      client = client,
      distro = DistroOption.DEBIAN,
      distroPath = "debian/bookworm",
      abi = abi,
      filePrefix = "debian-bookworm",
    )
  }

  private fun resolveAlpine320(
    client: OkHttpClient,
    abi: String,
  ): ResolvedDistroArchive {
    val alpineArch =
      when (abi) {
        "arm64-v8a" -> "aarch64"
        "armeabi-v7a" -> "armv7"
        "x86_64" -> "x86_64"
        "x86" -> "x86"
        else -> throw IOException("Unsupported ABI for Alpine Linux: $abi")
      }
    val baseUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/$alpineArch/"
    val yaml = fetchText(client, "${baseUrl}latest-releases.yaml")
    val fileMatch =
      Regex("""file:\s*(alpine-minirootfs-3\.20\.\d+-$alpineArch\.tar\.gz)""").find(yaml)
        ?: throw IOException("Could not locate Alpine 3.20 minirootfs ($alpineArch) in latest-releases.yaml")
    val fileName = fileMatch.groupValues[1]
    val shaMatch =
      Regex("""file:\s*${Regex.escape(fileName)}[\s\S]*?sha256:\s*([0-9a-fA-F]{64})""").find(yaml)
    return ResolvedDistroArchive(
      distro = DistroOption.ALPINE,
      abi = abi,
      url = "$baseUrl$fileName",
      fileName = fileName,
      expectedSha256 = shaMatch?.groupValues?.getOrNull(1)?.lowercase(),
    )
  }

  private fun resolveKaliCurrent(
    client: OkHttpClient,
    abi: String,
  ): ResolvedDistroArchive {
    return resolveLxcRootfs(
      client = client,
      distro = DistroOption.KALI,
      distroPath = "kali/current",
      abi = abi,
      filePrefix = "kali-rolling",
    )
  }

  private fun resolveLxcRootfs(
    client: OkHttpClient,
    distro: DistroOption,
    distroPath: String,
    abi: String,
    filePrefix: String,
  ): ResolvedDistroArchive {
    val lxcArch =
      when (abi) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a" -> "armhf"
        "x86_64" -> "amd64"
        else -> throw IOException("Unsupported ABI for ${distro.displayName}: $abi")
      }
    val indexUrl = "https://images.linuxcontainers.org/images/$distroPath/$lxcArch/default/"
    val html = fetchText(client, indexUrl)
    val buildDir =
      parseLatestLxcBuildDir(html)
        ?: throw IOException("No build directory found at $indexUrl")
    val safeStamp = decodeBuildStamp(buildDir).replace(':', '-')
    val buildBaseUrl = "$indexUrl$buildDir/"
    val expectedSha =
      runCatching {
          val sumsBody = fetchText(client, "${buildBaseUrl}SHA256SUMS")
          parseSha256SumsForFile(sumsBody, "rootfs.tar.xz")
        }
        .getOrNull()
    return ResolvedDistroArchive(
      distro = distro,
      abi = abi,
      url = "${buildBaseUrl}rootfs.tar.xz",
      fileName = "$filePrefix-$lxcArch-$safeStamp.tar.xz",
      expectedSha256 = expectedSha,
    )
  }

  internal fun parseLatestLxcBuildDir(html: String): String? {
    val buildRegex = Regex("""href=["'](\d{8}_\d{2}(?::|%3[aA])\d{2})/?["']""")
    return buildRegex
      .findAll(html)
      .map { it.groupValues[1] }
      .maxByOrNull { decodeBuildStamp(it) }
  }

  internal fun parseSha256SumsForFile(sumsBody: String, fileName: String): String? {
    val lineRegex = Regex("""^([0-9a-fA-F]{64})\s+\*?${Regex.escape(fileName)}$""")
    return sumsBody
      .lineSequence()
      .mapNotNull { line -> lineRegex.find(line.trim())?.groupValues?.getOrNull(1)?.lowercase() }
      .firstOrNull()
  }

  private fun decodeBuildStamp(raw: String): String =
    raw.replace("%3A", ":").replace("%3a", ":")

  private fun fetchText(client: OkHttpClient, url: String): String {
    val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) {
        throw IOException("HTTP ${resp.code} while fetching $url")
      }
      return resp.body?.string() ?: throw IOException("Empty response body from $url")
    }
  }
}
