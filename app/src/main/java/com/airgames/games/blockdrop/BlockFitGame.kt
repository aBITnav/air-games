// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.blockdrop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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

class BlockFitGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "blockdrop",
            name = "Block Fit",
            tagline = "Rotate, drop & clear lines",
            color = 0xFF3A0CA3.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Classic"
        ) { app, session -> BlockFitGame(app, session) }

        private const val BOARD_W = 10
        private const val BOARD_H = 20

        // Tetrominoes: I, O, T, S, Z, J, L
        private val SHAPES = arrayOf(
            // I shape
            arrayOf(
                arrayOf(intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(3,1)),
                arrayOf(intArrayOf(2,0), intArrayOf(2,1), intArrayOf(2,2), intArrayOf(2,3)),
                arrayOf(intArrayOf(0,2), intArrayOf(1,2), intArrayOf(2,2), intArrayOf(3,2)),
                arrayOf(intArrayOf(1,0), intArrayOf(1,1), intArrayOf(1,2), intArrayOf(1,3))
            ),
            // O shape
            arrayOf(
                arrayOf(intArrayOf(1,0), intArrayOf(2,0), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(2,0), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(2,0), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(2,0), intArrayOf(1,1), intArrayOf(2,1))
            ),
            // T shape
            arrayOf(
                arrayOf(intArrayOf(1,0), intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(1,2)),
                arrayOf(intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(1,2)),
                arrayOf(intArrayOf(1,0), intArrayOf(0,1), intArrayOf(1,1), intArrayOf(1,2))
            ),
            // S shape
            arrayOf(
                arrayOf(intArrayOf(1,0), intArrayOf(2,0), intArrayOf(0,1), intArrayOf(1,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(2,2)),
                arrayOf(intArrayOf(1,1), intArrayOf(2,1), intArrayOf(0,2), intArrayOf(1,2)),
                arrayOf(intArrayOf(0,0), intArrayOf(0,1), intArrayOf(1,1), intArrayOf(1,2))
            ),
            // Z shape
            arrayOf(
                arrayOf(intArrayOf(0,0), intArrayOf(1,0), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(2,0), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(1,2)),
                arrayOf(intArrayOf(0,1), intArrayOf(1,1), intArrayOf(1,2), intArrayOf(2,2)),
                arrayOf(intArrayOf(1,0), intArrayOf(0,1), intArrayOf(1,1), intArrayOf(0,2))
            ),
            // J shape
            arrayOf(
                arrayOf(intArrayOf(0,0), intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(2,0), intArrayOf(1,1), intArrayOf(1,2)),
                arrayOf(intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(2,2)),
                arrayOf(intArrayOf(1,0), intArrayOf(1,1), intArrayOf(0,2), intArrayOf(1,2))
            ),
            // L shape
            arrayOf(
                arrayOf(intArrayOf(2,0), intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1)),
                arrayOf(intArrayOf(1,0), intArrayOf(1,1), intArrayOf(1,2), intArrayOf(2,2)),
                arrayOf(intArrayOf(0,1), intArrayOf(1,1), intArrayOf(2,1), intArrayOf(0,2)),
                arrayOf(intArrayOf(0,0), intArrayOf(1,0), intArrayOf(1,1), intArrayOf(1,2))
            )
        )

        private val COLORS = intArrayOf(
            0xFF00F0F0.toInt(), // I - Cyan
            0xFFF0F000.toInt(), // O - Yellow
            0xFFA000F0.toInt(), // T - Purple
            0xFF00F000.toInt(), // S - Green
            0xFFF00000.toInt(), // Z - Red
            0xFF0000F0.toInt(), // J - Blue
            0xFFFF7F00.toInt()  // L - Orange
        )
    }

    private val prefs by lazy { app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE) }
    private var bestScore = 0

    // Board state: 0 = empty, 1..7 = piece color index + 1
    private val board = Array(BOARD_H) { IntArray(BOARD_W) }

    // Current piece
    private var curPiece = 0
    private var curRot = 0
    private var curX = 3
    private var curY = 0

    // Next piece
    private var nextPiece = 0

    // Stats
    private var score = 0
    private var linesClearedTotal = 0
    private var level = 1
    private var isGameOver = false

    // Timing
    private var dropTimer = 0f
    private var dropInterval = 0.6f

    // Touch & swipe handling
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var touchStartTime = 0L
    private var hasMoved = false

    // UI Buttons
    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2, null) { app.back() }
    private val restartBtn = Button("Play Again", 0xFF3A0CA3.toInt(), null) { resetGame() }

    // Layout metrics
    private var cellSize = 0f
    private var boardLeft = 0f
    private var boardTop = 0f

    // Paints
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0D0B1E.toInt() }
    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141129.toInt() }
    private val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x15FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }

    private val rectF = RectF()

    init {
        bestScore = prefs.getInt("blockdrop_best", 0)
        nextPiece = Random.nextInt(7)
        resetGame()
    }

    private fun resetGame() {
        for (r in 0 until BOARD_H) {
            for (c in 0 until BOARD_W) {
                board[r][c] = 0
            }
        }
        score = 0
        linesClearedTotal = 0
        level = 1
        isGameOver = false
        dropInterval = 0.6f
        dropTimer = 0f
        spawnPiece()
        startLoop()
    }

    private fun spawnPiece() {
        curPiece = nextPiece
        nextPiece = Random.nextInt(7)
        curRot = 0
        curX = 3
        curY = 0
        if (!isValidPosition(curPiece, curRot, curX, curY)) {
            gameOver()
        }
    }

    private fun gameOver() {
        isGameOver = true
        stopLoop()
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("blockdrop_best", bestScore).apply()
        }
        invalidate()
    }

    private fun isValidPosition(piece: Int, rot: Int, px: Int, py: Int): Boolean {
        val shape = SHAPES[piece][rot]
        for (i in 0..3) {
            val bx = px + shape[i][0]
            val by = py + shape[i][1]
            if (bx < 0 || bx >= BOARD_W || by >= BOARD_H) return false
            if (by >= 0 && board[by][bx] != 0) return false
        }
        return true
    }

    private fun mergePiece() {
        val shape = SHAPES[curPiece][curRot]
        for (i in 0..3) {
            val bx = curX + shape[i][0]
            val by = curY + shape[i][1]
            if (by >= 0 && by < BOARD_H && bx >= 0 && bx < BOARD_W) {
                board[by][bx] = curPiece + 1
            }
        }
        clearLines()
        spawnPiece()
    }

    private fun clearLines() {
        var linesCleared = 0
        var r = BOARD_H - 1
        while (r >= 0) {
            var full = true
            for (c in 0 until BOARD_W) {
                if (board[r][c] == 0) {
                    full = false
                    break
                }
            }
            if (full) {
                linesCleared++
                for (rowToMove in r downTo 1) {
                    for (c in 0 until BOARD_W) {
                        board[rowToMove][c] = board[rowToMove - 1][c]
                    }
                }
                for (c in 0 until BOARD_W) {
                    board[0][c] = 0
                }
            } else {
                r--
            }
        }

        if (linesCleared > 0) {
            linesClearedTotal += linesCleared
            level = 1 + linesClearedTotal / 5
            dropInterval = maxOf(0.1f, 0.6f - (level - 1) * 0.05f)
            
            score += when (linesCleared) {
                1 -> 100 * level
                2 -> 300 * level
                3 -> 500 * level
                else -> 800 * level
            }
            if (score > bestScore) {
                bestScore = score
                prefs.edit().putInt("blockdrop_best", bestScore).apply()
            }
        }
    }

    private fun hardDrop() {
        if (isGameOver) return
        var dist = 0
        while (isValidPosition(curPiece, curRot, curX, curY + dist + 1)) {
            dist++
        }
        curY += dist
        score += dist * 2
        mergePiece()
        invalidate()
    }

    private fun moveLeft() {
        if (!isGameOver && isValidPosition(curPiece, curRot, curX - 1, curY)) {
            curX--
            invalidate()
        }
    }

    private fun moveRight() {
        if (!isGameOver && isValidPosition(curPiece, curRot, curX + 1, curY)) {
            curX++
            invalidate()
        }
    }

    private fun rotatePiece() {
        if (isGameOver) return
        val newRot = (curRot + 1) % 4
        if (isValidPosition(curPiece, newRot, curX, curY)) {
            curRot = newRot
        } else if (isValidPosition(curPiece, newRot, curX - 1, curY)) {
            curX -= 1
            curRot = newRot
        } else if (isValidPosition(curPiece, newRot, curX + 1, curY)) {
            curX += 1
            curRot = newRot
        } else if (isValidPosition(curPiece, newRot, curX, curY - 1)) {
            curY -= 1
            curRot = newRot
        }
        invalidate()
    }

    private fun softDrop() {
        if (isGameOver) return
        if (isValidPosition(curPiece, curRot, curX, curY + 1)) {
            curY++
            score += 1
            invalidate()
        } else {
            mergePiece()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        
        val maxBoardH = h * 0.58f
        val maxBoardW = w * 0.72f
        
        cellSize = minOf(maxBoardW / BOARD_W, maxBoardH / BOARD_H)
        val totalBoardW = cellSize * BOARD_W
        val totalBoardH = cellSize * BOARD_H
        
        boardLeft = (w - totalBoardW) / 2f
        boardTop = Ui.dp(60f)

        buttonSet.clear()
        val btnY = h - Ui.dp(85f)
        val btnH = Ui.dp(55f)
        val totalW = w - Ui.dp(24f)
        val btnW = totalW / 4f - Ui.dp(6f)

        var bx = Ui.dp(12f)
        val bLeft = buttonSet.add(Button("◀", 0xFF2B2553.toInt(), null) { moveLeft() })
        bLeft.rect.set(bx, btnY, bx + btnW, btnY + btnH)
        bx += btnW + Ui.dp(8f)
        val bRot = buttonSet.add(Button("↻", 0xFF2B2553.toInt(), null) { rotatePiece() })
        bRot.rect.set(bx, btnY, bx + btnW, btnY + btnH)
        bx += btnW + Ui.dp(8f)
        val bDown = buttonSet.add(Button("▼", 0xFF2B2553.toInt(), null) { softDrop() })
        bDown.rect.set(bx, btnY, bx + btnW, btnY + btnH)
        bx += btnW + Ui.dp(8f)
        val bDrop = buttonSet.add(Button("⚡", 0xFF3A0CA3.toInt(), null) { hardDrop() })
        bDrop.rect.set(bx, btnY, bx + btnW, btnY + btnH)
    }

    override fun update(dt: Float) {
        if (isGameOver) return
        dropTimer += dt
        if (dropTimer >= dropInterval) {
            dropTimer = 0f
            if (isValidPosition(curPiece, curRot, curX, curY + 1)) {
                curY++
            } else {
                mergePiece()
            }
            invalidate()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttonSet.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            if (e.x < Ui.dp(60f) && e.y < Ui.dp(60f)) {
                app.back()
                return true
            }

            if (isGameOver) {
                val rw = Ui.dp(180f)
                val rh = Ui.dp(50f)
                val rx = (width - rw) / 2f
                val ry = height / 2f + Ui.dp(40f)
                if (e.x >= rx && e.x <= rx + rw && e.y >= ry && e.y <= ry + rh) {
                    resetGame()
                    return true
                }
            }

            touchStartX = e.x
            touchStartY = e.y
            touchStartTime = System.currentTimeMillis()
            hasMoved = false
        } else if (e.action == MotionEvent.ACTION_MOVE) {
            val dx = e.x - touchStartX
            val dy = e.y - touchStartY
            if (abs(dx) > Ui.dp(25f)) {
                if (dx > 0) moveRight() else moveLeft()
                touchStartX = e.x
                hasMoved = true
            } else if (dy > Ui.dp(40f)) {
                softDrop()
                touchStartY = e.y
                hasMoved = true
            }
        } else if (e.action == MotionEvent.ACTION_UP) {
            val dt = System.currentTimeMillis() - touchStartTime
            val dist = abs(e.x - touchStartX) + abs(e.y - touchStartY)
            if (!hasMoved && dt < 250 && dist < Ui.dp(15f)) {
                rotatePiece()
            }
        }
        return true
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        Ui.textLeft(c, "Block Fit", Ui.dp(60f), Ui.dp(28f), 20f, Ui.TEXT, true)
        Ui.textLeft(c, "SCORE: $score", Ui.dp(60f), Ui.dp(48f), 12f, Ui.MUTED, false)
        Ui.textLeft(c, "BEST: $bestScore", width - Ui.dp(110f), Ui.dp(28f), 12f, Ui.MUTED, false)
        Ui.textLeft(c, "LVL: $level", width - Ui.dp(110f), Ui.dp(48f), 12f, Ui.ACCENT, true)

        val previewX = width - Ui.dp(75f)
        val previewY = Ui.dp(65f)
        rectF.set(previewX, previewY, previewX + Ui.dp(60f), previewY + Ui.dp(60f))
        Ui.roundRect(c, rectF, 8f, 0xFF1B1736.toInt())
        Ui.textCenter(c, "NEXT", previewX + Ui.dp(30f), previewY + Ui.dp(12f), 10f, Ui.MUTED, true)
        
        val nShape = SHAPES[nextPiece][0]
        val nColor = COLORS[nextPiece]
        blockPaint.color = nColor
        val miniCell = Ui.dp(10f)
        for (i in 0..3) {
            val nx = previewX + Ui.dp(15f) + nShape[i][0] * miniCell
            val ny = previewY + Ui.dp(24f) + nShape[i][1] * miniCell
            rectF.set(nx + 1f, ny + 1f, nx + miniCell - 1f, ny + miniCell - 1f)
            Ui.roundRect(c, rectF, 2f, nColor)
        }

        val totalBoardW = cellSize * BOARD_W
        val totalBoardH = cellSize * BOARD_H
        rectF.set(boardLeft - 4f, boardTop - 4f, boardLeft + totalBoardW + 4f, boardTop + totalBoardH + 4f)
        Ui.roundRect(c, rectF, 12f, 0xFF1B1736.toInt())
        
        rectF.set(boardLeft, boardTop, boardLeft + totalBoardW, boardTop + totalBoardH)
        c.drawRect(rectF, boardBgPaint)

        for (r in 0..BOARD_H) {
            val y = boardTop + r * cellSize
            c.drawLine(boardLeft, y, boardLeft + totalBoardW, y, gridLinePaint)
        }
        for (col in 0..BOARD_W) {
            val x = boardLeft + col * cellSize
            c.drawLine(x, boardTop, x, boardTop + totalBoardH, gridLinePaint)
        }

        for (r in 0 until BOARD_H) {
            for (col in 0 until BOARD_W) {
                val p = board[r][col]
                if (p > 0) {
                    val color = COLORS[p - 1]
                    val x = boardLeft + col * cellSize
                    val y = boardTop + r * cellSize
                    rectF.set(x + 1f, y + 1f, x + cellSize - 1f, y + cellSize - 1f)
                    Ui.roundRect(c, rectF, 3f, color)
                }
            }
        }

        var ghostY = curY
        while (isValidPosition(curPiece, curRot, curX, ghostY + 1)) {
            ghostY++
        }
        if (ghostY > curY) {
            val gShape = SHAPES[curPiece][curRot]
            val gColor = COLORS[curPiece]
            ghostPaint.color = gColor
            ghostPaint.alpha = 70
            for (i in 0..3) {
                val gx = curX + gShape[i][0]
                val gy = ghostY + gShape[i][1]
                if (gy >= 0) {
                    val x = boardLeft + gx * cellSize
                    val y = boardTop + gy * cellSize
                    rectF.set(x + 2f, y + 2f, x + cellSize - 2f, y + cellSize - 2f)
                    c.drawRoundRect(rectF, 3f, 3f, ghostPaint)
                }
            }
            ghostPaint.alpha = 255
        }

        val shape = SHAPES[curPiece][curRot]
        val curColor = COLORS[curPiece]
        for (i in 0..3) {
            val bx = curX + shape[i][0]
            val by = curY + shape[i][1]
            if (by >= 0) {
                val x = boardLeft + bx * cellSize
                val y = boardTop + by * cellSize
                rectF.set(x + 1f, y + 1f, x + cellSize - 1f, y + cellSize - 1f)
                Ui.roundRect(c, rectF, 3f, curColor)
            }
        }

        buttonSet.draw(c)

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        backBtn.draw(c)

        if (isGameOver) {
            rectF.set(0f, 0f, width.toFloat(), height.toFloat())
            blockPaint.color = 0xAA0D0B1E.toInt()
            c.drawRect(rectF, blockPaint)

            val cardW = width * 0.8f
            val cardH = Ui.dp(220f)
            val cardX = (width - cardW) / 2f
            val cardY = (height - cardH) / 2f
            rectF.set(cardX, cardY, cardX + cardW, cardY + cardH)
            Ui.roundRect(c, rectF, 16f, 0xFF1B1736.toInt())

            Ui.textCenter(c, "GAME OVER", width / 2f, cardY + Ui.dp(35f), 22f, 0xFFFF477E.toInt(), true)
            Ui.textCenter(c, "Final Score: $score", width / 2f, cardY + Ui.dp(75f), 16f, Ui.TEXT, false)
            Ui.textCenter(c, "Best Score: $bestScore", width / 2f, cardY + Ui.dp(100f), 14f, Ui.MUTED, false)

            restartBtn.rect.set(cardX + Ui.dp(20f), cardY + cardH - Ui.dp(65f), cardX + cardW - Ui.dp(20f), cardY + cardH - Ui.dp(17f))
            restartBtn.draw(c)
        }
    }
}
