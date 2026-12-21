// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.partyweb

import com.airgames.airmesh.AirJson
import com.airgames.airmesh.WsServer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/**
 * Server-authoritative room state engine & AI bot director for all 7 AirMesh Party games:
 * `impostor`, `sketch`, `telephone`, `spygrid`, `bombword`, `bluff`, `mafia`.
 *
 * Pure Kotlin + `WsServer.RoomGameHost` + `AirJson` (zero Android `Context` dependencies;
 * directly unit-testable on the JVM).
 */
class PartyRoomEngine : WsServer.RoomGameHost {

    companion object {
        val SUPPORTED_GAMES = setOf(
            "impostor", "sketch", "telephone", "spygrid", "bombword", "bluff", "mafia"
        )

        private const val TICK_MS = 500L
        private val BOT_NAMES = listOf(
            "Bot-Nova", "Bot-Atlas", "Bot-Vega", "Bot-Orion", "Bot-Echo",
            "Bot-Zephyr", "Bot-Pulse", "Bot-Comet", "Bot-Delta", "Bot-Pixel",
            "Bot-Kestrel", "Bot-Flux"
        )

        fun minPlayersFor(gameId: String): Int = when (gameId) {
            "impostor" -> 4
            "sketch" -> 2
            "telephone" -> 3
            "spygrid" -> 4
            "bombword" -> 2
            "bluff" -> 3
            "mafia" -> 4
            else -> 2
        }

        fun maxPlayersFor(gameId: String): Int = when (gameId) {
            "mafia" -> 12
            else -> 10
        }

        fun defaultBotTargetFor(gameId: String): Int = when (gameId) {
            "impostor" -> 5
            "sketch" -> 4
            "telephone" -> 4
            "spygrid" -> 4
            "bombword" -> 4
            "bluff" -> 4
            "mafia" -> 6
            else -> 4
        }
    }

    private data class Participant(
        val id: String,
        var name: String,
        var isBot: Boolean,
        var isHost: Boolean,
        var score: Int = 0,
        var alive: Boolean = true,
        // Impostor fields
        var room: String = "Lounge",
        var role: String = "",
        var team: String = "",
        var killCooldown: Double = 0.0,
        var emergencyUsed: Boolean = false,
        var tasks: MutableList<ImpostorTask> = mutableListOf(),
        // Bomb Word fields
        var lives: Int = 3,
        // Bot pacing
        var nextBotActionAtMs: Long = 0L
    ) {
        fun toPublicMap(revealRoles: Boolean = false): Map<String, Any?> {
            val m = linkedMapOf<String, Any?>(
                "id" to id,
                "name" to name,
                "isBot" to isBot,
                "isHost" to isHost,
                "score" to score,
                "alive" to alive,
                "room" to room,
                "lives" to lives
            )
            if (team.isNotEmpty()) m["team"] = team
            if (revealRoles && role.isNotEmpty()) m["role"] = role
            return m
        }
    }

    private data class ImpostorTask(
        val id: String,
        val kind: String,
        val room: String,
        var done: Boolean = false
    ) {
        fun toMap(): Map<String, Any?> = linkedMapOf(
            "id" to id,
            "kind" to kind,
            "room" to room,
            "done" to done
        )
    }

    private data class DeadBody(
        val id: String,
        val name: String,
        val room: String,
        var reported: Boolean = false
    ) {
        fun toMap(): Map<String, Any?> = linkedMapOf(
            "id" to id,
            "name" to name,
            "room" to room,
            "reported" to reported
        )
    }

    private data class ChatEntry(
        val id: Int,
        val senderId: String,
        val senderName: String,
        val text: String,
        val system: Boolean = false,
        val correct: Boolean = false
    ) {
        fun toMap(): Map<String, Any?> = linkedMapOf(
            "id" to id,
            "senderId" to senderId,
            "senderName" to senderName,
            "text" to text,
            "system" to system,
            "correct" to correct
        )
    }

    private data class PhoneStep(
        val stepIdx: Int,
        val type: String, // "prompt", "draw", "guess"
        val authorId: String,
        val authorName: String,
        var text: String = "",
        var strokes: List<Any?> = emptyList()
    ) {
        fun toMap(): Map<String, Any?> = linkedMapOf(
            "stepIdx" to stepIdx,
            "type" to type,
            "authorId" to authorId,
            "authorName" to authorName,
            "text" to text,
            "strokes" to strokes
        )
    }

    private data class PhoneBook(
        val ownerId: String,
        val ownerName: String,
        val steps: MutableList<PhoneStep> = mutableListOf()
    )

    private data class BluffMatchup(
        val idx: Int,
        val prompt: String,
        val playerAId: String,
        val playerBId: String,
        var answerA: String = "",
        var answerB: String = "",
        val votes: MutableMap<String, String> = LinkedHashMap() // voterId -> "A" | "B"
    )

    private sealed class OutMsg {
        data class Broadcast(val roomId: String, val payload: Map<String, Any?>) : OutMsg()
        data class Peer(val peerId: String, val roomId: String, val payload: Map<String, Any?>) : OutMsg()
    }

    private class GameRoom(
        val roomId: String,
        val gameId: String,
        var emitter: WsServer.RoomEmitter
    ) {
        var phase: String = "waiting"
        var subPhase: String = ""
        var round: Int = 0
        var totalRounds: Int = 1
        var phaseEndsAtMs: Long = 0L
        var difficulty: Int = 1 // 0=EASY, 1=NORMAL, 2=HARD, 3=INSANE
        var banner: String = ""
        var winner: String? = null
        var botsRequested: Int = 0
        val players = mutableListOf<Participant>()
        val chat = mutableListOf<ChatEntry>()
        var chatSeq = 1
        var botSeq = 1
        var lastTickMs = System.currentTimeMillis()

        // ---- Impostor state ----
        val bodies = mutableListOf<DeadBody>()
        var lightsOut: Boolean = false
        var sabotageCooldownAtMs: Long = 0L
        val votes = LinkedHashMap<String, String>() // voterId -> targetId | "skip"
        var ejectedId: String? = null
        var ejectedName: String? = null
        var ejectedWasImpostor: Boolean? = null

        // ---- Sketch state ----
        var drawerId: String = ""
        var secretWord: String = ""
        var revealedIndices = mutableSetOf<Int>()
        var nextHintAtMs: Long = 0L
        val strokes = mutableListOf<Any?>()
        val guessedIds = mutableSetOf<String>()
        val usedWords = mutableSetOf<String>()
        var botStrokeProgress: Int = 0

        // ---- Broken Phone state ----
        val phoneBooks = mutableListOf<PhoneBook>()
        var phoneStepIdx: Int = 0
        var phoneTotalSteps: Int = 0
        val phoneSubmittedIds = mutableSetOf<String>()
        var revealBookIdx: Int = 0
        var revealStepIdx: Int = 0

        // ---- Spy Grid state ----
        val spyWords = mutableListOf<String>()
        val spyColors = mutableListOf<String>() // "red", "blue", "neutral", "assassin"
        val spyRevealed = BooleanArray(25)
        var activeTeam: String = "red"
        var currentClueWord: String = ""
        var currentClueCount: Int = 0
        var guessesLeft: Int = 0

        // ---- Bomb Word state ----
        var bombHolderId: String = ""
        var activeSyllable: String = "TR"
        var bombDurationMs: Long = 12000L
        var lastWord: String = ""
        var lastWordBy: String = ""
        var liveDraft: String = ""

        // ---- Bluff Clash state ----
        val bluffMatchups = mutableListOf<BluffMatchup>()
        var activeMatchupIdx: Int = 0

        // ---- Mafia state ----
        var mafiaTargetId: String? = null
        var doctorSaveId: String? = null
        var detectiveTargetId: String? = null
        var detectiveInspectText: String = ""
        var dawnSummary: String = ""
        val nightActedIds = mutableSetOf<String>()
        var dayNumber: Int = 1

        fun timeLeftSec(nowMs: Long): Int {
            if (phaseEndsAtMs <= 0L) return 0
            return ((phaseEndsAtMs - nowMs + 999L) / 1000L).toInt().coerceAtLeast(0)
        }
    }

    private val rooms = ConcurrentHashMap<String, GameRoom>()
    private val msgIdSeq = AtomicInteger(1)
    private val schedulerLock = Any()
    private var scheduler: ScheduledExecutorService? = null
    private var tickTask: ScheduledFuture<*>? = null
    @Volatile private var isShutdown = false

    private fun ensureSchedulerRunning() {
        synchronized(schedulerLock) {
            if (isShutdown) {
                isShutdown = false
            }
            val current = scheduler
            if (current == null || current.isShutdown) {
                val exec = Executors.newSingleThreadScheduledExecutor { r ->
                    Thread(r, "airmesh-party-engine").apply { isDaemon = true }
                }
                scheduler = exec
                tickTask = exec.scheduleAtFixedRate(
                    { safeTickAll() },
                    TICK_MS,
                    TICK_MS,
                    TimeUnit.MILLISECONDS
                )
            }
        }
    }

    fun shutdown() {
        synchronized(schedulerLock) {
            isShutdown = true
            try { tickTask?.cancel(false) } catch (_: Exception) {}
            tickTask = null
            try { scheduler?.shutdownNow() } catch (_: Exception) {}
            scheduler = null
        }
        rooms.clear()
    }

    // -------------------------------------------------------------------------
    // WsServer.RoomGameHost lifecycle
    // -------------------------------------------------------------------------

    override fun onRoomCreated(room: WsServer.RoomState, emitter: WsServer.RoomEmitter) {
        if (room.gameId !in SUPPORTED_GAMES) return
        ensureSchedulerRunning()
        val gr = GameRoom(room.roomId, room.gameId, emitter)
        synchronized(gr) {
            syncHumansLocked(gr, room)
        }
        rooms[room.roomId] = gr
    }

