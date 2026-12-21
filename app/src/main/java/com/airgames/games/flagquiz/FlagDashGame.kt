// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.flagquiz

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
import kotlin.math.min
import kotlin.random.Random

class FlagDashGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "flagquiz",
            name = "Flag Dash",
            tagline = "Guess world flags offline",
            color = 0xFF0077B6.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { a, s -> FlagDashGame(a, s) }

        private val FLAGS = arrayOf(
            Pair("Japan", 0),
            Pair("France", 1),
            Pair("Italy", 2),
            Pair("Germany", 3),
            Pair("Ireland", 4),
            Pair("Belgium", 5),
            Pair("Netherlands", 6),
            Pair("Poland", 7),
            Pair("Indonesia", 8),
            Pair("Ukraine", 9),
            Pair("Austria", 10),
            Pair("Hungary", 11),
            Pair("Sweden", 12),
            Pair("Finland", 13),
            Pair("Denmark", 14),
            Pair("Switzerland", 15),
            Pair("Thailand", 16),
            Pair("Colombia", 17),
            Pair("Peru", 18),
            Pair("Romania", 19),
            Pair("Nigeria", 20),
            Pair("India", 21),
            Pair("USA", 22)
        )
    }

    private val backBtn = Button("‹", Ui.CARD2, sub = null) { app.back() }
    private val buttons = ButtonSet()
    
    private val pBg = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val pFlagBg = Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL }
    private val pFlagBorder = Paint().apply { color = 0xFF333333.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val pRed = Paint().apply { color = 0xFFD32F2F.toInt(); style = Paint.Style.FILL }
    private val pBlue = Paint().apply { color = 0xFF1976D2.toInt(); style = Paint.Style.FILL }
    private val pGreen = Paint().apply { color = 0xFF388E3C.toInt(); style = Paint.Style.FILL }
    private val pYellow = Paint().apply { color = 0xFFFBC02D.toInt(); style = Paint.Style.FILL }
    private val pOrange = Paint().apply { color = 0xFFF57C00.toInt(); style = Paint.Style.FILL }
    private val pDarkGreen = Paint().apply { color = 0xFF1B5E20.toInt(); style = Paint.Style.FILL }
    private val pDarkBlue = Paint().apply { color = 0xFF0D47A1.toInt(); style = Paint.Style.FILL }
    private val pNavy = Paint().apply { color = 0xFF000080.toInt(); style = Paint.Style.FILL }
    private val pAsh = Paint().apply { color = 0xFFE0E0E0.toInt(); style = Paint.Style.FILL }
    private val pBlack = Paint().apply { color = 0xFF212121.toInt(); style = Paint.Style.FILL }

    private val flagRect = RectF()
    private val optionRects = Array(4) { RectF() }
    private val optButtons = Array(4) { i ->
        Button("", Ui.CARD, sub = null) {
            handleAnswer(i)
        }
    }

    private var round = 1
    private val maxRounds = 10
    private var currentFlagIdx = 0
    private val options = IntArray(4)
    private var selectedOpt = -1
    private var revealed = false
    private var roundTimer = 0f
    private var score = 0
    private var bestScore = 0
    private var gameOver = false

    // MP scores
    private val mpScores = HashMap<Int, Int>()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("flagquiz_best", 0)

        for (b in optButtons) {
            buttons.add(b)
        }
        buttons.add(backBtn)

        if (!session.isOnline || session.isHost) {
            startNewRound()
        }
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val dp12 = Ui.dp(12f)
        val dp42 = Ui.dp(42f)
        backBtn.rect.set(dp12, dp12, dp12 + dp42, dp12 + dp42)
    }

    override fun update(dt: Float) {
        if (gameOver) return
        if (revealed) {
            roundTimer += dt
            if (roundTimer > 1.8f) {
                roundTimer = 0f
                if (!session.isOnline || session.isHost) {
                    round++
                    if (round > maxRounds) {
                        gameOver = true
                        if (score > bestScore) {
                            bestScore = score
                            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
                            prefs.edit().putInt("flagquiz_best", bestScore).apply()
                        }
                        if (session.isOnline && session.isHost) {
                            broadcastState()
                        }
                    } else {
                        startNewRound()
                    }
                }
            }
        }
    }

    private fun startNewRound() {
        currentFlagIdx = Random.nextInt(FLAGS.size)
        val correct = currentFlagIdx
        options[0] = correct
        val others = ArrayList<Int>()
        for (i in FLAGS.indices) {
            if (i != correct) others.add(i)
        }
        others.shuffle()
        for (i in 1..3) {
            options[i] = others[i - 1]
        }
        options.shuffle()
        selectedOpt = -1
        revealed = false
        roundTimer = 0f

        for (i in 0..3) {
            optButtons[i].label = FLAGS[options[i]].first
            optButtons[i].color = Ui.CARD
        }

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val optsCsv = "${options[0]},${options[1]},${options[2]},${options[3]}"
        val scoresCsv = session.players.joinToString(",") { p -> "${p.id}:${mpScores[p.id] ?: 0}" }
        val winner = if (gameOver) getWinnerId() else -1
        session.broadcast("s|$currentFlagIdx|$optsCsv|$round|${if (revealed) 1 else 0}|$winner|$scoresCsv")
    }

    private fun getWinnerId(): Int {
        var maxS = -1
        var winId = -1
        for (p in session.players) {
            val s = mpScores[p.id] ?: 0
            if (s > maxS) {
                maxS = s
                winId = p.id
            }
        }
        return winId
    }

    private fun handleAnswer(idx: Int) {
        if (revealed || gameOver) return
        selectedOpt = idx
        revealed = true

        val isCorrect = options[idx] == currentFlagIdx
        if (isCorrect) {
            score += 10
            optButtons[idx].color = Ui.GOOD
        } else {
            optButtons[idx].color = 0xFFD32F2F.toInt()
            for (i in 0..3) {
                if (options[i] == currentFlagIdx) {
                    optButtons[i].color = Ui.GOOD
                }
            }
        }

        if (session.isOnline) {
            if (session.isHost) {
                val cur = mpScores[session.localId] ?: 0
                if (isCorrect) mpScores[session.localId] = cur + 10
                broadcastState()
            } else {
                session.sendToHost("a|ans|$idx")
            }
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        if (session.isHost) {
            if (parts[0] == "a" && parts.size >= 3) {
                if (parts[1] == "ans") {
                    val ansIdx = parts[2].toIntOrNull() ?: 0
                    val isCorrect = options[ansIdx] == currentFlagIdx
                    if (isCorrect) {
                        val cur = mpScores[from] ?: 0
                        mpScores[from] = cur + 10
                    }
                } else if (parts[1] == "restart") {
                    round = 1
                    score = 0
                    mpScores.clear()
                    gameOver = false
                    startNewRound()
                }
            }
        } else {
            if (parts[0] == "s" && parts.size >= 7) {
                currentFlagIdx = parts[1].toIntOrNull() ?: 0
                val opts = parts[2].split(',')
                for (i in 0..3) {
                    if (i < opts.size) options[i] = opts[i].toIntOrNull() ?: 0
                }
                round = parts[3].toIntOrNull() ?: 1
                revealed = parts[4] == "1"
                val winner = parts[5].toIntOrNull() ?: -1
                if (winner != -1) gameOver = true

                val scores = parts[6].split(',')
                for (sPair in scores) {
                    val kv = sPair.split(':')
                    if (kv.size == 2) {
                        val pid = kv[0].toIntOrNull() ?: 0
                        val ps = kv[1].toIntOrNull() ?: 0
                        mpScores[pid] = ps
                    }
                }

                for (i in 0..3) {
                    optButtons[i].label = FLAGS[options[i]].first
                    if (revealed) {
                        if (options[i] == currentFlagIdx) {
                            optButtons[i].color = Ui.GOOD
                        } else if (i == selectedOpt) {
                            optButtons[i].color = 0xFFD32F2F.toInt()
                        } else {
                            optButtons[i].color = Ui.CARD
                        }
                    } else {
                        optButtons[i].color = Ui.CARD
                    }
                }
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (gameOver && e.action == MotionEvent.ACTION_UP) {
            if (!session.isOnline || session.isHost) {
                round = 1
                score = 0
                mpScores.clear()
                gameOver = false
                startNewRound()
            } else {
                session.sendToHost("a|restart")
            }
            return true
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), pBg)

        val w = width.toFloat()
        val h = height.toFloat()

        backBtn.draw(c)

        // Title / HUD
        Ui.textCenter(c, "FLAG DASH", w / 2f, Ui.dp(35f), Ui.dp(22f), Ui.TEXT, true)
        if (session.isOnline) {
            val myScore = mpScores[session.localId] ?: 0
            Ui.textCenter(c, "Round $round/$maxRounds | Score: $myScore", w / 2f, Ui.dp(65f), Ui.dp(14f), Ui.MUTED, false)
        } else {
            Ui.textCenter(c, "Round $round/$maxRounds | Score: $score (Best: $bestScore)", w / 2f, Ui.dp(65f), Ui.dp(14f), Ui.MUTED, false)
        }

        // Flag box
        val flagW = min(w * 0.7f, Ui.dp(280f))
        val flagH = flagW * 0.6f
        val flagL = (w - flagW) / 2f
        val flagT = Ui.dp(85f)
        flagRect.set(flagL, flagT, flagL + flagW, flagT + flagH)

        Ui.roundRect(c, flagRect, Ui.dp(12f), 0xFFFFFFFF.toInt())
        c.drawRect(flagRect, pFlagBorder)

        // Draw Flag Vector
        c.save()
        c.clipRect(flagRect)
        drawFlag(c, flagRect, FLAGS[currentFlagIdx].second)
        c.restore()

        // Option Buttons layout
        val btnW = min(w * 0.85f, Ui.dp(340f))
        val btnH = Ui.dp(48f)
        val startY = flagT + flagH + Ui.dp(25f)
        val gap = Ui.dp(12f)

        for (i in 0..3) {
            val bx = (w - btnW) / 2f
            val by = startY + i * (btnH + gap)
            optButtons[i].rect.set(bx, by, bx + btnW, by + btnH)
            optButtons[i].draw(c)
        }

        // Game over overlay
        if (gameOver) {
            val ovRect = RectF(w * 0.1f, h * 0.3f, w * 0.9f, h * 0.7f)
            Ui.roundRect(c, ovRect, Ui.dp(16f), Ui.CARD2)
            c.drawRect(ovRect, pFlagBorder)

            if (session.isOnline) {
                val winId = getWinnerId()
                val winName = session.nameOf(winId)
                Ui.textCenter(c, "GAME OVER!", w / 2f, ovRect.top + Ui.dp(40f), Ui.dp(24f), Ui.ACCENT, true)
                Ui.textCenter(c, "Winner: $winName", w / 2f, ovRect.top + Ui.dp(80f), Ui.dp(18f), Ui.TEXT, true)
            } else {
                Ui.textCenter(c, "GAME OVER!", w / 2f, ovRect.top + Ui.dp(40f), Ui.dp(24f), Ui.ACCENT, true)
                Ui.textCenter(c, "Final Score: $score", w / 2f, ovRect.top + Ui.dp(80f), Ui.dp(20f), Ui.TEXT, true)
                Ui.textCenter(c, "Best Score: $bestScore", w / 2f, ovRect.top + Ui.dp(115f), Ui.dp(16f), Ui.MUTED, false)
            }

            Ui.textCenter(c, "Tap anywhere to Play Again", w / 2f, ovRect.bottom - Ui.dp(40f), Ui.dp(15f), Ui.GOOD, true)
        }
    }

    private fun drawFlag(c: Canvas, r: RectF, type: Int) {
        val l = r.left
        val t = r.top
        val rw = r.width()
        val rh = r.height()

        when (type) {
            0 -> { // Japan
                c.drawRect(r, pFlagBg)
                val cx = l + rw / 2f
                val cy = t + rh / 2f
                val rad = rh * 0.28f
                c.drawCircle(cx, cy, rad, pRed)
            }
            1 -> { // France (Vertical tricolor: Blue, White, Red)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pBlue)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pFlagBg)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pRed)
            }
            2 -> { // Italy (Vertical tricolor: Green, White, Red)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pGreen)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pFlagBg)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pRed)
            }
            3 -> { // Germany (Horizontal tricolor: Black, Red, Gold)
                val h3 = rh / 3f
                c.drawRect(l, t, l + rw, t + h3, pBlack)
                c.drawRect(l, t + h3, l + rw, t + 2 * h3, pRed)
                c.drawRect(l, t + 2 * h3, l + rw, t + rh, pYellow)
            }
            4 -> { // Ireland (Vertical tricolor: Green, White, Orange)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pDarkGreen)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pFlagBg)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pOrange)
            }
            5 -> { // Belgium (Vertical tricolor: Black, Yellow, Red)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pBlack)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pYellow)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pRed)
            }
            6 -> { // Netherlands (Horizontal tricolor: Red, White, Blue)
                val h3 = rh / 3f
                c.drawRect(l, t, l + rw, t + h3, pRed)
                c.drawRect(l, t + h3, l + rw, t + 2 * h3, pFlagBg)
                c.drawRect(l, t + 2 * h3, l + rw, t + rh, pBlue)
            }
            7 -> { // Poland (Horizontal bicolour: White, Red)
                val h2 = rh / 2f
                c.drawRect(l, t, l + rw, t + h2, pFlagBg)
                c.drawRect(l, t + h2, l + rw, t + rh, pRed)
            }
            8 -> { // Indonesia (Horizontal bicolour: Red, White)
                val h2 = rh / 2f
                c.drawRect(l, t, l + rw, t + h2, pRed)
                c.drawRect(l, t + h2, l + rw, t + rh, pFlagBg)
            }
            9 -> { // Ukraine (Horizontal bicolour: Blue, Yellow)
                val h2 = rh / 2f
                c.drawRect(l, t, l + rw, t + h2, pBlue)
                c.drawRect(l, t + h2, l + rw, t + rh, pYellow)
            }
            10 -> { // Austria (Horizontal tricolor: Red, White, Red)
                val h3 = rh / 3f
                c.drawRect(l, t, l + rw, t + h3, pRed)
                c.drawRect(l, t + h3, l + rw, t + 2 * h3, pFlagBg)
                c.drawRect(l, t + 2 * h3, l + rw, t + rh, pRed)
            }
            11 -> { // Hungary (Horizontal tricolor: Red, White, Green)
                val h3 = rh / 3f
                c.drawRect(l, t, l + rw, t + h3, pRed)
                c.drawRect(l, t + h3, l + rw, t + 2 * h3, pFlagBg)
                c.drawRect(l, t + 2 * h3, l + rw, t + rh, pDarkGreen)
            }
            12 -> { // Sweden (Blue with yellow Nordic cross)
                c.drawRect(r, pDarkBlue)
                val cw = rw * 0.16f
                val ch = rh * 0.16f
                val cx = l + rw * 0.35f
                val cy = t + rh * 0.5f
                c.drawRect(l, cy - ch / 2f, l + rw, cy + ch / 2f, pYellow)
                c.drawRect(cx - cw / 2f, t, cx + cw / 2f, t + rh, pYellow)
            }
            13 -> { // Finland (White with blue Nordic cross)
                c.drawRect(r, pFlagBg)
                val cw = rw * 0.18f
                val ch = rh * 0.18f
                val cx = l + rw * 0.35f
                val cy = t + rh * 0.5f
                c.drawRect(l, cy - ch / 2f, l + rw, cy + ch / 2f, pDarkBlue)
                c.drawRect(cx - cw / 2f, t, cx + cw / 2f, t + rh, pDarkBlue)
            }
            14 -> { // Denmark (Red with white Nordic cross)
                c.drawRect(r, pRed)
                val cw = rw * 0.15f
                val ch = rh * 0.15f
                val cx = l + rw * 0.35f
                val cy = t + rh * 0.5f
                c.drawRect(l, cy - ch / 2f, l + rw, cy + ch / 2f, pFlagBg)
                c.drawRect(cx - cw / 2f, t, cx + cw / 2f, t + rh, pFlagBg)
            }
            15 -> { // Switzerland (Red square with white cross)
                c.drawRect(r, pRed)
                val size = min(rw, rh) * 0.6f
                val cx = l + rw / 2f
                val cy = t + rh / 2f
                val tsz = size * 0.28f
                c.drawRect(cx - tsz, cy - size / 2f, cx + tsz, cy + size / 2f, pFlagBg)
                c.drawRect(cx - size / 2f, cy - tsz, cx + size / 2f, cy + tsz, pFlagBg)
            }
            16 -> { // Thailand (Red, White, Blue 6-stripe)
                val h6 = rh / 6f
                c.drawRect(l, t, l + rw, t + h6, pRed)
                c.drawRect(l, t + h6, l + rw, t + 2 * h6, pFlagBg)
                c.drawRect(l, t + 2 * h6, l + rw, t + 4 * h6, pDarkBlue)
                c.drawRect(l, t + 4 * h6, l + rw, t + 5 * h6, pFlagBg)
                c.drawRect(l, t + 5 * h6, l + rw, t + rh, pRed)
            }
            17 -> { // Colombia (Yellow, Blue, Red stripes 2:1:1)
                c.drawRect(l, t, l + rw, t + rh * 0.5f, pYellow)
                c.drawRect(l, t + rh * 0.5f, l + rw, t + rh * 0.75f, pBlue)
                c.drawRect(l, t + rh * 0.75f, l + rw, t + rh, pRed)
            }
            18 -> { // Peru (Vertical tricolor: Red, White, Red)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pRed)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pFlagBg)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pRed)
            }
            19 -> { // Romania (Vertical tricolor: Blue, Yellow, Red)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pDarkBlue)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pYellow)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pRed)
            }
            20 -> { // Nigeria (Vertical tricolor: Green, White, Green)
                val w3 = rw / 3f
                c.drawRect(l, t, l + w3, t + rh, pDarkGreen)
                c.drawRect(l + w3, t, l + 2 * w3, t + rh, pFlagBg)
                c.drawRect(l + 2 * w3, t, l + rw, t + rh, pDarkGreen)
            }
            21 -> { // India (Saffron, White, Green horizontal + Ash Chakra circle)
                val h3 = rh / 3f
                c.drawRect(l, t, l + rw, t + h3, pOrange)
                c.drawRect(l, t + h3, l + rw, t + 2 * h3, pFlagBg)
                c.drawRect(l, t + 2 * h3, l + rw, t + rh, pDarkGreen)
                c.drawCircle(l + rw / 2f, t + rh / 2f, h3 * 0.35f, pNavy)
            }
            22 -> { // USA (Red & white stripes with blue canton)
                val h13 = rh / 13f
                for (i in 0 until 13) {
                    val stripePaint = if (i % 2 == 0) pRed else pFlagBg
                    c.drawRect(l, t + i * h13, l + rw, t + (i + 1) * h13, stripePaint)
                }
                val cantonW = rw * 0.4f
                val cantonH = h13 * 7f
                c.drawRect(l, t, l + cantonW, t + cantonH, pDarkBlue)
            }
            else -> {
                c.drawRect(r, pFlagBg)
            }
        }
    }
}
