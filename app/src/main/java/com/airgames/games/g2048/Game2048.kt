// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.g2048

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.abs
import kotlin.random.Random

class Game2048(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "g2048",
            name = "2048",
            tagline = "Slide and merge to 2048",
            color = 0xFFF4A261.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> Game2048(app, session) }
    }

    private val board = Array(4) { IntArray(4) }
    private val prevBoard = Array(4) { IntArray(4) }
    private var score = 0
    private var prevScore = 0
    private var bestScore = 0
    private var hasMoved = false
    private var hasWon = false
    private var keepPlaying = false
    private var gameOver = false

    private val boardRect = RectF()
    private val cellRects = Array(4) { Array(4) { RectF() } }
    private val buttons = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val newGameBtn = Button("New Game", 0xFFE76F51.toInt()) { startNewGame() }
    private val undoBtn = Button("Undo", 0xFF2A9D8F.toInt()) { undoMove() }
    private val keepPlayingBtn = Button("Keep Playing", 0xFF2A9D8F.toInt()) { keepPlaying = true; invalidate() }

    private var touchStartX = 0f
    private var touchStartY = 0f
    private val minSwipeDist = 40f

    init {
        loadBestScore()
        startNewGame()
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("g2048_best", 0)
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("g2048_best", bestScore).apply()
        }
    }

    private fun startNewGame() {
        for (r in 0..3) {
            for (c in 0..3) {
                board[r][c] = 0
                prevBoard[r][c] = 0
            }
        }
        score = 0
        prevScore = 0
        hasMoved = false
        hasWon = false
        keepPlaying = false
        gameOver = false
        spawnTile()
        spawnTile()
        invalidate()
    }

    private fun saveState() {
        for (r in 0..3) {
            for (c in 0..3) {
                prevBoard[r][c] = board[r][c]
            }
        }
        prevScore = score
        hasMoved = true
    }

    private fun undoMove() {
        if (!hasMoved) return
        for (r in 0..3) {
            for (c in 0..3) {
                board[r][c] = prevBoard[r][c]
            }
        }
        score = prevScore
        hasMoved = false
        gameOver = false
        invalidate()
    }

    private fun spawnTile() {
        val empty = ArrayList<Pair<Int, Int>>()
        for (r in 0..3) {
            for (c in 0..3) {
                if (board[r][c] == 0) empty.add(Pair(r, c))
            }
        }
        if (empty.isNotEmpty()) {
            val (r, c) = empty[Random.nextInt(empty.size)]
            board[r][c] = if (Random.nextFloat() < 0.9f) 2 else 4
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(16f)
        backBtn.rect.set(pad, pad, pad + Ui.dp(42f), pad + Ui.dp(42f))

        val topBarH = Ui.dp(70f)
        val availH = h - topBarH - pad * 3
        val availW = w - pad * 2
        val boardSize = minOf(availW, availH)

        val boardLeft = (w - boardSize) / 2f
        val boardTop = topBarH + pad + maxOf(0f, (availH - boardSize) / 2f)
        boardRect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)

        val cellPad = Ui.dp(8f)
        val cellSize = (boardSize - cellPad * 5) / 4f
        for (r in 0..3) {
            for (c in 0..3) {
                val l = boardRect.left + cellPad + c * (cellSize + cellPad)
                val t = boardRect.top + cellPad + r * (cellSize + cellPad)
                cellRects[r][c].set(l, t, l + cellSize, t + cellSize)
            }
        }

        buttons.clear()
        buttons.add(newGameBtn)
        buttons.add(undoBtn)
        buttons.add(keepPlayingBtn)

        val btnY = boardRect.bottom + Ui.dp(16f)
        val btnH = Ui.dp(46f)
        val btnW = (boardSize - Ui.dp(12f)) / 2f
        newGameBtn.rect.set(boardRect.left, btnY, boardRect.left + btnW, btnY + btnH)
        undoBtn.rect.set(boardRect.left + btnW + Ui.dp(12f), btnY, boardRect.right, btnY + btnH)
        keepPlayingBtn.rect.set(boardRect.left, boardRect.top + boardSize / 2f + Ui.dp(20f), boardRect.right, boardRect.top + boardSize / 2f + Ui.dp(70f))
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (gameOver || (hasWon && !keepPlaying)) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                startNewGame()
                return true
            }
            return true
        }

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = e.x
                touchStartY = e.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - touchStartX
                val dy = e.y - touchStartY
                if (abs(dx) > minSwipeDist || abs(dy) > minSwipeDist) {
                    if (abs(dx) > abs(dy)) {
                        if (dx > 0) slide(Direction.RIGHT) else slide(Direction.LEFT)
                    } else {
                        if (dy > 0) slide(Direction.DOWN) else slide(Direction.UP)
                    }
                }
                return true
            }
        }
        return false
    }

    private enum class Direction { UP, DOWN, LEFT, RIGHT }

    private fun slide(dir: Direction) {
        var moved = false
        saveState()

        fun mergeLine(line: IntArray): IntArray {
            val filtered = line.filter { it != 0 }.toMutableList()
            val merged = mutableListOf<Int>()
            var i = 0
            while (i < filtered.size) {
                if (i + 1 < filtered.size && filtered[i] == filtered[i + 1]) {
                    val valMerged = filtered[i] * 2
                    merged.add(valMerged)
                    score += valMerged
                    if (valMerged == 2048 && !hasWon) hasWon = true
                    i += 2
                } else {
                    merged.add(filtered[i])
                    i++
                }
            }
            while (merged.size < 4) merged.add(0)
            return merged.toIntArray()
        }

        when (dir) {
            Direction.LEFT -> {
                for (r in 0..3) {
                    val original = board[r].clone()
                    val merged = mergeLine(board[r])
                    board[r] = merged
                    if (!original.contentEquals(merged)) moved = true
                }
            }
            Direction.RIGHT -> {
                for (r in 0..3) {
                    val original = board[r].clone()
                    val rev = board[r].reversed().toIntArray()
                    val merged = mergeLine(rev).reversed().toIntArray()
                    board[r] = merged
                    if (!original.contentEquals(merged)) moved = true
                }
            }
            Direction.UP -> {
                for (c in 0..3) {
                    val original = IntArray(4) { board[it][c] }
                    val merged = mergeLine(original)
                    for (r in 0..3) board[r][c] = merged[r]
                    if (!original.contentEquals(merged)) moved = true
                }
            }
            Direction.DOWN -> {
                for (c in 0..3) {
                    val original = IntArray(4) { board[it][c] }
                    val rev = original.reversed().toIntArray()
                    val merged = mergeLine(rev).reversed().toIntArray()
                    for (r in 0..3) board[r][c] = merged[r]
                    if (!original.contentEquals(merged)) moved = true
                }
            }
        }

        if (moved) {
            spawnTile()
            saveBestScore()
            if (!canMove()) gameOver = true
            invalidate()
        }
    }

    private fun canMove(): Boolean {
        for (r in 0..3) {
            for (c in 0..3) {
                if (board[r][c] == 0) return true
                if (c < 3 && board[r][c] == board[r][c + 1]) return true
                if (r < 3 && board[r][c] == board[r + 1][c]) return true
            }
        }
        return false
    }

    private fun getTileColor(v: Int): Int = when (v) {
        2 -> 0xFFEEE4DA.toInt()
        4 -> 0xFFEDE0C8.toInt()
        8 -> 0xFFF2B179.toInt()
        16 -> 0xFFF59563.toInt()
        32 -> 0xFFF67C5F.toInt()
        64 -> 0xFFF65E3B.toInt()
        128 -> 0xFFEDCF72.toInt()
        256 -> 0xFFEDCC61.toInt()
        512 -> 0xFFEDC850.toInt()
        1024 -> 0xFFEDC53F.toInt()
        2048 -> 0xFFEDC22E.toInt()
        else -> 0xFF3C3A32.toInt()
    }

    private fun getTileTextColor(v: Int): Int = if (v <= 4) 0xFF776E65.toInt() else 0xFFFFFFFF.toInt()

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Header scores
        val pad = Ui.dp(16f)
        val titleSize = Ui.dp(28f)
        Ui.textLeft(c, "2048", pad, pad + Ui.dp(21f), titleSize, 0xFFF4A261.toInt(), true)

        val scoreBoxW = Ui.dp(80f)
        val scoreBoxH = Ui.dp(48f)
        val bestX = width - pad - scoreBoxW
        val scoreX = bestX - pad / 2 - scoreBoxW

        val scoreRect = RectF(scoreX, pad, scoreX + scoreBoxW, pad + scoreBoxH)
        val bestRect = RectF(bestX, pad, bestX + scoreBoxW, pad + scoreBoxH)

        Ui.roundRect(c, scoreRect, Ui.dp(8f), Ui.CARD)
        Ui.textCenter(c, "SCORE", scoreRect.centerX(), scoreRect.top + Ui.dp(12f), Ui.dp(10f), Ui.MUTED, true)
        Ui.textCenter(c, score.toString(), scoreRect.centerX(), scoreRect.bottom - Ui.dp(16f), Ui.dp(16f), Ui.TEXT, true)

        Ui.roundRect(c, bestRect, Ui.dp(8f), Ui.CARD)
        Ui.textCenter(c, "BEST", bestRect.centerX(), bestRect.top + Ui.dp(12f), Ui.dp(10f), Ui.MUTED, true)
        Ui.textCenter(c, bestScore.toString(), bestRect.centerX(), bestRect.bottom - Ui.dp(16f), Ui.dp(16f), Ui.TEXT, true)

        backBtn.draw(c)

        // Board background
        Ui.roundRect(c, boardRect, Ui.dp(12f), Ui.CARD2)

        // Tiles
        for (r in 0..3) {
            for (col in 0..3) {
                val rect = cellRects[r][col]
                val v = board[r][col]
                Ui.roundRect(c, rect, Ui.dp(6f), if (v == 0) Ui.CARD else getTileColor(v))
                if (v > 0) {
                    val fontSize = when {
                        v < 100 -> rect.height() * 0.45f
                        v < 1000 -> rect.height() * 0.38f
                        else -> rect.height() * 0.30f
                    }
                    Ui.textCenter(c, v.toString(), rect.centerX(), rect.centerY(), fontSize, getTileTextColor(v), true)
                }
            }
        }

        undoBtn.enabled = hasMoved
        buttons.draw(c)

        // Win Overlay
        if (hasWon && !keepPlaying) {
            Ui.fill.color = 0xCC0F1226.toInt()
            c.drawRect(boardRect, Ui.fill)
            Ui.textCenter(c, "You Win!", boardRect.centerX(), boardRect.centerY() - Ui.dp(40f), Ui.dp(36f), 0xFFE9C46A.toInt(), true)
            keepPlayingBtn.visible = true
            keepPlayingBtn.draw(c)
        } else {
            keepPlayingBtn.visible = false
        }

        // Game Over Overlay
        if (gameOver) {
            Ui.fill.color = 0xDD0F1226.toInt()
            c.drawRect(boardRect, Ui.fill)
            Ui.textCenter(c, "Game Over", boardRect.centerX(), boardRect.centerY() - Ui.dp(20f), Ui.dp(36f), 0xFFE76F51.toInt(), true)
            Ui.textCenter(c, "Tap anywhere to restart", boardRect.centerX(), boardRect.centerY() + Ui.dp(25f), Ui.dp(14f), Ui.MUTED, false)
        }
    }
}
