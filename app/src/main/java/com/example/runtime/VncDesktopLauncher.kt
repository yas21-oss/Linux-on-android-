package com.example.runtime

import android.content.Context
import com.example.data.EnvironmentRepository
import com.example.logging.AppLogger
import com.example.model.DesktopOption
import com.example.model.DesktopResolutionPreset
import com.example.model.EnvironmentSettings
import com.example.model.LinuxEnvironment
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed interface DesktopLaunchResult {
  data class Ready(
    val novncUrl: String,
    val vncPort: Int,
    val novncPort: Int,
    val geometry: String,
    val desktopName: String,
  ) : DesktopLaunchResult

  data class MissingBinaries(val status: ProotBinaryStatus.Missing) : DesktopLaunchResult

  data class NotReady(
    val environmentName: String,
    val installState: RootfsInstallState?,
  ) : DesktopLaunchResult

  data class Error(val message: String) : DesktopLaunchResult
}

class VncDesktopLauncher(private val context: Context) {
  private val appContext = context.applicationContext
  private val envsRoot = File(appContext.filesDir, "envs")

  suspend fun launchDesktop(
    environmentId: String,
    onProgress: (String) -> Unit,
  ): DesktopLaunchResult =
    withContext(Dispatchers.IO) {
      val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
      val repo = EnvironmentRepository.get()
      val env = repo.get(safeId) ?: return@withContext DesktopLaunchResult.Error("Environment not found")

      val binaryStatus = ProotBinaryResolver.resolve(appContext)
      if (binaryStatus is ProotBinaryStatus.Missing) {
        return@withContext DesktopLaunchResult.MissingBinaries(binaryStatus)
      }
      val ready = binaryStatus as ProotBinaryStatus.Ready

      val installer = RootfsInstaller.getInstance(appContext)
      val activeInstall = installer.installStates.value[safeId]
      if (!env.isReady || !installer.isEnvironmentReady(safeId)) {
        return@withContext DesktopLaunchResult.NotReady(env.name, activeInstall)
      }

      val runtimeManager = EnvironmentRuntimeManager.getInstance(appContext)
      val startResult = runtimeManager.ensureStartedForDesktop(safeId)
      if (startResult.isFailure) {
        return@withContext DesktopLaunchResult.Error(
          startResult.exceptionOrNull()?.message ?: "Failed to start container runtime"
        )
      }

      val settings = repo.getSettings(safeId) ?: EnvironmentSettings(name = env.name)
      val effectiveDesktop =
        if (env.desktop == DesktopOption.NONE) DesktopOption.XFCE else env.desktop
      val displayNum = ((safeId.hashCode() and 0x7FFFFFFF) % 40) + 1
      val vncPort = 5900 + displayNum
      val novncPort = 6080 + displayNum
      val geometry = resolveGeometry(settings.desktopResolution)
      val novncUrl =
        "http://127.0.0.1:$novncPort/vnc.html?autoconnect=true&resize=scale&host=127.0.0.1&port=$novncPort"

      // Reuse already running session if noVNC port responds
      if (isLoopbackPortOpen(novncPort)) {
        runtimeManager.registerDesktopRunning(safeId)
        return@withContext DesktopLaunchResult.Ready(
          novncUrl = novncUrl,
          vncPort = vncPort,
          novncPort = novncPort,
          geometry = geometry,
          desktopName = effectiveDesktop.displayName,
        )
      }

      val rootfs = repo.rootfsDir(safeId)
      val needsInstall = !areDesktopPackagesInstalled(rootfs, effectiveDesktop)
      if (needsInstall) {
        onProgress("Provisioning ${effectiveDesktop.displayName}, TigerVNC, and noVNC...")
        val installOutcome =
          installDesktopPackages(repo, ready, env, settings, effectiveDesktop, onProgress)
        if (installOutcome != null) {
          return@withContext DesktopLaunchResult.Error(installOutcome)
        }
      }

      onProgress("Starting TigerVNC (:$displayNum) and noVNC on 127.0.0.1:$novncPort...")
      val spawnError =
        startVncAndNovncProcesses(
          repo = repo,
          ready = ready,
          env = env,
          settings = settings,
          desktop = effectiveDesktop,
          displayNum = displayNum,
          vncPort = vncPort,
          novncPort = novncPort,
          geometry = geometry,
        )
      if (spawnError != null) {
        return@withContext DesktopLaunchResult.Error(spawnError)
      }

      var readySocket = false
      repeat(24) {
        if (isLoopbackPortOpen(novncPort)) {
          readySocket = true
          return@repeat
        }
        delay(500L)
      }

      if (!readySocket) {
        stopDesktop(safeId)
        return@withContext DesktopLaunchResult.Error(
          "noVNC/websockify did not start listening on 127.0.0.1:$novncPort within 12 seconds. Check Diagnostic Log for Xvnc/websockify errors."
        )
      }

      runtimeManager.registerDesktopRunning(safeId)
      AppLogger.info(
        "Desktop",
        "${effectiveDesktop.displayName}/noVNC active for $safeId at 127.0.0.1:$novncPort ($geometry)",
      )
      DesktopLaunchResult.Ready(
        novncUrl = novncUrl,
        vncPort = vncPort,
        novncPort = novncPort,
        geometry = geometry,
        desktopName = effectiveDesktop.displayName,
      )
    }

