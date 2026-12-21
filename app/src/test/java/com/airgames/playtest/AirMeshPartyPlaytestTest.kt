// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.playtest

import com.airgames.airmesh.AirJson
import com.airgames.airmesh.ChunkTracker
import com.airgames.airmesh.HttpServer
import com.airgames.airmesh.WsServer
import com.airgames.games.partyweb.PartyRoomEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * End-to-end automated self-playtest over real localhost HttpServer + WsServer + PartyRoomEngine
 * playing complete rounds (HTTP discovery, WS room lifecycle, private role secrecy, gameplay,
 * win/gameover, and restart) across all 7 AirMesh browser cartridges.
 */
class AirMeshPartyPlaytestTest {

    private lateinit var tracker: ChunkTracker
    private lateinit var engine: PartyRoomEngine
    private lateinit var wsServer: WsServer
    private lateinit var httpServer: HttpServer
    private lateinit var assetsRoot: File
    private val uncaughtErrors = CopyOnWriteArrayList<Throwable>()

    @Before
    fun setUp() {
        assetsRoot = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/assets from ${File(".").absolutePath}")

        tracker = ChunkTracker()
        for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
            val gameDir = File(assetsRoot, "airmesh/games/$gameId")
            val files = linkedMapOf<String, ByteArray>()
            gameDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach { f ->
                files[f.name] = f.readBytes()
            }
            assertTrue("Cartridge $gameId must have asset files", files.isNotEmpty())
            tracker.registerFiles(
                id = gameId,
                name = gameId.replaceFirstChar { it.uppercase() },
                version = "4.2.0",
                entry = "index.html",
                files = files
            )
        }

