package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.logging.AppLogger
import com.example.model.EnvironmentInstallStatus
import com.example.model.RootfsSourceType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.installStateDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "linuxbox_install_state")

data class PersistedInstallRecord(
  val environmentId: String,
  val status: EnvironmentInstallStatus,
  val sourceType: RootfsSourceType = RootfsSourceType.OFFICIAL_CATALOG,
  val pendingUrl: String = "",
  val pendingFileName: String = "",
  val pendingSha256: String = "",
  val pendingLocalUri: String = "",
  val targetArch: String = "arm64-v8a",
  val bytesDownloaded: Long = 0L,
  val totalBytes: Long = -1L,
  val errorMessage: String? = null,
  val retryCount: Int = 0,
  val updatedAtMs: Long = System.currentTimeMillis(),
) {
  val isInterruptedActive: Boolean
    get() =
      status == EnvironmentInstallStatus.DOWNLOADING ||
        status == EnvironmentInstallStatus.VERIFYING ||
        status == EnvironmentInstallStatus.EXTRACTING ||
        status == EnvironmentInstallStatus.CONFIGURING

  fun toJsonString(): String =
    JSONObject()
      .put("environmentId", environmentId)
      .put("status", status.name)
      .put("sourceType", sourceType.name)
      .put("pendingUrl", pendingUrl)
      .put("pendingFileName", pendingFileName)
      .put("pendingSha256", pendingSha256)
      .put("pendingLocalUri", pendingLocalUri)
      .put("targetArch", targetArch)
      .put("bytesDownloaded", bytesDownloaded)
      .put("totalBytes", totalBytes)
      .put("errorMessage", errorMessage.orEmpty())
      .put("retryCount", retryCount)
      .put("updatedAtMs", updatedAtMs)
      .toString()

  companion object {
    fun fromJsonString(raw: String): PersistedInstallRecord? {
      return runCatching {
          val obj = JSONObject(raw)
          val envId = obj.getString("environmentId")
          val status =
            EnvironmentInstallStatus.entries.firstOrNull {
              it.name == obj.optString("status")
            } ?: EnvironmentInstallStatus.NOT_INSTALLED
          val sourceType =
            RootfsSourceType.entries.firstOrNull {
              it.name == obj.optString("sourceType")
            } ?: RootfsSourceType.OFFICIAL_CATALOG
          PersistedInstallRecord(
            environmentId = envId,
            status = status,
            sourceType = sourceType,
            pendingUrl = obj.optString("pendingUrl", ""),
            pendingFileName = obj.optString("pendingFileName", ""),
            pendingSha256 = obj.optString("pendingSha256", ""),
            pendingLocalUri = obj.optString("pendingLocalUri", ""),
            targetArch = obj.optString("targetArch", "arm64-v8a"),
            bytesDownloaded = obj.optLong("bytesDownloaded", 0L),
            totalBytes = obj.optLong("totalBytes", -1L),
            errorMessage = obj.optString("errorMessage", "").takeIf { it.isNotBlank() },
            retryCount = obj.optInt("retryCount", 0),
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
          )
        }
        .getOrNull()
    }
  }
}

class EnvironmentInstallStore private constructor(private val dataStore: DataStore<Preferences>) {
  val recordsFlow: Flow<Map<String, PersistedInstallRecord>> =
    dataStore.data.map { prefs ->
      val out = LinkedHashMap<String, PersistedInstallRecord>()
      prefs.asMap().forEach { (key, value) ->
        if (key.name.startsWith(KEY_PREFIX) && value is String) {
          PersistedInstallRecord.fromJsonString(value)?.let { rec ->
            out[rec.environmentId] = rec
          }
        }
      }
      out
    }

  suspend fun saveRecord(record: PersistedInstallRecord) {
    val key = stringPreferencesKey("$KEY_PREFIX${record.environmentId}")
    dataStore.edit { prefs -> prefs[key] = record.toJsonString() }
  }

  suspend fun getRecord(environmentId: String): PersistedInstallRecord? {
    val key = stringPreferencesKey("$KEY_PREFIX$environmentId")
    val raw = dataStore.data.first()[key] ?: return null
    return PersistedInstallRecord.fromJsonString(raw)
  }

  suspend fun removeRecord(environmentId: String) {
    val key = stringPreferencesKey("$KEY_PREFIX$environmentId")
    dataStore.edit { prefs -> prefs.remove(key) }
  }

  suspend fun getInterruptedRecords(): List<PersistedInstallRecord> {
    return runCatching {
        recordsFlow.first().values.filter { it.isInterruptedActive }
      }
      .onFailure { AppLogger.warn("InstallStore", "Failed reading interrupted records: ${it.message}") }
      .getOrDefault(emptyList())
  }

  companion object {
    private const val KEY_PREFIX = "env_install_"
    @Volatile private var instance: EnvironmentInstallStore? = null

    fun getInstance(context: Context): EnvironmentInstallStore {
      return instance
        ?: synchronized(this) {
          instance
            ?: EnvironmentInstallStore(context.applicationContext.installStateDataStore).also {
              instance = it
            }
        }
    }
  }
}
