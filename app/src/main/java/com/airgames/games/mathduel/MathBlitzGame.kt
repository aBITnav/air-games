// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.mathduel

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
import kotlin.math.max
import kotlin.random.Random

class MathBlitzGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "mathduel",
            name = "Math Blitz",
            tagline = "Fast mental math duel",
            color = 0xFF0096C7.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> MathBlitzGame(app, session) }
    }

    // Single player state
    private var timeLeft = 60f
    private var spScore = 0
    private var spStreak = 0
    private var bestScore = 0
    private var isPlaying = false
    private var gameOver = false

    // Problem state
    private var numA = 0
    private var numB = 0
    private var opChar = '+'
    private var correctAnswer = 0
    private val options = IntArray(4)
    private var selectedOptionIdx = -1
    private var feedbackTimer = 0f // >0 flashes green/red

    // Multiplayer state
    private var roundNum = 1
    private var mpWinnerName = ""
    private val playerScores = HashMap<Int, Int>() // playerId -> score

    // UI elements
    private val buttons = ButtonSet()
    private val optionRects = Array(4) { RectF() }
    private val hudRect = RectF()

    // Paints (Zero allocations in draw)
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val card2Paint = Paint().apply { color = Ui.CARD2; style = Paint.Style.FILL }
    private val accentPaint = Paint().apply { color = 0xFF0096C7.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val correctPaint = Paint().apply { color = 0xFF4CAF50.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val wrongPaint = Paint().apply { color = 0xFFE53935.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val textPaint = Paint().apply { color = Ui.TEXT; isAntiAlias = true }

    init {
        loadBestScore()
        setupUI()
        if (session.isOnline && session.isHost) {
            generateNewProblem()
            broadcastState()
        } else if (!session.isOnline) {
            startSinglePlayer()
        }
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("mathduel_best", 0)
    }

    private fun saveBestScore(score: Int) {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("mathduel_best", bestScore).apply()
        }
    }

    private fun setupUI() {
        buttons.clear()
        // Back button top-left
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })
    }

    private fun startSinglePlayer() {
        timeLeft = 60f
        spScore = 0
        spStreak = 0
        isPlaying = true
        gameOver = false
        generateNewProblem()
        startLoop()
    }

    private fun generateNewProblem() {
        val difficulty = if (!session.isOnline) {
            minOf(5, 1 + spScore / 5)
        } else {
            minOf(6, 1 + roundNum / 3)
        }

        val opRand = Random.nextInt(3)
        opChar = when (opRand) {
            0 -> '+'
            1 -> '-'
            else -> '×'
        }

        when (opChar) {
            '+' -> {
                numA = Random.nextInt(5 * difficulty) + 2
                numB = Random.nextInt(5 * difficulty) + 2
                correctAnswer = numA + numB
            }
            '-' -> {
                numA = Random.nextInt(8 * difficulty) + 5
                numB = Random.nextInt(numA) + 1
                correctAnswer = numA - numB
            }
            '×' -> {
                numA = Random.nextInt(3 * difficulty) + 2
                numB = Random.nextInt(10) + 2
                correctAnswer = numA * numB
            }
        }

        // Generate 4 distinct options
        val correctIdx = Random.nextInt(4)
        val usedValues = HashSet<Int>()
        usedValues.add(correctAnswer)

        for (i in 0 until 4) {
            if (i == correctIdx) {
                options[i] = correctAnswer
            } else {
                var wrongVal: Int
                var attempts = 0
                do {
                    val offset = Random.nextInt(1, 6) * (if (Random.nextBoolean()) 1 else -1)
                    wrongVal = correctAnswer + offset
                    attempts++
                } while ((wrongVal < 0 || usedValues.contains(wrongVal)) && attempts < 20)
                if (wrongVal < 0) wrongVal = correctAnswer + Random.nextInt(1, 10)
                usedValues.add(wrongVal)
                options[i] = wrongVal
            }
        }
        selectedOptionIdx = -1
        feedbackTimer = 0f
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val optsCsv = "${options[0]},${options[1]},${options[2]},${options[3]}"
        val scoresCsv = session.players.joinToString(",") { p ->
            "${p.id}:${playerScores[p.id] ?: 0}"
        }
        val msg = "s|$numA|$opChar|$numB|$optsCsv|$roundNum|$mpWinnerName|$scoresCsv"
        session.broadcast(msg)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        when (parts[0]) {
            "s" -> {
                // Host broadcast state: s|<a>|<op>|<b>|<opts4>|<round>|<winner>|<scoresCsv>
                if (parts.size >= 8) {
                    numA = parts[1].toIntOrNull() ?: 0
                    opChar = parts[2].getOrNull(0) ?: '+'
                    numB = parts[3].toIntOrNull() ?: 0
                    val optParts = parts[4].split(',')
                    for (i in 0 until 4) {
                        options[i] = optParts.getOrNull(i)?.toIntOrNull() ?: 0
                    }
                    roundNum = parts[5].toIntOrNull() ?: 1
                    mpWinnerName = parts[6]
                    
                    playerScores.clear()
                    val scoreParts = parts[7].split(',')
                    for (sp in scoreParts) {
                        val kv = sp.split(':')
                        if (kv.size == 2) {
                            val pid = kv[0].toIntOrNull() ?: continue
                            val score = kv[1].toIntOrNull() ?: 0
                            playerScores[pid] = score
                        }
                    }
                    invalidate()
                }
            }
            "a" -> {
                // Guest answer: a|ans|<idx> from player `from`
                if (session.isHost && parts.size >= 3 && parts[1] == "ans") {
                    val idx = parts[2].toIntOrNull() ?: -1
                    if (idx in 0..3 && options[idx] == correctAnswer) {
                        val currentSc = playerScores[from] ?: 0
                        playerScores[from] = currentSc + 1
                        mpWinnerName = session.nameOf(from)
                        roundNum++
                        generateNewProblem()
                        broadcastState()
                    }
                } else if (parts[1] == "restart" && session.isHost) {
                    playerScores.clear()
                    roundNum = 1
                    mpWinnerName = ""
                    generateNewProblem()
                    broadcastState()
                }
            }
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        setupUI()
    }

    override fun update(dt: Float) {
        if (!session.isOnline && isPlaying && !gameOver) {
            timeLeft -= dt
            if (timeLeft <= 0f) {
                timeLeft = 0f
                gameOver = true
                isPlaying = false
                saveBestScore(spScore)
                stopLoop()
            }
            invalidate()
        }
        if (feedbackTimer > 0f) {
            feedbackTimer -= dt
            if (feedbackTimer <= 0f) {
                feedbackTimer = 0f
                if (!session.isOnline && isPlaying) {
                    generateNewProblem()
                }
            }
            invalidate()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            // Check Restart / Play Again button when game over or not started in SP
            if ((!session.isOnline && (!isPlaying || gameOver)) || (session.isOnline && roundNum > 10)) {
                val cx = width / 2f
                val cy = height / 2f + Ui.dp(120f)
                val btnW = Ui.dp(200f)
                val btnH = Ui.dp(56f)
                val restartRect = RectF(cx - btnW / 2f, cy - btnH / 2f, cx + btnW / 2f, cy + btnH / 2f)
                if (restartRect.contains(x, y)) {
                    if (!session.isOnline) {
                        startSinglePlayer()
                    } else if (session.isHost) {
                        playerScores.clear()
                        roundNum = 1
                        mpWinnerName = ""
                        generateNewProblem()
                        broadcastState()
                    } else {
                        session.sendToHost("a|restart")
                    }
                    return true
                }
            }

            // Check option buttons if playing
            if ((!session.isOnline && isPlaying) || session.isOnline) {
                for (i in 0 until 4) {
                    if (optionRects[i].contains(x, y) && feedbackTimer <= 0f) {
                        selectedOptionIdx = i
                        val isCorrect = (options[i] == correctAnswer)
                        feedbackTimer = 0.4f

                        if (!session.isOnline) {
                            if (isCorrect) {
                                spStreak++
                                spScore += 10 + spStreak * 2
                            } else {
                                spStreak = 0
                                spScore = max(0, spScore - 5)
                            }
                        } else {
                            if (isCorrect) {
                                if (session.isHost) {
                                    val currentSc = playerScores[session.localId] ?: 0
                                    playerScores[session.localId] = currentSc + 1
                                    mpWinnerName = session.nameOf(session.localId)
                                    roundNum++
                                    generateNewProblem()
                                    broadcastState()
                                } else {
                                    session.sendToHost("a|ans|$i")
                                }
                            }
                        }
                        invalidate()
                        return true
                    }
                }
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Draw top back button & title
        buttons.draw(c)
        Ui.textCenter(c, "Math Blitz", width / 2f, Ui.dp(35f), Ui.dp(20f), Ui.TEXT, true)

        val cx = width / 2f
        val cy = height / 2f

        if (!session.isOnline && !isPlaying && !gameOver) {
            // Start screen
            Ui.textCenter(c, "Fast Mental Math Blitz", cx, cy - Ui.dp(60f), Ui.dp(22f), Ui.TEXT, true)
            Ui.textCenter(c, "Solve as many as you can in 60 seconds!", cx, cy - Ui.dp(20f), Ui.dp(15f), Ui.MUTED, false)
            Ui.textCenter(c, "Best Score: $bestScore", cx, cy + Ui.dp(20f), Ui.dp(16f), Ui.ACCENT, true)

            val btnW = Ui.dp(200f)
            val btnH = Ui.dp(56f)
            val startRect = RectF(cx - btnW / 2f, cy + Ui.dp(80f), cx + btnW / 2f, cy + Ui.dp(80f) + btnH)
            Ui.roundRect(c, startRect, Ui.dp(12f), 0xFF0096C7.toInt())
            Ui.textCenter(c, "START RUSH", cx, cy + Ui.dp(80f) + btnH / 2f, Ui.dp(18f), 0xFFFFFFFF.toInt(), true)
            return
        }

        if (!session.isOnline && gameOver) {
            // Game over screen
            Ui.textCenter(c, "Time's Up!", cx, cy - Ui.dp(80f), Ui.dp(26f), 0xFFFF5252.toInt(), true)
            Ui.textCenter(c, "Final Score: $spScore", cx, cy - Ui.dp(30f), Ui.dp(22f), Ui.TEXT, true)
            Ui.textCenter(c, "Best Score: $bestScore", cx, cy + Ui.dp(10f), Ui.dp(16f), Ui.ACCENT, true)

            val btnW = Ui.dp(200f)
            val btnH = Ui.dp(56f)
            val restartRect = RectF(cx - btnW / 2f, cy + Ui.dp(80f), cx + btnW / 2f, cy + Ui.dp(80f) + btnH)
            Ui.roundRect(c, restartRect, Ui.dp(12f), 0xFF0096C7.toInt())
            Ui.textCenter(c, "PLAY AGAIN", cx, cy + Ui.dp(80f) + btnH / 2f, Ui.dp(18f), 0xFFFFFFFF.toInt(), true)
            return
        }

        // HUD / Stats
        if (!session.isOnline) {
            Ui.textLeft(c, "Time: ${timeLeft.toInt()}s", Ui.dp(20f), Ui.dp(85f), Ui.dp(16f), Ui.TEXT, true)
            Ui.textLeft(c, "Score: $spScore", cx - Ui.dp(50f), Ui.dp(85f), Ui.dp(16f), Ui.ACCENT, true)
            Ui.textLeft(c, "Streak: x$spStreak", width - Ui.dp(110f), Ui.dp(85f), Ui.dp(16f), 0xFFFFD700.toInt(), true)
        } else {
            Ui.textLeft(c, "Round: $roundNum/10", Ui.dp(20f), Ui.dp(85f), Ui.dp(16f), Ui.TEXT, true)
            if (mpWinnerName.isNotEmpty()) {
                Ui.textCenter(c, "Last Point: $mpWinnerName", cx, Ui.dp(85f), Ui.dp(14f), 0xFF4CAF50.toInt(), true)
            }
        }

        // Problem Card
        val cardW = minOf(width - Ui.dp(40f), Ui.dp(360f))
        val cardH = Ui.dp(120f)
        val cardRect = RectF(cx - cardW / 2f, cy - Ui.dp(110f), cx + cardW / 2f, cy - Ui.dp(110f) + cardH)
        Ui.roundRect(c, cardRect, Ui.dp(16f), Ui.CARD)

        val probStr = "$numA $opChar $numB = ?"
        Ui.textCenter(c, probStr, cx, cardRect.centerY(), Ui.dp(38f), Ui.TEXT, true)

        // Options Grid (2x2)
        val optW = cardW / 2f - Ui.dp(10f)
        val optH = Ui.dp(56f)
        val gridTop = cardRect.bottom + Ui.dp(20f)

        val coords = arrayOf(
            Pair(cx - optW - Ui.dp(5f), gridTop),
            Pair(cx + Ui.dp(5f), gridTop),
            Pair(cx - optW - Ui.dp(5f), gridTop + optH + Ui.dp(12f)),
            Pair(cx + Ui.dp(5f), gridTop + optH + Ui.dp(12f))
        )

        for (i in 0 until 4) {
            val (ox, oy) = coords[i]
            optionRects[i].set(ox, oy, ox + optW, oy + optH)

            var pColor = Ui.CARD2
            if (feedbackTimer > 0f && selectedOptionIdx == i) {
                pColor = if (options[i] == correctAnswer) 0xFF4CAF50.toInt() else 0xFFE53935.toInt()
            }
            Ui.roundRect(c, optionRects[i], Ui.dp(12f), pColor)
            Ui.textCenter(c, "${options[i]}", optionRects[i].centerX(), optionRects[i].centerY(), Ui.dp(24f), Ui.TEXT, true)
        }

        // Multiplayer scoreboard bottom
        if (session.isOnline) {
            val sbY = height - Ui.dp(70f)
            Ui.textCenter(c, "Scores:", cx, sbY - Ui.dp(20f), Ui.dp(14f), Ui.MUTED, true)
            val scoreText = session.players.joinToString("   |   ") { p ->
                "${p.name}: ${playerScores[p.id] ?: 0}"
            }
            Ui.textCenter(c, scoreText, cx, sbY + Ui.dp(5f), Ui.dp(14f), Ui.ACCENT, true)
        }
    }
}