  fun stopDesktop(environmentId: String) {
    val safeId = Sanitizer.sanitizeEnvironmentId(environmentId)
    PidFileManager.stopPidFile(envsRoot, safeId, PidFileManager.PID_WEBSOCKIFY)
    PidFileManager.stopPidFile(envsRoot, safeId, PidFileManager.PID_VNC)
    AppLogger.info("Desktop", "Stopped VNC/noVNC processes for $safeId")
  }

  private fun areDesktopPackagesInstalled(rootfs: File, desktop: DesktopOption): Boolean {
    val hasXvnc =
      listOf("usr/bin/Xtigervnc", "usr/bin/Xvnc", "usr/bin/vncserver").any {
        File(rootfs, it).exists()
      }
    val hasDe =
      when (desktop) {
        DesktopOption.LXDE ->
          listOf("usr/bin/startlxde", "usr/bin/lxsession", "usr/bin/openbox").any {
            File(rootfs, it).exists()
          }
        DesktopOption.XFCE,
        DesktopOption.NONE ->
          listOf("usr/bin/xfce4-session", "usr/bin/startxfce4").any {
            File(rootfs, it).exists()
          }
      }
    val hasWebsockify =
      listOf("usr/bin/websockify", "usr/local/bin/websockify").any {
        File(rootfs, it).exists()
      }
    val hasNovnc =
      listOf(
        "usr/share/novnc/vnc.html",
        "usr/share/novnc/vnc_lite.html",
        "usr/share/webapps/novnc/vnc.html",
      ).any { File(rootfs, it).exists() }
    return hasXvnc && hasDe && hasWebsockify && hasNovnc
  }

  private fun installDesktopPackages(
    repo: EnvironmentRepository,
    ready: ProotBinaryStatus.Ready,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    desktop: DesktopOption,
    onProgress: (String) -> Unit,
  ): String? {
    val rootfs = repo.rootfsDir(env.id)
    val isLxde = desktop == DesktopOption.LXDE

    val script =
      when {
        File(rootfs, "usr/bin/apt-get").exists() -> {
          val dePkgs = if (isLxde) "lxde-core lxterminal openbox" else "xfce4 xfce4-terminal"
          """
          export DEBIAN_FRONTEND=noninteractive
          apt-get update && apt-get install -y --no-install-recommends \
            $dePkgs dbus-x11 tigervnc-standalone-server novnc websockify
          """.trimIndent()
        }
        File(rootfs, "usr/bin/pacman").exists() -> {
          val dePkgs = if (isLxde) "lxde lxterminal" else "xfce4 xfce4-terminal"
          """
          pacman -Sy --noconfirm $dePkgs tigervnc novnc python-websockify dbus
          """.trimIndent()
        }
        File(rootfs, "sbin/apk").exists() -> {
          val dePkgs = if (isLxde) "lxpanel pcmanfm openbox lxterminal" else "xfce4 xfce4-terminal"
          """
          apk update && apk add --no-cache $dePkgs dbus tigervnc novnc websockify
          """.trimIndent()
        }
        File(rootfs, "usr/bin/dnf").exists() -> {
          val dePkgs = if (isLxde) "lxde-common lxpanel lxsession lxterminal" else "xfce4-session xfce4-panel xfwm4 xfce4-terminal"
          """
          dnf install -y $dePkgs tigervnc-server novnc python3-websockify dbus-x11
          """.trimIndent()
        }
        File(rootfs, "usr/bin/zypper").exists() -> {
          val dePkgs = if (isLxde) "lxde-common lxpanel lxsession lxterminal" else "xfce4-session xfce4-panel xfwm4 xfce4-terminal"
          """
          zypper --non-interactive install $dePkgs tigervnc novnc python3-websockify dbus-1-x11
          """.trimIndent()
        }
        File(rootfs, "usr/bin/xbps-install").exists() -> {
          val dePkgs = if (isLxde) "lxde lxterminal" else "xfce4 xfce4-terminal"
          """
          xbps-install -Syu && xbps-install -y $dePkgs tigervnc novnc websockify dbus
          """.trimIndent()
        }
        else -> {
          return "Could not detect a supported package manager (apt-get, pacman, apk, dnf, zypper, xbps) inside ${env.name}."
        }
      }

    val spec =
      ProotCommandBuilder.buildSpec(
        repo = repo,
        binaryStatus = ready,
        env = env,
        settings = settings,
        preferredShell = "/bin/sh",
        guestCommand = listOf("/bin/sh", "-c", script),
      )

    val pb = ProcessBuilder(spec.argv)
    pb.directory(spec.workingDir)
    pb.redirectErrorStream(true)
    pb.environment().putAll(spec.envMap)

    return try {
      val proc = pb.start()
      val tailLines = ArrayDeque<String>(20)
      proc.inputStream.bufferedReader().useLines { lines ->
        lines.forEach { line ->
          if (tailLines.size >= 20) tailLines.removeFirst()
          tailLines.addLast(line)
          val trimmed = line.trim()
          if (trimmed.isNotEmpty()) {
            onProgress(trimmed.take(72))
          }
        }
      }
      val finished = proc.waitFor(10, TimeUnit.MINUTES)
      val code = if (finished) proc.exitValue() else -1
      if (!finished) {
        proc.destroyForcibly()
        "Timed out installing desktop packages inside ${env.name}"
      } else if (code != 0) {
        val tail = tailLines.joinToString("\n").takeLast(400)
        "Desktop package install failed (exit=$code):\n$tail"
      } else {
        null
      }
    } catch (e: Exception) {
      "Failed running desktop setup: ${e.message}"
    }
  }

