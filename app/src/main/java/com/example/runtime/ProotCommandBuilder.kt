package com.example.runtime

import android.system.Os
import com.example.data.EnvironmentRepository
import com.example.logging.AppLogger
import com.example.model.EnvironmentSettings
import com.example.model.LinuxEnvironment
import java.io.File
import java.nio.file.Files

data class ProotLaunchSpec(
  val executable: String,
  val argv: List<String>,
  val envMap: Map<String, String>,
  val workingDir: File,
  val rootfsDir: File,
  val libStageDir: File,
  val homeInGuest: String,
  val resolvedShell: String,
  val qemuBinaryUsed: File? = null,
  val usingRootChroot: Boolean = false,
) {
  fun envArray(): Array<String> = envMap.entries.map { "${it.key}=${it.value}" }.toTypedArray()

  fun formattedCommandLine(): String =
    argv.joinToString(" ") { arg ->
      if (arg.any { it.isWhitespace() || it == '\'' || it == '"' || it == '$' }) {
        Sanitizer.shellSingleQuote(arg)
      } else {
        arg
      }
    }
}

object ProotCommandBuilder {
  private val STANDARD_SHELL_ORDER =
    listOf(
      "/bin/bash",
      "/usr/bin/bash",
      "/bin/zsh",
      "/usr/bin/zsh",
      "/bin/sh",
      "/usr/bin/sh",
    )

