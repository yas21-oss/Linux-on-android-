package com.example.runtime

import android.content.Context
import android.os.Build
import com.example.logging.AppLogger
import java.io.File

sealed interface ProotBinaryStatus {
  val nativeLibDir: String
  val supportedAbis: List<String>
  val hasTermuxPtyNativeLib: Boolean

  val primaryAbi: String
    get() = supportedAbis.firstOrNull() ?: "arm64-v8a"

  data class Ready(
    override val nativeLibDir: String,
    override val supportedAbis: List<String>,
    val prootBinary: File,
    val prootLoaderBinary: File,
    val tallocLibrary: File,
    val shmemLibrary: File,
    override val hasTermuxPtyNativeLib: Boolean,
  ) : ProotBinaryStatus

  data class Missing(
    override val nativeLibDir: String,
    override val supportedAbis: List<String>,
    val missingFiles: List<String>,
    val presentFiles: List<String>,
    val expectedJniLibsPaths: List<String>,
    override val hasTermuxPtyNativeLib: Boolean,
  ) : ProotBinaryStatus {
    fun toErrorMessage(): String {
      val abi = primaryAbi
      val missingList = missingFiles.joinToString(", ")
      return "Missing bundled PRoot native binaries ($missingList) in $nativeLibDir for ABI '$abi'. " +
        "Place prebuilt binaries under app/src/main/jniLibs/$abi/ and rebuild the APK."
    }
  }
}

object ProotBinaryResolver {
  const val LIB_PROOT = "libproot.so"
  const val LIB_PROOT_LOADER = "libproot-loader.so"
  const val LIB_TALLOC = "libtalloc.so"
  const val LIB_ANDROID_SHMEM = "libandroid-shmem.so"
  const val LIB_TERMUX = "libtermux.so"

  val REQUIRED_PROOT_FILES =
    listOf(LIB_PROOT, LIB_PROOT_LOADER, LIB_TALLOC, LIB_ANDROID_SHMEM)

  fun resolve(context: Context): ProotBinaryStatus {
    val appInfo = context.applicationInfo
    val nativeDir = appInfo.nativeLibraryDir?.let(::File) ?: File(context.filesDir, "missing-native-lib")
    val abis = Build.SUPPORTED_ABIS?.toList().orEmpty().ifEmpty { listOf("arm64-v8a") }
    return resolveFromDirectory(nativeDir, abis)
  }

  fun resolveFromDirectory(nativeDir: File, supportedAbis: List<String>): ProotBinaryStatus {
    val abis = supportedAbis.ifEmpty { listOf("arm64-v8a") }
    val primaryAbi = abis.first()
    val proot = File(nativeDir, LIB_PROOT)
    val loader = File(nativeDir, LIB_PROOT_LOADER)
    val talloc = File(nativeDir, LIB_TALLOC)
    val shmem = File(nativeDir, LIB_ANDROID_SHMEM)
    val termux = File(nativeDir, LIB_TERMUX)

    val checks =
      listOf(
        LIB_PROOT to proot,
        LIB_PROOT_LOADER to loader,
        LIB_TALLOC to talloc,
        LIB_ANDROID_SHMEM to shmem,
      )
    val missing = checks.filter { (_, file) -> !file.exists() || !file.isFile }.map { it.first }
    val present = checks.filter { (_, file) -> file.exists() && file.isFile }.map { it.first }
    val hasTermuxLib = termux.exists() && termux.isFile

    return if (missing.isEmpty()) {
      AppLogger.debug(
        "ProotResolver",
        "Resolved all PRoot binaries in ${nativeDir.absolutePath} (abi=$primaryAbi, termuxLib=$hasTermuxLib)",
      )
      ProotBinaryStatus.Ready(
        nativeLibDir = nativeDir.absolutePath,
        supportedAbis = abis,
        prootBinary = proot,
        prootLoaderBinary = loader,
        tallocLibrary = talloc,
        shmemLibrary = shmem,
        hasTermuxPtyNativeLib = hasTermuxLib,
      )
    } else {
      val expectedPaths = missing.map { fileName -> "app/src/main/jniLibs/$primaryAbi/$fileName" }
      AppLogger.warn(
        "ProotResolver",
        "Missing PRoot binaries (${missing.joinToString(", ")}) in ${nativeDir.absolutePath} for ABI=$primaryAbi",
      )
      ProotBinaryStatus.Missing(
        nativeLibDir = nativeDir.absolutePath,
        supportedAbis = abis,
        missingFiles = missing,
        presentFiles = present,
        expectedJniLibsPaths = expectedPaths,
        hasTermuxPtyNativeLib = hasTermuxLib,
      )
    }
  }
}
