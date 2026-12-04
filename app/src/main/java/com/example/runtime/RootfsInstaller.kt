package com.example.runtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.system.Os
import com.example.data.EnvironmentInstallStore
import com.example.data.EnvironmentRepository
import com.example.data.PersistedInstallRecord
import com.example.logging.AppLogger
import com.example.model.EnvironmentInstallStatus
import com.example.model.EnvironmentSettings
import com.example.model.RootfsSourceType
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

  fun toInstallStatus(): EnvironmentInstallStatus =
    when (stage) {
      RootfsInstallStage.RESOLVING,
      RootfsInstallStage.DOWNLOADING -> EnvironmentInstallStatus.DOWNLOADING
      RootfsInstallStage.VERIFYING -> EnvironmentInstallStatus.VERIFYING
      RootfsInstallStage.EXTRACTING -> EnvironmentInstallStatus.EXTRACTING
      RootfsInstallStage.CONFIGURING -> EnvironmentInstallStatus.CONFIGURING
      RootfsInstallStage.COMPLETED -> EnvironmentInstallStatus.READY
      RootfsInstallStage.FAILED -> EnvironmentInstallStatus.FAILED
    }
}

class RootfsInstaller private constructor(context: Context) {
  private val appContext = context.applicationContext
  private val cacheRoot = File(appContext.cacheDir, "rootfs_cache").apply { mkdirs() }
  private val installStore = EnvironmentInstallStore.getInstance(appContext)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val okHttpClient: OkHttpClient
    get() = ResilientHttp.client

  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val activeCalls = ConcurrentHashMap<String, Call>()
  private val cancellingIds = ConcurrentHashMap.newKeySet<String>()

  private val _installStates = MutableStateFlow<Map<String, RootfsInstallState>>(emptyMap())
  val installStates: StateFlow<Map<String, RootfsInstallState>> = _installStates.asStateFlow()

  init {
    scope.launch {
      restorePersistedStates()
    }
  }

  private suspend fun restorePersistedStates() {
    val records = runCatching { installStore.getInterruptedRecords() }.getOrDefault(emptyList())
    val repo = EnvironmentRepository.get()
    records.forEach { record ->
      val env = repo.get(record.environmentId)
      if (env != null && !env.installed) {
        updateState(
          RootfsInstallState(
            environmentId = record.environmentId,
            stage = statusToStage(record.status),
            bytesProcessed = record.bytesDownloaded,
            totalBytes = record.totalBytes,
            detail = "Resuming interrupted installation...",
          )
        )
      }
    }
  }