    override fun onPlayerJoined(room: WsServer.RoomState, player: WsServer.RoomPlayer, emitter: WsServer.RoomEmitter) {
        if (room.gameId !in SUPPORTED_GAMES) return
        ensureSchedulerRunning()
        val gr = rooms.computeIfAbsent(room.roomId) { GameRoom(room.roomId, room.gameId, emitter) }
        val out = mutableListOf<OutMsg>()
        synchronized(gr) {
            gr.emitter = emitter
            syncHumansLocked(gr, room)
            if (gr.phase != "waiting") {
                out.add(OutMsg.Peer(player.peerId, gr.roomId, buildStatePayloadLocked(gr, System.currentTimeMillis())))
                buildPrivatePayloadLocked(gr, player.peerId)?.let { priv ->
                    out.add(OutMsg.Peer(player.peerId, gr.roomId, priv))
                }
            } else {
                out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, System.currentTimeMillis())))
            }
        }
        flush(emitter, out)
    }

    override fun onPlayerLeft(room: WsServer.RoomState, playerId: String, emitter: WsServer.RoomEmitter) {
        val gr = rooms[room.roomId] ?: return
        val humanCount = synchronized(room) { room.players.size }
        if (humanCount == 0) {
            rooms.remove(room.roomId)
            return
        }
        val out = mutableListOf<OutMsg>()
        synchronized(gr) {
            gr.emitter = emitter
            val humanIds = synchronized(room) { room.players.associateBy { it.peerId } }
            // Update host flags for remaining humans
            for (p in gr.players) {
                val h = humanIds[p.id]
                if (h != null) {
                    p.isHost = h.isHost
                    p.name = h.name
                }
            }
            val departed = gr.players.firstOrNull { it.id == playerId }
            if (departed != null) {
                if (gr.phase == "waiting") {
                    gr.players.remove(departed)
                } else {
                    // Disconnect bot-takeover so the active party round continues smoothly!
                    departed.isBot = true
                    departed.isHost = false
                    if (!departed.name.startsWith("Bot-")) {
                        departed.name = "${departed.name} (Bot)"
                    }
                    departed.nextBotActionAtMs = System.currentTimeMillis() + 1200L
                    addChatLocked(gr, "server", "AirMesh", "${departed.name} took over on autopilot.", system = true, out = out)
                }
            }
            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, System.currentTimeMillis())))
        }
        flush(emitter, out)
    }

    override fun onRoomStarted(room: WsServer.RoomState, emitter: WsServer.RoomEmitter) {
        if (room.gameId !in SUPPORTED_GAMES) return
        ensureSchedulerRunning()
        val gr = rooms.computeIfAbsent(room.roomId) { GameRoom(room.roomId, room.gameId, emitter) }
        val out = mutableListOf<OutMsg>()
        synchronized(gr) {
            gr.emitter = emitter
            syncHumansLocked(gr, room)
            startMatchLocked(gr, System.currentTimeMillis(), out)
        }
        flush(emitter, out)
    }

    override fun onGameMessage(
        room: WsServer.RoomState,
        fromPlayerId: String,
        payload: Any?,
        rawJson: String,
        emitter: WsServer.RoomEmitter
    ) {
        if (room.gameId !in SUPPORTED_GAMES) return
        ensureSchedulerRunning()
        val gr = rooms.computeIfAbsent(room.roomId) { GameRoom(room.roomId, room.gameId, emitter) }
        @Suppress("UNCHECKED_CAST")
        val data = payload as? Map<String, Any?> ?: return
        val action = (data["action"] as? String)?.trim()?.lowercase() ?: return
        val nowMs = System.currentTimeMillis()
        val out = mutableListOf<OutMsg>()

        synchronized(gr) {
            gr.emitter = emitter
            syncHumansLocked(gr, room)
            val sender = gr.players.firstOrNull { it.id == fromPlayerId } ?: return

            when (action) {
                "sync" -> {
                    out.add(OutMsg.Peer(fromPlayerId, gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                    buildPrivatePayloadLocked(gr, fromPlayerId)?.let { priv ->
                        out.add(OutMsg.Peer(fromPlayerId, gr.roomId, priv))
                    }
                }
                "set_difficulty" -> {
                    if (sender.isHost || gr.players.none { !it.isBot && it.isHost }) {
                        val diff = (data["difficulty"] as? Number)?.toInt()
                        if (diff != null) {
                            gr.difficulty = diff.coerceIn(0, 3)
                            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                        }
                    }
                }
                "add_bots" -> {
                    if (gr.phase == "waiting" && (sender.isHost || gr.players.none { !it.isBot && it.isHost })) {
                        val target = (data["count"] as? Number)?.toInt()
                            ?: maxOf(minPlayersFor(gr.gameId), defaultBotTargetFor(gr.gameId))
                        fillBotsUpToLocked(gr, target.coerceIn(minPlayersFor(gr.gameId), maxPlayersFor(gr.gameId)), nowMs)
                        val autoStart = (data["start"] as? Boolean) == true
                        if (autoStart) {
                            room.status = "playing"
                            startMatchLocked(gr, nowMs, out)
                        } else {
                            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                        }
                    }
                }
                "restart" -> {
                    if (sender.isHost || gr.phase == "gameover") {
                        startMatchLocked(gr, nowMs, out)
                    }
                }
                "chat" -> {
                    val text = (data["text"] as? String)?.trim()?.take(160)
                    if (!text.isNullOrEmpty()) {
                        if (gr.gameId == "sketch" && gr.phase == "drawing") {
                            handleSketchGuessLocked(gr, sender, text, nowMs, out)
                        } else {
                            addChatLocked(gr, sender.id, sender.name, text, system = false, out = out)
                        }
                    }
                }
                else -> handleGameSpecificActionLocked(gr, fromPlayerId, action, data, nowMs, out)
            }
            Unit
        }
        flush(emitter, out)
    }

    // -------------------------------------------------------------------------
    // Room Sync & Match Start
    // -------------------------------------------------------------------------

    private fun syncHumansLocked(gr: GameRoom, room: WsServer.RoomState) {
        val snapshot = synchronized(room) { room.players.map { it.copy() } }
        for (hp in snapshot) {
            val existing = gr.players.firstOrNull { it.id == hp.peerId }
            if (existing != null) {
                existing.name = hp.name
                existing.isHost = hp.isHost
                existing.isBot = false
            } else {
                gr.players.add(
                    Participant(
                        id = hp.peerId,
                        name = hp.name,
                        isBot = false,
                        isHost = hp.isHost
                    )
                )
            }
        }
    }

    private fun fillBotsUpToLocked(gr: GameRoom, targetCount: Int, nowMs: Long) {
        val cap = min(targetCount, maxPlayersFor(gr.gameId))
        val usedNames = gr.players.map { it.name }.toMutableSet()
        while (gr.players.size < cap) {
            val idx = gr.botSeq++
            val baseName = BOT_NAMES.firstOrNull { it !in usedNames } ?: "Bot-$idx"
            usedNames.add(baseName)
            gr.players.add(
                Participant(
                    id = "bot_${gr.roomId}_$idx",
                    name = baseName,
                    isBot = true,
                    isHost = false,
                    nextBotActionAtMs = nowMs + 1000L + Random.nextLong(1500L)
                )
            )
        }
    }

    private fun startMatchLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        // Ensure minimum required players using AI bots
        val minP = minPlayersFor(gr.gameId)
        if (gr.players.size < minP) {
            fillBotsUpToLocked(gr, maxOf(minP, defaultBotTargetFor(gr.gameId)), nowMs)
        }
        gr.chat.clear()
        gr.winner = null
        gr.banner = ""
        gr.lastTickMs = nowMs
        for (p in gr.players) {
            p.score = 0
            p.alive = true
            p.lives = 3
            p.role = ""
            p.team = ""
            p.room = "Lounge"
            p.killCooldown = 0.0
            p.emergencyUsed = false
            p.tasks.clear()
            p.nextBotActionAtMs = nowMs + 1200L + Random.nextLong(1600L)
        }

        when (gr.gameId) {
            "impostor" -> initImpostorLocked(gr, nowMs, out)
            "sketch" -> initSketchLocked(gr, nowMs, out)
            "telephone" -> initTelephoneLocked(gr, nowMs, out)
            "spygrid" -> initSpyGridLocked(gr, nowMs, out)
            "bombword" -> initBombWordLocked(gr, nowMs, out)
            "bluff" -> initBluffLocked(gr, nowMs, out)
            "mafia" -> initMafiaLocked(gr, nowMs, out)
        }

        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun broadcastStateAndPrivatesLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
        for (p in gr.players) {
            if (!p.isBot) {
                buildPrivatePayloadLocked(gr, p.id)?.let { priv ->
                    out.add(OutMsg.Peer(p.id, gr.roomId, priv))
                }
            }
        }
    }

    private fun addChatLocked(
        gr: GameRoom,
        senderId: String,
        senderName: String,
        text: String,
        system: Boolean = false,
        correct: Boolean = false,
        out: MutableList<OutMsg>
    ) {
        val entry = ChatEntry(gr.chatSeq++, senderId, senderName, text, system, correct)
        gr.chat.add(entry)
        if (gr.chat.size > 40) gr.chat.removeAt(0)
        out.add(
            OutMsg.Broadcast(
                gr.roomId,
                linkedMapOf(
                    "kind" to "chat",
                    "gameId" to gr.gameId,
                    "roomId" to gr.roomId,
                    "message" to entry.toMap()
                )
            )
        )
    }

    // -------------------------------------------------------------------------
    // Game-specific Action Router
    // -------------------------------------------------------------------------

    private fun handleGameSpecificActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        when (gr.gameId) {
            "impostor" -> handleImpostorActionLocked(gr, fromId, action, data, nowMs, out)
            "sketch" -> handleSketchActionLocked(gr, fromId, action, data, nowMs, out)
            "telephone" -> handleTelephoneActionLocked(gr, fromId, action, data, nowMs, out)
            "spygrid" -> handleSpyGridActionLocked(gr, fromId, action, data, nowMs, out)
            "bombword" -> handleBombWordActionLocked(gr, fromId, action, data, nowMs, out)
            "bluff" -> handleBluffActionLocked(gr, fromId, action, data, nowMs, out)
            "mafia" -> handleMafiaActionLocked(gr, fromId, action, data, nowMs, out)
        }
    }

    // -------------------------------------------------------------------------
    // Periodic Tick (Timers + AI Bots)
    // -------------------------------------------------------------------------

    private fun safeTickAll() {
        if (isShutdown) return
        val nowMs = System.currentTimeMillis()
        for ((_, gr) in rooms) {
            try {
                val out = mutableListOf<OutMsg>()
                synchronized(gr) {
                    if (gr.phase != "waiting" && gr.phase != "gameover") {
                        val dt = ((nowMs - gr.lastTickMs).coerceIn(0L, 2000L)) / 1000.0
                        gr.lastTickMs = nowMs
                        when (gr.gameId) {
                            "impostor" -> tickImpostorLocked(gr, dt, nowMs, out)
                            "sketch" -> tickSketchLocked(gr, nowMs, out)
                            "telephone" -> tickTelephoneLocked(gr, nowMs, out)
                            "spygrid" -> tickSpyGridLocked(gr, nowMs, out)
                            "bombword" -> tickBombWordLocked(gr, nowMs, out)
                            "bluff" -> tickBluffLocked(gr, nowMs, out)
                            "mafia" -> tickMafiaLocked(gr, nowMs, out)
                        }
                    }
                }
                if (out.isNotEmpty()) {
                    flush(gr.emitter, out)
                }
            } catch (_: Exception) {
                // Isolate per-room tick faults so the shared ScheduledExecutorService stays alive
            }
        }
    }

    private fun flush(emitter: WsServer.RoomEmitter, out: List<OutMsg>) {
        for (m in out) {
            try {
                when (m) {
                    is OutMsg.Broadcast -> emitter.broadcastGameMsg(m.roomId, "server", m.payload)
                    is OutMsg.Peer -> emitter.sendToPeer(
                        m.peerId,
                        AirJson.stringify(
                            linkedMapOf(
                                "type" to "game_msg",
                                "roomId" to m.roomId,
                                "from" to "server",
                                "payload" to m.payload
                            )
                        )
                    )
                }
            } catch (_: Exception) {}
        }
    }

    // =========================================================================
    // 1. IMPOSTOR AIR (`impostor`)
    // =========================================================================

    private val cabinRooms = listOf("Cockpit", "Lounge", "Medbay", "Cargo", "Engines")
    private val cabinAdj = mapOf(
        "Cockpit" to setOf("Lounge", "Medbay"),
        "Lounge" to setOf("Cockpit", "Medbay", "Cargo"),
        "Medbay" to setOf("Cockpit", "Lounge", "Engines"),
        "Cargo" to setOf("Lounge", "Engines"),
        "Engines" to setOf("Medbay", "Cargo")
    )
    private val ventLinks = mapOf(
        "Cockpit" to "Engines",
        "Engines" to "Cockpit",
        "Medbay" to "Cargo",
        "Cargo" to "Medbay"
    )
    private val taskTemplates = listOf(
        "wires" to "Lounge",
        "fuel" to "Engines",
        "shields" to "Cockpit",
        "nav" to "Cockpit",
        "wires" to "Cargo",
        "fuel" to "Cargo",
        "nav" to "Medbay",
        "shields" to "Medbay"
    )

    private fun initImpostorLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phase = "playing"
        gr.round = 1
        gr.totalRounds = 1
        gr.phaseEndsAtMs = 0L
        gr.bodies.clear()
        gr.lightsOut = false
        gr.sabotageCooldownAtMs = nowMs + 10_000L
        gr.votes.clear()
        gr.ejectedId = null
        gr.ejectedName = null
        gr.ejectedWasImpostor = null

        val impCount = if (gr.players.size >= 8) 2 else 1
        val shuffled = gr.players.shuffled()
        // If there is at least 1 human, allow human to occasionally be impostor too (fair random!)
        val impIds = shuffled.take(impCount).map { it.id }.toSet()
        for (p in gr.players) {
            p.room = "Lounge"
            p.alive = true
            p.emergencyUsed = false
            if (p.id in impIds) {
                p.role = "impostor"
                p.killCooldown = 10.0
                p.tasks.clear()
            } else {
                p.role = "crewmate"
                p.killCooldown = 0.0
                val picks = taskTemplates.shuffled().take(3)
                p.tasks = picks.mapIndexed { idx, (kind, r) ->
                    ImpostorTask("t_${p.id}_$idx", kind, r, done = false)
                }.toMutableList()
            }
        }
        gr.banner = "Complete cabin tasks or uncover the Impostor!"
        addChatLocked(gr, "server", "Flight Deck", "Welcome aboard Flight 404. Watch your back!", system = true, out = out)
    }

    private fun handleImpostorActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        val p = gr.players.firstOrNull { it.id == fromId } ?: return
        when (action) {
            "move" -> {
                if (gr.phase != "playing") return
                val dest = (data["room"] as? String)?.trim() ?: return
                if (dest !in cabinRooms) return
                val adj = cabinAdj[p.room] ?: emptySet()
                if (!p.alive || dest in adj || dest == p.room) {
                    p.room = dest
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "vent" -> {
                if (gr.phase != "playing" || !p.alive || p.role != "impostor") return
                val targetRoom = ventLinks[p.room] ?: return
                p.room = targetRoom
                out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
            }
            "complete_task" -> {
                if (gr.phase != "playing" || p.role == "impostor") return
                val taskId = (data["taskId"] as? String)?.trim()
                val task = if (taskId != null) {
                    p.tasks.firstOrNull { it.id == taskId && !it.done && it.room == p.room }
                } else {
                    p.tasks.firstOrNull { !it.done && it.room == p.room }
                } ?: return
                task.done = true
                p.score += 100
                out.add(OutMsg.Peer(p.id, gr.roomId, buildPrivatePayloadLocked(gr, p.id)!!))
                if (impostorTaskProgressLocked(gr) >= 100) {
                    finishImpostorLocked(gr, "crewmates", "All cabin tasks completed! Crewmates win!", nowMs, out)
                } else {
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "kill" -> {
                if (gr.phase != "playing" || !p.alive || p.role != "impostor" || p.killCooldown > 0.1) return
                val targetId = (data["targetId"] as? String)?.trim()
                val target = if (targetId != null) {
                    gr.players.firstOrNull { it.id == targetId && it.alive && it.role != "impostor" && it.room == p.room }
                } else {
                    gr.players.firstOrNull { it.alive && it.role != "impostor" && it.room == p.room }
                } ?: return
                performImpostorKillLocked(gr, p, target, nowMs, out)
            }
            "sabotage" -> {
                if (gr.phase != "playing" || !p.alive || p.role != "impostor") return
                if (!gr.lightsOut && nowMs >= gr.sabotageCooldownAtMs) {
                    gr.lightsOut = true
                    gr.sabotageCooldownAtMs = nowMs + 22_000L
                    gr.banner = "ALERT: Cabin lights sabotaged! Repair in Engines or Cargo!"
                    out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "hit")))
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "fix_sabotage" -> {
                if (gr.phase != "playing" || !p.alive || !gr.lightsOut) return
                if (p.room == "Engines" || p.room == "Cargo") {
                    gr.lightsOut = false
                    p.score += 50
                    gr.banner = "${p.name} restored cabin power!"
                    out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "perfect")))
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "report" -> {
                if (gr.phase != "playing" || !p.alive) return
                val body = gr.bodies.firstOrNull { !it.reported && it.room == p.room }
                    ?: gr.bodies.firstOrNull { !it.reported } ?: return
                body.reported = true
                startImpostorMeetingLocked(gr, "${p.name} reported ${body.name}'s body in ${body.room}!", nowMs, out)
            }
            "emergency" -> {
                if (gr.phase != "playing" || !p.alive || p.emergencyUsed || p.room != "Lounge") return
                p.emergencyUsed = true
                startImpostorMeetingLocked(gr, "${p.name} called an Emergency Meeting!", nowMs, out)
            }
            "vote" -> {
                if (gr.phase != "meeting" || !p.alive || gr.votes.containsKey(p.id)) return
                val targetId = (data["targetId"] as? String)?.trim() ?: "skip"
                val valid = targetId == "skip" || gr.players.any { it.id == targetId && it.alive }
                if (!valid) return
                gr.votes[p.id] = targetId
                checkImpostorVotesCompleteLocked(gr, nowMs, out)
            }
        }
    }

    private fun performImpostorKillLocked(
        gr: GameRoom,
        killer: Participant,
        victim: Participant,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        victim.alive = false
        killer.killCooldown = when (gr.difficulty) { 0 -> 18.0; 2 -> 10.0; 3 -> 8.0; else -> 13.0 }
        killer.score += 120
        gr.bodies.add(DeadBody(victim.id, victim.name, victim.room, reported = false))
        out.add(OutMsg.Peer(victim.id, gr.roomId, linkedMapOf("kind" to "sfx", "name" to "explode")))
        if (!checkImpostorWinLocked(gr, nowMs, out)) {
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
        }
    }

    private fun startImpostorMeetingLocked(gr: GameRoom, reason: String, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phase = "meeting"
        gr.phaseEndsAtMs = nowMs + 35_000L
        gr.votes.clear()
        gr.bodies.clear()
        gr.lightsOut = false
        gr.ejectedId = null
        gr.ejectedName = null
        gr.ejectedWasImpostor = null
        for (p in gr.players) {
            p.room = "Lounge"
            if (p.isBot && p.alive) {
                p.nextBotActionAtMs = nowMs + 2500L + Random.nextLong(5000L)
            }
        }
        gr.banner = reason
        addChatLocked(gr, "server", "Cabin PA", reason, system = true, out = out)
        out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "hit")))
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun checkImpostorVotesCompleteLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val aliveCount = gr.players.count { it.alive }
        if (gr.votes.size >= aliveCount) {
            resolveImpostorMeetingLocked(gr, nowMs, out)
        } else {
            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
        }
    }

    private fun resolveImpostorMeetingLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val tally = LinkedHashMap<String, Int>()
        for ((_, target) in gr.votes) {
            tally[target] = (tally[target] ?: 0) + 1
        }
        var topKey: String? = null
        var topVotes = 0
        var tie = false
        for ((k, v) in tally) {
            if (v > topVotes) {
                topVotes = v
                topKey = k
                tie = false
            } else if (v == topVotes) {
                tie = true
            }
        }
        gr.phase = "eject"
        gr.phaseEndsAtMs = nowMs + 4000L
        if (!tie && topKey != null && topKey != "skip") {
            val target = gr.players.firstOrNull { it.id == topKey && it.alive }
            if (target != null) {
                target.alive = false
                gr.ejectedId = target.id
                gr.ejectedName = target.name
                gr.ejectedWasImpostor = (target.role == "impostor")
                val roleLabel = if (target.role == "impostor") "an Impostor" else "a Crewmate"
                gr.banner = "${target.name} was ejected into the jetstream. They were $roleLabel!"
                addChatLocked(gr, "server", "Airlock", gr.banner, system = true, out = out)
            } else {
                gr.banner = "No one was ejected."
            }
        } else {
            gr.ejectedId = null
            gr.ejectedName = null
            gr.ejectedWasImpostor = null
            gr.banner = if (tie) "Tie vote! Nobody was ejected." else "Skipped vote. Nobody was ejected."
            addChatLocked(gr, "server", "Airlock", gr.banner, system = true, out = out)
        }
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun checkImpostorWinLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>): Boolean {
        val aliveImps = gr.players.count { it.alive && it.role == "impostor" }
        val aliveCrew = gr.players.count { it.alive && it.role != "impostor" }
        if (aliveImps == 0) {
            finishImpostorLocked(gr, "crewmates", "All Impostors ejected! Crewmates win!", nowMs, out)
            return true
        }
        if (aliveImps >= aliveCrew) {
            finishImpostorLocked(gr, "impostors", "Impostors control the cabin! Impostors win!", nowMs, out)
            return true
        }
        return false
    }

    private fun finishImpostorLocked(
        gr: GameRoom,
        winnerTeam: String,
        banner: String,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        gr.phase = "gameover"
        gr.winner = winnerTeam
        gr.banner = banner
        gr.phaseEndsAtMs = 0L
        for (p in gr.players) {
            val won = (winnerTeam == "impostors" && p.role == "impostor") ||
                (winnerTeam == "crewmates" && p.role != "impostor")
            if (won) p.score += 300
        }
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun impostorTaskProgressLocked(gr: GameRoom): Int {
        val allTasks = gr.players.filter { it.role != "impostor" }.flatMap { it.tasks }
        if (allTasks.isEmpty()) return 100
        val done = allTasks.count { it.done }
        return ((done * 100.0) / allTasks.size).toInt().coerceIn(0, 100)
    }

    private fun tickImpostorLocked(gr: GameRoom, dt: Double, nowMs: Long, out: MutableList<OutMsg>) {
        var changed = false
        for (p in gr.players) {
            if (p.role == "impostor" && p.alive && p.killCooldown > 0.0) {
                p.killCooldown = (p.killCooldown - dt).coerceAtLeast(0.0)
            }
        }

        when (gr.phase) {
            "playing" -> {
                for (p in gr.players) {
                    if (!p.isBot || !p.alive || nowMs < p.nextBotActionAtMs) continue
                    p.nextBotActionAtMs = nowMs + 2400L + Random.nextLong(2200L)
                    if (p.role == "impostor") {
                        val victims = gr.players.filter { it.alive && it.role != "impostor" && it.room == p.room }
                        val witnesses = gr.players.count { it.alive && it.id != p.id && it.room == p.room }
                        if (victims.isNotEmpty() && p.killCooldown <= 0.0 && (witnesses <= 1 || Random.nextFloat() < 0.35f)) {
                            performImpostorKillLocked(gr, p, victims.first(), nowMs, out)
                            return
                        }
                        if (!gr.lightsOut && nowMs >= gr.sabotageCooldownAtMs && Random.nextFloat() < 0.15f) {
                            gr.lightsOut = true
                            gr.sabotageCooldownAtMs = nowMs + 25_000L
                            gr.banner = "ALERT: Cabin lights sabotaged!"
                            changed = true
                        } else {
                            val adj = cabinAdj[p.room]?.toList() ?: cabinRooms
                            p.room = adj.random()
                            changed = true
                        }
                    } else {
                        // Crewmate bot
                        val bodyHere = gr.bodies.firstOrNull { !it.reported && it.room == p.room }
                        if (bodyHere != null) {
                            bodyHere.reported = true
                            startImpostorMeetingLocked(gr, "${p.name} found ${bodyHere.name} in ${bodyHere.room}!", nowMs, out)
                            return
                        }
                        if (gr.lightsOut && (p.room == "Engines" || p.room == "Cargo") && Random.nextFloat() < 0.7f) {
                            gr.lightsOut = false
                            gr.banner = "${p.name} restored cabin power!"
                            changed = true
                            continue
                        }
                        val taskHere = p.tasks.firstOrNull { !it.done && it.room == p.room }
                        if (taskHere != null) {
                            taskHere.done = true
                            p.score += 100
                            if (impostorTaskProgressLocked(gr) >= 100) {
                                finishImpostorLocked(gr, "crewmates", "All cabin tasks completed! Crewmates win!", nowMs, out)
                                return
                            }
                            changed = true
                        } else {
                            val nextTask = p.tasks.firstOrNull { !it.done }
                            val adj = cabinAdj[p.room]?.toList() ?: cabinRooms
                            p.room = if (nextTask != null && nextTask.room in adj) nextTask.room else adj.random()
                            changed = true
                        }
                    }
                }
            }
            "meeting" -> {
                for (p in gr.players) {
                    if (!p.isBot || !p.alive || gr.votes.containsKey(p.id) || nowMs < p.nextBotActionAtMs) continue
                    val lines = listOf(
                        "I was doing wires in Lounge!",
                        "Saw someone near Cargo right before...",
                        "Anyone else see lights flicker?",
                        "I can vouch for the Cockpit crew.",
                        "Let's vote carefully!"
                    )
                    if (Random.nextFloat() < 0.45f) {
                        addChatLocked(gr, p.id, p.name, lines.random(), system = false, out = out)
                    }
                    val candidates = gr.players.filter {
                        it.alive && it.id != p.id && (p.role != "impostor" || it.role != "impostor")
                    }
                    val voteChoice = if (candidates.isNotEmpty() && Random.nextFloat() < 0.55f) {
                        candidates.random().id
                    } else {
                        "skip"
                    }
                    gr.votes[p.id] = voteChoice
                    changed = true
                }
                val aliveCount = gr.players.count { it.alive }
                if (gr.votes.size >= aliveCount || nowMs >= gr.phaseEndsAtMs) {
                    resolveImpostorMeetingLocked(gr, nowMs, out)
                    return
                }
            }
            "eject" -> {
                if (nowMs >= gr.phaseEndsAtMs) {
                    if (!checkImpostorWinLocked(gr, nowMs, out)) {
                        gr.phase = "playing"
                        gr.phaseEndsAtMs = 0L
                        gr.round++
                        for (p in gr.players) {
                            if (p.role == "impostor") p.killCooldown = 8.0
                        }
                        gr.banner = "Back to tasks! Watch for the Impostor."
                        broadcastStateAndPrivatesLocked(gr, nowMs, out)
                    }
                    return
                }
            }
        }
        if (changed) {
            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
        }
    }

    // =========================================================================
    // 2. SKETCH RUSH (`sketch`)
    // =========================================================================

    private val sketchWords = listOf(
        "airplane", "rocket", "pizza", "guitar", "castle", "penguin", "rainbow", "volcano",
        "bicycle", "umbrella", "lighthouse", "octopus", "backpack", "treasure", "snowman",
        "dolphin", "telescope", "pancake", "cactus", "compass", "submarine", "dragon",
        "headphones", "sandwich", "pineapple", "campfire", "helicopter", "keyboard",
        "sunglasses", "watermelon", "parachute", "skateboard", "astronaut", "microphone"
    )

    private fun initSketchLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.round = 0
        gr.totalRounds = min(6, maxOf(3, gr.players.size))
        gr.usedWords.clear()
        startSketchRoundLocked(gr, nowMs, out)
    }

    private fun startSketchRoundLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.round++
        if (gr.round > gr.totalRounds) {
            gr.phase = "gameover"
            val top = gr.players.maxByOrNull { it.score }
            gr.winner = top?.name
            gr.banner = "Sketch Rush complete! Winner: ${top?.name ?: "Tie"}"
            gr.phaseEndsAtMs = 0L
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
            return
        }
        val drawer = gr.players[(gr.round - 1) % gr.players.size]
        gr.drawerId = drawer.id
        val pool = sketchWords.filter { it !in gr.usedWords }.ifEmpty { sketchWords }
        gr.secretWord = pool.random()
        gr.usedWords.add(gr.secretWord)
        gr.revealedIndices.clear()
        gr.strokes.clear()
        gr.guessedIds.clear()
        gr.botStrokeProgress = 0
        gr.phase = "drawing"
        val roundMs = when (gr.difficulty) { 0 -> 70_000L; 2 -> 50_000L; 3 -> 40_000L; else -> 60_000L }
        gr.phaseEndsAtMs = nowMs + roundMs
        gr.nextHintAtMs = nowMs + 16_000L
        gr.banner = "${drawer.name} is drawing!"
        addChatLocked(gr, "server", "Sketch Rush", "Round ${gr.round}/${gr.totalRounds}: ${drawer.name} is up!", system = true, out = out)
        for (p in gr.players) {
            if (p.isBot) {
                p.nextBotActionAtMs = nowMs + if (p.id == gr.drawerId) 700L else (6000L + Random.nextLong(10_000L))
            }
        }
        out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "clear", "roomId" to gr.roomId)))
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun handleSketchActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        if (gr.phase != "drawing") return
        val sender = gr.players.firstOrNull { it.id == fromId } ?: return
        when (action) {
            "stroke" -> {
                if (fromId != gr.drawerId) return
                val strokeObj = data["stroke"] ?: data
                if (gr.strokes.size < 600) {
                    gr.strokes.add(strokeObj)
                }
                out.add(
                    OutMsg.Broadcast(
                        gr.roomId,
                        linkedMapOf(
                            "kind" to "stroke",
                            "gameId" to "sketch",
                            "roomId" to gr.roomId,
                            "stroke" to strokeObj
                        )
                    )
                )
            }
            "clear" -> {
                if (fromId != gr.drawerId) return
                gr.strokes.clear()
                out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "clear", "gameId" to "sketch", "roomId" to gr.roomId)))
            }
            "guess" -> {
                val text = (data["text"] as? String)?.trim()?.take(80) ?: return
                if (text.isNotEmpty()) {
                    handleSketchGuessLocked(gr, sender, text, nowMs, out)
                }
            }
        }
    }

    private fun handleSketchGuessLocked(
        gr: GameRoom,
        sender: Participant,
        text: String,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        if (sender.id == gr.drawerId || sender.id in gr.guessedIds) {
            // Do not leak the secret word in chat
            val safe = if (text.equals(gr.secretWord, ignoreCase = true)) "•••" else text
            addChatLocked(gr, sender.id, sender.name, safe, system = false, out = out)
            return
        }
        val cleanGuess = text.trim().lowercase()
        val target = gr.secretWord.lowercase()
        if (cleanGuess == target) {
            gr.guessedIds.add(sender.id)
            val secs = gr.timeLeftSec(nowMs)
            val pts = 100 + secs * 6
            sender.score += pts
            gr.players.firstOrNull { it.id == gr.drawerId }?.let { it.score += 60 }
            addChatLocked(gr, sender.id, sender.name, "Guessed the secret word! (+$pts)", system = true, correct = true, out = out)
            if (!sender.isBot) {
                buildPrivatePayloadLocked(gr, sender.id)?.let { out.add(OutMsg.Peer(sender.id, gr.roomId, it)) }
            }
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "coin")))
            val nonDrawerCount = gr.players.count { it.id != gr.drawerId }
            if (gr.guessedIds.size >= nonDrawerCount) {
                endSketchRoundLocked(gr, nowMs, out)
            } else {
                out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
            }
        } else {
            val close = target.length >= 4 && levenshtein(cleanGuess, target) <= 2
            addChatLocked(gr, sender.id, sender.name, text, system = false, out = out)
            if (close && !sender.isBot) {
                out.add(
                    OutMsg.Peer(
                        sender.id,
                        gr.roomId,
                        linkedMapOf("kind" to "toast", "message" to "'$text' is very close!")
                    )
                )
            }
        }
    }

    private fun endSketchRoundLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phase = "round_end"
        gr.phaseEndsAtMs = nowMs + 4500L
        gr.banner = "The word was: ${gr.secretWord.uppercase()}"
        addChatLocked(gr, "server", "Sketch Rush", "Round over! Word was ${gr.secretWord.uppercase()}", system = true, out = out)
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun maskedSketchWordLocked(gr: GameRoom): String {
        val sb = StringBuilder()
        for (i in gr.secretWord.indices) {
            if (i > 0) sb.append(' ')
            if (i in gr.revealedIndices || gr.phase == "round_end" || gr.phase == "gameover") {
                sb.append(gr.secretWord[i].uppercaseChar())
            } else {
                sb.append('_')
            }
        }
        return sb.toString()
    }

    private fun tickSketchLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        if (gr.phase == "drawing") {
            if (nowMs >= gr.nextHintAtMs && gr.revealedIndices.size < (gr.secretWord.length / 2)) {
                val hidden = gr.secretWord.indices.filter { it !in gr.revealedIndices }
                if (hidden.isNotEmpty()) {
                    gr.revealedIndices.add(hidden.random())
                    gr.nextHintAtMs = nowMs + 14_000L
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            for (p in gr.players) {
                if (!p.isBot || nowMs < p.nextBotActionAtMs) continue
                if (p.id == gr.drawerId) {
                    p.nextBotActionAtMs = nowMs + 650L
                    if (gr.botStrokeProgress < 10) {
                        val stroke = generateBotDoodleStroke(gr.secretWord, gr.botStrokeProgress++)
                        gr.strokes.add(stroke)
                        out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "stroke", "gameId" to "sketch", "roomId" to gr.roomId, "stroke" to stroke)))
                    }
                } else if (p.id !in gr.guessedIds) {
                    p.nextBotActionAtMs = nowMs + 7000L + Random.nextLong(8000L)
                    val iq = when (gr.difficulty) { 0 -> 0.25f; 2 -> 0.6f; 3 -> 0.8f; else -> 0.45f }
                    if (gr.timeLeftSec(nowMs) < 35 && Random.nextFloat() < iq) {
                        handleSketchGuessLocked(gr, p, gr.secretWord, nowMs, out)
                        if (gr.phase != "drawing") return
                    } else {
                        val wrong = sketchWords.filter { it != gr.secretWord }.random()
                        handleSketchGuessLocked(gr, p, wrong, nowMs, out)
                    }
                }
            }
            if (nowMs >= gr.phaseEndsAtMs) {
                endSketchRoundLocked(gr, nowMs, out)
            }
        } else if (gr.phase == "round_end" && nowMs >= gr.phaseEndsAtMs) {
            startSketchRoundLocked(gr, nowMs, out)
        }
    }

    private fun generateBotDoodleStroke(seedWord: String, step: Int): Map<String, Any?> {
        val h = abs(seedWord.hashCode())
        val cx = 0.25 + ((h + step * 37) % 50) / 100.0
        val cy = 0.25 + ((h / 7 + step * 53) % 50) / 100.0
        val r = 0.08 + ((step * 19) % 14) / 100.0
        val pts = mutableListOf<Map<String, Any?>>()
        val segs = 6
        for (i in 0..segs) {
            val ang = (i.toDouble() / segs) * Math.PI * 2.0 + (step * 0.4)
            val px = (cx + kotlin.math.cos(ang) * r).coerceIn(0.05, 0.95)
            val py = (cy + kotlin.math.sin(ang) * r).coerceIn(0.05, 0.95)
            pts.add(linkedMapOf("x" to px, "y" to py))
        }
        val colors = listOf("#4F8CFF", "#00D4AA", "#FF5C7A", "#FFB648", "#FFFFFF")
        return linkedMapOf(
            "color" to colors[(h + step) % colors.size],
            "size" to 5,
            "points" to pts
        )
    }

    // =========================================================================
    // 3. BROKEN PHONE (`telephone`)
    // =========================================================================

    private val phonePrompts = listOf(
        "A cat piloting a jumbo jet",
        "Octopus juggling pineapples",
        "Alien ordering pizza",
        "Penguin riding a skateboard",
        "T-Rex trying to make a bed",
        "Astronaut walking a dog on Mars",
        "Robot sipping espresso",
        "Shark wearing sunglasses",
        "Wizard stuck in airport security",
        "Duck conducting an orchestra"
    )

    private fun initTelephoneLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phoneBooks.clear()
        for (p in gr.players) {
            gr.phoneBooks.add(PhoneBook(p.id, p.name))
        }
        gr.phoneTotalSteps = min(gr.players.size, 5).coerceAtLeast(3)
        gr.phoneStepIdx = 0
        gr.round = 1
        gr.totalRounds = gr.phoneTotalSteps
        gr.revealBookIdx = 0
        gr.revealStepIdx = 0
        startTelephoneStepLocked(gr, nowMs, out)
    }

    private fun startTelephoneStepLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phoneSubmittedIds.clear()
        val isDraw = (gr.phoneStepIdx % 2 == 1)
        gr.phase = when {
            gr.phoneStepIdx == 0 -> "write_prompt"
            isDraw -> "draw"
            else -> "guess"
        }
        gr.round = gr.phoneStepIdx + 1
        val dur = if (isDraw) 40_000L else 25_000L
        gr.phaseEndsAtMs = nowMs + dur
        gr.banner = when (gr.phase) {
            "write_prompt" -> "Write a wacky starting prompt!"
            "draw" -> "Draw what you received!"
            else -> "Guess what this drawing means!"
        }
        for (p in gr.players) {
            if (p.isBot) p.nextBotActionAtMs = nowMs + 1500L + Random.nextLong(2500L)
        }
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun bookIndexForPlayer(gr: GameRoom, playerIdx: Int, stepIdx: Int): Int {
        val bookCount = gr.phoneBooks.size
        if (bookCount <= 0 || playerIdx < 0 || playerIdx >= bookCount) return -1
        return (playerIdx + stepIdx) % bookCount
    }

    private fun activePhoneCount(gr: GameRoom): Int = min(gr.players.size, gr.phoneBooks.size)

    private fun handleTelephoneActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        val pIdx = gr.players.indexOfFirst { it.id == fromId }
        if (pIdx < 0) return
        val p = gr.players[pIdx]
        when (action) {
            "submit_prompt" -> {
                if (gr.phase != "write_prompt" || p.id in gr.phoneSubmittedIds) return
                val bIdx = bookIndexForPlayer(gr, pIdx, gr.phoneStepIdx)
                val book = gr.phoneBooks.getOrNull(bIdx) ?: return
                val text = (data["text"] as? String)?.trim()?.take(90)?.ifEmpty { phonePrompts.random() } ?: phonePrompts.random()
                book.steps.add(PhoneStep(gr.phoneStepIdx, "prompt", p.id, p.name, text = text))
                gr.phoneSubmittedIds.add(p.id)
                p.score += 50
                checkTelephoneStepAdvanceLocked(gr, nowMs, out)
            }
            "submit_drawing" -> {
                if (gr.phase != "draw" || p.id in gr.phoneSubmittedIds) return
                val bIdx = bookIndexForPlayer(gr, pIdx, gr.phoneStepIdx)
                val book = gr.phoneBooks.getOrNull(bIdx) ?: return
                @Suppress("UNCHECKED_CAST")
                val strokes = (data["strokes"] as? List<Any?>) ?: emptyList()
                book.steps.add(PhoneStep(gr.phoneStepIdx, "draw", p.id, p.name, strokes = strokes.take(400)))
                gr.phoneSubmittedIds.add(p.id)
                p.score += 75
                checkTelephoneStepAdvanceLocked(gr, nowMs, out)
            }
            "submit_guess" -> {
                if (gr.phase != "guess" || p.id in gr.phoneSubmittedIds) return
                val bIdx = bookIndexForPlayer(gr, pIdx, gr.phoneStepIdx)
                val book = gr.phoneBooks.getOrNull(bIdx) ?: return
                val text = (data["text"] as? String)?.trim()?.take(90)?.ifEmpty { "Something wild" } ?: "Something wild"
                book.steps.add(PhoneStep(gr.phoneStepIdx, "guess", p.id, p.name, text = text))
                gr.phoneSubmittedIds.add(p.id)
                p.score += 75
                checkTelephoneStepAdvanceLocked(gr, nowMs, out)
            }
            "reveal_next" -> {
                if (gr.phase != "reveal") return
                advanceTelephoneRevealLocked(gr, nowMs, out)
            }
            "reveal_prev" -> {
                if (gr.phase != "reveal") return
                if (gr.revealStepIdx > 0) {
                    gr.revealStepIdx--
                } else if (gr.revealBookIdx > 0) {
                    gr.revealBookIdx--
                    gr.revealStepIdx = ((gr.phoneBooks.getOrNull(gr.revealBookIdx)?.steps?.size ?: 1) - 1).coerceAtLeast(0)
                }
                out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
            }
        }
    }

    private fun checkTelephoneStepAdvanceLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        if (gr.phoneSubmittedIds.size >= activePhoneCount(gr)) {
            gr.phoneStepIdx++
            if (gr.phoneStepIdx >= gr.phoneTotalSteps) {
                gr.phase = "reveal"
                gr.revealBookIdx = 0
                gr.revealStepIdx = 0
                gr.phaseEndsAtMs = nowMs + 6000L
                gr.banner = "Album Reveal! Watch how the story mutated!"
                broadcastStateAndPrivatesLocked(gr, nowMs, out)
            } else {
                startTelephoneStepLocked(gr, nowMs, out)
            }
        } else {
            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
        }
    }

    private fun advanceTelephoneRevealLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val curBook = gr.phoneBooks.getOrNull(gr.revealBookIdx)
        if (curBook != null && gr.revealStepIdx + 1 < curBook.steps.size) {
            gr.revealStepIdx++
            gr.phaseEndsAtMs = nowMs + 5000L
        } else if (gr.revealBookIdx + 1 < gr.phoneBooks.size) {
            gr.revealBookIdx++
            gr.revealStepIdx = 0
            gr.phaseEndsAtMs = nowMs + 5000L
        } else {
            gr.phase = "gameover"
            gr.phaseEndsAtMs = 0L
            gr.winner = "Everyone"
            gr.banner = "Broken Phone complete!"
        }
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun tickTelephoneLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        if (gr.phase == "write_prompt" || gr.phase == "draw" || gr.phase == "guess") {
            val expired = nowMs >= gr.phaseEndsAtMs
            val activeCount = activePhoneCount(gr)
            for (idx in 0 until activeCount) {
                val p = gr.players[idx]
                if (p.id in gr.phoneSubmittedIds) continue
                val shouldSubmit = expired || (p.isBot && nowMs >= p.nextBotActionAtMs)
                if (!shouldSubmit) continue
                val bIdx = bookIndexForPlayer(gr, idx, gr.phoneStepIdx)
                val book = gr.phoneBooks.getOrNull(bIdx) ?: continue
                when (gr.phase) {
                    "write_prompt" -> {
                        book.steps.add(PhoneStep(gr.phoneStepIdx, "prompt", p.id, p.name, text = phonePrompts.random()))
                    }
                    "draw" -> {
                        val prevText = book.steps.lastOrNull()?.text ?: "Mystery"
                        val strokes = listOf(generateBotDoodleStroke(prevText, 0), generateBotDoodleStroke(prevText, 1))
                        book.steps.add(PhoneStep(gr.phoneStepIdx, "draw", p.id, p.name, strokes = strokes))
                    }
                    "guess" -> {
                        val prevGuess = phonePrompts.random()
                        book.steps.add(PhoneStep(gr.phoneStepIdx, "guess", p.id, p.name, text = prevGuess))
                    }
                }
                gr.phoneSubmittedIds.add(p.id)
                p.score += 50
            }
            if (gr.phoneSubmittedIds.size >= activeCount) {
                checkTelephoneStepAdvanceLocked(gr, nowMs, out)
            }
        } else if (gr.phase == "reveal" && gr.phaseEndsAtMs > 0L && nowMs >= gr.phaseEndsAtMs) {
            advanceTelephoneRevealLocked(gr, nowMs, out)
        }
    }

    // =========================================================================
    // 4. SPY GRID (`spygrid`)
    // =========================================================================

    private val spyClusterWords: Map<String, List<String>> = mapOf(
        "SPACE" to listOf("ROCKET", "NEBULA", "MOON", "SATURN", "COMET", "GALAXY", "STAR", "METEOR"),
        "OCEAN" to listOf("ANCHOR", "WHALE", "CORAL", "SUBMARINE", "WAVE", "ISLAND", "HARBOR", "PEARL"),
        "FLIGHT" to listOf("RUNWAY", "COCKPIT", "WING", "TURBINE", "PASSPORT", "CLOUD", "JET", "RADAR"),
        "KITCHEN" to listOf("SPATULA", "PEPPER", "OVEN", "COFFEE", "WAFFLE", "PLATE", "KETTLE", "HONEY"),
        "MUSIC" to listOf("PIANO", "TRUMPET", "DRUM", "CHORD", "STAGE", "VIOLIN", "VINYL", "OPERA"),
        "ROYAL" to listOf("CROWN", "CASTLE", "KNIGHT", "THRONE", "SCEPTER", "DIAMOND", "BANNER", "DRAGON"),
        "SPY" to listOf("CIPHER", "SHADOW", "VAULT", "LASER", "BADGE", "BEACON", "AGENT", "PORTAL"),
        "NATURE" to listOf("CANYON", "FOREST", "GLACIER", "VOLCANO", "RIVER", "SUMMIT", "THUNDER", "DESERT")
    )

    private fun wordToCluster(word: String): String {
        for ((cluster, list) in spyClusterWords) {
            if (word in list) return cluster
        }
        return "GENERAL"
    }

    private fun initSpyGridLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phase = "playing"
        gr.round = 1
        gr.totalRounds = 1
        gr.phaseEndsAtMs = 0L
        gr.spyWords.clear()
        gr.spyColors.clear()
        for (i in 0 until 25) gr.spyRevealed[i] = false

        val allWords = spyClusterWords.values.flatten().shuffled().take(25)
        gr.spyWords.addAll(allWords)

        val firstTeam = if (Random.nextBoolean()) "red" else "blue"
        val secondTeam = if (firstTeam == "red") "blue" else "red"
        gr.activeTeam = firstTeam
        val keycard = mutableListOf<String>()
        repeat(9) { keycard.add(firstTeam) }
        repeat(8) { keycard.add(secondTeam) }
        repeat(7) { keycard.add("neutral") }
        keycard.add("assassin")
        keycard.shuffle()
        gr.spyColors.addAll(keycard)

        // Assign teams & roles: prefer human #1 as operative on activeTeam if solo, so they can guess AI spymaster clues!
        val humans = gr.players.filter { !it.isBot }
        val bots = gr.players.filter { it.isBot }
        if (humans.size == 1 && bots.size >= 3) {
            humans[0].team = firstTeam
            humans[0].role = "operative"
            bots[0].team = firstTeam
            bots[0].role = "spymaster"
            bots[1].team = secondTeam
            bots[1].role = "spymaster"
            for (i in 2 until bots.size) {
                bots[i].team = if (i % 2 == 0) secondTeam else firstTeam
                bots[i].role = "operative"
            }
        } else {
            val ordered = gr.players
            ordered.forEachIndexed { i, p ->
                p.team = if (i % 2 == 0) "red" else "blue"
                p.role = "operative"
            }
            ordered.firstOrNull { it.team == "red" }?.role = "spymaster"
            ordered.firstOrNull { it.team == "blue" }?.role = "spymaster"
        }

        gr.subPhase = "clue"
        gr.currentClueWord = ""
        gr.currentClueCount = 0
        gr.guessesLeft = 0
        gr.banner = "${gr.activeTeam.uppercase()} Spymaster is thinking of a clue..."
        for (p in gr.players) {
            if (p.isBot) p.nextBotActionAtMs = nowMs + 1600L
        }
        addChatLocked(gr, "server", "Spy Grid", "Match started! ${gr.activeTeam.uppercase()} goes first.", system = true, out = out)
    }

    private fun handleSpyGridActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        val p = gr.players.firstOrNull { it.id == fromId } ?: return
        when (action) {
            "pick_role" -> {
                if (gr.phase != "playing") return
                val team = (data["team"] as? String)?.lowercase()
                val role = (data["role"] as? String)?.lowercase()
                if (team in listOf("red", "blue") && role in listOf("spymaster", "operative")) {
                    if (role == "spymaster") {
                        // Demote existing spymaster on that team to operative
                        gr.players.filter { it.team == team && it.role == "spymaster" }.forEach { it.role = "operative" }
                    }
                    p.team = team!!
                    p.role = role!!
                    broadcastStateAndPrivatesLocked(gr, nowMs, out)
                }
            }
            "give_clue" -> {
                if (gr.phase != "playing" || gr.subPhase != "clue") return
                if (p.team != gr.activeTeam || p.role != "spymaster") return
                val rawWord = (data["word"] as? String)?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.uppercase() ?: return
                if (rawWord.isEmpty() || rawWord.length > 24) return
                // Reject if exact unrevealed board word
                val onBoard = gr.spyWords.indices.any { !gr.spyRevealed[it] && gr.spyWords[it].equals(rawWord, ignoreCase = true) }
                if (onBoard) {
                    out.add(OutMsg.Peer(p.id, gr.roomId, linkedMapOf("kind" to "toast", "message" to "Clue cannot be an unrevealed board word!")))
                    return
                }
                val count = ((data["count"] as? Number)?.toInt() ?: 1).coerceIn(1, 9)
                applySpyClueLocked(gr, p, rawWord, count, nowMs, out)
            }
            "reveal_card" -> {
                if (gr.phase != "playing" || gr.subPhase != "guess") return
                if (p.team != gr.activeTeam || p.role != "operative") return
                val idx = (data["index"] as? Number)?.toInt() ?: return
                val boardSize = minOf(gr.spyWords.size, gr.spyColors.size, gr.spyRevealed.size)
                if (idx !in 0 until boardSize || gr.spyRevealed[idx]) return
                revealSpyCardLocked(gr, p, idx, nowMs, out)
            }
            "end_turn" -> {
                if (gr.phase != "playing" || gr.subPhase != "guess") return
                if (p.team != gr.activeTeam || p.role != "operative") return
                swapSpyTurnLocked(gr, "${p.name} ended ${gr.activeTeam.uppercase()}'s turn.", nowMs, out)
            }
        }
    }

    private fun applySpyClueLocked(
        gr: GameRoom,
        spymaster: Participant,
        word: String,
        count: Int,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        gr.currentClueWord = word
        gr.currentClueCount = count
        gr.guessesLeft = count + 1
        gr.subPhase = "guess"
        gr.banner = "${gr.activeTeam.uppercase()} Clue: $word ($count)"
        addChatLocked(gr, spymaster.id, spymaster.name, "CLUE: $word · $count", system = true, out = out)
        for (pl in gr.players) {
            if (pl.isBot) pl.nextBotActionAtMs = nowMs + 1800L + Random.nextLong(1000L)
        }
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun revealSpyCardLocked(
        gr: GameRoom,
        guesser: Participant,
        idx: Int,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        gr.spyRevealed[idx] = true
        val cardWord = gr.spyWords[idx]
        val color = gr.spyColors[idx]
        val team = gr.activeTeam
        val otherTeam = if (team == "red") "blue" else "red"

        if (color == "assassin") {
            gr.phase = "gameover"
            gr.winner = otherTeam
            gr.banner = "${guesser.name} hit the ASSASSIN ($cardWord)! ${otherTeam.uppercase()} wins!"
            gr.players.filter { it.team == otherTeam }.forEach { it.score += 300 }
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "explode")))
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
            return
        }

        if (color == team) {
            guesser.score += 100
            gr.guessesLeft--
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "coin")))
            if (spyRemainingLocked(gr, team) == 0) {
                gr.phase = "gameover"
                gr.winner = team
                gr.banner = "${team.uppercase()} uncovered all agents and wins!"
                gr.players.filter { it.team == team }.forEach { it.score += 300 }
                broadcastStateAndPrivatesLocked(gr, nowMs, out)
                return
            }
            if (gr.guessesLeft <= 0) {
                swapSpyTurnLocked(gr, "Nice hit ($cardWord)! Turn passes to ${otherTeam.uppercase()}.", nowMs, out)
            } else {
                gr.banner = "Hit $cardWord! ${gr.guessesLeft} guess(es) left for ${team.uppercase()}."
                out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
            }
        } else {
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "hit")))
            if (color == otherTeam && spyRemainingLocked(gr, otherTeam) == 0) {
                gr.phase = "gameover"
                gr.winner = otherTeam
                gr.banner = "${guesser.name} revealed ${otherTeam.uppercase()}'s last agent! ${otherTeam.uppercase()} wins!"
                gr.players.filter { it.team == otherTeam }.forEach { it.score += 300 }
                broadcastStateAndPrivatesLocked(gr, nowMs, out)
                return
            }
            swapSpyTurnLocked(gr, "${guesser.name} revealed $cardWord ($color). ${otherTeam.uppercase()}'s turn!", nowMs, out)
        }
    }

    private fun swapSpyTurnLocked(gr: GameRoom, banner: String, nowMs: Long, out: MutableList<OutMsg>) {
        gr.activeTeam = if (gr.activeTeam == "red") "blue" else "red"
        gr.subPhase = "clue"
        gr.currentClueWord = ""
        gr.currentClueCount = 0
        gr.guessesLeft = 0
        gr.round++
        gr.banner = banner
        for (p in gr.players) {
            if (p.isBot) p.nextBotActionAtMs = nowMs + 1700L + Random.nextLong(1000L)
        }
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun spyRemainingLocked(gr: GameRoom, team: String): Int {
        val count = minOf(gr.spyColors.size, gr.spyRevealed.size)
        if (count < 25) return 0
        var rem = 0
        for (i in 0 until count) {
            if (!gr.spyRevealed[i] && gr.spyColors[i] == team) rem++
        }
        return rem
    }

    private fun tickSpyGridLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        if (gr.phase != "playing") return
        if (gr.spyWords.size < 25 || gr.spyColors.size < 25 || gr.spyRevealed.size < 25) return
        val team = gr.activeTeam
        if (gr.subPhase == "clue") {
            val spymaster = gr.players.firstOrNull { it.team == team && it.role == "spymaster" } ?: return
            if (!spymaster.isBot || nowMs < spymaster.nextBotActionAtMs) return
            // Pick best cluster among unrevealed team words
            val teamIndices = (0 until 25).filter { !gr.spyRevealed[it] && gr.spyColors[it] == team }
            val byCluster = teamIndices.groupBy { wordToCluster(gr.spyWords[it]) }
            val best = byCluster.maxByOrNull { it.value.size }
            val clueWord = best?.key ?: "SIGNAL"
            val count = (best?.value?.size ?: 1).coerceIn(1, 3)
            applySpyClueLocked(gr, spymaster, clueWord, count, nowMs, out)
        } else if (gr.subPhase == "guess") {
            val hasHumanOp = gr.players.any { !it.isBot && it.team == team && it.role == "operative" }
            if (hasHumanOp) return // Wait for human operative on active team
            val botOp = gr.players.firstOrNull { it.isBot && it.team == team && it.role == "operative" } ?: return
            if (nowMs < botOp.nextBotActionAtMs) return
            botOp.nextBotActionAtMs = nowMs + 1600L
            val unrevealed = (0 until 25).filter { !gr.spyRevealed[it] }
            if (unrevealed.isEmpty()) return
            val clusterMatches = unrevealed.filter { wordToCluster(gr.spyWords[it]) == gr.currentClueWord }
            val iq = when (gr.difficulty) { 0 -> 0.45f; 2 -> 0.85f; 3 -> 0.95f; else -> 0.7f }
            val pick = if (clusterMatches.isNotEmpty() && Random.nextFloat() < iq) {
                clusterMatches.random()
            } else {
                unrevealed.filter { gr.spyColors[it] != "assassin" }.ifEmpty { unrevealed }.random()
            }
            revealSpyCardLocked(gr, botOp, pick, nowMs, out)
        }
    }

    // =========================================================================
    // 5. BOMB WORD (`bombword`)
    // =========================================================================

    private val bombSyllables = listOf(
        "TR", "ING", "ST", "AR", "EN", "CH", "OR", "AN", "ER", "ON", "AL", "LE",
        "RE", "AT", "IN", "TE", "PR", "PL", "GR", "BR", "SH", "TH", "CA", "CO",
        "DE", "EX", "UN", "OU", "EA", "OO", "LL", "SS", "CK", "ND", "NT", "MP",
        "RT", "ACK", "ENT", "ION", "EST", "AND", "FOR", "PRO", "CON", "TER", "STR",
        "TRA", "OVE", "IGH", "OUND"
    )

    // Clean original English word lexicon covering every syllable + common roots for morphological inflection
    private val bombWordLexicon: Set<String> by lazy {
        val raw = (
            "able about above account achieve across act action active actor actual adapt add address " +
            "admit adopt adult advance adventure advice afford afraid after again against age agency " +
            "agent agree ahead aim air airplane airport alarm album alert alien align alive all allow " +
            "almost alone along already also alter always amazing amber ambition among amount anchor " +
            "ancient angel anger angle angry animal ankle announce annual answer ant antenna anticipate " +
            "antique anxiety any apart apologize apparent appeal appear apple apply appoint approach " +
            "approve april apron arch arctic area arena argue arise arm armor army around arrange " +
            "arrest arrive arrow art article artist ash aside ask asleep aspect assault asset assist " +
            "assume assure astonish athlete atlas atom attach attack attempt attend attention attitude " +
            "attract auction audio audit august aunt author auto autumn avail avenue average avoid " +
            "await awake award aware away awesome awful awkward axis " +
            "baby back backpack bacon badge bag bake baker balance balcony ball ballet balloon bamboo " +
            "banana band bandage bang bank banner banquet bar barber bare bargain bark barn barrel " +
            "base baseball basic basin basis basket bat batch bath battery battle bay beach beacon " +
            "bead beam bean bear beard beast beat beauty because become bed bedroom bee beef before " +
            "begin behave behind belief believe bell belong below belt bench bend beneath benefit " +
            "berry beside best bet better between beyond bicycle bid big bike bill billion bin bind " +
            "biology bird birth biscuit bit bite bitter black blade blame blank blanket blast blaze " +
            "bleed blend bless blind blink block blond blood bloom blossom blow blue bluff blunt " +
            "board boast boat body boil bold bolt bomb bond bone bonus book boom boost boot border " +
            "bore borrow boss both bottle bottom bounce bound bow bowl box boy brain brake branch " +
            "brand brass brave bread break breakfast breath breathe breed breeze brick bride bridge " +
            "brief bright brilliant bring brisk broad broccoli broke bronze brook broom brother brown " +
            "brush bubble bucket buddy budget buffalo buffer build bulb bulk bullet bump bunch bundle " +
            "bunker burden burger burn burst bury bus bush business busy butter button buy buzz " +
            "cabin cabinet cable cactus cafe cage cake calculate calendar calf call calm camel camera " +
            "camp campaign campus can canal cancel cancer candid candle candy cane cannon canoe canon " +
            "canvas canyon cap capable capacity cape capital captain capture car carbon card care " +
            "career careful cargo carpet carrot carry cart carton carve case cash casino cast castle " +
            "casual cat catalog catch category cattle cause caution cave cease ceiling celebrate cell " +
            "cement center central century ceramic cereal certain chain chair chalk challenge chamber " +
            "champion chance change channel chaos chapter character charge charity charm chart chase " +
            "chat cheap cheat check cheek cheer cheese chef chemical cherry chest chew chick chicken " +
            "chief child chimney chin chip chocolate choice choose chop chord chorus chosen chrome " +
            "chunk church churn cigar cinema circle circuit circus citizen city civic civil claim " +
            "clam clamp clan clap clarify clash clasp class classic claw clay clean clear clerk clever " +
            "click client cliff climate climb cling clinic clip cloak clock clog clone close closet " +
            "cloth cloud clown club clue clump cluster clutch coach coal coast coat cobra code coffee " +
            "coil coin cold collapse collar collect college collide colony color column combat combine " +
            "come comedy comfort comic command comment commerce commit common compact company compare " +
            "compass compel compete compile complain complete complex comply compose compound compress " +
            "compute comrade conceal concede concept concern concert conclude concrete condemn condition " +
            "conduct cone confer confess confident confirm conflict conform confront confuse connect " +
            "conquer consent consider consist console constant construct consult consume contact contain " +
            "content contest context continue contract contrast control convert convey convince cook " +
            "cookie cool cooperate cope copper copy coral cord core cork corn corner correct corridor " +
            "costume cozy cotton couch cough could council count counter country couple courage course " +
            "court cousin cover cow cowboy cozy crab crack cradle craft cram crane crash crate crater " +
            "crawl crazy cream create creature credit creek creep crew cricket crime crisp critic " +
            "crop cross crow crowd crown crucial crude cruel cruise crumb crunch crush crust cry " +
            "crystal cub cube cucumber cuddle cuff culture cup cupboard curb cure curious curl current " +
            "curtain curve cushion custom cute cycle " +
            "dad dagger daily dairy daisy damage damp dance danger dare dark darling dart dash data " +
            "date daughter dawn day deal dean dear death debate debris decade decay decent decide " +
            "decimal deck declare decline decorate decrease dedicate deep deer defeat defend define " +
            "degree delay delete delicate delight deliver demand demo demon dense dental deny depart " +
            "depend depict deploy deposit depth derive describe desert deserve design desire desk " +
            "despair despite destroy detail detect determine develop device devil devote diagram dial " +
            "diamond diary dice dictate die diesel diet differ difficult digest digital dignity dilemma " +
            "dim dine dinner dinosaur dip direct dirt disable disagree disappear disappoint disaster " +
            "disc discard discipline disclose disco discount discover discuss disease dish disk dismiss " +
            "display dispute distance distant distinct distract distribute district disturb dive diverse " +
            "divide divine dizzy dock doctor document dodge dog doll dollar dolphin domain dome domestic " +
            "dominant donate donkey donor door dose dot double doubt dough dove down dozen draft drag " +
            "dragon drain drama dramatic draw drawer dream dress drift drill drink drip drive drop " +
            "drought drown drum dry duck duct dude duel duet dull dumb dump dune dunk durable during " +
            "dust duty dwarf dwell dynamic " +
            "each eager eagle ear early earn earth ease east easy eat echo eclipse economy edge edit " +
            "educate effect effort egg eight either elbow elder elect electric elegant element elephant " +
            "elevate eleven elite else embark embrace emerge emotion emphasis employ empty enable " +
            "enact enclose encode encounter encourage end endless endorse endure enemy energy enforce " +
            "engage engine enhance enjoy enormous enough enrich enroll ensure enter enterprise entertain " +
            "enthusiasm entire entitle entity entrance entry envelope environment envy epic episode " +
            "equal equip era erase erect erode error erupt escape escort especially essay essence " +
            "establish estate estimate eternal ethic evade evaluate even evening event eventual ever " +
            "every evidence evil evoke evolve exact exam example exceed excel except exchange excite " +
            "exclude excuse execute exercise exhaust exhibit exist exit exotic expand expect expense " +
            "experience experiment expert explain explode explore export expose express extend extent " +
            "extra extract extreme eye " +
            "fabric face facility fact factor factory fade fail faint fair faith fake fall false fame " +
            "family famous fan fancy fantasy far fare farm fashion fast fat fatal father fatigue fault " +
            "favor favorite fax fear feast feather feature february federal fee feed feel fellow female " +
            "fence ferry festival fetch fever few fiber fiction field fierce fifteen fifth fifty fight " +
            "figure file fill film filter final finance find fine finger finish fire firm first fish " +
            "fist fit five fix flag flame flank flash flask flat flavor flaw flee fleet flesh flex " +
            "flight fling flint flip float flock flood floor flora flour flow flower fluid flush flute " +
            "fly foam focus fog foil fold folk follow fond food fool foot forbid force ford forecast " +
            "foreign forest forever forget forgive fork form formal format former formula fort forth " +
            "fortune forty forum forward fossil foster found fountain four fourth fox fraction fragile " +
            "frame frank fraud free freeze french frequent fresh friction friday friend fright fringe " +
            "frog front frost frown frozen fruit fry fuel full fun function fund funny fur furnace " +
            "furniture further fury fuse future " +
            "gadget gain galaxy gallery gallon gallop gamble game gang gap garage garbage garden garlic " +
            "garment gas gasp gate gather gauge gaze gear gecko gem gender general generate generous " +
            "genius gentle genuine geography gesture get ghost giant gift giggle ginger giraffe girl " +
            "give glad glance glare glass gleam glide glimpse glitter global globe gloom glory gloss " +
            "glove glow glue goal goat gold golf good goose gorge gospel gossip govern gown grab grace " +
            "grade gradual graduate grain grand grant grape graph grasp grass grate grateful grave " +
            "gravel gravity gravy gray graze great greed green greet grief grill grim grin grind grip " +
            "groan grocery groom groove ground group grove grow growl growth guard guess guest guide " +
            "guilt guitar gulf gull gulp gum gun guru gust gut guy gym " +
            "habit habitat hack hail hair half hall halt hammer hamster hand handle hang happen happy " +
            "harbor hard hardware harm harmony harness harp harvest haste hat hatch hate haul haunt " +
            "have hawk hazard head heal health heap hear heart heat heaven heavy hedge heel height " +
            "heir helicopter hello helmet help hen herb herd here hero hesitate hidden hide high hike " +
            "hill hinge hint hip hire history hit hitch hive hoard hobby hockey hold hole holiday " +
            "hollow home honest honey hood hoof hook hoop hop hope horizon horn horror horse hose " +
            "hospital host hot hotel hour house hover how howl hub huddle hug huge human humble humor " +
            "hundred hunger hunt hurdle hurl hurry hurt husband hush hut hybrid hymn " +
            "ice icon idea ideal identify idle igloo ignore ill illegal illness image imagine imitate " +
            "immense immune impact impair impart impatient implore imply import impose impress improve " +
            "impulse inch incident include income increase indeed index indicate indoor induce industry " +
            "infant infect infer infinite inflate inflict influence inform infuse inhale inherit initial " +
            "inject injure ink inland inner innocent input inquire insect insert inside insist inspect " +
            "inspire install instance instant instead instinct instruct instrument intact intake intend " +
            "intense intent interact interest interfere interior internal interpret interrupt interval " +
            "intimate into introduce invade invalid invent invest invite involve inward iron island " +
            "isolate issue item ivory " +
            "jacket jade jaguar jail jam january jar jaw jazz jealous jeans jelly jewel job jog join " +
            "joint joke jolly jolt journal journey joy judge jug juggle juice July jump june jungle " +
            "junior junk jury just justice justify " +
            "keen keep kelp kennel kept kernel kettle key keyboard kick kid kidnap kidney kill kilo " +
            "kind king kingdom kiss kit kitchen kite kitten kiwi knee kneel knife knight knit knob " +
            "knock knot know knowledge knuckle koala " +
            "label labor lace lack ladder lady lag lagoon lake lamb lame lamp lance land lane language " +
            "lantern lap laptop large laser last late later latest laugh launch laundry lava law lawn " +
            "lawyer layer lazy lead leader leaf league leak lean leap learn lease least leather leave " +
            "lecture ledge left leg legacy legal legend leisure lemon lend length lens leopard less " +
            "lesson let letter level lever liberty library license lick lid life lift light like limb " +
            "limit limp line linear linen linger link lion lip liquid list listen lit literal little " +
            "live lizard load loaf loan lobby local locate lock lodge loft log logic lonely long look " +
            "loop loose lord lose loss lost lot loud lounge love lovely lover low lower loyal luck " +
            "luggage lumber lump lunar lunch lung lure lurk lush luxury lyric " +
            "machine mad magazine magic magnet maid mail main maintain major make male mall mammal " +
            "manage mandate mango manner mansion manual many map maple marble march margin marine mark " +
            "market marriage marry marsh mask mass massive master match mate material math matter " +
            "mature maximum may maybe mayor maze meadow meal mean meaning meanwhile measure meat mechanic " +
            "medal media medical medium meet melody melt member memory mend mental mention menu merchant " +
            "mercy mere merge merit merry mesh mess message metal meteor meter method metric metro " +
            "micro middle midnight might mild mile milk mill million mimic mind mine mineral mingle " +
            "minimal minimum minor mint minus minute miracle mirror mirth misery miss missile mission " +
            "mist mistake mix mixture moan moat mob mobile mock mode model modern modest modify moist " +
            "mold mole molecule moment Monday money monitor monkey monster month mood moon moral more " +
            "morning mortal mortar mosaic moss most motel mother motion motive motor motto mound mount " +
            "mountain mourn mouse mouth move movie much mud muffin mug mule multiple multiply mumble " +
            "mummy murder murmur muscle museum mushroom music must mustard mute mutual my mystery myth " +
            "nail naive naked name napkin narrow nation native nature naval navigate near neat neck " +
            "need needle negative neglect neighbor neither neon nephew nerve nest net network neutral " +
            "never new news next nice nickel niece night nimble nine ninja noble nod noise nomad none " +
            "noodle noon nor normal north nose notable note nothing notice notify notion noun novel " +
            "november now nozzle nuclear nude nudge number numerous nurse nut nylon " +
            "oak oar oasis oat oath obey object oblige obscure observe obtain obvious occasion occupy " +
            "occur ocean october odd odor off offend offer office officer official often oil okay old " +
            "olive olympic omega omit once one onion online only onto open opera opinion opponent " +
            "oppose optic option orange orbit orchard order ordinary organ orient origin ornament orphan " +
            "ostrich other otter ought ounce our out outcome outdoor outer outfit outing outlet outline " +
            "output outrage outside oval oven over overall overcome overflow overhead overlap overlook " +
            "overnight oversee overt owe owl own owner ox oxygen oyster ozone " +
            "pace pack package packet pad paddle page paid pail pain paint pair palace pale palm pan " +
            "pancake panda panel panic panther pants papa paper parade parcel pardon parent park parrot " +
            "part partial particle partner party pass passage passenger passion passive passport past " +
            "pasta paste pastor pat patch patent path patient patrol patron pattern pause pave paw pawn " +
            "pay peace peach peak peanut pear pearl peasant pebble pecan pedal peek peel peer peg pelican " +
            "pen penalty pencil pendant penguin penny people pepper per perceive percent perch perfect " +
            "perform perfume perhaps period perish perk permanent permit person persuade pest pet petal " +
            "petrol phantom phase pheasant phenomenon philosophy phone photo phrase physical piano pick " +
            "pickle picnic picture pie piece pierce pig pigeon pike pile pill pillar pillow pilot pin " +
            "pinch pine pineapple ping pink pint pioneer pipe pirate pistol pit pitch pitcher pivot " +
            "pizza place placid plague plain plan plane planet plank plant plaster plastic plate plateau " +
            "platform platinum platter play player plaza plead pleasant please pleasure pledge plenty " +
            "pliers plot plow pluck plug plum plumb plume plump plunge plural plus plush pocket pod " +
            "poem poet point poise poison poke polar pole police policy polish polite poll pollen " +
            "pollute polo pond ponder pony pool poor pop popcorn pope popular porch pore pork port " +
            "portable portal portion portrait pose position positive possess possible post poster pot " +
            "potato potential pottery pouch pound pour powder power practice praise prank prawn pray " +
            "preach precede precious precise predict prefer prefix pregnant premier premise premium " +
            "prepare prescribe presence present preserve president press pressure pretend pretty prevail " +
            "prevent preview previous price pride priest primary prime primitive prince princess principal " +
            "principle print prior prison privacy private prize pro probable problem proceed process " +
            "proclaim produce product profession profile profit program progress project prolong promise " +
            "promote prompt prone prong proof prop propel proper property prophet propose prospect protect " +
            "protein protest proud prove provide province provoke prow prowl prune pry psalm public " +
            "publish pudding puddle puff pull pulp pulse pump pumpkin punch punctual punish pupil puppet " +
            "puppy purchase pure purple purpose purse pursue push put puzzle pyramid " +
            "quack quad quail quake qualify quality quantity quarrel quart quarter quartz queen queer " +
            "quench query quest question queue quick quiet quill quilt quirk quit quite quiver quiz " +
            "quota quote " +
            "rabbit race rack radar radial radiant radio radish radius raft rage raid rail rain rainbow " +
            "raise rake rally ram ramble ramp ranch random range rank rapid rare rash rasp rat rate " +
            "rather ratio ration rattle raven raw ray razor reach react read ready real realize realm " +
            "ream reap rear reason rebel rebuild recall receive recent recipe recite reckless reckon " +
            "reclaim recognize recommend record recover recruit red reduce reed reef reel refer refine " +
            "reflect reform refrain refresh refuge refund refuse regain regard regime region register " +
            "regret regular reign reinforce reject relate relax release relevant reliable relief relieve " +
            "religion rely remain remark remedy remember remind remote remove render renew rent repair " +
            "repeat replace reply report represent reproduce republic request require rescue research " +
            "resemble resent reserve reside resign resist resolve resort resource respect respond rest " +
            "restaurant restore restrain restrict result resume retail retain retire retreat return " +
            "reveal revenge revenue reverse review revise revive revolt reward rhythm ribbon rice rich " +
            "rid riddle ride ridge rifle right rigid rim ring rinse riot rip ripe ripple rise risk " +
            "ritual rival river road roam roar roast rob robe robin robot robust rock rocket rod rode " +
            "rogue role roll roman romance roof rook room roost root rope rose roster rot rotate " +
            "rotten rough round route routine rover row royal rub rubber rubbish ruby rudder rude rug " +
            "ruin rule rumble rumor run rung runner runway rural rush rust " +
            "sack sacred sad saddle safari safe saga sage sail saint sake salad salary sale salmon " +
            "salon salt salute salvage same sample sand sandal sandwich sane sang sank sap sapphire " +
            "sardine sash sat satin satisfy sauce saucer sauna sausage save savor saw say scale scalp " +
            "scam scan scandal scar scarce scare scarf scatter scene scent schedule scheme scholar " +
            "school science scissors scoop scope score scorn scorpion scout scowl scramble scrap scrape " +
            "scratch scrawl scream screen screw script scroll scrub sculpt sea seal seam search season " +
            "seat second secret section sector secure see seed seek seem seen segment seize seldom " +
            "select self sell semester senate send senior sense sentence separate sequence serene series " +
            "serious sermon serpent serve server service session set settle seven several severe sew " +
            "shack shade shadow shaft shake shall shallow sham shame shampoo shamrock shape share shark " +
            "sharp shatter shave shawl she shear shed sheep sheer sheet shelf shell shelter shepherd " +
            "sheriff shield shift shimmer shin shine shingle shiny ship shirt shiver shock shoe shook " +
            "shoot shop shore short shot should shoulder shout shove shovel show shower shred shriek " +
            "shrill shrimp shrine shrink shrug shudder shuffle shun shunt shut shuttle shy sibling sick " +
            "side siege sieve sift sigh sight sign signal signature silence silent silk sill silly " +
            "silver similar simple since sincere sing single sink sip siren sister sit site situate six " +
            "size skate skeleton sketch ski skid skill skim skin skip skirt skull skunk sky slab slack " +
            "slam slang slant slap slash slate slave sled sleek sleep sleet sleeve sleigh slender slice " +
            "slick slide slight slim slime sling slip slit slogan slope slot slow slug slumber slump " +
            "slur slush sly smack small smart smash smear smell smile smirk smoke smooth smother smudge " +
            "snack snag snail snake snap snare snarl snatch sneak sneer sneeze sniff snip snob snoop " +
            "snore snorkel snout snow snug soak soap soar sob soccer social sock socket soda sofa soft " +
            "soggy soil solar sold soldier sole solemn solid solo solve somber some somehow someone " +
            "something sometime somewhat somewhere son sonar song sonic soon soothe sophisticate sore " +
            "sorrow sorry sort soul sound soup sour source south souvenir sow space spade span spare " +
            "spark sparkle sparrow sparse spasm spawn speak spear special species specific speck spectacle " +
            "speech speed spell spend sphere spice spider spike spill spin spinach spinal spindle spine " +
            "spiral spirit spite splash spleen splendid splice splinter split spoil spoke sponge sponsor " +
            "spook spool spoon sport spot spouse spout sprain sprawl spray spread spree sprig spring " +
            "sprinkle sprint sprout spruce spur spurn spy squad square squash squat squeak squeal " +
            "squeeze squid squint squirm squirt stab stable stack stadium staff stage stagger stain " +
            "stair stake stale stalk stall stamp stand standard standing star starch stare stark start " +
            "starve state static station statue status stay steady steak steal steam steed steel steep " +
            "steer stem step stereo stern stew stick stiff stifle still stilt stimulate sting stink " +
            "stint stir stitch stock stomach stone stood stool stoop stop storage store stork storm " +
            "story stout stove stow straddle straight strain strand strange strap straw stray streak " +
            "stream street strength stress stretch strict stride strike string strip stripe strive " +
            "stroke stroll strong struck structure struggle strum strut stub stubble stubborn stuck " +
            "stud student studio study stuff stumble stump stun stung stunt stupid sturdy style subdue " +
            "subject sublime submarine submit subscribe subsequent subset substance substitute subtle " +
            "subtract suburb subway succeed success such suck sudden suffer suffice sugar suggest suit " +
            "suite sulfur sullen sultan sum summary summer summit summon sun Sunday sunflower sunk " +
            "sunny sunrise sunset sunshine super superb superior superman supply support suppose " +
            "supreme sure surf surface surge surgeon surname surplus surprise surrender surround survey " +
            "survive suspect suspend sustain swallow swamp swan swap swarm sway swear sweat sweater " +
            "sweep sweet swell swept swift swim swing swipe swirl switch sword swore sworn swung " +
            "symbol symptom sync syndicate syndrome synergy syntax system " +
            "table tablet tackle tact tag tail tailor take tale talent talk tall tame tan tangle tank " +
            "tap tape taper target tariff tarp tart task taste tatter tattoo taught taunt tavern tax " +
            "taxi tea teach team tear tease tech tedious teen teeth telegraph telephone telescope tell " +
            "temper temple tempo temporary tempt ten tenant tend tender tennis tense tent tenth term " +
            "terminal terrace terrain terrible terrific territory terror test text texture than thank " +
            "that thaw the theater theft their them theme then theory therapy there thermal these " +
            "they thick thief thigh thin thing think third thirst thirteen thirty this thorn thorough " +
            "those though thought thousand thread threat three threshold threw thrift thrill thrive " +
            "throat throb throne throng throttle through throw thrust thud thug thumb thump thunder " +
            "Thursday thus tick ticket tickle tide tidy tie tiger tight tile till tilt timber time " +
            "timid tin tingle tinker tinkle tinsel tint tiny tip tiptoe tire tissue title toad toast " +
            "tobacco today toddler toe together toil toilet token told tolerate toll tomato tomb " +
            "tomorrow ton tone tongue tonight too took tool toot tooth top topic topple torch tore " +
            "torment tornado torpedo torrent tortoise toss total totem touch tough tour tourist " +
            "tournament tow toward towel tower town toy trace track tract trade tradition traffic " +
            "tragedy trail train trait traitor tram tramp trample trance tranquil transact transfer " +
            "transform transit translate transmit transparent transport trap trash travel tray tread " +
            "treasure treat treaty tree trek tremble tremendous trend trial triangle tribe trick " +
            "trickle tricycle tried trifle trigger trim trio trip triple tripod triumph trivial troll " +
            "trolley troop trophy tropic trot trouble trough troupe trouser trout trowel truce truck " +
            "trudge true truly trump trumpet trunk trust truth try tub tube tuck Tuesday tuft tug " +
            "tuition tulip tumble tummy tumor tuna tune tunnel turban turbine turf turkey turmoil turn " +
            "turnip turret turtle tusk tutor tux tuxedo twang tweak tweed tweet twelve twenty twice " +
            "twig twilight twin twine twinge twinkle twirl twist twitch two tycoon type typical tyrant " +
            "udder ugly ultimate umbrella umpire unable unarm unaware uncle uncover under undergo " +
            "underline undermine underneath understand undertake undo uneasy uneven unfair unfold " +
            "unfortunate unhappy uniform unify union unique unit unite universe university unknown " +
            "unless unlike unlikely unload unlock unlucky unpack unpaid unpleasant unplug unreal " +
            "unrest unsafe unseen unsung until untold unusual unveil unwrap up update upgrade uphold " +
            "upon upper upright uproar upset upside upstairs upstart upstream uptake upward urban urge " +
            "urgent urn us usage use useful user usher usual utensil utility utilize utter " +
            "vacant vacate vacation vaccine vacuum vague vain vale valid valley valor value valve " +
            "vampire van vandal vane vanilla vanish vanity vanquish vapor variable variant variety " +
            "various varnish vary vase vast vat vault vector vegetable vehicle veil vein velocity " +
            "velvet vendor veneer venom vent venture venue verb verdict verify verse version versus " +
            "vertical very vessel vest veteran veto vex via viable vibrant vibrate vicar vice victim " +
            "victor victory video view vigil vigor vile villa village villain vine vinegar vineyard " +
            "vintage vinyl viola violate violent violet violin viper viral virgin virtual virtue virus " +
            "visa visible vision visit visitor visor vista visual vital vitamin vivid vocal vodka " +
            "vogue voice void volcano volley volt volume volunteer vomit vote vouch vow vowel voyage " +
            "vulgar vulture " +
            "waddle wade wafer waffle wag wage wager wagon waist wait waiter waive wake walk wall " +
            "wallet wallow walnut walrus wand wander wane want war ward warden wardrobe ware warehouse " +
            "warfare warm warmth warn warp warrant warrior wart wary wash wasp waste watch water " +
            "waterfall watermelon wave waver wax way weak wealth weapon wear weary weather weave web " +
            "wed wedding wedge Wednesday weed week weekend weekly weep weigh weight weird welcome weld " +
            "welfare well went wept were west western wet whale wharf what wheat wheel wheeze whelp " +
            "when where whether which whiff while whim whimper whine whip whir whirl whisk whisker " +
            "whiskey whisper whistle white whittle who whoever whole whom whose why wick wicked wicker " +
            "wicket wide widen widow width wield wife wig wiggle wild wilderness wildlife wile will " +
            "willing willow wilt wily win wince winch wind window windy wine wing wink winner winter " +
            "wipe wire wisdom wise wish wisp wistful wit witch with withdraw wither withhold within " +
            "without witness witty wizard wobble woe woke wolf woman womb women won wonder woo wood " +
            "wooden wool word work world worm worn worry worse worship worst worth worthy would wound " +
            "wove wrack wrap wrath wreak wreath wreck wren wrench wrest wrestle wretch wriggle wring " +
            "wrinkle wrist writ write writer writhe wrong wrote wrought wrung wry " +
            "xenon xerox yacht yak yam yank yard yarn yawn year yearn yeast yell yellow yelp yes " +
            "yesterday yet yield yodel yoga yogurt yoke yolk yonder you young your youth yowl yucca " +
            "zeal zebra zenith zero zest zigzag zinc zing zipper zodiac zombie zone zoo zoom zucchini"
            )
        raw.split(Regex("\\s+")).filter { it.isNotBlank() }.toHashSet()
    }

    private fun isValidBombWord(rawWord: String, syllable: String, used: Set<String>): Pair<Boolean, String?> {
        val w = rawWord.trim().lowercase()
        if (w.length < 3) return false to "Too short (min 3 letters)"
        if (!w.all { it in 'a'..'z' }) return false to "Letters A-Z only"
        if (!w.contains(syllable.lowercase())) return false to "Must contain '$syllable'"
        if (w in used) return false to "'${w.uppercase()}' already used!"
        if (isRecognizedEnglishWord(w)) return true to null
        return false to "Word not recognized"
    }

    private fun isRecognizedEnglishWord(w: String): Boolean {
        if (w in bombWordLexicon) return true
        // Morphological stem checks for common valid English inflections/derivations
        val suffixes = listOf("ing", "ings", "ed", "es", "s", "er", "ers", "est", "ly", "ness", "ment", "tion", "able", "ful", "less")
        for (suf in suffixes) {
            if (w.length > suf.length + 2 && w.endsWith(suf)) {
                val stem = w.dropLast(suf.length)
                if (stem in bombWordLexicon) return true
                if ((stem + "e") in bombWordLexicon) return true
                if (stem.length >= 2 && stem.last() == stem[stem.length - 2] && stem.dropLast(1) in bombWordLexicon) return true
                if (suf == "es" && stem.endsWith("i") && (stem.dropLast(1) + "y") in bombWordLexicon) return true
                if (suf == "ed" && stem.endsWith("i") && (stem.dropLast(1) + "y") in bombWordLexicon) return true
                if (suf == "er" && stem.endsWith("i") && (stem.dropLast(1) + "y") in bombWordLexicon) return true
            }
        }
        val prefixes = listOf("un", "re", "pre", "mis", "dis", "over", "out")
        for (pre in prefixes) {
            if (w.length > pre.length + 2 && w.startsWith(pre)) {
                val rest = w.drop(pre.length)
                if (rest in bombWordLexicon) return true
            }
        }
        return false
    }

    private fun initBombWordLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phase = "playing"
        gr.round = 1
        gr.totalRounds = 1
        gr.usedWords.clear()
        gr.lastWord = ""
        gr.lastWordBy = ""
        gr.liveDraft = ""
        for (p in gr.players) {
            p.lives = 3
            p.alive = true
            p.score = 0
        }
        val first = gr.players.first()
        passBombToLocked(gr, first, nowMs, out)
    }

    private fun passBombToLocked(gr: GameRoom, holder: Participant, nowMs: Long, out: MutableList<OutMsg>) {
        gr.bombHolderId = holder.id
        gr.activeSyllable = pickSyllableWithAvailableWords(gr.usedWords)
        val baseMs = when (gr.difficulty) {
            0 -> 14_000L
            2 -> 10_000L
            3 -> 8_500L
            else -> 12_000L
        }
        val roundPenalty = ((gr.round - 1) * 250L).coerceAtMost(3500L)
        gr.bombDurationMs = (baseMs - roundPenalty).coerceAtLeast(7500L)
        gr.phaseEndsAtMs = nowMs + gr.bombDurationMs
        gr.liveDraft = ""
        gr.banner = "${holder.name} has the bomb! Syllable: ${gr.activeSyllable}"
        if (holder.isBot) {
            val thinkBase = when (gr.difficulty) { 0 -> 3800L; 2 -> 2100L; 3 -> 1600L; else -> 2800L }
            holder.nextBotActionAtMs = nowMs + thinkBase + Random.nextLong(1800L)
        }
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun pickSyllableWithAvailableWords(used: Set<String>): String {
        val shuffled = bombSyllables.shuffled()
        for (syl in shuffled) {
            val lower = syl.lowercase()
            if (bombWordLexicon.any { it.contains(lower) && it !in used }) return syl
        }
        return shuffled.first()
    }

    private fun handleBombWordActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        if (gr.phase != "playing") return
        val p = gr.players.firstOrNull { it.id == fromId } ?: return
        if (p.id != gr.bombHolderId || !p.alive) return

        when (action) {
            "typing" -> {
                val txt = (data["text"] as? String)?.trim()?.take(28) ?: ""
                gr.liveDraft = txt
                out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
            }
            "submit_word" -> {
                val raw = (data["word"] as? String)?.trim() ?: ""
                val (ok, reason) = isValidBombWord(raw, gr.activeSyllable, gr.usedWords)
                if (!ok) {
                    out.add(OutMsg.Peer(p.id, gr.roomId, linkedMapOf("kind" to "toast", "message" to (reason ?: "Invalid word"))))
                    out.add(OutMsg.Peer(p.id, gr.roomId, linkedMapOf("kind" to "sfx", "name" to "hit")))
                    return
                }
                acceptBombWordLocked(gr, p, raw.lowercase(), nowMs, out)
            }
        }
    }

    private fun acceptBombWordLocked(gr: GameRoom, p: Participant, word: String, nowMs: Long, out: MutableList<OutMsg>) {
        gr.usedWords.add(word)
        gr.lastWord = word.uppercase()
        gr.lastWordBy = p.name
        val pts = word.length * 15 + gr.timeLeftSec(nowMs) * 5
        p.score += pts
        gr.round++
        out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "coin")))
        val next = nextAliveAfterLocked(gr, p.id) ?: p
        passBombToLocked(gr, next, nowMs, out)
    }

    private fun nextAliveAfterLocked(gr: GameRoom, currentId: String): Participant? {
        val idx = gr.players.indexOfFirst { it.id == currentId }
        val n = gr.players.size
        for (step in 1..n) {
            val cand = gr.players[(idx + step) % n]
            if (cand.alive) return cand
        }
        return null
    }

    private fun tickBombWordLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        if (gr.phase != "playing") return
        val holder = gr.players.firstOrNull { it.id == gr.bombHolderId && it.alive }
        if (holder == null) {
            val next = gr.players.firstOrNull { it.alive }
            if (next != null) passBombToLocked(gr, next, nowMs, out)
            return
        }
        if (holder.isBot && nowMs >= holder.nextBotActionAtMs) {
            val failChance = when (gr.difficulty) { 0 -> 0.25f; 2 -> 0.08f; 3 -> 0.02f; else -> 0.14f }
            val lower = gr.activeSyllable.lowercase()
            val candidate = if (Random.nextFloat() >= failChance) {
                bombWordLexicon.filter { it.contains(lower) && it !in gr.usedWords }.randomOrNull()
            } else null
            if (candidate != null) {
                acceptBombWordLocked(gr, holder, candidate, nowMs, out)
                return
            } else {
                holder.nextBotActionAtMs = gr.phaseEndsAtMs + 10_000L
            }
        }
        if (nowMs >= gr.phaseEndsAtMs) {
            holder.lives = (holder.lives - 1).coerceAtLeast(0)
            if (holder.lives <= 0) holder.alive = false
            out.add(
                OutMsg.Broadcast(
                    gr.roomId,
                    linkedMapOf(
                        "kind" to "boom",
                        "gameId" to "bombword",
                        "roomId" to gr.roomId,
                        "victimId" to holder.id,
                        "victimName" to holder.name,
                        "livesLeft" to holder.lives
                    )
                )
            )
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "explode")))
            val survivors = gr.players.filter { it.alive }
            if (survivors.size <= 1) {
                val champ = survivors.firstOrNull() ?: holder
                champ.score += 300
                gr.phase = "gameover"
                gr.winner = champ.name
                gr.phaseEndsAtMs = 0L
                gr.banner = "BOOM! ${champ.name} is the last survivor!"
                broadcastStateAndPrivatesLocked(gr, nowMs, out)
            } else {
                val next = nextAliveAfterLocked(gr, holder.id) ?: survivors.first()
                gr.banner = "BOOM! ${holder.name} lost a life (${holder.lives} left)!"
                passBombToLocked(gr, next, nowMs, out)
            }
        }
    }

    // =========================================================================
    // 6. BLUFF CLASH (`bluff`)
    // =========================================================================

    private val bluffPrompts = listOf(
        "The worst thing to hear on the cabin intercom right after takeoff:",
        "A terrible slogan for a budget airline:",
        "What the pilot is ACTUALLY doing behind the cockpit door:",
        "An unexpected item confiscated at airport security:",
        "The real reason your flight was delayed 4 hours:",
        "Name a luxury upgrade nobody asked for in Seat 34B:",
        "What clouds secretly complain about:",
        "The worst snack to open on a silent night flight:",
        "An honest name for the tiny airplane pillow:",
        "The secret VIP code word for 'free extra pretzels':",
        "Why aliens refused to abduct our flight:",
        "A suspiciously cheap souvenir from Duty Free:",
        "What your luggage does after going down the conveyor belt:",
        "The worst movie to watch on the seatback screen:",
        "A rejected safety-card illustration:",
        "What birds think when they see a Boeing 787:"
    )

    private val botBluffAnswers = listOf(
        "Anyone remember how to land this thing?",
        "We fly you there... eventually!",
        "Playing Air Games on autopilot",
        "Three raccoons in a trench coat",
        "The captain misplaced his lucky socks",
        "Complimentary turbulence",
        "Why are these humans so loud?",
        "Extra-crunchy garlic sardines",
        "Neck-Dislocator 3000",
        "Pretzel Protocol Alpha",
        "No legroom in the UFO either",
        "A snowglobe of this exact airport",
        "Competing in underground baggage limbo",
        "10 hours of silent elevator footage",
        "Inflating the life vest indoors for fun",
        "Show-off metal pigeons!"
    )

    private fun initBluffLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.round = 0
        gr.totalRounds = 3
        startBluffRoundLocked(gr, nowMs, out)
    }

    private fun startBluffRoundLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.round++
        if (gr.round > gr.totalRounds) {
            gr.phase = "gameover"
            val top = gr.players.maxByOrNull { it.score }
            gr.winner = top?.name
            gr.phaseEndsAtMs = 0L
            gr.banner = "Bluff Clash Champion: ${top?.name ?: "Tie"}!"
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
            return
        }
        gr.bluffMatchups.clear()
        gr.activeMatchupIdx = 0
        val shuffledPrompts = bluffPrompts.shuffled()
        val n = gr.players.size
        // Pair each player into matchups cleanly
        if (n % 2 == 0) {
            val order = gr.players.shuffled()
            for (i in order.indices step 2) {
                gr.bluffMatchups.add(
                    BluffMatchup(
                        idx = gr.bluffMatchups.size,
                        prompt = shuffledPrompts[gr.bluffMatchups.size % shuffledPrompts.size],
                        playerAId = order[i].id,
                        playerBId = order[i + 1].id
                    )
                )
            }
        } else {
            val order = gr.players.shuffled()
            for (i in order.indices) {
                gr.bluffMatchups.add(
                    BluffMatchup(
                        idx = i,
                        prompt = shuffledPrompts[i % shuffledPrompts.size],
                        playerAId = order[i].id,
                        playerBId = order[(i + 1) % n].id
                    )
                )
            }
        }
        gr.phase = "answering"
        gr.phaseEndsAtMs = nowMs + 28_000L
        gr.banner = "Round ${gr.round}/${gr.totalRounds}: Write your funniest bluff!"
        for (p in gr.players) {
            if (p.isBot) p.nextBotActionAtMs = nowMs + 1500L + Random.nextLong(2500L)
        }
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun handleBluffActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        gr.players.firstOrNull { it.id == fromId } ?: return
        when (action) {
            "submit_answer" -> {
                if (gr.phase != "answering") return
                val mIdx = (data["matchupIdx"] as? Number)?.toInt() ?: return
                val text = (data["text"] as? String)?.trim()?.take(110) ?: return
                if (text.isEmpty()) return
                val m = gr.bluffMatchups.getOrNull(mIdx) ?: return
                if (m.playerAId == fromId) m.answerA = text
                else if (m.playerBId == fromId) m.answerB = text
                else return
                out.add(OutMsg.Peer(fromId, gr.roomId, buildPrivatePayloadLocked(gr, fromId)!!))
                if (gr.bluffMatchups.all { it.answerA.isNotEmpty() && it.answerB.isNotEmpty() }) {
                    startBluffVotingLocked(gr, 0, nowMs, out)
                } else {
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "vote" -> {
                if (gr.phase != "voting") return
                val m = gr.bluffMatchups.getOrNull(gr.activeMatchupIdx) ?: return
                if (fromId == m.playerAId || fromId == m.playerBId) return
                val choice = (data["choice"] as? String)?.uppercase()
                if (choice != "A" && choice != "B") return
                m.votes[fromId] = choice
                val eligible = gr.players.count { it.id != m.playerAId && it.id != m.playerBId }
                if (m.votes.size >= eligible) {
                    resolveBluffMatchupLocked(gr, nowMs, out)
                } else {
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
        }
    }

    private fun startBluffVotingLocked(gr: GameRoom, matchupIdx: Int, nowMs: Long, out: MutableList<OutMsg>) {
        gr.activeMatchupIdx = matchupIdx
        gr.phase = "voting"
        gr.phaseEndsAtMs = nowMs + 16_000L
        val m = gr.bluffMatchups[matchupIdx]
        if (m.answerA.isEmpty()) m.answerA = botBluffAnswers.random()
        if (m.answerB.isEmpty()) m.answerB = botBluffAnswers.random()
        gr.banner = "Vote for the funniest answer!"
        for (p in gr.players) {
            if (p.isBot) p.nextBotActionAtMs = nowMs + 1500L + Random.nextLong(2200L)
        }
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun resolveBluffMatchupLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val m = gr.bluffMatchups.getOrNull(gr.activeMatchupIdx) ?: return
        val votesA = m.votes.values.count { it == "A" }
        val votesB = m.votes.values.count { it == "B" }
        val pA = gr.players.firstOrNull { it.id == m.playerAId }
        val pB = gr.players.firstOrNull { it.id == m.playerBId }
        val mult = gr.round
        if (pA != null) pA.score += votesA * 100 * mult + (if (votesA > 0 && votesB == 0) 150 else 0)
        if (pB != null) pB.score += votesB * 100 * mult + (if (votesB > 0 && votesA == 0) 150 else 0)
        gr.phase = "matchup_result"
        gr.phaseEndsAtMs = nowMs + 4500L
        gr.banner = when {
            votesA > votesB -> "${pA?.name ?: "A"} wins the clash! ($votesA–$votesB)"
            votesB > votesA -> "${pB?.name ?: "B"} wins the clash! ($votesB–$votesA)"
            else -> "Split hype! ($votesA–$votesB)"
        }
        out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "cheer")))
        out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
    }

    private fun tickBluffLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        when (gr.phase) {
            "answering" -> {
                val expired = nowMs >= gr.phaseEndsAtMs
                for (m in gr.bluffMatchups) {
                    val pA = gr.players.firstOrNull { it.id == m.playerAId }
                    if (m.answerA.isEmpty() && (expired || (pA?.isBot == true && nowMs >= pA.nextBotActionAtMs))) {
                        m.answerA = botBluffAnswers.random()
                    }
                    val pB = gr.players.firstOrNull { it.id == m.playerBId }
                    if (m.answerB.isEmpty() && (expired || (pB?.isBot == true && nowMs >= pB.nextBotActionAtMs))) {
                        m.answerB = botBluffAnswers.filter { it != m.answerA }.randomOrNull() ?: botBluffAnswers.random()
                    }
                }
                if (gr.bluffMatchups.all { it.answerA.isNotEmpty() && it.answerB.isNotEmpty() }) {
                    startBluffVotingLocked(gr, 0, nowMs, out)
                }
            }
            "voting" -> {
                val m = gr.bluffMatchups.getOrNull(gr.activeMatchupIdx) ?: return
                for (p in gr.players) {
                    if (!p.isBot || p.id == m.playerAId || p.id == m.playerBId || m.votes.containsKey(p.id)) continue
                    if (nowMs >= p.nextBotActionAtMs) {
                        m.votes[p.id] = if (Random.nextBoolean()) "A" else "B"
                    }
                }
                val eligible = gr.players.count { it.id != m.playerAId && it.id != m.playerBId }
                if (m.votes.size >= eligible || nowMs >= gr.phaseEndsAtMs) {
                    resolveBluffMatchupLocked(gr, nowMs, out)
                }
            }
            "matchup_result" -> {
                if (nowMs >= gr.phaseEndsAtMs) {
                    val nextIdx = gr.activeMatchupIdx + 1
                    if (nextIdx < gr.bluffMatchups.size) {
                        startBluffVotingLocked(gr, nextIdx, nowMs, out)
                    } else {
                        startBluffRoundLocked(gr, nowMs, out)
                    }
                }
            }
        }
    }

    // =========================================================================
    // 7. NIGHTFALL MAFIA (`mafia`)
    // =========================================================================

    private fun initMafiaLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val n = gr.players.size
        val mafiaCount = when {
            n >= 10 -> 3
            n >= 7 -> 2
            else -> 1
        }
        val shuffled = gr.players.shuffled()
        shuffled.forEachIndexed { idx, p ->
            p.alive = true
            p.score = 0
            p.role = when {
                idx < mafiaCount -> "Mafia"
                idx == mafiaCount -> "Doctor"
                idx == mafiaCount + 1 -> "Detective"
                else -> "Villager"
            }
        }
        gr.dayNumber = 1
        gr.round = 1
        gr.totalRounds = 99
        startMafiaNightLocked(gr, nowMs, out)
    }

    private fun startMafiaNightLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        gr.phase = "night"
        gr.phaseEndsAtMs = nowMs + 20_000L
        gr.mafiaTargetId = null
        gr.doctorSaveId = null
        gr.detectiveTargetId = null
        gr.detectiveInspectText = ""
        gr.dawnSummary = ""
        gr.nightActedIds.clear()
        gr.votes.clear()
        gr.banner = "Night ${gr.dayNumber} falls... Special roles, choose your targets."
        for (p in gr.players) {
            if (p.isBot && p.alive) p.nextBotActionAtMs = nowMs + 1600L + Random.nextLong(2400L)
        }
        addChatLocked(gr, "server", "Narrator", "Night ${gr.dayNumber} begins. Everyone closes their eyes...", system = true, out = out)
        broadcastStateAndPrivatesLocked(gr, nowMs, out)
    }

    private fun handleMafiaActionLocked(
        gr: GameRoom,
        fromId: String,
        action: String,
        data: Map<String, Any?>,
        nowMs: Long,
        out: MutableList<OutMsg>
    ) {
        val p = gr.players.firstOrNull { it.id == fromId } ?: return
        if (!p.alive) return
        when (action) {
            "night_action" -> {
                if (gr.phase != "night" || p.id in gr.nightActedIds) return
                val targetId = (data["targetId"] as? String)?.trim() ?: return
                val target = gr.players.firstOrNull { it.id == targetId && it.alive } ?: return
                when (p.role) {
                    "Mafia" -> {
                        if (target.role == "Mafia") return
                        gr.mafiaTargetId = target.id
                        gr.nightActedIds.add(p.id)
                    }
                    "Doctor" -> {
                        gr.doctorSaveId = target.id
                        gr.nightActedIds.add(p.id)
                    }
                    "Detective" -> {
                        gr.detectiveTargetId = target.id
                        val isMaf = target.role == "Mafia"
                        gr.detectiveInspectText = "${target.name} is ${if (isMaf) "MAFIA!" else "Innocent."}"
                        gr.nightActedIds.add(p.id)
                        out.add(OutMsg.Peer(p.id, gr.roomId, buildPrivatePayloadLocked(gr, p.id)!!))
                    }
                    else -> return
                }
                if (allMafiaNightRolesActedLocked(gr)) {
                    resolveMafiaNightLocked(gr, nowMs, out)
                } else {
                    out.add(OutMsg.Peer(p.id, gr.roomId, buildPrivatePayloadLocked(gr, p.id)!!))
                }
            }
            "vote" -> {
                if (gr.phase != "day" || gr.votes.containsKey(p.id)) return
                val targetId = (data["targetId"] as? String)?.trim() ?: "skip"
                val valid = targetId == "skip" || gr.players.any { it.id == targetId && it.alive }
                if (!valid) return
                gr.votes[p.id] = targetId
                val aliveCount = gr.players.count { it.alive }
                if (gr.votes.size >= aliveCount) {
                    resolveMafiaDayVoteLocked(gr, nowMs, out)
                } else {
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
        }
    }

    private fun allMafiaNightRolesActedLocked(gr: GameRoom): Boolean {
        val aliveMafia = gr.players.any { it.alive && it.role == "Mafia" }
        val aliveDoc = gr.players.any { it.alive && it.role == "Doctor" }
        val aliveDet = gr.players.any { it.alive && it.role == "Detective" }
        if (aliveMafia && gr.mafiaTargetId == null) return false
        if (aliveDoc && gr.doctorSaveId == null) return false
        if (aliveDet && gr.detectiveTargetId == null) return false
        return true
    }

    private fun resolveMafiaNightLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val target = gr.mafiaTargetId?.let { tid -> gr.players.firstOrNull { it.id == tid && it.alive } }
        if (target != null && target.id != gr.doctorSaveId) {
            target.alive = false
            gr.dawnSummary = "At dawn, ${target.name} was eliminated by the Mafia!"
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "explode")))
        } else if (target != null && target.id == gr.doctorSaveId) {
            gr.dawnSummary = "The Doctor saved ${target.name} in the nick of time! Everyone survived!"
            gr.players.firstOrNull { it.role == "Doctor" && it.alive }?.let { it.score += 120 }
            out.add(OutMsg.Broadcast(gr.roomId, linkedMapOf("kind" to "sfx", "name" to "perfect")))
        } else {
            gr.dawnSummary = "A quiet night passed with no casualties."
        }
        gr.phase = "dawn"
        gr.phaseEndsAtMs = nowMs + 4500L
        gr.banner = gr.dawnSummary
        addChatLocked(gr, "server", "Narrator", gr.dawnSummary, system = true, out = out)
        if (!checkMafiaWinLocked(gr, nowMs, out)) {
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
        }
    }

    private fun resolveMafiaDayVoteLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        val tally = LinkedHashMap<String, Int>()
        for ((_, t) in gr.votes) tally[t] = (tally[t] ?: 0) + 1
        var topKey: String? = null
        var topVotes = 0
        var tie = false
        for ((k, v) in tally) {
            if (v > topVotes) {
                topVotes = v; topKey = k; tie = false
            } else if (v == topVotes) {
                tie = true
            }
        }
        gr.phase = "vote_result"
        gr.phaseEndsAtMs = nowMs + 4500L
        if (!tie && topKey != null && topKey != "skip") {
            val target = gr.players.firstOrNull { it.id == topKey && it.alive }
            if (target != null) {
                target.alive = false
                gr.ejectedId = target.id
                gr.ejectedName = target.name
                gr.banner = "Town voted out ${target.name} (${target.role})!"
                addChatLocked(gr, "server", "Town Square", gr.banner, system = true, out = out)
            } else {
                gr.banner = "Nobody was voted out."
            }
        } else {
            gr.ejectedId = null
            gr.ejectedName = null
            gr.banner = if (tie) "Tie vote! Nobody was voted out." else "Town skipped the vote."
            addChatLocked(gr, "server", "Town Square", gr.banner, system = true, out = out)
        }
        if (!checkMafiaWinLocked(gr, nowMs, out)) {
            out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
        }
    }

    private fun checkMafiaWinLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>): Boolean {
        val aliveMaf = gr.players.count { it.alive && it.role == "Mafia" }
        val aliveTown = gr.players.count { it.alive && it.role != "Mafia" }
        if (aliveMaf == 0) {
            gr.phase = "gameover"
            gr.winner = "Town"
            gr.phaseEndsAtMs = 0L
            gr.banner = "All Mafia eliminated! Town wins!"
            gr.players.filter { it.role != "Mafia" }.forEach { it.score += 300 }
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
            return true
        }
        if (aliveMaf >= aliveTown) {
            gr.phase = "gameover"
            gr.winner = "Mafia"
            gr.phaseEndsAtMs = 0L
            gr.banner = "Mafia outnumbers the Town! Mafia wins!"
            gr.players.filter { it.role == "Mafia" }.forEach { it.score += 300 }
            broadcastStateAndPrivatesLocked(gr, nowMs, out)
            return true
        }
        return false
    }

    private fun tickMafiaLocked(gr: GameRoom, nowMs: Long, out: MutableList<OutMsg>) {
        when (gr.phase) {
            "night" -> {
                for (p in gr.players) {
                    if (!p.isBot || !p.alive || p.id in gr.nightActedIds || nowMs < p.nextBotActionAtMs) continue
                    when (p.role) {
                        "Mafia" -> {
                            val targets = gr.players.filter { it.alive && it.role != "Mafia" }
                            if (targets.isNotEmpty() && gr.mafiaTargetId == null) {
                                gr.mafiaTargetId = targets.random().id
                            }
                            gr.nightActedIds.add(p.id)
                        }
                        "Doctor" -> {
                            val targets = gr.players.filter { it.alive }
                            if (targets.isNotEmpty()) gr.doctorSaveId = targets.random().id
                            gr.nightActedIds.add(p.id)
                        }
                        "Detective" -> {
                            val targets = gr.players.filter { it.alive && it.id != p.id }
                            if (targets.isNotEmpty()) {
                                val tgt = targets.random()
                                gr.detectiveTargetId = tgt.id
                                gr.detectiveInspectText = "${tgt.name} is ${if (tgt.role == "Mafia") "MAFIA!" else "Innocent."}"
                            }
                            gr.nightActedIds.add(p.id)
                        }
                    }
                }
                if (allMafiaNightRolesActedLocked(gr) || nowMs >= gr.phaseEndsAtMs) {
                    resolveMafiaNightLocked(gr, nowMs, out)
                }
            }
            "dawn" -> {
                if (nowMs >= gr.phaseEndsAtMs) {
                    gr.phase = "day"
                    gr.phaseEndsAtMs = nowMs + 35_000L
                    gr.votes.clear()
                    gr.ejectedId = null
                    gr.ejectedName = null
                    gr.banner = "Day ${gr.dayNumber}: Discuss and vote!"
                    for (p in gr.players) {
                        if (p.isBot && p.alive) p.nextBotActionAtMs = nowMs + 2500L + Random.nextLong(4500L)
                    }
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "day" -> {
                var changed = false
                for (p in gr.players) {
                    if (!p.isBot || !p.alive || gr.votes.containsKey(p.id) || nowMs < p.nextBotActionAtMs) continue
                    val lines = listOf(
                        "Any leads from last night?",
                        "I'm keeping a close eye on everyone...",
                        "Let's not rush a random vote!",
                        "Something feels off about the quiet ones."
                    )
                    if (Random.nextFloat() < 0.4f) {
                        addChatLocked(gr, p.id, p.name, lines.random(), system = false, out = out)
                    }
                    val cands = gr.players.filter { it.alive && it.id != p.id && (p.role != "Mafia" || it.role != "Mafia") }
                    gr.votes[p.id] = if (cands.isNotEmpty() && Random.nextFloat() < 0.65f) cands.random().id else "skip"
                    changed = true
                }
                val aliveCount = gr.players.count { it.alive }
                if (gr.votes.size >= aliveCount || nowMs >= gr.phaseEndsAtMs) {
                    resolveMafiaDayVoteLocked(gr, nowMs, out)
                } else if (changed) {
                    out.add(OutMsg.Broadcast(gr.roomId, buildStatePayloadLocked(gr, nowMs)))
                }
            }
            "vote_result" -> {
                if (nowMs >= gr.phaseEndsAtMs) {
                    gr.dayNumber++
                    gr.round = gr.dayNumber
                    startMafiaNightLocked(gr, nowMs, out)
                }
            }
        }
    }

    // =========================================================================
    // Payload Builders (Public State + Private Per-Player State)
    // =========================================================================

    private fun buildStatePayloadLocked(gr: GameRoom, nowMs: Long): Map<String, Any?> {
        val revealRoles = gr.phase == "gameover"
        val base = linkedMapOf<String, Any?>(
            "kind" to "state",
            "gameId" to gr.gameId,
            "roomId" to gr.roomId,
            "phase" to gr.phase,
            "round" to gr.round,
            "totalRounds" to gr.totalRounds,
            "timeLeft" to gr.timeLeftSec(nowMs),
            "difficulty" to gr.difficulty,
            "banner" to gr.banner,
            "winner" to gr.winner,
            "players" to gr.players.map { it.toPublicMap(revealRoles) },
            "chat" to gr.chat.map { it.toMap() }
        )

        when (gr.gameId) {
            "impostor" -> {
                base["rooms"] = cabinRooms
                base["taskProgress"] = impostorTaskProgressLocked(gr)
                base["lightsOut"] = gr.lightsOut
                base["bodies"] = gr.bodies.map { it.toMap() }
                base["votedIds"] = gr.votes.keys.toList()
                base["ejectedId"] = gr.ejectedId
                base["ejectedName"] = gr.ejectedName
                base["ejectedWasImpostor"] = gr.ejectedWasImpostor
            }
            "sketch" -> {
                val drawer = gr.players.firstOrNull { it.id == gr.drawerId }
                base["drawerId"] = gr.drawerId
                base["drawerName"] = drawer?.name ?: ""
                base["maskedWord"] = maskedSketchWordLocked(gr)
                base["wordLength"] = gr.secretWord.length
                base["guessedIds"] = gr.guessedIds.toList()
                base["strokes"] = gr.strokes.toList()
                if (gr.phase == "round_end" || gr.phase == "gameover") {
                    base["revealedWord"] = gr.secretWord
                }
            }
            "telephone" -> {
                base["stepIdx"] = gr.phoneStepIdx
                base["totalSteps"] = gr.phoneTotalSteps
                base["submittedIds"] = gr.phoneSubmittedIds.toList()
                if (gr.phase == "reveal" || gr.phase == "gameover") {
                    base["revealBookIdx"] = gr.revealBookIdx
                    base["revealStepIdx"] = gr.revealStepIdx
                    base["totalBooks"] = gr.phoneBooks.size
                    val book = gr.phoneBooks.getOrNull(gr.revealBookIdx)
                    if (book != null) {
                        val visibleSteps = if (gr.phase == "gameover") book.steps else book.steps.take(gr.revealStepIdx + 1)
                        base["revealBook"] = linkedMapOf(
                            "ownerId" to book.ownerId,
                            "ownerName" to book.ownerName,
                            "totalSteps" to book.steps.size,
                            "steps" to visibleSteps.map { it.toMap() }
                        )
                    }
                }
            }
            "spygrid" -> {
                base["subPhase"] = gr.subPhase
                base["activeTeam"] = gr.activeTeam
                base["clueWord"] = gr.currentClueWord
                base["clueCount"] = gr.currentClueCount
                base["guessesLeft"] = gr.guessesLeft
                base["redRemaining"] = spyRemainingLocked(gr, "red")
                base["blueRemaining"] = spyRemainingLocked(gr, "blue")
                val boardSize = minOf(gr.spyWords.size, gr.spyColors.size, gr.spyRevealed.size)
                val board = if (boardSize >= 25) {
                    (0 until boardSize).map { idx ->
                        val rev = gr.spyRevealed[idx] || gr.phase == "gameover"
                        linkedMapOf<String, Any?>(
                            "index" to idx,
                            "word" to gr.spyWords[idx],
                            "revealed" to gr.spyRevealed[idx],
                            "color" to if (rev) gr.spyColors[idx] else null
                        )
                    }
                } else {
                    emptyList()
                }
                base["board"] = board
                base["rosters"] = gr.players.map {
                    linkedMapOf("id" to it.id, "name" to it.name, "team" to it.team, "role" to it.role, "isBot" to it.isBot)
                }
            }
            "bombword" -> {
                val holder = gr.players.firstOrNull { it.id == gr.bombHolderId }
                base["bombHolderId"] = gr.bombHolderId
                base["bombHolderName"] = holder?.name ?: ""
                base["syllable"] = gr.activeSyllable
                base["bombDurationSec"] = (gr.bombDurationMs / 1000.0)
                base["lastWord"] = gr.lastWord
                base["lastWordBy"] = gr.lastWordBy
                base["liveDraft"] = gr.liveDraft
                base["usedCount"] = gr.usedWords.size
            }
            "bluff" -> {
                base["submittedCount"] = gr.bluffMatchups.sumOf {
                    (if (it.answerA.isNotEmpty()) 1 else 0) + (if (it.answerB.isNotEmpty()) 1 else 0)
                }
                base["totalExpected"] = gr.bluffMatchups.size * 2
                if (gr.phase == "voting" || gr.phase == "matchup_result") {
                    val m = gr.bluffMatchups.getOrNull(gr.activeMatchupIdx)
                    if (m != null) {
                        val pA = gr.players.firstOrNull { it.id == m.playerAId }
                        val pB = gr.players.firstOrNull { it.id == m.playerBId }
                        val reveal = gr.phase == "matchup_result"
                        base["activeMatchupIdx"] = gr.activeMatchupIdx
                        base["totalMatchups"] = gr.bluffMatchups.size
                        base["currentMatchup"] = linkedMapOf<String, Any?>(
                            "idx" to m.idx,
                            "prompt" to m.prompt,
                            "answerA" to m.answerA,
                            "answerB" to m.answerB,
                            "playerAId" to m.playerAId,
                            "playerBId" to m.playerBId,
                            "playerAName" to (if (reveal) pA?.name else "Contender A"),
                            "playerBName" to (if (reveal) pB?.name else "Contender B"),
                            "votesA" to (if (reveal) m.votes.values.count { it == "A" } else 0),
                            "votesB" to (if (reveal) m.votes.values.count { it == "B" } else 0),
                            "votedIds" to m.votes.keys.toList()
                        )
                    }
                }
            }
            "mafia" -> {
                base["dayNumber"] = gr.dayNumber
                base["dawnSummary"] = gr.dawnSummary
                base["votedIds"] = gr.votes.keys.toList()
                base["ejectedId"] = gr.ejectedId
                base["ejectedName"] = gr.ejectedName
            }
        }
        return base
    }

    private fun buildPrivatePayloadLocked(gr: GameRoom, peerId: String): Map<String, Any?>? {
        val p = gr.players.firstOrNull { it.id == peerId } ?: return null
        val priv = linkedMapOf<String, Any?>(
            "kind" to "private",
            "gameId" to gr.gameId,
            "roomId" to gr.roomId,
            "playerId" to p.id
        )
        when (gr.gameId) {
            "impostor" -> {
                priv["role"] = p.role
                priv["killCooldown"] = p.killCooldown
                priv["canEmergency"] = !p.emergencyUsed && p.room == "Lounge" && p.alive
                priv["tasks"] = p.tasks.map { it.toMap() }
                val fellowImps = if (p.role == "impostor") {
                    gr.players.filter { it.role == "impostor" && it.id != p.id }
                } else emptyList()
                priv["fellowImpostors"] = fellowImps.map { it.name }
                priv["fellowImpostorIds"] = fellowImps.map { it.id }
            }
            "sketch" -> {
                val isDrawer = (p.id == gr.drawerId)
                val guessed = (p.id in gr.guessedIds)
                priv["role"] = if (isDrawer) "drawer" else "guesser"
                priv["guessedCorrect"] = guessed
                priv["secretWord"] = if (isDrawer || guessed) gr.secretWord else null
            }
            "telephone" -> {
                val pIdx = gr.players.indexOfFirst { it.id == p.id }
                val bIdx = bookIndexForPlayer(gr, pIdx, gr.phoneStepIdx)
                val book = gr.phoneBooks.getOrNull(bIdx)
                if (book != null) {
                    val prev = book.steps.lastOrNull()
                    priv["spectator"] = false
                    priv["submitted"] = p.id in gr.phoneSubmittedIds
                    priv["promptText"] = if (prev?.type == "prompt" || prev?.type == "guess") prev.text else null
                    priv["promptStrokes"] = if (prev?.type == "draw") prev.strokes else null
                } else {
                    priv["spectator"] = true
                    priv["submitted"] = true
                    priv["promptText"] = null
                    priv["promptStrokes"] = null
                }
            }
            "spygrid" -> {
                priv["team"] = p.team
                priv["role"] = p.role
                priv["keycard"] = if (p.role == "spymaster" && gr.spyColors.size >= 25) gr.spyColors.toList() else null
            }
            "bombword" -> {
                priv["lives"] = p.lives
                priv["isHolder"] = (p.id == gr.bombHolderId)
            }
            "bluff" -> {
                val myPrompts = gr.bluffMatchups.filter { it.playerAId == p.id || it.playerBId == p.id }.map { m ->
                    val ans = if (m.playerAId == p.id) m.answerA else m.answerB
                    linkedMapOf(
                        "matchupIdx" to m.idx,
                        "prompt" to m.prompt,
                        "submitted" to ans.isNotEmpty(),
                        "answer" to ans
                    )
                }
                priv["myPrompts"] = myPrompts
            }
            "mafia" -> {
                priv["role"] = p.role
                priv["acted"] = p.id in gr.nightActedIds
                priv["fellowMafia"] = if (p.role == "Mafia") {
                    gr.players.filter { it.role == "Mafia" && it.id != p.id }.map { it.name }
                } else emptyList<String>()
                priv["inspectResult"] = if (p.role == "Detective") gr.detectiveInspectText else ""
            }
        }
        return priv
    }

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val dp = IntArray(n + 1) { it }
        for (i in 1..m) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..n) {
                val cur = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) prev else 1 + minOf(prev, dp[j], dp[j - 1])
                prev = cur
            }
        }
        return dp[n]
    }
}
