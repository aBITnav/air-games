// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Pure-Kotlin RFC 6455 WebSocket Server (`:8081` by default, supports `port = 0` for JVM tests).
 * Implements full RFC 6455 framing: case-insensitive `Connection`/`Upgrade` token handshake,
 * `readExact()`, `MASK == 1` enforcement, `FIN == 0` continuation reassembly with interleaved
 * control frames, 2 MB payload cap (`1009`), per-client `writeLock`, room CRUD, host failover,
 * WebRTC signaling (`rtc_signal`), and pluggable `RoomGameHost`.
 */
class WsServer(
    private val port: Int = DEFAULT_PORT,
    private val chunkTracker: ChunkTracker = ChunkTracker()
) {

    companion object {
        const val DEFAULT_PORT = 8081
        const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024 // 2 MB
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        private const val OP_CONT = 0x0
        private const val OP_TEXT = 0x1
        private const val OP_BINARY = 0x2
        private const val OP_CLOSE = 0x8
        private const val OP_PING = 0x9
        private const val OP_PONG = 0xA

        fun computeAcceptKey(secWebSocketKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((secWebSocketKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }

        internal fun readExact(input: InputStream, len: Int): ByteArray {
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(buf, off, len - off)
                if (n < 0) throw EOFException("Unexpected EOF after $off/$len bytes")
                off += n
            }
            return buf
        }

        internal fun readHeaderBlock(input: BufferedInputStream, maxBytes: Int = 32768): ByteArray {
            val out = ByteArrayOutputStream(512)
            var state = 0
            while (out.size() < maxBytes) {
                val b = input.read()
                if (b < 0) break
                out.write(b)
                state = when {
                    state == 0 && b == '\r'.code -> 1
                    state == 1 && b == '\n'.code -> 2
                    state == 2 && b == '\r'.code -> 3
                    state == 3 && b == '\n'.code -> return out.toByteArray()
                    b == '\r'.code -> 1
                    else -> 0
                }
            }
            return out.toByteArray()
        }
    }

    data class RoomPlayer(
        val peerId: String,
        var name: String,
        var isHost: Boolean,
        val isNative: Boolean,
        val isBot: Boolean = false
    ) {
        fun toMap(): Map<String, Any?> = linkedMapOf(
            "peerId" to peerId,
            "name" to name,
            "isHost" to isHost,
            "isNative" to isNative,
            "isBot" to isBot
        )
    }

    data class RoomState(
        val roomId: String,
        val gameId: String,
        val title: String,
        var hostPeerId: String,
        var status: String,
        val maxPlayers: Int,
        val players: MutableList<RoomPlayer>
    ) {
        fun toMap(): Map<String, Any?> = linkedMapOf(
            "roomId" to roomId,
            "gameId" to gameId,
            "title" to title,
            "hostPeerId" to hostPeerId,
            "status" to status,
            "maxPlayers" to maxPlayers,
            "players" to players.map { it.toMap() }
        )
    }

    interface RoomEmitter {
        fun sendToPeer(peerId: String, jsonText: String)
        fun broadcastRoom(roomId: String, jsonText: String)
        fun broadcastGameMsg(roomId: String, fromPeerId: String, payload: Any?)
    }

    interface RoomGameHost {
        fun onRoomCreated(room: RoomState, emitter: RoomEmitter) {}
        fun onPlayerJoined(room: RoomState, player: RoomPlayer, emitter: RoomEmitter) {}
        fun onPlayerLeft(room: RoomState, playerId: String, emitter: RoomEmitter) {}
        fun onRoomStarted(room: RoomState, emitter: RoomEmitter) {}
        fun onGameMessage(room: RoomState, fromPlayerId: String, payload: Any?, rawJson: String, emitter: RoomEmitter) {}
    }

    private inner class ClientConn(
        val socket: Socket,
        val out: OutputStream,
        val remoteIp: String
    ) {
        val writeLock = Any()
        @Volatile var peerId: String = "p${peerSeq.incrementAndGet()}"
        @Volatile var name: String = "Guest"
        @Volatile var isNative: Boolean = false
        @Volatile var webrtcCapable: Boolean = true
        @Volatile var currentRoomId: String? = null
        @Volatile var closed = false

        fun sendText(text: String) {
            sendFrame(OP_TEXT, text.toByteArray(Charsets.UTF_8))
        }

        fun sendClose(code: Int, reason: String = "") {
            val rBytes = reason.toByteArray(Charsets.UTF_8)
            val maxReason = minOf(rBytes.size, 123)
            val payload = ByteArray(2 + maxReason)
            payload[0] = ((code ushr 8) and 0xFF).toByte()
            payload[1] = (code and 0xFF).toByte()
            System.arraycopy(rBytes, 0, payload, 2, maxReason)
            sendFrame(OP_CLOSE, payload)
        }

        fun sendFrame(opcode: Int, payload: ByteArray) {
            if (closed) return
            synchronized(writeLock) {
                if (closed) return
                try {
                    val len = payload.size
                    out.write(0x80 or (opcode and 0x0F))
                    when {
                        len <= 125 -> out.write(len)
                        len <= 65535 -> {
                            out.write(126)
                            out.write((len ushr 8) and 0xFF)
                            out.write(len and 0xFF)
                        }
                        else -> {
                            out.write(127)
                            val l = len.toLong()
                            for (shift in 56 downTo 0 step 8) {
                                out.write(((l ushr shift) and 0xFF).toInt())
                            }
                        }
                    }
                    if (len > 0) out.write(payload)
                    out.flush()
                } catch (_: Exception) {
                    closeQuietly()
                }
            }
        }

        fun closeQuietly() {
            closed = true
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val clients = ConcurrentHashMap<String, ClientConn>()
    private val allSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val rooms = ConcurrentHashMap<String, RoomState>()
    private val gameHosts = ConcurrentHashMap<String, RoomGameHost>()
    private val peerSeq = AtomicInteger(0)
    private val roomSeq = AtomicInteger(0)

    @Volatile var boundPort: Int = port
        private set

    @Volatile var relayOnly: Boolean = false
    @Volatile var defaultGameHost: RoomGameHost? = null
    @Volatile var onStateChanged: (() -> Unit)? = null

    private val emitter = object : RoomEmitter {
        override fun sendToPeer(peerId: String, jsonText: String) {
            clients[peerId]?.sendText(jsonText)
        }

        override fun broadcastRoom(roomId: String, jsonText: String) {
            val room = rooms[roomId] ?: return
            val ids = synchronized(room) { room.players.map { it.peerId } }
            for (pid in ids) {
                clients[pid]?.sendText(jsonText)
            }
        }

        override fun broadcastGameMsg(roomId: String, fromPeerId: String, payload: Any?) {
            val msg = AirJson.stringify(
                linkedMapOf(
                    "type" to "game_msg",
                    "roomId" to roomId,
                    "from" to fromPeerId,
                    "payload" to payload
                )
            )
            broadcastRoom(roomId, msg)
        }
    }

    fun registerGameHost(gameId: String, host: RoomGameHost) {
        gameHosts[gameId] = host
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        serverSocket = ss
        boundPort = ss.localPort

        acceptThread = thread(name = "airmesh-ws-accept", isDaemon = true) {
            while (running.get()) {
                try {
                    val sock = ss.accept()
                    sock.tcpNoDelay = true
                    allSockets.add(sock)
                    thread(name = "airmesh-ws-client", isDaemon = true) {
                        handleConnection(sock)
                    }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) {
            closeAllSockets()
            return
        }
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        closeAllSockets()
        clients.clear()
        rooms.clear()
    }

    private fun closeAllSockets() {
        for (c in clients.values) c.closeQuietly()
        for (s in allSockets) {
            try { s.close() } catch (_: Exception) {}
        }
        allSockets.clear()
    }

    fun connectedPeerCount(): Int = clients.size

    fun activeRoomCount(): Int = rooms.size

    fun listRoomsSnapshot(): List<Map<String, Any?>> =
        rooms.values.map { r -> synchronized(r) { r.toMap() } }.sortedBy { it["roomId"] as String }

    fun createRoomFromHttp(
        gameId: String,
        title: String?,
        hostName: String?,
        maxPlayers: Int?
    ): Map<String, Any?> {
        val roomId = "r${roomSeq.incrementAndGet()}"
        val cleanTitle = (title?.trim()?.takeIf { it.isNotEmpty() } ?: "$gameId Room").take(40)
        val cap = (maxPlayers ?: 8).coerceIn(2, 16)
        val room = RoomState(
            roomId = roomId,
            gameId = gameId,
            title = cleanTitle,
            hostPeerId = "",
            status = "waiting",
            maxPlayers = cap,
            players = mutableListOf()
        )
        rooms[roomId] = room
        gameHostFor(gameId)?.onRoomCreated(room, emitter)
        broadcastRoomsList()
        onStateChanged?.invoke()
        return synchronized(room) {
            room.toMap().toMutableMap().apply {
                if (!hostName.isNullOrBlank()) put("pendingHostName", hostName.trim().take(24))
            }
        }
    }

    private fun gameHostFor(gameId: String): RoomGameHost? = gameHosts[gameId] ?: defaultGameHost

    private fun handleConnection(sock: Socket) {
        var client: ClientConn? = null
        try {
            val input = BufferedInputStream(sock.getInputStream(), 8192)
            val out = sock.getOutputStream()

            val rawHeaderBytes = readHeaderBlock(input)
            if (rawHeaderBytes.isEmpty()) return
            val headerStr = String(rawHeaderBytes, Charsets.ISO_8859_1)
            val lines = headerStr.split("\r\n")
            if (lines.isEmpty()) return
            val reqLine = lines[0].split(" ")
            if (reqLine.size < 2 || reqLine[0] != "GET") {
                out.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush()
                return
            }

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim().lowercase()
                    val v = line.substring(colon + 1).trim()
                    headers[k] = if (headers.containsKey(k)) "${headers[k]}, $v" else v
                }
            }

            val connTokens = (headers["connection"] ?: "")
                .split(',')
                .map { it.trim().lowercase() }
            val upgradeVal = headers["upgrade"]?.trim()?.lowercase()
            val wsKey = headers["sec-websocket-key"]?.trim()

            if ("upgrade" !in connTokens || upgradeVal != "websocket" || wsKey.isNullOrEmpty()) {
                out.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush()
                return
            }

            val accept = computeAcceptKey(wsKey)
            val resp = "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            out.write(resp.toByteArray(Charsets.US_ASCII))
            out.flush()

            val remoteIp = sock.inetAddress?.hostAddress ?: "127.0.0.1"
            val conn = ClientConn(sock, out, remoteIp)
            client = conn
            clients[conn.peerId] = conn
            onStateChanged?.invoke()

            readFrameLoop(input, conn)
        } catch (_: Exception) {
        } finally {
            client?.let { c ->
                clients.remove(c.peerId)
                leaveCurrentRoom(c)
                chunkTracker.removePeerEverywhere(c.peerId)
                c.closeQuietly()
                onStateChanged?.invoke()
            }
            allSockets.remove(sock)
            try { sock.close() } catch (_: Exception) {}
        }
    }

    private fun readFrameLoop(input: BufferedInputStream, conn: ClientConn) {
        var fragOpcode = -1
        val fragBuffer = ByteArrayOutputStream()

        while (running.get() && !conn.closed) {
            val header = try {
                readExact(input, 2)
            } catch (_: EOFException) {
                break
            }

            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()

            // RFC 6455: all client-to-server frames MUST be masked
            if (!masked) {
                conn.sendClose(1002, "Client frames must be masked")
                break
            }

            if (len == 126L) {
                val ext = readExact(input, 2)
                len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
            } else if (len == 127L) {
                val ext = readExact(input, 8)
                len = 0L
                for (i in 0 until 8) {
                    len = (len shl 8) or (ext[i].toInt() and 0xFF).toLong()
                }
                if (len < 0) {
                    conn.sendClose(1002, "Invalid frame length")
                    break
                }
            }

            val isControl = (opcode and 0x08) != 0
            if (isControl) {
                if (!fin || len > 125L) {
                    conn.sendClose(1002, "Invalid control frame")
                    break
                }
            }

            if (len > MAX_PAYLOAD_BYTES) {
                conn.sendClose(1009, "Message too big")
                break
            }

            val maskKey = readExact(input, 4)
            val payload = if (len > 0) readExact(input, len.toInt()) else ByteArray(0)
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor (maskKey[i and 3].toInt() and 0xFF)).toByte()
            }

            when (opcode) {
                OP_CLOSE -> {
                    val code = if (payload.size >= 2) {
                        ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                    } else 1000
                    conn.sendClose(code)
                    break
                }
                OP_PING -> {
                    conn.sendFrame(OP_PONG, payload)
                }
                OP_PONG -> {
                    // Heartbeat ack
                }
                OP_TEXT, OP_BINARY -> {
                    if (fragOpcode != -1) {
                        conn.sendClose(1002, "Expected continuation frame")
                        break
                    }
                    if (fin) {
                        if (opcode == OP_TEXT) {
                            handleTextMessage(conn, String(payload, Charsets.UTF_8))
                        }
                    } else {
                        fragOpcode = opcode
                        fragBuffer.reset()
                        fragBuffer.write(payload)
                    }
                }
                OP_CONT -> {
                    if (fragOpcode == -1) {
                        conn.sendClose(1002, "Unexpected continuation frame")
                        break
                    }
                    if (fragBuffer.size().toLong() + payload.size > MAX_PAYLOAD_BYTES) {
                        conn.sendClose(1009, "Reassembled message too big")
                        break
                    }
                    fragBuffer.write(payload)
                    if (fin) {
                        val full = fragBuffer.toByteArray()
                        val op = fragOpcode
                        fragOpcode = -1
                        fragBuffer.reset()
                        if (op == OP_TEXT) {
                            handleTextMessage(conn, String(full, Charsets.UTF_8))
                        }
                    }
                }
                else -> {
                    conn.sendClose(1002, "Unsupported opcode")
                    break
                }
            }
        }
    }

    private fun handleTextMessage(conn: ClientConn, text: String) {
        val obj = try {
            AirJson.parseObject(text)
        } catch (_: Exception) {
            sendError(conn, "bad_request", "Invalid JSON")
            return
        }

        val type = obj["type"] as? String
        if (type.isNullOrBlank()) {
            sendError(conn, "bad_request", "Missing message type")
            return
        }

        when (type) {
            "hello" -> {
                val rawReqPeerId = (obj["peerId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val candidatePeerId = rawReqPeerId?.take(32)
                if (candidatePeerId != null && candidatePeerId != conn.peerId) {
                    val oldId = conn.peerId
                    if (clients.putIfAbsent(candidatePeerId, conn) == null) {
                        conn.peerId = candidatePeerId
                        clients.remove(oldId, conn)
                    }
                }
                conn.name = ((obj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: conn.name).take(24)
                conn.isNative = (obj["isNative"] as? Boolean) ?: false
                conn.webrtcCapable = (obj["webrtcCapable"] as? Boolean) ?: true

                conn.sendText(
                    AirJson.stringify(
                        linkedMapOf(
                            "type" to "welcome",
                            "peerId" to conn.peerId,
                            "name" to conn.name,
                            "relayOnly" to relayOnly,
                            "serverVersion" to "4.0.0"
                        )
                    )
                )
                conn.sendText(AirJson.stringify(linkedMapOf("type" to "rooms", "rooms" to listRoomsSnapshot())))
                onStateChanged?.invoke()
            }

            "room_list" -> {
                conn.sendText(AirJson.stringify(linkedMapOf("type" to "rooms", "rooms" to listRoomsSnapshot())))
            }

            "room_create" -> {
                val gameId = (obj["gameId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                if (gameId == null) {
                    sendError(conn, "bad_request", "Missing gameId")
                    return
                }
                leaveCurrentRoom(conn)
                val roomId = "r${roomSeq.incrementAndGet()}"
                val title = ((obj["title"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "${conn.name}'s Room").take(40)
                val maxPlayers = ((obj["maxPlayers"] as? Number)?.toInt() ?: 8).coerceIn(2, 16)
                val hostPlayer = RoomPlayer(conn.peerId, conn.name, isHost = true, isNative = conn.isNative)
                val room = RoomState(
                    roomId = roomId,
                    gameId = gameId,
                    title = title,
                    hostPeerId = conn.peerId,
                    status = "waiting",
                    maxPlayers = maxPlayers,
                    players = mutableListOf(hostPlayer)
                )
                rooms[roomId] = room
                conn.currentRoomId = roomId
                gameHostFor(gameId)?.onRoomCreated(room, emitter)
                broadcastRoomState(room)
                broadcastRoomsList()
                onStateChanged?.invoke()
            }

            "room_join" -> {
                val roomId = (obj["roomId"] as? String)?.trim()
                val room = roomId?.let { rooms[it] }
                if (room == null) {
                    sendError(conn, "not_found", "Room not found")
                    return
                }
                val newName = (obj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(24)
                if (newName != null) conn.name = newName

                if (conn.currentRoomId != roomId) {
                    leaveCurrentRoom(conn)
                }

                var joinedPlayer: RoomPlayer? = null
                synchronized(room) {
                    val existing = room.players.firstOrNull { it.peerId == conn.peerId }
                    if (existing != null) {
                        existing.name = conn.name
                        joinedPlayer = existing
                    } else {
                        if (room.players.size >= room.maxPlayers) {
                            sendError(conn, "room_full", "Room is full")
                            return
                        }
                        val becomesHost = room.players.isEmpty() || !clients.containsKey(room.hostPeerId)
                        if (becomesHost) {
                            room.players.forEach { it.isHost = false }
                            room.hostPeerId = conn.peerId
                        }
                        val p = RoomPlayer(conn.peerId, conn.name, isHost = becomesHost, isNative = conn.isNative)
                        room.players.add(p)
                        joinedPlayer = p
                    }
                    conn.currentRoomId = room.roomId
                }
                joinedPlayer?.let { gameHostFor(room.gameId)?.onPlayerJoined(room, it, emitter) }
                broadcastRoomState(room)
                broadcastRoomsList()
                onStateChanged?.invoke()
            }

            "room_leave" -> {
                leaveCurrentRoom(conn)
                onStateChanged?.invoke()
            }

            "room_start" -> {
                val roomId = (obj["roomId"] as? String)?.trim() ?: conn.currentRoomId
                val room = roomId?.let { rooms[it] }
                if (room == null) {
                    sendError(conn, "not_found", "Room not found")
                    return
                }
                synchronized(room) {
                    if (room.hostPeerId != conn.peerId && clients.containsKey(room.hostPeerId)) {
                        sendError(conn, "not_host", "Only the room host can start")
                        return
                    }
                    room.status = "playing"
                }
                gameHostFor(room.gameId)?.onRoomStarted(room, emitter)
                broadcastRoomState(room)
                broadcastRoomsList()
                onStateChanged?.invoke()
            }

            "game_msg" -> {
                val roomId = (obj["roomId"] as? String)?.trim() ?: conn.currentRoomId
                val room = roomId?.let { rooms[it] }
                if (room == null) {
                    sendError(conn, "not_found", "Not in a room")
                    return
                }
                val isMember = synchronized(room) {
                    conn.currentRoomId == room.roomId && room.players.any { it.peerId == conn.peerId }
                }
                if (!isMember) {
                    sendError(conn, "not_in_room", "Join room first")
                    return
                }
                val payload = obj["payload"]
                val targetPeer = (obj["to"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val host = gameHostFor(room.gameId)
                if (host != null) {
                    host.onGameMessage(room, conn.peerId, payload, text, emitter)
                } else {
                    val outJson = AirJson.stringify(
                        linkedMapOf(
                            "type" to "game_msg",
                            "roomId" to room.roomId,
                            "from" to conn.peerId,
                            "payload" to payload
                        )
                    )
                    if (targetPeer != null) {
                        clients[targetPeer]?.sendText(outJson)
                    } else {
                        emitter.broadcastRoom(room.roomId, outJson)
                    }
                }
            }

            "rtc_signal" -> {
                val target = (obj["to"] as? String)?.trim()
                val targetConn = target?.let { clients[it] }
                if (targetConn == null) {
                    sendError(conn, "not_found", "Target peer not connected")
                    return
                }
                val outJson = AirJson.stringify(
                    linkedMapOf(
                        "type" to "rtc_signal",
                        "from" to conn.peerId,
                        "signal" to obj["signal"]
                    )
                )
                targetConn.sendText(outJson)
            }

            "swarm_have" -> {
                val cartridgeId = (obj["cartridgeId"] as? String)?.trim()
                if (cartridgeId.isNullOrEmpty()) {
                    sendError(conn, "bad_request", "Missing cartridgeId")
                    return
                }
                @Suppress("UNCHECKED_CAST")
                val rawHave = obj["have"] as? List<Any?> ?: emptyList()
                val have = rawHave.mapNotNull { (it as? Number)?.toInt() }
                val bytesUploaded = (obj["bytesUploaded"] as? Number)?.toLong() ?: 0L
                val httpPort = (obj["httpPort"] as? Number)?.toInt()
                val webrtc = (obj["webrtcCapable"] as? Boolean) ?: conn.webrtcCapable

                chunkTracker.announcePeer(
                    peerId = conn.peerId,
                    ip = conn.remoteIp,
                    cartridgeId = cartridgeId,
                    haveIndices = have,
                    webrtcCapable = webrtc,
                    httpPort = httpPort,
                    bytesUploaded = bytesUploaded
                )
                val stats = chunkTracker.getStats()
                val statsMsg = AirJson.stringify(
                    linkedMapOf(
                        "type" to "swarm_stats",
                        "cartridgeId" to cartridgeId,
                        "connectedPeers" to maxOf(clients.size, stats.totalPeers),
                        "totalBytesUploaded" to stats.totalBytesUploaded
                    )
                )
                for (c in clients.values) c.sendText(statsMsg)
                onStateChanged?.invoke()
            }

            else -> {
                sendError(conn, "bad_request", "Unknown message type: $type")
            }
        }
    }

    private fun leaveCurrentRoom(conn: ClientConn) {
        val roomId = conn.currentRoomId ?: return
        conn.currentRoomId = null
        val room = rooms[roomId] ?: return
        var removedEmpty = false
        synchronized(room) {
            val wasHost = room.hostPeerId == conn.peerId
            room.players.removeAll { it.peerId == conn.peerId }
            if (room.players.isEmpty()) {
                rooms.remove(roomId)
                removedEmpty = true
            } else if (wasHost) {
                val nextHost = room.players.first()
                nextHost.isHost = true
                room.hostPeerId = nextHost.peerId
            }
        }
        gameHostFor(room.gameId)?.onPlayerLeft(room, conn.peerId, emitter)
        if (!removedEmpty) {
            broadcastRoomState(room)
        }
        broadcastRoomsList()
    }

    private fun broadcastRoomState(room: RoomState) {
        val json = synchronized(room) {
            AirJson.stringify(linkedMapOf("type" to "room_state", "room" to room.toMap()))
        }
        emitter.broadcastRoom(room.roomId, json)
    }

    private fun broadcastRoomsList() {
        val json = AirJson.stringify(linkedMapOf("type" to "rooms", "rooms" to listRoomsSnapshot()))
        for (c in clients.values) c.sendText(json)
    }

    private fun sendError(conn: ClientConn, code: String, message: String) {
        conn.sendText(
            AirJson.stringify(
                linkedMapOf("type" to "error", "code" to code, "message" to message)
            )
        )
    }
}
