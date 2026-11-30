package com.example.logging

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LogLevel(val label: String) {
  DEBUG("DEBUG"),
  INFO("INFO"),
  WARN("WARN"),
  ERROR("ERROR"),
}

data class LogEntry(
  val id: Long,
  val level: LogLevel?,
  val rawLine: String,
)

object AppLogger {
  private const val LOG_DIR_NAME = "logs"
  private const val LOG_FILE_NAME = "linuxbox.log"
  private const val ROTATED_LOG_FILE_NAME = "linuxbox.log.1"
  private const val MAX_FILE_BYTES = 1024L * 1024L
  const val MAX_IN_MEMORY_LINES = 2000

  private val lock = Any()
  private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "YAS-AppLogger-IO").apply { isDaemon = true }
  }
  private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

  @Volatile private var verboseEnabled: Boolean = false
  private var initialized: Boolean = false
  private var crashHandlerInstalled: Boolean = false

  private var logsDir: File? = null
  private var logFile: File? = null
  private var rotatedLogFile: File? = null

  private var appVersionLabel: String = "unknown"
  private var androidVersionLabel: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
  private var deviceModelLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
  private var cpuAbiLabel: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

  private var nextEntryId: Long = 1L
  private val recentEntries = ArrayDeque<LogEntry>(MAX_IN_MEMORY_LINES)
  private val _entriesFlow = MutableStateFlow<List<LogEntry>>(emptyList())
  val entriesFlow: StateFlow<List<LogEntry>> = _entriesFlow.asStateFlow()

  fun init(context: Context) {
    val appContext = context.applicationContext
    val shouldLoadAsync: Boolean
    synchronized(lock) {
      if (!initialized) {
        val dir = File(appContext.filesDir, LOG_DIR_NAME)
        logsDir = dir
        logFile = File(dir, LOG_FILE_NAME)
        rotatedLogFile = File(dir, ROTATED_LOG_FILE_NAME)

        appVersionLabel = resolveAppVersion(appContext)
        androidVersionLabel = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        deviceModelLabel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        cpuAbiLabel = Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "unknown" }

        installCrashHandlerLocked()
        initialized = true
        shouldLoadAsync = true
      } else {
        shouldLoadAsync = false
      }
    }
    if (shouldLoadAsync) {
      ioExecutor.execute {
        synchronized(lock) {
          ensureLogFileReadyLocked()
          loadRecentFromDiskLocked()
        }
      }
    }
  }

  fun setVerboseEnabled(enabled: Boolean) {
    verboseEnabled = enabled
  }

  fun isVerboseEnabled(): Boolean = verboseEnabled

  fun debug(tag: String, message: String) {
    log(LogLevel.DEBUG, tag, message)
  }

  fun info(tag: String, message: String) {
    log(LogLevel.INFO, tag, message)
  }

  fun warn(tag: String, message: String) {
    log(LogLevel.WARN, tag, message)
  }

  fun error(tag: String, message: String, throwable: Throwable? = null) {
    val fullMessage =
      if (throwable != null) {
        "$message\n${throwable.stackTraceToString().trimEnd()}"
      } else {
        message
      }
    log(LogLevel.ERROR, tag, fullMessage)
  }

  fun log(level: LogLevel, tag: String, message: String) {
    logInternal(level = level, tag = tag, message = message, flushSynchronously = false)
  }

  private fun logInternal(
    level: LogLevel,
    tag: String,
    message: String,
    flushSynchronously: Boolean,
  ) {
    if (level == LogLevel.DEBUG && !verboseEnabled) {
      return
    }
    forwardToLogcat(level, tag, message)

    val timestamp = synchronized(lock) { timestampFormat.format(Date()) }
    val formattedBlock = "$timestamp [${level.label}] [$tag] $message"
    val lines = formattedBlock.split('\n').map { it.trimEnd('\r') }

    synchronized(lock) {
      lines.forEach { line ->
        appendInMemoryLocked(LogEntry(id = nextEntryId++, level = level, rawLine = line))
      }
      _entriesFlow.value = recentEntries.toList()
      if (flushSynchronously && logFile != null) {
        writeLinesWithRotationLocked(lines)
      }
    }

    if (!flushSynchronously && logFile != null) {
      ioExecutor.execute {
        synchronized(lock) {
          writeLinesWithRotationLocked(lines)
        }
      }
    }
  }

  fun refreshFromDisk() {
    synchronized(lock) {
      ensureLogFileReadyLocked()
      loadRecentFromDiskLocked()
    }
  }

  fun getLastLinesText(maxLines: Int = 300): String {
    synchronized(lock) {
      val target = logFile ?: return ""
      val lines = ArrayList<String>()
      val activeLines = readLinesSafely(target)
      if (activeLines.size < maxLines) {
        val archive = rotatedLogFile
        if (archive != null && archive.exists()) {
          val needed = maxLines - activeLines.size
          val archiveLines = readLinesSafely(archive)
          if (archiveLines.isNotEmpty()) {
            lines.addAll(archiveLines.takeLast(needed))
          }
        }
      }
      lines.addAll(activeLines.takeLast(maxLines))
      return lines.takeLast(maxLines).joinToString("\n")
    }
  }

  fun getShareableLogFile(): File? {
    synchronized(lock) {
      ensureLogFileReadyLocked()
      return logFile?.takeIf { it.exists() }
    }
  }

  fun clearLogs() {
    synchronized(lock) {
      rotatedLogFile?.let { archive ->
        if (archive.exists()) archive.delete()
      }
      logFile?.let { active ->
        if (active.exists()) active.delete()
      }
      recentEntries.clear()
      nextEntryId = 1L
      ensureLogFileReadyLocked()
      loadRecentFromDiskLocked()
    }
    info("AppLogger", "Diagnostic log cleared by user")
  }

  private fun installCrashHandlerLocked() {
    if (crashHandlerInstalled) return
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      try {
        val stack = throwable.stackTraceToString().trimEnd()
        logInternal(
          level = LogLevel.ERROR,
          tag = "CrashHandler",
          message = "Uncaught exception on thread '${thread.name}':\n$stack",
          flushSynchronously = true,
        )
      } catch (_: Throwable) {
        // Ensure the original uncaught exception handler always executes.
      } finally {
        previousHandler?.uncaughtException(thread, throwable)
      }
    }
    crashHandlerInstalled = true
  }

  private fun ensureLogFileReadyLocked() {
    val dir = logsDir ?: return
    if (!dir.exists()) {
      dir.mkdirs()
    }
    val active = logFile ?: return
    if (!active.exists() || active.length() == 0L) {
      writeHeaderLocked(active)
    }
  }

  private fun writeLinesWithRotationLocked(lines: List<String>) {
    val active = logFile ?: return
    ensureLogFileReadyLocked()
    val payload = lines.joinToString(separator = "\n", postfix = "\n")
    val payloadBytes = payload.toByteArray(Charsets.UTF_8).size.toLong()

    if (active.exists() && active.length() + payloadBytes >= MAX_FILE_BYTES) {
      rotateLogFileLocked()
    }

    runCatching {
      active.appendText(payload, Charsets.UTF_8)
    }
  }

  private fun rotateLogFileLocked() {
    val active = logFile ?: return
    val archive = rotatedLogFile ?: return
    if (archive.exists()) {
      archive.delete()
    }
    if (active.exists()) {
      val renamed = active.renameTo(archive)
      if (!renamed) {
        runCatching {
          active.copyTo(archive, overwrite = true)
          active.delete()
        }
      }
    }
    writeHeaderLocked(active)
  }

  private fun writeHeaderLocked(target: File) {
    val header =
      buildString {
        appendLine("=== YAS Diagnostic Log ===")
        appendLine("App Version : $appVersionLabel")
        appendLine("Android     : $androidVersionLabel")
        appendLine("Device      : $deviceModelLabel")
        appendLine("CPU ABI     : $cpuAbiLabel")
        appendLine("===============================")
      }
    runCatching {
      target.writeText(header, Charsets.UTF_8)
    }
  }

  private fun loadRecentFromDiskLocked() {
    val active = logFile ?: return
    val lines = readLinesSafely(active).takeLast(MAX_IN_MEMORY_LINES)
    recentEntries.clear()
    var lastDetectedLevel: LogLevel? = null
    lines.forEach { line ->
      val parsedLevel = parseLineLevel(line)
      val effectiveLevel =
        when {
          parsedLevel != null -> {
            lastDetectedLevel = parsedLevel
            parsedLevel
          }
          isHeaderLine(line) -> {
            lastDetectedLevel = null
            null
          }
          else -> lastDetectedLevel
        }
      appendInMemoryLocked(LogEntry(id = nextEntryId++, level = effectiveLevel, rawLine = line))
    }
    _entriesFlow.value = recentEntries.toList()
  }

  private fun appendInMemoryLocked(entry: LogEntry) {
    if (recentEntries.size >= MAX_IN_MEMORY_LINES) {
      recentEntries.removeFirst()
    }
    recentEntries.addLast(entry)
  }

  private fun readLinesSafely(file: File): List<String> {
    if (!file.exists()) return emptyList()
    return runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
  }

  private fun parseLineLevel(line: String): LogLevel? {
    return when {
      line.contains(" [ERROR] ") -> LogLevel.ERROR
      line.contains(" [WARN] ") -> LogLevel.WARN
      line.contains(" [INFO] ") -> LogLevel.INFO
      line.contains(" [DEBUG] ") -> LogLevel.DEBUG
      else -> null
    }
  }

  private fun isHeaderLine(line: String): Boolean {
    return line.startsWith("=== YAS Diagnostic Log ===") ||
      line.startsWith("=== LinuxBox Diagnostic Log ===") ||
      line.startsWith("App Version :") ||
      line.startsWith("Android     :") ||
      line.startsWith("Device      :") ||
      line.startsWith("CPU ABI     :") ||
      line.startsWith("===============================")
  }

  private fun resolveAppVersion(context: Context): String {
    return runCatching {
      val packageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(0),
          )
        } else {
          @Suppress("DEPRECATION")
          context.packageManager.getPackageInfo(context.packageName, 0)
        }
      val versionName = packageInfo.versionName ?: "1.0"
      val versionCode =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          packageInfo.longVersionCode
        } else {
          @Suppress("DEPRECATION")
          packageInfo.versionCode.toLong()
        }
      "$versionName ($versionCode)"
    }.getOrDefault("1.0")
  }

  private fun forwardToLogcat(level: LogLevel, tag: String, message: String) {
    runCatching {
      when (level) {
        LogLevel.DEBUG -> Log.d(tag, message)
        LogLevel.INFO -> Log.i(tag, message)
        LogLevel.WARN -> Log.w(tag, message)
        LogLevel.ERROR -> Log.e(tag, message)
      }
    }
  }
}
