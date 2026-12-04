package com.example.runtime

import android.content.Context
import android.os.Build
import com.example.logging.AppLogger
import java.io.File

sealed interface ProotBinaryStatus {
  val nativeLibDir: String
  val supportedAbis: List<String>
  val hasTermuxPtyNativeLib: Boolean
  val qemuBinaries: Map<String, File>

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
    override val qemuBinaries: Map<String, File> = emptyMap(),
  ) : ProotBinaryStatus {
    fun requiresQemuFor(guestArch: String): Boolean =
      ProotBinaryResolver.requiresQemu(supportedAbis, guestArch)

    fun qemuBinaryFor(guestArch: String): File? = qemuBinaries[guestArch]
  }

  data class Missing(
    override val nativeLibDir: String,
    override val supportedAbis: List<String>,
    val missingFiles: List<String>,
    val presentFiles: List<String>,
    val expectedJniLibsPaths: List<String>,
    override val hasTermuxPtyNativeLib: Boolean,
    override val qemuBinaries: Map<String, File> = emptyMap(),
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

  private val QEMU_LIB_MAP =
    mapOf(
      "x86_64" to "libqemu-x86_64.so",
      "armeabi-v7a" to "libqemu-arm.so",
      "arm64-v8a" to "libqemu-aarch64.so",
    )

  val REQUIRED_PROOT_FILES =
    listOf(LIB_PROOT, LIB_PROOT_LOADER, LIB_TALLOC, LIB_ANDROID_SHMEM)

  fun orderedHostAbis(): List<String> {
    val raw = Build.SUPPORTED_ABIS?.toList().orEmpty()
    val ordered = LinkedHashSet<String>()
    if ("arm64-v8a" in raw) ordered.add("arm64-v8a")
    if ("armeabi-v7a" in raw) ordered.add("armeabi-v7a")
    raw.forEach { if (it.isNotBlank()) ordered.add(it) }
    if (ordered.isEmpty()) ordered.add("arm64-v8a")
    return ordered.toList()
  }

  fun requiresQemu(hostSupportedAbis: List<String>, guestArch: String): Boolean {
    if (guestArch.isBlank()) return false
    return guestArch !in hostSupportedAbis
  }

  fun expectedQemuLibName(guestArch: String): String =
    QEMU_LIB_MAP[guestArch] ?: "libqemu-$guestArch.so"

  fun resolve(context: Context): ProotBinaryStatus {
    val appInfo = context.applicationContext.applicationInfo
    val nativeDir =
      appInfo.nativeLibraryDir?.let(::File) ?: File(context.filesDir, "missing-native-lib")
    return resolveFromDirectory(nativeDir, orderedHostAbis())
  }

  fun resolveFromDirectory(nativeDir: File, supportedAbis: List<String>): ProotBinaryStatus {
    val abis = supportedAbis.ifEmpty { listOf("arm64-v8a") }
    val primaryAbi = abis.first()
    val proot = File(nativeDir, LIB_PROOT)
    val loader = File(nativeDir, LIB_PROOT_LOADER)
    val talloc = File(nativeDir, LIB_TALLOC)
    val shmem = File(nativeDir, LIB_ANDROID_SHMEM)
    val termux = File(nativeDir, LIB_TERMUX)

    val qemuDetected = LinkedHashMap<String, File>()
    QEMU_LIB_MAP.forEach { (guestArch, fileName) ->
      val f = File(nativeDir, fileName)
      if (f.exists() && f.isFile) {
        qemuDetected[guestArch] = f
      }
    }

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
        "Resolved all PRoot binaries in ${nativeDir.absolutePath} (abi=$primaryAbi, termuxLib=$hasTermuxLib, qemu=${qemuDetected.keys})",
      )
      ProotBinaryStatus.Ready(
        nativeLibDir = nativeDir.absolutePath,
        supportedAbis = abis,
        prootBinary = proot,
        prootLoaderBinary = loader,
        tallocLibrary = talloc,
        shmemLibrary = shmem,
        hasTermuxPtyNativeLib = hasTermuxLib,
        qemuBinaries = qemuDetected,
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
        qemuBinaries = qemuDetected,
      )
    }
  }
}
