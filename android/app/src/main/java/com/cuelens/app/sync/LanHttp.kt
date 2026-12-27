package com.cuelens.app.sync

import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 接力与监看共用的局域网 HTTP 子集。只接受私有、链路本地或回环 IPv4，
 * 不做 DNS、代理或重定向，也不为云端接口全局开启明文流量。
 * 对端为本应用的固定协议服务，响应必须有 Content-Length。
 */
internal object LanHttp {
    fun address(host: String): InetAddress {
        val parts = host.trim().split('.')
        require(parts.size == 4)
        val ip = InetAddress.getByAddress(ByteArray(4) { index ->
            val part = parts[index]
            require(part.length in 1..3 && part.all { it in '0'..'9' })
            val n = part.toInt()
            require(n in 0..255)
            n.toByte()
        })
        require(ip.isSiteLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress) { "请输入局域网 IPv4 地址" }
        return ip
    }

    fun request(
        host: String, port: Int, path: String, timeoutMs: Int,
        pin: String? = null, metadata: String? = null, length: Long = 0,
        writeBody: ((OutputStream) -> Unit)? = null
    ): ByteArray {
        val ip = address(host)
        require(port in 1..65535 && timeoutMs > 0)
        require(pin == null || pin.matches(Regex("[0-9]{4}")))
        require(listOfNotNull(path, metadata).none { it.contains('\r') || it.contains('\n') })
        val header = buildString {
            append(if (writeBody == null) "GET" else "POST")
            append(" $path HTTP/1.1\r\nHost: " + ip.hostAddress + ":$port\r\nConnection: close\r\n")
            if (pin != null) append("X-CueLens-Pin: $pin\r\n")
            if (metadata != null) append("X-CueLens-Meta: $metadata\r\n")
            if (writeBody != null) {
                val type = if (metadata == null) "application/json" else "video/mp4"
                append("Content-Type: $type\r\nContent-Length: $length\r\n")
            }
            append("\r\n")
        }
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, port), minOf(timeoutMs, 8000))
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream().buffered()
            out.write(header.toByteArray(Charsets.US_ASCII))
            writeBody?.invoke(out)
            out.flush()
            val input = DataInputStream(socket.getInputStream().buffered())
            var remaining = 8192
            fun line(): String = buildString {
                while (true) {
                    check(--remaining >= 0) { "响应头过长" }
                    val c = input.readUnsignedByte().toChar()
                    if (c == '\n') break
                    if (c != '\r') append(c)
                }
            }
            val status = line().split(' ').getOrNull(1)?.toIntOrNull() ?: error("无效的局域网响应")
            if (status == 403) error("配对 PIN 错误 (HTTP 403)")
            check(status in 200..299) { "HTTP $status" }
            var size = -1
            while (true) {
                val field = line()
                if (field.isEmpty()) break
                if (field.startsWith("Content-Length:", ignoreCase = true)) {
                    size = field.substringAfter(':').trim().toInt()
                }
            }
            check(size in 0..1_048_576) { "局域网响应长度异常" }
            ByteArray(size).also { input.readFully(it) }
        }
    }
}
