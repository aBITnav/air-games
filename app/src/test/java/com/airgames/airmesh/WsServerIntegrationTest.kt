// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Socket

class WsServerIntegrationTest {

    private lateinit var tracker: ChunkTracker
    private lateinit var wsServer: WsServer

    @Before
    fun setUp() {
        tracker = ChunkTracker()
        tracker.registerBytes("bluff", "Bluff Clash", bytes = ByteArray(2048) { 42 })
        wsServer = WsServer(port = 0, chunkTracker = tracker)
        wsServer.start()
    }

    @After
    fun tearDown() {
        wsServer.stop()
    }

    @Test
    fun computesRfc6455AcceptKeyCorrectly() {
        assertEquals(
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
            WsServer.computeAcceptKey("dGhlIHNhbXBsZSBub25jZQ==")
        )
    }

    @Test
    fun performsUpgradeHandshakeAndHandlesFragmentedFramesWithInterleavedPing() {
        TestWsClient("127.0.0.1", wsServer.boundPort).use { client ->
            // Verify hello -> welcome + rooms
            client.sendText("""{"type":"hello","peerId":"alpha","name":"Alpha"}""")
            val welcome = client.readTextUntil { it.contains("\"type\":\"welcome\"") }
            assertTrue(welcome.contains("\"peerId\":\"alpha\""))
            assertTrue(welcome.contains("\"relayOnly\":false"))
            val rooms = client.readTextUntil { it.contains("\"type\":\"rooms\"") }
            assertTrue(rooms.contains("\"rooms\":["))

            // Send fragmented text frame (FIN=0), interleave PING, then send final continuation (FIN=1)
            val part1 = """{"type":"room_create","""
            val part2 = """"gameId":"bluff","title":"FragRoom"}"""
            client.sendFrame(fin = false, opcode = 0x1, payload = part1.toByteArray())
            client.sendFrame(fin = true, opcode = 0x9, payload = "hi".toByteArray()) // PING
            client.sendFrame(fin = true, opcode = 0x0, payload = part2.toByteArray()) // CONT

            var sawPong = false
            var sawRoomState = false
            repeat(6) {
                if (sawPong && sawRoomState) return@repeat
                val f = client.readFrame()
                if (f.opcode == 0xA) {
                    assertArrayEquals("hi".toByteArray(), f.payload)
                    sawPong = true
                } else if (f.opcode == 0x1) {
                    val txt = String(f.payload, Charsets.UTF_8)
                    if (txt.contains("\"type\":\"room_state\"") && txt.contains("FragRoom")) {
                        sawRoomState = true
                    }
                }
            }
            assertTrue("Expected interleaved PONG reply", sawPong)
            assertTrue("Expected reassembled room_create -> room_state", sawRoomState)
        }
    }

    @Test
    fun rejectsUnmaskedClientFrameWithClose1002() {
        TestWsClient("127.0.0.1", wsServer.boundPort).use { client ->
            // Send an unmasked text frame (MASK bit = 0)
            val raw = byteArrayOf(0x81.toByte(), 0x02, 'h'.code.toByte(), 'i'.code.toByte())
            client.out.write(raw)
            client.out.flush()

            val frame = client.readFrame()
            assertEquals(0x8, frame.opcode)
            val code = ((frame.payload[0].toInt() and 0xFF) shl 8) or (frame.payload[1].toInt() and 0xFF)
            assertEquals(1002, code)
        }
    }

    @Test
    fun rejectsOversizePayloadOver2MbWithClose1009() {
        TestWsClient("127.0.0.1", wsServer.boundPort).use { client ->
            val oversize = (WsServer.MAX_PAYLOAD_BYTES + 1).toLong()
            // Write frame header advertising >2MB masked payload (server closes before reading payload)
            val b0 = 0x81 // FIN=1, TEXT
            val b1 = 0x80 or 127 // MASK=1, 64-bit len
            client.out.write(b0)
            client.out.write(b1)
            for (shift in 56 downTo 0 step 8) {
                client.out.write(((oversize ushr shift) and 0xFF).toInt())
            }
            client.out.flush()

            val frame = client.readFrame()
            assertEquals(0x8, frame.opcode)
            val code = ((frame.payload[0].toInt() and 0xFF) shl 8) or (frame.payload[1].toInt() and 0xFF)
            assertEquals(1009, code)
        }
    }