        engine = PartyRoomEngine()
        wsServer = WsServer(port = 0, chunkTracker = tracker).apply {
            for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
                registerGameHost(gameId, engine)
            }
            start()
        }
        httpServer = HttpServer(
            port = 0,
            chunkTracker = tracker,
            wsServer = wsServer,
            assetLoader = { rel ->
                val f = File(assetsRoot, rel)
                if (f.isFile) f.readBytes() else null
            },
            infoProvider = {
                HttpServer.InfoSnapshot(
                    hostName = "PlaytestHost",
                    version = "4.2.0",
                    ips = listOf("127.0.0.1"),
                    wsPort = wsServer.boundPort,
                    httpPort = 0
                )
            }
        ).apply { start() }
    }

    @After
    fun tearDown() {
        engine.shutdown()
        httpServer.stop()
        wsServer.stop()
        assertEquals(0, wsServer.connectedPeerCount())
        assertTrue("Unexpected background exceptions: $uncaughtErrors", uncaughtErrors.isEmpty())
    }

    @Test
    fun httpPortalServesAll7CartridgesAndRoomCreation() {
        val gamesResp = httpRequest("GET", "/api/games")
        assertEquals(200, gamesResp.status)
        val gamesJson = gamesResp.bodyString()
        for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
            assertTrue("Missing $gameId in /api/games", gamesJson.contains("\"$gameId\""))
            val html = httpRequest("GET", "/games/$gameId/index.html")
            assertEquals("Expected 200 for /games/$gameId/index.html", 200, html.status)
            assertTrue(html.bodyString().contains("<!DOCTYPE html>", ignoreCase = true) || html.bodyString().contains("<html", ignoreCase = true))
            val js = httpRequest("GET", "/games/$gameId/game.js")
            assertEquals("Expected 200 for /games/$gameId/game.js", 200, js.status)
            assertTrue(js.body.isNotEmpty())
        }

        val postRoom = httpRequest("POST", "/api/rooms", """{"gameId":"impostor","title":"HTTP Check","maxPlayers":6}""")
        assertEquals(201, postRoom.status)
        val listRooms = httpRequest("GET", "/api/rooms")
        assertEquals(200, listRooms.status)
        assertTrue(listRooms.bodyString().contains("HTTP Check"))
    }

    @Test
    fun playtestImpostorEndToEndWithBotFillTasksMeetingEjectionAndRestart() {
        // 1. Verify solo room auto-fills AI bots to >= 4
        val solo = connectClient("solo1", "SoloPilot")
        try {
            val soloRoomId = solo.createRoom("impostor", "Solo Imp", 6)
            solo.startRoom(soloRoomId)
            val st = solo.awaitState { it["phase"] == "playing" }
            @Suppress("UNCHECKED_CAST")
            val players = st["players"] as List<Map<String, Any?>>
            assertTrue("Solo impostor must auto-fill >= 4 players", players.size >= 4)
            assertTrue(players.any { it["isBot"] == true })
        } finally {
            solo.close()
        }

        // 2. Full 4-peer human playtest over localhost WS
        val clients = (1..4).map { connectClient("imp$it", "Crew$it") }
        try {
            val roomId = clients[0].createRoom("impostor", "Flight 404", 6)
            for (i in 1..3) clients[i].joinRoom(roomId)
            clients[0].startRoom(roomId)

            for (c in clients) {
                c.awaitState { it["phase"] == "playing" }
                c.awaitPrivate { it["role"] != null }
            }

            val impClient = clients.first { it.lastPrivate!!["role"] == "impostor" }
            val crewClients = clients.filter { it.lastPrivate!!["role"] == "crewmate" }
            assertEquals(3, crewClients.size)

            // Crewmate moves and completes a task
            val firstTask = (crewClients[0].lastPrivate!!["tasks"] as List<*>)[0] as Map<*, *>
            val taskRoom = firstTask["room"] as String
            val taskId = firstTask["id"] as String
            moveCrewmate(crewClients[0], roomId, taskRoom)
            crewClients[0].sendAction(roomId, mapOf("action" to "complete_task", "taskId" to taskId))
            val afterTask = crewClients[0].awaitState { ((it["taskProgress"] as? Number)?.toInt() ?: 0) > 0 }
            assertTrue(((afterTask["taskProgress"] as Number).toInt()) > 0)

            // Crewmate in Lounge calls emergency meeting and everyone votes out Impostor
            val caller = crewClients[1]
            caller.sendAction(roomId, mapOf("action" to "emergency"))
            for (c in clients) c.awaitState { it["phase"] == "meeting" }
            for (c in clients) c.sendAction(roomId, mapOf("action" to "vote", "targetId" to impClient.peerId))

            val eject = clients[0].awaitState { it["phase"] == "eject" }
            assertEquals(impClient.peerId, eject["ejectedId"])
            assertEquals(true, eject["ejectedWasImpostor"])

            val over = clients[0].awaitState(7000L) { it["phase"] == "gameover" }
            assertEquals("crewmates", over["winner"])

            // Restart cleanly
            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            val restarted = clients[0].awaitState { it["phase"] == "playing" && it["winner"] == null }
            assertEquals(0, (restarted["taskProgress"] as Number).toInt())
        } finally {
            clients.forEach { it.close() }
        }
    }

    @Test
    fun playtestSketchEndToEndFullMatchAndRestart() {
        val clients = (1..2).map { connectClient("sk$it", "Artist$it") }
        try {
            val roomId = clients[0].createRoom("sketch", "Sketch Loft", 4)
            clients[1].joinRoom(roomId)
            clients[0].startRoom(roomId)

            val s1 = clients[0].awaitState { it["phase"] == "drawing" && (it["round"] as Number).toInt() == 1 }
            val totalRounds = (s1["totalRounds"] as Number).toInt()

            for (round in 1..totalRounds) {
                val st = clients[0].awaitState(7000L) {
                    it["phase"] == "drawing" && (it["round"] as Number).toInt() == round
                }
                val drawerId = st["drawerId"] as String
                val drawer = clients.first { it.peerId == drawerId }
                val guesser = clients.first { it.peerId != drawerId }

                val dPriv = drawer.awaitPrivate { it["secretWord"] != null }
                val secretWord = dPriv["secretWord"] as String
                val gPriv = guesser.awaitPrivate { it["role"] == "guesser" }
                assertNull(gPriv["secretWord"])
                assertTrue((st["maskedWord"] as String).contains("_"))

                // Stream stroke & clear on round 1
                if (round == 1) {
                    val stroke = mapOf("color" to "#00F5D4", "size" to 5, "points" to listOf(mapOf("x" to 0.3, "y" to 0.4)))
                    drawer.sendAction(roomId, mapOf("action" to "stroke", "stroke" to stroke))
                    guesser.awaitPayload { it["kind"] == "stroke" }
                    drawer.sendAction(roomId, mapOf("action" to "clear"))
                    guesser.awaitPayload { it["kind"] == "clear" }
                }

                guesser.sendAction(roomId, mapOf("action" to "guess", "text" to secretWord))
                val rEnd = guesser.awaitState { it["phase"] == "round_end" && (it["round"] as Number).toInt() == round }
                assertEquals(secretWord, rEnd["revealedWord"])
                clients.forEach { it.clearRecordedStates() }
            }

            val over = clients[0].awaitState(7000L) { it["phase"] == "gameover" }
            assertNotNull(over["winner"])

            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            val restarted = clients[0].awaitState { it["phase"] == "drawing" && (it["round"] as Number).toInt() == 1 }
            assertNull(restarted["winner"])
        } finally {
            clients.forEach { it.close() }
        }
    }

    @Test
    fun playtestTelephoneEndToEndAndRestart() {
        val clients = (1..3).map { connectClient("tel$it", "Doodler$it") }
        try {
            val roomId = clients[0].createRoom("telephone", "Phone Booth", 6)
            clients[1].joinRoom(roomId)
            clients[2].joinRoom(roomId)
            clients[0].startRoom(roomId)

            for (c in clients) c.awaitState { it["phase"] == "write_prompt" }
            for (c in clients) c.sendAction(roomId, mapOf("action" to "submit_prompt", "text" to "Cat on jet ${c.peerId}"))

            for (c in clients) {
                c.awaitState { it["phase"] == "draw" }
                val priv = c.awaitPrivate { it["promptText"] != null }
                assertNotNull(priv["promptText"])
                c.sendAction(
                    roomId,
                    mapOf("action" to "submit_drawing", "strokes" to listOf(mapOf("color" to "#FFF", "size" to 4, "points" to listOf(mapOf("x" to 0.2, "y" to 0.2)))))
                )
            }

            for (c in clients) {
                c.awaitState { it["phase"] == "guess" }
                val priv = c.awaitPrivate { it["promptStrokes"] != null }
                assertNotNull(priv["promptStrokes"])
                c.sendAction(roomId, mapOf("action" to "submit_guess", "text" to "Rocket cat ${c.peerId}"))
            }

            clients[0].awaitState { it["phase"] == "reveal" }
            repeat(15) {
                if (clients[0].lastState?.get("phase") == "gameover") return@repeat
                clients[0].sendAction(roomId, mapOf("action" to "reveal_next"))
                Thread.sleep(30L)
            }
            val over = clients[0].awaitState { it["phase"] == "gameover" }
            assertEquals("Everyone", over["winner"])

            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            clients[0].awaitState { it["phase"] == "write_prompt" && it["winner"] == null }
        } finally {
            clients.forEach { it.close() }
        }
    }

    @Test
    fun playtestSpyGridEndToEndWithPickRoleEndTurnAndWin() {
        val clients = (1..4).map { connectClient("sg$it", "Agent$it") }
        try {
            val roomId = clients[0].createRoom("spygrid", "Cipher Room", 8)
            for (i in 1..3) clients[i].joinRoom(roomId)
            clients[0].startRoom(roomId)

            val s0 = clients[0].awaitState { it["phase"] == "playing" }
            val activeTeam = s0["activeTeam"] as String
            val otherTeam = if (activeTeam == "red") "blue" else "red"

            // Exercise pick_role explicitly
            clients[0].sendAction(roomId, mapOf("action" to "pick_role", "team" to activeTeam, "role" to "spymaster"))
            clients[1].sendAction(roomId, mapOf("action" to "pick_role", "team" to activeTeam, "role" to "operative"))
            clients[2].sendAction(roomId, mapOf("action" to "pick_role", "team" to otherTeam, "role" to "spymaster"))
            clients[3].sendAction(roomId, mapOf("action" to "pick_role", "team" to otherTeam, "role" to "operative"))

            val spyPriv = clients[0].awaitPrivate { it["role"] == "spymaster" && it["keycard"] != null }
            @Suppress("UNCHECKED_CAST")
            val keycard = spyPriv["keycard"] as List<String>
            val opPriv = clients[1].awaitPrivate { it["role"] == "operative" }
            assertNull(opPriv["keycard"])

            // Give clue, reveal 1 team card, then end_turn -> swaps activeTeam
            clients[0].sendAction(roomId, mapOf("action" to "give_clue", "word" to "ORBIT", "count" to 2))
            clients[1].awaitState { it["subPhase"] == "guess" }
            val teamIdx = keycard.indexOfFirst { it == activeTeam }
            clients[1].sendAction(roomId, mapOf("action" to "reveal_card", "index" to teamIdx))
            clients[1].awaitState {
                @Suppress("UNCHECKED_CAST")
                val pls = it["players"] as List<Map<String, Any?>>
                (pls.first { p -> p["id"] == "sg2" }["score"] as Number).toInt() >= 100
            }
            clients[1].sendAction(roomId, mapOf("action" to "end_turn"))
            clients[2].awaitState { it["activeTeam"] == otherTeam && it["subPhase"] == "clue" }

            // Other team gives clue and hits Assassin -> activeTeam wins!
            clients[2].sendAction(roomId, mapOf("action" to "give_clue", "word" to "SIGNAL", "count" to 1))
            clients[3].awaitState { it["subPhase"] == "guess" }
            val assassinIdx = keycard.indexOf("assassin")
            clients[3].sendAction(roomId, mapOf("action" to "reveal_card", "index" to assassinIdx))

            val over = clients[0].awaitState { it["phase"] == "gameover" }
            assertEquals(activeTeam, over["winner"])

            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            val restarted = clients[0].awaitState { it["phase"] == "playing" && it["winner"] == null }
            assertEquals("clue", restarted["subPhase"])
        } finally {
            clients.forEach { it.close() }
        }
    }

    @Test
    fun playtestBombWordEndToEndAndRestart() {
        val clients = (1..2).map { connectClient("bw$it", "Timer$it") }
        try {
            val roomId = clients[0].createRoom("bombword", "Fuse Box", 6)
            clients[1].joinRoom(roomId)
            clients[0].startRoom(roomId)
            clients[0].sendAction(roomId, mapOf("action" to "set_difficulty", "difficulty" to 3))

            val start = clients[0].awaitState { it["phase"] == "playing" }
            val holder1Id = start["bombHolderId"] as String
            val holder1 = clients.first { it.peerId == holder1Id }
            val holder2 = clients.first { it.peerId != holder1Id }

            // Typing indicator + invalid rejection
            holder1.sendAction(roomId, mapOf("action" to "typing", "text" to "tr"))
            holder2.awaitState { it["liveDraft"] == "tr" }
            holder1.sendAction(roomId, mapOf("action" to "submit_word", "word" to "x"))
            holder1.awaitPayload { it["kind"] == "toast" }

            // Holder1 always defuses; holder2 loses all 3 lives
            val used = HashSet<String>()
            var lastRoundHandled = -1
            val deadline = System.currentTimeMillis() + 35_000L
            while (System.currentTimeMillis() < deadline) {
                val st = clients[0].lastState
                if (st != null && st["phase"] == "gameover") break
                if (st != null && st["bombHolderId"] == holder1.peerId) {
                    val rnd = (st["round"] as Number).toInt()
                    if (rnd != lastRoundHandled) {
                        lastRoundHandled = rnd
                        val syl = st["syllable"] as String
                        val w = findWordForSyllable(syl, used)
                        used.add(w)
                        holder1.sendAction(roomId, mapOf("action" to "submit_word", "word" to w))
                    }
                }
                Thread.sleep(100L)
            }
            val over = clients[0].awaitState { it["phase"] == "gameover" }
            assertEquals(holder1.name, over["winner"])

            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            val restarted = clients[0].awaitState { it["phase"] == "playing" && it["winner"] == null }
            assertEquals(0, (restarted["usedCount"] as Number).toInt())
        } finally {
            clients.forEach { it.close() }
        }
    }

    @Test
    fun playtestBluffEndToEndAll3RoundsAndRestart() {
        val clients = (1..4).map { connectClient("bl$it", "Comic$it") }
        try {
            val roomId = clients[0].createRoom("bluff", "Comedy Cabin", 8)
            for (i in 1..3) clients[i].joinRoom(roomId)
            clients[0].startRoom(roomId)

            for (round in 1..3) {
                for (c in clients) {
                    c.awaitState(7000L) { it["phase"] == "answering" && (it["round"] as Number).toInt() == round }
                    val priv = c.awaitPrivate(7000L) {
                        val list = it["myPrompts"] as? List<*>
                        list != null && list.isNotEmpty()
                    }
                    @Suppress("UNCHECKED_CAST")
                    val prompts = priv["myPrompts"] as List<Map<String, Any?>>
                    for (pr in prompts) {
                        val idx = (pr["matchupIdx"] as Number).toInt()
                        c.sendAction(roomId, mapOf("action" to "submit_answer", "matchupIdx" to idx, "text" to "Jetlag joke ${c.peerId} r$round"))
                    }
                }

                // 4 players -> 2 matchups per round
                for (mIdx in 0..1) {
                    val vState = clients[0].awaitState(7000L) {
                        it["phase"] == "voting" &&
                            (it["round"] as Number).toInt() == round &&
                            (it["activeMatchupIdx"] as Number).toInt() == mIdx
                    }
                    @Suppress("UNCHECKED_CAST")
                    val matchup = vState["currentMatchup"] as Map<String, Any?>
                    val pA = matchup["playerAId"] as String
                    val pB = matchup["playerBId"] as String
                    val voters = clients.filter { it.peerId != pA && it.peerId != pB }
                    for (v in voters) {
                        v.sendAction(roomId, mapOf("action" to "vote", "choice" to "A"))
                    }
                    clients[0].awaitState { it["phase"] == "matchup_result" && (it["activeMatchupIdx"] as Number).toInt() == mIdx }
                }
                clients.forEach { it.clearRecordedStates() }
            }

            val over = clients[0].awaitState(7000L) { it["phase"] == "gameover" }
            assertNotNull(over["winner"])

            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            clients[0].awaitState { it["phase"] == "answering" && (it["round"] as Number).toInt() == 1 && it["winner"] == null }
        } finally {
            clients.forEach { it.close() }
        }
    }

    @Test
    fun playtestMafiaEndToEndNightDawnDayChatVoteAndRestart() {
        val clients = (1..4).map { connectClient("mf$it", "Town$it") }
        try {
            val roomId = clients[0].createRoom("mafia", "Nightfall", 10)
            for (i in 1..3) clients[i].joinRoom(roomId)
            clients[0].startRoom(roomId)

            for (c in clients) {
                c.awaitState { it["phase"] == "night" }
                c.awaitPrivate { it["role"] != null }
            }

            val mafia = clients.first { it.lastPrivate!!["role"] == "Mafia" }
            val doctor = clients.first { it.lastPrivate!!["role"] == "Doctor" }
            val detective = clients.first { it.lastPrivate!!["role"] == "Detective" }
            val villager = clients.first { it.lastPrivate!!["role"] == "Villager" }

            mafia.sendAction(roomId, mapOf("action" to "night_action", "targetId" to villager.peerId))
            doctor.sendAction(roomId, mapOf("action" to "night_action", "targetId" to villager.peerId))
            detective.sendAction(roomId, mapOf("action" to "night_action", "targetId" to mafia.peerId))

            val inspect = detective.awaitPrivate { (it["inspectResult"] as? String)?.contains("MAFIA!") == true }
            assertTrue((inspect["inspectResult"] as String).contains("MAFIA!"))

            val dawn = clients[0].awaitState { it["phase"] == "dawn" }
            assertTrue((dawn["dawnSummary"] as String).contains("saved", ignoreCase = true))

            // Wait for dawn -> day, send day chat, and vote out Mafia
            clients[0].awaitState(7000L) { it["phase"] == "day" }
            detective.sendAction(roomId, mapOf("action" to "chat", "text" to "I inspected ${mafia.name}!"))
            villager.awaitPayload { it["kind"] == "chat" && (it["message"] as? Map<*, *>)?.get("text")?.toString()?.contains("inspected") == true }

            for (c in clients) {
                c.sendAction(roomId, mapOf("action" to "vote", "targetId" to mafia.peerId))
            }
            val over = clients[0].awaitState { it["phase"] == "gameover" }
            assertEquals("Town", over["winner"])

            clients[0].clearRecordedStates()
            clients[0].sendAction(roomId, mapOf("action" to "restart"))
            clients[0].awaitState { it["phase"] == "night" && it["winner"] == null }
        } finally {
            clients.forEach { it.close() }
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private fun connectClient(peerId: String, name: String): PlaytestWsClient {
        val c = PlaytestWsClient("127.0.0.1", wsServer.boundPort, peerId, name) { err ->
            uncaughtErrors.add(err)
        }
        c.hello()
        return c
    }

    private fun moveCrewmate(client: PlaytestWsClient, roomId: String, dest: String) {
        val adj = mapOf(
            "Cockpit" to listOf("Lounge", "Medbay"),
            "Lounge" to listOf("Cockpit", "Medbay", "Cargo"),
            "Medbay" to listOf("Cockpit", "Lounge", "Engines"),
            "Cargo" to listOf("Lounge", "Engines"),
            "Engines" to listOf("Medbay", "Cargo")
        )
        @Suppress("UNCHECKED_CAST")
        val cur = ((client.lastState!!["players"] as List<Map<String, Any?>>)
            .first { it["id"] == client.peerId }["room"] as String)
        if (cur == dest) return
        if (dest in (adj[cur] ?: emptyList())) {
            client.sendAction(roomId, mapOf("action" to "move", "room" to dest))
            client.awaitState { st ->
                @Suppress("UNCHECKED_CAST")
                val pls = st["players"] as List<Map<String, Any?>>
                pls.first { it["id"] == client.peerId }["room"] == dest
            }
            return
        }
        val mid = adj[cur]!!.first { dest in (adj[it] ?: emptyList()) }
        client.sendAction(roomId, mapOf("action" to "move", "room" to mid))
        client.sendAction(roomId, mapOf("action" to "move", "room" to dest))
        client.awaitState { st ->
            @Suppress("UNCHECKED_CAST")
            val pls = st["players"] as List<Map<String, Any?>>
            pls.first { it["id"] == client.peerId }["room"] == dest
        }
    }

    private fun findWordForSyllable(syllable: String, exclude: Set<String>): String {
        val words = listOf(
            "train", "travel", "treasure", "trumpet", "truck", "trophy",
            "string", "thing", "spring", "bring", "king", "ring",
            "star", "storm", "strong", "forest", "chest", "street",
            "alarm", "airport", "guitar", "shark", "garden", "agent",
            "open", "green", "present", "pencil", "chair", "beach",
            "branch", "church", "coach", "anchor", "orange", "before",
            "horror", "planet", "candle", "blanket", "banana", "silver",
            "water", "winter", "desert", "tiger", "hammer", "dragon",
            "lemon", "onion", "balloon", "cotton", "ribbon", "metal",
            "animal", "signal", "canal", "portal", "table", "apple",
            "castle", "bubble", "puzzle", "boat", "watch", "skate",
            "potato", "pirate", "prince", "island", "cabin", "sister",
            "letter", "butter", "april", "protect", "program", "prize",
            "temple", "purple", "simple", "plant", "grape", "grass",
            "great", "ground", "agree", "angry", "grade", "bright",
            "bread", "bridge", "brush", "brown", "shadow", "shield",
            "shell", "shine", "think", "earth", "thunder", "north",
            "south", "truth", "camel", "camera", "cactus", "color",
            "coffee", "concert", "compass", "second", "scout", "design",
            "under", "hidden", "border", "model", "extra", "exact",
            "exist", "export", "expect", "extend", "uncle", "jungle",
            "tunnel", "sunset", "cloud", "sound", "around", "house",
            "mouse", "dream", "ocean", "moon", "spoon", "broom",
            "school", "smooth", "bell", "yellow", "pillow", "dollar",
            "follow", "class", "glass", "lesson", "dress", "black",
            "clock", "backpack", "rocket", "bucket", "jacket", "giant",
            "mountain", "camp", "stamp", "jump", "lamp", "sport",
            "heart", "turtle", "attack", "crack", "track", "center",
            "moment", "silent", "parent", "action", "lion", "station",
            "motion", "nation", "west", "best", "harvest", "grand",
            "sandal", "handle", "stand", "forget", "effort", "uniform",
            "format", "promise", "project", "provide", "proper", "connect",
            "control", "bacon", "balcony", "stream", "strike", "astronaut",
            "traffic", "trade", "trap", "above", "glove", "cover",
            "over", "dove", "stove", "night", "flight", "light",
            "right", "sight", "found", "pound", "round"
        )
        val lower = syllable.lowercase()
        return words.firstOrNull { it.contains(lower) && it !in exclude }
            ?: error("No playtest word for syllable $syllable")
    }

    private data class HttpResp(val status: Int, val body: ByteArray) {
        fun bodyString(): String = String(body, Charsets.UTF_8)
    }

    private fun httpRequest(method: String, path: String, body: String? = null): HttpResp {
        val bodyBytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        Socket("127.0.0.1", httpServer.boundPort).use { sock ->
            sock.soTimeout = 5000
            val out = sock.getOutputStream()
            val hdr = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${httpServer.boundPort}\r\n")
                append("Connection: close\r\n")
                if (body != null) {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                append("\r\n")
            }
            out.write(hdr.toByteArray(Charsets.US_ASCII))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()

            val inp = sock.getInputStream()
            val rawHdr = readUntilHeaderEnd(inp)
            val lines = String(rawHdr, Charsets.ISO_8859_1).split("\r\n")
            val status = lines[0].split(" ")[1].toInt()
            var len = 0
            for (i in 1 until lines.size) {
                val l = lines[i]
                if (l.startsWith("Content-Length:", ignoreCase = true)) {
                    len = l.substringAfter(':').trim().toInt()
                }
            }
            val respBody = ByteArray(len)
            var off = 0
            while (off < len) {
                val r = inp.read(respBody, off, len - off)
                if (r < 0) break
                off += r
            }
            return HttpResp(status, respBody)
        }
    }

    private fun readUntilHeaderEnd(inp: InputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = inp.read()
            if (b < 0) return baos.toByteArray()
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

    private class PlaytestWsClient(
        host: String,
        port: Int,
        val peerId: String,
        val name: String,
        private val onError: (Throwable) -> Unit
    ) : AutoCloseable {
        private val socket = Socket(host, port).apply { soTimeout = 10_000 }
        private val input = BufferedInputStream(socket.getInputStream())
        private val out: OutputStream = socket.getOutputStream()
        private val closed = AtomicBoolean(false)

        val messages = CopyOnWriteArrayList<Map<String, Any?>>()
        val payloads = CopyOnWriteArrayList<Map<String, Any?>>()
        @Volatile var lastState: Map<String, Any?>? = null
        @Volatile var lastPrivate: Map<String, Any?>? = null

        init {
            val req = "GET /ws HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Upgrade: WebSocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()
            val hdr = String(readHeaderBlock(), Charsets.ISO_8859_1)
            assertTrue("Expected 101 WS upgrade, got $hdr", hdr.startsWith("HTTP/1.1 101"))
            socket.soTimeout = 0

            thread(name = "playtest-ws-$peerId", isDaemon = true) {
                try {
                    while (!closed.get()) {
                        val b0 = input.read()
                        if (b0 < 0) break
                        val b1 = input.read()
                        if (b1 < 0) break
                        val op = b0 and 0x0F
                        var len = b1 and 0x7F
                        if (len == 126) {
                            len = (readExactByte() shl 8) or readExactByte()
                        } else if (len == 127) {
                            var l = 0L
                            repeat(8) { l = (l shl 8) or readExactByte().toLong() }
                            len = l.toInt()
                        }
                        val buf = ByteArray(len)
                        var off = 0
                        while (off < len) {
                            val r = input.read(buf, off, len - off)
                            if (r < 0) return@thread
                            off += r
                        }
                        if (op == 0x8) break
                        if (op == 0x1) {
                            val obj = AirJson.parseObject(String(buf, Charsets.UTF_8))
                            messages.add(obj)
                            if (obj["type"] == "game_msg") {
                                @Suppress("UNCHECKED_CAST")
                                val pl = obj["payload"] as? Map<String, Any?>
                                if (pl != null) {
                                    payloads.add(pl)
                                    when (pl["kind"]) {
                                        "state" -> lastState = pl
                                        "private" -> lastPrivate = pl
                                    }
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    if (!closed.get()) onError(t)
                }
            }
        }

        fun hello() {
            sendJson(linkedMapOf("type" to "hello", "peerId" to peerId, "name" to name))
            awaitMessage { it["type"] == "welcome" && it["peerId"] == peerId }
        }

        fun createRoom(gameId: String, title: String, maxPlayers: Int): String {
            sendJson(linkedMapOf("type" to "room_create", "gameId" to gameId, "title" to title, "maxPlayers" to maxPlayers))
            val rs = awaitMessage {
                it["type"] == "room_state" && (it["room"] as? Map<*, *>)?.get("gameId") == gameId
            }
            return ((rs["room"] as Map<*, *>)["roomId"] as String)
        }

        fun joinRoom(roomId: String) {
            sendJson(linkedMapOf("type" to "room_join", "roomId" to roomId, "name" to name))
            awaitMessage { msg ->
                if (msg["type"] != "room_state") return@awaitMessage false
                val r = msg["room"] as? Map<*, *> ?: return@awaitMessage false
                val pls = r["players"] as? List<*> ?: return@awaitMessage false
                r["roomId"] == roomId && pls.any { (it as? Map<*, *>)?.get("peerId") == peerId }
            }
        }

        fun startRoom(roomId: String) {
            sendJson(linkedMapOf("type" to "room_start", "roomId" to roomId))
        }

        fun clearRecordedStates() {
            payloads.clear()
            lastState = null
            lastPrivate = null
        }

        fun sendAction(roomId: String, payload: Map<String, Any?>) {
            sendJson(linkedMapOf("type" to "game_msg", "roomId" to roomId, "payload" to payload))
        }

        fun awaitMessage(timeoutMs: Long = 4000L, predicate: (Map<String, Any?>) -> Boolean): Map<String, Any?> {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val found = messages.lastOrNull(predicate)
                if (found != null) return found
                Thread.sleep(25L)
            }
            throw AssertionError("[$peerId] Timed out waiting for WS message")
        }

        fun awaitPayload(timeoutMs: Long = 4000L, predicate: (Map<String, Any?>) -> Boolean): Map<String, Any?> {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val found = payloads.lastOrNull(predicate)
                if (found != null) return found
                Thread.sleep(25L)
            }
            throw AssertionError("[$peerId] Timed out waiting for game_msg payload")
        }

        fun awaitState(timeoutMs: Long = 4000L, predicate: (Map<String, Any?>) -> Boolean): Map<String, Any?> {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val st = lastState
                if (st != null && predicate(st)) return st
                val anyMatch = payloads.lastOrNull { it["kind"] == "state" && predicate(it) }
                if (anyMatch != null) return anyMatch
                Thread.sleep(25L)
            }
            throw AssertionError("[$peerId] Timed out waiting for state; lastState=$lastState")
        }

        fun awaitPrivate(timeoutMs: Long = 4000L, predicate: (Map<String, Any?>) -> Boolean): Map<String, Any?> {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val pr = lastPrivate
                if (pr != null && predicate(pr)) return pr
                val anyMatch = payloads.lastOrNull { it["kind"] == "private" && predicate(it) }
                if (anyMatch != null) return anyMatch
                Thread.sleep(25L)
            }
            throw AssertionError("[$peerId] Timed out waiting for private; lastPrivate=$lastPrivate")
        }

        @Synchronized
        private fun sendJson(obj: Map<String, Any?>) {
            val payload = AirJson.stringify(obj).toByteArray(Charsets.UTF_8)
            out.write(0x81)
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
                    for (s in 56 downTo 0 step 8) out.write(((l ushr s) and 0xFF).toInt())
                }
            }
            val mask = byteArrayOf(0x31, 0x41, 0x59, 0x26)
            out.write(mask)
            val masked = ByteArray(len) { i -> (payload[i].toInt() xor (mask[i and 3].toInt() and 0xFF)).toByte() }
            if (masked.isNotEmpty()) out.write(masked)
            out.flush()
        }

        private fun readExactByte(): Int {
            val b = input.read()
            if (b < 0) throw IllegalStateException("Unexpected EOF")
            return b
        }

        private fun readHeaderBlock(): ByteArray {
            val baos = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = readExactByte()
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
            if (closed.compareAndSet(false, true)) {
                try { socket.close() } catch (_: Exception) {}
            }
        }
    }
}
