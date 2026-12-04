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
import com.example.runtime.LocalNovncBridge
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.ProotCommandBuilder
import com.example.runtime.ResilientDns
import com.example.runtime.RootfsInstaller
import com.example.runtime.VncDesktopLauncher
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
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

  @Test
  fun `ResilientDns falls back to DoH when system DNS throws UnknownHostException`() {
    val failingSystem =
      object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
          throw UnknownHostException("No system DNS")
        }
      }
    val stubDoh =
      ResilientDns.NamedDnsResolver(
        label = "Test DoH",
        dns =
          object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
              listOf(InetAddress.getByName("104.18.1.1"))
          },
      )
    val resilient = ResilientDns(systemDns = failingSystem, dohResolversProvider = { listOf(stubDoh) })
    val outcome = resilient.lookupDetailed("dl-cdn.alpinelinux.org")
    assertEquals("Test DoH", outcome.source)
    assertEquals(listOf("104.18.1.1"), outcome.addresses.map { it.hostAddress })
  }

  @Test
  fun `downloadFileResumable switches to next mirror after 2 failed attempts`() {
    runBlocking {
      val tmpDir = Files.createTempDirectory("mirror-switch-test").toFile()
      val payload = "alpine-mirror-ok".toByteArray(StandardCharsets.UTF_8)
      val mirror1Hits = AtomicInteger(0)
      val mirror2Hits = AtomicInteger(0)

      val mirror1Server = ServerSocket(0)
      val mirror2Server = ServerSocket(0)

      val t1 =
        Thread {
          while (!mirror1Server.isClosed) {
            val s = runCatching { mirror1Server.accept() }.getOrNull() ?: break
            mirror1Hits.incrementAndGet()
            runCatching {
              val reader = BufferedReader(InputStreamReader(s.getInputStream()))
              while (reader.readLine().let { it != null && it.isNotEmpty() }) {}
              s.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
              s.getOutputStream().flush()
              s.close()
            }
          }
        }.apply { isDaemon = true; start() }

      val t2 =
        Thread {
          while (!mirror2Server.isClosed) {
            val s = runCatching { mirror2Server.accept() }.getOrNull() ?: break
            mirror2Hits.incrementAndGet()
            runCatching {
              val reader = BufferedReader(InputStreamReader(s.getInputStream()))
              while (reader.readLine().let { it != null && it.isNotEmpty() }) {}
              val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
              s.getOutputStream().write(hdr.toByteArray(StandardCharsets.US_ASCII))
              s.getOutputStream().write(payload)
              s.getOutputStream().flush()
              s.close()
            }
          }
        }.apply { isDaemon = true; start() }

      try {
        val targetFile = File(tmpDir, "alpine.tar.gz")
        RootfsInstaller.downloadFileResumable(
          client = OkHttpClient.Builder().build(),
          environmentId = "alpine-test",
          url = "http://127.0.0.1:${mirror1Server.localPort}/alpine.tar.gz",
          targetFile = targetFile,
          maxAttempts = 4,
          initialBackoffMs = 20L,
          maxBackoffMs = 50L,
          urls =
            listOf(
              "http://127.0.0.1:${mirror1Server.localPort}/alpine.tar.gz",
              "http://127.0.0.1:${mirror2Server.localPort}/alpine.tar.gz",
            ),
        )
        assertTrue(targetFile.exists())
        assertEquals("alpine-mirror-ok", targetFile.readText())
        assertEquals(2, mirror1Hits.get())
        assertEquals(1, mirror2Hits.get())
      } finally {
        runCatching { mirror1Server.close() }
        runCatching { mirror2Server.close() }
        t1.join(500L)
        t2.join(500L)
        tmpDir.deleteRecursively()
      }
    }
  }

  @Test
  fun `ProotCommandBuilder resolves Alpine shells, replaces resolv_conf symlink, and sets required flags`() {
    val root = Files.createTempDirectory("alpine-proot-test").toFile()
    try {
      val context = ApplicationProvider.getApplicationContext<Context>()
      EnvironmentRepository.init(context)
      val repo = EnvironmentRepository.get()
      val env = repo.create(EnvironmentConfig(name = "alpine-box"))
      val rootfs = repo.rootfsDir(env.id)
      File(rootfs, "bin").mkdirs()
      File(rootfs, "etc").mkdirs()

      // Simulate dangling symlink /etc/resolv.conf -> /run/systemd/resolve/stub-resolv.conf
      val resolv = File(rootfs, "etc/resolv.conf")
      runCatching { Files.createSymbolicLink(resolv.toPath(), File("/nonexistent/stub-resolv.conf").toPath()) }

      // 1. busybox only -> "busybox sh"
      File(rootfs, "bin/busybox").writeText("#!/bin/sh\n")
      assertEquals("busybox sh", ProotCommandBuilder.resolveContainerShell(rootfs, "/bin/bash"))

      // 2. /bin/sh -> /bin/sh precedes busybox
      File(rootfs, "bin/sh").writeText("#!/bin/sh\n")
      assertEquals("/bin/sh", ProotCommandBuilder.resolveContainerShell(rootfs, "/bin/bash"))

      // 3. /bin/zsh -> /bin/zsh precedes /bin/sh
      File(rootfs, "bin/zsh").writeText("#!/bin/zsh\n")
      assertEquals("/bin/zsh", ProotCommandBuilder.resolveContainerShell(rootfs, "/bin/bash"))

      // 4. /bin/bash -> /bin/bash wins
      File(rootfs, "bin/bash").writeText("#!/bin/bash\n")
      assertEquals("/bin/bash", ProotCommandBuilder.resolveContainerShell(rootfs, "/bin/bash"))

      val nativeDir = File(root, "nativeLib").apply { mkdirs() }
      File(nativeDir, "libproot.so").writeText("p")
      File(nativeDir, "libproot-loader.so").writeText("l")
      File(nativeDir, "libtalloc.so").writeText("t")
      File(nativeDir, "libandroid-shmem.so").writeText("s")
      val ready =
        ProotBinaryResolver.resolveFromDirectory(nativeDir, listOf("arm64-v8a"))
          as ProotBinaryStatus.Ready
      val cacheDir = File(root, "cache").apply { mkdirs() }

      val spec =
        ProotCommandBuilder.buildSpec(
          repo = repo,
          binaryStatus = ready,
          env = env,
          settings = EnvironmentSettings(name = env.name, dnsServers = "1.1.1.1, 8.8.8.8"),
          preferredShell = "/bin/bash",
          cacheDir = cacheDir,
        )

      assertFalse(Files.isSymbolicLink(resolv.toPath()))
      assertTrue(resolv.isFile)
      assertTrue(resolv.readText().contains("nameserver 1.1.1.1"))
      assertTrue(resolv.readText().contains("nameserver 8.8.8.8"))

      assertTrue(spec.argv.contains("--link2symlink"))
      assertTrue(spec.argv.contains("-0"))
      assertTrue(spec.argv.contains("-r"))
      assertTrue(spec.argv.contains("/dev"))
      assertTrue(spec.argv.contains("/proc"))
      assertTrue(spec.argv.contains("/sys"))
      assertTrue(spec.argv.contains("/root"))
      assertEquals("/root", spec.envMap["HOME"])
      assertEquals("xterm-256color", spec.envMap["TERM"])
      assertEquals("C.UTF-8", spec.envMap["LANG"])
      assertTrue(spec.envMap["PROOT_TMP_DIR"].orEmpty().startsWith(cacheDir.absolutePath))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun `VncDesktopLauncher prompts confirmation when desktop packages are missing`() {
    runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      EnvironmentRepository.init(context)
      val repo = EnvironmentRepository.get()
      val env = repo.create(EnvironmentConfig(name = "alpine-desktop-check"))
      val rootfs = repo.rootfsDir(env.id)
      File(rootfs, "bin").mkdirs()
      File(rootfs, "sbin").mkdirs()
      File(rootfs, "bin/sh").writeText("#!/bin/sh\n")
      File(rootfs, "sbin/apk").writeText("apk")
      repo.updateInstallStatus(env.id, EnvironmentInstallStatus.READY)

      val nativeDir = context.applicationInfo.nativeLibraryDir?.let(::File)
      if (nativeDir != null &&
        ProotBinaryResolver.REQUIRED_PROOT_FILES.all { File(nativeDir, it).exists() }
      ) {
        val result =
          VncDesktopLauncher(context).launchDesktop(
            environmentId = env.id,
            confirmInstall = false,
            onProgress = {},
          )
        assertTrue(result is DesktopLaunchResult.PackagesMissing)
        result as DesktopLaunchResult.PackagesMissing
        assertEquals("apk", result.packageManager)
      }
    }
  }

  @Test
  fun `RootfsInstaller cancelInstall is idempotent when idle`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    EnvironmentRepository.init(context)
    val installer = RootfsInstaller.getInstance(context)
    repeat(10) {
      installer.cancelInstall("nonexistent-env-id")
    }
  }

  @Test
  fun `LocalNovncBridge serves noVNC assets and tunnels WebSocket RFB binary frames`() {
    val rootfs = Files.createTempDirectory("novnc-bridge-test").toFile()
    val novncDir = File(rootfs, "usr/share/webapps/novnc").apply { mkdirs() }
    File(novncDir, "vnc.html").writeText("<html><title>noVNC</title></html>")
    File(novncDir, "app").mkdirs()
    File(novncDir, "app/ui.js").writeText("export default {};")

    val vncServer = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val vncPort = vncServer.localPort
    val bridgePort = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    val receivedFromClient = AtomicReference("")
    val vncLatch = CountDownLatch(1)
    val serverThread =
      Thread {
        runCatching {
          vncServer.accept().use { sock ->
            val out = sock.getOutputStream()
            out.write("RFB 003.008\n".toByteArray(StandardCharsets.US_ASCII))
            out.flush()
            val buf = ByteArray(12)
            val n = sock.getInputStream().read(buf)
            if (n > 0) {
              receivedFromClient.set(String(buf, 0, n, StandardCharsets.US_ASCII))
            }
            vncLatch.countDown()
          }
        }
      }.apply { start() }

    val bridge =
      LocalNovncBridge(
        rootfsDir = rootfs,
        novncGuestDir = "/usr/share/webapps/novnc",
        listenPort = bridgePort,
        targetVncPort = vncPort,
      )
    bridge.start()

    try {
      val client = OkHttpClient()
      val htmlResp =
        client
          .newCall(
            Request.Builder().url("http://127.0.0.1:$bridgePort/vnc.html?autoconnect=true").build()
          )
          .execute()
      htmlResp.use { resp ->
        assertEquals(200, resp.code)
        assertTrue(resp.body?.string().orEmpty().contains("<title>noVNC</title>"))
      }

      val jsResp =
        client
          .newCall(Request.Builder().url("http://127.0.0.1:$bridgePort/app/ui.js").build())
          .execute()
      jsResp.use { resp ->
        assertEquals(200, resp.code)
        assertTrue(resp.header("Content-Type").orEmpty().contains("javascript"))
      }

      val wsGreeting = AtomicReference("")
      val wsLatch = CountDownLatch(1)
      val wsReq =
        Request.Builder()
          .url("ws://127.0.0.1:$bridgePort/websockify")
          .header("Sec-WebSocket-Protocol", "binary")
          .build()
      val ws =
        client.newWebSocket(
          wsReq,
          object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
              wsGreeting.set(bytes.utf8())
              webSocket.send("RFB 003.008\n".encodeUtf8())
              wsLatch.countDown()
            }
          },
        )
      assertTrue("Timed out waiting for RFB greeting via LocalNovncBridge", wsLatch.await(4, TimeUnit.SECONDS))
      assertTrue("Timed out waiting for mock VNC server receipt", vncLatch.await(4, TimeUnit.SECONDS))
      assertEquals("RFB 003.008\n", wsGreeting.get())
      assertEquals("RFB 003.008\n", receivedFromClient.get())
      ws.close(1000, "done")
    } finally {
      bridge.stop()
      runCatching { vncServer.close() }
      serverThread.join(1000L)
      rootfs.deleteRecursively()
    }
  }
}
