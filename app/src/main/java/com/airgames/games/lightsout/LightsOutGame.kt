// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.lightsout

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

class LightsOutGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "lightsout",
            name = "Lights Out",
            tagline = "Turn off every neon tile",
            color = 0xFFFEE440.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> LightsOutGame(app, session) }
    }

    private var level = 1
    private var moves = 0
    private var board = Array(5) { BooleanArray(5) } // true = lit, false = off
    private var won = false

    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val btnReset = Button("Reset Level", 0xFF2B2D42.toInt(), null) {
            resetLevel()
            invalidate()
        }
        val btnNext = Button("New Level", 0xFFFEE440.toInt(), null) {
            level++
            generateLevel()
            invalidate()
        }
        buttons.add(btnReset)
        buttons.add(btnNext)

        generateLevel()
        startLoop()
    }

    private fun generateLevel() {
        moves = 0
        won = false
        // Start all off
        for (r in 0 until 5) {
            for (c in 0 until 5) {
                board[c][r] = false
            }
        }
        // Apply 3 + level random taps to ensure solvability
        val tapsCount = 3 + level
        val rnd = Random(System.currentTimeMillis() + level * 31L)
        for (i in 0 until tapsCount) {
            val rc = rnd.nextInt(5)
            val rr = rnd.nextInt(5)
            toggleCell(rc, rr)
        }
        // If accidentally generated all off, tap center
        var litCount = 0
        for (r in 0 until 5) {
            for (c in 0 until 5) {
                if (board[c][r]) litCount++
            }
        }
        if (litCount == 0) {
            toggleCell(2, 2)
        }
    }

    private fun resetLevel() {
        generateLevel()
    }

    private fun toggleCell(c: Int, r: Int) {
        // Toggle self and 4 orthogonal neighbors
        board[c][r] = !board[c][r]
        if (c > 0) board[c - 1][r] = !board[c - 1][r]
        if (c < 4) board[c + 1][r] = !board[c + 1][r]
        if (r > 0) board[c][r - 1] = !board[c][r - 1]
        if (r < 4) board[c][r + 1] = !board[c][r + 1]
    }

    private fun checkWin() {
        var lit = 0
        for (r in 0 until 5) {
            for (c in 0 until 5) {
                if (board[c][r]) lit++
            }
        }
        if (lit == 0) {
            won = true
        }
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        val topMargin = Ui.dp(140f)
        val bottomMargin = Ui.dp(130f)
        val availW = (w - Ui.dp(48f)).toFloat()
        val availH = (h - topMargin - bottomMargin).coerceAtLeast(Ui.dp(250f))

        val cellSize = min(availW / 5f, availH / 5f).coerceAtMost(Ui.dp(64f))
        val boardW = cellSize * 5f
        val boardH = cellSize * 5f
        val boardX = (w - boardW) / 2f
        val boardY = topMargin + (availH - boardH) / 2f

        boardRect.set(boardX, boardY, boardX + boardW, boardY + boardH)

        val btnW = Ui.dp(130f)
        val btnH = Ui.dp(46f)
        val btnY = height - Ui.dp(80f)
        val spacing = Ui.dp(16f)
        val totalBtnsW = btnW * 2f + spacing
        val startX = (w - totalBtnsW) / 2f

        val b0 = buttons.items.getOrNull(0)
        if (b0 != null) {
            b0.rect.set(startX, btnY, startX + btnW, btnY + btnH)
        }
        val b1 = buttons.items.getOrNull(1)
        if (b1 != null) {
            b1.rect.set(startX + btnW + spacing, btnY, startX + btnW + spacing + btnW, btnY + btnH)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (x < Ui.dp(60f) && y < Ui.dp(60f)) {
                return super.onTouch(e)
            }

            if (buttons.onTouch(e, app)) {
                return true
            }

            if (boardRect.contains(x, y) && !won) {
                val cellW = boardRect.width() / 5f
                val cellH = boardRect.height() / 5f
                val c = ((x - boardRect.left) / cellW).toInt().coerceIn(0, 4)
                val r = ((y - boardRect.top) / cellH).toInt().coerceIn(0, 4)

                toggleCell(c, r)
                moves++
                checkWin()
                invalidate()
                return true
            }

            if (won) {
                // Tapping anywhere on screen after win advances level
                level++
                generateLevel()
                invalidate()
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun update(dt: Float) {
        // Static puzzle, no continuous update needed
    }

    override fun draw(c: Canvas) {
        // Background - subtle dark indigo
        paint.color = 0xFF0F172A.toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        // Top bar
        Ui.textCenter(c, "‹", Ui.dp(32f), Ui.dp(32f), Ui.dp(28f), 0xFFF1FAEE.toInt(), true)
        Ui.textCenter(c, "LIGHTS OUT", width / 2f, Ui.dp(32f), Ui.dp(22f), 0xFFFEE440.toInt(), true)

        // Level & Moves HUD
        val hudY = Ui.dp(72f)
        Ui.textLeft(c, "Level: $level", Ui.dp(24f), hudY, Ui.dp(16f), 0xFF94A3B8.toInt(), true)
        val movesText = "Moves: $moves"
        val movesW = paint.measureText(movesText)
        Ui.textLeft(c, movesText, width.toFloat() - Ui.dp(24f) - movesW, hudY, Ui.dp(16f), 0xFF94A3B8.toInt(), true)

        // Board rendering
        val cellW = boardRect.width() / 5f
        val cellH = boardRect.height() / 5f
        val pad = Ui.dp(4f)

        for (r in 0 until 5) {
            for (col in 0 until 5) {
                val cx = boardRect.left + col * cellW
                val cy = boardRect.top + r * cellH
                val tileRect = RectF(cx + pad, cy + pad, cx + cellW - pad, cy + cellH - pad)

                val lit = board[col][r]
                val color = if (lit) 0xFFFEE440.toInt() else 0xFF1E293B.toInt()
                Ui.roundRect(c, tileRect, Ui.dp(8f), color)

                // Inner glow or highlight on lit tiles
                if (lit) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = Ui.dp(2f)
                    paint.color = 0xFFFFEE93.toInt()
                    c.drawRoundRect(tileRect, Ui.dp(8f), Ui.dp(8f), paint)
                    paint.style = Paint.Style.FILL
                }
            }
        }

        // Buttons
        buttons.draw(c)

        // Win banner overlay
        if (won) {
            val bannerW = Ui.dp(280f)
            val bannerH = Ui.dp(130f)
            val bannerX = (width - bannerW) / 2f
            val bannerY = boardRect.centerY() - bannerH / 2f
            val bannerRect = RectF(bannerX, bannerY, bannerX + bannerW, bannerY + bannerH)

            Ui.roundRect(c, bannerRect, Ui.dp(16f), 0xEE0F172A.toInt())
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = Ui.dp(3f)
            paint.color = 0xFFFEE440.toInt()
            c.drawRoundRect(bannerRect, Ui.dp(16f), Ui.dp(16f), paint)
            paint.style = Paint.Style.FILL

            Ui.textCenter(c, "✨ LEVEL CLEARED! ✨", bannerRect.centerX(), bannerY + Ui.dp(35f), Ui.dp(20f), 0xFFFEE440.toInt(), true)
            Ui.textCenter(c, "Completed in $moves moves", bannerRect.centerX(), bannerY + Ui.dp(68f), Ui.dp(14f), 0xFFF1FAEE.toInt(), false)
            Ui.textCenter(c, "Tap anywhere for next level", bannerRect.centerX(), bannerY + Ui.dp(98f), Ui.dp(12f), 0xFF94A3B8.toInt(), false)
        }
    }
}
