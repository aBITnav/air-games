// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.yahtzee

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.min
import kotlin.random.Random

class DicePokerGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "yahtzee",
            name = "Dice Poker",
            tagline = "Roll 5 dice, fill combos",
            color = 0xFF7209B7.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> DicePokerGame(app, session) }
    }

    // Game state
    private val diceValues = IntArray(5) { 1 }
    private val diceHeld = BooleanArray(5) { false }
    private var rollsLeft = 3
    private var currentTurnPlayer = 0 // index in players or session.players
    private var round = 1 // 1 to 13 rounds
    private var gameOver = false

    // Scorecard: [playerIndex][category] -> Int (-1 if unplayed)
    // Categories: 0-5: Ones-Sixes, 6: 3 of a kind, 7: 4 of a kind, 8: Full house, 9: Sm Straight, 10: Lg Straight, 11: 5 of a kind (Yahtzee), 12: Chance
    private val numPlayers = if (session.isOnline) maxOf(1, session.players.size) else 1
    private val scores = Array(maxOf(1, numPlayers)) { IntArray(13) { -1 } }

    private var bestScore = 0

    // UI elements
    private val buttons = ButtonSet()
    private val diceRects = Array(5) { RectF() }
    private val scoreRowRects = Array(13) { RectF() }

    // Preallocated paints
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val card2Paint = Paint().apply { color = Ui.CARD2; style = Paint.Style.FILL }
    private val diePaint = Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val dieHeldPaint = Paint().apply { color = 0xFFFFD700.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val pipPaint = Paint().apply { color = 0xFF222222.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val textPaint = Paint().apply { color = Ui.TEXT; isAntiAlias = true }

    init {
        loadBestScore()
        resetGame()
        setupUI()
    }

    private fun loadBestScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            bestScore = prefs.getInt("yahtzee_best", 0)
        } catch (_: Exception) {}
    }

    private fun saveBestScore(score: Int) {
        if (score > bestScore) {
            bestScore = score
            try {
                val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
                prefs.edit().putInt("yahtzee_best", bestScore).apply()
            } catch (_: Exception) {}
        }
    }

    private fun resetGame() {
        rollsLeft = 3
        currentTurnPlayer = 0
        round = 1
        gameOver = false
        for (p in scores.indices) {
            for (c in 0 until 13) {
                scores[p][c] = -1
            }
        }
        for (i in 0 until 5) {
            diceValues[i] = Random.nextInt(1, 7)
            diceHeld[i] = false
        }
        setupUI()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        // Back button top-left
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })

        // Restart button top-right (if single player or host)
        if (!session.isOnline || session.isHost) {
            buttons.add(Button("Restart", Ui.CARD2, null) {
                if (session.isOnline) {
                    session.broadcast("a|restart")
                }
                resetGame()
            }.apply {
                rect.set(width - Ui.dp(100f), Ui.dp(12f), width - Ui.dp(12f), Ui.dp(54f))
            })
        }

        // Roll / Action button
        if (!gameOver) {
            val isMyTurn = !session.isOnline || (session.players.getOrNull(currentTurnPlayer)?.id == session.localId)
            if (isMyTurn && rollsLeft > 0) {
                buttons.add(Button("Roll Dice ($rollsLeft left)", Ui.ACCENT, null) {
                    doRoll()
                }.apply {
                    rect.set(width / 2f - Ui.dp(110f), height - Ui.dp(70f), width / 2f + Ui.dp(110f), height - Ui.dp(16f))
                })
            }
        }
    }

    private fun doRoll() {
        if (rollsLeft <= 0 || gameOver) return
        for (i in 0 until 5) {
            if (!diceHeld[i]) {
                diceValues[i] = Random.nextInt(1, 7)
            }
        }
        rollsLeft--
        if (session.isOnline && session.isHost) {
            var mask = 0
            for (i in 0 until 5) if (diceHeld[i]) mask = mask or (1 shl i)
            var vals = 0
            for (i in 0 until 5) vals = vals * 10 + diceValues[i]
            session.broadcast("a|roll|$vals|$mask|$rollsLeft")
        } else if (session.isOnline) {
            var mask = 0
            for (i in 0 until 5) if (diceHeld[i]) mask = mask or (1 shl i)
            session.sendToHost("a|roll|$mask")
        }
        setupUI()
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return
        setupUI()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_UP && !gameOver) {
            val isMyTurn = !session.isOnline || (session.players.getOrNull(currentTurnPlayer)?.id == session.localId)
            if (isMyTurn) {
                // Check dice tap for hold
                for (i in 0 until 5) {
                    if (diceRects[i].contains(e.x, e.y)) {
                        if (rollsLeft < 3) { // Can only hold after at least one roll
                            diceHeld[i] = !diceHeld[i]
                            invalidate()
                        }
                        return true
                    }
                }

                // Check score row tap
                for (cat in 0 until 13) {
                    if (scoreRowRects[cat].contains(e.x, e.y)) {
                        if (scores[currentTurnPlayer][cat] == -1) {
                            // Claim category!
                            val pts = calculateScore(cat, diceValues)
                            scores[currentTurnPlayer][cat] = pts
                            finishTurn()
                        }
                        return true
                    }
                }
            }
        }
        return true
    }

    private fun finishTurn() {
        // Reset dice for next player/round
        for (i in 0 until 5) {
            diceHeld[i] = false
            diceValues[i] = Random.nextInt(1, 7)
        }
        rollsLeft = 3

        val totalP = maxOf(1, scores.size)
        currentTurnPlayer = (currentTurnPlayer + 1) % totalP
        if (currentTurnPlayer == 0) {
            round++
            if (round > 13) {
                gameOver = true
                stopLoop()
                // Check total score for single player
                if (!session.isOnline) {
                    var total = 0
                    for (c in 0 until 13) if (scores[0][c] > 0) total += scores[0][c]
                    saveBestScore(total)
                }
            }
        }

        if (session.isOnline && session.isHost) {
            session.broadcast("a|turn|$currentTurnPlayer|$round")
        }

        setupUI()
        invalidate()
    }

    private fun calculateScore(cat: Int, dice: IntArray): Int {
        val counts = IntArray(7)
        var sum = 0
        for (d in dice) {
            counts[d]++
            sum += d
        }
        return when (cat) {
            0 -> counts[1] * 1
            1 -> counts[2] * 2
            2 -> counts[3] * 3
            3 -> counts[4] * 4
            4 -> counts[5] * 5
            5 -> counts[6] * 6
            6 -> { // 3 of a kind
                if (counts.any { it >= 3 }) sum else 0
            }
            7 -> { // 4 of a kind
                if (counts.any { it >= 4 }) sum else 0
            }
            8 -> { // Full House (3 of one, 2 of another)
                val has3 = counts.any { it == 3 }
                val has2 = counts.any { it == 2 }
                val has5 = counts.any { it == 5 }
                if ((has3 && has2) || has5) 25 else 0
            }
            9 -> { // Small Straight (4 consecutive)
                val has1234 = (counts[1] > 0 && counts[2] > 0 && counts[3] > 0 && counts[4] > 0)
                val has2345 = (counts[2] > 0 && counts[3] > 0 && counts[4] > 0 && counts[5] > 0)
                val has3456 = (counts[3] > 0 && counts[4] > 0 && counts[5] > 0 && counts[6] > 0)
                if (has1234 || has2345 || has3456) 30 else 0
            }
            10 -> { // Large Straight (5 consecutive)
                val has12345 = (counts[1] > 0 && counts[2] > 0 && counts[3] > 0 && counts[4] > 0 && counts[5] > 0)
                val has23456 = (counts[2] > 0 && counts[3] > 0 && counts[4] > 0 && counts[5] > 0 && counts[6] > 0)
                if (has12345 || has23456) 40 else 0
            }
            11 -> { // 5 of a kind (Yahtzee)
                if (counts.any { it == 5 }) 50 else 0
            }
            12 -> sum // Chance
            else -> 0
        }
    }

    override fun update(dt: Float) {
        // Continuous animation if needed
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Top bar info
        Ui.textCenter(c, "Dice Poker (Round $round/13)", width / 2f, Ui.dp(35f), Ui.dp(18f), Ui.TEXT, true)
        if (!session.isOnline) {
            Ui.textCenter(c, "Best: $bestScore", width / 2f, Ui.dp(60f), Ui.dp(14f), Ui.MUTED, false)
        } else {
            val pName = session.players.getOrNull(currentTurnPlayer)?.name ?: "Player"
            Ui.textCenter(c, "Turn: $pName", width / 2f, Ui.dp(60f), Ui.dp(14f), Ui.ACCENT, true)
        }

        // Draw 5 dice in horizontal row
        val dieSize = Ui.dp(54f)
        val spacing = Ui.dp(12f)
        val totalW = 5 * dieSize + 4 * spacing
        val startX = (width - totalW) / 2f
        val diceY = Ui.dp(80f)

        for (i in 0 until 5) {
            val dx = startX + i * (dieSize + spacing)
            val dy = diceY
            diceRects[i].set(dx, dy, dx + dieSize, dy + dieSize)

            // Die background (gold if held)
            val paint = if (diceHeld[i]) dieHeldPaint else diePaint
            Ui.roundRect(c, diceRects[i], Ui.dp(8f), paint.color)

            // Draw pips
            drawDicePips(c, diceValues[i], diceRects[i])

            if (diceHeld[i]) {
                Ui.textCenter(c, "HOLD", dx + dieSize / 2f, dy + dieSize + Ui.dp(12f), Ui.dp(10f), 0xFFFFD700.toInt(), true)
            }
        }

        // Scorecard table
        val cardTop = Ui.dp(160f)
        val cardH = height - cardTop - Ui.dp(85f)
        val cardW = width - Ui.dp(24f)
        val cardLeft = Ui.dp(12f)
        val cardRect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)
        Ui.roundRect(c, cardRect, Ui.dp(12f), Ui.CARD)

        val categories = arrayOf(
            "Ones", "Twos", "Threes", "Fours", "Fives", "Sixes",
            "3 of a Kind", "4 of a Kind", "Full House", "Sm. Straight", "Lg. Straight", "5 of a Kind", "Chance"
        )

        val rowH = cardH / 14f
        for (cat in 0 until 13) {
            val ry = cardTop + (cat + 1) * rowH
            scoreRowRects[cat].set(cardLeft + Ui.dp(8f), ry, cardLeft + cardW - Ui.dp(8f), ry + rowH - Ui.dp(2f))

            val playedScore = scores[currentTurnPlayer][cat]
            val isPlayed = playedScore != -1
            val preview = if (!isPlayed) calculateScore(cat, diceValues) else 0

            // Row background
            val rowColor = if (isPlayed) Ui.CARD2 else 0xFF2A2A3D.toInt()
            Ui.roundRect(c, scoreRowRects[cat], Ui.dp(6f), rowColor)

            // Category name
            Ui.textLeft(c, categories[cat], scoreRowRects[cat].left + Ui.dp(12f), scoreRowRects[cat].centerY(), Ui.dp(13f), Ui.TEXT, false)

            // Score display
            val scoreText = if (isPlayed) "$playedScore" else if (rollsLeft < 3) "+$preview" else "-"
            val scoreColor = if (isPlayed) Ui.MUTED else if (rollsLeft < 3) Ui.ACCENT else Ui.MUTED
            val textPaintCopy = Paint(textPaint).apply {
                textSize = Ui.dp(14f)
                color = scoreColor
                textAlign = Paint.Align.RIGHT
                isFakeBoldText = true
            }
            c.drawText(scoreText, scoreRowRects[cat].right - Ui.dp(12f), scoreRowRects[cat].centerY() + Ui.dp(5f), textPaintCopy)
        }

        // Game Over overlay
        if (gameOver) {
            val ovRect = RectF(width / 2f - Ui.dp(140f), height / 2f - Ui.dp(90f), width / 2f + Ui.dp(140f), height / 2f + Ui.dp(90f))
            Ui.roundRect(c, ovRect, Ui.dp(16f), 0xEE1A1A2Eu.toInt())
            Ui.textCenter(c, "GAME OVER", width / 2f, ovRect.top + Ui.dp(30f), Ui.dp(22f), Ui.ACCENT, true)

            var total = 0
            for (cCat in 0 until 13) if (scores[0][cCat] > 0) total += scores[0][cCat]
            Ui.textCenter(c, "Total Score: $total", width / 2f, ovRect.top + Ui.dp(70f), Ui.dp(18f), Ui.TEXT, true)
            Ui.textCenter(c, "Best Score: $bestScore", width / 2f, ovRect.top + Ui.dp(100f), Ui.dp(14f), Ui.MUTED, false)

            Ui.textCenter(c, "Tap Restart above to play again", width / 2f, ovRect.bottom - Ui.dp(25f), Ui.dp(12f), Ui.MUTED, false)
        }

        buttons.draw(c)
    }

    private fun drawDicePips(c: Canvas, value: Int, rect: RectF) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val r = Ui.dp(4.5f)
        val off = Ui.dp(12f)

        fun pip(x: Float, y: Float) {
            c.drawCircle(cx + x, cy + y, r, pipPaint)
        }

        when (value) {
            1 -> pip(0f, 0f)
            2 -> { pip(-off, -off); pip(off, off) }
            3 -> { pip(-off, -off); pip(0f, 0f); pip(off, off) }
            4 -> { pip(-off, -off); pip(off, -off); pip(-off, off); pip(off, off) }
            5 -> { pip(-off, -off); pip(off, -off); pip(0f, 0f); pip(-off, off); pip(off, off) }
            6 -> { pip(-off, -off); pip(off, -off); pip(-off, 0f); pip(off, 0f); pip(-off, off); pip(off, off) }
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.size >= 2 && parts[0] == "a") {
            when (parts[1]) {
                "roll" -> {
                    if (parts.size >= 4) {
                        val vals = parts[2].toIntOrNull() ?: 11111
                        val mask = parts[3].toIntOrNull() ?: 0
                        val rLeft = parts[4].toIntOrNull() ?: 2
                        rollsLeft = rLeft
                        var v = vals
                        for (i in 4 downTo 0) {
                            diceValues[i] = v % 10
                            v /= 10
                            diceHeld[i] = (mask and (1 shl i)) != 0
                        }
                        invalidate()
                    } else if (!session.isHost && parts.size >= 3) {
                        val mask = parts[2].toIntOrNull() ?: 0
                        for (i in 0 until 5) diceHeld[i] = (mask and (1 shl i)) != 0
                        doRoll()
                    }
                }
                "turn" -> {
                    if (parts.size >= 4) {
                        currentTurnPlayer = parts[2].toIntOrNull() ?: 0
                        round = parts[3].toIntOrNull() ?: 1
                        rollsLeft = 3
                        for (i in 0 until 5) diceHeld[i] = false
                        setupUI()
                        invalidate()
                    }
                }
                "restart" -> {
                    resetGame()
                }
            }
        }
    }
}
