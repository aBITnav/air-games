// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

/**
 * Pure-Kotlin content-addressed cartridge chunk tracker & P2P swarm planner.
 * Uses `java.util.Base64`, `MessageDigest(SHA-256)`, and `CRC32` — zero Android dependencies.
 */
class ChunkTracker {

    companion object {
        const val CHUNK_SIZE = 65536 // 64 KB
        const val PEER_TTL_MS = 30_000L

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = CharArray(digest.size * 2)
            val chars = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                hex[i * 2] = chars[v ushr 4]
                hex[i * 2 + 1] = chars[v and 0x0F]
            }
            return String(hex)
        }

        fun crc32Value(bytes: ByteArray): Long {
            val crc = CRC32()
            crc.update(bytes)
            return crc.value
        }

        fun encodeBitmapBase64(indices: Collection<Int>, totalChunks: Int): String {
            if (totalChunks <= 0) return ""
            val byteLen = (totalChunks + 7) / 8
            val raw = ByteArray(byteLen)
            for (idx in indices) {
                if (idx in 0 until totalChunks) {
                    raw[idx ushr 3] = (raw[idx ushr 3].toInt() or (1 shl (idx and 7))).toByte()
                }
            }
            return Base64.getEncoder().encodeToString(raw)
        }

        fun decodeBitmapBase64(base64: String, totalChunks: Int): Set<Int> {
            if (base64.isEmpty() || totalChunks <= 0) return emptySet()
            val raw = Base64.getDecoder().decode(base64)
            val out = LinkedHashSet<Int>()
            for (idx in 0 until totalChunks) {
                val bIdx = idx ushr 3
                if (bIdx < raw.size && ((raw[bIdx].toInt() ushr (idx and 7)) and 1) != 0) {
                    out.add(idx)
                }
            }
            return out
        }

        fun guessMime(path: String): String {
            val lower = path.lowercase()
            return when {
                lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html; charset=utf-8"
                lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript; charset=utf-8"
                lower.endsWith(".css") -> "text/css; charset=utf-8"
                lower.endsWith(".json") -> "application/json; charset=utf-8"
                lower.endsWith(".svg") -> "image/svg+xml"
                lower.endsWith(".png") -> "image/png"
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
                lower.endsWith(".webp") -> "image/webp"
                lower.endsWith(".wasm") -> "application/wasm"
                lower.endsWith(".apk") -> "application/vnd.android.package-archive"
                lower.endsWith(".txt") -> "text/plain; charset=utf-8"
                else -> "application/octet-stream"
            }
        }
    }

    data class ChunkMeta(
        val index: Int,
        val sha256: String,
        val crc32: Long,
        val size: Int
    )

    data class FileSliceMeta(
        val path: String,
        val offset: Long,
        val size: Int,
        val mime: String
    )

    data class CartridgeManifest(
        val id: String,
        val name: String,
        val version: String,
        val entry: String,
        val totalBytes: Long,
        val chunkSize: Int,
        val chunks: List<ChunkMeta>,
        val files: List<FileSliceMeta> = emptyList(),
        val tagline: String = "",
        val category: String = "Viral",
        val minPlayers: Int = 2,
        val maxPlayers: Int = 10
    ) {
        fun toJson(): String = buildString {
            append('{')
            append("\"id\":").append(AirJson.quote(id)).append(',')
            append("\"name\":").append(AirJson.quote(name)).append(',')
            append("\"version\":").append(AirJson.quote(version)).append(',')
            append("\"entry\":").append(AirJson.quote(entry)).append(',')
            append("\"totalBytes\":").append(totalBytes).append(',')
            append("\"chunkSize\":").append(chunkSize).append(',')
            append("\"chunks\":[")
            chunks.forEachIndexed { idx, c ->
                if (idx > 0) append(',')
                append("{\"index\":").append(c.index)
                append(",\"sha256\":").append(AirJson.quote(c.sha256))
                append(",\"crc32\":").append(c.crc32)
                append(",\"size\":").append(c.size).append('}')
            }
            append("],\"files\":[")
            files.forEachIndexed { idx, f ->
                if (idx > 0) append(',')
                append("{\"path\":").append(AirJson.quote(f.path))
                append(",\"offset\":").append(f.offset)
                append(",\"size\":").append(f.size)
                append(",\"mime\":").append(AirJson.quote(f.mime)).append('}')
            }
            append(']')
            append('}')
        }
    }

    data class PeerRecord(
        val peerId: String,
        val ip: String,
        val httpPort: Int?,
        val webrtcCapable: Boolean,
        val chunks: Set<Int>,
        val bytesUploaded: Long,
        val lastSeenMs: Long
    )

    data class PeerSwarmInfo(
        val peerId: String,
        val ip: String,
        val httpPort: Int?,
        val webrtcCapable: Boolean,
        val haveCount: Int,
        val chunks: List<Int>,
        val bitmapBase64: String
    )

    data class SwarmPlan(
        val cartridgeId: String,
        val totalChunks: Int,
        val chunkOrder: List<Int>,
        val peers: List<PeerSwarmInfo>
    ) {
        fun toJson(): String = buildString {
            append('{')
            append("\"cartridgeId\":").append(AirJson.quote(cartridgeId)).append(',')
            append("\"totalChunks\":").append(totalChunks).append(',')
            append("\"chunkOrder\":[")
            chunkOrder.forEachIndexed { idx, c ->
                if (idx > 0) append(',')
                append(c)
            }
            append("],\"peers\":[")
            peers.forEachIndexed { idx, p ->
                if (idx > 0) append(',')
                append('{')
                append("\"peerId\":").append(AirJson.quote(p.peerId)).append(',')
                append("\"ip\":").append(AirJson.quote(p.ip)).append(',')
                append("\"httpPort\":").append(p.httpPort?.toString() ?: "null").append(',')
                append("\"webrtcCapable\":").append(p.webrtcCapable).append(',')
                append("\"haveCount\":").append(p.haveCount).append(',')
                append("\"chunks\":[")
                p.chunks.forEachIndexed { ci, ch ->
                    if (ci > 0) append(',')
                    append(ch)
                }
                append("],\"bitmapBase64\":").append(AirJson.quote(p.bitmapBase64))
                append('}')
            }
            append("]}")
        }
    }

    data class SwarmStats(
        val totalPeers: Int,
        val totalBytesUploaded: Long,
        val totalChunksServed: Long,
        val cachedCartridges: Int
    )

    private class CartridgeEntry(
        val manifest: CartridgeManifest,
        val manifestJson: String,
        val chunkBytes: List<ByteArray>,
        val files: Map<String, Pair<String, ByteArray>>
    )

    private class MutablePeer(
        val peerId: String,
        var ip: String,
        var httpPort: Int?,
        var webrtcCapable: Boolean,
        val bitSet: BitSet,
        var bytesUploaded: Long,
        var lastSeenMs: Long
    ) {
        fun snapshot(): PeerRecord {
            val set = LinkedHashSet<Int>()
            var idx = bitSet.nextSetBit(0)
            while (idx >= 0) {
                set.add(idx)
                idx = bitSet.nextSetBit(idx + 1)
            }
            return PeerRecord(peerId, ip, httpPort, webrtcCapable, set, bytesUploaded, lastSeenMs)
        }
    }

    private val cartridges = ConcurrentHashMap<String, CartridgeEntry>()
    private val peersByCartridge = ConcurrentHashMap<String, ConcurrentHashMap<String, MutablePeer>>()
    private val chunksServedCount = AtomicLong(0L)
    private val hostBytesServed = AtomicLong(0L)

    fun registerBytes(
        id: String,
        name: String,
        version: String = "1.0.0",
        entry: String = "index.html",
        bytes: ByteArray,
        tagline: String = "",
        category: String = "Viral",
        minPlayers: Int = 2,
        maxPlayers: Int = 10
    ): CartridgeManifest {
        return registerFiles(
            id = id,
            name = name,
            version = version,
            entry = entry,
            files = mapOf(entry to bytes),
            tagline = tagline,
            category = category,
            minPlayers = minPlayers,
            maxPlayers = maxPlayers
        )
    }

    fun registerFiles(
        id: String,
        name: String,
        version: String = "1.0.0",
        entry: String = "index.html",
        files: Map<String, ByteArray>,
        tagline: String = "",
        category: String = "Viral",
        minPlayers: Int = 2,
        maxPlayers: Int = 10
    ): CartridgeManifest {
        val sortedPaths = files.keys.sorted()
        val combinedOut = ByteArrayOutputStream()
        val fileMetas = ArrayList<FileSliceMeta>(sortedPaths.size)
        val fileMap = LinkedHashMap<String, Pair<String, ByteArray>>(sortedPaths.size)
        var offset = 0L
        for (p in sortedPaths) {
            val normalized = p.trimStart('/')
            val data = files[p] ?: continue
            val mime = guessMime(normalized)
            fileMetas.add(FileSliceMeta(normalized, offset, data.size, mime))
            fileMap[normalized] = mime to data
            combinedOut.write(data)
            offset += data.size
        }

        val allBytes = combinedOut.toByteArray()
        val chunkList = ArrayList<ChunkMeta>()
        val chunkDataList = ArrayList<ByteArray>()
        if (allBytes.isEmpty()) {
            val empty = ByteArray(0)
            chunkList.add(ChunkMeta(0, sha256Hex(empty), crc32Value(empty), 0))
            chunkDataList.add(empty)
        } else {
            var pos = 0
            var idx = 0
            while (pos < allBytes.size) {
                val end = minOf(pos + CHUNK_SIZE, allBytes.size)
                val slice = allBytes.copyOfRange(pos, end)
                chunkList.add(ChunkMeta(idx, sha256Hex(slice), crc32Value(slice), slice.size))
                chunkDataList.add(slice)
                pos = end
                idx++
            }
        }

        val manifest = CartridgeManifest(
            id = id,
            name = name,
            version = version,
            entry = entry,
            totalBytes = allBytes.size.toLong(),
            chunkSize = CHUNK_SIZE,
            chunks = chunkList,
            files = fileMetas,
            tagline = tagline,
            category = category,
            minPlayers = minPlayers,
            maxPlayers = maxPlayers
        )
        cartridges[id] = CartridgeEntry(manifest, manifest.toJson(), chunkDataList, fileMap)
        return manifest
    }

    fun getManifest(id: String): CartridgeManifest? = cartridges[id]?.manifest

    fun getManifestJson(id: String): String? = cartridges[id]?.manifestJson

    fun listManifests(): List<CartridgeManifest> = cartridges.values.map { it.manifest }.sortedBy { it.name }

    fun getChunk(id: String, index: Int): Pair<ChunkMeta, ByteArray>? {
        val entry = cartridges[id] ?: return null
        if (index !in entry.chunkBytes.indices) return null
        return entry.manifest.chunks[index] to entry.chunkBytes[index]
    }

    fun getFile(id: String, path: String): Pair<String, ByteArray>? {
        val entry = cartridges[id] ?: return null
        val clean = path.trimStart('/').ifEmpty { entry.manifest.entry }
        return entry.files[clean]
    }

    fun recordChunkServed(bytesCount: Int) {
        chunksServedCount.incrementAndGet()
        if (bytesCount > 0) hostBytesServed.addAndGet(bytesCount.toLong())
    }

    fun announcePeer(
        peerId: String,
        ip: String,
        cartridgeId: String,
        haveIndices: Collection<Int>,
        webrtcCapable: Boolean,
        httpPort: Int? = null,
        bytesUploaded: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): PeerRecord {
        val map = peersByCartridge.computeIfAbsent(cartridgeId) { ConcurrentHashMap() }
        val maxChunks = cartridges[cartridgeId]?.manifest?.chunks?.size
        val peer = map.compute(peerId) { _, existing ->
            val p = existing ?: MutablePeer(peerId, ip, httpPort, webrtcCapable, BitSet(), bytesUploaded, nowMs)
            synchronized(p) {
                p.ip = ip
                p.httpPort = httpPort
                p.webrtcCapable = webrtcCapable
                if (bytesUploaded > p.bytesUploaded) p.bytesUploaded = bytesUploaded
                p.lastSeenMs = nowMs
                for (idx in haveIndices) {
                    if (idx >= 0 && (maxChunks == null || idx < maxChunks)) {
                        p.bitSet.set(idx)
                    }
                }
            }
            p
        }!!
        synchronized(peer) { return peer.snapshot() }
    }

    fun getPeer(cartridgeId: String, peerId: String): PeerRecord? {
        val p = peersByCartridge[cartridgeId]?.get(peerId) ?: return null
        synchronized(p) { return p.snapshot() }
    }

    fun getPeers(cartridgeId: String, nowMs: Long = System.currentTimeMillis()): List<PeerRecord> {
        pruneStalePeers(nowMs)
        val map = peersByCartridge[cartridgeId] ?: return emptyList()
        return map.values.map { synchronized(it) { it.snapshot() } }
    }

    fun removePeerEverywhere(peerId: String) {
        for (map in peersByCartridge.values) {
            map.remove(peerId)
        }
    }

    fun pruneStalePeers(nowMs: Long = System.currentTimeMillis(), maxAgeMs: Long = PEER_TTL_MS): Int {
        var removed = 0
        for (map in peersByCartridge.values) {
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val stale = synchronized(entry.value) { (nowMs - entry.value.lastSeenMs) > maxAgeMs }
                if (stale) {
                    it.remove()
                    removed++
                }
            }
        }
        return removed
    }

    fun getSwarmPlan(
        cartridgeId: String,
        excludePeerId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): SwarmPlan {
        pruneStalePeers(nowMs)
        val totalChunks = cartridges[cartridgeId]?.manifest?.chunks?.size ?: 0
        val activePeers = (peersByCartridge[cartridgeId]?.values ?: emptyList())
            .map { synchronized(it) { it.snapshot() } }
            .filter { it.peerId != excludePeerId }

        val effectiveTotal = if (totalChunks > 0) {
            totalChunks
        } else {
            val maxIdx = activePeers.flatMap { it.chunks }.maxOrNull()
            if (maxIdx == null) 0 else maxIdx + 1
        }

        val freq = IntArray(effectiveTotal)
        for (p in activePeers) {
            for (c in p.chunks) {
                if (c in 0 until effectiveTotal) freq[c]++
            }
        }

        // Rarest-first among peer-held chunks, then origin-only chunks (freq == 0)
        val chunkOrder = (0 until effectiveTotal).sortedWith { a, b ->
            val fa = if (freq[a] == 0) Int.MAX_VALUE else freq[a]
            val fb = if (freq[b] == 0) Int.MAX_VALUE else freq[b]
            val cmp = fa.compareTo(fb)
            if (cmp != 0) cmp else a.compareTo(b)
        }

        val peerInfos = activePeers.map { p ->
            val sortedChunks = p.chunks.filter { it in 0 until effectiveTotal }.sorted()
            PeerSwarmInfo(
                peerId = p.peerId,
                ip = p.ip,
                httpPort = p.httpPort,
                webrtcCapable = p.webrtcCapable,
                haveCount = sortedChunks.size,
                chunks = sortedChunks,
                bitmapBase64 = encodeBitmapBase64(sortedChunks, effectiveTotal)
            )
        }.sortedByDescending { it.haveCount }

        return SwarmPlan(cartridgeId, effectiveTotal, chunkOrder, peerInfos)
    }

    fun getStats(nowMs: Long = System.currentTimeMillis()): SwarmStats {
        pruneStalePeers(nowMs)
        val distinctPeers = HashSet<String>()
        var peerUploaded = 0L
        for (map in peersByCartridge.values) {
            for (p in map.values) {
                synchronized(p) {
                    distinctPeers.add(p.peerId)
                    peerUploaded += p.bytesUploaded
                }
            }
        }
        return SwarmStats(
            totalPeers = distinctPeers.size,
            totalBytesUploaded = hostBytesServed.get() + peerUploaded,
            totalChunksServed = chunksServedCount.get(),
            cachedCartridges = cartridges.size
        )
    }
}

