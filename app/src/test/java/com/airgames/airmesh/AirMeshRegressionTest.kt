// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AirMeshRegressionTest {

    @Test
    fun httpAndPeerChunkServersSwallowBrokenAndTruncatedSocketsWithoutUncaughtThreadExceptions() {
        val tracker = ChunkTracker()
        tracker.registerBytes("big", "Big Cart", bytes = ByteArray(150_000) { (it and 0xFF).toByte() })
        val tempApk = File.createTempFile("airmesh-reg-", ".apk")
        tempApk.writeBytes(ByteArray(1_000_000) { (it and 0xFF).toByte() })

        val uncaught = ConcurrentLinkedQueue<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (t.name.startsWith("airmesh-")) {
                uncaught.add(e)
            } else {
                prevHandler?.uncaughtException(t, e)
            }
        }

        val http = HttpServer(port = 0, chunkTracker = tracker, apkFileProvider = { tempApk })
        val pcs = PeerChunkServer(port = 0, chunkTracker = tracker)
        http.start()
        pcs.start()
        try {
            // 1. Truncated POST body -> EOFException in WsServer.readExact
            Socket("127.0.0.1", http.boundPort).use { s ->
                s.getOutputStream().write(
                    "POST /api/rooms HTTP/1.1\r\nHost: localhost\r\nContent-Length: 500\r\n\r\n{\"a\":1".toByteArray()
                )
                s.getOutputStream().flush()
            }
            // 2. Client aborts mid-APK download -> Broken pipe in serveApkDownload
            Socket("127.0.0.1", http.boundPort).use { s ->
                s.getOutputStream().write("GET /download/AirGames.apk HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                s.getInputStream().read()
            }
            // 3. PeerChunkServer client aborts mid-chunk
            Socket("127.0.0.1", pcs.boundPort).use { s ->
                s.getOutputStream().write("GET /chunk/big/0 HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                s.getInputStream().read()
            }

            Thread.sleep(300)
            assertEquals(
                "Server worker threads must catch socket I/O exceptions instead of crashing via UncaughtExceptionHandler: $uncaught",
                0,
                uncaught.size
            )
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
            http.stop()
            pcs.stop()
            tempApk.delete()
        }
    }

    @Test
    fun wsServerRejectsPeerIdTruncationCollisionInHello() {
        val ws = WsServer(port = 0, chunkTracker = ChunkTracker())
        ws.start()
        try {
            val id32 = "p_" + "a".repeat(30)
            val id39 = id32 + "_hijack"
            val c1 = SimpleWsClient("127.0.0.1", ws.boundPort)
            val c2 = SimpleWsClient("127.0.0.1", ws.boundPort)
            try {
                c1.sendText("""{"type":"hello","peerId":"$id32","name":"Legit"}""")
                val w1 = c1.readUntil { it.contains("\"type\":\"welcome\"") }
                assertTrue(w1.contains("\"peerId\":\"$id32\""))

                c2.sendText("""{"type":"hello","peerId":"$id39","name":"Impostor"}""")
                val w2 = c2.readUntil { it.contains("\"type\":\"welcome\"") }
                assertFalse(
                    "Client 2 with >32-char peerId must NOT collide with/overwrite Client 1's peerId $id32, got: $w2",
                    w2.contains("\"peerId\":\"$id32\"")
                )
            } finally {
                c1.close()
                c2.close()
            }
        } finally {
            ws.stop()
        }
    }

    @Test
    fun httpCreatedRoomDoesNotLeavePhantomHostOccupyingPlayerSlot() {
        val tracker = ChunkTracker()
        tracker.registerBytes("bluff", "Bluff", bytes = ByteArray(1024) { 1 })
        val ws = WsServer(port = 0, chunkTracker = tracker)
        ws.start()
        try {
            val roomMap = ws.createRoomFromHttp("bluff", "HttpRoom", "WebHost", 2)
            val roomId = roomMap["roomId"] as String
            val g1 = SimpleWsClient("127.0.0.1", ws.boundPort)
            val g2 = SimpleWsClient("127.0.0.1", ws.boundPort)
            try {
                g1.sendText("""{"type":"hello","peerId":"real1","name":"Real1"}""")
                g1.readUntil { it.contains("\"type\":\"welcome\"") }
                g2.sendText("""{"type":"hello","peerId":"real2","name":"Real2"}""")
                g2.readUntil { it.contains("\"type\":\"welcome\"") }

                g1.sendText("""{"type":"room_join","roomId":"$roomId"}""")
                g1.readUntil { it.contains("\"type\":\"room_state\"") }

                g2.sendText("""{"type":"room_join","roomId":"$roomId"}""")
                val rs2 = g2.readUntil { it.contains("\"type\":\"room_state\"") || it.contains("\"type\":\"error\"") }
                assertTrue(
                    "Second real WS player should join 2-player HTTP-created room without phantom http-host slot blocking it, got: $rs2",
                    rs2.contains("\"type\":\"room_state\"")
                )
            } finally {
                g1.close()
                g2.close()
            }
        } finally {
            ws.stop()
        }
    }

    @Test
    fun httpServerRejectsContentLengthOverflowOverIntMaxWith413() {
        val ws = WsServer(port = 0, chunkTracker = ChunkTracker())
        val http = HttpServer(port = 0, chunkTracker = ChunkTracker(), wsServer = ws)
        ws.start()
        http.start()
        try {
            Socket("127.0.0.1", http.boundPort).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write(
                    "POST /api/rooms HTTP/1.1\r\nHost: localhost\r\nContent-Length: 999999999999\r\n\r\n".toByteArray()
                )
                s.getOutputStream().flush()
                val hdr = String(WsServer.readHeaderBlock(BufferedInputStream(s.getInputStream())), Charsets.ISO_8859_1)
                assertTrue("Expected 413 Payload Too Large for >Int.MAX_VALUE Content-Length, got: $hdr", hdr.startsWith("HTTP/1.1 413"))
            }
        } finally {
            http.stop()
            ws.stop()
        }
    }

    @Test
    fun concurrentLargeOddCartridgeTransferAndImmediatePortRestart() {
        val tracker = ChunkTracker()
        val f1 = ByteArray(1_000_003) { ((it * 7 + 3) and 0xFF).toByte() }
        val f2 = ByteArray(1_109_494) { ((it * 13 + 19) and 0xFF).toByte() }
        val manifest = tracker.registerFiles(
            id = "mega",
            name = "Mega Cart",
            files = linkedMapOf("a.bin" to f1, "b.bin" to f2)
        )
        assertEquals(33, manifest.chunks.size)
        assertEquals(12345, manifest.chunks.last().size)

        val ws = WsServer(port = 0, chunkTracker = tracker)
        val pcs = PeerChunkServer(port = 0, chunkTracker = tracker)
        val http = HttpServer(port = 0, chunkTracker = tracker, wsServer = ws)
        ws.start(); pcs.start(); http.start()

        try {
            val pool = Executors.newFixedThreadPool(16)
            val errors = ConcurrentLinkedQueue<String>()
            val okCount = AtomicInteger(0)
            val tasks = 32
            val latch = CountDownLatch(tasks)

            for (t in 0 until tasks) {
                pool.submit {
                    try {
                        val reassembled = ByteArrayOutputStream()
                        for (i in 0 until manifest.chunks.size) {
                            val useMirror = (i + t) % 2 == 1
                            val port = if (useMirror) pcs.boundPort else http.boundPort
                            val path = if (useMirror) "/chunk/mega/$i" else "/api/cartridge/mega/chunk/$i"
                            val resp = httpGet("127.0.0.1", port, path)
                            if (resp.first != 200) {
                                errors.add("Task $t chunk $i status=${resp.first}")
                                return@submit
                            }
                            if (ChunkTracker.sha256Hex(resp.second) != manifest.chunks[i].sha256) {
                                errors.add("Task $t chunk $i sha mismatch")
                                return@submit
                            }
                            reassembled.write(resp.second)
                        }
                        if (!reassembled.toByteArray().contentEquals(f1 + f2)) {
                            errors.add("Task $t reassembled bytes mismatch")
                        } else {
                            okCount.incrementAndGet()
                        }
                    } catch (e: Exception) {
                        errors.add("Task $t exception: ${e.message}")
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue("Concurrent stress timed out", latch.await(20, TimeUnit.SECONDS))
            pool.shutdownNow()
            assertTrue("Errors in concurrent stress: $errors", errors.isEmpty())
            assertEquals(tasks, okCount.get())

            val portHttp = http.boundPort
            val portWs = ws.boundPort
            val portPcs = pcs.boundPort
            http.stop(); ws.stop(); pcs.stop()

            val ws2 = WsServer(port = portWs, chunkTracker = tracker)
            val pcs2 = PeerChunkServer(port = portPcs, chunkTracker = tracker)
            val http2 = HttpServer(port = portHttp, chunkTracker = tracker, wsServer = ws2)
            ws2.start(); pcs2.start(); http2.start()
            assertEquals(portHttp, http2.boundPort)
            assertEquals(portWs, ws2.boundPort)
            assertEquals(portPcs, pcs2.boundPort)
            http2.stop(); ws2.stop(); pcs2.stop()
        } finally {
            http.stop(); ws.stop(); pcs.stop()
        }
    }

    @Test
    fun qrCodeReedSolomonSyndromesAndZigzagRoundTripV1ToV10() {
        val specialSsid = """A\B;C,D:E"F"""
        val specialPass = """P\Q;R,S:T"U"""
        val wifi = QrCode.wifiPayload(specialSsid, specialPass)
        assertEquals("""WIFI:T:WPA;S:A\\B\;C\,D\:E\"F;P:P\\Q\;R\,S\:T\"U;;""", wifi)
        assertTrue(QrCode.encode(wifi).version in 1..10)

        val testLengths = listOf(0, 1, 14, 15, 26, 42, 62, 84, 106, 122, 152, 180, 213)
        for (len in testLengths) {
            val bytes = ByteArray(len) { i -> ((i * 19 + 3) and 0xFF).toByte() }
            val m = QrCode.encodeBytes(bytes)
            assertQrFormatAndDataValid(m, bytes)
        }
    }

    private fun assertQrFormatAndDataValid(m: QrCode.QrMatrix, expectedBytes: ByteArray) {
        val size = m.size
        val ver = m.version
        var fmt = 0
        for (i in 0..5) fmt = (fmt shl 1) or (if (m[i, 8]) 1 else 0)
        fmt = (fmt shl 1) or (if (m[7, 8]) 1 else 0)
        fmt = (fmt shl 1) or (if (m[8, 8]) 1 else 0)
        fmt = (fmt shl 1) or (if (m[8, 7]) 1 else 0)
        for (i in 5 downTo 0) fmt = (fmt shl 1) or (if (m[8, i]) 1 else 0)
        val unmaskedFmt = fmt xor 0x5412
        assertEquals(0, (unmaskedFmt ushr 13) and 0x3)
        assertEquals(m.mask, (unmaskedFmt ushr 10) and 0x7)

        var fmt2 = 0
        for (i in 0..6) fmt2 = (fmt2 shl 1) or (if (m[8, size - 1 - i]) 1 else 0)
        for (i in 0..7) fmt2 = (fmt2 shl 1) or (if (m[size - 8 + i, 8]) 1 else 0)
        assertEquals(fmt, fmt2)

        val isFunc = BooleanArray(size * size)
        fun markFinder(fx: Int, fy: Int) {
            for (dy in -1..7) for (dx in -1..7) {
                val xx = fx + dx; val yy = fy + dy
                if (xx in 0 until size && yy in 0 until size) isFunc[yy * size + xx] = true
            }
        }
        markFinder(0, 0); markFinder(size - 7, 0); markFinder(0, size - 7)
        for (i in 8 until size - 8) { isFunc[6 * size + i] = true; isFunc[i * size + 6] = true }
        val alignCoords = when (ver) {
            1 -> intArrayOf()
            2 -> intArrayOf(6, 18)
            3 -> intArrayOf(6, 22)
            4 -> intArrayOf(6, 26)
            5 -> intArrayOf(6, 30)
            6 -> intArrayOf(6, 34)
            7 -> intArrayOf(6, 22, 38)
            8 -> intArrayOf(6, 24, 42)
            9 -> intArrayOf(6, 26, 46)
            10 -> intArrayOf(6, 28, 50)
            else -> intArrayOf()
        }
        for (cy in alignCoords) for (cx in alignCoords) {
            if ((cx == 6 && cy == 6) || (cx == 6 && cy == size - 7) || (cx == size - 7 && cy == 6)) continue
            for (dy in -2..2) for (dx in -2..2) isFunc[(cy + dy) * size + (cx + dx)] = true
        }
        isFunc[(4 * ver + 9) * size + 8] = true
        for (i in 0..8) if (i != 6) { isFunc[8 * size + i] = true; isFunc[i * size + 8] = true }
        for (i in size - 8 until size) isFunc[8 * size + i] = true
        for (i in size - 7 until size) isFunc[i * size + 8] = true
        if (ver >= 7) {
            for (i in 0 until 18) {
                val a = i / 3; val b = size - 11 + (i % 3)
                isFunc[a * size + b] = true; isFunc[b * size + a] = true
            }
        }

        val rawBits = ArrayList<Boolean>()
        var up = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                val y = if (up) size - 1 - vert else vert
                for (dx in 0..1) {
                    val x = right - dx
                    if (!isFunc[y * size + x]) {
                        val flip = when (m.mask) {
                            0 -> ((y + x) and 1) == 0
                            1 -> (y and 1) == 0
                            2 -> (x % 3) == 0
                            3 -> ((y + x) % 3) == 0
                            4 -> (((y ushr 1) + (x / 3)) and 1) == 0
                            5 -> ((y * x) and 1) + ((y * x) % 3) == 0
                            6 -> ((((y * x) and 1) + ((y * x) % 3)) and 1) == 0
                            7 -> ((((y + x) and 1) + ((y * x) % 3)) and 1) == 0
                            else -> false
                        }
                        rawBits.add(m[x, y] xor flip)
                    }
                }
            }
            up = !up
            right -= 2
        }

        val cwCount = rawBits.size / 8
        val allCw = IntArray(cwCount)
        for (i in 0 until cwCount) {
            var v = 0
            for (b in 0 until 8) if (rawBits[i * 8 + b]) v = v or (1 shl (7 - b))
            allCw[i] = v
        }

        val specs = arrayOf(
            intArrayOf(1, 16, 0, 0, 10),
            intArrayOf(1, 28, 0, 0, 16),
            intArrayOf(1, 44, 0, 0, 26),
            intArrayOf(2, 32, 0, 0, 18),
            intArrayOf(2, 43, 0, 0, 24),
            intArrayOf(4, 27, 0, 0, 16),
            intArrayOf(4, 31, 0, 0, 18),
            intArrayOf(2, 38, 2, 39, 22),
            intArrayOf(3, 36, 2, 37, 22),
            intArrayOf(4, 43, 1, 44, 26)
        )
        val sp = specs[ver - 1]
        val g1b = sp[0]; val g1d = sp[1]; val g2b = sp[2]; val g2d = sp[3]; val ec = sp[4]
        val totalBlocks = g1b + g2b
        val maxD = if (g2b > 0) g2d else g1d
        val blocks = Array(totalBlocks) { b -> IntArray((if (b < g1b) g1d else g2d) + ec) }
        var idx = 0
        for (i in 0 until maxD) for (b in 0 until totalBlocks) {
            val dLen = if (b < g1b) g1d else g2d
            if (i < dLen) blocks[b][i] = allCw[idx++]
        }
        for (i in 0 until ec) for (b in 0 until totalBlocks) {
            val dLen = if (b < g1b) g1d else g2d
            blocks[b][dLen + i] = allCw[idx++]
        }

        val gfExp = IntArray(512)
        val gfLog = IntArray(256)
        var v = 1
        for (i in 0 until 255) {
            gfExp[i] = v; gfExp[i + 255] = v; gfLog[v] = i
            v = v shl 1; if ((v and 0x100) != 0) v = v xor 0x11D
        }
        for (b in 0 until totalBlocks) {
            for (root in 0 until ec) {
                var eval = 0
                val x = gfExp[root]
                for (coeff in blocks[b]) {
                    eval = (if (eval == 0 || x == 0) 0 else gfExp[gfLog[eval] + gfLog[x]]) xor coeff
                }
                assertEquals("RS syndrome != 0 at V$ver block=$b root=$root", 0, eval)
            }
        }

        val dataBits = ArrayList<Boolean>()
        for (b in 0 until totalBlocks) {
            val dLen = if (b < g1b) g1d else g2d
            for (i in 0 until dLen) for (bit in 7 downTo 0) dataBits.add(((blocks[b][i] ushr bit) and 1) != 0)
        }
        var p = 0
        fun readBits(n: Int): Int {
            var res = 0
            repeat(n) { res = (res shl 1) or (if (dataBits[p++]) 1 else 0) }
            return res
        }
        assertEquals(0b0100, readBits(4))
        val byteLen = readBits(if (ver <= 9) 8 else 16)
        assertEquals(expectedBytes.size, byteLen)
        val decoded = ByteArray(byteLen) { readBits(8).toByte() }
        assertArrayEquals(expectedBytes, decoded)
    }

    private fun httpGet(host: String, port: Int, path: String): Pair<Int, ByteArray> {
        Socket(host, port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write("GET $path HTTP/1.1\r\nHost: $host:$port\r\nConnection: close\r\n\r\n".toByteArray())
            sock.getOutputStream().flush()
            val inp = BufferedInputStream(sock.getInputStream())
            val hdr = String(WsServer.readHeaderBlock(inp), Charsets.ISO_8859_1)
            val status = hdr.split("\r\n")[0].split(" ")[1].toInt()
            val len = hdr.split("\r\n")
                .firstOrNull { it.lowercase().startsWith("content-length:") }
                ?.substringAfter(':')?.trim()?.toInt() ?: 0
            val body = WsServer.readExact(inp, len)
            return status to body
        }
    }

    private class SimpleWsClient(host: String, port: Int) : AutoCloseable {
        val socket = Socket(host, port).apply { soTimeout = 5000 }
        val input = BufferedInputStream(socket.getInputStream())
        val out: OutputStream = socket.getOutputStream()

        init {
            val req = "GET /ws HTTP/1.1\r\nHost: $host:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()
            val hdr = String(WsServer.readHeaderBlock(input), Charsets.ISO_8859_1)
            assertTrue(hdr.startsWith("HTTP/1.1 101"))
        }

        fun sendText(text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            out.write(0x81)
            val len = payload.size
            if (len <= 125) out.write(0x80 or len)
            else {
                out.write(0x80 or 126)
                out.write((len ushr 8) and 0xFF); out.write(len and 0xFF)
            }
            val mask = byteArrayOf(1, 2, 3, 4)
            out.write(mask)
            for (i in payload.indices) out.write(payload[i].toInt() xor mask[i and 3].toInt())
            out.flush()
        }

        fun readUntil(pred: (String) -> Boolean): String {
            repeat(12) {
                val b0 = input.read(); val b1 = input.read()
                if (b0 < 0 || b1 < 0) throw AssertionError("EOF")
                val op = b0 and 0x0F
                var len = b1 and 0x7F
                if (len == 126) len = (input.read() shl 8) or input.read()
                val payload = WsServer.readExact(input, len)
                if (op == 0x1) {
                    val s = String(payload, Charsets.UTF_8)
                    if (pred(s)) return s
                }
            }
            throw AssertionError("Did not match")
        }

        override fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }
}
