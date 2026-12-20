package com.cuelens.app.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.cuelens.app.model.LanPeerDevice
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class RelayClipMetadata(
    val projectTitle: String,
    val durationMs: Long,
    val shotType: String,
    val sharpnessScore: Int,
    val exposureScore: Int,
    val stabilityScore: Int,
    val voiceNote: String,
    val fileName: String,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val speed: Float = 1.0f,
    val transitionType: String = "NONE",
    val volumeGain: Float = 1.0f,
    val subtitleDraft: String = "",
    val subtitleEn: String = "",
    val visualTags: String = "",
    val bookmarksJson: String = "",
    val subtitleCuesJson: String = "",
    val aspectRatio: String = "ORIGINAL",
    val colorLut: String = "ORIGINAL",
    val bgmTrack: String = "CAFE_LOFI",
    val narrativeStyle: String = "GUIDE",
    val userIntent: String = ""
) {
    fun toJsonString(): String = JSONObject()
        .put("projectTitle", projectTitle)
        .put("durationMs", durationMs)
        .put("shotType", shotType)
        .put("sharpnessScore", sharpnessScore)
        .put("exposureScore", exposureScore)
        .put("stabilityScore", stabilityScore)
        .put("voiceNote", voiceNote)
        .put("fileName", fileName)
        .put("trimStartMs", trimStartMs)
        .put("trimEndMs", trimEndMs)
        .put("speed", speed.toDouble())
        .put("transitionType", transitionType)
        .put("volumeGain", volumeGain.toDouble())
        .put("subtitleDraft", subtitleDraft)
        .put("subtitleEn", subtitleEn)
        .put("visualTags", visualTags)
        .put("bookmarksJson", bookmarksJson)
        .put("subtitleCuesJson", subtitleCuesJson)
        .put("aspectRatio", aspectRatio)
        .put("colorLut", colorLut)
        .put("bgmTrack", bgmTrack)
        .put("narrativeStyle", narrativeStyle)
        .put("userIntent", userIntent)
        .toString()

    companion object {
        fun fromJsonString(raw: String): RelayClipMetadata {
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
            return RelayClipMetadata(
                projectTitle = obj.optString("projectTitle", "接力片段"),
                durationMs = obj.optLong("durationMs", 3000L),
                shotType = obj.optString("shotType", "MEDIUM"),
                sharpnessScore = obj.optInt("sharpnessScore", 80),
                exposureScore = obj.optInt("exposureScore", 80),
                stabilityScore = obj.optInt("stabilityScore", 80),
                voiceNote = obj.optString("voiceNote", ""),
                fileName = obj.optString("fileName", "relay.mp4"),
                trimStartMs = obj.optLong("trimStartMs", 0L),
                trimEndMs = obj.optLong("trimEndMs", 0L),
                speed = obj.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                transitionType = obj.optString("transitionType", "NONE"),
                volumeGain = obj.optDouble("volumeGain", 1.0).toFloat().coerceIn(0f, 1.5f),
                subtitleDraft = obj.optString("subtitleDraft", ""),
                subtitleEn = obj.optString("subtitleEn", ""),
                visualTags = obj.optString("visualTags", ""),
                bookmarksJson = obj.optString("bookmarksJson", ""),
                subtitleCuesJson = obj.optString("subtitleCuesJson", ""),
                aspectRatio = obj.optString("aspectRatio", "ORIGINAL"),
                colorLut = obj.optString("colorLut", "ORIGINAL"),
                bgmTrack = obj.optString("bgmTrack", "CAFE_LOFI"),
                narrativeStyle = obj.optString("narrativeStyle", "GUIDE"),
                userIntent = obj.optString("userIntent", "")
            )
        }
    }
}

data class RelayTransferResult(
    val success: Boolean,
    val bytesSent: Long,
    val elapsedMs: Long,
    val speedMbps: Float,
    val message: String
)

/**
 * 纯 Kotlin/JVM 局域网 HTTP 二进制接力服务端（零第三方网络库，支持 127.0.0.1 单测）。
 */
class LanRelayServer(
    private val destDir: File,
    private val onClipReceived: (RelayClipMetadata, File, Long) -> Unit
) {
    private val running = AtomicBoolean(true)
    private val pool = Executors.newCachedThreadPool()
    private val serverSocket = ServerSocket(0)
    val port: Int = serverSocket.localPort

    init {
        if (!destDir.exists()) destDir.mkdirs()
        pool.execute {
            while (running.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                pool.execute { handleClient(client) }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            val startNs = System.nanoTime()
            val input = sock.getInputStream()
            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty()

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim().lowercase()
                    val v = line.substring(colon + 1).trim()
                    headers[k] = v
                }
            }

            if (method == "GET" && path.startsWith("/api/relay/ping")) {
                writeHttpResponse(sock, 200, """{"ok":true}""")
                return
            }

            if (method == "POST" && path.startsWith("/api/relay/clip")) {
                val contentLen = headers["content-length"]?.toLongOrNull() ?: 0L
                val encodedMeta = headers["x-cuelens-meta"].orEmpty()
                val metaJson = runCatching {
                    String(Base64.getDecoder().decode(encodedMeta), Charsets.UTF_8)
                }.getOrDefault("{}")
                val meta = RelayClipMetadata.fromJsonString(metaJson)

                val outFile = File(destDir, "relay_${System.currentTimeMillis()}_${(100..999).random()}.mp4")
                var remaining = contentLen
                val buf = ByteArray(64 * 1024)
                FileOutputStream(outFile).use { fos ->
                    while (remaining > 0L) {
                        val toRead = minOf(buf.size.toLong(), remaining).toInt()
                        val read = input.read(buf, 0, toRead)
                        if (read <= 0) break
                        fos.write(buf, 0, read)
                        remaining -= read
                    }
                }
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                if (outFile.exists() && outFile.length() > 0L) {
                    onClipReceived(meta, outFile, elapsedMs)
                    writeHttpResponse(sock, 200, """{"ok":true,"bytes":${outFile.length()}}""")
                } else {
                    outFile.delete()
                    writeHttpResponse(sock, 400, """{"ok":false,"error":"empty body"}""")
                }
                return
            }

            writeHttpResponse(sock, 404, """{"ok":false}""")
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
            baos.write(b)
        }
    }

    private fun writeHttpResponse(socket: Socket, statusCode: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val statusText = if (statusCode == 200) "OK" else "ERROR"
        val header = "HTTP/1.1 $statusCode $statusText\r\n" +
            "Content-Type: application/json; charset=UTF-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket.close() }
        runCatching { pool.shutdownNow() }
    }
}

