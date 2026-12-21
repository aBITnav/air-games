// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.CRC32

class ChunkTrackerTest {

    @Test
    fun splitsMultiChunkBundleAndVerifiesSha256AndCrc32() {
        val tracker = ChunkTracker()
        val fileA = ByteArray(70_000) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val fileB = ByteArray(80_000) { i -> ((i * 17 + 99) and 0xFF).toByte() }

        val manifest = tracker.registerFiles(
            id = "impostor",
            name = "Impostor Air",
            version = "1.2.0",
            entry = "index.html",
            files = linkedMapOf(
                "index.html" to fileA,
                "game.js" to fileB
            )
        )

        val total = fileA.size + fileB.size
        assertEquals(total.toLong(), manifest.totalBytes)
        assertEquals(ChunkTracker.CHUNK_SIZE, manifest.chunkSize)
        assertEquals(3, manifest.chunks.size)
        assertEquals(65536, manifest.chunks[0].size)
        assertEquals(65536, manifest.chunks[1].size)
        assertEquals(total - 65536 * 2, manifest.chunks[2].size)

        val reassembled = ByteArrayOutputStream()
        for (i in manifest.chunks.indices) {
            val pair = tracker.getChunk("impostor", i)
            assertNotNull(pair)
            val (meta, bytes) = pair!!
            assertEquals(i, meta.index)
            assertEquals(meta.size, bytes.size)

            val expectedSha = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val crc = CRC32().apply { update(bytes) }.value
            assertEquals(expectedSha, meta.sha256)
            assertEquals(crc, meta.crc32)
            reassembled.write(bytes)
        }

        // Files are sorted alphabetically by path: game.js then index.html
        val expectedCombined = fileB + fileA
        assertArrayEquals(expectedCombined, reassembled.toByteArray())
        assertNull(tracker.getChunk("impostor", 3))
    }

    @Test
    fun manifestJsonContainsRequiredFields() {
        val tracker = ChunkTracker()
        val payload = ByteArray(1024) { it.toByte() }
        tracker.registerBytes("sketch", "Sketch Rush", version = "2.0.1", entry = "index.html", bytes = payload)

        val json = tracker.getManifestJson("sketch")
        assertNotNull(json)
        val s = json!!
        assertTrue(s.contains("\"id\":\"sketch\""))
        assertTrue(s.contains("\"name\":\"Sketch Rush\""))
        assertTrue(s.contains("\"version\":\"2.0.1\""))
        assertTrue(s.contains("\"entry\":\"index.html\""))
        assertTrue(s.contains("\"totalBytes\":1024"))
        assertTrue(s.contains("\"chunkSize\":65536"))
        assertTrue(s.contains("\"chunks\":[{\"index\":0,\"sha256\":\""))
        assertTrue(s.contains("\"crc32\":"))
        assertTrue(s.contains("\"size\":1024"))
    }

    @Test
    fun bitmapBase64RoundTripUsesJavaUtilBase64() {
        val total = 19
        val indices = listOf(0, 3, 7, 8, 15, 16, 18)
        val encoded = ChunkTracker.encodeBitmapBase64(indices, total)
        // Ensure standard java.util.Base64 decodes it cleanly to 3 bytes
        val raw = Base64.getDecoder().decode(encoded)
        assertEquals(3, raw.size)

        val decoded = ChunkTracker.decodeBitmapBase64(encoded, total)
        assertEquals(indices.toSet(), decoded)

        assertEquals("", ChunkTracker.encodeBitmapBase64(emptyList(), 0))
        assertTrue(ChunkTracker.decodeBitmapBase64("", 10).isEmpty())
    }

    @Test
    fun swarmPlanOrdersRarestChunksFirstAndPrunesStalePeers() {
        val tracker = ChunkTracker()
        // 4 chunks (256 KB)
        tracker.registerBytes("mafia", "Nightfall Mafia", bytes = ByteArray(65536 * 3 + 100) { 1 })

        val t0 = 1_000_000L
        // Peer A has chunks 0, 1, 2
        tracker.announcePeer("peerA", "192.168.49.10", "mafia", listOf(0, 1, 2), true, httpPort = 8082, nowMs = t0)
        // Peer B has chunks 0, 2
        tracker.announcePeer("peerB", "192.168.49.11", "mafia", listOf(0, 2), false, httpPort = 8082, nowMs = t0 + 1000L)
        // Peer C (will be excluded or stale)
        tracker.announcePeer("peerC", "192.168.49.12", "mafia", listOf(0), true, nowMs = t0)

        // Chunk frequencies (excluding peerC): chunk 1 -> 1, chunk 2 -> 2, chunk 0 -> 2, chunk 3 -> 0 (origin-only)
        val plan = tracker.getSwarmPlan("mafia", excludePeerId = "peerC", nowMs = t0 + 5_000L)
        assertEquals(4, plan.totalChunks)
        assertEquals(listOf("peerA", "peerB"), plan.peers.map { it.peerId })
        assertEquals(3, plan.peers[0].haveCount)
        assertEquals(listOf(1, 0, 2, 3), plan.chunkOrder)

        // Advance time by 30_000ms (boundary: NOT stale yet for peerB at t0+1000, stale for peerA/C at t0+30_001)
        val pruned = tracker.pruneStalePeers(nowMs = t0 + 30_001L)
        assertEquals(2, pruned) // peerA & peerC pruned; peerB had t0 + 1000 -> age 29_001ms
        val remaining = tracker.getPeers("mafia", nowMs = t0 + 30_001L)
        assertEquals(1, remaining.size)
        assertEquals("peerB", remaining[0].peerId)

        // Advance past peerB's 30s TTL
        assertEquals(1, tracker.pruneStalePeers(nowMs = t0 + 31_002L))
        assertTrue(tracker.getPeers("mafia", nowMs = t0 + 31_002L).isEmpty())
    }
}
