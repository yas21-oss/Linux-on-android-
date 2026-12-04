package com.example.runtime

import android.system.Os
import android.util.Base64
import com.example.logging.AppLogger
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin loopback HTTP static file server + RFC-6455 WebSocket-to-TCP bridge for noVNC.
 *
 * Eliminates fragile Python `py3-websockify` multiprocessing/fork execution inside Android PRoot
 * by serving `/usr/share/webapps/novnc` (or `/usr/share/novnc`) directly from the container
 * rootfs and tunneling WebSocket binary RFB frames directly to `127.0.0.1:<vncPort>`.
 */
class LocalNovncBridge(
  private val rootfsDir: File,
  private val novncGuestDir: String,
  private val listenPort: Int,
  private val targetVncPort: Int,
  private val onTargetFailure: (String) -> Unit = {},
) {
  private val running = AtomicBoolean(false)
  private var serverSocket: ServerSocket? = null
  private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
    Thread(r, "yas-novnc-bridge-$listenPort").apply { isDaemon = true }
  }

  fun start() {
    if (!running.compareAndSet(false, true)) return
    val server =
      ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort), 16)
      }
    serverSocket = server
    executor.execute {
      AppLogger.info(
        "NovncBridge",
        "Listening on 127.0.0.1:$listenPort -> 127.0.0.1:$targetVncPort (web=$novncGuestDir)",
      )
      while (running.get() && !server.isClosed) {
        try {
          val client = server.accept()
          executor.execute { handleClient(client) }
        } catch (e: IOException) {
          if (running.get()) {
            AppLogger.warn("NovncBridge", "Accept loop error on port $listenPort: ${e.message}")
          }
          break
        }
      }
    }
  }

  fun stop() {
    if (!running.compareAndSet(true, false)) return
    runCatching { serverSocket?.close() }
    serverSocket = null
    runCatching { executor.shutdownNow() }
    AppLogger.info("NovncBridge", "Stopped noVNC bridge on 127.0.0.1:$listenPort")
  }

  private fun handleClient(client: Socket) {
    client.tcpNoDelay = true
    var keepSocketOpenForRelay = false
    try {
      val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
      val output = client.getOutputStream()

      val requestLine = readAsciiLine(input) ?: return
      val parts = requestLine.split(' ')
      if (parts.size < 2) return
      val method = parts[0].uppercase(Locale.ROOT)
      val rawTarget = parts[1]

      val headers = LinkedHashMap<String, String>()
      while (true) {
        val line = readAsciiLine(input) ?: break
        if (line.isEmpty()) break
        val idx = line.indexOf(':')
        if (idx > 0) {
          val name = line.substring(0, idx).trim().lowercase(Locale.ROOT)
          val value = line.substring(idx + 1).trim()
          headers[name] = value
        }
      }

      val upgrade = headers["upgrade"]?.lowercase(Locale.ROOT)
      if (upgrade == "websocket") {
        val wsKey = headers["sec-websocket-key"]
        if (wsKey.isNullOrBlank()) {
          writeHttpError(output, 400, "Bad Request", "Missing Sec-WebSocket-Key")
          return
        }
        keepSocketOpenForRelay = true
        handleWebSocketUpgrade(client, input, output, wsKey, headers["sec-websocket-protocol"])
        return
      }

      if (method != "GET" && method != "HEAD") {
        writeHttpError(output, 405, "Method Not Allowed", "Only GET/HEAD supported")
        return
      }

      serveStaticAsset(output, rawTarget, headOnly = (method == "HEAD"))
    } catch (e: IOException) {
      if (running.get()) {
        AppLogger.debug("NovncBridge", "Client handler closed: ${e.message}")
      }
    } finally {
      if (!keepSocketOpenForRelay) {
        runCatching { client.close() }
      }
    }
  }

  private fun handleWebSocketUpgrade(
    clientSocket: Socket,
    wsInput: BufferedInputStream,
    wsOutput: OutputStream,
    wsKey: String,
    requestedProtocol: String?,
  ) {
    val vncSocket =
      try {
        Socket().apply {
          tcpNoDelay = true
          connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), targetVncPort), 4000)
        }
      } catch (e: IOException) {
        val msg = "Unable to connect to Xvnc on 127.0.0.1:$targetVncPort: ${e.message}"
        AppLogger.error("NovncBridge", msg)
        onTargetFailure(msg)
        runCatching { writeHttpError(wsOutput, 502, "Bad Gateway", msg) }
        runCatching { clientSocket.close() }
        return
      }

    val acceptDigest =
      MessageDigest.getInstance("SHA-1")
        .digest((wsKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
    val acceptKey = Base64.encodeToString(acceptDigest, Base64.NO_WRAP)

    val selectedProtocol =
      requestedProtocol
        ?.split(',')
        ?.map { it.trim() }
        ?.firstOrNull { it.equals("binary", ignoreCase = true) }

    val response =
      buildString {
        append("HTTP/1.1 101 Switching Protocols\r\n")
        append("Upgrade: websocket\r\n")
        append("Connection: Upgrade\r\n")
        append("Sec-WebSocket-Accept: $acceptKey\r\n")
        if (selectedProtocol != null) {
          append("Sec-WebSocket-Protocol: $selectedProtocol\r\n")
        }
        append("\r\n")
      }
    wsOutput.write(response.toByteArray(Charsets.US_ASCII))
    wsOutput.flush()
    AppLogger.info("NovncBridge", "WebSocket RFB tunnel active: :$listenPort <-> :$targetVncPort")

    val writeLock = Any()
    val closed = AtomicBoolean(false)
    fun closeBoth() {
      if (closed.compareAndSet(false, true)) {
        runCatching { vncSocket.close() }
        runCatching { clientSocket.close() }
      }
    }

    val tcpToWsTask =
      executor.submit {
        val buf = ByteArray(64 * 1024)
        try {
          val vncIn = vncSocket.getInputStream()
          while (!closed.get()) {
            val read = vncIn.read(buf)
            if (read <= 0) break
            synchronized(writeLock) {
              writeWsFrame(wsOutput, opcode = 0x2, payload = buf, length = read)
            }
          }
        } catch (_: IOException) {
          // Normal tunnel teardown.
        } finally {
          synchronized(writeLock) {
            runCatching { writeWsFrame(wsOutput, opcode = 0x8, payload = ByteArray(0), length = 0) }
          }
          closeBoth()
        }
      }

    try {
      val vncOut = vncSocket.getOutputStream()
      val dataIn = DataInputStream(wsInput)
      while (!closed.get()) {
        val b0: Int
        try {
          b0 = dataIn.readUnsignedByte()
        } catch (_: EOFException) {
          break
        }
        val b1 = dataIn.readUnsignedByte()
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        val len7 = b1 and 0x7F

        val payloadLength: Long =
          when (len7) {
            126 -> dataIn.readUnsignedShort().toLong()
            127 -> dataIn.readLong()
            else -> len7.toLong()
          }
        if (payloadLength < 0L || payloadLength > MAX_WS_FRAME_BYTES) {
          throw IOException("Invalid WebSocket frame length: $payloadLength")
        }
        val len = payloadLength.toInt()
        val maskKey =
          if (masked) {
            ByteArray(4).also { dataIn.readFully(it) }
          } else {
            null
          }
        val payload = ByteArray(len)
        if (len > 0) {
          dataIn.readFully(payload)
          if (maskKey != null) {
            for (i in 0 until len) {
              payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
            }
          }
        }

        when (opcode) {
          0x8 -> {
            synchronized(writeLock) {
              runCatching { writeWsFrame(wsOutput, opcode = 0x8, payload = ByteArray(0), length = 0) }
            }
            break
          }
          0x9 -> {
            synchronized(writeLock) {
              writeWsFrame(wsOutput, opcode = 0xA, payload = payload, length = len)
            }
          }
          0xA -> Unit
          0x0, 0x1, 0x2 -> {
            if (len > 0) {
              vncOut.write(payload, 0, len)
              vncOut.flush()
            }
          }
          else -> Unit
        }
      }
    } catch (_: IOException) {
      // Tunnel closed.
    } finally {
      closeBoth()
      runCatching { tcpToWsTask.cancel(true) }
    }
  }

  private fun serveStaticAsset(output: OutputStream, rawTarget: String, headOnly: Boolean) {
    val cleanTarget = rawTarget.substringBefore('?').substringBefore('#')
    val decoded = runCatching { URLDecoder.decode(cleanTarget, "UTF-8") }.getOrDefault(cleanTarget)
    val relPath = decoded.trimStart('/').ifEmpty { "vnc.html" }

    val resolvedFile = resolveGuestAsset(relPath)
    if (resolvedFile == null || !resolvedFile.exists() || !resolvedFile.isFile) {
      writeHttpError(output, 404, "Not Found", "Asset not found: $relPath")
      return
    }

    val bytes = resolvedFile.readBytes()
    val mime = mimeTypeFor(resolvedFile.name)
    val header =
      buildString {
        append("HTTP/1.1 200 OK\r\n")
        append("Content-Type: $mime\r\n")
        append("Content-Length: ${bytes.size}\r\n")
        append("Cache-Control: no-store\r\n")
        append("Connection: close\r\n")
        append("\r\n")
      }
    output.write(header.toByteArray(Charsets.US_ASCII))
    if (!headOnly && bytes.isNotEmpty()) {
      output.write(bytes)
    }
    output.flush()
  }

  private fun resolveGuestAsset(relPath: String): File? {
    val rootCanonical = rootfsDir.canonicalFile
    val normalizedRel = relPath.split('/').filter { it.isNotEmpty() && it != "." }
    if (normalizedRel.any { it == ".." }) return null

    val baseGuest = novncGuestDir.trim('/')
    var currentGuestPath = if (normalizedRel.isEmpty()) "$baseGuest/vnc.html" else "$baseGuest/${normalizedRel.joinToString("/")}"

    repeat(6) {
      val candidate = File(rootCanonical, currentGuestPath.trimStart('/'))
      val candidateCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
      val rootPrefix = rootCanonical.path.trimEnd('/') + "/"
      if (candidateCanonical.path != rootCanonical.path && !candidateCanonical.path.startsWith(rootPrefix)) {
        return null
      }
      val linkTarget = runCatching { Os.readlink(candidate.absolutePath) }.getOrNull()
      if (!linkTarget.isNullOrEmpty()) {
        currentGuestPath =
          if (linkTarget.startsWith("/")) {
            linkTarget.trimStart('/')
          } else {
            val parentGuest = currentGuestPath.substringBeforeLast('/', "")
            val joined = if (parentGuest.isEmpty()) linkTarget else "$parentGuest/$linkTarget"
            normalizeGuestSegments(joined) ?: return null
          }
      } else {
        return if (candidate.isDirectory) {
          File(candidate, "vnc.html").takeIf { it.isFile }
        } else {
          candidate
        }
      }
    }
    return null
  }

  private fun normalizeGuestSegments(path: String): String? {
    val stack = ArrayDeque<String>()
    for (seg in path.split('/')) {
      when (seg) {
        "", "." -> Unit
        ".." -> if (stack.isEmpty()) return null else stack.removeLast()
        else -> stack.addLast(seg)
      }
    }
    return stack.joinToString("/")
  }

  private fun writeHttpError(output: OutputStream, code: Int, reason: String, bodyText: String) {
    val body = bodyText.toByteArray(Charsets.UTF_8)
    val resp =
      buildString {
        append("HTTP/1.1 $code $reason\r\n")
        append("Content-Type: text/plain; charset=utf-8\r\n")
        append("Content-Length: ${body.size}\r\n")
        append("Connection: close\r\n")
        append("\r\n")
      }
    output.write(resp.toByteArray(Charsets.US_ASCII))
    output.write(body)
    output.flush()
  }

  private fun writeWsFrame(output: OutputStream, opcode: Int, payload: ByteArray, length: Int) {
    output.write(0x80 or (opcode and 0x0F))
    when {
      length <= 125 -> output.write(length)
      length <= 65535 -> {
        output.write(126)
        output.write((length ushr 8) and 0xFF)
        output.write(length and 0xFF)
      }
      else -> {
        output.write(127)
        val lenBytes = ByteBuffer.allocate(8).putLong(length.toLong()).array()
        output.write(lenBytes)
      }
    }
    if (length > 0) {
      output.write(payload, 0, length)
    }
    output.flush()
  }

  private fun readAsciiLine(input: InputStream): String? {
    val sb = StringBuilder()
    while (true) {
      val b = input.read()
      if (b == -1) {
        return if (sb.isEmpty()) null else sb.toString()
      }
      if (b == '\n'.code) {
        if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
          sb.setLength(sb.length - 1)
        }
        return sb.toString()
      }
      if (sb.length < 8192) {
        sb.append(b.toChar())
      }
    }
  }

  private fun mimeTypeFor(name: String): String {
    return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
      "html", "htm" -> "text/html; charset=utf-8"
      "js", "mjs" -> "application/javascript; charset=utf-8"
      "css" -> "text/css; charset=utf-8"
      "json" -> "application/json; charset=utf-8"
      "svg" -> "image/svg+xml"
      "png" -> "image/png"
      "jpg", "jpeg" -> "image/jpeg"
      "gif" -> "image/gif"
      "ico" -> "image/x-icon"
      "woff" -> "font/woff"
      "woff2" -> "font/woff2"
      "ttf" -> "font/ttf"
      "wasm" -> "application/wasm"
      else -> "application/octet-stream"
    }
  }

  companion object {
    private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private const val MAX_WS_FRAME_BYTES = 16L * 1024L * 1024L
  }
}
