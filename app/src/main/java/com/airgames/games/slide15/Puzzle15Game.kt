// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.slide15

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
import kotlin.math.abs
import kotlin.random.Random

class Puzzle15Game(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "slide15",
            name = "15 Puzzle",
            tagline = "Slide tiles in order 1-15",
            color = 0xFF4895EF.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> Puzzle15Game(app, session) }
    }

    private val board = IntArray(16) { it + 1 } // 1..15, 0 for empty
    private var emptyIdx = 15
    private var moves = 0
    private var seconds = 0.0f
    private var won = false
    private var bestMoves = Int.MAX_VALUE

    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val tileRect = RectF()
    private val backBtn = Button("‹", 0xFF333333.toInt(), null) { app.back() }

    private var touchStartX = 0f
    private var touchStartY = 0f

    init {
        board[15] = 0
        loadBestScore()
        shuffleBoard()
        startLoop()
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestMoves = prefs.getInt("slide15_best", Int.MAX_VALUE)
    }

    private fun saveBestScore() {
        if (moves < bestMoves) {
            bestMoves = moves
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("slide15_best", bestMoves).apply()
        }
    }

    private fun shuffleBoard() {
        // Reset to solved state first
        for (i in 0 until 15) board[i] = i + 1
        board[15] = 0
        emptyIdx = 15
        moves = 0
        seconds = 0f
        won = false

        // Perform 150 random valid moves
        val r = Random(System.currentTimeMillis())
        for (step in 0 until 150) {
            val validNeighbors = mutableListOf<Int>()
            val row = emptyIdx / 4
            val col = emptyIdx % 4
            if (row > 0) validNeighbors.add(emptyIdx - 4)
            if (row < 3) validNeighbors.add(emptyIdx + 4)
            if (col > 0) validNeighbors.add(emptyIdx - 1)
            if (col < 3) validNeighbors.add(emptyIdx + 1)

            if (validNeighbors.isNotEmpty()) {
                val target = validNeighbors[r.nextInt(validNeighbors.size)]
                board[emptyIdx] = board[target]
                board[target] = 0
                emptyIdx = target
            }
        }
        // Ensure moves is reset to 0 after shuffle
        moves = 0
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        buttons.clear()

        val pad = Ui.dp(16f)
        val topBarH = Ui.dp(60f)
        
        backBtn.rect.set(pad, pad, pad + Ui.dp(42f), pad + Ui.dp(42f))
        buttons.add(backBtn)

        val availH = h - topBarH - pad * 2
        val availW = w - pad * 2
        val boardSize = if (availH < availW) availH else availW
        
        val left = (w - boardSize) / 2f
        val top = topBarH + (availH - boardSize) / 2f
        boardRect.set(left, top, left + boardSize, top + boardSize)

        val btnW = Ui.dp(120f)
        val btnH = Ui.dp(44f)
        val newGameBtn = Button("New Game", 0xFF4895EF.toInt(), null) {
            shuffleBoard()
        }
        newGameBtn.rect.set(w / 2f - btnW / 2f, top + boardSize + Ui.dp(16f), w / 2f + btnW / 2f, top + boardSize + Ui.dp(16f) + btnH)
        buttons.add(newGameBtn)
    }

    override fun update(dt: Float) {
        if (!won) {
            seconds += dt
        }
    }

    private fun checkWin(): Boolean {
        for (i in 0 until 15) {
            if (board[i] != i + 1) return false
        }
        return true
    }

    private fun slideTileAt(index: Int) {
        if (won) return
        val r1 = index / 4
        val c1 = index % 4
        val r2 = emptyIdx / 4
        val c2 = emptyIdx % 4

        if ((abs(r1 - r2) + abs(c1 - c2)) == 1) {
            board[emptyIdx] = board[index]
            board[index] = 0
            emptyIdx = index
            moves++

            if (checkWin()) {
                won = true
                saveBestScore()
                stopLoop()
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            touchStartX = e.x
            touchStartY = e.y
            return true
        } else if (e.action == MotionEvent.ACTION_UP) {
            val dx = e.x - touchStartX
            val dy = e.y - touchStartY
            val absDx = abs(dx)
            val absDy = abs(dy)
            val swipeThreshold = Ui.dp(24f)

            if (absDx > swipeThreshold || absDy > swipeThreshold) {
                // Swipe detected
                val row = emptyIdx / 4
                val col = emptyIdx % 4
                // To slide into empty slot via swipe, we swipe the tile TOWARDS the empty slot,
                // which means drag direction is opposite to empty slot offset from tile,
                // OR simpler: find which neighbor is in the direction of the swipe.
                var targetIdx = -1
                if (absDx > absDy) {
                    if (dx > 0 && col > 0) targetIdx = emptyIdx - 1 // swipe right -> tile to the left moves into empty
                    else if (dx < 0 && col < 3) targetIdx = emptyIdx + 1 // swipe left -> tile to the right moves into empty
                } else {
                    if (dy > 0 && row > 0) targetIdx = emptyIdx - 4 // swipe down -> tile above moves into empty
                    else if (dy < 0 && row < 3) targetIdx = emptyIdx + 4 // swipe up -> tile below moves into empty
                }
                if (targetIdx != -1) {
                    slideTileAt(targetIdx)
                }
            } else {
                // Tap check on board
                if (boardRect.contains(e.x, e.y)) {
                    val tileSize = boardRect.width() / 4f
                    val c = ((e.x - boardRect.left) / tileSize).toInt()
                    val r = ((e.y - boardRect.top) / tileSize).toInt()
                    if (c in 0..3 && r in 0..3) {
                        val idx = r * 4 + c
                        slideTileAt(idx)
                    }
                }
            }
            return true
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw back button & title
        buttons.draw(c)
        Ui.textCenter(c, "15 Puzzle", width / 2f, Ui.dp(37f), Ui.dp(20f), Ui.TEXT, true)

        // Draw stats HUD
        val statsY = Ui.dp(80f)
        val bestStr = if (bestMoves == Int.MAX_VALUE) "-" else bestMoves.toString()
        Ui.textLeft(c, "Moves: $moves", Ui.dp(16f), statsY, Ui.dp(14f), Ui.MUTED, false)
        Ui.textCenter(c, "Best: $bestStr", width / 2f, statsY, Ui.dp(14f), Ui.MUTED, false)
        val mins = (seconds / 60).toInt()
        val secs = (seconds % 60).toInt()
        val timeStr = String.format("%d:%02d", mins, secs)
        val timePaintW = Ui.textRegular
        timePaintW.textSize = Ui.dp(14f)
        val timeW = timePaintW.measureText(timeStr)
        Ui.textLeft(c, "Time: $timeStr", width - Ui.dp(16f) - timeW, statsY, Ui.dp(14f), Ui.MUTED, false)

        // Draw board background
        Ui.roundRect(c, boardRect, Ui.dp(12f), Ui.CARD)

        // Draw tiles
        val tileSize = boardRect.width() / 4f
        val gap = Ui.dp(6f)
        for (i in 0 until 16) {
            val tileVal = board[i]
            if (tileVal == 0) continue

            val r = i / 4
.1f // wait, row & col calculation:
            val row = i / 4
            val col = i % 4
            val l = boardRect.left + col * tileSize + gap
            val t = boardRect.top + row * tileSize + gap
            val rgt = l + tileSize - gap * 2
            val btm = t + tileSize - gap * 2
            tileRect.set(l, t, rgt, btm)

            val isCorrect = (tileVal == i + 1)
            val tileColor = if (isCorrect) 0xFF2D6A4F.toInt() else Ui.CARD2
            Ui.roundRect(c, tileRect, Ui.dp(8f), tileColor)

            Ui.textCenter(c, tileVal.toString(), tileRect.centerX(), tileRect.centerY(), Ui.dp(24f), Ui.TEXT, true)
        }

        // Draw win celebration banner if won
        if (won) {
            val bannerH = Ui.dp(80f)
            val bannerRect = RectF(boardRect.left, boardRect.centerY() - bannerH / 2f, boardRect.right, boardRect.centerY() + bannerH / 2f)
            Ui.roundRect(c, bannerRect, Ui.dp(12f), 0xEE111111.toInt())
            Ui.textCenter(c, "PUZZLE SOLVED!", boardRect.centerX(), bannerRect.top + Ui.dp(28f), Ui.dp(20f), 0xFF52B788.toInt(), true)
            Ui.textCenter(c, "Moves: $moves  Time: $timeStr", boardRect.centerX(), bannerRect.top + Ui.dp(56f), Ui.dp(14f), Ui.TEXT, false)
        }
    }
}
