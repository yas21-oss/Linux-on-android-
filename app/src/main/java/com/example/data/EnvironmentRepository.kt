package com.example.data

import android.content.Context
import com.example.logging.AppLogger
import com.example.model.AutoOpenTarget
import com.example.model.DesktopOption
import com.example.model.DesktopResolutionPreset
import com.example.model.DistroOption
import com.example.model.EnvironmentConfig
import com.example.model.EnvironmentInstallStatus
import com.example.model.EnvironmentSettings
import com.example.model.EnvironmentStatus
import com.example.model.LinuxEnvironment
import com.example.model.formatMbSize
import com.example.runtime.DistroCatalog
import com.example.runtime.Sanitizer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Real environment storage. Each environment lives in:
 *   filesDir/envs/<id>/env.json   (metadata + settings + install status)
 *   filesDir/envs/<id>/rootfs/    (Linux filesystem)
 * No passwords are stored here.
 */
class EnvironmentRepository private constructor(context: Context) {
  private val appContext = context.applicationContext
  private val root = File(appContext.filesDir, "envs").apply { mkdirs() }

  private val _environments = MutableStateFlow<List<LinuxEnvironment>>(emptyList())
  val environments: StateFlow<List<LinuxEnvironment>> = _environments.asStateFlow()

  fun rootfsDir(id: String): File {
    val safeId = Sanitizer.sanitizeEnvironmentId(id)
    return File(File(root, safeId), "rootfs")
  }

  fun get(id: String): LinuxEnvironment? = _environments.value.firstOrNull { it.id == id }

  @Synchronized
  fun refresh() {
    val loaded =
      root.listFiles { f -> f.isDirectory }
        .orEmpty()
        .mapNotNull { dir -> readEnvironment(dir) }
        .sortedBy { it.name }
    _environments.value = loaded
  }

  /** Returns the created environment, or throws IllegalArgumentException with a readable message. */
  @Synchronized
  fun create(config: EnvironmentConfig): LinuxEnvironment {
    val name = Sanitizer.sanitizeAlias(config.name)
    require(_environments.value.none { it.name == name }) { "An environment named \"$name\" already exists" }
    val id = Sanitizer.sanitizeEnvironmentId("env-" + UUID.randomUUID().toString().take(8))
    val safeUsername = Sanitizer.sanitizeUnixUsername(config.username)
    val safeHostname = Sanitizer.sanitizeHostname(config.hostname)
    val safeDistroId = config.distroId.trim().ifBlank { config.distro.id }
    val catalogEntry = DistroCatalog.findEntry(appContext, safeDistroId)
    val displayName =
      config.distroDisplayName.ifBlank { catalogEntry?.displayName ?: config.distro.displayName }
    val versionTag =
      config.distroVersionTag.ifBlank { catalogEntry?.versionTag ?: config.distro.versionTag }
    val badgeCode =
      config.distroBadgeCode.ifBlank { catalogEntry?.badgeCode ?: config.distro.badgeCode }
    val safeArch =
      Sanitizer.sanitizeTargetArch(config.targetArch, DistroCatalog.primarySupportedAbi())
    val safeCustomUrl = Sanitizer.sanitizeOptionalHttpUrl(config.customRootfsUrl)
    val safeCustomSha = Sanitizer.sanitizeOptionalSha256(config.customSha256)

    val dir = File(root, id)
    check(dir.mkdirs()) { "Could not create environment folder" }
    rootfsDir(id).mkdirs()
    val json =
      JSONObject()
        .put("id", id)
        .put("name", name)
        .put("distro", safeDistroId)
        .put("distroDisplayName", displayName)
        .put("distroVersionTag", versionTag)
        .put("distroBadgeCode", badgeCode)
        .put("targetArch", safeArch)
        .put("customRootfsUrl", safeCustomUrl)
        .put("customSha256", safeCustomSha)
        .put("desktop", config.desktop.name)
        .put("username", safeUsername)
        .put("hostname", safeHostname)
        .put("packages", config.extraPackages.joinToString(","))
        .put("installed", false)
        .put("installStatus", EnvironmentInstallStatus.NOT_INSTALLED.name)
        .put("createdAt", System.currentTimeMillis())
        .put("settings", settingsToJson(EnvironmentSettings(name = name)))
    File(dir, "env.json").writeText(json.toString(2))
    AppLogger.info("EnvironmentRepo", "Created environment $id ($name, $safeDistroId, arch=$safeArch)")
    refresh()
    return get(id)!!
  }

