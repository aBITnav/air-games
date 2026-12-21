// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.airgames.MainActivity
import com.airgames.games.partyweb.PartyRoomEngine
import com.airgames.net.Device
import com.airgames.net.Hotspot
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Android 14 Foreground Service (`connectedDevice|dataSync`) owning the AirMesh server lifecycle
 * (`HttpServer` :8080, `WsServer` :8081, `PeerChunkServer` :8082, `NsdAdvertiser`) and
 * `Hotspot` (`LocalOnlyHotspot`) so navigating away or locking the host screen keeps sessions alive.
 */
class AirMeshService : Service() {

    data class RoomSummary(
        val roomId: String,
        val gameId: String,
        val title: String,
        val status: String,
        val playerCount: Int,
        val maxPlayers: Int
    )

    data class ServiceSnapshot(
        val running: Boolean,
        val ready: Boolean,
        val hotspotActive: Boolean,
        val ssid: String,
        val passphrase: String,
        val hotspotError: String?,
        val ips: List<String>,
        val selectedIpIndex: Int,
        val currentIp: String,
        val httpPort: Int,
        val wsPort: Int,
        val peerChunkPort: Int,
        val relayOnly: Boolean,
        val connectedPeers: Int,
        val activeRooms: Int,
        val bytesUploaded: Long,
        val chunksServed: Long,
        val rooms: List<RoomSummary>
    )

