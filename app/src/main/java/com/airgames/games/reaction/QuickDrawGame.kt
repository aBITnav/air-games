// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.reaction

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class QuickDrawGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "reaction",
            name = "Quick Draw",
            tagline = "Fastest tap wins the round",
            color = 0xFFFFB703.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> QuickDrawGame(app, session) }
    }

    private enum class State {
        LOBBY, READY, ARMED, GO, ROUND_RESULT, MATCH_OVER
    }

    private var state = State.LOBBY
    private var round = 1
    private val TOTAL_ROUNDS = 5

    // Timing & reactions
    private var armedTimeNs = 0L
    private var goTimeNs = 0L
    private var lastReactionMs = 0L
    private var bestReactionMs = 99999L
    private var falseStarts = 0
    private var roundSumMs = 0L

    // MP variables
    private class PlayerScore(val id: Int, var points: Int, var lastMs: Long, var finished: Boolean)
    private val scores = ArrayList<PlayerScore>()
    private var targetGoDelay = 2.0f
    private var timerCounter = 0f

    // UI & Touch
    private val backBtn = Button("‹", Ui.CARD, null) {
        app.back()
    }
    private val actionButtons = ButtonSet()
    private val bgRect = RectF()
    private val cardRect = RectF()

    // Pre-allocated paints & helpers
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arenaPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestReactionMs = prefs.getLong("quickdraw_best", 99999L)
        initScores()
    }

    private fun initScores() {
        scores.clear()
        for (p in session.players) {
            scores.add(PlayerScore(p.id, 0, 99999L, false))
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        updateButtons()
        startLoop()
    }

    private fun updateButtons() {
        actionButtons.clear()
        val bw = Ui.dp(220f)
        val bh = Ui.dp(56f)
        val cx = width / 2f
        val cy = height / 2f + Ui.dp(100f)

        when (state) {
            State.LOBBY -> {
                val label = if (session.isOnline && !session.isHost) "Waiting for Host..." else "Start Match"
                actionButtons.add(Button(label, Ui.ACCENT, null) {
                    if (!session.isOnline || session.isHost) {
                        startNewMatch()
                    }
                })
            }
            State.READY, State.ARMED -> {
                // Tapping anywhere or big button
                actionButtons.add(Button("TAP NOW!", 0xFFE63946.toInt(), "Tap when screen turns green!") {
                    handleTap()
                })
            }
            State.GO -> {
                actionButtons.add(Button("TAP!", 0xFF2A9D8F.toInt(), "GO GO GO!") {
                    handleTap()
                })
            }
            State.ROUND_RESULT -> {
                if (!session.isOnline || session.isHost) {
                    val nextLabel = if (round < TOTAL_ROUNDS) "Next Round" else "View Results"
                    actionButtons.add(Button(nextLabel, Ui.ACCENT, null) {
                        if (round < TOTAL_ROUNDS) {
                            round++
                            startRound()
                        } else {
                            state = State.MATCH_OVER
                            updateButtons()
                            invalidate()
                        }
                    })
                }
            }
            State.MATCH_OVER -> {
                actionButtons.add(Button("Play Again", Ui.ACCENT, null) {
                    startNewMatch()
                })
            }
        }

        // Center primary action button if any
        if (actionButtons.items.isNotEmpty()) {
            val b = actionButtons.items[0]
            b.rect.set(cx - bw / 2f, cy, cx + bw / 2f, cy + bh)
        }
    }

    private fun startNewMatch() {
        round = 1
        roundSumMs = 0L
        falseStarts = 0
        initScores()
        startRound()
    }

    private fun startRound() {
        state = State.READY
        timerCounter = Random.nextFloat() * 2.0f + 1.5f // 1.5s to 3.5s delay
        for (s in scores) {
            s.lastMs = 99999L
            s.finished = false
        }
        updateButtons()
        invalidate()

        if (session.isOnline && session.isHost) {
            session.broadcast("start_round|$round|$timerCounter")
        }
    }

    private fun handleTap() {
        val now = System.nanoTime()
        when (state) {
            State.READY, State.ARMED -> {
                // False start! Tapped before green
                falseStarts++
                lastReactionMs = 999L
                state = State.ROUND_RESULT
                updateButtons()
                invalidate()
                if (session.isOnline) {
                    session.broadcast("tap|false|${session.localId}")
                }
            }
            State.GO -> {
                val ms = ((now - goTimeNs) / 1_000_000L).coerceAtLeast(1L)
                lastReactionMs = ms
                if (ms < bestReactionMs) {
                    bestReactionMs = ms
                    val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
                    prefs.edit().putLong("quickdraw_best", bestReactionMs).apply()
                }
                roundSumMs += ms

                // Update local score
                for (s in scores) {
                    if (s.id == session.localId) {
                        s.lastMs = ms
                        s.finished = true
                    }
                }

                state = State.ROUND_RESULT
                updateButtons()
                invalidate()

                if (session.isOnline) {
                    session.broadcast("tap|$ms|${session.localId}")
                }
                checkRoundCompletion()
            }
            else -> {}
        }
    }

    private fun checkRoundCompletion() {
        if (!session.isOnline) return
        val allFinished = scores.all { it.finished }
        if (allFinished && session.isHost) {
            // Calculate round winner
            var bestMs = 999999L
            var bestId = -1
            for (s in scores) {
                if (s.lastMs < bestMs) {
                    bestMs = s.lastMs
                    bestId = s.id
                }
            }
            for (s in scores) {
                if (s.id == bestId && bestMs < 99999L) {
                    s.points++
                }
            }
            session.broadcast("round_over")
        }
    }

    override fun update(dt: Float) {
        if (state == State.READY || state == State.ARMED) {
            timerCounter -= dt
            if (timerCounter <= 0f) {
                state = State.GO
                goTimeNs = System.nanoTime()
                updateButtons()
                invalidate()
                if (session.isOnline && session.isHost) {
                    session.broadcast("go")
                }
            } else if (timerCounter < 1.5f && state == State.READY) {
                state = State.ARMED
                invalidate()
            }
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        when (parts[0]) {
            "start_round" -> {
                if (!session.isHost) {
                    round = parts[1].toIntOrNull() ?: 1
                    timerCounter = parts[2].toFloatOrNull() ?: 2.0f
                    state = State.ARMED
                    for (s in scores) {
                        s.lastMs = 99999L
                        s.finished = false
                    }
                    updateButtons()
                    invalidate()
                }
            }
            "go" -> {
                if (!session.isHost) {
                    state = State.GO
                    goTimeNs = System.nanoTime()
                    updateButtons()
                    invalidate()
                }
            }
            "tap" -> {
                val msStr = parts[1]
                val pid = parts.getOrNull(2)?.toIntOrNull() ?: from
                val ms = if (msStr == "false") 999L else (msStr.toLongOrNull() ?: 99999L)
                for (s in scores) {
                    if (s.id == pid) {
                        s.lastMs = ms
                        s.finished = true
                    }
                }
                invalidate()
                checkRoundCompletion()
            }
            "round_over" -> {
                state = State.ROUND_RESULT
                updateButtons()
                invalidate()
            }
        }
    }

    private val backSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        backSet.items.clear(); backSet.items.add(backBtn)
        if (backSet.onTouch(e, app)) return true
        if (actionButtons.onTouch(e, app)) return true

        // Touching anywhere else during READY/ARMED/GO also counts as a tap!
        if (e.action == MotionEvent.ACTION_DOWN) {
            if (state == State.READY || state == State.ARMED || state == State.GO) {
                handleTap()
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        bgRect.set(0f, 0f, width.toFloat(), height.toFloat())
        
        // Background color depends heavily on state
        val bgColor = when (state) {
            State.LOBBY -> Ui.BG
            State.READY -> 0xFF1D3557.toInt() // Deep blue
            State.ARMED -> 0xFFE63946.toInt() // Warning Red / Amber
            State.GO -> 0xFF2A9D8F.toInt()    // Bright Emerald Green
            State.ROUND_RESULT, State.MATCH_OVER -> Ui.BG
        }

        arenaPaint.color = bgColor
        c.drawRect(bgRect, arenaPaint)

        val cx = width / 2f
        val cy = height / 2f

        when (state) {
            State.LOBBY -> {
                Ui.textCenter(c, INFO.name, cx, cy - Ui.dp(100f), Ui.dp(36f), Ui.TEXT, true)
                Ui.textCenter(c, INFO.tagline, cx, cy - Ui.dp(50f), Ui.dp(16f), Ui.MUTED, false)
                
                // Best score display
                cardRect.set(cx - Ui.dp(140f), cy - Ui.dp(10f), cx + Ui.dp(140f), cy + Ui.dp(70f))
                Ui.roundRect(c, cardRect, Ui.dp(12f), Ui.CARD)
                Ui.textCenter(c, "BEST REACTION", cx, cy + Ui.dp(18f), Ui.dp(12f), Ui.MUTED, true)
                val bestStr = if (bestReactionMs >= 99999L) "-- ms" else "$bestReactionMs ms"
                Ui.textCenter(c, bestStr, cx, cy + Ui.dp(48f), Ui.dp(24f), Ui.ACCENT, true)
            }
            State.READY -> {
                Ui.textCenter(c, "WAIT FOR GREEN...", cx, cy - Ui.dp(60f), Ui.dp(28f), 0xFFF1FAEE.toInt(), true)
                Ui.textCenter(c, "Round $round / $TOTAL_ROUNDS", cx, cy - Ui.dp(20f), Ui.dp(16f), 0xFFA8DADC.toInt(), false)
            }
            State.ARMED -> {
                Ui.textCenter(c, "READY...", cx, cy - Ui.dp(60f), Ui.dp(32f), 0xFFFFFFFF.toInt(), true)
                Ui.textCenter(c, "Don't tap yet!", cx, cy - Ui.dp(20f), Ui.dp(18f), 0xFFFFB703.toInt(), true)
            }
            State.GO -> {
                Ui.textCenter(c, "TAP NOW!", cx, cy - Ui.dp(40f), Ui.dp(48f), 0xFFFFFFFF.toInt(), true)
            }
            State.ROUND_RESULT -> {
                Ui.textCenter(c, "Round $round Results", cx, Ui.dp(80f), Ui.dp(24f), Ui.TEXT, true)

                var startY = Ui.dp(140f)
                for (s in scores) {
                    val name = session.nameOf(s.id)
                    val timeStr = if (s.lastMs >= 999L) "FALSE START" else "${s.lastMs} ms"
                    cardRect.set(cx - Ui.dp(160f), startY, cx + Ui.dp(160f), startY + Ui.dp(50f))
                    Ui.roundRect(c, cardRect, Ui.dp(8f), Ui.CARD)
                    Ui.textCenter(c, "$name: $timeStr", cx, startY + Ui.dp(31f), Ui.dp(16f), Ui.TEXT, true)
                    startY += Ui.dp(60f)
                }

                if (!session.isOnline) {
                    val resText = if (lastReactionMs >= 999L) "False Start! (+penalty)" else "$lastReactionMs ms"
                    Ui.textCenter(c, resText, cx, cy + Ui.dp(20f), Ui.dp(22f), Ui.ACCENT, true)
                }
            }
            State.MATCH_OVER -> {
                Ui.textCenter(c, "Match Complete!", cx, Ui.dp(90f), Ui.dp(28f), Ui.TEXT, true)
                
                var startY = Ui.dp(150f)
                val sorted = scores.sortedByDescending { it.points }
                for (s in sorted) {
                    val name = session.nameOf(s.id)
                    cardRect.set(cx - Ui.dp(160f), startY, cx + Ui.dp(160f), startY + Ui.dp(50f))
                    Ui.roundRect(c, cardRect, Ui.dp(8f), Ui.CARD)
                    Ui.textCenter(c, "$name — ${s.points} pts", cx, startY + Ui.dp(31f), Ui.dp(16f), Ui.ACCENT, true)
                    startY += Ui.dp(60f)
                }
            }
        }

        backBtn.draw(c)
        actionButtons.draw(c)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
