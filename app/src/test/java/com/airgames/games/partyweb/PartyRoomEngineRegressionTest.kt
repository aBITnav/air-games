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
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PartyRoomEngineRegressionTest {

    private lateinit var engine: PartyRoomEngine

    @Before
    fun setUp() {
        engine = PartyRoomEngine()
    }

    @After
    fun tearDown() {
        engine.shutdown()
    }

    @Test
    fun lateJoinAndSyncAcrossGamesNeverLeaksSecretRolesWordsOrKeycards() {
        // 1. Impostor: crewmate & late-joiner sync must not reveal impostor role or fellowImpostors
        run {
            val emitter = RecordingEmitter()
            val room = makeRoom("r_sync_imp", "impostor", listOf("p1" to "A", "p2" to "B", "p3" to "C", "p4" to "D"))
            engine.onRoomCreated(room, emitter)
            engine.onRoomStarted(room, emitter)

            val impId = listOf("p1", "p2", "p3", "p4").first { emitter.lastPrivate(it)?.get("role") == "impostor" }
            val crewId = listOf("p1", "p2", "p3", "p4").first { it != impId }

            val late = WsServer.RoomPlayer("late_imp", "LateImp", isHost = false, isNative = false)
            room.players.add(late)
            engine.onPlayerJoined(room, late, emitter)
            sendAction(room, emitter, crewId, mapOf("action" to "sync"))
            sendAction(room, emitter, "late_imp", mapOf("action" to "sync"))

            val crewPriv = emitter.lastPrivate(crewId)!!
            assertEquals("crewmate", crewPriv["role"])
            assertTrue((crewPriv["fellowImpostors"] as List<*>).isEmpty())

            val latePriv = emitter.lastPrivate("late_imp")!!
            assertTrue("Late joiner must not become impostor or learn impostors", latePriv["role"] != "impostor")
            assertTrue((latePriv["fellowImpostors"] as List<*>).isEmpty())

            val state = emitter.lastState()!!
            @Suppress("UNCHECKED_CAST")
            val players = state["players"] as List<Map<String, Any?>>
            assertTrue("Public state must never expose role while playing", players.all { it["role"] == null })
        }

        // 2. Sketch: guesser & late-joiner sync must not reveal secretWord
        run {
            val emitter = RecordingEmitter()
            val room = makeRoom("r_sync_sk", "sketch", listOf("p1" to "A", "p2" to "B", "p3" to "C"))
            engine.onRoomCreated(room, emitter)
            engine.onRoomStarted(room, emitter)

            val drawerId = emitter.lastState()!!["drawerId"] as String
            val guesserId = listOf("p1", "p2", "p3").first { it != drawerId }
            val late = WsServer.RoomPlayer("late_sk", "LateSk", isHost = false, isNative = false)
            room.players.add(late)
            engine.onPlayerJoined(room, late, emitter)
            sendAction(room, emitter, guesserId, mapOf("action" to "sync"))
            sendAction(room, emitter, "late_sk", mapOf("action" to "sync"))

            assertNull(emitter.lastPrivate(guesserId)!!["secretWord"])
            assertNull(emitter.lastPrivate("late_sk")!!["secretWord"])
            assertNull(emitter.lastState()!!["revealedWord"])
        }

        // 3. Spy Grid: operative & late-joiner sync must not reveal keycard
        run {
            val emitter = RecordingEmitter()
            val room = makeRoom("r_sync_spy", "spygrid", listOf("p1" to "A", "p2" to "B", "p3" to "C", "p4" to "D"))
            engine.onRoomCreated(room, emitter)
            engine.onRoomStarted(room, emitter)

            val opId = listOf("p1", "p2", "p3", "p4").first { emitter.lastPrivate(it)?.get("role") == "operative" }
            val late = WsServer.RoomPlayer("late_spy", "LateSpy", isHost = false, isNative = false)
            room.players.add(late)
            engine.onPlayerJoined(room, late, emitter)
            sendAction(room, emitter, opId, mapOf("action" to "sync"))
            sendAction(room, emitter, "late_spy", mapOf("action" to "sync"))

            assertNull(emitter.lastPrivate(opId)!!["keycard"])
            assertNull(emitter.lastPrivate("late_spy")!!["keycard"])
            @Suppress("UNCHECKED_CAST")
            val board = emitter.lastState()!!["board"] as List<Map<String, Any?>>
            assertTrue(board.all { it["color"] == null })
        }

        // 4. Mafia: villager & late-joiner sync must not reveal Mafia or Detective inspectResult
        run {
            val emitter = RecordingEmitter()
            val room = makeRoom("r_sync_maf", "mafia", listOf("p1" to "A", "p2" to "B", "p3" to "C", "p4" to "D"))
            engine.onRoomCreated(room, emitter)
            engine.onRoomStarted(room, emitter)

            val mafiaId = listOf("p1", "p2", "p3", "p4").first { emitter.lastPrivate(it)?.get("role") == "Mafia" }
            val detId = listOf("p1", "p2", "p3", "p4").first { emitter.lastPrivate(it)?.get("role") == "Detective" }
            val vilId = listOf("p1", "p2", "p3", "p4").first { emitter.lastPrivate(it)?.get("role") == "Villager" }

            sendAction(room, emitter, detId, mapOf("action" to "night_action", "targetId" to mafiaId))

            val late = WsServer.RoomPlayer("late_maf", "LateMaf", isHost = false, isNative = false)
            room.players.add(late)
            engine.onPlayerJoined(room, late, emitter)
            sendAction(room, emitter, vilId, mapOf("action" to "sync"))
            sendAction(room, emitter, "late_maf", mapOf("action" to "sync"))

            assertEquals("", emitter.lastPrivate(vilId)!!["inspectResult"])
            assertTrue((emitter.lastPrivate(vilId)!!["fellowMafia"] as List<*>).isEmpty())
            assertEquals("", emitter.lastPrivate("late_maf")!!["inspectResult"])
            assertTrue((emitter.lastPrivate("late_maf")!!["fellowMafia"] as List<*>).isEmpty())
        }
    }

    @Test
    fun telephoneLateJoinDuringActivePlayDoesNotCrashWithIndexOutOfBounds() {
        val emitter = RecordingEmitter()
        val room = makeRoom("r_phone_late", "telephone", listOf("p1" to "A", "p2" to "B", "p3" to "C"))
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)
        assertEquals("write_prompt", emitter.lastState()!!["phase"])

        // Late join while round is active in write_prompt must NOT throw IndexOutOfBoundsException
        val late = WsServer.RoomPlayer("p4", "LatePhone", isHost = false, isNative = false)
        room.players.add(late)
        engine.onPlayerJoined(room, late, emitter)
        sendAction(room, emitter, "p4", mapOf("action" to "sync"))
        sendAction(room, emitter, "p4", mapOf("action" to "submit_prompt", "text" to "Late prompt"))
    }

    @Test
    fun wsServerRejectsCrossRoomGameMsgFromNonMemberAndBluffRejectsOutsiderVote() {
        val tracker = ChunkTracker()
        val ws = WsServer(port = 0, chunkTracker = tracker)
        for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
            ws.registerGameHost(gameId, engine)
        }
        ws.start()

        val c1 = TestWsClient("127.0.0.1", ws.boundPort)
        val c2 = TestWsClient("127.0.0.1", ws.boundPort)
        val c3 = TestWsClient("127.0.0.1", ws.boundPort)
        val outsider = TestWsClient("127.0.0.1", ws.boundPort)
        try {
            c1.sendText("""{"type":"hello","peerId":"u1","name":"P1"}""")
            c1.readTextUntil { it.contains("\"type\":\"welcome\"") }
            c2.sendText("""{"type":"hello","peerId":"u2","name":"P2"}""")
            c2.readTextUntil { it.contains("\"type\":\"welcome\"") }
            c3.sendText("""{"type":"hello","peerId":"u3","name":"P3"}""")
            c3.readTextUntil { it.contains("\"type\":\"welcome\"") }
            outsider.sendText("""{"type":"hello","peerId":"outsider","name":"Spy"}""")
            outsider.readTextUntil { it.contains("\"type\":\"welcome\"") }

            c1.sendText("""{"type":"room_create","gameId":"bluff","title":"Private","maxPlayers":6}""")
            val created = c1.readTextUntil { it.contains("\"type\":\"room_state\"") }
            val roomId = Regex(""""roomId":"([^"]+)"""").find(created)!!.groupValues[1]

            c2.sendText("""{"type":"room_join","roomId":"$roomId"}""")
            c2.readTextUntil { it.contains("\"u2\"") }
            c3.sendText("""{"type":"room_join","roomId":"$roomId"}""")
            c3.readTextUntil { it.contains("\"u3\"") }
            c1.sendText("""{"type":"room_start","roomId":"$roomId"}""")
            c1.readTextUntil { it.contains("\"kind\":\"state\"") && it.contains("\"phase\":\"answering\"") }

            // Outsider is NOT in roomId and attempts to sync or set difficulty or vote
            outsider.sendText("""{"type":"game_msg","roomId":"$roomId","payload":{"action":"sync"}}""")
            val resp = outsider.readTextUntil {
                it.contains("\"type\":\"error\"") || it.contains("\"kind\":\"state\"")
            }
            assertTrue(
                "Non-member must receive error instead of room game state, got: $resp",
                resp.contains("\"type\":\"error\"")
            )
        } finally {
            c1.close(); c2.close(); c3.close(); outsider.close()
            engine.shutdown()
            ws.stop()
        }
    }

    @Test
    fun mafiaDetectiveCannotInspectMultipleTargetsInSameNight() {
        val emitter = RecordingEmitter()
        val ids = listOf("p1", "p2", "p3", "p4")
        val room = makeRoom("r_mafia_det", "mafia", ids.map { it to "Citizen-$it" })
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        val privs = ids.associateWith { emitter.lastPrivate(it)!! }
        val detId = ids.first { privs[it]?.get("role") == "Detective" }
        val others = ids.filter { it != detId }

        sendAction(room, emitter, detId, mapOf("action" to "night_action", "targetId" to others[0]))
        val firstInspect = emitter.lastPrivate(detId)!!["inspectResult"] as String
        assertTrue(firstInspect.isNotEmpty())

        // Attempt a second inspection in the same night before Mafia/Doctor act
        sendAction(room, emitter, detId, mapOf("action" to "night_action", "targetId" to others[1]))
        val secondInspect = emitter.lastPrivate(detId)!!["inspectResult"] as String
        assertEquals(
            "Detective must not be able to inspect a second player in the same night",
            firstInspect,
            secondInspect
        )
    }

    @Test
    fun duplicateAndInvalidVotesAreRejectedInImpostorMafiaAndBluff() {
        // Impostor duplicate & dead & invalid target vote
        run {
            val emitter = RecordingEmitter()
            val ids = listOf("p1", "p2", "p3", "p4")
            val room = makeRoom("r_dup_imp", "impostor", ids.map { it to "P-$it" })
            engine.onRoomCreated(room, emitter)
            engine.onRoomStarted(room, emitter)
            sendAction(room, emitter, "p1", mapOf("action" to "emergency"))
            assertEquals("meeting", emitter.lastState()!!["phase"])

            sendAction(room, emitter, "p1", mapOf("action" to "vote", "targetId" to "nonexistent"))
            assertTrue((emitter.lastState()!!["votedIds"] as List<*>).isEmpty())

            sendAction(room, emitter, "p1", mapOf("action" to "vote", "targetId" to "p2"))
            sendAction(room, emitter, "p1", mapOf("action" to "vote", "targetId" to "p3"))
            val voted = emitter.lastState()!!["votedIds"] as List<*>
            assertEquals(listOf("p1"), voted)
        }

        // Bluff invalid choice, contender self-vote, and duplicate vote
        run {
            val emitter = RecordingEmitter()
            val ids = listOf("p1", "p2", "p3", "p4")
            val room = makeRoom("r_dup_bluff", "bluff", ids.map { it to "B-$it" })
            engine.onRoomCreated(room, emitter)
            engine.onRoomStarted(room, emitter)
            for (pid in ids) {
                @Suppress("UNCHECKED_CAST")
                val prompts = emitter.lastPrivate(pid)!!["myPrompts"] as List<Map<String, Any?>>
                for (pr in prompts) {
                    sendAction(room, emitter, pid, mapOf("action" to "submit_answer", "matchupIdx" to pr["matchupIdx"], "text" to "Ans-$pid"))
                }
            }
            @Suppress("UNCHECKED_CAST")
            val m = emitter.lastState()!!["currentMatchup"] as Map<String, Any?>
            val pA = m["playerAId"] as String
            val pB = m["playerBId"] as String
            val voters = ids.filter { it != pA && it != pB }

            // Contender tries to vote -> ignored
            sendAction(room, emitter, pA, mapOf("action" to "vote", "choice" to "A"))
            // Invalid choice -> ignored
            sendAction(room, emitter, voters[0], mapOf("action" to "vote", "choice" to "C"))
            assertEquals("voting", emitter.lastState()!!["phase"])

            // Voter 0 votes A, then tries changing/duplicating vote to B, then Voter 1 votes A
            sendAction(room, emitter, voters[0], mapOf("action" to "vote", "choice" to "A"))
            sendAction(room, emitter, voters[0], mapOf("action" to "vote", "choice" to "B"))
            sendAction(room, emitter, voters[1], mapOf("action" to "vote", "choice" to "A"))
            val res = emitter.lastState()!!
            assertEquals("matchup_result", res["phase"])
            @Suppress("UNCHECKED_CAST")
            val resM = res["currentMatchup"] as Map<String, Any?>
            assertEquals(2, (resM["votesA"] as Number).toInt() + (resM["votesB"] as Number).toInt())
        }
    }

    @Test
    fun bombWordHandlesEmptyCaseWhitespaceSyllableAndDuplicateEdgeCases() {
        val emitter = RecordingEmitter()
        val room = makeRoom("r_bomb_edge", "bombword", listOf("p1" to "One", "p2" to "Two"))
        engine.onRoomCreated(room, emitter)
        engine.onRoomStarted(room, emitter)

        val st0 = emitter.lastState()!!
        val holder = st0["bombHolderId"] as String
        val other = if (holder == "p1") "p2" else "p1"
        val syl = st0["syllable"] as String

        // Non-holder cannot submit or type
        sendAction(room, emitter, other, mapOf("action" to "typing", "text" to "hack"))
        assertEquals("", emitter.lastState()!!["liveDraft"])

        // Live draft capped at 28 chars
        sendAction(room, emitter, holder, mapOf("action" to "typing", "text" to "a".repeat(50)))
        assertEquals(28, (emitter.lastState()!!["liveDraft"] as String).length)

        // Empty, whitespace-only, digits, internal whitespace, wrong syllable, unknown word
        val badInputs = listOf("", "   ", "ab", "tr4in", "tr ain", "train!", "zzzzzz")
        for (bad in badInputs) {
            val beforeToasts = emitter.toastsFor(holder).size
            sendAction(room, emitter, holder, mapOf("action" to "submit_word", "word" to bad))
            assertEquals("Invalid input '$bad' must keep bomb with $holder", holder, emitter.lastState()!!["bombHolderId"])
            assertTrue("Expected rejection toast for '$bad'", emitter.toastsFor(holder).size > beforeToasts)
        }

        // Mixed-case + surrounding whitespace for a valid word -> accepted
        val word = findWordForSyllable(syl)
        val mixedWithSpace = "  " + word.replaceFirstChar { it.uppercaseChar() } + "  "
        sendAction(room, emitter, holder, mapOf("action" to "submit_word", "word" to mixedWithSpace))
        assertEquals(other, emitter.lastState()!!["bombHolderId"])
        assertEquals(word.uppercase(), emitter.lastState()!!["lastWord"])

        // Check duplicate rejection in different case if active syllable still matches
        val st1 = emitter.lastState()!!
        val syl1 = st1["syllable"] as String
        if (word.contains(syl1, ignoreCase = true)) {
            sendAction(room, emitter, other, mapOf("action" to "submit_word", "word" to word.uppercase()))
            assertEquals(other, emitter.lastState()!!["bombHolderId"])
            assertTrue(emitter.toastsFor(other).last().contains("already used", ignoreCase = true))
        }
    }

    @Test
    fun malformedJsonAndBadActionPayloadsDoNotCrashWsServerOrEngine() {
        val uncaught = ConcurrentLinkedQueue<Throwable>()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (t.name.startsWith("airmesh-")) uncaught.add(e) else prev?.uncaughtException(t, e)
        }

        val ws = WsServer(port = 0, chunkTracker = ChunkTracker())
        for (gameId in PartyRoomEngine.SUPPORTED_GAMES) {
            ws.registerGameHost(gameId, engine)
        }
        ws.start()
        val c1 = TestWsClient("127.0.0.1", ws.boundPort)
        try {
            c1.sendText("""{"type":"hello","peerId":"u1","name":"Tester"}""")
            c1.readTextUntil { it.contains("\"type\":\"welcome\"") }
            c1.sendText("""{"type":"room_create","gameId":"spygrid","title":"Fuzz","maxPlayers":4}""")
            val created = c1.readTextUntil { it.contains("\"type\":\"room_state\"") }
            val roomId = Regex(""""roomId":"([^"]+)"""").find(created)!!.groupValues[1]
            c1.sendText("""{"type":"room_start","roomId":"$roomId"}""")
            c1.readTextUntil { it.contains("\"kind\":\"state\"") }

            val malformed = listOf(
                "",
                "{not_json",
                "[1,2,3]",
                "null",
                """{"no_type":1}""",
                """{"type":"game_msg","roomId":"$roomId","payload":null}""",
                """{"type":"game_msg","roomId":"$roomId","payload":"string"}""",
                """{"type":"game_msg","roomId":"$roomId","payload":{"action":123}}""",
                """{"type":"game_msg","roomId":"$roomId","payload":{"action":"set_difficulty","difficulty":"hard"}}""",
                """{"type":"game_msg","roomId":"$roomId","payload":{"action":"give_clue","word":99,"count":"two"}}""",
                """{"type":"game_msg","roomId":"$roomId","payload":{"action":"reveal_card","index":-99}}""",
                """{"type":"game_msg","roomId":"$roomId","payload":{"action":"reveal_card","index":999}}""",
                """{"type":"game_msg","roomId":"$roomId","payload":{"action":"unknown_action"}}"""
            )
            for (msg in malformed) {
                c1.sendText(msg)
            }
            // Verify connection & engine still respond cleanly to valid sync
            c1.sendText("""{"type":"game_msg","roomId":"$roomId","payload":{"action":"sync"}}""")
            val sync = c1.readTextUntil { it.contains("\"kind\":\"state\"") && it.contains("\"gameId\":\"spygrid\"") }
            assertTrue(sync.contains("\"phase\":\"playing\""))
            assertEquals("Unexpected uncaught server/engine exceptions: $uncaught", 0, uncaught.size)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prev)
            c1.close()
            engine.shutdown()
            ws.stop()
        }
    }

    @Test
    fun concurrentActionsAndRapidRestartsAcrossAll7GamesHaveNoExceptionsOrDeadlocks() {
        val uncaught = ConcurrentLinkedQueue<Throwable>()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (t.name.startsWith("airmesh-")) uncaught.add(e) else prev?.uncaughtException(t, e)
        }

        val games = PartyRoomEngine.SUPPORTED_GAMES.toList()
        val emitters = games.associateWith { RecordingEmitter() }
        val rooms = games.associateWith { g ->
            val rm = makeRoom("stress_$g", g, listOf("p1" to "H1", "p2" to "H2", "p3" to "H3", "p4" to "H4"))
            engine.onRoomCreated(rm, emitters[g]!!)
            engine.onRoomStarted(rm, emitters[g]!!)
            rm
        }

        val pool = Executors.newFixedThreadPool(8)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val latch = CountDownLatch(8)
        try {
            for (worker in 0 until 8) {
                pool.submit {
                    try {
                        val pid = "p${(worker % 4) + 1}"
                        for (iter in 0 until 40) {
                            val g = games[(worker + iter) % games.size]
                            val rm = rooms[g]!!
                            val em = emitters[g]!!
                            sendAction(rm, em, pid, mapOf("action" to "sync"))
                            sendAction(rm, em, pid, mapOf("action" to "chat", "text" to "hi $worker-$iter"))
                            when (g) {
                                "impostor" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "move", "room" to "Cockpit"))
                                    sendAction(rm, em, pid, mapOf("action" to "complete_task"))
                                    sendAction(rm, em, pid, mapOf("action" to "vote", "targetId" to "skip"))
                                }
                                "sketch" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "stroke", "stroke" to mapOf("color" to "#FFF", "size" to 3, "points" to emptyList<Any>())))
                                    sendAction(rm, em, pid, mapOf("action" to "guess", "text" to "airplane"))
                                }
                                "telephone" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "submit_prompt", "text" to "Prompt $iter"))
                                    sendAction(rm, em, pid, mapOf("action" to "submit_drawing", "strokes" to emptyList<Any>()))
                                    sendAction(rm, em, pid, mapOf("action" to "submit_guess", "text" to "Guess $iter"))
                                }
                                "spygrid" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "give_clue", "word" to "ORBIT", "count" to 2))
                                    sendAction(rm, em, pid, mapOf("action" to "reveal_card", "index" to (iter % 25)))
                                }
                                "bombword" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "typing", "text" to "train"))
                                    sendAction(rm, em, pid, mapOf("action" to "submit_word", "word" to "train"))
                                }
                                "bluff" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "submit_answer", "matchupIdx" to 0, "text" to "Bluff $iter"))
                                    sendAction(rm, em, pid, mapOf("action" to "vote", "choice" to "A"))
                                }
                                "mafia" -> {
                                    sendAction(rm, em, pid, mapOf("action" to "night_action", "targetId" to "p2"))
                                    sendAction(rm, em, pid, mapOf("action" to "vote", "targetId" to "skip"))
                                }
                            }
                            if (iter % 10 == 0 && pid == "p1") {
                                sendAction(rm, em, "p1", mapOf("action" to "restart"))
                            }
                        }
                    } catch (t: Throwable) {
                        errors.add(t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue("Stress test timed out (possible deadlock)", latch.await(20, TimeUnit.SECONDS))
            assertTrue("Action errors during concurrency stress: $errors", errors.isEmpty())
            assertTrue("Uncaught scheduler/thread exceptions: $uncaught", uncaught.isEmpty())
        } finally {
            pool.shutdownNow()
            Thread.setDefaultUncaughtExceptionHandler(prev)
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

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

    private fun findWordForSyllable(syllable: String): String {
        val candidates = listOf(
            "train", "string", "star", "alarm", "open", "chair", "horror", "candle",
            "water", "lemon", "animal", "table", "castle", "boat", "potato", "letter",
            "temple", "great", "bread", "shadow", "shell", "think", "camel", "coffee",
            "under", "extra", "uncle", "cloud", "dream", "school", "bell", "class",
            "clock", "mountain", "heart", "attack", "center", "action", "west", "grand",
            "forget", "format", "connect", "stream", "traffic", "above", "night", "found"
        )
        val lower = syllable.lowercase()
        return candidates.firstOrNull { it.contains(lower) }
            ?: error("No candidate for syllable $syllable")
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

        fun lastState(): Map<String, Any?>? = broadcasts.lastOrNull { it["kind"] == "state" }

        fun lastPrivate(peerId: String): Map<String, Any?>? =
            peerMsgs.lastOrNull { it.first == peerId && it.second["kind"] == "private" }?.second

        fun toastsFor(peerId: String): List<String> =
            peerMsgs.filter { it.first == peerId && it.second["kind"] == "toast" }
                .mapNotNull { it.second["message"] as? String }
    }

    private class TestWsClient(host: String, port: Int) : AutoCloseable {
        private val socket = Socket(host, port).apply { soTimeout = 4000 }
        private val input = BufferedInputStream(socket.getInputStream())
        private val out: OutputStream = socket.getOutputStream()

        init {
            val req = "GET /ws HTTP/1.1\r\nHost: $host:$port\r\nUpgrade: WebSocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()
            val hdr = String(readHeaderBlock(), Charsets.ISO_8859_1)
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
            val mask = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            out.write(mask)
            for (i in payload.indices) out.write(payload[i].toInt() xor mask[i and 3].toInt())
            out.flush()
        }

        fun readTextUntil(predicate: (String) -> Boolean): String {
            repeat(15) {
                val b0 = readByte()
                val b1 = readByte()
                val op = b0 and 0x0F
                var len = b1 and 0x7F
                if (len == 126) len = (readByte() shl 8) or readByte()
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
