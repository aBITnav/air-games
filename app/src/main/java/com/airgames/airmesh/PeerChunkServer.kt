// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Lightweight read-only HTTP chunk mirror on `:8082` (supports `port = 0` for JVM tests)
 * with CORS headers for native-app peers sharing downloaded cartridges over LAN HTTP.
 */
class PeerChunkServer(
    private val port: Int = DEFAULT_PORT,
    private val chunkTracker: ChunkTracker = ChunkTracker()
) {

    companion object {
        const val DEFAULT_PORT = 8082
        private const val MAX_HEADER_BYTES = 32768
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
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

        thread(name = "airmesh-peer-chunk-accept", isDaemon = true) {
            while (running.get()) {
                try {
                    val sock = ss.accept()
                    sock.tcpNoDelay = true
                    sock.soTimeout = 10_000
                    activeSockets.add(sock)
                    thread(name = "airmesh-peer-chunk-client", isDaemon = true) {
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
        val input = BufferedInputStream(sock.getInputStream(), 4096)
        val out = sock.getOutputStream()

        val rawHeaders = WsServer.readHeaderBlock(input, MAX_HEADER_BYTES)
        if (rawHeaders.isEmpty()) return
        val lines = String(rawHeaders, Charsets.ISO_8859_1).split("\r\n")
        if (lines.isEmpty()) return
        val parts = lines[0].split(" ")
        if (parts.size < 2) {
            sendResponse(out, 400, "Bad Request", "application/json; charset=utf-8", "no-cache", """{"error":"Bad Request"}""".toByteArray())
            return
        }

        val method = parts[0].uppercase()
        val fullTarget = parts[1]
        val path = fullTarget.substringBefore('?')

        if (method == "OPTIONS") {
            sendResponse(out, 204, "No Content", "text/plain; charset=utf-8", "no-cache", ByteArray(0))
            return
        }
        if (method != "GET" && method != "HEAD") {
            sendResponse(out, 405, "Method Not Allowed", "application/json; charset=utf-8", "no-cache", """{"error":"Read-only mirror"}""".toByteArray())
            return
        }

        if (path.startsWith("/manifest/")) {
            val id = path.removePrefix("/manifest/").trim('/')
            val json = if (id.isNotEmpty() && !id.contains('/')) chunkTracker.getManifestJson(id) else null
            if (json == null) {
                sendResponse(out, 404, "Not Found", "application/json; charset=utf-8", "no-cache", """{"error":"Manifest not found"}""".toByteArray())
            } else {
                val bytes = json.toByteArray(Charsets.UTF_8)
                sendResponse(out, 200, "OK", "application/json; charset=utf-8", "no-cache", if (method == "HEAD") ByteArray(0) else bytes, overrideLen = bytes.size)
            }
            return
        }

        if (path.startsWith("/chunk/")) {
            val segs = path.removePrefix("/chunk/").split('/')
            if (segs.size == 2) {
                val id = segs[0]
                val idx = segs[1].toIntOrNull()
                val pair = if (idx != null) chunkTracker.getChunk(id, idx) else null
                if (pair != null) {
                    val (meta, bytes) = pair
                    if (method == "GET") chunkTracker.recordChunkServed(bytes.size)
                    sendResponse(
                        out = out,
                        status = 200,
                        reason = "OK",
                        contentType = "application/octet-stream",
                        cacheControl = "public, max-age=3600",
                        body = if (method == "HEAD") ByteArray(0) else bytes,
                        overrideLen = bytes.size,
                        extraHeaders = mapOf(
                            "X-Chunk-Sha256" to meta.sha256,
                            "X-Chunk-Crc32" to meta.crc32.toString()
                        )
                    )
                    return
                }
            }
            sendResponse(out, 404, "Not Found", "application/json; charset=utf-8", "no-cache", """{"error":"Chunk not found"}""".toByteArray())
            return
        }

        sendResponse(out, 404, "Not Found", "application/json; charset=utf-8", "no-cache", """{"error":"Not found"}""".toByteArray())
    }

    private fun sendResponse(
        out: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        cacheControl: String,
        body: ByteArray,
        overrideLen: Int = body.size,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val hdr = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(overrideLen).append("\r\n")
            append("Cache-Control: ").append(cacheControl).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type\r\n")
            append("Connection: close\r\n")
            for ((k, v) in extraHeaders) append(k).append(": ").append(v).append("\r\n")
            append("\r\n")
        }
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }
}
