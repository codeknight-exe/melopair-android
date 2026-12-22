package com.melopair.app.rooms

import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.network.PlayerClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Embedded Local LAN HTTP + RFC 6455 WebSocket Host Server for Android Melo Rooms.
 *
 * - Binds port 38472 (falls back to ephemeral port if busy).
 * - Enumerates NetworkInterface for Wi-Fi & Hotspot IPv4 addresses (ap0/swlan0/wlan0).
 * - Serves assets/satellite.html on /, /room/{code}, /party.
 * - Exposes /api/room-info and /api/audio-stream (with Range + upstream header forwarding + CORS).
 * - Bridges local WebSocket clients with Cloud Relay while preventing echo loops via originId + eventId.
 */
class LocalRoomHostServer(
    private val context: Context,
    private val roomCode: String,
    private val onClientMessage: (String) -> Unit
) {
    companion object {
        private const val TAG = "LocalRoomHost"
        const val DEFAULT_PORT = 38472
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val EVENT_TTL_MS = 10_000L
    }

    data class ActiveAudioSource(
        val streamUrl: String = "",
        val headers: Map<String, String> = emptyMap(),
        val track: Track? = null,
        val isPlaying: Boolean = false,
        val positionMs: Long = 0L
    )

    private val appContext = context.applicationContext
    private val innerTube by lazy { InnerTubeAudioPlugin(appContext) }
    val selfOriginId: String = "host_${UUID.randomUUID().toString().take(8)}"

    /**
     * Capability token embedded in the join URL/QR code. Every audio/control endpoint
     * requires it so other devices on the same LAN cannot listen in or drive the room.
     */
    private val hostToken: String = UUID.randomUUID().toString().replace("-", "")
    private val seenEventIds = ConcurrentHashMap<String, Long>()
    private val wsClients = CopyOnWriteArrayList<WsClient>()

    @Volatile
    var boundPort: Int = 0
        private set

    @Volatile
    var localIpAddress: String? = null
        private set

    @Volatile
    var activeAudioSource: ActiveAudioSource = ActiveAudioSource()

    private var serverSocket: ServerSocket? = null
    private var serverScope: CoroutineScope? = null
    private var acceptJob: Job? = null

    fun start(): Int {
        stop()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serverScope = scope
        localIpAddress = NetworkUtils.getLocalLanIpv4(appContext)

        val ss = runCatching { ServerSocket(DEFAULT_PORT) }
            .getOrElse { ServerSocket(0) }
        serverSocket = ss
        boundPort = ss.localPort
        Log.i(TAG, "Started LocalRoomHostServer on ${localIpAddress ?: "0.0.0.0"}:$boundPort")

        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (e: IOException) {
                    if (!ss.isClosed && isActive) {
                        Log.w(TAG, "ServerSocket accept closed/failed: ${e.message}")
                    }
                    break
                } catch (t: Throwable) {
                    Log.e(TAG, "Unexpected ServerSocket accept error", t)
                    break
                }
                launch { handleConnection(client) }
            }
        }
        return boundPort
    }

    fun stop() {
        runCatching { acceptJob?.cancel() }
        acceptJob = null
        wsClients.forEach { runCatching { it.close() } }
        wsClients.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = 0
        serverScope?.cancel()
        serverScope = null
        seenEventIds.clear()
    }

    fun refreshLocalIpAddress(): String? {
        localIpAddress = NetworkUtils.getLocalLanIpv4(appContext)
        return localIpAddress
    }

    fun buildJoinUrl(): String? {
        val ip = refreshLocalIpAddress() ?: return null
        if (boundPort <= 0) return null
        return "http://$ip:$boundPort/room/$roomCode?token=$hostToken"
    }

    private fun isAuthorized(query: String): Boolean {
        if (query.isEmpty()) return false
        return query.split("&").any { pair ->
            pair.substringBefore("=") == "token" && pair.substringAfter("=", "") == hostToken
        }
    }

    /**
     * Marks an incoming/outgoing eventId as seen for 10 seconds to prevent
     * echo loops between LAN WebSockets and the Cloudflare Cloud Relay.
     * Returns true if this event should be processed (not a duplicate or self-origin).
     */
    fun shouldAcceptBridgedMessage(rawJson: String): Boolean {
        val obj = runCatching { JsonParser.parseString(rawJson).asJsonObject }.getOrNull() ?: return true
        val origin = obj.get("originId")?.asString
        if (origin == selfOriginId) return false
        val eventId = obj.get("eventId")?.asString ?: return true

        val now = System.currentTimeMillis()
        seenEventIds.entries.removeIf { now - it.value > EVENT_TTL_MS }
        if (seenEventIds.putIfAbsent(eventId, now) != null) return false
        return true
    }

    fun tagWithBridgeMeta(json: JsonObject): String {
        if (!json.has("originId")) json.addProperty("originId", selfOriginId)
        if (!json.has("eventId")) json.addProperty("eventId", UUID.randomUUID().toString().take(12))
        seenEventIds[json.get("eventId").asString] = System.currentTimeMillis()
        return json.toString()
    }

    fun broadcastToLanClients(rawJson: String) {
        val tagged = runCatching {
            val obj = JsonParser.parseString(rawJson).asJsonObject
            tagWithBridgeMeta(obj)
        }.getOrElse { rawJson }

        wsClients.forEach { client ->
            if (!client.sendText(tagged)) {
                wsClients.remove(client)
                client.close()
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val headers = readHttpHeaders(input) ?: run {
                socket.close()
                return
            }
            val requestLine = headers.firstOrNull() ?: run {
                socket.close()
                return
            }
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                socket.close()
                return
            }
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore("?")
            val query = parts[1].substringAfter("?", "")

            val headerMap = headers.drop(1).mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx > 0) line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
                else null
            }.toMap()

            // WebSocket Upgrade
            if (headerMap["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
                val wsKey = headerMap["sec-websocket-key"]
                if (!isAuthorized(query)) {
                    writeHttpError(output, 403, "Forbidden")
                    socket.close()
                    return
                }
                if (!wsKey.isNullOrBlank()) {
                    handleWebSocket(socket, input, output, wsKey)
                    return
                }
            }

            when {
                rawPath == "/" || rawPath == "/party" || rawPath.startsWith("/room/") -> {
                    serveSatelliteHtml(output)
                }
                rawPath == "/api/room-info" -> {
                    if (!isAuthorized(query)) writeHttpError(output, 403, "Forbidden")
                    else serveRoomInfo(output)
                }
                rawPath == "/api/audio-stream" -> {
                    if (method == "OPTIONS") {
                        writeCorsPreflight(output)
                    } else if (!isAuthorized(query)) {
                        writeHttpError(output, 403, "Forbidden")
                    } else {
                        proxyAudioStream(method, headerMap["range"], output)
                    }
                }
                else -> {
                    writeHttpError(output, 404, "Not Found")
                }
            }
            socket.close()
        } catch (e: IOException) {
            // client disconnected
        } catch (t: Throwable) {
            Log.e(TAG, "Error handling client connection", t)
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun serveSatelliteHtml(output: OutputStream) {
        val htmlBytes = runCatching {
            context.assets.open("satellite.html").use { it.readBytes() }
        }.getOrElse {
            "<html><body><h2>MeloPair Satellite</h2><p>satellite.html missing</p></body></html>".toByteArray()
        }
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${htmlBytes.size}\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Access-Control-Allow-Origin: *\r\n\r\n")
        }
        output.write(header.toByteArray())
        output.write(htmlBytes)
        output.flush()
    }

    private fun serveRoomInfo(output: OutputStream) {
        val src = activeAudioSource
        val obj = JsonObject().apply {
            addProperty("roomCode", roomCode)
            addProperty("hostDeviceName", RoomProtocol.deviceName)
            addProperty("port", boundPort)
            addProperty("isPlaying", src.isPlaying)
            addProperty("positionMs", src.positionMs)
            src.track?.let { add("track", RoomProtocol.trackToJson(it)) }
        }
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n\r\n")
        }
        output.write(header.toByteArray())
        output.write(bytes)
        output.flush()
    }

    private fun writeCorsPreflight(output: OutputStream) {
        val hdr = buildString {
            append("HTTP/1.1 204 No Content\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Range\r\n")
            append("Access-Control-Max-Age: 86400\r\n\r\n")
        }
        output.write(hdr.toByteArray())
        output.flush()
    }

    private fun proxyAudioStream(method: String, rangeHeader: String?, output: OutputStream) {
        var src = activeAudioSource
        var streamUrl = src.streamUrl
        var headers = src.headers

        if (streamUrl.isBlank()) {
            val track = src.track
            val local = track?.localUri?.takeIf { it.isNotBlank() }
            if (local != null) {
                streamUrl = local
            } else if (track != null && (track.effectiveId.isNotBlank() || track.title.isNotBlank())) {
                val resolved = runCatching {
                    runBlocking {
                        innerTube.resolveAudioStream(
                            videoId = track.effectiveId,
                            fallbackTitle = track.title,
                            fallbackArtist = track.artist
                        )
                    }
                }.getOrNull()
                if (resolved != null && resolved.url.isNotBlank()) {
                    streamUrl = resolved.url
                    headers = buildMap {
                        put("User-Agent", resolved.userAgent)
                        putAll(resolved.headers)
                    }
                    activeAudioSource = src.copy(streamUrl = streamUrl, headers = headers)
                }
            }
        }

        if (streamUrl.isBlank()) {
            writeHttpError(output, 404, "No active audio stream")
            return
        }

        val reqBuilder = Request.Builder().url(streamUrl)
        if (method == "HEAD") reqBuilder.head() else reqBuilder.get()

        val isGoogleVideo = streamUrl.contains("googlevideo.com", ignoreCase = true)
        if (isGoogleVideo) {
            // Use matching PlayerClient User-Agent and omit Origin/Referer so YouTube never returns 403
            val clientHeaders = PlayerClient.forStreamUrl(streamUrl).mediaHeaders()
            clientHeaders.forEach { (k, v) ->
                if (!k.equals("origin", ignoreCase = true) && !k.equals("referer", ignoreCase = true)) {
                    reqBuilder.header(k, v)
                }
            }
        } else {
            headers.forEach { (k, v) ->
                if (!k.equals("host", ignoreCase = true) && !k.equals("range", ignoreCase = true)) {
                    reqBuilder.header(k, v)
                }
            }
            if (!headers.keys.any { it.equals("user-agent", ignoreCase = true) }) {
                reqBuilder.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            }
        }
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }

        try {
            MeloPairNetwork.okHttpClient.newCall(reqBuilder.build()).execute().use { res ->
                val statusLine = if (res.code == 206) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 ${res.code} ${res.message}"
                val contentType = res.header("Content-Type") ?: "audio/webm"
                val contentLength = res.header("Content-Length")
                val contentRange = res.header("Content-Range")
                val acceptRanges = res.header("Accept-Ranges") ?: "bytes"

                val hdr = buildString {
                    append("$statusLine\r\n")
                    append("Content-Type: $contentType\r\n")
                    if (contentLength != null) append("Content-Length: $contentLength\r\n")
                    if (contentRange != null) append("Content-Range: $contentRange\r\n")
                    append("Accept-Ranges: $acceptRanges\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges, Content-Type\r\n")
                    append("Access-Control-Allow-Headers: Range\r\n\r\n")
                }
                output.write(hdr.toByteArray())
                if (method != "HEAD") {
                    res.body?.byteStream()?.use { stream ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                        }
                    }
                }
                output.flush()
            }
        } catch (e: IOException) {
            // client disconnected or upstream closed
        } catch (t: Throwable) {
            Log.e(TAG, "Error streaming /api/audio-stream", t)
            runCatching { writeHttpError(output, 502, "Stream error") }
        }
    }

    private fun handleWebSocket(socket: Socket, input: InputStream, output: OutputStream, wsKey: String) {
        var wsClient: WsClient? = null
        try {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest((wsKey.trim() + WS_GUID).toByteArray(Charsets.UTF_8))
            val accept = Base64.encodeToString(digest, Base64.NO_WRAP)

            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: $accept\r\n\r\n")
            }
            output.write(handshake.toByteArray())
            output.flush()

            wsClient = WsClient(socket, output)
            wsClients.add(wsClient)
            while (!socket.isClosed) {
                val msg = wsClient.readTextFrame(input) ?: break
                val parsed = runCatching { JsonParser.parseString(msg).asJsonObject }.getOrNull()
                val msgType = parsed?.get("type")?.takeIf { !it.isJsonNull }?.asString
                if (msgType == RoomProtocol.TYPE_PING ||
                    msgType == RoomProtocol.TYPE_PING_UPPER ||
                    msgType == "CLOCK_SYNC" ||
                    msgType == "clock_sync"
                ) {
                    val recvMs = android.os.SystemClock.elapsedRealtimeNanos() / 1_000_000.0
                    val clientSendMs = parsed.get("t0")?.takeIf { !it.isJsonNull }?.asDouble
                        ?: parsed.get("clientSendMs")?.takeIf { !it.isJsonNull }?.asDouble
                        ?: parsed.get("clientTimeMs")?.takeIf { !it.isJsonNull }?.asDouble
                        ?: parsed.get("t1")?.takeIf { !it.isJsonNull }?.asDouble
                        ?: recvMs
                    val sendMs = android.os.SystemClock.elapsedRealtimeNanos() / 1_000_000.0
                    val pong = JsonObject().apply {
                        addProperty("type", RoomProtocol.TYPE_PONG)
                        addProperty("t0", clientSendMs)
                        addProperty("clientSendMs", clientSendMs)
                        addProperty("t1", recvMs)
                        addProperty("t2", sendMs)
                        addProperty("serverRecvMs", recvMs)
                        addProperty("serverSendMs", sendMs)
                        addProperty("serverTime", System.currentTimeMillis())
                    }
                    wsClient.sendText(pong.toString())
                    continue
                }
                if (shouldAcceptBridgedMessage(msg)) {
                    onClientMessage(msg)
                }
            }
        } catch (e: IOException) {
            // client disconnected
        } catch (t: Throwable) {
            Log.e(TAG, "WebSocket handler error", t)
        } finally {
            wsClient?.let {
                wsClients.remove(it)
                it.close()
            } ?: runCatching { socket.close() }
        }
    }

    private fun writeHttpError(output: OutputStream, code: Int, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val hdr = "HTTP/1.1 $code $message\r\nContent-Length: ${body.size}\r\nAccess-Control-Allow-Origin: *\r\n\r\n"
        output.write(hdr.toByteArray())
        output.write(body)
        output.flush()
    }

    private fun readHttpHeaders(input: InputStream): List<String>? {
        val lines = mutableListOf<String>()
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (lines.isEmpty()) null else lines
            if (b == '\n'.code) {
                val line = sb.toString().trimEnd('\r')
                sb.clear()
                if (line.isEmpty()) break
                lines.add(line)
            } else {
                sb.append(b.toChar())
            }
            if (lines.size > 64) break
        }
        return lines
    }

    fun detectSiteLocalIpv4(): String? = NetworkUtils.getLocalLanIpv4(appContext)

    private class WsClient(
        private val socket: Socket,
        private val output: OutputStream
    ) {
        private val writeLock = Any()

        fun sendText(text: String): Boolean = synchronized(writeLock) {
            runCatching {
                val payload = text.toByteArray(Charsets.UTF_8)
                output.write(0x81) // FIN + Text
                when {
                    payload.size < 126 -> output.write(payload.size)
                    payload.size <= 65535 -> {
                        output.write(126)
                        output.write((payload.size shr 8) and 0xFF)
                        output.write(payload.size and 0xFF)
                    }
                    else -> {
                        output.write(127)
                        val len = payload.size.toLong()
                        for (shift in 56 downTo 0 step 8) {
                            output.write(((len shr shift) and 0xFF).toInt())
                        }
                    }
                }
                output.write(payload)
                output.flush()
                true
            }.getOrElse { false }
        }

        fun readTextFrame(input: InputStream): String? {
            val b0 = input.read()
            if (b0 == -1) return null
            val opcode = b0 and 0x0F
            if (opcode == 0x8) return null // Close frame

            val b1 = input.read()
            if (b1 == -1) return null
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val hi = input.read(); val lo = input.read()
                if (hi == -1 || lo == -1) return null
                len = ((hi shl 8) or lo).toLong()
            } else if (len == 127L) {
                len = 0L
                for (i in 0 until 8) {
                    val v = input.read()
                    if (v == -1) return null
                    len = (len shl 8) or v.toLong()
                }
            }

            val mask = if (masked) ByteArray(4).also { if (!readFully(input, it)) return null } else null
            if (len < 0L || len > 16L * 1024L * 1024L) return null
            val data = ByteArray(len.toInt())
            if (!readFully(input, data)) return null
            if (mask != null) {
                for (i in data.indices) {
                    data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }
            if (opcode == 0x9) { // Ping -> Pong
                synchronized(writeLock) {
                    runCatching {
                        output.write(0x8A)
                        output.write(0)
                        output.flush()
                    }
                }
                return readTextFrame(input)
            }
            return String(data, Charsets.UTF_8)
        }

        private fun readFully(input: InputStream, buf: ByteArray): Boolean {
            var offset = 0
            while (offset < buf.size) {
                val read = input.read(buf, offset, buf.size - offset)
                if (read <= 0) return false
                offset += read
            }
            return true
        }

        fun close() {
            runCatching { socket.close() }
        }
    }
}
