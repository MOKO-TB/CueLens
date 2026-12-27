package com.cuelens.app.sync

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.security.SecureRandom

/**
 * 纯 JDK 轻量局域网 HTTP 无线导演监视器服务端（零第三方库，支持 127.0.0.1 环回单测）。
 *
 * 安全设计：
 * - `/api/director/ping` 仅返回协议版本与设备名，免 PIN 便于探测；
 * - `/api/director/status`、`/api/director/preview.jpg`、`/api/director/command` 均强制校验
 *   `X-CueLens-Pin` 4 位配对码，不匹配时返回 `403 Forbidden`。
 */
class DirectorMonitorServer(
    val pairingPin: String = generatePin(),
    private val deviceName: String = "CueLens机位",
    private val statusProvider: () -> DirectorCameraStatus,
    private val previewJpegProvider: () -> ByteArray?,
    private val onCommandReceived: (DirectorCommand) -> DirectorCommandAck
) {
    private val running = AtomicBoolean(true)
    private val pool = Executors.newCachedThreadPool()
    private val serverSocket = ServerSocket(0)
    val port: Int = serverSocket.localPort

    init {
        pool.execute {
            while (running.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                try {
                    pool.execute {
                        try {
                            handleClient(client)
                        } catch (_: java.io.IOException) {
                            // 对端断网或超时，只结束本次连接。
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    client.close()
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 10_000
            val input = sock.getInputStream()
            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty().substringBefore('?')

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                if (headers.size >= 48) return
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            if (method == "GET" && path == "/api/director/ping") {
                val body = """{"ok":true,"protocol":1,"device":"${deviceName.replace("\"", "'")}"}"""
                writeJsonResponse(sock, 200, "OK", body)
                return
            }

            if (!running.get()) return
            // 其余接口强制校验 4 位配对 PIN
            val suppliedPin = headers[HEADER_PIN].orEmpty()
            if (suppliedPin != pairingPin) {
                writeJsonResponse(sock, 403, "Forbidden", """{"ok":false,"error":"PIN mismatch"}""")
                return
            }

            when {
                method == "GET" && path == "/api/director/status" -> {
                    writeJsonResponse(sock, 200, "OK", statusProvider().toJsonString())
                }
                method == "GET" && path == "/api/director/preview.jpg" -> {
                    val jpeg = previewJpegProvider()
                    if (jpeg == null || jpeg.isEmpty()) {
                        writeEmptyResponse(sock, 204, "No Content")
                    } else {
                        writeBinaryResponse(sock, 200, "OK", "image/jpeg", jpeg)
                    }
                }
                method == "POST" && path == "/api/director/command" -> {
                    val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 16_384) ?: 0
                    val bodyBytes = readExactBytes(input, len)
                    if (!running.get() || bodyBytes.size != len || len == 0) return
                    val cmd = DirectorCommand.fromJsonString(String(bodyBytes, Charsets.UTF_8))
                    val ack = runCatching { onCommandReceived(cmd) }.getOrElse {
                        DirectorCommandAck(false, "指令执行异常：${it.message ?: "unknown"}")
                    }
                    writeJsonResponse(sock, 200, "OK", ack.toJsonString())
                }
                else -> {
                    writeJsonResponse(sock, 404, "Not Found", """{"ok":false}""")
                }
            }
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.UTF_8.name()).trimEnd('\r')
            }
            if (b == '\n'.code) {
                return baos.toString(Charsets.UTF_8.name()).trimEnd('\r')
            }
            if (baos.size() >= 8192) throw java.io.IOException("请求头过长")
            baos.write(b)
        }
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == count) out else out.copyOf(offset)
    }

    private fun writeJsonResponse(socket: Socket, code: Int, reason: String, json: String) {
        writeBinaryResponse(socket, code, reason, "application/json; charset=UTF-8", json.toByteArray(Charsets.UTF_8))
    }

    private fun writeBinaryResponse(socket: Socket, code: Int, reason: String, contentType: String, bytes: ByteArray) {
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    private fun writeEmptyResponse(socket: Socket, code: Int, reason: String) {
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Length: 0\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            flush()
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket.close() }
        runCatching { pool.shutdownNow() }
    }

    companion object {
        const val HEADER_PIN = "x-cuelens-pin"
        fun generatePin(): String = (1000 + SecureRandom().nextInt(9000)).toString()
    }
}

/**
 * 导演监看端 HTTP 客户端（同步调用，请在 IO 线程执行）。
 */
object DirectorMonitorClient {

    fun ping(host: String, port: Int, timeoutMs: Int = 2500): Boolean = runCatching {
        LanHttp.request(host, port, "/api/director/ping", timeoutMs)
        true
    }.getOrDefault(false)

    fun fetchStatus(host: String, port: Int, pin: String, timeoutMs: Int = 2500): Result<DirectorCameraStatus> = runCatching {
        val body = LanHttp.request(host, port, "/api/director/status", timeoutMs, pin.trim())
        DirectorCameraStatus.fromJsonString(body.toString(Charsets.UTF_8))
    }

    fun fetchPreviewJpeg(host: String, port: Int, pin: String, timeoutMs: Int = 2500): ByteArray? = runCatching {
        LanHttp.request(host, port, "/api/director/preview.jpg", timeoutMs, pin.trim()).takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun sendCommand(
        host: String,
        port: Int,
        pin: String,
        command: DirectorCommand,
        timeoutMs: Int = 3000
    ): Result<DirectorCommandAck> = runCatching {
        val payload = command.toJsonString().toByteArray(Charsets.UTF_8)
        val body = LanHttp.request(host, port, "/api/director/command", timeoutMs, pin.trim(), length = payload.size.toLong()) {
            it.write(payload)
        }
        DirectorCommandAck.fromJsonString(body.toString(Charsets.UTF_8))
    }
}
