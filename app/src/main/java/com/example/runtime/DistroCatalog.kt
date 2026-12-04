package com.example.runtime

import android.content.Context
import android.os.Build
import com.example.logging.AppLogger
import com.example.model.DistroArchArchive
import com.example.model.DistroCatalogEntry
import com.example.model.DistroOption
import java.io.IOException
import java.net.URI
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class ResolvedDistroArchive(
  val distro: DistroOption,
  val distroId: String = distro.id,
  val abi: String,
  val url: String,
  val fileName: String,
  val expectedSha256: String? = null,
  val mirrorUrls: List<String> = listOf(url),
)

object DistroCatalog {
  private const val USER_AGENT = "YAS-Android-LinuxManager/1.0"
  private const val ASSET_FILE = "distros.json"

  val ALPINE_MIRRORS =
    listOf(
      "https://dl-cdn.alpinelinux.org/alpine/",
      "https://mirrors.edge.kernel.org/alpine/",
      "https://mirror.leaseweb.com/alpine/",
    )

  val LXC_MIRRORS =
    listOf(
      "https://images.linuxcontainers.org/images/",
      "https://uk.images.linuxcontainers.org/images/",
      "https://us.images.linuxcontainers.org/images/",
    )

  val UBUNTU_MIRRORS =
    listOf(
      "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/",
      "https://old-releases.ubuntu.com/releases/ubuntu-base/releases/24.04/release/",
    )

  @Volatile private var cachedEntries: List<DistroCatalogEntry>? = null

  fun loadCatalog(context: Context? = null): List<DistroCatalogEntry> {
    cachedEntries?.let { if (it.isNotEmpty()) return it }
    val loadedFromAsset =
      if (context != null) {
        runCatching {
            context.applicationContext.assets.open(ASSET_FILE).bufferedReader().use { it.readText() }
          }
          .mapCatching { parseCatalogJson(it) }
          .onFailure { AppLogger.warn("DistroCatalog", "Failed reading $ASSET_FILE: ${it.message}") }
          .getOrNull()
      } else {
        null
      }
    val resolved = loadedFromAsset?.takeIf { it.isNotEmpty() } ?: defaultCatalogEntries()
    if (context != null && loadedFromAsset != null && loadedFromAsset.isNotEmpty()) {
      cachedEntries = resolved
    }
    return resolved
  }

  fun findEntry(context: Context? = null, distroId: String): DistroCatalogEntry? {
    val cleanId = distroId.trim()
    return loadCatalog(context).firstOrNull { it.id.equals(cleanId, ignoreCase = true) }
  }

