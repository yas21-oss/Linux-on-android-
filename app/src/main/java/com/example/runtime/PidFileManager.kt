package com.example.runtime

import android.os.Process
import com.example.logging.AppLogger
import java.io.File

object PidFileManager {
  const val PID_RUNTIME = "runtime.pid"
  const val PID_TERMINAL = "terminal.pid"
  const val PID_VNC = "vnc.pid"
  const val PID_WEBSOCKIFY = "websockify.pid"

  fun pidsDir(envsRoot: File, environmentId: String): File {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    return File(File(envsRoot, safeId), "pids").apply { mkdirs() }
  }

  fun pidFile(envsRoot: File, environmentId: String, name: String): File =
    File(pidsDir(envsRoot, environmentId), name)

  fun writePid(envsRoot: File, environmentId: String, name: String, pid: Int) {
    if (pid <= 0) return
    val file = pidFile(envsRoot, environmentId, name)
    file.writeText("$pid\n")
  }

  fun readPid(envsRoot: File, environmentId: String, name: String): Int? {
    val file = pidFile(envsRoot, environmentId, name)
    if (!file.exists()) return null
    return runCatching { file.readText().trim().toIntOrNull() }.getOrNull()?.takeIf { it > 0 }
  }

  fun isPidAlive(pid: Int): Boolean {
    if (pid <= 0) return false
    if (File("/proc/$pid").exists()) return true
    return runCatching {
        Process.sendSignal(pid, 0)
        true
      }
      .getOrDefault(false)
  }

  fun stopPidFile(envsRoot: File, environmentId: String, name: String): Boolean {
    val file = pidFile(envsRoot, environmentId, name)
    val pid = readPid(envsRoot, environmentId, name)
    if (pid != null && isPidAlive(pid)) {
      terminatePid(pid)
      AppLogger.info("PidManager", "Stopped $name (pid=$pid) for $environmentId")
    }
    return file.delete()
  }

  fun stopAllForEnvironment(envsRoot: File, environmentId: String) {
    listOf(PID_WEBSOCKIFY, PID_VNC, PID_TERMINAL, PID_RUNTIME).forEach { name ->
      stopPidFile(envsRoot, environmentId, name)
    }
    // Also clean any extra *.pid files inside pids/
    pidsDir(envsRoot, environmentId).listFiles { f -> f.extension == "pid" }?.forEach { extra ->
      val pid = runCatching { extra.readText().trim().toIntOrNull() }.getOrNull()
      if (pid != null && pid > 0 && isPidAlive(pid)) {
        terminatePid(pid)
      }
      extra.delete()
    }
  }

  private fun terminatePid(pid: Int) {
    // 15 = SIGTERM, 9 = SIGKILL
    runCatching { Process.sendSignal(pid, 15) }
    val deadline = System.currentTimeMillis() + 500L
    while (System.currentTimeMillis() < deadline && isPidAlive(pid)) {
      try {
        Thread.sleep(50L)
      } catch (_: InterruptedException) {
        break
      }
    }
    if (isPidAlive(pid)) {
      runCatching { Process.sendSignal(pid, 9) }
    }
  }
}