    inner class LocalBinder : Binder() {
        fun getService(): AirMeshService = this@AirMeshService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var hotspot: Hotspot? = null
    private var httpServer: HttpServer? = null
    private var wsServer: WsServer? = null
    private var peerChunkServer: PeerChunkServer? = null
    private var nsdAdvertiser: NsdAdvertiser? = null
    private var partyRoomEngine: PartyRoomEngine? = null

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureNotificationChannel()
        hotspot = Hotspot(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllServices()
                if (Build.VERSION.SDK_INT >= 24) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val notif = buildNotification("AirMesh server running on :${HttpServer.DEFAULT_PORT}")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (intent?.hasExtra(EXTRA_RELAY_ONLY) == true) {
            relayOnlyFlag = intent.getBooleanExtra(EXTRA_RELAY_ONLY, false)
            wsServer?.relayOnly = relayOnlyFlag
        }

        ensureServersStarted()

        if (intent?.getBooleanExtra(EXTRA_START_HOTSPOT, false) == true) {
            startHotspotInternal()
        }

        notifyListeners()
        return START_STICKY
    }

    override fun onDestroy() {
        stopAllServices()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    private fun ensureServersStarted() {
        if (isRunning) return
        val myGen: Long
        val myLatch: CountDownLatch
        synchronized(serverLock) {
            if (isRunning) return
            stoppedFlag = false
            readyFlag = false
            isRunning = true
            myGen = ++bootGeneration
            if (readyLatch.count == 0L) {
                readyLatch = CountDownLatch(1)
            }
            myLatch = readyLatch
        }

        thread(name = "airmesh-boot", isDaemon = true) {
            try {
                scanAssetCartridges()
                var startedHttpPort = HttpServer.DEFAULT_PORT
                var failedMsg: String? = null

                synchronized(serverLock) {
                    if (stoppedFlag || bootGeneration != myGen) {
                        myLatch.countDown()
                        return@thread
                    }
                    var ws: WsServer? = null
                    var pcs: PeerChunkServer? = null
                    var http: HttpServer? = null
                    var nsd: NsdAdvertiser? = null
                    var engine: PartyRoomEngine? = null
                    try {
                        val createdEngine = PartyRoomEngine()
                        engine = createdEngine
                        val createdWs = WsServer(WsServer.DEFAULT_PORT, sharedTracker).apply {
                            relayOnly = relayOnlyFlag
                            for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
                                registerGameHost(gameId, createdEngine)
                            }
                            for ((gameId, host) in pendingGameHosts) {
                                registerGameHost(gameId, host)
                            }
                            onStateChanged = { notifyListeners() }
                        }
                        createdWs.start()
                        ws = createdWs

                        val createdPcs = PeerChunkServer(PeerChunkServer.DEFAULT_PORT, sharedTracker)
                        createdPcs.start()
                        pcs = createdPcs

                        val createdHttp = HttpServer(
                            port = HttpServer.DEFAULT_PORT,
                            chunkTracker = sharedTracker,
                            wsServer = createdWs,
                            assetLoader = { assetPath -> loadAssetBytes(assetPath) },
                            apkFileProvider = {
                                val dir = applicationInfo.sourceDir
                                if (dir.isNullOrEmpty()) null else File(dir)
                            },
                            infoProvider = {
                                HttpServer.InfoSnapshot(
                                    hostName = Device.name(this@AirMeshService),
                                    version = "4.2.0",
                                    ips = prioritizedIps(),
                                    wsPort = createdWs.boundPort,
                                    httpPort = HttpServer.DEFAULT_PORT,
                                    peerChunkPort = createdPcs.boundPort,
                                    relayOnly = relayOnlyFlag
                                )
                            }
                        )
                        createdHttp.start()
                        http = createdHttp
                        startedHttpPort = createdHttp.boundPort

                        val createdNsd = NsdAdvertiser(this@AirMeshService)
                        createdNsd.start(createdHttp.boundPort)
                        nsd = createdNsd

                        partyRoomEngine = createdEngine
                        wsServer = createdWs
                        peerChunkServer = createdPcs
                        httpServer = createdHttp
                        nsdAdvertiser = createdNsd
                        readyFlag = true
                        myLatch.countDown()
                    } catch (e: Exception) {
                        try { nsd?.stop() } catch (_: Exception) {}
                        try { http?.stop() } catch (_: Exception) {}
                        try { pcs?.stop() } catch (_: Exception) {}
                        try { ws?.stop() } catch (_: Exception) {}
                        try { engine?.shutdown() } catch (_: Exception) {}
                        readyFlag = false
                        isRunning = false
                        failedMsg = e.message ?: "AirMesh start failed"
                        myLatch.countDown()
                    }
                }

                if (failedMsg != null) {
                    hotspotErrorText = failedMsg
                } else {
                    updateNotification("Portal http://${currentIp()}:$startedHttpPort")
                }
                notifyListeners()
            } catch (e: Exception) {
                synchronized(serverLock) {
                    hotspotErrorText = e.message ?: "AirMesh start failed"
                    readyFlag = false
                    isRunning = false
                    myLatch.countDown()
                }
                notifyListeners()
            }
        }
    }

    private fun stopAllServices() {
        synchronized(serverLock) {
            stoppedFlag = true
            bootGeneration++
            isRunning = false
            readyFlag = false
            val oldLatch = readyLatch

            try { hotspot?.stop() } catch (_: Exception) {}
            hotspotActiveFlag = false
            hotspotSsid = ""
            hotspotPass = ""

            try { nsdAdvertiser?.stop() } catch (_: Exception) {}
            nsdAdvertiser = null

            try { peerChunkServer?.stop() } catch (_: Exception) {}
            peerChunkServer = null

            try { wsServer?.stop() } catch (_: Exception) {}
            wsServer = null

            try { partyRoomEngine?.shutdown() } catch (_: Exception) {}
            partyRoomEngine = null

            try { httpServer?.stop() } catch (_: Exception) {}
            httpServer = null

            readyLatch = CountDownLatch(1)
            oldLatch.countDown()
            notifyListeners()
        }
    }

    private fun startHotspotInternal() {
        val hs = hotspot ?: return
        if (hs.active) return
        hotspotErrorText = null
        mainHandler.post {
            hs.start(
                onReady = { ssid, pass ->
                    hotspotActiveFlag = true
                    hotspotSsid = ssid
                    hotspotPass = pass
                    hotspotErrorText = null
                    updateNotification("Wi-Fi $ssid · http://${currentIp()}:${httpServer?.boundPort ?: HttpServer.DEFAULT_PORT}")
                    notifyListeners()
                },
                onFail = { err ->
                    hotspotActiveFlag = false
                    hotspotErrorText = err
                    notifyListeners()
                }
            )
        }
    }

    private fun stopHotspotInternal() {
        try { hotspot?.stop() } catch (_: Exception) {}
        hotspotActiveFlag = false
        hotspotSsid = ""
        hotspotPass = ""
        notifyListeners()
    }

    private fun loadAssetBytes(path: String): ByteArray? = try {
        assets.open(path).use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

    private fun scanAssetCartridges() {
        val gameIds = try {
            assets.list("airmesh/games")?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        for (id in gameIds) {
            val files = LinkedHashMap<String, ByteArray>()
            collectAssetTree("airmesh/games/$id", "", files)
            if (files.isNotEmpty()) {
                val meta = cartridgeMetadata[id]
                sharedTracker.registerFiles(
                    id = id,
                    name = meta?.name ?: id,
                    version = meta?.version ?: "1.0.0",
                    entry = meta?.entry ?: "index.html",
                    files = files,
                    tagline = meta?.tagline ?: "",
                    category = meta?.category ?: "Viral",
                    minPlayers = meta?.minPlayers ?: 2,
                    maxPlayers = meta?.maxPlayers ?: 10
                )
            }
        }
    }

    private fun collectAssetTree(baseDir: String, relPrefix: String, out: MutableMap<String, ByteArray>) {
        val entries = try {
            assets.list(baseDir) ?: return
        } catch (_: Exception) {
            return
        }
        for (name in entries) {
            val fullPath = "$baseDir/$name"
            val relPath = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
            val sub = try {
                assets.list(fullPath)
            } catch (_: Exception) {
                null
            }
            if (sub != null && sub.isNotEmpty()) {
                collectAssetTree(fullPath, relPath, out)
            } else {
                loadAssetBytes(fullPath)?.let { out[relPath] = it }
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "AirMesh LAN Server",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps offline AirMesh hotspot & multiplayer server active"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pending = PendingIntent.getActivity(this, 0, launchIntent, piFlags)
        val iconRes = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.stat_sys_data_bluetooth

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("AirMesh Offline Server")
            .setContentText(text)
            .setSmallIcon(iconRes)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (_: Exception) {}
    }

    companion object {
        const val CHANNEL_ID = "airmesh_server"
        const val NOTIF_ID = 4080
        const val ACTION_START = "com.airgames.airmesh.START"
        const val ACTION_STOP = "com.airgames.airmesh.STOP"
        const val EXTRA_START_HOTSPOT = "start_hotspot"
        const val EXTRA_RELAY_ONLY = "relay_only"

        private val serverLock = Any()
        @Volatile private var activeInstance: AirMeshService? = null
        @Volatile private var readyLatch = CountDownLatch(1)
        @Volatile private var stoppedFlag = false
        private var bootGeneration = 0L

        @Volatile var isRunning: Boolean = false
            private set

        @Volatile private var readyFlag: Boolean = false
        @Volatile private var hotspotActiveFlag: Boolean = false
        @Volatile private var hotspotSsid: String = ""
        @Volatile private var hotspotPass: String = ""
        @Volatile private var hotspotErrorText: String? = null
        @Volatile private var relayOnlyFlag: Boolean = false
        @Volatile private var selectedIpIndex: Int = 0

        val sharedTracker = ChunkTracker()
        private val pendingGameHosts = ConcurrentHashMap<String, WsServer.RoomGameHost>()
        private val listeners = CopyOnWriteArraySet<(ServiceSnapshot) -> Unit>()

        data class CartridgeMeta(
            val name: String,
            val version: String = "1.0.0",
            val entry: String = "index.html",
            val tagline: String = "",
            val category: String = "Viral",
            val minPlayers: Int = 2,
            val maxPlayers: Int = 10
        )

        private val cartridgeMetadata = ConcurrentHashMap<String, CartridgeMeta>().apply {
            put("impostor", CartridgeMeta("Impostor Air", "4.1.0", "index.html", "Cabin tasks, vents & emergency votes", "Viral", 4, 10))
            put("sketch", CartridgeMeta("Sketch Rush", "4.1.0", "index.html", "Real-time drawing & live speed guesses", "Viral", 2, 10))
            put("telephone", CartridgeMeta("Broken Phone", "4.1.0", "index.html", "Draw, guess & hilarious comic reveal", "Viral", 3, 10))
            put("spygrid", CartridgeMeta("Spy Grid", "4.1.0", "index.html", "5x5 team word clues & secret keycard", "Viral", 4, 10))
            put("bombword", CartridgeMeta("Bomb Word", "4.1.0", "index.html", "Type a syllable word before the fuse blows", "Viral", 2, 10))
            put("bluff", CartridgeMeta("Bluff Clash", "4.1.0", "index.html", "Write witty bluffs & vote head-to-head", "Viral", 3, 10))
            put("mafia", CartridgeMeta("Nightfall Mafia", "4.1.0", "index.html", "Secret roles, night actions & town votes", "Viral", 4, 12))
        }

        fun registerCartridgeMeta(id: String, meta: CartridgeMeta) {
            cartridgeMetadata[id] = meta
        }

        fun registerGameHost(gameId: String, host: WsServer.RoomGameHost) {
            pendingGameHosts[gameId] = host
            activeInstance?.wsServer?.registerGameHost(gameId, host)
        }

        fun wsServer(): WsServer? = activeInstance?.wsServer

        fun start(ctx: Context, startHotspot: Boolean = false, relayOnly: Boolean = false) {
            val intent = Intent(ctx, AirMeshService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_START_HOTSPOT, startHotspot)
                putExtra(EXTRA_RELAY_ONLY, relayOnly)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun stop(ctx: Context) {
            val intent = Intent(ctx, AirMeshService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                ctx.startService(intent)
            } catch (_: Exception) {
                activeInstance?.stopAllServices()
            }
        }

        fun awaitReady(timeoutMs: Long = 3000L): Boolean {
            if (readyFlag && isRunning) return true
            return try {
                readyLatch.await(timeoutMs, TimeUnit.MILLISECONDS) && readyFlag && isRunning
            } catch (_: InterruptedException) {
                false
            }
        }

        fun startHotspot() {
            activeInstance?.startHotspotInternal()
        }

        fun stopHotspot() {
            activeInstance?.stopHotspotInternal()
        }

        fun setRelayOnly(enabled: Boolean) {
            relayOnlyFlag = enabled
            activeInstance?.wsServer?.relayOnly = enabled
            notifyListeners()
        }

        fun selectNextIp(): String {
            val list = prioritizedIps()
            if (list.isEmpty()) return "127.0.0.1"
            selectedIpIndex = (selectedIpIndex + 1) % list.size
            notifyListeners()
            return list[selectedIpIndex]
        }

        fun currentIp(): String {
            val list = prioritizedIps()
            if (list.isEmpty()) return "127.0.0.1"
            val idx = selectedIpIndex.coerceIn(0, list.lastIndex)
            return list[idx]
        }

        /**
         * Returns local IPv4 addresses sorted by AirMesh LAN/hotspot priority:
         * `ap*`, `swlan*`, `wlan*`, `p2p*` first; generic non-cellular next; cellular/VPN (`rmnet*`, `tun*`, `v4-*`, `ccmni*`) last.
         */
        fun prioritizedIps(): List<String> = HttpServer.prioritizedIps()

        /** Pure-Kotlin interface IP ranking helper (delegates to [HttpServer.prioritizeInterfacePairs]). */
        fun prioritizeInterfacePairs(pairs: List<Pair<String, String>>): List<String> =
            HttpServer.prioritizeInterfacePairs(pairs)

        fun snapshot(): ServiceSnapshot {
            val inst = activeInstance
            val ips = prioritizedIps()
            val idx = if (ips.isEmpty()) 0 else selectedIpIndex.coerceIn(0, ips.lastIndex)
            val curIp = if (ips.isEmpty()) "127.0.0.1" else ips[idx]
            val ws = inst?.wsServer
            val stats = sharedTracker.getStats()
            val roomSummaries = ws?.listRoomsSnapshot()?.map { m ->
                @Suppress("UNCHECKED_CAST")
                val players = m["players"] as? List<Any?> ?: emptyList()
                RoomSummary(
                    roomId = (m["roomId"] as? String) ?: "",
                    gameId = (m["gameId"] as? String) ?: "",
                    title = (m["title"] as? String) ?: "",
                    status = (m["status"] as? String) ?: "waiting",
                    playerCount = players.size,
                    maxPlayers = (m["maxPlayers"] as? Number)?.toInt() ?: 8
                )
            } ?: emptyList()

            return ServiceSnapshot(
                running = isRunning,
                ready = readyFlag,
                hotspotActive = hotspotActiveFlag,
                ssid = hotspotSsid,
                passphrase = hotspotPass,
                hotspotError = hotspotErrorText,
                ips = ips,
                selectedIpIndex = idx,
                currentIp = curIp,
                httpPort = inst?.httpServer?.boundPort ?: HttpServer.DEFAULT_PORT,
                wsPort = ws?.boundPort ?: WsServer.DEFAULT_PORT,
                peerChunkPort = inst?.peerChunkServer?.boundPort ?: PeerChunkServer.DEFAULT_PORT,
                relayOnly = relayOnlyFlag,
                connectedPeers = maxOf(ws?.connectedPeerCount() ?: 0, stats.totalPeers),
                activeRooms = ws?.activeRoomCount() ?: 0,
                bytesUploaded = stats.totalBytesUploaded,
                chunksServed = stats.totalChunksServed,
                rooms = roomSummaries
            )
        }

        fun registerListener(listener: (ServiceSnapshot) -> Unit) {
            listeners.add(listener)
        }

        fun unregisterListener(listener: (ServiceSnapshot) -> Unit) {
            listeners.remove(listener)
        }

        private fun notifyListeners() {
            if (listeners.isEmpty()) return
            val snap = snapshot()
            for (l in listeners) {
                try { l(snap) } catch (_: Exception) {}
            }
        }
    }
}