  fun parseCatalogJson(rawJson: String): List<DistroCatalogEntry> {
    val root = JSONObject(rawJson)
    val array = root.optJSONArray("distros") ?: JSONArray()
    val list = ArrayList<DistroCatalogEntry>(array.length())
    for (i in 0 until array.length()) {
      val obj = array.optJSONObject(i) ?: continue
      val id = obj.optString("id").trim()
      val name = obj.optString("name").trim()
      if (id.isEmpty() || name.isEmpty()) continue

      val desktopArr = obj.optJSONArray("desktopSupport")
      val desktopSupport =
        if (desktopArr != null) {
          (0 until desktopArr.length()).mapNotNull { desktopArr.optString(it)?.lowercase()?.trim() }.toSet()
        } else {
          setOf("xfce", "lxde")
        }

      val archArr = obj.optJSONArray("supportedArchs")
      val supportedArchs =
        if (archArr != null && archArr.length() > 0) {
          (0 until archArr.length()).mapNotNull { archArr.optString(it)?.trim()?.takeIf { s -> s.isNotEmpty() } }
        } else {
          listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

      val mirrorsArr = obj.optJSONArray("mirrors")
      val mirrors =
        if (mirrorsArr != null) {
          (0 until mirrorsArr.length()).mapNotNull { mirrorsArr.optString(it)?.trim()?.takeIf { s -> s.isNotEmpty() } }
        } else {
          emptyList()
        }

      val archivesObj = obj.optJSONObject("archives")
      val archives = LinkedHashMap<String, DistroArchArchive>()
      if (archivesObj != null) {
        val keys = archivesObj.keys()
        while (keys.hasNext()) {
          val abi = keys.next()
          val archJson = archivesObj.optJSONObject(abi) ?: continue
          val url = archJson.optString("url").trim()
          if (url.isNotEmpty()) {
            val fileName =
              archJson.optString("fileName").trim().ifEmpty { inferArchiveFileName(id, abi, url) }
            val sha = archJson.optString("sha256").trim().takeIf { it.isNotEmpty() && it != "null" }
            val sizeMb = if (archJson.has("sizeMb") && !archJson.isNull("sizeMb")) archJson.optInt("sizeMb") else null
            val fbArr = archJson.optJSONArray("fallbackUrls")
            val fallbacks =
              if (fbArr != null) {
                (0 until fbArr.length()).mapNotNull { fbArr.optString(it)?.trim()?.takeIf { s -> s.isNotEmpty() } }
              } else {
                emptyList()
              }
            archives[abi] =
              DistroArchArchive(
                abi = abi,
                url = url,
                fileName = fileName,
                sha256 = sha,
                sizeMb = sizeMb,
                fallbackUrls = fallbacks,
              )
          }
        }
      }

      list.add(
        DistroCatalogEntry(
          id = id,
          displayName = name,
          versionTag = obj.optString("versionTag", "Latest"),
          badgeCode = obj.optString("badgeCode", id.take(2).uppercase()),
          tagline = obj.optString("tagline", ""),
          packageManager = obj.optString("packageManager", "apt"),
          defaultShell = obj.optString("defaultShell", "/bin/bash"),
          desktopSupport = desktopSupport,
          baseDownloadMb = obj.optInt("baseDownloadMb", 250),
          baseDiskMb = obj.optInt("baseDiskMb", 900),
          resolverType = obj.optString("resolverType", "static"),
          resolverParam = obj.optString("resolverParam", ""),
          mirrors = mirrors,
          supportedArchs = supportedArchs,
          archives = archives,
        )
      )
    }
    return list
  }

  fun isDesktopOfficiallySupported(distro: DistroOption, context: Context? = null): Boolean {
    val entry = findEntry(context, distro.id)
    if (entry != null) return entry.desktopSupport.isNotEmpty()
    return distro != DistroOption.CUSTOM
  }

  fun preferredHostAbis(): List<String> {
    val raw = Build.SUPPORTED_ABIS?.toList().orEmpty()
    val ordered = LinkedHashSet<String>()
    if ("arm64-v8a" in raw) ordered.add("arm64-v8a")
    if ("armeabi-v7a" in raw) ordered.add("armeabi-v7a")
    raw.forEach { if (it.isNotBlank()) ordered.add(it) }
    if (ordered.isEmpty()) {
      ordered.add("arm64-v8a")
      ordered.add("armeabi-v7a")
    }
    return ordered.toList()
  }

  fun primarySupportedAbi(): String = preferredHostAbis().first()

  fun availableGuestArchs(): List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

  @Throws(IOException::class)
  fun resolveArchive(
    client: OkHttpClient,
    distroId: String,
    abi: String = primarySupportedAbi(),
    customUrl: String? = null,
    customSha256: String? = null,
    context: Context? = null,
  ): ResolvedDistroArchive {
    val trimmedCustom = customUrl?.trim().orEmpty()
    if (trimmedCustom.isNotEmpty()) {
      return resolveCustomUrl(
        distroId = distroId,
        abi = abi,
        customUrl = trimmedCustom,
        customSha256 = customSha256,
      )
    }

    val entry = findEntry(context, distroId)
    if (entry != null) {
      val staticArch = entry.archives[abi]
      if (entry.resolverType.equals("static", ignoreCase = true)) {
        if (staticArch != null) {
          val allUrls = (listOf(staticArch.url) + staticArch.fallbackUrls).distinct()
          return ResolvedDistroArchive(
            distro = entry.toLegacyDistroOption(),
            distroId = entry.id,
            abi = abi,
            url = allUrls.first(),
            fileName = staticArch.fileName,
            expectedSha256 = staticArch.sha256,
            mirrorUrls = allUrls,
          )
        }
        throw IOException("No archive URL configured in distros.json for ${entry.displayName} ($abi)")
      }

      return when (entry.resolverType.lowercase()) {
        "ubuntu_base" ->
          resolveUbuntuBase2404(
            client = client,
            abi = abi,
            distroId = entry.id,
            mirrors = entry.mirrors.ifEmpty { UBUNTU_MIRRORS },
          )
        "alpine" ->
          resolveAlpine320(
            client = client,
            abi = abi,
            distroId = entry.id,
            mirrors = entry.mirrors.ifEmpty { ALPINE_MIRRORS },
          )
        "arch" -> {
          if (staticArch != null) {
            val allUrls = (listOf(staticArch.url) + staticArch.fallbackUrls).distinct()
            ResolvedDistroArchive(
              distro = entry.toLegacyDistroOption(),
              distroId = entry.id,
              abi = abi,
              url = allUrls.first(),
              fileName = staticArch.fileName,
              expectedSha256 = staticArch.sha256,
              mirrorUrls = allUrls,
            )
          } else {
            resolveLxcRootfs(
              client = client,
              distro = entry.toLegacyDistroOption(),
              distroId = entry.id,
              distroPath = entry.resolverParam.ifBlank { "archlinux/current" },
              abi = abi,
              filePrefix = "archlinux-current",
              mirrors = entry.mirrors.ifEmpty { LXC_MIRRORS },
            )
          }
        }
        "lxc" ->
          resolveLxcRootfs(
            client = client,
            distro = entry.toLegacyDistroOption(),
            distroId = entry.id,
            distroPath = entry.resolverParam,
            abi = abi,
            filePrefix = entry.id,
            mirrors = entry.mirrors.ifEmpty { LXC_MIRRORS },
          )
        else -> {
          if (staticArch != null) {
            val allUrls = (listOf(staticArch.url) + staticArch.fallbackUrls).distinct()
            ResolvedDistroArchive(
              distro = entry.toLegacyDistroOption(),
              distroId = entry.id,
              abi = abi,
              url = allUrls.first(),
              fileName = staticArch.fileName,
              expectedSha256 = staticArch.sha256,
              mirrorUrls = allUrls,
            )
          } else {
            throw IOException("Unsupported resolver '${entry.resolverType}' for ${entry.displayName}")
          }
        }
      }
    }

    return resolveOfficialArchive(client, DistroOption.fromId(distroId), abi)
  }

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
      DistroOption.ARCH -> resolveArchive(client, DistroOption.ARCH.id, abi)
      DistroOption.FEDORA -> resolveLxcRootfs(client, distro, distro.id, "fedora/41", abi, "fedora-41")
      DistroOption.OPENSUSE -> resolveLxcRootfs(client, distro, distro.id, "opensuse/tumbleweed", abi, "opensuse")
      DistroOption.VOID -> resolveLxcRootfs(client, distro, distro.id, "voidlinux/current", abi, "void")
      DistroOption.CUSTOM -> throw IOException("Custom rootfs requires a valid HTTPS archive URL or local tarball.")
    }
  }

  @Throws(IOException::class)
  fun resolveCustomUrl(
    distroId: String,
    abi: String,
    customUrl: String,
    customSha256: String? = null,
  ): ResolvedDistroArchive {
    val trimmed = customUrl.trim()
    val parsed = runCatching { URI(trimmed) }.getOrNull()
      ?: throw IOException("Invalid custom rootfs URL")
    val scheme = parsed.scheme?.lowercase().orEmpty()
    if (scheme != "https" && scheme != "http") {
      throw IOException("Custom rootfs URL must use https:// (or http:// for LAN mirrors)")
    }
    val fileName = inferArchiveFileName(distroId.ifBlank { "custom" }, abi, trimmed)
    val cleanSha = customSha256?.trim()?.lowercase()?.takeIf { it.matches(Regex("^[0-9a-f]{64}$")) }
    return ResolvedDistroArchive(
      distro = DistroOption.fromId(distroId),
      distroId = distroId.ifBlank { DistroOption.CUSTOM.id },
      abi = abi,
      url = trimmed,
      fileName = fileName,
      expectedSha256 = cleanSha,
      mirrorUrls = listOf(trimmed),
    )
  }

  private fun inferArchiveFileName(distroId: String, abi: String, url: String): String {
    val pathSegment = runCatching { URI(url).path?.substringAfterLast('/') }.getOrNull().orEmpty()
    val safeSegment = pathSegment.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    if (safeSegment.endsWith(".tar.gz", true) ||
      safeSegment.endsWith(".tgz", true) ||
      safeSegment.endsWith(".tar.xz", true) ||
      safeSegment.endsWith(".txz", true) ||
      safeSegment.endsWith(".tar", true)
    ) {
      return "${distroId}_${abi}_$safeSegment"
    }
    return "${distroId}_${abi}_rootfs.tar.xz"
  }

  private fun resolveUbuntuBase2404(
    client: OkHttpClient,
    abi: String,
    distroId: String = DistroOption.UBUNTU.id,
    mirrors: List<String> = UBUNTU_MIRRORS,
  ): ResolvedDistroArchive {
    val ubuntuArch =
      when (abi) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a" -> "armhf"
        "x86_64" -> "amd64"
        else -> throw IOException("Unsupported ABI for Ubuntu Base: $abi")
      }
    val cleanMirrors = mirrors.map { it.trimEnd('/') + "/" }.distinct().ifEmpty { UBUNTU_MIRRORS }
    var lastErr: Throwable? = null
    for ((idx, baseUrl) in cleanMirrors.withIndex()) {
      try {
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
        val orderedMirrors =
          (listOf(baseUrl) + cleanMirrors.filterNot { it == baseUrl }).map { "$it$fileName" }
        return ResolvedDistroArchive(
          distro = DistroOption.UBUNTU,
          distroId = distroId,
          abi = abi,
          url = orderedMirrors.first(),
          fileName = fileName,
          expectedSha256 = sha256,
          mirrorUrls = orderedMirrors,
        )
      } catch (t: Throwable) {
        lastErr = t
        AppLogger.warn("DistroCatalog", "Ubuntu mirror ${idx + 1}/${cleanMirrors.size} failed ($baseUrl): ${t.message}")
      }
    }
    throw IOException("All Ubuntu mirrors failed: ${lastErr?.message}", lastErr)
  }

  private fun resolveDebianBookworm(
    client: OkHttpClient,
    abi: String,
  ): ResolvedDistroArchive {
    return resolveLxcRootfs(
      client = client,
      distro = DistroOption.DEBIAN,
      distroId = DistroOption.DEBIAN.id,
      distroPath = "debian/bookworm",
      abi = abi,
      filePrefix = "debian-bookworm",
    )
  }

  private fun resolveAlpine320(
    client: OkHttpClient,
    abi: String,
    distroId: String = DistroOption.ALPINE.id,
    mirrors: List<String> = ALPINE_MIRRORS,
  ): ResolvedDistroArchive {
    val alpineArch =
      when (abi) {
        "arm64-v8a" -> "aarch64"
        "armeabi-v7a" -> "armv7"
        "x86_64" -> "x86_64"
        "x86" -> "x86"
        else -> throw IOException("Unsupported ABI for Alpine Linux: $abi")
      }
    val cleanMirrors = mirrors.map { it.trimEnd('/') + "/" }.distinct().ifEmpty { ALPINE_MIRRORS }
    val relPath = "v3.20/releases/$alpineArch/"
    var lastErr: Throwable? = null

    for ((idx, mirrorRoot) in cleanMirrors.withIndex()) {
      val baseUrl = "$mirrorRoot$relPath"
      try {
        val yaml = fetchText(client, "${baseUrl}latest-releases.yaml")
        val fileMatch =
          Regex("""file:\s*(alpine-minirootfs-3\.20\.\d+-$alpineArch\.tar\.gz)""").find(yaml)
            ?: throw IOException("Could not locate Alpine 3.20 minirootfs ($alpineArch) in latest-releases.yaml")
        val fileName = fileMatch.groupValues[1]
        val shaMatch =
          Regex("""file:\s*${Regex.escape(fileName)}[\s\S]*?sha256:\s*([0-9a-fA-F]{64})""").find(yaml)
        val orderedMirrors =
          (listOf(mirrorRoot) + cleanMirrors.filterNot { it == mirrorRoot }).map { "$it$relPath$fileName" }
        AppLogger.info(
          "DistroCatalog",
          "Alpine 3.20 ($alpineArch) resolved via mirror ${idx + 1}/${cleanMirrors.size}: ${orderedMirrors.first()}",
        )
        return ResolvedDistroArchive(
          distro = DistroOption.ALPINE,
          distroId = distroId,
          abi = abi,
          url = orderedMirrors.first(),
          fileName = fileName,
          expectedSha256 = shaMatch?.groupValues?.getOrNull(1)?.lowercase(),
          mirrorUrls = orderedMirrors,
        )
      } catch (t: Throwable) {
        lastErr = t
        AppLogger.warn("DistroCatalog", "Alpine mirror ${idx + 1}/${cleanMirrors.size} failed ($mirrorRoot): ${t.message}")
      }
    }
    throw IOException("All Alpine mirrors failed: ${lastErr?.message}", lastErr)
  }

  private fun resolveKaliCurrent(
    client: OkHttpClient,
    abi: String,
  ): ResolvedDistroArchive {
    return resolveLxcRootfs(
      client = client,
      distro = DistroOption.KALI,
      distroId = DistroOption.KALI.id,
      distroPath = "kali/current",
      abi = abi,
      filePrefix = "kali-rolling",
    )
  }

  private fun resolveLxcRootfs(
    client: OkHttpClient,
    distro: DistroOption,
    distroId: String,
    distroPath: String,
    abi: String,
    filePrefix: String,
    mirrors: List<String> = LXC_MIRRORS,
  ): ResolvedDistroArchive {
    val lxcArch =
      when (abi) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a" -> "armhf"
        "x86_64" -> "amd64"
        else -> throw IOException("Unsupported ABI for ${distro.displayName}: $abi")
      }
    val cleanMirrors = mirrors.map { it.trimEnd('/') + "/" }.distinct().ifEmpty { LXC_MIRRORS }
    val relDir = "$distroPath/$lxcArch/default/"
    var lastErr: Throwable? = null

    for ((idx, mirrorRoot) in cleanMirrors.withIndex()) {
      val indexUrl = "$mirrorRoot$relDir"
      try {
        val html = fetchText(client, indexUrl)
        val buildDir =
          parseLatestLxcBuildDir(html)
            ?: throw IOException("No build directory found at $indexUrl")
        val safeStamp = decodeBuildStamp(buildDir).replace(':', '-')
        val buildRelPath = "$relDir$buildDir/rootfs.tar.xz"
        val buildBaseUrl = "$indexUrl$buildDir/"
        val expectedSha =
          runCatching {
              val sumsBody = fetchText(client, "${buildBaseUrl}SHA256SUMS")
              parseSha256SumsForFile(sumsBody, "rootfs.tar.xz")
            }
            .getOrNull()
        val orderedMirrors =
          (listOf(mirrorRoot) + cleanMirrors.filterNot { it == mirrorRoot }).map { "$it$buildRelPath" }
        return ResolvedDistroArchive(
          distro = distro,
          distroId = distroId,
          abi = abi,
          url = orderedMirrors.first(),
          fileName = "$filePrefix-$lxcArch-$safeStamp.tar.xz",
          expectedSha256 = expectedSha,
          mirrorUrls = orderedMirrors,
        )
      } catch (t: Throwable) {
        lastErr = t
        AppLogger.warn("DistroCatalog", "LXC mirror ${idx + 1}/${cleanMirrors.size} failed ($indexUrl): ${t.message}")
      }
    }
    throw IOException("All LXC mirrors failed for ${distro.displayName}: ${lastErr?.message}", lastErr)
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

  private fun defaultCatalogEntries(): List<DistroCatalogEntry> =
    listOf(
      DistroCatalogEntry(
        id = "ubuntu",
        displayName = "Ubuntu",
        versionTag = "24.04 LTS",
        badgeCode = "UB",
        tagline = "General development & APT tooling",
        packageManager = "apt",
        defaultShell = "/bin/bash",
        baseDownloadMb = 310,
        baseDiskMb = 1150,
        resolverType = "ubuntu_base",
        resolverParam = "24.04",
        mirrors = UBUNTU_MIRRORS,
      ),
      DistroCatalogEntry(
        id = "debian",
        displayName = "Debian",
        versionTag = "12 Bookworm",
        badgeCode = "DB",
        tagline = "Stable upstream APT packages",
        packageManager = "apt",
        defaultShell = "/bin/bash",
        baseDownloadMb = 240,
        baseDiskMb = 890,
        resolverType = "lxc",
        resolverParam = "debian/bookworm",
        mirrors = LXC_MIRRORS,
      ),
      DistroCatalogEntry(
        id = "kali",
        displayName = "Kali Linux",
        versionTag = "Rolling",
        badgeCode = "KL",
        tagline = "Security & auditing toolkit",
        packageManager = "apt",
        defaultShell = "/bin/bash",
        baseDownloadMb = 480,
        baseDiskMb = 1850,
        resolverType = "lxc",
        resolverParam = "kali/current",
        mirrors = LXC_MIRRORS,
      ),
      DistroCatalogEntry(
        id = "arch",
        displayName = "Arch Linux ARM",
        versionTag = "Rolling",
        badgeCode = "AR",
        tagline = "Rolling release with pacman",
        packageManager = "pacman",
        defaultShell = "/bin/bash",
        baseDownloadMb = 360,
        baseDiskMb = 1350,
        resolverType = "arch",
        resolverParam = "archlinux/current",
        archives =
          mapOf(
            "arm64-v8a" to
              DistroArchArchive(
                abi = "arm64-v8a",
                url = "https://fl.us.mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz",
                fileName = "ArchLinuxARM-aarch64-latest.tar.gz",
                sizeMb = 390,
                fallbackUrls =
                  listOf(
                    "https://eu.mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz",
                    "https://mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz",
                  ),
              ),
            "armeabi-v7a" to
              DistroArchArchive(
                abi = "armeabi-v7a",
                url = "https://fl.us.mirror.archlinuxarm.org/os/ArchLinuxARM-armv7-latest.tar.gz",
                fileName = "ArchLinuxARM-armv7-latest.tar.gz",
                sizeMb = 340,
                fallbackUrls =
                  listOf(
                    "https://eu.mirror.archlinuxarm.org/os/ArchLinuxARM-armv7-latest.tar.gz",
                    "https://mirror.archlinuxarm.org/os/ArchLinuxARM-armv7-latest.tar.gz",
                  ),
              ),
          ),
      ),
      DistroCatalogEntry(
        id = "alpine",
        displayName = "Alpine Linux",
        versionTag = "3.20",
        badgeCode = "AL",
        tagline = "Minimal musl rootfs with apk",
        packageManager = "apk",
        defaultShell = "/bin/sh",
        baseDownloadMb = 42,
        baseDiskMb = 180,
        resolverType = "alpine",
        resolverParam = "v3.20",
        mirrors = ALPINE_MIRRORS,
      ),
      DistroCatalogEntry(
        id = "fedora",
        displayName = "Fedora",
        versionTag = "41",
        badgeCode = "FD",
        tagline = "Modern RPM & DNF workstation",
        packageManager = "dnf",
        defaultShell = "/bin/bash",
        baseDownloadMb = 320,
        baseDiskMb = 1280,
        resolverType = "lxc",
        resolverParam = "fedora/41",
        mirrors = LXC_MIRRORS,
        supportedArchs = listOf("arm64-v8a", "x86_64"),
      ),
      DistroCatalogEntry(
        id = "opensuse",
        displayName = "openSUSE",
        versionTag = "Tumbleweed",
        badgeCode = "OS",
        tagline = "Rolling RPM & Zypper toolchain",
        packageManager = "zypper",
        defaultShell = "/bin/bash",
        baseDownloadMb = 290,
        baseDiskMb = 1180,
        resolverType = "lxc",
        resolverParam = "opensuse/tumbleweed",
        mirrors = LXC_MIRRORS,
        supportedArchs = listOf("arm64-v8a", "x86_64"),
      ),
      DistroCatalogEntry(
        id = "void",
        displayName = "Void Linux",
        versionTag = "Rolling",
        badgeCode = "VD",
        tagline = "Independent XBPS rolling distribution",
        packageManager = "xbps",
        defaultShell = "/bin/sh",
        baseDownloadMb = 135,
        baseDiskMb = 520,
        resolverType = "lxc",
        resolverParam = "voidlinux/current",
        mirrors = LXC_MIRRORS,
      ),
    )
}