  private fun startVncAndNovncProcesses(
    repo: EnvironmentRepository,
    ready: ProotBinaryStatus.Ready,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    desktop: DesktopOption,
    displayNum: Int,
    vncPort: Int,
    novncPort: Int,
    geometry: String,
  ): String? {
    stopDesktop(env.id)

    val deStartCmd =
      when (desktop) {
        DesktopOption.LXDE -> "if command -v startlxde >/dev/null 2>&1; then exec startlxde; else openbox-session & exec lxpanel; fi"
        DesktopOption.XFCE,
        DesktopOption.NONE -> "exec startxfce4"
      }

    val launchScript =
      """
      mkdir -p "${'$'}HOME/.vnc" /tmp/.X11-unix
      chmod 1777 /tmp/.X11-unix 2>/dev/null || true
      rm -f "/tmp/.X${displayNum}-lock" "/tmp/.X11-unix/X${displayNum}"
      cat > "${'$'}HOME/.vnc/xstartup" << 'EOF'
#!/bin/sh
unset SESSION_MANAGER
unset DBUS_SESSION_BUS_ADDRESS
if command -v dbus-launch >/dev/null 2>&1; then
  eval $(dbus-launch --sh-syntax)
fi
$deStartCmd
EOF
      chmod +x "${'$'}HOME/.vnc/xstartup"
      XVNC_BIN=$(command -v Xtigervnc || command -v Xvnc)
      "${'$'}XVNC_BIN" :$displayNum -rfbport $vncPort -localhost yes -SecurityTypes None -geometry $geometry -depth 24 >/tmp/xvnc_${displayNum}.log 2>&1 &
      XVNC_PID=${'$'}!
      echo "${'$'}XVNC_PID" > /run/yas-pids/${PidFileManager.PID_VNC}
      sleep 1
      DISPLAY=:$displayNum "${'$'}HOME/.vnc/xstartup" >/tmp/de_${displayNum}.log 2>&1 &
      NOVNC_WEB=/usr/share/novnc
      [ -d /usr/share/webapps/novnc ] && NOVNC_WEB=/usr/share/webapps/novnc
      exec websockify --web "${'$'}NOVNC_WEB" 127.0.0.1:$novncPort 127.0.0.1:$vncPort >/tmp/websockify_${displayNum}.log 2>&1
      """.trimIndent()

    return try {
      val wrappedScript =
        "echo \$\$ > /run/yas-pids/${PidFileManager.PID_WEBSOCKIFY}; $launchScript"
      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = ready,
          env = env,
          settings = settings,
          preferredShell = "/bin/sh",
          guestCommand = listOf("/bin/sh", "-c", wrappedScript),
          displayPort = displayNum,
        )
      val pb = ProcessBuilder(spec.argv)
      pb.directory(spec.workingDir)
      pb.redirectErrorStream(true)
      pb.environment().putAll(spec.envMap)
      pb.start()
      null
    } catch (e: IOException) {
      "Failed starting VNC/noVNC: ${e.message}"
    }
  }

  private fun resolveGeometry(preset: DesktopResolutionPreset): String =
    when (preset) {
      DesktopResolutionPreset.RES_1280X720 -> "1280x720"
      DesktopResolutionPreset.RES_1600X900 -> "1600x900"
      DesktopResolutionPreset.RES_1920X1080 -> "1920x1080"
      DesktopResolutionPreset.AUTO -> "1280x720"
    }

  private fun isLoopbackPortOpen(port: Int): Boolean {
    return runCatching {
        Socket().use { socket ->
          socket.connect(InetSocketAddress("127.0.0.1", port), 350)
          true
        }
      }
      .getOrDefault(false)
  }
}
