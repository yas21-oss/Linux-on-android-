package com.example.runtime

import java.io.File

data class RootCapabilityInfo(
  val isRootDetected: Boolean,
  val suBinaryPath: String?,
)

object RootCapabilityDetector {
  private val SU_CANDIDATES =
    listOf(
      "/system/bin/su",
      "/system/xbin/su",
      "/sbin/su",
      "/vendor/bin/su",
      "/su/bin/su",
      "/magisk/.core/bin/su",
    )

  fun detect(): RootCapabilityInfo {
    val fromKnown = SU_CANDIDATES.firstOrNull { path ->
      val f = File(path)
      f.exists() && f.isFile
    }
    if (fromKnown != null) {
      return RootCapabilityInfo(isRootDetected = true, suBinaryPath = fromKnown)
    }

    val pathDirs = System.getenv("PATH")?.split(':').orEmpty()
    val fromPath =
      pathDirs
        .map { File(it, "su") }
        .firstOrNull { it.exists() && it.isFile }
        ?.absolutePath
    return RootCapabilityInfo(
      isRootDetected = fromPath != null,
      suBinaryPath = fromPath,
    )
  }

  fun isRootAvailable(): Boolean = detect().isRootDetected
}
