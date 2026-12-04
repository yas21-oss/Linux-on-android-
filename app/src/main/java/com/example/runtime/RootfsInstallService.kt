package com.example.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.logging.AppLogger
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class RootfsInstallService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val activeTasks = ConcurrentHashMap<String, Job>()

  override fun onCreate() {
    super.onCreate()
    ensureNotificationChannel()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    promoteToForeground(
      buildNotification(
        environmentId = intent?.getStringExtra(EXTRA_ENV_ID).orEmpty(),
        title = "Preparing Linux Rootfs",
        detail = "Running background rootfs installer...",
        bytesProcessed = 0L,
        totalBytes = -1L,
      )
    )

    if (intent == null) {
      // OS restarted START_STICKY service after low-memory kill; resume persisted tasks.
      AppLogger.info("RootfsService", "START_STICKY restart received; checking interrupted installs")
      RootfsInstaller.getInstance(applicationContext).resumePendingInstallsIfAny()
      return START_STICKY
    }

    val action = intent.action
    val rawEnvId = intent.getStringExtra(EXTRA_ENV_ID).orEmpty()
    val safeId = runCatching { Sanitizer.sanitizeEnvironmentId(rawEnvId) }.getOrNull()
    val installer = RootfsInstaller.getInstance(applicationContext)

    when (action) {
      ACTION_CANCEL -> {
        if (safeId != null) {
          activeTasks.remove(safeId)?.cancel()
          installer.cancelInstall(safeId, notifyService = false)
        }
        stopIfIdle()
      }

      ACTION_START_HTTPS -> {
        if (safeId == null) {
          stopIfIdle()
          return START_NOT_STICKY
        }
        val customUrl = intent.getStringExtra(EXTRA_CUSTOM_URL)
        val customSha = intent.getStringExtra(EXTRA_CUSTOM_SHA256)
        activeTasks.remove(safeId)?.cancel()
        val job =
          serviceScope.launch {
            try {
              installer.executeHttpsInstall(
                environmentId = safeId,
                customUrlOverride = customUrl,
                customSha256Override = customSha,
                onProgressNotification = { st -> updateProgressNotification(st) },
              )
            } catch (_: CancellationException) {
              // Cancellation handled cleanly inside RootfsInstaller.
            } finally {
              activeTasks.remove(safeId)
              stopIfIdle()
            }
          }
        activeTasks[safeId] = job
      }

      ACTION_START_TARBALL -> {
        if (safeId == null) {
          stopIfIdle()
          return START_NOT_STICKY
        }
        val uriStr = intent.getStringExtra(EXTRA_SOURCE_URI)
        val uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (uri == null) {
          stopIfIdle()
          return START_NOT_STICKY
        }
        activeTasks.remove(safeId)?.cancel()
        val job =
          serviceScope.launch {
            try {
              installer.executeLocalTarballInstall(
                environmentId = safeId,
                sourceUri = uri,
                onProgressNotification = { st -> updateProgressNotification(st) },
              )
            } catch (_: CancellationException) {
              // Handled cleanly.
            } finally {
              activeTasks.remove(safeId)
              stopIfIdle()
            }
          }
        activeTasks[safeId] = job
      }

      else -> stopIfIdle()
    }

    return START_STICKY
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    AppLogger.warn("RootfsService", "Foreground service timeout reached (fgsType=$fgsType); pausing safely")
    RootfsInstaller.getInstance(applicationContext).pauseActiveDownloadsForTimeout()
    activeTasks.values.forEach { it.cancel() }
    activeTasks.clear()
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf(startId)
  }

  override fun onDestroy() {
    activeTasks.clear()
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun stopIfIdle() {
    if (activeTasks.isEmpty()) {
      ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
    }
  }

  private fun promoteToForeground(notification: Notification) {
    val fgsType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
      } else {
        0
      }
    runCatching {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }.onFailure {
      AppLogger.warn("RootfsService", "startForeground fallback: ${it.message}")
    }
  }

  private fun updateProgressNotification(state: RootfsInstallState) {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val notification =
      buildNotification(
        environmentId = state.environmentId,
        title = "${state.stage.label} (${state.environmentId})",
        detail = state.detail.ifBlank { state.stage.label },
        bytesProcessed = state.bytesProcessed,
        totalBytes = state.totalBytes,
      )
    nm.notify(NOTIFICATION_ID, notification)
  }

  private fun buildNotification(
    environmentId: String,
    title: String,
    detail: String,
    bytesProcessed: Long,
    totalBytes: Long,
  ): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val cancelIntent =
      PendingIntent.getService(
        this,
        environmentId.hashCode(),
        Intent(this, RootfsInstallService::class.java).apply {
          action = ACTION_CANCEL
          putExtra(EXTRA_ENV_ID, environmentId)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val pct =
      if (totalBytes > 0L && bytesProcessed >= 0L) {
        ((bytesProcessed * 100L) / totalBytes).toInt().coerceIn(0, 100)
      } else {
        0
      }
    val indeterminate = totalBytes <= 0L
    val sizeInfo =
      if (totalBytes > 0L) {
        "${bytesProcessed / (1024 * 1024)} / ${totalBytes / (1024 * 1024)} MB ($pct%)"
      } else if (bytesProcessed > 0L) {
        "${bytesProcessed / (1024 * 1024)} MB"
      } else {
        detail
      }

    val builder =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(title)
        .setContentText("$detail • $sizeInfo")
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setContentIntent(openIntent)
        .setProgress(100, pct, indeterminate)

    if (environmentId.isNotBlank()) {
      builder.addAction(0, getString(R.string.home_action_cancel_install), cancelIntent)
    }
    return builder.build()
  }

  private fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val existing = nm.getNotificationChannel(CHANNEL_ID)
      if (existing == null) {
        val channel =
          NotificationChannel(
            CHANNEL_ID,
            "Linux Rootfs Installer",
            NotificationManager.IMPORTANCE_LOW,
          ).apply {
            description = "Progress notifications for downloading and extracting Linux rootfs archives"
          }
        nm.createNotificationChannel(channel)
      }
    }
  }

  companion object {
    private const val CHANNEL_ID = "yas_rootfs_install"
    private const val NOTIFICATION_ID = 4107

    const val ACTION_START_HTTPS = "com.example.runtime.action.START_HTTPS_INSTALL"
    const val ACTION_START_TARBALL = "com.example.runtime.action.START_TARBALL_INSTALL"
    const val ACTION_CANCEL = "com.example.runtime.action.CANCEL_INSTALL"

    const val EXTRA_ENV_ID = "extra_env_id"
    const val EXTRA_CUSTOM_URL = "extra_custom_url"
    const val EXTRA_CUSTOM_SHA256 = "extra_custom_sha256"
    const val EXTRA_SOURCE_URI = "extra_source_uri"

    fun startHttpsInstall(
      context: Context,
      environmentId: String,
      customUrl: String? = null,
      customSha256: String? = null,
    ) {
      val intent =
        Intent(context, RootfsInstallService::class.java).apply {
          action = ACTION_START_HTTPS
          putExtra(EXTRA_ENV_ID, environmentId)
          if (!customUrl.isNullOrBlank()) putExtra(EXTRA_CUSTOM_URL, customUrl)
          if (!customSha256.isNullOrBlank()) putExtra(EXTRA_CUSTOM_SHA256, customSha256)
        }
      runCatching { ContextCompat.startForegroundService(context, intent) }
        .onFailure {
          AppLogger.warn("RootfsService", "Falling back to startService for $environmentId: ${it.message}")
          runCatching { context.startService(intent) }
        }
    }

    fun startTarballInstall(context: Context, environmentId: String, sourceUri: Uri) {
      val intent =
        Intent(context, RootfsInstallService::class.java).apply {
          action = ACTION_START_TARBALL
          putExtra(EXTRA_ENV_ID, environmentId)
          putExtra(EXTRA_SOURCE_URI, sourceUri.toString())
        }
      runCatching { ContextCompat.startForegroundService(context, intent) }
        .onFailure {
          AppLogger.warn("RootfsService", "Falling back to startService for tarball $environmentId: ${it.message}")
          runCatching { context.startService(intent) }
        }
    }

    fun cancelInstall(context: Context, environmentId: String) {
      val intent =
        Intent(context, RootfsInstallService::class.java).apply {
          action = ACTION_CANCEL
          putExtra(EXTRA_ENV_ID, environmentId)
        }
      runCatching { context.startService(intent) }
    }
  }
}
