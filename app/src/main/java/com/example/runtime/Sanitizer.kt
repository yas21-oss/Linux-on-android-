package com.example.runtime

import java.io.File
import java.io.IOException
import java.net.URI

object Sanitizer {
  private val ENV_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,48}$")
  private val ALIAS_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,31}$")
  private val USERNAME_REGEX = Regex("^[a-z_][a-z0-9_-]{0,30}$")
  private val HOSTNAME_REGEX = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
  private val ALLOWED_SHELLS =
    setOf("/bin/bash", "/bin/zsh", "/bin/sh", "/bin/ash", "/usr/bin/bash", "/usr/bin/zsh")
  private val ALLOWED_ARCHS = setOf("arm64-v8a", "armeabi-v7a", "x86_64")
  private val IPV4_OR_IPV6_SIMPLE = Regex("^[0-9a-fA-F:.]{3,45}$")
  private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

  fun sanitizeEnvironmentId(raw: String): String {
    val trimmed = raw.trim()
    require(trimmed.matches(ENV_ID_REGEX)) { "Invalid environment id" }
    return trimmed
  }

  fun sanitizeAlias(raw: String): String {
    val cleaned =
      raw
        .trim()
        .lowercase()
        .replace(Regex("[^a-z0-9_-]+"), "-")
        .trim('-', '_')
        .take(32)
    val result = if (cleaned.isNotEmpty() && cleaned.first().isLetterOrDigit()) cleaned else "env"
    require(result.matches(ALIAS_REGEX)) { "Invalid environment alias" }
    return result
  }

  fun sanitizeUnixUsername(raw: String): String {
    val cleaned =
      raw
        .trim()
        .lowercase()
        .replace(Regex("[^a-z0-9_-]+"), "")
        .take(31)
    if (cleaned.isEmpty()) return "dev"
    val fixed =
      if (cleaned.first().isLetter() || cleaned.first() == '_') cleaned else "u$cleaned".take(31)
    return if (fixed.matches(USERNAME_REGEX)) fixed else "dev"
  }

  fun sanitizeHostname(raw: String): String {
    val cleaned =
      raw
        .trim()
        .lowercase()
        .replace(Regex("[^a-z0-9-]+"), "-")
        .trim('-')
        .take(63)
    return if (cleaned.matches(HOSTNAME_REGEX)) cleaned else "yas"
  }

  fun sanitizeShellPath(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed in ALLOWED_SHELLS) trimmed else "/bin/bash"
  }

  fun sanitizeTargetArch(raw: String, fallback: String = "arm64-v8a"): String {
    val trimmed = raw.trim()
    return if (trimmed in ALLOWED_ARCHS) trimmed else fallback
  }

  fun sanitizeOptionalHttpUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return ""
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "https" && scheme != "http") return ""
    return if (uri.host.isNullOrBlank()) "" else trimmed
  }

  fun sanitizeOptionalSha256(raw: String): String {
    val trimmed = raw.trim().lowercase()
    return if (trimmed.matches(SHA256_REGEX)) trimmed else ""
  }

  fun sanitizeDnsServers(raw: String): List<String> {
    val parsed =
      raw
        .split(',', ';', ' ', '\n', '\t')
        .map { it.trim() }
        .filter { it.matches(IPV4_OR_IPV6_SIMPLE) }
        .distinct()
    return parsed.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
  }

  fun shellSingleQuote(value: String): String =
    "'" + value.replace("'", "'\"'\"'") + "'"

  /**
   * Resolves [untrustedRelativePath] inside [baseDir] and throws [SecurityException] if any segment
   * attempts path traversal outside [baseDir].
   */
  @Throws(SecurityException::class, IOException::class)
  fun resolveSafeChild(baseDir: File, untrustedRelativePath: String): File {
    if (untrustedRelativePath.indexOf('\u0000') >= 0) {
      throw SecurityException("Archive entry contains null byte")
    }
    val normalized =
      untrustedRelativePath
        .replace('\\', '/')
        .trim()
        .trimStart('/')
        .removePrefix("./")

    if (normalized.isEmpty() || normalized == ".") {
      return baseDir.canonicalFile
    }

    val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
    if (segments.any { it == ".." }) {
      throw SecurityException("Path traversal detected in entry: $untrustedRelativePath")
    }

    val canonicalBase = baseDir.canonicalFile
    val candidate = File(canonicalBase, segments.joinToString(File.separator)).canonicalFile
    val basePath = canonicalBase.path
    val candidatePath = candidate.path

    val isInside =
      candidatePath == basePath ||
        candidatePath.startsWith(basePath.trimEnd(File.separatorChar) + File.separatorChar)
    if (!isInside) {
      throw SecurityException("Resolved path escapes rootfs boundary: $untrustedRelativePath")
    }
    return candidate
  }

  /**
   * Validates that a symlink [linkTarget] anchored at [linkParentDir] does not resolve outside
   * [rootfsDir] when evaluated as a relative path. Absolute symlink targets inside Linux rootfs
   * (like `/bin/busybox` or `/usr/lib/...`) stay scoped inside proot, but null bytes are rejected.
   */
  fun validateSymlinkTarget(rootfsDir: File, linkParentDir: File, linkTarget: String): Boolean {
    if (linkTarget.isEmpty() || linkTarget.indexOf('\u0000') >= 0) return false
    if (linkTarget.startsWith("/")) {
      return !linkTarget.contains('\n') && !linkTarget.contains('\r')
    }
    val canonicalBase = rootfsDir.canonicalFile
    val resolved = File(linkParentDir.canonicalFile, linkTarget).canonicalFile
    val basePath = canonicalBase.path.trimEnd(File.separatorChar) + File.separatorChar
    return resolved.path == canonicalBase.path || resolved.path.startsWith(basePath)
  }
}
