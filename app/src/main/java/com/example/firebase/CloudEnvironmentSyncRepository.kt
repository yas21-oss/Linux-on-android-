package com.example.firebase

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.example.model.AutoOpenTarget
import com.example.model.DesktopOption
import com.example.model.DesktopResolutionPreset
import com.example.model.DistroOption
import com.example.model.EnvironmentSettings
import com.example.model.LinuxEnvironment
import com.example.runtime.Sanitizer
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

@Keep
@IgnoreExtraProperties
data class CloudEnvironment(
  @com.google.firebase.firestore.DocumentId val id: String = "",
  val userId: String = "",
  val name: String = "",
  val distroId: String = DistroOption.UBUNTU.id,
  val desktopName: String = DesktopOption.NONE.name,
  val username: String = "dev",
  val hostname: String = "linuxbox",
  val extraPackages: List<String> = emptyList(),
  val dnsServers: String = "1.1.1.1, 8.8.8.8",
  val desktopResolution: String = DesktopResolutionPreset.AUTO.name,
  val startupCommand: String = "",
  val autoOpenOnStart: String = AutoOpenTarget.NOTHING.name,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toSettings(): EnvironmentSettings =
    EnvironmentSettings(
      name = name,
      dnsServers = dnsServers.ifBlank { "1.1.1.1, 8.8.8.8" },
      desktopResolution =
        enumValues<DesktopResolutionPreset>().firstOrNull { it.name == desktopResolution }
          ?: DesktopResolutionPreset.AUTO,
      startupCommand = startupCommand,
      autoOpenOnStart =
        enumValues<AutoOpenTarget>().firstOrNull { it.name == autoOpenOnStart }
          ?: AutoOpenTarget.NOTHING,
    )

  fun resolvedDistro(): DistroOption =
    enumValues<DistroOption>().firstOrNull { it.id == distroId } ?: DistroOption.UBUNTU

  fun resolvedDesktop(): DesktopOption =
    enumValues<DesktopOption>().firstOrNull { it.name == desktopName } ?: DesktopOption.NONE
}

class CloudEnvironmentSyncRepository(
  private val db: FirebaseFirestore,
  private val auth: FirebaseAuth = Firebase.auth,
) {
  constructor(context: Context) : this(
    db =
      FirebaseFirestore.getInstance(
        context.applicationContext.getString(R.string.firestore_database_id)
      )
  )

  private fun requireUserId(): String =
    auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

  fun observeEnvironments(userId: String): Flow<List<CloudEnvironment>> = flow {
    require(userId.isNotBlank()) { "Authenticated userId required" }
    val path = "users/$userId/environments"
    emitAll(
      db.collection("users")
        .document(userId)
        .collection("environments")
        .snapshots()
        .map { snapshot ->
          snapshot.toObjects(
            CloudEnvironment::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
          )
        }
        .catch { error ->
          val firestoreError =
            generateSequence(error) { it.cause }
              .filterIsInstance<FirebaseFirestoreException>()
              .firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val toLog = firestoreError ?: (error as? Exception)
          if (toLog != null && auth.currentUser?.uid == userId) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw error
        }
    )
  }

  suspend fun createEnvironmentRecord(
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    extraPackages: List<String>,
  ): Result<Unit> {
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/environments/${env.id}"
    return try {
      val uid = requireUserId()
      val safeId = Sanitizer.sanitizeEnvironmentId(env.id)
      val safeName = Sanitizer.sanitizeAlias(env.name).take(32)
      val safeUser = Sanitizer.sanitizeUnixUsername(env.username).take(31)
      val safeHost = Sanitizer.sanitizeHostname(env.hostname).take(63)
      val safeDns =
        settings.dnsServers.trim().ifBlank { "1.1.1.1, 8.8.8.8" }.take(120)
      val safeStartup = settings.startupCommand.take(500)
      val cleanPackages = extraPackages.map { it.trim().take(64) }.filter { it.isNotEmpty() }.take(20)

      val docRef =
        db.collection("users").document(uid).collection("environments").document(safeId)
      docPath = docRef.path

      val payload =
        mapOf(
          "userId" to uid,
          "name" to safeName,
          "distroId" to env.distro.id,
          "desktopName" to env.desktop.name,
          "username" to safeUser,
          "hostname" to safeHost,
          "extraPackages" to cleanPackages,
          "dnsServers" to safeDns,
          "desktopResolution" to settings.desktopResolution.name,
          "startupCommand" to safeStartup,
          "autoOpenOnStart" to settings.autoOpenOnStart.name,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        )
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docPath)
      Result.failure(e)
    }
  }

  suspend fun updateEnvironmentSettings(
    envId: String,
    settings: EnvironmentSettings,
  ): Result<Unit> {
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/environments/$envId"
    return try {
      val uid = requireUserId()
      val safeId = Sanitizer.sanitizeEnvironmentId(envId)
      val docRef =
        db.collection("users").document(uid).collection("environments").document(safeId)
      docPath = docRef.path

      val safeName = Sanitizer.sanitizeAlias(settings.name).take(32)
      val safeDns = settings.dnsServers.trim().ifBlank { "1.1.1.1, 8.8.8.8" }.take(120)
      val safeStartup = settings.startupCommand.take(500)

      docRef
        .update(
          mapOf(
            "name" to safeName,
            "dnsServers" to safeDns,
            "desktopResolution" to settings.desktopResolution.name,
            "startupCommand" to safeStartup,
            "autoOpenOnStart" to settings.autoOpenOnStart.name,
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        )
        .await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, docPath)
      Result.failure(e)
    }
  }

  suspend fun deleteEnvironmentRecord(envId: String): Result<Unit> {
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/environments/$envId"
    return try {
      val uid = requireUserId()
      val safeId = Sanitizer.sanitizeEnvironmentId(envId)
      val docRef =
        db.collection("users").document(uid).collection("environments").document(safeId)
      docPath = docRef.path
      docRef.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, docPath)
      Result.failure(e)
    }
  }
}