/**
 * Minimal, pure-Kotlin RFC 8259 JSON parser & serializer for AirMesh (zero Android/org.json dependencies).
 */
internal object AirJson {

    fun quote(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is Boolean, is Int, is Long, is Double, is Float -> value.toString()
        is Number -> value.toString()
        is String -> quote(value)
        is Map<*, *> -> buildString {
            append('{')
            var first = true
            for ((k, v) in value) {
                if (!first) append(',')
                first = false
                append(quote(k.toString())).append(':').append(stringify(v))
            }
            append('}')
        }
        is Iterable<*> -> buildString {
            append('[')
            var first = true
            for (item in value) {
                if (!first) append(',')
                first = false
                append(stringify(item))
            }
            append(']')
        }
        is IntArray -> buildString {
            append('[')
            value.forEachIndexed { i, v -> if (i > 0) append(','); append(v) }
            append(']')
        }
        else -> quote(value.toString())
    }

    fun parseObject(json: String): Map<String, Any?> {
        val parsed = Parser(json).parseValue()
        @Suppress("UNCHECKED_CAST")
        return parsed as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object")
    }

    fun parseValue(json: String): Any? = Parser(json).parseValue()

    private class Parser(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = s[pos]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseStr()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                '-', in '0'..'9' -> parseNum()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun expect(lit: String) {
            if (!s.startsWith(lit, pos)) throw IllegalArgumentException("Expected $lit at $pos")
            pos += lit.length
        }

        private fun parseObj(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected key at $pos")
                val k = parseStr()
                skipWs()
                if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val v = parseValue()
                map[k] = v
                skipWs()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated object")
                when (s[pos++]) {
                    ',' -> continue
                    '}' -> return map
                    else -> throw IllegalArgumentException("Expected ',' or '}' at ${pos - 1}")
                }
            }
        }

        private fun parseArr(): List<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated array")
                when (s[pos++]) {
                    ',' -> continue
                    ']' -> return list
                    else -> throw IllegalArgumentException("Expected ',' or ']' at ${pos - 1}")
                }
            }
        }

        private fun parseStr(): String {
            pos++ // "
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= s.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = s[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > s.length) throw IllegalArgumentException("Bad unicode escape")
                            val code = s.substring(pos, pos + 4).toInt(16)
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Bad escape \\$esc")
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNum(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val raw = s.substring(start, pos)
            return if (isFloat) raw.toDouble() else {
                val l = raw.toLong()
                if (l in Int.MIN_VALUE..Int.MAX_VALUE) l.toInt() else l
            }
        }
    }
}