object LanRelayTransport {

    fun sendClipToHost(
        host: String,
        port: Int,
        file: File,
        meta: RelayClipMetadata
    ): RelayTransferResult {
        if (!file.exists() || file.length() == 0L) {
            return RelayTransferResult(false, 0L, 0L, 0f, "本地视频文件不存在")
        }
        val startNs = System.nanoTime()
        return try {
            val cleanHost = host.trim()
            val url = URL("http://$cleanHost:$port/api/relay/clip")
            val totalBytes = file.length()
            val encodedMeta = Base64.getEncoder().encodeToString(meta.toJsonString().toByteArray(Charsets.UTF_8))

            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 30_000
                doOutput = true
                setFixedLengthStreamingMode(totalBytes)
                setRequestProperty("Content-Type", "video/mp4")
                setRequestProperty("X-CueLens-Meta", encodedMeta)
            }

            val buf = ByteArray(64 * 1024)
            FileInputStream(file).use { fis ->
                conn.outputStream.use { os ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                    }
                    os.flush()
                }
            }

            val code = conn.responseCode
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val speedMbps = ((totalBytes * 8.0 / 1_000_000.0) / (elapsedMs / 1000.0)).toFloat()
            if (code in 200..299) {
                RelayTransferResult(
                    success = true,
                    bytesSent = totalBytes,
                    elapsedMs = elapsedMs,
                    speedMbps = speedMbps,
                    message = "局域网传输成功 (${totalBytes / 1024} KB · %.1f Mbps)".format(speedMbps)
                )
            } else {
                RelayTransferResult(false, 0L, elapsedMs, 0f, "对端返回异常 HTTP $code")
            }
        } catch (e: Exception) {
            RelayTransferResult(false, 0L, 0L, 0f, "传输失败：${e.message ?: "请检查同 Wi-Fi 与端口"}")
        }
    }

    fun findLocalIpv4Address(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val hostAddr = addr.hostAddress.orEmpty()
                        if (hostAddr.startsWith("192.") || hostAddr.startsWith("10.") || hostAddr.startsWith("172.")) {
                            return hostAddr
                        }
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }
}

/**
 * Android NsdManager 封装：支持局域网自动发现（_cuelens._tcp.）与接收端监听。
 */
class LanRelayController(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var server: LanRelayServer? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val discovered = linkedMapOf<String, LanPeerDevice>()

    fun startReceiver(
        destDir: File,
        onClipReceived: (RelayClipMetadata, File, Long) -> Unit,
        onStarted: (localAddr: String, port: Int) -> Unit,
        onError: (String) -> Unit
    ) {
        stopReceiver()
        try {
            val srv = LanRelayServer(destDir, onClipReceived)
            server = srv
            val ip = LanRelayTransport.findLocalIpv4Address()
            onStarted(ip, srv.port)

            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "CueLens-${Build.MODEL.take(12)}"
                serviceType = SERVICE_TYPE
                port = srv.port
            }
            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            }
            registrationListener = regListener
            nsdManager?.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
        } catch (e: Exception) {
            onError(e.message ?: "启动接收端失败")
        }
    }

    fun startDiscovery(onPeersUpdated: (List<LanPeerDevice>) -> Unit) {
        stopDiscovery()
        val mgr = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("cuelens")) return
                @Suppress("DEPRECATION")
                mgr.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val host = serviceInfo.host?.hostAddress ?: return
                        val port = serviceInfo.port
                        if (server?.port == port && host == LanRelayTransport.findLocalIpv4Address()) return
                        synchronized(discovered) {
                            discovered[serviceInfo.serviceName] = LanPeerDevice(
                                serviceName = serviceInfo.serviceName,
                                host = host,
                                port = port
                            )
                            onPeersUpdated(discovered.values.toList())
                        }
                    }
                })
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                synchronized(discovered) {
                    discovered.remove(service.serviceName)
                    onPeersUpdated(discovered.values.toList())
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopReceiver() {
        server?.stop()
        server = null
        registrationListener?.let { l ->
            runCatching { nsdManager?.unregisterService(l) }
        }
        registrationListener = null
    }

    fun stopDiscovery() {
        discoveryListener?.let { l ->
            runCatching { nsdManager?.stopServiceDiscovery(l) }
        }
        discoveryListener = null
        synchronized(discovered) { discovered.clear() }
    }

    fun release() {
        stopDiscovery()
        stopReceiver()
    }

    companion object {
        const val SERVICE_TYPE = "_cuelens._tcp."
    }
}
