package com.example.runtime

import android.content.Context
import android.net.Uri
import android.system.Os
import com.example.data.EnvironmentRepository
import com.example.logging.AppLogger
import com.example.model.EnvironmentSettings
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

enum class RootfsInstallStage(val label: String) {
  RESOLVING("Resolving mirror"),
  DOWNLOADING("Downloading rootfs"),
  VERIFYING("Verifying checksum"),
  EXTRACTING("Extracting filesystem"),
  CONFIGURING("Configuring container"),
  COMPLETED("Installed"),
  FAILED("Failed"),
}

data class RootfsInstallState(
  val environmentId: String,
  val stage: RootfsInstallStage,
  val bytesProcessed: Long = 0L,
  val totalBytes: Long = -1L,
  val detail: String = "",
  val errorMessage: String? = null,
) {
  val fraction: Float?
    get() =
      if (totalBytes > 0L && bytesProcessed >= 0L) {
        (bytesProcessed.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
      } else {
        null
      }

  val isActive: Boolean
    get() =
      stage == RootfsInstallStage.RESOLVING ||
        stage == RootfsInstallStage.DOWNLOADING ||
        stage == RootfsInstallStage.VERIFYING ||
        stage == RootfsInstallStage.EXTRACTING ||
        stage == RootfsInstallStage.CONFIGURING
}

class RootfsInstaller private constructor(context: Context) {
  private val appContext = context.applicationContext
  private val cacheRoot = File(appContext.cacheDir, "rootfs_cache").apply { mkdirs() }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val okHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(25, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .followRedirects(true)
      .build()

  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val activeCalls = ConcurrentHashMap<String, Call>()

  private val _installStates = MutableStateFlow<Map<String, RootfsInstallState>>(emptyMap())
  val installStates: StateFlow<Map<String, RootfsInstallState>> = _installStates.asStateFlow()

  fun startHttpsInstall(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId) ?: return
    val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)

    cancelInstall(safeId)
    val job =
      scope.launch {
        try {
          updateState(
            RootfsInstallState(
              environmentId = safeId,
              stage = RootfsInstallStage.RESOLVING,
              detail = "Querying ${env.distro.displayName} official mirror...",
            )
          )
          val resolved = DistroCatalog.resolveOfficialArchive(okHttpClient, env.distro)
          ensureActive()

          val cachedFile = File(cacheRoot, resolved.fileName)
          if (!cachedFile.exists() || cachedFile.length() == 0L) {
            downloadWithProgress(safeId, resolved.url, cachedFile)
          } else {
            AppLogger.info("RootfsInstaller", "Using cached archive ${resolved.fileName} for $safeId")
          }
          ensureActive()

          if (!resolved.expectedSha256.isNullOrBlank()) {
            updateState(
              RootfsInstallState(
                environmentId = safeId,
                stage = RootfsInstallStage.VERIFYING,
                detail = "Verifying SHA-256 checksum",
              )
            )
            val actualSha = computeSha256(cachedFile)
            if (!actualSha.equals(resolved.expectedSha256, ignoreCase = true)) {
              cachedFile.delete()
              throw SecurityException(
                "Checksum mismatch for ${resolved.fileName}: expected ${resolved.expectedSha256.take(12)}..., got ${actualSha.take(12)}..."
              )
            }
          }
          ensureActive()

          val rootfsDir = repo.rootfsDir(safeId)
          prepareCleanRootfsDir(rootfsDir)
          extractArchiveFile(
            environmentId = safeId,
            archiveFile = cachedFile,
            rootfsDir = rootfsDir,
            onProgress = { done, total ->
              updateState(
                RootfsInstallState(
                  environmentId = safeId,
                  stage = RootfsInstallStage.EXTRACTING,
                  bytesProcessed = done,
                  totalBytes = total,
                  detail = "Extracting ${resolved.fileName}",
                )
              )
            },
          )
          ensureActive()

          finalizeContainerRootfs(
            environmentId = safeId,
            rootfsDir = rootfsDir,
            username = env.username,
            hostname = env.hostname,
            settings = settings,
          )
          repo.markInstalled(safeId, true)
          AppLogger.info("RootfsInstaller", "Installed ${env.distro.id} rootfs for $safeId")
          clearState(safeId)
        } catch (ce: CancellationException) {
          AppLogger.info("RootfsInstaller", "Install cancelled for $safeId")
          cleanupPartialRootfs(repo.rootfsDir(safeId))
          clearState(safeId)
          throw ce
        } catch (t: Throwable) {
          AppLogger.error("RootfsInstaller", "Install failed for $safeId: ${t.message}", t)
          cleanupPartialRootfs(repo.rootfsDir(safeId))
          repo.markInstalled(safeId, false)
          updateState(
            RootfsInstallState(
              environmentId = safeId,
              stage = RootfsInstallStage.FAILED,
              errorMessage = t.message ?: "Rootfs installation failed",
            )
          )
        } finally {
          activeJobs.remove(safeId)
          activeCalls.remove(safeId)
        }
      }
    activeJobs[safeId] = job
  }

  fun startLocalTarballInstall(environmentId: String, sourceUri: Uri) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId) ?: return
    val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)

    cancelInstall(safeId)
    val job =
      scope.launch {
        val stagedArchive = File(cacheRoot, "import-$safeId.tar.tmp")
        try {
          updateState(
            RootfsInstallState(
              environmentId = safeId,
              stage = RootfsInstallStage.EXTRACTING,
              detail = "Reading local rootfs tarball...",
            )
          )
          appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(stagedArchive).use { output ->
              val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
              var copied = 0L
              while (true) {
                ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                copied += read
              }
            }
          } ?: throw IOException("Unable to open selected tarball URI")

          val rootfsDir = repo.rootfsDir(safeId)
          prepareCleanRootfsDir(rootfsDir)
          extractArchiveFile(
            environmentId = safeId,
            archiveFile = stagedArchive,
            rootfsDir = rootfsDir,
            onProgress = { done, total ->
              updateState(
                RootfsInstallState(
                  environmentId = safeId,
                  stage = RootfsInstallStage.EXTRACTING,
                  bytesProcessed = done,
                  totalBytes = total,
                  detail = "Extracting imported tarball",
                )
              )
            },
          )
          ensureActive()

          finalizeContainerRootfs(
            environmentId = safeId,
            rootfsDir = rootfsDir,
            username = env.username,
            hostname = env.hostname,
            settings = settings,
          )
          repo.markInstalled(safeId, true)
          AppLogger.info("RootfsInstaller", "Imported local tarball for $safeId")
          clearState(safeId)
        } catch (ce: CancellationException) {
          AppLogger.info("RootfsInstaller", "Local import cancelled for $safeId")
          cleanupPartialRootfs(repo.rootfsDir(safeId))
          clearState(safeId)
          throw ce
        } catch (t: Throwable) {
          AppLogger.error("RootfsInstaller", "Local tarball import failed for $safeId: ${t.message}", t)
          cleanupPartialRootfs(repo.rootfsDir(safeId))
          repo.markInstalled(safeId, false)
          updateState(
            RootfsInstallState(
              environmentId = safeId,
              stage = RootfsInstallStage.FAILED,
              errorMessage = t.message ?: "Tarball import failed",
            )
          )
        } finally {
          stagedArchive.delete()
          activeJobs.remove(safeId)
        }
      }
    activeJobs[safeId] = job
  }

  fun cancelInstall(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    activeCalls.remove(safeId)?.cancel()
    activeJobs.remove(safeId)?.cancel()
    clearState(safeId)
  }

  fun clearDownloadCache(): Long {
    val files = cacheRoot.listFiles().orEmpty()
    var freed = 0L
    files.forEach { file ->
      freed += file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
      file.deleteRecursively()
    }
    cacheRoot.mkdirs()
    AppLogger.info("RootfsInstaller", "Cleared download cache (freedBytes=$freed)")
    return freed
  }

  private fun downloadWithProgress(environmentId: String, url: String, targetFile: File) {
    val tempFile = File(targetFile.parentFile, "${targetFile.name}.part")
    val request = Request.Builder().url(url).header("User-Agent", "YAS-Android/1.0").build()
    val call = okHttpClient.newCall(request)
    activeCalls[environmentId] = call
    try {
      call.execute().use { response ->
        if (!response.isSuccessful) {
          throw IOException("HTTP ${response.code} downloading rootfs from $url")
        }
        val body = response.body ?: throw IOException("Empty download response")
        val total = body.contentLength()
        var downloaded = 0L
        var lastUiUpdateMs = 0L
        body.byteStream().use { input ->
          FileOutputStream(tempFile).use { output ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
              if (Thread.currentThread().isInterrupted) throw CancellationException("Interrupted")
              val read = input.read(buffer)
              if (read <= 0) break
              output.write(buffer, 0, read)
              downloaded += read
              val now = System.currentTimeMillis()
              if (now - lastUiUpdateMs >= 150L) {
                lastUiUpdateMs = now
                updateState(
                  RootfsInstallState(
                    environmentId = environmentId,
                    stage = RootfsInstallStage.DOWNLOADING,
                    bytesProcessed = downloaded,
                    totalBytes = total,
                    detail = "Downloading rootfs archive",
                  )
                )
              }
            }
          }
        }
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
          tempFile.copyTo(targetFile, overwrite = true)
          tempFile.delete()
        }
      }
    } catch (t: Throwable) {
      tempFile.delete()
      throw t
    } finally {
      activeCalls.remove(environmentId)
    }
  }

  private fun finalizeContainerRootfs(
    environmentId: String,
    rootfsDir: File,
    username: String,
    hostname: String,
    settings: EnvironmentSettings,
  ) {
    updateState(
      RootfsInstallState(
        environmentId = environmentId,
        stage = RootfsInstallStage.CONFIGURING,
        detail = "Writing DNS, hostname, and home directories",
      )
    )
    val hasShell =
      listOf("/bin/sh", "/bin/bash", "/usr/bin/sh", "/bin/busybox").any { path ->
        File(rootfsDir, path.trimStart('/')).exists()
      }
    if (!hasShell) {
      throw IOException("Extracted archive does not appear to contain a valid Linux rootfs (/bin/sh missing)")
    }

    val safeUser = Sanitizer.sanitizeUnixUsername(username)
    val safeHost = Sanitizer.sanitizeHostname(hostname)
    val dnsList = Sanitizer.sanitizeDnsServers(settings.dnsServers)

    val etcDir = Sanitizer.resolveSafeChild(rootfsDir, "etc").apply { mkdirs() }
    val resolvFile = Sanitizer.resolveSafeChild(rootfsDir, "etc/resolv.conf")
    if (resolvFile.isSymbolicLinkOrExists()) resolvFile.delete()
    resolvFile.writeText(dnsList.joinToString("\n", postfix = "\n") { "nameserver $it" })

    val hostnameFile = Sanitizer.resolveSafeChild(rootfsDir, "etc/hostname")
    hostnameFile.writeText("$safeHost\n")

    val hostsFile = Sanitizer.resolveSafeChild(rootfsDir, "etc/hosts")
    if (!hostsFile.exists()) {
      hostsFile.writeText("127.0.0.1\tlocalhost $safeHost\n::1\tlocalhost ip6-localhost ip6-loopback\n")
    }

    Sanitizer.resolveSafeChild(rootfsDir, "root").mkdirs()
    Sanitizer.resolveSafeChild(rootfsDir, "tmp").mkdirs()
    Sanitizer.resolveSafeChild(rootfsDir, "dev").mkdirs()
    Sanitizer.resolveSafeChild(rootfsDir, "proc").mkdirs()
    Sanitizer.resolveSafeChild(rootfsDir, "sys").mkdirs()
    Sanitizer.resolveSafeChild(rootfsDir, "home/$safeUser").mkdirs()
    etcDir.mkdirs()
  }

  private fun prepareCleanRootfsDir(rootfsDir: File) {
    if (rootfsDir.exists()) {
      rootfsDir.deleteRecursively()
    }
    check(rootfsDir.mkdirs()) { "Unable to allocate rootfs directory" }
  }

  private fun cleanupPartialRootfs(rootfsDir: File) {
    runCatching {
      if (rootfsDir.exists()) {
        rootfsDir.deleteRecursively()
      }
      rootfsDir.mkdirs()
    }
  }

  private fun updateState(state: RootfsInstallState) {
    _installStates.update { current -> current + (state.environmentId to state) }
  }

  private fun clearState(environmentId: String) {
    _installStates.update { current -> current - environmentId }
  }

  private fun File.isSymbolicLinkOrExists(): Boolean =
    exists() || runCatching { Os.lstat(absolutePath) != null }.getOrDefault(false)

  companion object {
    @Volatile private var instance: RootfsInstaller? = null

    fun getInstance(context: Context): RootfsInstaller {
      return instance
        ?: synchronized(this) {
          instance
            ?: RootfsInstaller(context.applicationContext).also { instance = it }
        }
    }

    /**
     * Pure archive extraction with strict canonical path-traversal & symlink boundary enforcement.
     * Supports `.tar`, `.tar.gz`/`.tgz`, and `.tar.xz`/`.txz` auto-detected via magic bytes.
     */
    @Throws(IOException::class, SecurityException::class)
    fun extractArchiveFile(
      environmentId: String = "",
      archiveFile: File,
      rootfsDir: File,
      onProgress: ((Long, Long) -> Unit)? = null,
    ) {
      val stripPrefix = detectWrapperPrefix(archiveFile)
      val totalBytes = archiveFile.length().coerceAtLeast(1L)
      var lastEmitMs = 0L
      val deferredLinks = ArrayList<Pair<File, String>>()

      openTarInputStream(archiveFile).use { tarIn ->
        val buffer = ByteArray(16 * 1024)
        var processedBytes = 0L
        while (true) {
          if (Thread.currentThread().isInterrupted) throw CancellationException("Extraction cancelled")
          @Suppress("DEPRECATION")
          val entry: TarArchiveEntry = tarIn.nextTarEntry ?: break
          val rawName = entry.name
          val strippedName = stripSinglePrefix(rawName, stripPrefix)
          if (strippedName.isEmpty() || strippedName == ".") continue

          val targetFile = Sanitizer.resolveSafeChild(rootfsDir, strippedName)
          if (entry.isDirectory) {
            targetFile.mkdirs()
            applyUnixPermissions(targetFile, entry.mode, isDir = true)
          } else if (entry.isSymbolicLink) {
            val parent = targetFile.parentFile ?: rootfsDir
            parent.mkdirs()
            if (!Sanitizer.validateSymlinkTarget(rootfsDir, parent, entry.linkName)) {
              throw SecurityException("Unsafe symlink target rejected: ${entry.name} -> ${entry.linkName}")
            }
            if (targetFile.exists() || runCatching { Os.lstat(targetFile.absolutePath) != null }.getOrDefault(false)) {
              targetFile.delete()
            }
            createSymlinkSafe(entry.linkName, targetFile)
          } else if (entry.isLink) {
            val linkTargetRaw = stripSinglePrefix(entry.linkName, stripPrefix)
            val resolvedLinkTarget = Sanitizer.resolveSafeChild(rootfsDir, linkTargetRaw)
            targetFile.parentFile?.mkdirs()
            deferredLinks.add(targetFile to resolvedLinkTarget.absolutePath)
          } else if (entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO) {
            continue
          } else {
            targetFile.parentFile?.mkdirs()
            if (targetFile.exists()) targetFile.delete()
            FileOutputStream(targetFile).use { out ->
              while (true) {
                val read = tarIn.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                processedBytes += read
                val now = System.currentTimeMillis()
                if (onProgress != null && now - lastEmitMs >= 150L) {
                  lastEmitMs = now
                  onProgress(processedBytes.coerceAtMost(totalBytes), totalBytes)
                }
              }
            }
            applyUnixPermissions(targetFile, entry.mode, isDir = false)
          }
        }
      }

      // Materialize deferred hard links after all regular files exist.
      deferredLinks.forEach { (dst, srcPath) ->
        val src = File(srcPath)
        if (src.exists()) {
          if (dst.exists()) dst.delete()
          runCatching { Os.link(src.absolutePath, dst.absolutePath) }
            .onFailure { src.copyTo(dst, overwrite = true) }
        }
      }

      onProgress?.invoke(totalBytes, totalBytes)
    }

    private fun detectWrapperPrefix(archiveFile: File): String? {
      val sampleRoots = LinkedHashSet<String>()
      var count = 0
      runCatching {
        openTarInputStream(archiveFile).use { tarIn ->
          while (count < 40) {
            @Suppress("DEPRECATION")
            val entry = tarIn.nextTarEntry ?: break
            val cleaned = entry.name.replace('\\', '/').trimStart('/').removePrefix("./")
            if (cleaned.isNotEmpty() && cleaned != ".") {
              val firstSegment = cleaned.substringBefore('/')
              sampleRoots.add(firstSegment)
              count++
            }
          }
        }
      }
      if (sampleRoots.size == 1) {
        val singleRoot = sampleRoots.first()
        if (singleRoot.contains("-pd-") || singleRoot == "rootfs") {
          return singleRoot
        }
      }
      return null
    }

    private fun stripSinglePrefix(rawName: String, prefix: String?): String {
      val normalized = rawName.replace('\\', '/').trimStart('/').removePrefix("./")
      if (prefix == null) return normalized
      return when {
        normalized == prefix -> ""
        normalized.startsWith("$prefix/") -> normalized.removePrefix("$prefix/")
        else -> normalized
      }
    }

    private fun openTarInputStream(archiveFile: File): TarArchiveInputStream {
      val rawStream: InputStream = BufferedInputStream(FileInputStream(archiveFile), 32 * 1024)
      rawStream.mark(16)
      val magic = ByteArray(6)
      val read = rawStream.read(magic)
      rawStream.reset()

      val decompressed: InputStream =
        when {
          read >= 2 && magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte() ->
            GzipCompressorInputStream(rawStream)
          read >= 6 &&
            magic[0] == 0xfd.toByte() &&
            magic[1] == 0x37.toByte() &&
            magic[2] == 0x7a.toByte() &&
            magic[3] == 0x58.toByte() &&
            magic[4] == 0x5a.toByte() &&
            magic[5] == 0x00.toByte() ->
            XZCompressorInputStream(rawStream)
          archiveFile.name.endsWith(".gz", ignoreCase = true) ||
            archiveFile.name.endsWith(".tgz", ignoreCase = true) ->
            GzipCompressorInputStream(rawStream)
          archiveFile.name.endsWith(".xz", ignoreCase = true) ||
            archiveFile.name.endsWith(".txz", ignoreCase = true) ->
            XZCompressorInputStream(rawStream)
          else -> rawStream
        }
      return TarArchiveInputStream(decompressed)
    }

    private fun createSymlinkSafe(target: String, linkFile: File) {
      try {
        Os.symlink(target, linkFile.absolutePath)
      } catch (_: Throwable) {
        // Fallback when running under host JVM tests without bionic symlink support.
      }
    }

    private fun applyUnixPermissions(file: File, mode: Int, isDir: Boolean) {
      val posixPerms = mode and 0b111_111_111
      if (posixPerms != 0) {
        runCatching { Os.chmod(file.absolutePath, posixPerms) }
      }
      if (!isDir && (mode and 0b001_001_001) != 0) {
        file.setExecutable(true, false)
      }
    }

    private fun computeSha256(file: File): String {
      val digest = MessageDigest.getInstance("SHA-256")
      FileInputStream(file).use { input ->
        val buf = ByteArray(32 * 1024)
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          digest.update(buf, 0, read)
        }
      }
      return digest.digest().joinToString("") { "%02x".format(it) }
    }
  }
}
