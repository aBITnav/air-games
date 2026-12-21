// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.Socket

class HttpServerIntegrationTest {

    private lateinit var tracker: ChunkTracker
    private lateinit var wsServer: WsServer
    private lateinit var httpServer: HttpServer
    private lateinit var tempApk: File
    private lateinit var apkBytes: ByteArray

    @Before
    fun setUp() {
        tracker = ChunkTracker()
        val gameJs = "console.log('airmesh');".toByteArray()
        val indexHtml = "<html><body>Sketch</body></html>".toByteArray()
        tracker.registerFiles(
            id = "sketch",
            name = "Sketch Rush",
            version = "1.0.0",
            files = mapOf("index.html" to indexHtml, "game.js" to gameJs)
        )

        apkBytes = ByteArray(150_000) { i -> ((i * 13 + 5) and 0xFF).toByte() }
        tempApk = File.createTempFile("airgames-test-", ".apk")
        tempApk.writeBytes(apkBytes)

        wsServer = WsServer(port = 0, chunkTracker = tracker)
        wsServer.start()

        httpServer = HttpServer(
            port = 0,
            chunkTracker = tracker,
            wsServer = wsServer,
            assetLoader = { path ->
                if (path == "airmesh/index.html") "<html>Portal</html>".toByteArray() else null
            },
            apkFileProvider = { tempApk },
            infoProvider = {
                HttpServer.InfoSnapshot(
                    hostName = "TestHost",
                    version = "4.0.0",
                    ips = listOf("192.168.49.1"),
                    wsPort = wsServer.boundPort,
                    httpPort = 0
                )
            }
        )
        httpServer.start()
    }

    @After
    fun tearDown() {
        httpServer.stop()
        wsServer.stop()
        tempApk.delete()
    }

    @Test
    fun servesInfoGamesAndRoomLifecycleOverLocalhost() {
        assertTrue(httpServer.boundPort > 0)

        val info = sendRawHttp("GET", "/api/info")
        assertEquals(200, info.status)
        val infoText = info.bodyString()
        assertTrue(infoText.contains("\"hostName\":\"TestHost\""))
        assertTrue(infoText.contains("\"wsPort\":${wsServer.boundPort}"))
        assertTrue(infoText.contains("\"httpPort\":${httpServer.boundPort}"))

        val games = sendRawHttp("GET", "/api/games")
        assertEquals(200, games.status)
        assertTrue(games.bodyString().contains("\"id\":\"sketch\""))

        val created = sendRawHttp(
            "POST",
            "/api/rooms",
            body = """{"gameId":"sketch","title":"Cabin 14","hostName":"Pilot","maxPlayers":6}"""
        )
        assertEquals(201, created.status)
        assertTrue(created.bodyString().contains("\"title\":\"Cabin 14\""))

        val rooms = sendRawHttp("GET", "/api/rooms")
        assertEquals(200, rooms.status)
        assertTrue(rooms.bodyString().contains("\"gameId\":\"sketch\""))
        assertTrue(rooms.bodyString().contains("\"title\":\"Cabin 14\""))
    }

    @Test
    fun servesCartridgeManifestChunksAndPeerSwarmApi() {
        val manifest = sendRawHttp("GET", "/api/cartridge/sketch/manifest.json")
        assertEquals(200, manifest.status)
        assertTrue(manifest.bodyString().contains("\"id\":\"sketch\""))

        val chunk0 = sendRawHttp("GET", "/api/cartridge/sketch/chunk/0")
        assertEquals(200, chunk0.status)
        val expectedMeta = tracker.getChunk("sketch", 0)!!
        assertEquals(expectedMeta.first.sha256, chunk0.headers["x-chunk-sha256"])
        assertEquals(expectedMeta.first.crc32.toString(), chunk0.headers["x-chunk-crc32"])
        assertArrayEquals(expectedMeta.second, chunk0.body)

        val postPeer = sendRawHttp(
            "POST",
            "/api/peers/sketch",
            body = """{"peerId":"guest-1","ip":"192.168.49.22","httpPort":8082,"webrtcCapable":true,"have":[0]}"""
        )
        assertEquals(200, postPeer.status)
        // POST excludes self (guest-1) from returned peer list
        assertTrue(postPeer.bodyString().contains("\"cartridgeId\":\"sketch\""))

        val getPeers = sendRawHttp("GET", "/api/peers/sketch")
        assertEquals(200, getPeers.status)
        assertTrue(getPeers.bodyString().contains("\"peerId\":\"guest-1\""))
        assertTrue(getPeers.bodyString().contains("\"httpPort\":8082"))
    }

