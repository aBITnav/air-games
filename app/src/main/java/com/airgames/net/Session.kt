// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.net

import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class Player(val id: Int, val name: String)

/** A game session. Offline sessions are always "host" with a single local player. */
abstract class Session {
    abstract val isHost: Boolean
    abstract val isOnline: Boolean
    abstract val localId: Int
    val players = ArrayList<Player>()

    var onGameMessage: ((Int, String) -> Unit)? = null
    var onPlayersChanged: (() -> Unit)? = null
    var onPlayerLeft: ((Int) -> Unit)? = null
    var onStart: ((String) -> Unit)? = null
    var onClosed: ((String) -> Unit)? = null

    /** Host → all guests. No-op offline. */
    open fun broadcast(msg: String) {}
    /** Host → one guest. */
    open fun sendTo(playerId: Int, msg: String) {}
    /** Guest → host. No-op offline/host. */
    open fun sendToHost(msg: String) {}
    open fun close() {}

    fun nameOf(id: Int) = players.firstOrNull { it.id == id }?.name ?: "Player $id"

    companion object {
        fun clean(s: String) = s.replace(Regex("[|;:,\\n\\r]"), " ").trim().take(24).ifEmpty { "Player" }
    }
}

class OfflineSession(name: String = "You") : Session() {
    override val isHost = true
    override val isOnline = false
    override val localId = 0
    init { players.add(Player(0, name)) }
}

class HostSession(private val name: String, private val gameName: String) : Session() {
    override val isHost = true
    override val isOnline = true
    override val localId = 0

    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private val clients = ConcurrentHashMap<Int, Conn>()
    @Volatile private var running = true
    @Volatile private var started = false
    private var server: ServerSocket? = null
    private var nextId = 1
    var hotspot: Hotspot? = null

    private inner class Conn(val id: Int, val sock: Socket) {
        val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
        fun send(line: String) {
            writer.execute {
                try { out.write(line); out.write("\n"); out.flush() } catch (_: Exception) { closeQuietly() }
            }
        }
        fun closeQuietly() { try { sock.close() } catch (_: Exception) {} }
    }

    fun start() {
        players.add(Player(0, clean(name)))
        thread(name = "ag-accept", isDaemon = true) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(Net.TCP_PORT))
                server = ss
                while (running) {
                    val s = ss.accept()
                    s.tcpNoDelay = true
                    handleClient(s)
                }
            } catch (e: Exception) {
                if (running) main.post { onClosed?.invoke("Couldn't host: ${e.message}") }
            }
        }
        thread(name = "ag-beacon", isDaemon = true) { beaconLoop() }
    }

    private fun handleClient(s: Socket) = thread(isDaemon = true) {
        var conn: Conn? = null
        try {
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val hello = reader.readLine()
            if (hello == null || !hello.startsWith("hello|")) { s.close(); return@thread }
            if (started) {
                s.getOutputStream().write("full\n".toByteArray()); s.close(); return@thread
            }
            val pname = clean(hello.substring(6))
            val id = synchronized(this) { nextId++ }
            val c = Conn(id, s)
            conn = c
            clients[id] = c
            c.send("welcome|$id")
            main.post { players.add(Player(id, pname)); sendPlayers(); onPlayersChanged?.invoke() }
            while (running) {
                val line = reader.readLine() ?: break
                if (line.startsWith("g|")) {
                    val p = line.substring(2)
                    main.post { onGameMessage?.invoke(id, p) }
                }
            }
        } catch (_: Exception) {
        }
        conn?.let { c ->
            clients.remove(c.id)
            main.post {
                players.removeAll { it.id == c.id }
                sendPlayers(); onPlayersChanged?.invoke(); onPlayerLeft?.invoke(c.id)
            }
        }
        try { s.close() } catch (_: Exception) {}
    }

    private fun sendPlayers() {
        val line = "players|" + players.joinToString(";") { "${it.id}:${it.name}" }
        for (c in clients.values) c.send(line)
    }

    private fun beaconLoop() {
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply { broadcast = true }
            while (running && !started) {
                val data = "AIRGAMES1|${Net.TCP_PORT}|${clean(name)}|${clean(gameName)}|${players.size}".toByteArray()
                for (addr in Net.broadcastAddresses()) {
                    try { sock.send(DatagramPacket(data, data.size, addr, Net.UDP_PORT)) } catch (_: Exception) {}
                }
                Thread.sleep(1000)
            }
        } catch (_: Exception) {
        } finally { sock?.close() }
    }

    fun startGame(gameId: String) {
        started = true
        for (c in clients.values) c.send("start|$gameId")
    }

    override fun broadcast(msg: String) { for (c in clients.values) c.send("g|$msg") }
    override fun sendTo(playerId: Int, msg: String) { clients[playerId]?.send("g|$msg") }

    override fun close() {
        if (!running) return
        running = false
        for (c in clients.values) { c.send("bye"); }
        writer.execute { for (c in clients.values) c.closeQuietly(); clients.clear() }
        writer.shutdown()
        try { server?.close() } catch (_: Exception) {}
        hotspot?.stop()
        hotspot = null
    }
}

