// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.games.partyweb

import com.airgames.airmesh.AirJson
import com.airgames.airmesh.ChunkTracker
import com.airgames.airmesh.WsServer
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
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class PartyRoomEngineTest {

    private lateinit var engine: PartyRoomEngine

    @Before
    fun setUp() {
        engine = PartyRoomEngine()
    }

    @After
    fun tearDown() {
        engine.shutdown()
    }

    // =========================================================================
    // 1. Impostor Air
    // =========================================================================

    @Test
    fun impostorAutoFillsBotsKeepsRolesSecretHandlesMeetingEjectionAndTaskWin() {
        // Part A: 1 human auto-fills bots to >= 4
        val soloEmitter = RecordingEmitter()
        val soloRoom = makeRoom("r_imp_solo", "impostor", listOf("h1" to "Solo"))
        engine.onRoomCreated(soloRoom, soloEmitter)
        engine.onRoomStarted(soloRoom, soloEmitter)

        val soloState = soloEmitter.lastState()!!
        @Suppress("UNCHECKED_CAST")
        val soloPlayers = soloState["players"] as List<Map<String, Any?>>
        assertTrue("Expected bot auto-fill >= 4 players, got ${soloPlayers.size}", soloPlayers.size >= 4)
        assertTrue(soloPlayers.any { it["isBot"] == true })

        // Part B: 4-human match -> private role secrecy, emergency meeting vote ejection, task completion win
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3", "p4")
        val room = makeRoom("r_imp_4", "impostor", ids.map { it to "Player-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        val startState = emitter.lastState()!!
        assertEquals("playing", startState["phase"])
        @Suppress("UNCHECKED_CAST")
        val publicPlayers = startState["players"] as List<Map<String, Any?>>
        for (pp in publicPlayers) {
            assertNull("Public state must hide role during active play", pp["role"])
        }

        val privates = ids.associateWith { emitter.lastPrivate(it)!! }
        val impostors = ids.filter { privates[it]?.get("role") == "impostor" }
        val crewmates = ids.filter { privates[it]?.get("role") == "crewmate" }
        assertEquals(1, impostors.size)
        assertEquals(3, crewmates.size)

        val impId = impostors.first()
        for (cid in crewmates) {
            @Suppress("UNCHECKED_CAST")
            val fellow = privates[cid]?.get("fellowImpostors") as List<Any?>
            assertTrue("Crewmates must not receive fellowImpostors", fellow.isEmpty())
        }

        // Crewmate calls emergency meeting from Lounge and all alive players vote out the Impostor
        sendAction(room, emitter, crewmates[0], mapOf("action" to "emergency"))
        assertEquals("meeting", emitter.lastState()!!["phase"])

        for (pid in ids) {
            sendAction(room, emitter, pid, mapOf("action" to "vote", "targetId" to impId))
        }
        val ejectState = emitter.lastState()!!
        assertEquals("eject", ejectState["phase"])
        assertEquals(impId, ejectState["ejectedId"])
        assertEquals(true, ejectState["ejectedWasImpostor"])

        // Wait for eject timer (4s) to transition to gameover -> crewmates win
        val finalState = awaitState(emitter, 6000L) { it["phase"] == "gameover" }
        assertEquals("crewmates", finalState["winner"])

        // Part C: Task completion win condition in a fresh 4-human match
        val taskEmitter = RecordingEmitter()
        val taskRoom = makeRoom("r_imp_tasks", "impostor", ids.map { it to "Crew-$it" })
        engine.onRoomCreated(taskRoom, taskEmitter)
        engine.onRoomStarted(taskRoom, taskEmitter)

        val taskPrivates = ids.associateWith { taskEmitter.lastPrivate(it)!! }
        val crewForTasks = ids.filter { taskPrivates[it]?.get("role") == "crewmate" }
        for (cid in crewForTasks) {
            if (taskEmitter.lastState()?.get("phase") == "gameover") break
            @Suppress("UNCHECKED_CAST")
            val tasks = taskPrivates[cid]?.get("tasks") as List<Map<String, Any?>>
            for (t in tasks) {
                if (taskEmitter.lastState()?.get("phase") == "gameover") break
                val targetRoom = t["room"] as String
                val taskId = t["id"] as String
                moveImpostorPlayerTo(taskRoom, taskEmitter, cid, targetRoom)
                sendAction(taskRoom, taskEmitter, cid, mapOf("action" to "complete_task", "taskId" to taskId))
            }
        }
        val taskWin = taskEmitter.lastState()!!
        assertEquals("gameover", taskWin["phase"])
        assertEquals("crewmates", taskWin["winner"])
        assertEquals(100, (taskWin["taskProgress"] as Number).toInt())
    }

    // =========================================================================
    // 2. Sketch Rush
    // =========================================================================

    @Test
    fun sketchKeepsWordSecretFromGuessersRelaysStrokesAwardsPointsAndAdvancesRound() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3")
        val room = makeRoom("r_sketch", "sketch", ids.map { it to "Sketcher-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        val state1 = emitter.lastState()!!
        assertEquals("drawing", state1["phase"])
        assertEquals(1, (state1["round"] as Number).toInt())
        val drawerId = state1["drawerId"] as String
        val guessers = ids.filter { it != drawerId }

        val drawerPriv = emitter.lastPrivate(drawerId)!!
        assertEquals("drawer", drawerPriv["role"])
        val secretWord = drawerPriv["secretWord"] as String
        assertTrue(secretWord.isNotBlank())

        for (gid in guessers) {
            val gPriv = emitter.lastPrivate(gid)!!
            assertEquals("guesser", gPriv["role"])
            assertNull("Guesser must not see secretWord before guessing", gPriv["secretWord"])
        }
        val masked = state1["maskedWord"] as String
        assertTrue(masked.contains("_"))
        assertEquals(secretWord.length, (state1["wordLength"] as Number).toInt())

        // Stroke & clear relay
        val stroke = mapOf("color" to "#4F8CFF", "size" to 4, "points" to listOf(mapOf("x" to 0.2, "y" to 0.3)))
        sendAction(room, emitter, drawerId, mapOf("action" to "stroke", "stroke" to stroke))
        assertTrue(emitter.broadcasts.any { it["kind"] == "stroke" })
        sendAction(room, emitter, drawerId, mapOf("action" to "clear"))
        assertTrue(emitter.broadcasts.any { it["kind"] == "clear" && it["gameId"] == "sketch" })

        // Guessers submit exact word -> awards points and ends round 1
        for (gid in guessers) {
            sendAction(room, emitter, gid, mapOf("action" to "guess", "text" to secretWord))
        }
        val roundEnd = emitter.lastState()!!
        assertEquals("round_end", roundEnd["phase"])
        assertEquals(secretWord, roundEnd["revealedWord"])
        @Suppress("UNCHECKED_CAST")
        val playersAfter = roundEnd["players"] as List<Map<String, Any?>>
        for (pl in playersAfter) {
            assertTrue("Expected positive score for ${pl["id"]}", (pl["score"] as Number).toInt() > 0)
        }

        // Wait for round_end (4.5s) to advance to round 2
        val round2 = awaitState(emitter, 6500L) {
            it["phase"] == "drawing" && (it["round"] as Number).toInt() == 2
        }
        assertEquals(2, (round2["round"] as Number).toInt())
    }

    // =========================================================================
    // 3. Broken Phone
    // =========================================================================

    @Test
    fun telephoneTransitionsThroughPromptDrawGuessAndRevealSlideshow() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3")
        val room = makeRoom("r_phone", "telephone", ids.map { it to "Phone-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        assertEquals("write_prompt", emitter.lastState()!!["phase"])
        for (pid in ids) {
            sendAction(room, emitter, pid, mapOf("action" to "submit_prompt", "text" to "Cat flying $pid"))
        }

        val drawState = emitter.lastState()!!
        assertEquals("draw", drawState["phase"])
        for (pid in ids) {
            val priv = emitter.lastPrivate(pid)!!
            assertNotNull("Player $pid should receive previous promptText", priv["promptText"])
            sendAction(
                room,
                emitter,
                pid,
                mapOf(
                    "action" to "submit_drawing",
                    "strokes" to listOf(mapOf("color" to "#FFF", "size" to 3, "points" to listOf(mapOf("x" to 0.1, "y" to 0.1))))
                )
            )
        }

        val guessState = emitter.lastState()!!
        assertEquals("guess", guessState["phase"])
        for (pid in ids) {
            val priv = emitter.lastPrivate(pid)!!
            assertNotNull("Player $pid should receive previous promptStrokes", priv["promptStrokes"])
            sendAction(room, emitter, pid, mapOf("action" to "submit_guess", "text" to "Jetpack cat $pid"))
        }

        val revealState = emitter.lastState()!!
        assertEquals("reveal", revealState["phase"])
        assertEquals(3, (revealState["totalBooks"] as Number).toInt())
        assertNotNull(revealState["revealBook"])

        // Advance slideshow through all 3 books * 3 steps -> gameover
        var guard = 0
        while (emitter.lastState()!!["phase"] == "reveal" && guard < 20) {
            sendAction(room, emitter, "p1", mapOf("action" to "reveal_next"))
            guard++
        }
        val endState = emitter.lastState()!!
        assertEquals("gameover", endState["phase"])
        assertEquals("Everyone", endState["winner"])
    }

    // =========================================================================
    // 4. Spy Grid
    // =========================================================================

    @Test
    fun spyGridRestrictsKeycardToSpymastersHandlesClueRevealAndAssassinEnd() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3", "p4")
        val room = makeRoom("r_spy", "spygrid", ids.map { it to "Agent-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        val state = emitter.lastState()!!
        assertEquals("playing", state["phase"])
        assertEquals("clue", state["subPhase"])
        val activeTeam = state["activeTeam"] as String
        val otherTeam = if (activeTeam == "red") "blue" else "red"

        val privates = ids.associateWith { emitter.lastPrivate(it)!! }
        val spymasterId = ids.first { privates[it]?.get("team") == activeTeam && privates[it]?.get("role") == "spymaster" }
        val operativeId = ids.first { privates[it]?.get("team") == activeTeam && privates[it]?.get("role") == "operative" }

        @Suppress("UNCHECKED_CAST")
        val keycard = privates[spymasterId]?.get("keycard") as? List<String>
        assertNotNull("Spymaster must receive secret keycard", keycard)
        assertEquals(25, keycard!!.size)
        assertNull("Operative must NOT receive keycard", privates[operativeId]?.get("keycard"))

        // Public board hides colors before reveal
        @Suppress("UNCHECKED_CAST")
        val publicBoard = state["board"] as List<Map<String, Any?>>
        assertTrue(publicBoard.all { it["color"] == null && it["revealed"] == false })

        // Spymaster gives clue -> subPhase = "guess"
        sendAction(room, emitter, spymasterId, mapOf("action" to "give_clue", "word" to "ORBITAL", "count" to 2))
        val guessState = emitter.lastState()!!
        assertEquals("guess", guessState["subPhase"])
        assertEquals("ORBITAL", guessState["clueWord"])

        // Operative reveals one team card
        val teamIdx = keycard.indexOfFirst { it == activeTeam }
        sendAction(room, emitter, operativeId, mapOf("action" to "reveal_card", "index" to teamIdx))
        val hitState = emitter.lastState()!!
        @Suppress("UNCHECKED_CAST")
        val hitPlayers = hitState["players"] as List<Map<String, Any?>>
        val opScore = (hitPlayers.first { it["id"] == operativeId }["score"] as Number).toInt()
        assertEquals(100, opScore)

        // Operative hits assassin -> instant loss for activeTeam, otherTeam wins
        val assassinIdx = keycard.indexOf("assassin")
        sendAction(room, emitter, operativeId, mapOf("action" to "reveal_card", "index" to assassinIdx))
        val endState = emitter.lastState()!!
        assertEquals("gameover", endState["phase"])
        assertEquals(otherTeam, endState["winner"])
    }

    // =========================================================================
    // 5. Bomb Word
    // =========================================================================

    @Test
    fun bombWordValidatesSyllablesRejectsInvalidAndDuplicateWordsAndDetectsWinnerOnLifeLoss() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2")
        val room = makeRoom("r_bomb", "bombword", ids.map { it to "Bomber-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        // Set INSANE difficulty so fuse duration is shortest (8.5s)
        sendAction(room, emitter, "p1", mapOf("action" to "set_difficulty", "difficulty" to 3))

        val start = emitter.lastState()!!
        assertEquals("playing", start["phase"])
        val holder1 = start["bombHolderId"] as String
        val syl1 = start["syllable"] as String

        // Reject too-short / non-syllable / unknown words
        sendAction(room, emitter, holder1, mapOf("action" to "submit_word", "word" to "ab"))
        assertEquals(holder1, emitter.lastState()!!["bombHolderId"])
        assertTrue(emitter.toastsFor(holder1).isNotEmpty())

        sendAction(room, emitter, holder1, mapOf("action" to "submit_word", "word" to "zzzzzz"))
        assertEquals(holder1, emitter.lastState()!!["bombHolderId"])

        // Submit valid English word containing active syllable -> advances bomb holder
        val validWord1 = findWordForSyllable(syl1)
        sendAction(room, emitter, holder1, mapOf("action" to "submit_word", "word" to validWord1))
        val afterValid = emitter.lastState()!!
        val holder2 = afterValid["bombHolderId"] as String
        assertEquals(if (holder1 == "p1") "p2" else "p1", holder2)
        assertEquals(validWord1.uppercase(), afterValid["lastWord"])

        // Advance turns to lower fuse to 7.5s and deterministically hit a duplicate-word rejection
        val used = mutableListOf(validWord1)
        var curHolder = holder2
        var testedDuplicate = false
        for (turn in 0 until 45) {
            val st = emitter.lastState()!!
            val syl = st["syllable"] as String
            val dup = used.firstOrNull { it.contains(syl, ignoreCase = true) }
            if (dup != null && !testedDuplicate) {
                val toastCountBefore = emitter.toastsFor(curHolder).size
                sendAction(room, emitter, curHolder, mapOf("action" to "submit_word", "word" to dup))
                assertEquals(curHolder, emitter.lastState()!!["bombHolderId"])
                val toasts = emitter.toastsFor(curHolder)
                assertTrue(toasts.size > toastCountBefore)
                assertTrue(toasts.last().contains("already used", ignoreCase = true))
                testedDuplicate = true
            }
            if (turn >= 6 && testedDuplicate && curHolder == holder2) break
            val nextWord = findWordForSyllable(syl, exclude = used.toSet())
            used.add(nextWord)
            sendAction(room, emitter, curHolder, mapOf("action" to "submit_word", "word" to nextWord))
            curHolder = emitter.lastState()!!["bombHolderId"] as String
        }
        assertTrue("Expected to verify duplicate word rejection", testedDuplicate)

        // Let holder2 time out 3 times while holder1 always defuses -> holder2 loses all 3 lives & holder1 wins
        val deadline = System.currentTimeMillis() + 35_000L
        while (System.currentTimeMillis() < deadline) {
            val st = emitter.lastState()!!
            if (st["phase"] == "gameover") break
            val holder = st["bombHolderId"] as String
            if (holder == holder1) {
                val syl = st["syllable"] as String
                val word = findWordForSyllable(syl, exclude = used.toSet())
                used.add(word)
                sendAction(room, emitter, holder1, mapOf("action" to "submit_word", "word" to word))
            }
            Thread.sleep(150L)
        }
        val gameOver = emitter.lastState()!!
        assertEquals("gameover", gameOver["phase"])
        @Suppress("UNCHECKED_CAST")
        val pls = gameOver["players"] as List<Map<String, Any?>>
        assertEquals(holder1, pls.first { it["name"] == gameOver["winner"] }["id"])
        assertTrue(emitter.broadcasts.any { it["kind"] == "boom" && it["victimId"] == holder2 })
    }

    // =========================================================================
    // 6. Bluff Clash
    // =========================================================================

    @Test
    fun bluffHandlesPromptAnsweringHeadToHeadVotingAndScoring() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3", "p4")
        val room = makeRoom("r_bluff", "bluff", ids.map { it to "Bluffer-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        assertEquals("answering", emitter.lastState()!!["phase"])

        for (pid in ids) {
            val priv = emitter.lastPrivate(pid)!!
            @Suppress("UNCHECKED_CAST")
            val prompts = priv["myPrompts"] as List<Map<String, Any?>>
            assertTrue(prompts.isNotEmpty())
            for (pr in prompts) {
                val mIdx = (pr["matchupIdx"] as Number).toInt()
                sendAction(room, emitter, pid, mapOf("action" to "submit_answer", "matchupIdx" to mIdx, "text" to "Funny-$pid-$mIdx"))
            }
        }

        val votingState = emitter.lastState()!!
        assertEquals("voting", votingState["phase"])
        @Suppress("UNCHECKED_CAST")
        val matchup = votingState["currentMatchup"] as Map<String, Any?>
        val pA = matchup["playerAId"] as String
        val pB = matchup["playerBId"] as String
        val voters = ids.filter { it != pA && it != pB }
        assertEquals(2, voters.size)

        for (vid in voters) {
            sendAction(room, emitter, vid, mapOf("action" to "vote", "choice" to "A"))
        }

        val resultState = emitter.lastState()!!
        assertEquals("matchup_result", resultState["phase"])
        @Suppress("UNCHECKED_CAST")
        val resMatchup = resultState["currentMatchup"] as Map<String, Any?>
        assertEquals(2, (resMatchup["votesA"] as Number).toInt())
        assertEquals(0, (resMatchup["votesB"] as Number).toInt())
        @Suppress("UNCHECKED_CAST")
        val pls = resultState["players"] as List<Map<String, Any?>>
        val scoreA = (pls.first { it["id"] == pA }["score"] as Number).toInt()
        assertEquals(350, scoreA) // 2 votes * 100 * round(1) + 150 sweep bonus
    }

    // =========================================================================
    // 7. Nightfall Mafia
    // =========================================================================

    @Test
    fun mafiaEnforcesRoleSecrecyDoctorSaveDetectiveInspectionAndDayVoteElimination() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3", "p4")
        val room = makeRoom("r_mafia", "mafia", ids.map { it to "Citizen-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        val nightState = emitter.lastState()!!
        assertEquals("night", nightState["phase"])
        @Suppress("UNCHECKED_CAST")
        val pubPlayers = nightState["players"] as List<Map<String, Any?>>
        assertTrue(pubPlayers.all { it["role"] == null })

        val privates = ids.associateWith { emitter.lastPrivate(it)!! }
        val mafiaId = ids.first { privates[it]?.get("role") == "Mafia" }
        val doctorId = ids.first { privates[it]?.get("role") == "Doctor" }
        val detectiveId = ids.first { privates[it]?.get("role") == "Detective" }
        val villagerId = ids.first { privates[it]?.get("role") == "Villager" }

        // Mafia targets Villager, Doctor saves Villager, Detective inspects Mafia
        sendAction(room, emitter, mafiaId, mapOf("action" to "night_action", "targetId" to villagerId))
        sendAction(room, emitter, doctorId, mapOf("action" to "night_action", "targetId" to villagerId))
        sendAction(room, emitter, detectiveId, mapOf("action" to "night_action", "targetId" to mafiaId))

        val detPriv = emitter.lastPrivate(detectiveId)!!
        assertTrue((detPriv["inspectResult"] as String).contains("MAFIA!"))
        assertFalse((emitter.lastPrivate(villagerId)!!["inspectResult"] as String).contains("MAFIA!"))

        val dawnState = emitter.lastState()!!
        assertEquals("dawn", dawnState["phase"])
        assertTrue((dawnState["dawnSummary"] as String).contains("saved", ignoreCase = true))
        @Suppress("UNCHECKED_CAST")
        val dawnPlayers = dawnState["players"] as List<Map<String, Any?>>
        assertTrue(dawnPlayers.all { it["alive"] == true })

        // Wait for dawn (4.5s) -> day phase, then town votes out Mafia -> Town wins
        awaitState(emitter, 6500L) { it["phase"] == "day" }
        for (pid in ids) {
            sendAction(room, emitter, pid, mapOf("action" to "vote", "targetId" to mafiaId))
        }
        val endState = emitter.lastState()!!
        assertEquals("gameover", endState["phase"])
        assertEquals("Town", endState["winner"])
        assertEquals(mafiaId, endState["ejectedId"])
    }

    // =========================================================================
    // 8. Real WsServer + Sync Snapshot + Disconnect Bot-Takeover + Shutdown
    // =========================================================================

    @Test
    fun wsServerIntegrationSupportsSyncSnapshotAndDisconnectBotTakeover() {
        val tracker = ChunkTracker()
        val ws = WsServer(port = 0, chunkTracker = tracker)
        for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
            ws.registerGameHost(gameId, engine)
        }
        ws.start()

        val c1 = TestWsClient("127.0.0.1", ws.boundPort)
        val c2 = TestWsClient("127.0.0.1", ws.boundPort)
        try {
            c1.sendText("""{"type":"hello","peerId":"u1","name":"Alice"}""")
            c1.readTextUntil { it.contains("\"type\":\"welcome\"") }
            c2.sendText("""{"type":"hello","peerId":"u2","name":"Bob"}""")
            c2.readTextUntil { it.contains("\"type\":\"welcome\"") }

            c1.sendText("""{"type":"room_create","gameId":"bluff","title":"Cabin Party","maxPlayers":6}""")
            val created = c1.readTextUntil { it.contains("\"type\":\"room_state\"") }
            val roomId = Regex(""""roomId":"([^"]+)"""").find(created)!!.groupValues[1]

            c2.sendText("""{"type":"room_join","roomId":"$roomId"}""")
            c2.readTextUntil { it.contains("\"type\":\"room_state\"") && it.contains("\"u2\"") }

            c1.sendText("""{"type":"room_start","roomId":"$roomId"}""")
            c2.readTextUntil { it.contains("\"kind\":\"state\"") && it.contains("\"phase\":\"answering\"") }

            // Explicit sync snapshot returns both public state and private payload to requester
            c2.sendText("""{"type":"game_msg","roomId":"$roomId","payload":{"action":"sync"}}""")
            val syncState = c2.readTextUntil { it.contains("\"kind\":\"state\"") && it.contains("\"gameId\":\"bluff\"") }
            assertTrue(syncState.contains("\"phase\":\"answering\""))
            val syncPriv = c2.readTextUntil { it.contains("\"kind\":\"private\"") && it.contains("\"playerId\":\"u2\"") }
            assertTrue(syncPriv.contains("\"myPrompts\""))

            // Disconnect u1 -> bot-takeover keeps round alive and announces autopilot
            c1.close()
            val takeoverState = c2.readTextUntil {
                it.contains("\"kind\":\"state\"") && it.contains("Alice (Bot)")
            }
            assertTrue(takeoverState.contains("\"isBot\":true"))
        } finally {
            c1.close()
            c2.close()
            engine.shutdown()
            ws.stop()
        }
    }

    // =========================================================================
    // Test Helpers
    // =========================================================================

    private fun makeRoom(roomId: String, gameId: String, members: List<Pair<String, String>>): WsServer.RoomState {
        val list = members.mapIndexed { idx, (id, name) ->
            WsServer.RoomPlayer(id, name, isHost = idx == 0, isNative = false)
        }.toMutableList()
        return WsServer.RoomState(
            roomId = roomId,
            gameId = gameId,
            title = "Test $gameId",
            hostPeerId = members.first().first,
            status = "playing",
            maxPlayers = 10,
            players = list
        )
    }

    private fun sendAction(
        room: WsServer.RoomState,
        emitter: RecordingEmitter,
        fromId: String,
        payload: Map<String, Any?>
    ) {
        engine.onGameMessage(room, fromId, payload, AirJson.stringify(payload), emitter)
    }

    private fun moveImpostorPlayerTo(
        room: WsServer.RoomState,
        emitter: RecordingEmitter,
        playerId: String,
        dest: String
    ) {
        val adj = mapOf(
            "Cockpit" to listOf("Lounge", "Medbay"),
            "Lounge" to listOf("Cockpit", "Medbay", "Cargo"),
            "Medbay" to listOf("Cockpit", "Lounge", "Engines"),
            "Cargo" to listOf("Lounge", "Engines"),
            "Engines" to listOf("Medbay", "Cargo")
        )
        @Suppress("UNCHECKED_CAST")
        val cur = ((emitter.lastState()!!["players"] as List<Map<String, Any?>>)
            .first { it["id"] == playerId }["room"] as String)
        if (cur == dest) return
        if (dest in (adj[cur] ?: emptyList())) {
            sendAction(room, emitter, playerId, mapOf("action" to "move", "room" to dest))
            return
        }
        val mid = adj[cur]!!.first { dest in (adj[it] ?: emptyList()) }
        sendAction(room, emitter, playerId, mapOf("action" to "move", "room" to mid))
        sendAction(room, emitter, playerId, mapOf("action" to "move", "room" to dest))
    }

    private fun awaitState(
        emitter: RecordingEmitter,
        timeoutMs: Long,
        predicate: (Map<String, Any?>) -> Boolean
    ): Map<String, Any?> {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val st = emitter.lastState()
            if (st != null && predicate(st)) return st
            Thread.sleep(100L)
        }
        throw AssertionError("Timed out after ${timeoutMs}ms waiting for expected game state; last=${emitter.lastState()}")
    }

    private fun findWordForSyllable(syllable: String, exclude: Set<String> = emptySet()): String {
        val candidates = listOf(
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
        return candidates.firstOrNull { it.contains(lower) && it !in exclude }
            ?: error("No test lexicon word found for syllable '$syllable'")
    }

    private class RecordingEmitter : WsServer.RoomEmitter {
        val broadcasts = CopyOnWriteArrayList<Map<String, Any?>>()
        val peerMsgs = CopyOnWriteArrayList<Pair<String, Map<String, Any?>>>()

        override fun sendToPeer(peerId: String, jsonText: String) {
            val parsed = AirJson.parseObject(jsonText)
            @Suppress("UNCHECKED_CAST")
            val payload = parsed["payload"] as? Map<String, Any?> ?: return
            peerMsgs.add(peerId to payload)
        }

        override fun broadcastRoom(roomId: String, jsonText: String) {
            val parsed = AirJson.parseObject(jsonText)
            @Suppress("UNCHECKED_CAST")
            val payload = parsed["payload"] as? Map<String, Any?> ?: return
            broadcasts.add(payload)
        }

        override fun broadcastGameMsg(roomId: String, fromPeerId: String, payload: Any?) {
            @Suppress("UNCHECKED_CAST")
            val map = payload as? Map<String, Any?> ?: return
            broadcasts.add(map)
        }

        fun lastState(): Map<String, Any?>? =
            broadcasts.lastOrNull { it["kind"] == "state" }

        fun lastPrivate(peerId: String): Map<String, Any?>? =
            peerMsgs.lastOrNull { it.first == peerId && it.second["kind"] == "private" }?.second

        fun toastsFor(peerId: String): List<String> =
            peerMsgs.filter { it.first == peerId && it.second["kind"] == "toast" }
                .mapNotNull { it.second["message"] as? String }
    }

    private class TestWsClient(host: String, port: Int) : AutoCloseable {
        private val socket = Socket(host, port).apply { soTimeout = 6000 }
        private val input = BufferedInputStream(socket.getInputStream())
        private val out: OutputStream = socket.getOutputStream()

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
            assertTrue(hdr.startsWith("HTTP/1.1 101"))
        }

        fun sendText(text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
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
            val mask = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            out.write(mask)
            val masked = ByteArray(len) { i -> (payload[i].toInt() xor (mask[i and 3].toInt() and 0xFF)).toByte() }
            if (masked.isNotEmpty()) out.write(masked)
            out.flush()
        }

        fun readTextUntil(predicate: (String) -> Boolean): String {
            repeat(25) {
                val b0 = readByte()
                val b1 = readByte()
                val op = b0 and 0x0F
                var len = b1 and 0x7F
                if (len == 126) len = (readByte() shl 8) or readByte()
                else if (len == 127) {
                    var l = 0L
                    repeat(8) { l = (l shl 8) or readByte().toLong() }
                    len = l.toInt()
                }
                val payload = ByteArray(len)
                var off = 0
                while (off < len) {
                    val n = input.read(payload, off, len - off)
                    if (n < 0) throw AssertionError("Unexpected EOF")
                    off += n
                }
                if (op == 0x1) {
                    val txt = String(payload, Charsets.UTF_8)
                    if (predicate(txt)) return txt
                }
            }
            throw AssertionError("Did not receive matching WS text message")
        }

        private fun readByte(): Int {
            val b = input.read()
            if (b < 0) throw AssertionError("Unexpected EOF")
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