    @Test
    fun apkEndpointSupportsHeadRange206AndOutOfRange416() {
        val head = sendRawHttp("HEAD", "/download/AirGames.apk")
        assertEquals(200, head.status)
        assertEquals("bytes", head.headers["accept-ranges"])
        assertEquals(apkBytes.size.toString(), head.headers["content-length"])
        assertEquals(0, head.body.size)

        val partial = sendRawHttp("GET", "/download/AirGames.apk", headers = mapOf("Range" to "bytes=0-99"))
        assertEquals(206, partial.status)
        assertEquals("bytes 0-99/${apkBytes.size}", partial.headers["content-range"])
        assertEquals("100", partial.headers["content-length"])
        assertArrayEquals(apkBytes.copyOfRange(0, 100), partial.body)

        val fullGet = sendRawHttp("GET", "/download/AirGames.apk")
        assertEquals(200, fullGet.status)
        assertArrayEquals(apkBytes, fullGet.body)

        val badRange = sendRawHttp(
            "GET",
            "/download/AirGames.apk",
            headers = mapOf("Range" to "bytes=${apkBytes.size + 10}-${apkBytes.size + 20}")
        )
        assertEquals(416, badRange.status)
        assertEquals("bytes */${apkBytes.size}", badRange.headers["content-range"])
    }

    @Test
    fun rejectsPathTraversalAndServesValidGameAssets() {
        val valid = sendRawHttp("GET", "/games/sketch/index.html")
        assertEquals(200, valid.status)
        assertTrue(valid.bodyString().contains("Sketch"))

        val traversalPaths = listOf(
            "/games/sketch/../portal.js",
            "/games/sketch/%2e%2e/secret",
            "/games/sketch/%2E%2E/%2E%2E/etc/passwd",
            "/games/../sketch/index.html",
            "/games/sketch/sub\\..\\secret"
        )
        for (p in traversalPaths) {
            val resp = sendRawHttp("GET", p)
            assertEquals("Expected 403 Forbidden for traversal path $p", 403, resp.status)
        }
    }

    @Test
    fun prioritizesHotspotAndWifiInterfacesBeforeCellularAndVpn() {
        val pairs = listOf(
            "tun0" to "10.8.0.2",
            "rmnet_data0" to "100.64.1.5",
            "v4-rmnet_data1" to "192.0.0.4",
            "wlan0" to "192.168.1.44",
            "swlan0" to "192.168.43.1",
            "ap0" to "192.168.49.1",
            "eth0" to "172.16.0.10"
        )
        val sorted = HttpServer.prioritizeInterfacePairs(pairs)
        assertEquals(
            listOf(
                "192.168.49.1", // ap0
                "192.168.43.1", // swlan0
                "192.168.1.44", // wlan0
                "172.16.0.10",  // eth0
                "100.64.1.5",   // rmnet_data0
                "10.8.0.2",     // tun0
                "192.0.0.4"     // v4-rmnet_data1
            ),
            sorted
        )
    }

    private data class HttpResp(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray
    ) {
        fun bodyString(): String = String(body, Charsets.UTF_8)
    }

    private fun sendRawHttp(
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null
    ): HttpResp {
        val bodyBytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        Socket("127.0.0.1", httpServer.boundPort).use { sock ->
            sock.soTimeout = 5000
            val out = sock.getOutputStream()
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${httpServer.boundPort}\r\n")
                append("Connection: close\r\n")
                if (body != null) {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                for ((k, v) in headers) {
                    append("$k: $v\r\n")
                }
                append("\r\n")
            }
            out.write(req.toByteArray(Charsets.US_ASCII))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()

            val inp = sock.getInputStream()
            val rawHeader = readUntilHeaderEnd(inp)
            val lines = String(rawHeader, Charsets.ISO_8859_1).split("\r\n")
            val statusParts = lines[0].split(" ")
            val status = statusParts[1].toInt()
            val respHeaders = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val l = lines[i]
                if (l.isEmpty()) break
                val c = l.indexOf(':')
                if (c > 0) {
                    respHeaders[l.substring(0, c).trim().lowercase()] = l.substring(c + 1).trim()
                }
            }

            val contentLen = respHeaders["content-length"]?.toIntOrNull()
            val respBody = if (method == "HEAD") {
                ByteArray(0)
            } else if (contentLen != null) {
                readNBytes(inp, contentLen)
            } else {
                inp.readBytes()
            }
            return HttpResp(status, respHeaders, respBody)
        }
    }

    private fun readUntilHeaderEnd(inp: InputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = inp.read()
            assertTrue("Unexpected EOF reading HTTP headers", b >= 0)
            baos.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return baos.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
        }
    }

    private fun readNBytes(inp: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = inp.read(buf, off, n - off)
            assertTrue("Unexpected EOF reading HTTP body ($off/$n)", r >= 0)
            off += r
        }
        return buf
    }
}