class ClientSession(private val name: String) : Session() {
    override val isHost = false
    override val isOnline = true
    override var localId = -1; private set

    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private var sock: Socket? = null
    private var out: BufferedWriter? = null
    @Volatile private var running = true
    @Volatile private var hostIp: String = "127.0.0.1"
    val serverHostIp: String get() = hostIp

    fun connect(host: String, port: Int, onResult: (Boolean, String?) -> Unit) = thread(isDaemon = true) {
        hostIp = host
        try {
            val s = Socket()
            s.connect(InetSocketAddress(host, port), 3000)
            s.tcpNoDelay = true
            sock = s
            out = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
            send("hello|${clean(name)}")
            main.post { onResult(true, null) }
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            while (running) {
                val line = reader.readLine() ?: break
                handle(line)
            }
            if (running) main.post { onClosed?.invoke("Host disconnected") }
        } catch (e: Exception) {
            if (sock == null || out == null) main.post { onResult(false, e.message ?: "connection failed") }
            else if (running) main.post { onClosed?.invoke("Connection lost") }
        }
    }

    private fun handle(line: String) {
        when {
            line.startsWith("g|") -> { val p = line.substring(2); main.post { onGameMessage?.invoke(0, p) } }
            line.startsWith("welcome|") -> localId = line.substring(8).toIntOrNull() ?: -1
            line.startsWith("players|") -> {
                val list = line.substring(8).split(";").mapNotNull {
                    val i = it.indexOf(':'); if (i <= 0) null else Player(it.substring(0, i).toIntOrNull() ?: return@mapNotNull null, it.substring(i + 1))
                }
                main.post { players.clear(); players.addAll(list); onPlayersChanged?.invoke() }
            }
            line.startsWith("start|") -> { val g = line.substring(6); main.post { onStart?.invoke(g) } }
            line == "full" -> main.post { onClosed?.invoke("Game already started") }
            line == "bye" -> main.post { onClosed?.invoke("Host ended the game") }
        }
    }

    private fun send(line: String) {
        writer.execute { try { out?.write(line); out?.write("\n"); out?.flush() } catch (_: Exception) {} }
    }

    override fun sendToHost(msg: String) = send("g|$msg")

    override fun close() {
        if (!running) return
        running = false
        writer.execute { try { sock?.close() } catch (_: Exception) {} }
        writer.shutdown()
    }
}

object Net {
    const val TCP_PORT = 47800
    const val UDP_PORT = 47801

    fun broadcastAddresses(): List<InetAddress> {
        val out = ArrayList<InetAddress>()
        try {
            for (ni in java.net.NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.let { out.add(it) }
            }
        } catch (_: Exception) {}
        try { out.add(InetAddress.getByName("255.255.255.255")) } catch (_: Exception) {}
        return out
    }

    fun localIps(): List<String> {
        val out = ArrayList<String>()
        try {
            for (ni in java.net.NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses) if (a is java.net.Inet4Address) out.add(a.hostAddress ?: continue)
            }
        } catch (_: Exception) {}
        return out
    }
}