  @Synchronized
  fun delete(id: String) {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(id) }.getOrNull() ?: return
    val dir = File(root, safeId)
    if (dir.exists()) dir.deleteRecursively()
    AppLogger.info("EnvironmentRepo", "Deleted environment $safeId")
    refresh()
  }

  fun getExtraPackages(id: String): List<String> {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(id) }.getOrNull() ?: return emptyList()
    val file = File(File(root, safeId), "env.json")
    if (!file.exists()) return emptyList()
    return runCatching {
        JSONObject(file.readText())
          .optString("packages", "")
          .split(',')
          .map { it.trim() }
          .filter { it.isNotEmpty() }
      }
      .getOrDefault(emptyList())
  }

  @Synchronized
  fun importCloudProfileIfMissing(
    id: String,
    name: String,
    distro: DistroOption,
    desktop: DesktopOption,
    username: String,
    hostname: String,
    extraPackages: List<String>,
    settings: EnvironmentSettings,
  ) {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(id) }.getOrNull() ?: return
    val dir = File(root, safeId)
    val envJsonFile = File(dir, "env.json")
    if (envJsonFile.exists()) return
    val safeName = Sanitizer.sanitizeAlias(name)
    if (_environments.value.any { it.name == safeName }) return
    if (!dir.mkdirs() && !dir.exists()) return
    rootfsDir(safeId).mkdirs()
    val json =
      JSONObject()
        .put("id", safeId)
        .put("name", safeName)
        .put("distro", distro.id)
        .put("distroDisplayName", distro.displayName)
        .put("distroVersionTag", distro.versionTag)
        .put("distroBadgeCode", distro.badgeCode)
        .put("targetArch", DistroCatalog.primarySupportedAbi())
        .put("customRootfsUrl", "")
        .put("customSha256", "")
        .put("desktop", desktop.name)
        .put("username", Sanitizer.sanitizeUnixUsername(username))
        .put("hostname", Sanitizer.sanitizeHostname(hostname))
        .put("packages", extraPackages.joinToString(","))
        .put("installed", false)
        .put("installStatus", EnvironmentInstallStatus.NOT_INSTALLED.name)
        .put("createdAt", System.currentTimeMillis())
        .put("settings", settingsToJson(settings.copy(name = safeName)))
    envJsonFile.writeText(json.toString(2))
    AppLogger.info("EnvironmentRepo", "Imported cloud environment profile $safeId ($safeName)")
    refresh()
  }

  fun getSettings(id: String): EnvironmentSettings? {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(id) }.getOrNull() ?: return null
    val file = File(File(root, safeId), "env.json")
    if (!file.exists()) return null
    return runCatching { settingsFromJson(JSONObject(file.readText()).getJSONObject("settings")) }
      .getOrNull()
  }

  @Synchronized
  fun saveSettings(id: String, settings: EnvironmentSettings) {
    val safeId = Sanitizer.sanitizeEnvironmentId(id)
    val file = File(File(root, safeId), "env.json")
    if (!file.exists()) return
    val json = JSONObject(file.readText())
    val newName = Sanitizer.sanitizeAlias(settings.name.ifBlank { json.getString("name") })
    json.put("name", newName)
    json.put("settings", settingsToJson(settings.copy(name = newName)))
    file.writeText(json.toString(2))
    AppLogger.info("EnvironmentRepo", "Saved settings for $safeId")
    refresh()
  }

  @Synchronized
  fun markInstalled(id: String, installed: Boolean) {
    updateInstallStatus(
      id = id,
      status =
        if (installed) EnvironmentInstallStatus.READY
        else EnvironmentInstallStatus.NOT_INSTALLED,
    )
  }

  @Synchronized
  fun updateInstallStatus(id: String, status: EnvironmentInstallStatus) {
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(id) }.getOrNull() ?: return
    val file = File(File(root, safeId), "env.json")
    if (!file.exists()) return
    val json = JSONObject(file.readText())
    json.put("installStatus", status.name)
    json.put("installed", status == EnvironmentInstallStatus.READY)
    file.writeText(json.toString(2))
    refresh()
  }

  private fun readEnvironment(dir: File): LinuxEnvironment? {
    val file = File(dir, "env.json")
    if (!file.exists()) return null
    return runCatching {
        val j = JSONObject(file.readText())
        val distroId = j.getString("distro")
        val legacyDistro = DistroOption.fromId(distroId)
        val catalogEntry = DistroCatalog.findEntry(appContext, distroId)
        val displayName =
          j.optString("distroDisplayName", "").ifBlank {
            catalogEntry?.displayName ?: legacyDistro.displayName
          }
        val versionTag =
          j.optString("distroVersionTag", "").ifBlank {
            catalogEntry?.versionTag ?: legacyDistro.versionTag
          }
        val badgeCode =
          j.optString("distroBadgeCode", "").ifBlank {
            catalogEntry?.badgeCode ?: legacyDistro.badgeCode
          }
        val targetArch =
          Sanitizer.sanitizeTargetArch(
            j.optString("targetArch", ""),
            DistroCatalog.primarySupportedAbi(),
          )
        val customUrl = j.optString("customRootfsUrl", "")
        val customSha = j.optString("customSha256", "")

        val installedFlag = j.optBoolean("installed", false)
        val storedStatus =
          j.optString("installStatus", "").let { raw ->
            EnvironmentInstallStatus.entries.firstOrNull { it.name == raw }
          }
        val resolvedStatus =
          storedStatus
            ?: if (installedFlag) EnvironmentInstallStatus.READY else EnvironmentInstallStatus.NOT_INSTALLED
        val isReady = installedFlag && resolvedStatus == EnvironmentInstallStatus.READY
        val sizeMb =
          (dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)).toInt()
        LinuxEnvironment(
          id = j.getString("id"),
          name = j.getString("name"),
          distro = legacyDistro,
          distroId = distroId,
          distroDisplayName = displayName,
          distroVersionTag = versionTag,
          distroBadgeCode = badgeCode,
          targetArch = targetArch,
          customRootfsUrl = customUrl,
          customSha256 = customSha,
          status = EnvironmentStatus.STOPPED,
          installStatus = resolvedStatus,
          desktop =
            runCatching { DesktopOption.valueOf(j.getString("desktop")) }
              .getOrDefault(DesktopOption.NONE),
          username = j.getString("username"),
          hostname = j.getString("hostname"),
          diskUsageLabel = if (isReady) formatMbSize(sizeMb) else resolvedStatus.label,
          uptimeLabel = "Stopped",
          installed = isReady,
        )
      }
      .onFailure {
        AppLogger.info("EnvironmentRepo", "Skipping unreadable env at ${dir.name}: ${it.message}")
      }
      .getOrNull()
  }

  private fun settingsToJson(s: EnvironmentSettings): JSONObject =
    JSONObject()
      .put("dns", s.dnsServers)
      .put("resolution", s.desktopResolution.name)
      .put("startup", s.startupCommand)
      .put("autoOpen", s.autoOpenOnStart.name)
      .put("useRootChroot", s.useRootChroot)

  private fun settingsFromJson(j: JSONObject): EnvironmentSettings =
    EnvironmentSettings(
      dnsServers = j.optString("dns", "1.1.1.1, 8.8.8.8"),
      desktopResolution =
        runCatching { DesktopResolutionPreset.valueOf(j.getString("resolution")) }
          .getOrDefault(DesktopResolutionPreset.AUTO),
      startupCommand = j.optString("startup", ""),
      autoOpenOnStart =
        runCatching { AutoOpenTarget.valueOf(j.getString("autoOpen")) }
          .getOrDefault(AutoOpenTarget.NOTHING),
      useRootChroot = j.optBoolean("useRootChroot", false),
    )

  companion object {
    @Volatile private var instance: EnvironmentRepository? = null

    fun init(context: Context) {
      if (instance == null) {
        synchronized(this) {
          if (instance == null) instance = EnvironmentRepository(context.applicationContext)
        }
      }
    }

    fun get(): EnvironmentRepository =
      instance ?: error("EnvironmentRepository.init(context) must be called in Application.onCreate")
  }
}