  fun isEnvironmentReady(environmentId: String): Boolean {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(environmentId) }.getOrNull() ?: return false
    val active = _installStates.value[safeId]
    if (active != null && (active.isActive || active.stage == RootfsInstallStage.FAILED)) {
      return false
    }
    val env = EnvironmentRepository.get().get(safeId) ?: return false
    return env.isReady
  }

  fun startHttpsInstall(
    environmentId: String,
    customUrlOverride: String? = null,
    customSha256Override: String? = null,
  ) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    cancellingIds.remove(safeId)
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId) ?: return
    val urlToUse = customUrlOverride?.trim().takeIf { !it.isNullOrBlank() } ?: env.customRootfsUrl
    val shaToUse = customSha256Override?.trim().takeIf { !it.isNullOrBlank() } ?: env.customSha256
    val sourceType =
      if (urlToUse.isNotBlank()) RootfsSourceType.CUSTOM_URL else RootfsSourceType.OFFICIAL_CATALOG

    AppLogger.info(
      "RootfsInstaller",
      "Enqueuing HTTPS rootfs install for $safeId (distro=${env.distroId}, arch=${env.targetArch}, source=$sourceType)",
    )
    scope.launch {
      installStore.saveRecord(
        PersistedInstallRecord(
          environmentId = safeId,
          status = EnvironmentInstallStatus.DOWNLOADING,
          sourceType = sourceType,
          pendingUrl = urlToUse,
          pendingSha256 = shaToUse,
          targetArch = env.targetArch,
        )
      )
      repo.updateInstallStatus(safeId, EnvironmentInstallStatus.DOWNLOADING)
    }
    RootfsInstallService.startHttpsInstall(
      context = appContext,
      environmentId = safeId,
      customUrl = urlToUse.takeIf { it.isNotBlank() },
      customSha256 = shaToUse.takeIf { it.isNotBlank() },
    )
  }

  fun startLocalTarballInstall(environmentId: String, sourceUri: Uri) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    cancellingIds.remove(safeId)
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId) ?: return
    AppLogger.info("RootfsInstaller", "Enqueuing local tarball import for $safeId ($sourceUri)")
    scope.launch {
      installStore.saveRecord(
        PersistedInstallRecord(
          environmentId = safeId,
          status = EnvironmentInstallStatus.EXTRACTING,
          sourceType = RootfsSourceType.LOCAL_TARBALL,
          pendingLocalUri = sourceUri.toString(),
          targetArch = env.targetArch,
        )
      )
      repo.updateInstallStatus(safeId, EnvironmentInstallStatus.EXTRACTING)
    }
    RootfsInstallService.startTarballInstall(appContext, safeId, sourceUri)
  }

  fun resumePendingInstallsIfAny() {
    scope.launch {
      val interrupted = installStore.getInterruptedRecords()
      val repo = EnvironmentRepository.get()
      interrupted.forEach { record ->
        val env = repo.get(record.environmentId)
        if (env == null) {
          installStore.removeRecord(record.environmentId)
          return@forEach
        }
        if (env.isReady) {
          installStore.removeRecord(record.environmentId)
          return@forEach
        }
        if (activeJobs.containsKey(record.environmentId)) {
          return@forEach
        }
        AppLogger.info(
          "RootfsInstaller",
          "Auto-resuming interrupted install for ${record.environmentId} (stage=${record.status}, bytes=${record.bytesDownloaded})",
        )
        when (record.sourceType) {
          RootfsSourceType.LOCAL_TARBALL -> {
            val uri = runCatching { Uri.parse(record.pendingLocalUri) }.getOrNull()
            if (uri != null) {
              RootfsInstallService.startTarballInstall(appContext, record.environmentId, uri)
            }
          }
          RootfsSourceType.CUSTOM_URL,
          RootfsSourceType.OFFICIAL_CATALOG -> {
            RootfsInstallService.startHttpsInstall(
              context = appContext,
              environmentId = record.environmentId,
              customUrl = record.pendingUrl.takeIf { it.isNotBlank() },
              customSha256 = record.pendingSha256.takeIf { it.isNotBlank() },
            )
          }
        }
      }
    }
  }

  suspend fun executeHttpsInstall(
    environmentId: String,
    customUrlOverride: String? = null,
    customSha256Override: String? = null,
    onProgressNotification: (RootfsInstallState) -> Unit = {},
  ) =
    withContext(Dispatchers.IO) {
      val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
      cancellingIds.remove(safeId)
      val repo = EnvironmentRepository.get()
      val env = repo.get(safeId) ?: return@withContext
      val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)
      val currentJob = coroutineContext[Job]
      if (currentJob != null) {
        activeJobs[safeId] = currentJob
      }

      val persisted = installStore.getRecord(safeId)
      val effectiveUrl =
        customUrlOverride?.trim().takeIf { !it.isNullOrBlank() }
          ?: env.customRootfsUrl.takeIf { it.isNotBlank() }
          ?: persisted?.pendingUrl?.takeIf { it.isNotBlank() }
      val effectiveSha =
        customSha256Override?.trim().takeIf { !it.isNullOrBlank() }
          ?: env.customSha256.takeIf { it.isNotBlank() }
          ?: persisted?.pendingSha256?.takeIf { it.isNotBlank() }

      val emit: suspend (RootfsInstallState) -> Unit = { st ->
        updateState(st)
        onProgressNotification(st)
      }

      try {
        AppLogger.info(
          "RootfsInstaller",
          "Starting install for $safeId (name=${env.name}, distro=${env.distroId}, arch=${env.targetArch})",
        )
        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.DOWNLOADING)
        emit(
          RootfsInstallState(
            environmentId = safeId,
            stage = RootfsInstallStage.RESOLVING,
            detail =
              if (effectiveUrl != null) "Preparing custom URL archive..."
              else "Resolving ${env.distroDisplayName} (${env.targetArch}) mirror...",
          )
        )

        val resolved =
          DistroCatalog.resolveArchive(
            client = okHttpClient,
            distroId = env.distroId,
            abi = env.targetArch,
            customUrl = effectiveUrl,
            customSha256 = effectiveSha,
            context = appContext,
          )
        ensureActive()

        AppLogger.info(
          "RootfsInstaller",
          "Resolved archive for $safeId: file=${resolved.fileName}, url=${resolved.url}, sha256=${resolved.expectedSha256?.take(12) ?: "none"}",
        )

        val cachedFile = File(cacheRoot, resolved.fileName)
        val sourceType =
          if (effectiveUrl != null) RootfsSourceType.CUSTOM_URL else RootfsSourceType.OFFICIAL_CATALOG

        installStore.saveRecord(
          PersistedInstallRecord(
            environmentId = safeId,
            status = EnvironmentInstallStatus.DOWNLOADING,
            sourceType = sourceType,
            pendingUrl = resolved.url,
            pendingFileName = resolved.fileName,
            pendingSha256 = resolved.expectedSha256.orEmpty(),
            targetArch = env.targetArch,
            bytesDownloaded = File(cachedFile.parentFile, "${cachedFile.name}.part").length(),
          )
        )

        if (!cachedFile.exists() || cachedFile.length() == 0L) {
          var lastStoreCheckpointMs = 0L
          downloadFileResumable(
            client = okHttpClient,
            environmentId = safeId,
            url = resolved.url,
            targetFile = cachedFile,
            urls = resolved.mirrorUrls,
            maxAttempts = max(6, resolved.mirrorUrls.size * 2),
            registerCall = { call -> activeCalls[safeId] = call },
            clearCall = { activeCalls.remove(safeId) },
            onProgress = { downloaded, total, attempt, maxAttempts, detailNote ->
              val st =
                RootfsInstallState(
                  environmentId = safeId,
                  stage = RootfsInstallStage.DOWNLOADING,
                  bytesProcessed = downloaded,
                  totalBytes = total,
                  detail =
                    detailNote.ifBlank {
                      if (attempt > 1) "Downloading (attempt $attempt/$maxAttempts)"
                      else "Downloading ${resolved.fileName}"
                    },
                )
              updateState(st)
              onProgressNotification(st)
              val now = System.currentTimeMillis()
              if (now - lastStoreCheckpointMs >= 2000L) {
                lastStoreCheckpointMs = now
                scope.launch {
                  installStore.saveRecord(
                    PersistedInstallRecord(
                      environmentId = safeId,
                      status = EnvironmentInstallStatus.DOWNLOADING,
                      sourceType = sourceType,
                      pendingUrl = resolved.url,
                      pendingFileName = resolved.fileName,
                      pendingSha256 = resolved.expectedSha256.orEmpty(),
                      targetArch = env.targetArch,
                      bytesDownloaded = downloaded,
                      totalBytes = total,
                      retryCount = attempt - 1,
                    )
                  )
                }
              }
            },
          )
        } else {
          AppLogger.info("RootfsInstaller", "Using verified cached archive ${resolved.fileName} for $safeId")
        }
        ensureActive()

        if (!resolved.expectedSha256.isNullOrBlank()) {
          repo.updateInstallStatus(safeId, EnvironmentInstallStatus.VERIFYING)
          installStore.saveRecord(
            PersistedInstallRecord(
              environmentId = safeId,
              status = EnvironmentInstallStatus.VERIFYING,
              sourceType = sourceType,
              pendingUrl = resolved.url,
              pendingFileName = resolved.fileName,
              pendingSha256 = resolved.expectedSha256,
              targetArch = env.targetArch,
              bytesDownloaded = cachedFile.length(),
              totalBytes = cachedFile.length(),
            )
          )
          emit(
            RootfsInstallState(
              environmentId = safeId,
              stage = RootfsInstallStage.VERIFYING,
              bytesProcessed = cachedFile.length(),
              totalBytes = cachedFile.length(),
              detail = "Verifying SHA-256 checksum",
            )
          )
          val actualSha = computeSha256(cachedFile)
          if (!actualSha.equals(resolved.expectedSha256, ignoreCase = true)) {
            cachedFile.delete()
            File(cachedFile.parentFile, "${cachedFile.name}.part").delete()
            throw SecurityException(
              "Checksum mismatch for ${resolved.fileName}: expected ${resolved.expectedSha256.take(12)}..., got ${actualSha.take(12)}..."
            )
          }
          AppLogger.info("RootfsInstaller", "SHA-256 verified for $safeId (${resolved.fileName})")
        }
        ensureActive()

        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.EXTRACTING)
        installStore.saveRecord(
          PersistedInstallRecord(
            environmentId = safeId,
            status = EnvironmentInstallStatus.EXTRACTING,
            sourceType = sourceType,
            pendingUrl = resolved.url,
            pendingFileName = resolved.fileName,
            pendingSha256 = resolved.expectedSha256.orEmpty(),
            targetArch = env.targetArch,
            bytesDownloaded = cachedFile.length(),
            totalBytes = cachedFile.length(),
          )
        )

        val rootfsDir = repo.rootfsDir(safeId)
        prepareCleanRootfsDir(rootfsDir)
        AppLogger.info("RootfsInstaller", "Extracting ${resolved.fileName} into ${rootfsDir.absolutePath}")
        extractArchiveFile(
          environmentId = safeId,
          archiveFile = cachedFile,
          rootfsDir = rootfsDir,
          onProgress = { done, total ->
            val st =
              RootfsInstallState(
                environmentId = safeId,
                stage = RootfsInstallStage.EXTRACTING,
                bytesProcessed = done,
                totalBytes = total,
                detail = "Extracting ${resolved.fileName}",
              )
            updateState(st)
            onProgressNotification(st)
          },
        )
        ensureActive()

        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.CONFIGURING)
        emit(
          RootfsInstallState(
            environmentId = safeId,
            stage = RootfsInstallStage.CONFIGURING,
            detail = "Configuring DNS, hostname, and home directories",
          )
        )
        finalizeContainerRootfs(
          environmentId = safeId,
          rootfsDir = rootfsDir,
          username = env.username,
          hostname = env.hostname,
          settings = settings,
        )

        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.READY)
        installStore.removeRecord(safeId)
        AppLogger.info("RootfsInstaller", "Installation SUCCESS for $safeId (${env.distroId}/${env.targetArch})")
        clearState(safeId)
      } catch (ce: CancellationException) {
        AppLogger.info("RootfsInstaller", "Install cancelled/paused for $safeId: ${ce.message ?: "cancelled"}")
        throw ce
      } catch (t: Throwable) {
        AppLogger.error("RootfsInstaller", "Install FAILED for $safeId: ${t.message}", t)
        cleanupPartialRootfs(repo.rootfsDir(safeId))
        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.FAILED)
        installStore.saveRecord(
          PersistedInstallRecord(
            environmentId = safeId,
            status = EnvironmentInstallStatus.FAILED,
            sourceType =
              if (effectiveUrl != null) RootfsSourceType.CUSTOM_URL else RootfsSourceType.OFFICIAL_CATALOG,
            pendingUrl = effectiveUrl.orEmpty(),
            pendingSha256 = effectiveSha.orEmpty(),
            targetArch = env.targetArch,
            errorMessage = t.message ?: "Rootfs installation failed",
          )
        )
        updateState(
          RootfsInstallState(
            environmentId = safeId,
            stage = RootfsInstallStage.FAILED,
            errorMessage = t.message ?: "Rootfs installation failed",
          )
        )
      } finally {
        activeCalls.remove(safeId)
        activeJobs.remove(safeId)
      }
    }

  suspend fun executeLocalTarballInstall(
    environmentId: String,
    sourceUri: Uri,
    onProgressNotification: (RootfsInstallState) -> Unit = {},
  ) =
    withContext(Dispatchers.IO) {
      val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
      cancellingIds.remove(safeId)
      val repo = EnvironmentRepository.get()
      val env = repo.get(safeId) ?: return@withContext
      val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)
      val currentJob = coroutineContext[Job]
      if (currentJob != null) {
        activeJobs[safeId] = currentJob
      }
      val stagedArchive = File(cacheRoot, "import-$safeId.tar.tmp")
      try {
        AppLogger.info("RootfsInstaller", "Starting local tarball import for $safeId ($sourceUri)")
        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.EXTRACTING)
        val initial =
          RootfsInstallState(
            environmentId = safeId,
            stage = RootfsInstallStage.EXTRACTING,
            detail = "Reading local rootfs tarball...",
          )
        updateState(initial)
        onProgressNotification(initial)

        appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
          FileOutputStream(stagedArchive).use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
              ensureActive()
              val read = input.read(buffer)
              if (read <= 0) break
              output.write(buffer, 0, read)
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
            val st =
              RootfsInstallState(
                environmentId = safeId,
                stage = RootfsInstallStage.EXTRACTING,
                bytesProcessed = done,
                totalBytes = total,
                detail = "Extracting imported tarball",
              )
            updateState(st)
            onProgressNotification(st)
          },
        )
        ensureActive()

        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.CONFIGURING)
        val cfgState =
          RootfsInstallState(
            environmentId = safeId,
            stage = RootfsInstallStage.CONFIGURING,
            detail = "Configuring DNS, hostname, and home directories",
          )
        updateState(cfgState)
        onProgressNotification(cfgState)

        finalizeContainerRootfs(
          environmentId = safeId,
          rootfsDir = rootfsDir,
          username = env.username,
          hostname = env.hostname,
          settings = settings,
        )
        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.READY)
        installStore.removeRecord(safeId)
        AppLogger.info("RootfsInstaller", "Imported local tarball SUCCESS for $safeId")
        clearState(safeId)
      } catch (ce: CancellationException) {
        AppLogger.info("RootfsInstaller", "Local import cancelled for $safeId")
        cleanupPartialRootfs(repo.rootfsDir(safeId))
        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.NOT_INSTALLED)
        installStore.removeRecord(safeId)
        clearState(safeId)
        throw ce
      } catch (t: Throwable) {
        AppLogger.error("RootfsInstaller", "Local tarball import FAILED for $safeId: ${t.message}", t)
        cleanupPartialRootfs(repo.rootfsDir(safeId))
        repo.updateInstallStatus(safeId, EnvironmentInstallStatus.FAILED)
        installStore.saveRecord(
          PersistedInstallRecord(
            environmentId = safeId,
            status = EnvironmentInstallStatus.FAILED,
            sourceType = RootfsSourceType.LOCAL_TARBALL,
            pendingLocalUri = sourceUri.toString(),
            targetArch = env.targetArch,
            errorMessage = t.message ?: "Tarball import failed",
          )
        )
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

  fun cancelInstall(environmentId: String, notifyService: Boolean = true) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    val repo = EnvironmentRepository.get()
    val env = repo.get(safeId)
    val hasActiveState =
      activeCalls.containsKey(safeId) ||
        activeJobs.containsKey(safeId) ||
        _installStates.value.containsKey(safeId) ||
        (env != null && !env.isReady && env.installStatus != EnvironmentInstallStatus.NOT_INSTALLED)

    // Strict idempotency guard: break recursive service/state-flow cancellation loops.
    if (!hasActiveState || !cancellingIds.add(safeId)) {
      return
    }

    AppLogger.info("RootfsInstaller", "User cancelled install for $safeId")
    activeCalls.remove(safeId)?.cancel()
    activeJobs.remove(safeId)?.cancel()
    clearState(safeId)
    scope.launch {
      try {
        val record = installStore.getRecord(safeId)
        if (record?.pendingFileName?.isNotBlank() == true) {
          File(cacheRoot, "${record.pendingFileName}.part").delete()
        }
        installStore.removeRecord(safeId)
        val latestEnv = repo.get(safeId)
        if (latestEnv != null && !latestEnv.isReady) {
          cleanupPartialRootfs(repo.rootfsDir(safeId))
          repo.updateInstallStatus(safeId, EnvironmentInstallStatus.NOT_INSTALLED)
        }
      } finally {
        cancellingIds.remove(safeId)
      }
    }
    if (notifyService) {
      RootfsInstallService.cancelInstall(appContext, safeId)
    }
  }

  /** Pauses active network calls on FGS timeout without wiping `.part` files or install records. */
  fun pauseActiveDownloadsForTimeout() {
    activeCalls.values.forEach { it.cancel() }
    activeCalls.clear()
    activeJobs.values.forEach { it.cancel() }
    activeJobs.clear()
    AppLogger.warn("RootfsInstaller", "Paused active installs cleanly on FGS timeout; .part files preserved for resume")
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

  private fun finalizeContainerRootfs(
    environmentId: String,
    rootfsDir: File,
    username: String,
    hostname: String,
    settings: EnvironmentSettings,
  ) {
    val hasShell =
      listOf(
        "/bin/bash",
        "/usr/bin/bash",
        "/bin/zsh",
        "/usr/bin/zsh",
        "/bin/sh",
        "/usr/bin/sh",
        "/bin/ash",
        "/bin/busybox",
        "/usr/bin/busybox",
      ).any { path ->
        File(rootfsDir, path.trimStart('/')).isSymbolicLinkOrExists()
      }
    if (!hasShell) {
      throw IOException("Extracted archive does not appear to contain a valid Linux rootfs (no shell binary found)")
    }

    val safeUser = Sanitizer.sanitizeUnixUsername(username)
    val safeHost = Sanitizer.sanitizeHostname(hostname)
    val dnsList = Sanitizer.sanitizeDnsServers(settings.dnsServers)

    val etcDir = Sanitizer.resolveSafeChild(rootfsDir, "etc").apply { mkdirs() }
    val resolvFile = Sanitizer.resolveSafeChild(rootfsDir, "etc/resolv.conf")
    if (resolvFile.isSymbolicLinkOrExists()) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching { Files.deleteIfExists(resolvFile.toPath()) }
      }
      runCatching { Os.remove(resolvFile.absolutePath) }
      resolvFile.delete()
    }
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
    AppLogger.info("RootfsInstaller", "Finalized rootfs config for $environmentId (DNS=${dnsList.joinToString(",")})")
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

  private fun statusToStage(status: EnvironmentInstallStatus): RootfsInstallStage =
    when (status) {
      EnvironmentInstallStatus.NOT_INSTALLED -> RootfsInstallStage.RESOLVING
      EnvironmentInstallStatus.DOWNLOADING -> RootfsInstallStage.DOWNLOADING
      EnvironmentInstallStatus.VERIFYING -> RootfsInstallStage.VERIFYING
      EnvironmentInstallStatus.EXTRACTING -> RootfsInstallStage.EXTRACTING
      EnvironmentInstallStatus.CONFIGURING -> RootfsInstallStage.CONFIGURING
      EnvironmentInstallStatus.FAILED -> RootfsInstallStage.FAILED
      EnvironmentInstallStatus.READY -> RootfsInstallStage.COMPLETED
    }

  private fun File.isSymbolicLinkOrExists(): Boolean =
    exists() ||
      (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
        runCatching { Files.isSymbolicLink(toPath()) }.getOrDefault(false)) ||
      !runCatching { Os.readlink(absolutePath) }.getOrNull().isNullOrEmpty()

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
     * Resumable HTTPS downloader with HTTP `Range: bytes=<offset>-` support, `.part` file
     * preservation across `SocketException`/`IOException`, exponential backoff retry,
     * multi-mirror failover after 2 failed attempts on a mirror, and milestone logging.
     */
    suspend fun downloadFileResumable(
      client: OkHttpClient,
      environmentId: String,
      url: String,
      targetFile: File,
      maxAttempts: Int = 6,
      initialBackoffMs: Long = 1_500L,
      maxBackoffMs: Long = 30_000L,
      registerCall: (Call) -> Unit = {},
      clearCall: () -> Unit = {},
      onProgress: (downloadedBytes: Long, totalBytes: Long, attempt: Int, maxAttempts: Int, note: String) -> Unit = { _, _, _, _, _ -> },
      urls: List<String> = listOf(url),
    ) {
      targetFile.parentFile?.mkdirs()
      val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
      val mirrorList = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty { listOf(url) }
      val effectiveMaxAttempts = max(maxAttempts, mirrorList.size * 2)
      var mirrorIndex = 0
      var failuresOnCurrentMirror = 0
      var lastMilestonePct = -1
      var attempt = 0
      var backoffMs = initialBackoffMs

      while (attempt < effectiveMaxAttempts) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        attempt++
        val activeUrl = mirrorList[mirrorIndex]
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (existingBytes > 0L) {
          AppLogger.info(
            "RootfsInstaller",
            "Resuming download for $environmentId at byte offset $existingBytes from mirror ${mirrorIndex + 1}/${mirrorList.size} ($activeUrl, attempt $attempt/$effectiveMaxAttempts)",
          )
        } else {
          AppLogger.info(
            "RootfsInstaller",
            "Starting fresh download for $environmentId from mirror ${mirrorIndex + 1}/${mirrorList.size} ($activeUrl, attempt $attempt/$effectiveMaxAttempts)",
          )
        }

        val reqBuilder =
          Request.Builder()
            .url(activeUrl)
            .header("User-Agent", "YAS-Android/1.0")
            .header("Accept-Encoding", "identity")
        if (existingBytes > 0L) {
          reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = client.newCall(reqBuilder.build())
        registerCall(call)

        try {
          var completed = false
          call.execute().use { response ->
            val code = response.code
            if (code == 416) {
              val contentRange = response.header("Content-Range").orEmpty()
              val reportedTotal =
                Regex("""\*/(\d+)""").find(contentRange)?.groupValues?.getOrNull(1)?.toLongOrNull()
              if (reportedTotal != null && existingBytes == reportedTotal && existingBytes > 0L) {
                AppLogger.info("RootfsInstaller", "HTTP 416 matches full file size ($reportedTotal B); finalizing")
                finalizePartFile(partFile, targetFile)
                completed = true
                return@use
              } else {
                AppLogger.warn("RootfsInstaller", "HTTP 416 offset mismatch (existing=$existingBytes, header=$contentRange); resetting .part")
                partFile.delete()
                throw RetryableDownloadException("Range reset required (HTTP 416)")
              }
            }

            if (code == 408 || code == 429 || code in 500..599) {
              throw RetryableDownloadException("Transient HTTP $code from $activeUrl")
            }
            if (!response.isSuccessful) {
              throw RetryableHttpStatusException(code, "HTTP $code downloading rootfs from $activeUrl")
            }

            val body = response.body ?: throw RetryableDownloadException("Empty download response")
            val isPartial = (code == 206 && existingBytes > 0L)
            val totalBytes =
              if (isPartial) {
                parseTotalFromContentRange(response.header("Content-Range"))
                  ?: body.contentLength().let { if (it > 0L) existingBytes + it else -1L }
              } else {
                body.contentLength()
              }

            var downloaded = if (isPartial) existingBytes else 0L
            var lastUiUpdateMs = 0L

            onProgress(
              downloaded,
              totalBytes,
              attempt,
              effectiveMaxAttempts,
              if (isPartial) "Resumed at ${downloaded / (1024 * 1024)} MB" else "Downloading rootfs archive",
            )

            body.byteStream().use { input ->
              FileOutputStream(partFile, isPartial).use { output ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                  if (Thread.currentThread().isInterrupted) throw CancellationException("Interrupted")
                  val read = input.read(buffer)
                  if (read <= 0) break
                  output.write(buffer, 0, read)
                  downloaded += read

                  if (totalBytes > 0L) {
                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                    val milestone =
                      when {
                        pct >= 100 -> 100
                        pct >= 75 -> 75
                        pct >= 50 -> 50
                        pct >= 25 -> 25
                        pct >= 10 -> 10
                        else -> -1
                      }
                    if (milestone > lastMilestonePct) {
                      lastMilestonePct = milestone
                      AppLogger.info(
                        "RootfsInstaller",
                        "Download progress [$environmentId]: $milestone% ($downloaded / $totalBytes bytes)",
                      )
                    }
                  }

                  val now = System.currentTimeMillis()
                  if (now - lastUiUpdateMs >= 180L) {
                    lastUiUpdateMs = now
                    onProgress(downloaded, totalBytes, attempt, effectiveMaxAttempts, "")
                  }
                }
              }
            }

            onProgress(downloaded, totalBytes, attempt, effectiveMaxAttempts, "Download complete")
            finalizePartFile(partFile, targetFile)
            completed = true
          }
          clearCall()
          if (completed) {
            AppLogger.info("RootfsInstaller", "Download finished for $environmentId (${targetFile.length()} bytes)")
            return
          }
        } catch (ce: CancellationException) {
          clearCall()
          throw ce
        } catch (t: Throwable) {
          clearCall()
          failuresOnCurrentMirror++
          val hasNextMirror = mirrorIndex + 1 < mirrorList.size
          val retryable =
            t is RetryableDownloadException ||
              t is RetryableHttpStatusException ||
              t is SocketException ||
              t is SocketTimeoutException ||
              t is InterruptedIOException ||
              t is EOFException ||
              t is IOException ||
              hasNextMirror

          if (failuresOnCurrentMirror >= 2 && hasNextMirror) {
            mirrorIndex++
            failuresOnCurrentMirror = 0
            backoffMs = initialBackoffMs
            AppLogger.warn(
              "RootfsInstaller",
              "Switching to fallback mirror ${mirrorIndex + 1}/${mirrorList.size} (${mirrorList[mirrorIndex]}) for $environmentId after 2 failed attempts (${t.message})",
            )
          }

          if (!retryable || attempt >= effectiveMaxAttempts) {
            AppLogger.error(
              "RootfsInstaller",
              "Download aborted for $environmentId after $attempt attempts (preserved .part=${partFile.length()} B): ${t.message}",
              t,
            )
            throw t
          }

          val preservedBytes = if (partFile.exists()) partFile.length() else 0L
          AppLogger.warn(
            "RootfsInstaller",
            "Network interruption [${t.javaClass.simpleName}] for $environmentId on attempt $attempt/$effectiveMaxAttempts: ${t.message}. Preserved $preservedBytes B in .part; retrying in ${backoffMs}ms",
          )
          onProgress(
            preservedBytes,
            -1L,
            attempt,
            effectiveMaxAttempts,
            "Retrying on mirror ${mirrorIndex + 1}/${mirrorList.size} in ${backoffMs / 1000}s (attempt $attempt/$effectiveMaxAttempts)",
          )
          delay(backoffMs)
          backoffMs = min(backoffMs * 2L, maxBackoffMs)
        }
      }
    }

    private fun finalizePartFile(partFile: File, targetFile: File) {
      if (targetFile.exists()) targetFile.delete()
      if (!partFile.renameTo(targetFile)) {
        partFile.copyTo(targetFile, overwrite = true)
        partFile.delete()
      }
    }

    internal fun parseTotalFromContentRange(header: String?): Long? {
      if (header.isNullOrBlank()) return null
      val totalStr = header.substringAfter('/', missingDelimiterValue = "").trim()
      return if (totalStr.isNotEmpty() && totalStr != "*") totalStr.toLongOrNull() else null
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

    fun computeSha256(file: File): String {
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

  private class RetryableDownloadException(message: String) : IOException(message)
  private class RetryableHttpStatusException(val statusCode: Int, message: String) : IOException(message)
}
