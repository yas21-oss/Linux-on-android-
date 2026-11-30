package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.EnvironmentRepository
import com.example.model.EnvironmentConfig
import com.example.model.EnvironmentSettings
import com.example.runtime.DistroCatalog
import com.example.runtime.PidFileManager
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.ProotCommandBuilder
import com.example.runtime.RootfsInstaller
import com.example.runtime.Sanitizer
import com.example.ui.about.AboutScreen
import com.example.ui.theme.LinuxBoxTheme
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RuntimeAndSecurityUnitTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `ProotBinaryResolver reports Missing until all 4 required shared libs exist`() {
    val dir = Files.createTempDirectory("proot-resolver-test").toFile()
    try {
      File(dir, "libproot.so").writeText("elf")
      File(dir, "libproot-loader.so").writeText("elf")
      File(dir, "libtalloc.so").writeText("elf")

      val missingStatus = ProotBinaryResolver.resolveFromDirectory(dir, listOf("arm64-v8a"))
      assertTrue(missingStatus is ProotBinaryStatus.Missing)
      missingStatus as ProotBinaryStatus.Missing
      assertEquals(listOf("libandroid-shmem.so"), missingStatus.missingFiles)
      assertTrue(missingStatus.toErrorMessage().contains("libandroid-shmem.so"))

      File(dir, "libandroid-shmem.so").writeText("elf")
      val readyStatus = ProotBinaryResolver.resolveFromDirectory(dir, listOf("arm64-v8a"))
      assertTrue(readyStatus is ProotBinaryStatus.Ready)
      readyStatus as ProotBinaryStatus.Ready
      assertEquals(File(dir, "libtalloc.so").absolutePath, readyStatus.tallocLibrary.absolutePath)
      assertEquals(File(dir, "libandroid-shmem.so").absolutePath, readyStatus.shmemLibrary.absolutePath)
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `ProotCommandBuilder creates lib-stage dir with libtalloc_so_2 and sets PROOT_LOADER`() {
    val root = Files.createTempDirectory("proot-cmd-test").toFile()
    try {
      val context = ApplicationProvider.getApplicationContext<Context>()
      EnvironmentRepository.init(context)
      val repo = EnvironmentRepository.get()
      val env = repo.create(EnvironmentConfig(name = "staged-test"))
      val rootfs = repo.rootfsDir(env.id)
      File(rootfs, "bin").mkdirs()
      File(rootfs, "bin/sh").writeText("#!/bin/sh\n")

      val nativeDir = File(root, "nativeLib").apply { mkdirs() }
      File(nativeDir, "libproot.so").writeText("proot")
      File(nativeDir, "libproot-loader.so").writeText("loader")
      File(nativeDir, "libtalloc.so").writeText("talloc2")
      File(nativeDir, "libandroid-shmem.so").writeText("shmem")

      val ready =
        ProotBinaryResolver.resolveFromDirectory(nativeDir, listOf("arm64-v8a"))
          as ProotBinaryStatus.Ready

      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = ready,
          env = env,
          settings = EnvironmentSettings(name = env.name),
          preferredShell = "/bin/sh",
        )

      assertEquals(spec.libStageDir.absolutePath, spec.envMap["LD_LIBRARY_PATH"])
      assertEquals(ready.prootLoaderBinary.absolutePath, spec.envMap["PROOT_LOADER"])
      assertTrue(File(spec.libStageDir, "libtalloc.so.2").exists())
      assertTrue(File(spec.libStageDir, "libandroid-shmem.so").exists())
      repo.delete(env.id)
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun `Sanitizer rejects path traversal ids and unsafe symlinks`() {
    val base = Files.createTempDirectory("sanitizer-test").toFile()
    try {
      assertEquals("my-ubuntu_1", Sanitizer.sanitizeEnvironmentId("my-ubuntu_1"))
      try {
        Sanitizer.sanitizeEnvironmentId("../escape")
        fail("Expected IllegalArgumentException")
      } catch (_: IllegalArgumentException) {}

      val rootfs = File(base, "rootfs").apply { mkdirs() }
      val linkParent = File(rootfs, "etc").apply { mkdirs() }
      assertFalse(Sanitizer.validateSymlinkTarget(rootfs, linkParent, "../../outside"))
      assertTrue(Sanitizer.validateSymlinkTarget(rootfs, linkParent, "/bin/busybox"))
      assertTrue(Sanitizer.validateSymlinkTarget(rootfs, linkParent, "../usr/bin/env"))
    } finally {
      base.deleteRecursively()
    }
  }

  @Test
  fun `PidFileManager writes, reads, and cleans pid files`() {
    val envsRoot = Files.createTempDirectory("pid-test").toFile()
    try {
      val envId = "ubuntu-dev"
      PidFileManager.writePid(envsRoot, envId, PidFileManager.PID_RUNTIME, 424242)
      assertEquals(424242, PidFileManager.readPid(envsRoot, envId, PidFileManager.PID_RUNTIME))
      PidFileManager.pidFile(envsRoot, envId, PidFileManager.PID_RUNTIME).delete()
      assertEquals(null, PidFileManager.readPid(envsRoot, envId, PidFileManager.PID_RUNTIME))
    } finally {
      envsRoot.deleteRecursively()
    }
  }

  @Test
  fun `AboutScreen displays PRoot GPLv2+, talloc, and Termux credits`() {
    composeTestRule.setContent {
      LinuxBoxTheme {
        AboutScreen(useWideLayout = false, onNavigateBack = {})
      }
    }
    composeTestRule.onNodeWithText("PRoot (Termux pkg 5.1.107.102)").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("GPLv2+").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("talloc / libtalloc (Termux pkg 2.5.0)").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Termux Terminal Libraries (v0.118.0)").performScrollTo().assertIsDisplayed()
  }
}

class RootfsTarSecurityPureTest {
  @Test
  fun `RootfsInstaller path traversal guard rejects escaping tar entry`() {
    val tmp = Files.createTempDirectory("tar-traversal-test").toFile()
    try {
      val rootfs = File(tmp, "rootfs").apply { mkdirs() }
      val evilArchive = File(tmp, "evil.tar.gz")
      val outsideTarget = File(tmp, "pwned.txt")

      FileOutputStream(evilArchive).use { fos ->
        GzipCompressorOutputStream(fos).use { gzos ->
          TarArchiveOutputStream(gzos).use { tos ->
            val payload = "malicious".toByteArray()
            val entry = TarArchiveEntry("../../pwned.txt")
            entry.size = payload.size.toLong()
            tos.putArchiveEntry(entry)
            tos.write(payload)
            tos.closeArchiveEntry()
          }
        }
      }

      try {
        RootfsInstaller.extractArchiveFile(
          environmentId = "test-env",
          archiveFile = evilArchive,
          rootfsDir = rootfs,
        )
        fail("Expected SecurityException for path traversal entry")
      } catch (_: SecurityException) {
        assertFalse(outsideTarget.exists())
      }
    } finally {
      tmp.deleteRecursively()
    }
  }

  @Test
  fun `DistroCatalog parses url-encoded %3A LXC build directory and SHA256SUMS`() {
    val kaliIndexHtml =
      """
      <html><body><pre>
      <a href="../">../</a>
      <a href="20261127_19%3A01/">20261127_19:01/</a>  27-Nov-2026 19:05 -
      <a href="20261129_19%3A01/">20261129_19:01/</a>  29-Nov-2026 19:05 -
      </pre></body></html>
      """.trimIndent()
    assertEquals("20261129_19%3A01", DistroCatalog.parseLatestLxcBuildDir(kaliIndexHtml))

    val debianIndexHtml =
      """<a href="20261128_05:24/">20261128_05:24/</a> <a href="20261130_05%3a24/">20261130_05:24/</a>"""
    assertEquals("20261130_05%3a24", DistroCatalog.parseLatestLxcBuildDir(debianIndexHtml))

    val shaSums =
      """
      aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  meta.tar.xz
      0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  rootfs.tar.xz
      """.trimIndent()
    assertEquals(
      "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      DistroCatalog.parseSha256SumsForFile(shaSums, "rootfs.tar.xz"),
    )
  }
}
