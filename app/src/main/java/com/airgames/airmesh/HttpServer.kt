// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Pure-Kotlin HTTP/1.1 embedded server (`:8080` by default, supports `port = 0` for JVM tests).
 * Uses raw `BufferedInputStream` byte framing (never `BufferedReader`), supports `Accept-Ranges: bytes`
 * (`206` / `416` / `HEAD`) with 64 KB buffered streaming for `/download/AirGames.apk`, strict path-traversal
 * rejection on `/games/<id>/<path>`, cartridge manifests/chunks, P2P swarm peer directory, and static assets.
 */
class HttpServer(
    private val port: Int = DEFAULT_PORT,
    private val chunkTracker: ChunkTracker = ChunkTracker(),
    private val wsServer: WsServer? = null,
    private val assetLoader: (String) -> ByteArray? = { null },
    private val apkFileProvider: () -> File? = { null },
    private val infoProvider: () -> InfoSnapshot = { InfoSnapshot() }
) {

    companion object {
        const val DEFAULT_PORT = 8080
        private const val STREAM_BUF_SIZE = 65536
        private const val MAX_HEADER_BYTES = 65536
        private const val MAX_BODY_BYTES = 2_097_152L

        private val TRAVERSAL_REGEX = Regex("""(^|[\\/])\.\.([\\/]|$)|%2e%2e|%5c|\\""", RegexOption.IGNORE_CASE)

        /**
         * Validates and normalizes a relative URL path, strictly rejecting `..`, `%2e%2e`, `\`, `%5c`, and null bytes.
         * Returns `null` if the path attempts traversal or invalid escaping.
         */
        fun sanitizeRelativePath(rawPath: String): String? {
            if (rawPath.indexOf('\u0000') >= 0) return null
            if (TRAVERSAL_REGEX.containsMatchIn(rawPath)) return null

            val decoded = try {
                URLDecoder.decode(rawPath, "UTF-8")
            } catch (_: Exception) {
                return null
            }
            if (decoded.indexOf('\u0000') >= 0) return null
            if (TRAVERSAL_REGEX.containsMatchIn(decoded)) return null
            if (decoded.startsWith("/")) return null

            val segments = decoded.split('/')
            val clean = ArrayList<String>(segments.size)
            for (seg in segments) {
                if (seg.isEmpty() || seg == ".") continue
                if (seg == ".." || seg.contains('\\')) return null
                clean.add(seg)
            }
            return clean.joinToString("/")
        }

        internal sealed class ParsedRange {
            data class Slice(val start: Long, val end: Long) : ParsedRange()
            object Unsatisfiable : ParsedRange()
        }

        internal fun parseByteRange(rangeHeader: String, totalLength: Long): ParsedRange {
            if (totalLength <= 0L) return ParsedRange.Unsatisfiable
            val trimmed = rangeHeader.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) return ParsedRange.Unsatisfiable
            val spec = trimmed.substring(6).trim()
            if (spec.isEmpty() || spec.contains(',')) return ParsedRange.Unsatisfiable
            val dash = spec.indexOf('-')
            if (dash < 0) return ParsedRange.Unsatisfiable

            val left = spec.substring(0, dash).trim()
            val right = spec.substring(dash + 1).trim()

            return if (left.isEmpty()) {
                val suffixLen = right.toLongOrNull() ?: return ParsedRange.Unsatisfiable
                if (suffixLen <= 0L) return ParsedRange.Unsatisfiable
                val start = maxOf(0L, totalLength - suffixLen)
                ParsedRange.Slice(start, totalLength - 1L)
            } else {
                val start = left.toLongOrNull() ?: return ParsedRange.Unsatisfiable
                if (start < 0L || start >= totalLength) return ParsedRange.Unsatisfiable
                val end = if (right.isEmpty()) {
                    totalLength - 1L
                } else {
                    val reqEnd = right.toLongOrNull() ?: return ParsedRange.Unsatisfiable
                    if (reqEnd < start) return ParsedRange.Unsatisfiable
                    minOf(reqEnd, totalLength - 1L)
                }
                ParsedRange.Slice(start, end)
            }
        }

        /** Pure-Kotlin interface IP ranking helper (unit-tested on JVM). */
        fun prioritizeInterfacePairs(pairs: List<Pair<String, String>>): List<String> {
            fun rank(ifName: String): Int {
                val n = ifName.lowercase()
                return when {
                    n.startsWith("ap") || n.startsWith("softap") -> 0
                    n.startsWith("swlan") -> 1
                    n.startsWith("wlan") -> 2
                    n.startsWith("p2p") -> 3
                    n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("tun") || n.startsWith("v4-") || n.startsWith("ppp") -> 9
                    else -> 5
                }
            }
            return pairs
                .sortedWith(compareBy<Pair<String, String>> { rank(it.first) }.thenBy { it.first }.thenBy { it.second })
                .map { it.second }
                .distinct()
        }

        /** Returns local IPv4 addresses sorted by hotspot/Wi-Fi priority (`ap*`, `swlan*`, `wlan*`, `p2p*` before `rmnet*`/`tun*`). */
        fun prioritizedIps(): List<String> {
            val pairs = ArrayList<Pair<String, String>>()
            try {
                val nis = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                for (ni in nis) {
                    if (!ni.isUp || ni.isLoopback) continue
                    val name = ni.name?.lowercase() ?: ""
                    for (addr in ni.inetAddresses) {
                        if (addr is Inet4Address) {
                            val ip = addr.hostAddress ?: continue
                            pairs.add(name to ip)
                        }
                    }
                }
            } catch (_: Exception) {}
            return prioritizeInterfacePairs(pairs)
        }
    }

    data class InfoSnapshot(
        val hostName: String = "AirMesh Host",
        val version: String = "4.0.0",
        val ips: List<String> = emptyList(),
        val wsPort: Int = WsServer.DEFAULT_PORT,
        val httpPort: Int = DEFAULT_PORT,
        val peerChunkPort: Int = PeerChunkServer.DEFAULT_PORT,
        val relayOnly: Boolean = false
    )

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    @Volatile var boundPort: Int = port
        private set

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        serverSocket = ss
        boundPort = ss.localPort

        acceptThread = thread(name = "airmesh-http-accept", isDaemon = true) {
            while (running.get()) {
                try {
                    val sock = ss.accept()
                    sock.tcpNoDelay = true
                    sock.soTimeout = 15_000
                    activeSockets.add(sock)
                    thread(name = "airmesh-http-client", isDaemon = true) {
                        try {
                            handleClient(sock)
                        } catch (_: Exception) {
                        } finally {
                            activeSockets.remove(sock)
                            try { sock.close() } catch (_: Exception) {}
                        }
                    }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        for (s in activeSockets) {
            try { s.close() } catch (_: Exception) {}
        }
        activeSockets.clear()
    }

    private fun handleClient(sock: Socket) {
        val input = BufferedInputStream(sock.getInputStream(), 8192)
        val out = sock.getOutputStream()

        val rawHeaders = WsServer.readHeaderBlock(input, MAX_HEADER_BYTES)
        if (rawHeaders.isEmpty()) return

        val headerText = String(rawHeaders, Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty()) return
        val parts = lines[0].split(" ")
        if (parts.size < 2) {
            sendJsonError(out, 400, "Bad Request", "Malformed request line")
            return
        }

        val method = parts[0].uppercase()
        val fullTarget = parts[1]

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }

        val rawContentLength = headers["content-length"]
        val contentLength = if (rawContentLength == null) {
            0L
        } else {
            rawContentLength.trim().toLongOrNull() ?: run {
                sendJsonError(out, 400, "Bad Request", "Invalid Content-Length")
                return
            }
        }
        if (contentLength < 0L) {
            sendJsonError(out, 400, "Bad Request", "Negative Content-Length")
            return
        }
        if (contentLength > MAX_BODY_BYTES) {
            sendJsonError(out, 413, "Payload Too Large", "Request body exceeds limit")
            return
        }
        val body = if (contentLength > 0L) WsServer.readExact(input, contentLength.toInt()) else ByteArray(0)

        val qIdx = fullTarget.indexOf('?')
        val rawPath = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
        val rawQuery = if (qIdx >= 0) fullTarget.substring(qIdx + 1) else ""
        val query = parseQuery(rawQuery)
        val remoteIp = sock.inetAddress?.hostAddress ?: "127.0.0.1"

        routeRequest(method, rawPath, query, headers, body, remoteIp, out)
    }

    private fun routeRequest(
        method: String,
        rawPath: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        body: ByteArray,
        remoteIp: String,
        out: OutputStream
    ) {
        if (method == "OPTIONS") {
            sendHeadersOnly(out, 204, "No Content", emptyMap())
            return
        }

        // Static AirMesh Portal assets
        when (rawPath) {
            "/", "/index.html" -> {
                serveAsset(out, "airmesh/index.html", "text/html; charset=utf-8", "no-cache", headOnly = method == "HEAD")
                return
            }
            "/portal.js" -> {
                serveAsset(out, "airmesh/portal.js", "application/javascript; charset=utf-8", "no-cache", headOnly = method == "HEAD")
                return
            }
            "/p2p-swarm.js" -> {
                serveAsset(out, "airmesh/p2p-swarm.js", "application/javascript; charset=utf-8", "no-cache", headOnly = method == "HEAD")
                return
            }
            "/style.css" -> {
                serveAsset(out, "airmesh/style.css", "text/css; charset=utf-8", "no-cache", headOnly = method == "HEAD")
                return
            }
            "/party-common.js" -> {
                serveAsset(out, "airmesh/party-common.js", "application/javascript; charset=utf-8", "no-cache", headOnly = method == "HEAD")
                return
            }
            "/party-common.css" -> {
                serveAsset(out, "airmesh/party-common.css", "text/css; charset=utf-8", "no-cache", headOnly = method == "HEAD")
                return
            }
            "/download/AirGames.apk" -> {
                if (method != "GET" && method != "HEAD") {
                    sendJsonError(out, 405, "Method Not Allowed", "Method not allowed")
                    return
                }
                serveApkDownload(out, headers["range"], headOnly = method == "HEAD")
                return
            }
            "/api/info" -> {
                val info = infoProvider()
                val stats = chunkTracker.getStats()
                val json = AirJson.stringify(
                    linkedMapOf(
                        "hostName" to info.hostName,
                        "version" to info.version,
                        "ips" to info.ips,
                        "wsPort" to (wsServer?.boundPort ?: info.wsPort),
                        "httpPort" to boundPort,
                        "peerChunkPort" to info.peerChunkPort,
                        "relayOnly" to (wsServer?.relayOnly ?: info.relayOnly),
                        "connectedPeers" to maxOf(wsServer?.connectedPeerCount() ?: 0, stats.totalPeers),
                        "activeRooms" to (wsServer?.activeRoomCount() ?: 0),
                        "swarmStats" to linkedMapOf(
                            "totalBytesUploaded" to stats.totalBytesUploaded,
                            "totalChunksServed" to stats.totalChunksServed,
                            "cachedCartridges" to stats.cachedCartridges
                        )
                    )
                )
                sendBytes(out, 200, "OK", "application/json; charset=utf-8", "no-cache", json.toByteArray(Charsets.UTF_8))
                return
            }
            "/api/games" -> {
                val games = chunkTracker.listManifests().map { m ->
                    linkedMapOf(
                        "id" to m.id,
                        "name" to m.name,
                        "version" to m.version,
                        "entry" to m.entry,
                        "totalBytes" to m.totalBytes,
                        "chunkSize" to m.chunkSize,
                        "chunkCount" to m.chunks.size,
                        "tagline" to m.tagline,
                        "category" to m.category,
                        "minPlayers" to m.minPlayers,
                        "maxPlayers" to m.maxPlayers
                    )
                }
                val json = AirJson.stringify(linkedMapOf("games" to games))
                sendBytes(out, 200, "OK", "application/json; charset=utf-8", "no-cache", json.toByteArray(Charsets.UTF_8))
                return
            }
            "/api/rooms" -> {
                if (method == "GET") {
                    val rooms = wsServer?.listRoomsSnapshot() ?: emptyList()
                    val json = AirJson.stringify(linkedMapOf("rooms" to rooms))
                    sendBytes(out, 200, "OK", "application/json; charset=utf-8", "no-cache", json.toByteArray(Charsets.UTF_8))
                    return
                }
                if (method == "POST") {
                    val ws = wsServer
                    if (ws == null) {
                        sendJsonError(out, 503, "Service Unavailable", "WebSocket room server unavailable")
                        return
                    }
                    val req = try {
                        AirJson.parseObject(String(body, Charsets.UTF_8))
                    } catch (_: Exception) {
                        sendJsonError(out, 400, "Bad Request", "Invalid JSON body")
                        return
                    }
                    val gameId = (req["gameId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    if (gameId == null) {
                        sendJsonError(out, 400, "Bad Request", "Missing gameId")
                        return
                    }
                    val room = ws.createRoomFromHttp(
                        gameId = gameId,
                        title = req["title"] as? String,
                        hostName = req["hostName"] as? String,
                        maxPlayers = (req["maxPlayers"] as? Number)?.toInt()
                    )
                    val json = AirJson.stringify(linkedMapOf("room" to room))
                    sendBytes(out, 201, "Created", "application/json; charset=utf-8", "no-cache", json.toByteArray(Charsets.UTF_8))
                    return
                }
                sendJsonError(out, 405, "Method Not Allowed", "Method not allowed")
                return
            }
        }

        // /api/cartridge/<id>/manifest.json or /api/cartridge/<id>/chunk/<index>
        if (rawPath.startsWith("/api/cartridge/")) {
            val rest = rawPath.removePrefix("/api/cartridge/")
            val slash = rest.indexOf('/')
            if (slash <= 0) {
                sendJsonError(out, 404, "Not Found", "Cartridge not found")
                return
            }
            val id = rest.substring(0, slash)
            val tail = rest.substring(slash + 1)
            if (tail == "manifest.json") {
                val json = chunkTracker.getManifestJson(id)
                if (json == null) {
                    sendJsonError(out, 404, "Not Found", "Manifest not found")
                } else {
                    sendBytes(out, 200, "OK", "application/json; charset=utf-8", "no-cache", json.toByteArray(Charsets.UTF_8))
                }
                return
            }
            if (tail.startsWith("chunk/")) {
                val idx = tail.removePrefix("chunk/").toIntOrNull()
                val pair = if (idx != null) chunkTracker.getChunk(id, idx) else null
                if (pair == null) {
                    sendJsonError(out, 404, "Not Found", "Chunk not found")
                } else {
                    val (meta, chunkBytes) = pair
                    chunkTracker.recordChunkServed(chunkBytes.size)
                    sendBytes(
                        out = out,
                        status = 200,
                        reason = "OK",
                        contentType = "application/octet-stream",
                        cacheControl = "public, max-age=3600",
                        bytes = chunkBytes,
                        extraHeaders = mapOf(
                            "X-Chunk-Sha256" to meta.sha256,
                            "X-Chunk-Crc32" to meta.crc32.toString()
                        )
                    )
                }
                return
            }
        }

        // /api/peers/<id>
        if (rawPath.startsWith("/api/peers/")) {
            val id = rawPath.removePrefix("/api/peers/").trim('/')
            if (id.isEmpty() || id.contains('/')) {
                sendJsonError(out, 400, "Bad Request", "Invalid cartridge id")
                return
            }
            if (method == "GET") {
                val plan = chunkTracker.getSwarmPlan(id, excludePeerId = query["exclude"])
                sendBytes(out, 200, "OK", "application/json; charset=utf-8", "no-cache", plan.toJson().toByteArray(Charsets.UTF_8))
                return
            }
            if (method == "POST") {
                val req = try {
                    AirJson.parseObject(String(body, Charsets.UTF_8))
                } catch (_: Exception) {
                    sendJsonError(out, 400, "Bad Request", "Invalid JSON body")
                    return
                }
                val peerId = (req["peerId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                if (peerId == null) {
                    sendJsonError(out, 400, "Bad Request", "Missing peerId")
                    return
                }
                @Suppress("UNCHECKED_CAST")
                val have = (req["have"] as? List<Any?> ?: emptyList()).mapNotNull { (it as? Number)?.toInt() }
                val ip = (req["ip"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: remoteIp
                val httpPort = (req["httpPort"] as? Number)?.toInt()
                val webrtc = (req["webrtcCapable"] as? Boolean) ?: true
                val uploaded = (req["bytesUploaded"] as? Number)?.toLong() ?: 0L
                chunkTracker.announcePeer(peerId, ip, id, have, webrtc, httpPort, uploaded)
                val plan = chunkTracker.getSwarmPlan(id, excludePeerId = peerId)
                sendBytes(out, 200, "OK", "application/json; charset=utf-8", "no-cache", plan.toJson().toByteArray(Charsets.UTF_8))
                return
            }
            sendJsonError(out, 405, "Method Not Allowed", "Method not allowed")
            return
        }

        // /games/<id>/<path> (strict traversal rejection!)
        if (rawPath.startsWith("/games/")) {
            val rest = rawPath.removePrefix("/games/")
            if (TRAVERSAL_REGEX.containsMatchIn(rest)) {
                sendJsonError(out, 403, "Forbidden", "Path traversal rejected")
                return
            }
            val slash = rest.indexOf('/')
            val rawId = if (slash >= 0) rest.substring(0, slash) else rest
            val rawRel = if (slash >= 0) rest.substring(slash + 1) else "index.html"
            val safeId = sanitizeRelativePath(rawId)
            val safeRel = if (rawRel.isEmpty()) "index.html" else sanitizeRelativePath(rawRel)
            if (safeId.isNullOrEmpty() || safeId.contains('/') || safeRel == null) {
                sendJsonError(out, 403, "Forbidden", "Invalid game path")
                return
            }

            val fromTracker = chunkTracker.getFile(safeId, safeRel)
            if (fromTracker != null) {
                sendBytes(
                    out = out,
                    status = 200,
                    reason = "OK",
                    contentType = fromTracker.first,
                    cacheControl = "no-cache",
                    bytes = if (method == "HEAD") ByteArray(0) else fromTracker.second,
                    overrideContentLength = fromTracker.second.size.toLong()
                )
                return
            }

            val assetPath = "airmesh/games/$safeId/$safeRel"
            serveAsset(out, assetPath, ChunkTracker.guessMime(safeRel), "no-cache", headOnly = method == "HEAD")
            return
        }

        sendJsonError(out, 404, "Not Found", "Resource not found: $rawPath")
    }

    private fun serveAsset(
        out: OutputStream,
        assetPath: String,
        contentType: String,
        cacheControl: String,
        headOnly: Boolean
    ) {
        val bytes = assetLoader(assetPath)
        if (bytes == null) {
            sendJsonError(out, 404, "Not Found", "Asset not found: $assetPath")
            return
        }
        sendBytes(
            out = out,
            status = 200,
            reason = "OK",
            contentType = contentType,
            cacheControl = cacheControl,
            bytes = if (headOnly) ByteArray(0) else bytes,
            overrideContentLength = bytes.size.toLong()
        )
    }

    private fun serveApkDownload(out: OutputStream, rangeHeader: String?, headOnly: Boolean) {
        val apkFile = apkFileProvider()
        if (apkFile == null || !apkFile.exists() || !apkFile.isFile) {
            sendJsonError(out, 404, "Not Found", "APK unavailable")
            return
        }
        val total = apkFile.length()
        val extra = linkedMapOf(
            "Accept-Ranges" to "bytes",
            "Content-Disposition" to "attachment; filename=\"AirGames.apk\""
        )

        var start = 0L
        var end = total - 1L
        var status = 200
        var reason = "OK"

        if (!rangeHeader.isNullOrBlank()) {
            when (val parsed = parseByteRange(rangeHeader, total)) {
                is ParsedRange.Unsatisfiable -> {
                    sendHeadersOnly(
                        out, 416, "Range Not Satisfiable",
                        mapOf("Content-Range" to "bytes */$total", "Accept-Ranges" to "bytes")
                    )
                    return
                }
                is ParsedRange.Slice -> {
                    start = parsed.start
                    end = parsed.end
                    status = 206
                    reason = "Partial Content"
                    extra["Content-Range"] = "bytes $start-$end/$total"
                }
            }
        }

        val length = if (total == 0L) 0L else (end - start + 1L)
        val hdr = buildHeaderString(status, reason, "application/vnd.android.package-archive", "no-cache", length, extra)
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        if (headOnly || length == 0L) {
            out.flush()
            return
        }

        FileInputStream(apkFile).use { fis ->
            skipFully(fis, start)
            val buf = ByteArray(STREAM_BUF_SIZE)
            var remaining = length
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = fis.read(buf, 0, toRead)
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
        out.flush()
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (input.read() < 0) break
                remaining--
            }
        }
    }

    private fun sendJsonError(out: OutputStream, status: Int, reason: String, message: String) {
        val body = AirJson.stringify(linkedMapOf("error" to message)).toByteArray(Charsets.UTF_8)
        sendBytes(out, status, reason, "application/json; charset=utf-8", "no-cache", body)
    }

    private fun sendHeadersOnly(
        out: OutputStream,
        status: Int,
        reason: String,
        extraHeaders: Map<String, String>
    ) {
        val hdr = buildHeaderString(status, reason, "text/plain; charset=utf-8", "no-cache", 0L, extraHeaders)
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    private fun sendBytes(
        out: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        cacheControl: String,
        bytes: ByteArray,
        overrideContentLength: Long = bytes.size.toLong(),
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val hdr = buildHeaderString(status, reason, contentType, cacheControl, overrideContentLength, extraHeaders)
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun buildHeaderString(
        status: Int,
        reason: String,
        contentType: String,
        cacheControl: String,
        contentLength: Long,
        extraHeaders: Map<String, String>
    ): String = buildString {
        append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
        append("Content-Type: ").append(contentType).append("\r\n")
        append("Content-Length: ").append(contentLength).append("\r\n")
        append("Cache-Control: ").append(cacheControl).append("\r\n")
        append("Access-Control-Allow-Origin: *\r\n")
        append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
        append("Access-Control-Allow-Headers: Content-Type, Range\r\n")
        append("Connection: close\r\n")
        for ((k, v) in extraHeaders) {
            append(k).append(": ").append(v).append("\r\n")
        }
        append("\r\n")
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            val v = if (eq >= 0) pair.substring(eq + 1) else ""
            try {
                out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
            } catch (_: Exception) {}
        }
        return out
    }
}
