package com.example.runtime

import android.system.Os
import com.example.data.EnvironmentRepository
import com.example.model.EnvironmentSettings
import com.example.model.LinuxEnvironment
import java.io.File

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
}

object ProotCommandBuilder {
  fun resolveContainerShell(rootfsDir: File, preferredShell: String): String {
    val sanitizedPreferred = Sanitizer.sanitizeShellPath(preferredShell)
    val candidates =
      listOf(
          sanitizedPreferred,
          "/bin/bash",
          "/usr/bin/bash",
          "/bin/sh",
          "/usr/bin/sh",
          "/bin/ash",
          "/bin/busybox",
        )
        .distinct()
    for (candidate in candidates) {
      val hostFile = File(rootfsDir, candidate.trimStart('/'))
      if (hostFile.exists()) {
        return candidate
      }
    }
    throw IllegalStateException("No shell binary found inside rootfs (${rootfsDir.absolutePath})")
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
    if (resolv.exists()) resolv.delete()
    resolv.writeText(dnsServers.joinToString("\n", postfix = "\n") { "nameserver $it" })

    val safeHost = Sanitizer.sanitizeHostname(env.hostname)
    Sanitizer.resolveSafeChild(rootfs, "etc/hostname").writeText("$safeHost\n")
    val hosts = Sanitizer.resolveSafeChild(rootfs, "etc/hosts")
    if (!hosts.exists()) {
      hosts.writeText("127.0.0.1\tlocalhost $safeHost\n::1\tlocalhost\n")
    }

    val safeUser = Sanitizer.sanitizeUnixUsername(env.username)
    Sanitizer.resolveSafeChild(rootfs, "root").mkdirs()
    Sanitizer.resolveSafeChild(rootfs, "home/$safeUser").mkdirs()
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
    if (!linkFile.exists()) {
      runCatching {
        java.nio.file.Files.createSymbolicLink(linkFile.toPath(), target.toPath())
      }
    }
    if (!linkFile.exists() && target.exists() && target.isFile) {
      target.copyTo(linkFile, overwrite = true)
    }
  }

  fun buildSpec(
    repo: EnvironmentRepository,
    binaryStatus: ProotBinaryStatus.Ready,
    env: LinuxEnvironment,
    settings: EnvironmentSettings,
    preferredShell: String,
    guestCommand: List<String>? = null,
    displayPort: Int? = null,
  ): ProotLaunchSpec {
    val safeId = Sanitizer.sanitizeEnvironmentId(env.id)
    prepareEnvironmentFiles(repo, env, settings)

    val rootfs = repo.rootfsDir(safeId)
    val envBase = rootfs.parentFile ?: error("Missing environment directory")
    val tmpDir = File(envBase, "tmp").apply { mkdirs() }
    val shmDir = File(envBase, "shm").apply { mkdirs() }
    val pidsDir = File(envBase, "pids").apply { mkdirs() }
    val libStageDir = ensureLibraryStagingDir(envBase, binaryStatus)

    val safeUser = Sanitizer.sanitizeUnixUsername(env.username)
    val safeHost = Sanitizer.sanitizeHostname(env.hostname)
    val homeInGuest = if (safeUser == "root") "/root" else "/home/$safeUser"
    val shell = resolveContainerShell(rootfs, preferredShell)
    val targetCmd = guestCommand ?: listOf(shell, "-l")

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
        "PROOT_TMP_DIR" to tmpDir.absolutePath,
        "PROOT_NO_SECCOMP" to "1",
        "LD_LIBRARY_PATH" to libStageDir.absolutePath,
        "HOME" to homeInGuest,
        "USER" to safeUser,
        "LOGNAME" to safeUser,
        "HOSTNAME" to safeHost,
        "TERM" to "xterm-256color",
        "COLORTERM" to "truecolor",
        "LANG" to "C.UTF-8",
        "LC_ALL" to "C.UTF-8",
        "SHELL" to shell,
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
        exec chroot $rootfsPath /usr/bin/env -i HOME=${Sanitizer.shellSingleQuote(homeInGuest)} TERM=xterm-256color PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin SHELL=${Sanitizer.shellSingleQuote(shell)} LANG=C.UTF-8 $quotedArgs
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
        add("--kill-on-exit")
        if (qemuBinary != null) {
          add("-q")
          add(qemuBinary.absolutePath)
        }
        add("-0")
        add("-r")
        add(rootfs.absolutePath)
        add("-w")
        add(homeInGuest)
        add("-b")
        add("/dev")
        add("-b")
        add("/dev/urandom:/dev/random")
        add("-b")
        add("/proc")
        add("-b")
        add("/sys")
        add("-b")
        add("${tmpDir.absolutePath}:/tmp")
        add("-b")
        add("${shmDir.absolutePath}:/dev/shm")
        add("-b")
        add("${pidsDir.absolutePath}:/run/yas-pids")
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
}