    @Test
    fun roomLifecycleSignalingSwarmFailoverAndRelayOnlyMode() {
        wsServer.relayOnly = true

        val c1 = TestWsClient("127.0.0.1", wsServer.boundPort)
        val c2 = TestWsClient("127.0.0.1", wsServer.boundPort)
        try {
            c1.sendText("""{"type":"hello","peerId":"p1","name":"HostGuest"}""")
            val w1 = c1.readTextUntil { it.contains("\"type\":\"welcome\"") }
            assertTrue(w1.contains("\"relayOnly\":true"))

            c2.sendText("""{"type":"hello","peerId":"p2","name":"JoinGuest"}""")
            c2.readTextUntil { it.contains("\"type\":\"welcome\"") }

            // Create room on p1
            c1.sendText("""{"type":"room_create","gameId":"bluff","title":"Flight 402","maxPlayers":4}""")
            val state1 = c1.readTextUntil { it.contains("\"type\":\"room_state\"") }
            assertTrue(state1.contains("\"hostPeerId\":\"p1\""))
            val roomId = Regex(""""roomId":"([^"]+)"""").find(state1)!!.groupValues[1]

            // Join room on p2
            c2.sendText("""{"type":"room_join","roomId":"$roomId"}""")
            val joined1 = c1.readTextUntil { it.contains("\"type\":\"room_state\"") && it.contains("\"p2\"") }
            assertTrue(joined1.contains("JoinGuest"))

            // Start game
            c1.sendText("""{"type":"room_start","roomId":"$roomId"}""")
            val started2 = c2.readTextUntil { it.contains("\"status\":\"playing\"") }
            assertTrue(started2.contains("\"roomId\":\"$roomId\""))

            // Game message broadcast
            c1.sendText("""{"type":"game_msg","roomId":"$roomId","payload":{"move":"bluff42"}}""")
            val gmsg = c2.readTextUntil { it.contains("\"type\":\"game_msg\"") }
            assertTrue(gmsg.contains("\"from\":\"p1\""))
            assertTrue(gmsg.contains("bluff42"))

            // WebRTC signaling relay
            c1.sendText("""{"type":"rtc_signal","to":"p2","signal":{"sdp":"dummy-offer"}}""")
            val sig = c2.readTextUntil { it.contains("\"type\":\"rtc_signal\"") }
            assertTrue(sig.contains("\"from\":\"p1\""))
            assertTrue(sig.contains("dummy-offer"))

            // Swarm have announce -> swarm_stats
            c2.sendText("""{"type":"swarm_have","cartridgeId":"bluff","have":[0],"bytesUploaded":2048,"httpPort":8082}""")
            val swarmStats = c1.readTextUntil { it.contains("\"type\":\"swarm_stats\"") }
            assertTrue(swarmStats.contains("\"cartridgeId\":\"bluff\""))
            assertEquals(1, tracker.getPeers("bluff").size)

            // Host disconnect failover -> p2 becomes host
            c1.close()
            val failover = c2.readTextUntil { it.contains("\"type\":\"room_state\"") && it.contains("\"hostPeerId\":\"p2\"") }
            assertTrue(failover.contains("\"isHost\":true"))
        } finally {
            c1.close()
            c2.close()
        }
    }

    private class WsFrame(val opcode: Int, val payload: ByteArray)

    private class TestWsClient(host: String, port: Int) : AutoCloseable {
        val socket = Socket(host, port).apply { soTimeout = 5000 }
        val input = BufferedInputStream(socket.getInputStream())
        val out: OutputStream = socket.getOutputStream()

        init {
            val key = "dGhlIHNhbXBsZSBub25jZQ=="
            val req = "GET /ws HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Upgrade: WebSocket\r\n" +
                "Connection: keep-alive, Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()

            val hdr = String(readHeaderBlock(), Charsets.ISO_8859_1)
            assertTrue("Expected 101 handshake, got:\n$hdr", hdr.startsWith("HTTP/1.1 101"))
            assertTrue(hdr.contains("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo="))
        }

        fun sendText(text: String) {
            sendFrame(fin = true, opcode = 0x1, payload = text.toByteArray(Charsets.UTF_8))
        }

        fun sendFrame(fin: Boolean, opcode: Int, payload: ByteArray) {
            val b0 = (if (fin) 0x80 else 0x00) or (opcode and 0x0F)
            out.write(b0)
            val len = payload.size
            when {
                len <= 125 -> out.write(0x80 or len)
                len <= 65535 -> {
                    out.write(0x80 or 126)
                    out.write((len ushr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
                else -> {
                    out.write(0x80 or 127)
                    val l = len.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        out.write(((l ushr shift) and 0xFF).toInt())
                    }
                }
            }
            val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
            out.write(mask)
            val masked = ByteArray(len) { i -> (payload[i].toInt() xor (mask[i and 3].toInt() and 0xFF)).toByte() }
            if (masked.isNotEmpty()) out.write(masked)
            out.flush()
        }

        fun readTextUntil(predicate: (String) -> Boolean): String {
            repeat(12) {
                val f = readFrame()
                if (f.opcode == 0x1) {
                    val s = String(f.payload, Charsets.UTF_8)
                    if (predicate(s)) return s
                }
            }
            throw AssertionError("Did not receive matching WebSocket text frame")
        }

        fun readFrame(): WsFrame {
            val b0 = readByte()
            val b1 = readByte()
            val opcode = b0 and 0x0F
            var len = (b1 and 0x7F)
            if (len == 126) {
                len = (readByte() shl 8) or readByte()
            } else if (len == 127) {
                var l = 0L
                repeat(8) { l = (l shl 8) or readByte().toLong() }
                len = l.toInt()
            }
            val payload = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(payload, off, len - off)
                if (n < 0) throw AssertionError("Unexpected EOF reading WS frame")
                off += n
            }
            return WsFrame(opcode, payload)
        }

        private fun readByte(): Int {
            val b = input.read()
            if (b < 0) throw AssertionError("Unexpected EOF from WS server")
            return b
        }

        private fun readHeaderBlock(): ByteArray {
            val baos = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = readByte()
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

        override fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }
}