  /**
   * Checks whether [guestPath] exists inside [rootfsDir], including symlinks whose target is an
   * absolute container path (such as `/bin/sh -> /bin/busybox` in Alpine) which appear broken when
   * resolved from the Android host namespace.
   */
  fun guestBinaryPresent(rootfsDir: File, guestPath: String): Boolean {
    val hostFile = File(rootfsDir, guestPath.trimStart('/'))
    if (hostFile.exists()) return true
    val isNioSymlink =
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        runCatching { Files.isSymbolicLink(hostFile.toPath()) }.getOrDefault(false)
      } else {
        false
      }
    if (isNioSymlink) return true
    val linkTarget = runCatching { Os.readlink(hostFile.absolutePath) }.getOrNull()
    return !linkTarget.isNullOrEmpty()
  }

  /**
   * Selects a guest shell inside [rootfsDir] in strict priority order:
   * `/bin/bash`, `/bin/zsh`, `/bin/sh`, then `"busybox sh"`. Never hardcodes `/bin/bash`.
   */
  fun resolveContainerShell(rootfsDir: File, preferredShell: String): String {
    val sanitizedPreferred = Sanitizer.sanitizeShellPath(preferredShell)
    if (sanitizedPreferred != "/bin/bash" && guestBinaryPresent(rootfsDir, sanitizedPreferred)) {
      return sanitizedPreferred
    }
    for (candidate in STANDARD_SHELL_ORDER) {
      if (guestBinaryPresent(rootfsDir, candidate)) {
        return candidate
      }
    }
    if (guestBinaryPresent(rootfsDir, "/bin/busybox") || guestBinaryPresent(rootfsDir, "/usr/bin/busybox")) {
      return "busybox sh"
    }
    throw IllegalStateException("No shell binary found inside rootfs (${rootfsDir.absolutePath})")
  }

  /**
   * Builds a safe shell script invocation for containers where `/bin/sh` might live at `/usr/bin/sh`
   * or require `/bin/busybox sh`.
   */
  fun buildShellScriptCommand(rootfsDir: File, script: String): List<String> {
    return when {
      guestBinaryPresent(rootfsDir, "/bin/sh") -> listOf("/bin/sh", "-c", script)
      guestBinaryPresent(rootfsDir, "/usr/bin/sh") -> listOf("/usr/bin/sh", "-c", script)
      guestBinaryPresent(rootfsDir, "/bin/bash") -> listOf("/bin/bash", "-c", script)
      guestBinaryPresent(rootfsDir, "/bin/busybox") -> listOf("/bin/busybox", "sh", "-c", script)
      guestBinaryPresent(rootfsDir, "/usr/bin/busybox") -> listOf("/usr/bin/busybox", "sh", "-c", script)
      else -> listOf("/bin/sh", "-c", script)
    }
  }

  private fun buildInteractiveShellCommand(rootfsDir: File, resolvedShell: String): List<String> {
    if (resolvedShell == "busybox sh") {
      val busyboxPath =
        if (guestBinaryPresent(rootfsDir, "/bin/busybox")) "/bin/busybox" else "/usr/bin/busybox"
      return listOf(busyboxPath, "sh", "-l")
    }
    val entrySh =
      when {
        guestBinaryPresent(rootfsDir, "/bin/sh") -> "/bin/sh"
        guestBinaryPresent(rootfsDir, "/usr/bin/sh") -> "/usr/bin/sh"
        else -> null
      }
    if (entrySh != null) {
      val candidates =
        listOf(resolvedShell, "/bin/bash", "/usr/bin/bash", "/bin/zsh", "/usr/bin/zsh", "/bin/sh", "/usr/bin/sh")
          .distinct()
          .joinToString(" ")
      val execChain =
        "for s in $candidates; do if [ -x \"\$s\" ]; then exec \"\$s\" -l; fi; done; " +
          "if command -v busybox >/dev/null 2>&1; then exec busybox sh -l; fi; " +
          "echo 'Command not found: no runnable shell in rootfs' >&2; exit 127"
      return listOf(entrySh, "-c", execChain)
    }
    return listOf(resolvedShell, "-l")
  }

  fun prepareEnvironmentFiles(
    repo: EnvironmentRepository,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
  ) {
    val safeId = Sanitizer.sanitizeEnvironmentId(env.id)
    val rootfs = repo.rootfsDir(safeId)
    val envBase = rootfs.parentFile ?: error("Missing environment directory")
    File(envBase, "tmp").mkdirs()
    File(envBase, "shm").mkdirs()
    File(envBase, "pids").mkdirs()
    File(envBase, "lib-stage").mkdirs()

    val etcDir = Sanitizer.resolveSafeChild(rootfs, "etc").apply { mkdirs() }
    val dnsServers = Sanitizer.sanitizeDnsServers(settings.dnsServers)
    val resolv = Sanitizer.resolveSafeChild(rootfs, "etc/resolv.conf")
    val wasSymlink = isHostSymlink(resolv)
    if (wasSymlink || resolv.exists()) {
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        runCatching { Files.deleteIfExists(resolv.toPath()) }
      }
      runCatching { Os.remove(resolv.absolutePath) }
      resolv.delete()
    }
    resolv.writeText(dnsServers.joinToString("\n", postfix = "\n") { "nameserver $it" })
    AppLogger.info(
      "PRootDNS",
      "Wrote regular /etc/resolv.conf for $safeId (wasSymlink=$wasSymlink, isFile=${resolv.isFile}, isSymlink=${isHostSymlink(resolv)}, servers=${dnsServers.joinToString(",")})",
    )

    val safeHost = Sanitizer.sanitizeHostname(env.hostname)
    Sanitizer.resolveSafeChild(rootfs, "etc/hostname").writeText("$safeHost\n")
    val hosts = Sanitizer.resolveSafeChild(rootfs, "etc/hosts")
    if (!hosts.exists()) {
      hosts.writeText("127.0.0.1\tlocalhost $safeHost\n::1\tlocalhost\n")
    }

    val safeUser = Sanitizer.sanitizeUnixUsername(env.username)
    Sanitizer.resolveSafeChild(rootfs, "root").mkdirs()
    Sanitizer.resolveSafeChild(rootfs, "home/$safeUser").mkdirs()
    Sanitizer.resolveSafeChild(rootfs, "tmp").mkdirs()
    etcDir.mkdirs()
  }

  /**
   * Creates a runtime library staging directory containing `libtalloc.so.2 -> <nativeLibDir>/libtalloc.so`
   * and `libandroid-shmem.so -> <nativeLibDir>/libandroid-shmem.so` so PRoot loads cleanly via
   * `LD_LIBRARY_PATH` without requiring `patchelf`.
   */
  fun ensureLibraryStagingDir(envBase: File, binaryStatus: ProotBinaryStatus.Ready): File {
    val libStageDir = File(envBase, "lib-stage").apply { mkdirs() }
    ensureSymlink(
      target = binaryStatus.tallocLibrary,
      linkFile = File(libStageDir, "libtalloc.so.2"),
    )
    ensureSymlink(
      target = binaryStatus.shmemLibrary,
      linkFile = File(libStageDir, "libandroid-shmem.so"),
    )
    return libStageDir
  }

  private fun ensureSymlink(target: File, linkFile: File) {
    val existingTarget = runCatching { Os.readlink(linkFile.absolutePath) }.getOrNull()
    if (existingTarget == target.absolutePath && linkFile.exists()) {
      return
    }
    if (linkFile.exists() || existingTarget != null) {
      linkFile.delete()
    }
    runCatching { Os.symlink(target.absolutePath, linkFile.absolutePath) }
    if (!linkFile.exists() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
      runCatching {
        Files.createSymbolicLink(linkFile.toPath(), target.toPath())
      }
    }
    if (!linkFile.exists() && target.exists() && target.isFile) {
      target.copyTo(linkFile, overwrite = true)
    }
  }

  private fun isHostSymlink(file: File): Boolean {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
      if (runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)) {
        return true
      }
    }
    return !runCatching { Os.readlink(file.absolutePath) }.getOrNull().isNullOrEmpty()
  }

  fun buildSpec(
    repo: EnvironmentRepository,
    binaryStatus: ProotBinaryStatus.Ready,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    preferredShell: String,
    guestCommand: List<String>? = null,
    displayPort: Int? = null,
    cacheDir: File? = null,
  ): ProotLaunchSpec {
    val safeId = Sanitizer.sanitizeEnvironmentId(env.id)
    prepareEnvironmentFiles(repo, env, settings)

    val rootfs = repo.rootfsDir(safeId)
    val envBase = rootfs.parentFile ?: error("Missing environment directory")
    val tmpDir = File(envBase, "tmp").apply { mkdirs() }
    val prootTmpDir =
      (cacheDir?.let { File(it, "proot_tmp/$safeId") } ?: tmpDir).apply { mkdirs() }
    val shmDir = File(envBase, "shm").apply { mkdirs() }
    val pidsDir = File(envBase, "pids").apply { mkdirs() }
    val libStageDir = ensureLibraryStagingDir(envBase, binaryStatus)

    val safeUser = Sanitizer.sanitizeUnixUsername(env.username)
    val safeHost = Sanitizer.sanitizeHostname(env.hostname)
    val homeInGuest = "/root"
    val shell = resolveContainerShell(rootfs, preferredShell)
    val targetCmd =
      if (guestCommand != null) {
        if (guestCommand.firstOrNull() == "/bin/sh" && !guestBinaryPresent(rootfs, "/bin/sh") && guestCommand.size >= 3 && guestCommand[1] == "-c") {
          buildShellScriptCommand(rootfs, guestCommand[2])
        } else {
          guestCommand
        }
      } else {
        buildInteractiveShellCommand(rootfs, shell)
      }

    val guestArch = Sanitizer.sanitizeTargetArch(env.targetArch, binaryStatus.primaryAbi)
    val needsQemu = binaryStatus.requiresQemuFor(guestArch)
    val qemuBinary =
      if (needsQemu) {
        binaryStatus.qemuBinaryFor(guestArch)
          ?: throw IllegalStateException(
            "Cross-architecture container ($guestArch on ${binaryStatus.primaryAbi}) requires bundled ${ProotBinaryResolver.expectedQemuLibName(guestArch)} in jniLibs/${binaryStatus.primaryAbi}/."
          )
      } else {
        null
      }

    val envMap =
      linkedMapOf(
        "PROOT_LOADER" to binaryStatus.prootLoaderBinary.absolutePath,
        "PROOT_TMP_DIR" to prootTmpDir.absolutePath,
        "PROOT_NO_SECCOMP" to "1",
        "LD_LIBRARY_PATH" to libStageDir.absolutePath,
        "HOME" to homeInGuest,
        "USER" to "root",
        "LOGNAME" to "root",
        "YAS_USER" to safeUser,
        "HOSTNAME" to safeHost,
        "TERM" to "xterm-256color",
        "COLORTERM" to "truecolor",
        "LANG" to "C.UTF-8",
        "LC_ALL" to "C.UTF-8",
        "SHELL" to if (shell == "busybox sh") "/bin/sh" else shell,
        "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        "TMPDIR" to "/tmp",
      )
    if (displayPort != null) {
      envMap["DISPLAY"] = ":$displayPort"
    }

    val rootCap = if (settings.useRootChroot) RootCapabilityDetector.detect() else null
    if (settings.useRootChroot && rootCap?.isRootDetected == true && rootCap.suBinaryPath != null && qemuBinary == null) {
      val rootfsPath = Sanitizer.shellSingleQuote(rootfs.absolutePath)
      val pidsPath = Sanitizer.shellSingleQuote(pidsDir.absolutePath)
      val shmPath = Sanitizer.shellSingleQuote(shmDir.absolutePath)
      val quotedArgs = targetCmd.joinToString(" ") { Sanitizer.shellSingleQuote(it) }
      val chrootScript =
        """
        mkdir -p $rootfsPath/proc $rootfsPath/sys $rootfsPath/dev $rootfsPath/dev/pts $rootfsPath/dev/shm $rootfsPath/run/yas-pids
        mountpoint -q $rootfsPath/proc || mount -t proc proc $rootfsPath/proc
        mountpoint -q $rootfsPath/sys || mount -t sysfs sysfs $rootfsPath/sys
        mountpoint -q $rootfsPath/dev || mount --bind /dev $rootfsPath/dev
        mountpoint -q $rootfsPath/dev/pts || mount --bind /dev/pts $rootfsPath/dev/pts
        mountpoint -q $rootfsPath/dev/shm || mount --bind $shmPath $rootfsPath/dev/shm
        mountpoint -q $rootfsPath/run/yas-pids || mount --bind $pidsPath $rootfsPath/run/yas-pids
        exec chroot $rootfsPath /usr/bin/env -i HOME=/root TERM=xterm-256color PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin SHELL=${Sanitizer.shellSingleQuote(envMap["SHELL"] ?: "/bin/sh")} LANG=C.UTF-8 $quotedArgs
        """.trimIndent()

      return ProotLaunchSpec(
        executable = rootCap.suBinaryPath,
        argv = listOf(rootCap.suBinaryPath, "-c", chrootScript),
        envMap = envMap,
        workingDir = rootfs,
        rootfsDir = rootfs,
        libStageDir = libStageDir,
        homeInGuest = homeInGuest,
        resolvedShell = shell,
        qemuBinaryUsed = null,
        usingRootChroot = true,
      )
    }

    val argv =
      buildList {
        add(binaryStatus.prootBinary.absolutePath)
        add("--link2symlink")
        add("--kill-on-exit")
        if (qemuBinary != null) {
          add("-q")
          add(qemuBinary.absolutePath)
        }
        add("-0")
        add("-r")
        add(rootfs.absolutePath)
        add("-b")
        add("/dev")
        add("-b")
        add("/proc")
        add("-b")
        add("/sys")
        add("-b")
        add("/dev/urandom:/dev/random")
        add("-b")
        add("${tmpDir.absolutePath}:/tmp")
        add("-b")
        add("${shmDir.absolutePath}:/dev/shm")
        add("-b")
        add("${pidsDir.absolutePath}:/run/yas-pids")
        add("-w")
        add(homeInGuest)
        addAll(targetCmd)
      }

    return ProotLaunchSpec(
      executable = binaryStatus.prootBinary.absolutePath,
      argv = argv,
      envMap = envMap,
      workingDir = rootfs,
      rootfsDir = rootfs,
      libStageDir = libStageDir,
      homeInGuest = homeInGuest,
      resolvedShell = shell,
      qemuBinaryUsed = qemuBinary,
      usingRootChroot = false,
    )
  }

  /**
   * Logs full launch diagnostics prior to spawning PRoot: binary/loader permissions, guest shell
   * existence/executability/symlink target, PROOT_TMP_DIR writability, workingDir, env, and argv.
   */
  fun logPreLaunchDiagnostics(
    tag: String,
    spec: ProotLaunchSpec,
    binaryStatus: ProotBinaryStatus.Ready,
  ) {
    val prootFile = binaryStatus.prootBinary
    val loaderFile = binaryStatus.prootLoaderBinary
    val prootTmp = spec.envMap["PROOT_TMP_DIR"]?.let(::File)
    val guestShellPath =
      if (spec.resolvedShell == "busybox sh") {
        if (guestBinaryPresent(spec.rootfsDir, "/bin/busybox")) "/bin/busybox" else "/usr/bin/busybox"
      } else {
        spec.resolvedShell
      }
    val guestShellFile = File(spec.rootfsDir, guestShellPath.trimStart('/'))
    val shellLinkTarget = runCatching { Os.readlink(guestShellFile.absolutePath) }.getOrNull()
    val shellIsSymlink = isHostSymlink(guestShellFile)

    val qemuInfo =
      spec.qemuBinaryUsed?.let { q ->
        "${q.absolutePath} (exists=${q.exists()}, exec=${q.canExecute()})"
      } ?: "none"

    val diag =
      buildString {
        appendLine("PRoot launch diagnostics:")
        appendLine("  mode=${if (spec.usingRootChroot) "root-chroot" else "proot"}")
        appendLine("  executable=${spec.executable}")
        appendLine("  prootBin=${prootFile.absolutePath} (exists=${prootFile.exists()}, exec=${prootFile.canExecute()})")
        appendLine("  prootLoader=${loaderFile.absolutePath} (exists=${loaderFile.exists()}, exec=${loaderFile.canExecute()})")
        appendLine("  prootTmpDir=${prootTmp?.absolutePath} (exists=${prootTmp?.exists()}, canWrite=${prootTmp?.canWrite()})")
        appendLine("  qemu=$qemuInfo")
        appendLine(
          "  guestShell=${spec.resolvedShell} hostPath=${guestShellFile.absolutePath} (exists=${guestShellFile.exists()}, isSymlink=$shellIsSymlink, target=${shellLinkTarget ?: "-"}, exec=${guestShellFile.canExecute()})",
        )
        appendLine("  workingDir=${spec.workingDir.absolutePath} (exists=${spec.workingDir.exists()})")
        appendLine("  env=${spec.envMap.entries.joinToString(", ") { "${it.key}=${it.value}" }}")
        append("  argv=${spec.formattedCommandLine()}")
      }
    AppLogger.info(tag, diag)
  }
}
