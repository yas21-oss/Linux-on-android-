package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.EnvironmentRepository
import com.example.model.EnvironmentConfig
import com.example.model.EnvironmentInstallStatus
import com.example.model.EnvironmentSettings
import com.example.navigation.LinuxBoxRoutes
import com.example.runtime.DesktopLaunchResult
import com.example.runtime.DistroCatalog
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.ProotCommandBuilder
import com.example.runtime.RootfsInstaller
import com.example.runtime.VncDesktopLauncher
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RootfsAndCatalogUnitTest {

  @After
  fun cleanupRepo() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    EnvironmentRepository.init(context)
    val repo = EnvironmentRepository.get()
    repo.environments.value.forEach { repo.delete(it.id) }
  }

  @Test
  fun `DistroCatalog parses new distros purely from JSON and resolves custom URL`() {
    val json =
      """
      {
        "schemaVersion": 1,
        "distros": [
          {
            "id": "rocky",
            "name": "Rocky Linux",
            "versionTag": "9.5",
            "badgeCode": "RL",
            "tagline": "Enterprise RPM via JSON only",
            "packageManager": "dnf",
            "defaultShell": "/bin/bash",
            "desktopSupport": ["xfce", "lxde"],
            "baseDownloadMb": 280,
            "baseDiskMb": 1100,
            "resolverType": "static",
            "supportedArchs": ["arm64-v8a", "x86_64"],
            "archives": {
              "arm64-v8a": {
                "url": "https://example.org/rocky-9.5-arm64.tar.xz",
                "fileName": "rocky-9.5-arm64.tar.xz",
                "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
              }
            }
          }
        ]
      }
      """.trimIndent()

    val entries = DistroCatalog.parseCatalogJson(json)
    assertEquals(1, entries.size)
    val rocky = entries.single()
    assertEquals("rocky", rocky.id)
    assertEquals("Rocky Linux", rocky.displayName)
    assertEquals("RL", rocky.badgeCode)
    assertEquals("dnf", rocky.packageManager)
    assertEquals(listOf("arm64-v8a", "x86_64"), rocky.supportedArchs)
    assertEquals(
      "https://example.org/rocky-9.5-arm64.tar.xz",
      rocky.archives["arm64-v8a"]?.url,
    )

    val custom =
      DistroCatalog.resolveCustomUrl(
        distroId = "custom",
        abi = "arm64-v8a",
        customUrl = "https://mirrors.example.com/my-rootfs.tar.xz",
        customSha256 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
      )
    assertEquals("https://mirrors.example.com/my-rootfs.tar.xz", custom.url)
    assertEquals("arm64-v8a", custom.abi)
    assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", custom.expectedSha256)
  }

  @Test
  fun `ProotCommandBuilder injects -q qemu binary for foreign arch and rejects missing qemu`() {
    val root = Files.createTempDirectory("qemu-proot-test").toFile()
    try {
      val context = ApplicationProvider.getApplicationContext<Context>()
      EnvironmentRepository.init(context)
      val repo = EnvironmentRepository.get()
      val env =
        repo.create(
          EnvironmentConfig(
            name = "x86-box",
            targetArch = "x86_64",
          )
        )
      val rootfs = repo.rootfsDir(env.id)
      File(rootfs, "bin").mkdirs()
      File(rootfs, "bin/sh").writeText("#!/bin/sh\n")

      val nativeDir = File(root, "nativeLib").apply { mkdirs() }
      File(nativeDir, "libproot.so").writeText("proot")
      File(nativeDir, "libproot-loader.so").writeText("loader")
      File(nativeDir, "libtalloc.so").writeText("talloc2")
      File(nativeDir, "libandroid-shmem.so").writeText("shmem")

      // Without libqemu-x86_64.so, foreign arch must fail honestly
      val statusWithoutQemu =
        ProotBinaryResolver.resolveFromDirectory(nativeDir, listOf("arm64-v8a"))
          as ProotBinaryStatus.Ready
      try {
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = statusWithoutQemu,
          env = env,
          settings = EnvironmentSettings(name = env.name),
          preferredShell = "/bin/sh",
        )
        fail("Expected IllegalStateException when libqemu-x86_64.so is missing")
      } catch (e: IllegalStateException) {
        assertTrue(e.message.orEmpty().contains("libqemu-x86_64.so"))
      }

      // With libqemu-x86_64.so present, -q <path> must be injected into argv
      val qemuBin = File(nativeDir, "libqemu-x86_64.so").apply { writeText("qemu") }
      val statusWithQemu =
        ProotBinaryResolver.resolveFromDirectory(nativeDir, listOf("arm64-v8a"))
          as ProotBinaryStatus.Ready
      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = statusWithQemu,
          env = env,
          settings = EnvironmentSettings(name = env.name),
          preferredShell = "/bin/sh",
        )
      val qIdx = spec.argv.indexOf("-q")
      assertTrue("Expected -q flag in proot argv: ${spec.argv}", qIdx >= 0)
      assertEquals(qemuBin.absolutePath, spec.argv[qIdx + 1])
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun `downloadFileResumable preserves part file on connection drop and resumes via HTTP Range`() {
    runBlocking {
      val tmpDir = Files.createTempDirectory("resume-dl-test").toFile()
      val payload = ByteArray(128 * 1024) { idx -> ((idx * 31) and 0xFF).toByte() }
      val splitAt = 48 * 1024
      val expectedSha =
        MessageDigest.getInstance("SHA-256")
          .digest(payload)
          .joinToString("") { "%02x".format(it) }

      val observedRangeHeader = StringBuilder()
      val requestCount = AtomicInteger(0)
      val server = ServerSocket(0)
      val serverThread =
        Thread {
          while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            val reqNum = requestCount.incrementAndGet()
            try {
              val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
              var line: String?
              var rangeVal: String? = null
              while (reader.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                if (line!!.startsWith("Range:", ignoreCase = true)) {
                  rangeVal = line!!.substringAfter(":").trim()
                }
              }
              val out = socket.getOutputStream()
              if (reqNum == 1) {
                // Send full 200 header, stream first chunk, then abruptly close to force EOF/SocketException
                val hdr =
                  "HTTP/1.1 200 OK\r\n" +
                    "Content-Length: ${payload.size}\r\n" +
                    "Accept-Ranges: bytes\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                out.write(payload, 0, splitAt)
                out.flush()
                socket.close()
              } else {
                observedRangeHeader.append(rangeVal.orEmpty())
                val startOffset =
                  rangeVal
                    ?.removePrefix("bytes=")
                    ?.substringBefore("-")
                    ?.toIntOrNull()
                    ?: 0
                val remaining = payload.size - startOffset
                val hdr =
                  "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes $startOffset-${payload.size - 1}/${payload.size}\r\n" +
                    "Content-Length: $remaining\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                out.write(payload, startOffset, remaining)
                out.flush()
                socket.close()
              }
            } catch (_: Throwable) {
              runCatching { socket.close() }
            }
          }
        }.apply {
          isDaemon = true
          start()
        }

      try {
        val targetFile = File(tmpDir, "test-rootfs.tar.gz")
        val client = OkHttpClient.Builder().build()
        RootfsInstaller.downloadFileResumable(
          client = client,
          environmentId = "env-test",
          url = "http://127.0.0.1:${server.localPort}/test-rootfs.tar.gz",
          targetFile = targetFile,
          maxAttempts = 4,
          initialBackoffMs = 50L,
          maxBackoffMs = 200L,
        )

        assertTrue(targetFile.exists())
        assertEquals(payload.size.toLong(), targetFile.length())
        assertEquals(expectedSha, RootfsInstaller.computeSha256(targetFile))
        assertEquals("bytes=$splitAt-", observedRangeHeader.toString())
        assertFalse(File(tmpDir, "test-rootfs.tar.gz.part").exists())
      } finally {
        runCatching { server.close() }
        serverThread.join(1000L)
        tmpDir.deleteRecursively()
      }
    }
  }

  @Test
  fun `Environment installStatus gates READY state and blocks desktop launch until READY`() {
    runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      EnvironmentRepository.init(context)
      val repo = EnvironmentRepository.get()
      val env = repo.create(EnvironmentConfig(name = "gate-test"))
      assertFalse(env.isReady)
      assertEquals(EnvironmentInstallStatus.NOT_INSTALLED, env.installStatus)

      repo.updateInstallStatus(env.id, EnvironmentInstallStatus.DOWNLOADING)
      val downloading = repo.get(env.id)!!
      assertFalse(downloading.isReady)
      assertEquals(EnvironmentInstallStatus.DOWNLOADING, downloading.installStatus)

      val nativeDir = context.applicationInfo.nativeLibraryDir?.let(::File)
      if (nativeDir != null &&
        ProotBinaryResolver.REQUIRED_PROOT_FILES.all { File(nativeDir, it).exists() }
      ) {
        val result = VncDesktopLauncher(context).launchDesktop(env.id) {}
        assertTrue(result is DesktopLaunchResult.NotReady)
      }

      repo.updateInstallStatus(env.id, EnvironmentInstallStatus.READY)
      val ready = repo.get(env.id)!!
      assertTrue(ready.isReady)
      assertEquals(EnvironmentInstallStatus.READY, ready.installStatus)
    }
  }

  @Test
  fun `LinuxBoxRoutes sanitizes literal envId placeholder and builds clean assistant routes`() {
    assertEquals("ai_assistant", LinuxBoxRoutes.aiAssistantRoute(null))
    assertEquals("ai_assistant", LinuxBoxRoutes.aiAssistantRoute(""))
    assertEquals("ai_assistant", LinuxBoxRoutes.aiAssistantRoute("{envId}"))
    assertNull(LinuxBoxRoutes.sanitizeOptionalEnvId("{envId}"))
    assertNull(LinuxBoxRoutes.sanitizeOptionalEnvId("   "))
    assertEquals("env-abc123", LinuxBoxRoutes.sanitizeOptionalEnvId("env-abc123"))
    assertEquals("ai_assistant?envId=env-abc123", LinuxBoxRoutes.aiAssistantRoute("env-abc123"))
  }
}
