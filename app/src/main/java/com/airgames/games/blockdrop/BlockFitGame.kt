// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.blockdrop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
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

    // JuiceKit & Stats
    private val floatingTexts = FloatingTextPool(24)
    private val hitStop = HitStop()
    private val boardBumpSpring = SpringValue(0f, stiffness = 360f, damping = 18f)
    private val scoreSpring = SpringValue(1f, stiffness = 320f, damping = 16f)
    private val nextSpring = SpringValue(1f, stiffness = 300f, damping = 15f)
    private var roundStartMs = System.currentTimeMillis()
    private var resultRecorded = false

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

    private fun computeDropInterval(lvl: Int): Float =
        maxOf(0.07f, (0.6f - (lvl - 1) * 0.05f) / Progression.speedMult)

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
        dropInterval = computeDropInterval(1)
        dropTimer = 0f
        hitStop.reset()
        floatingTexts.clear()
        boardBumpSpring.snap(0f)
        scoreSpring.snap(1f)
        nextSpring.snap(1f)
        roundStartMs = System.currentTimeMillis()
        resultRecorded = false
        SoundEngine.setIntensity(0.25f)
        spawnPiece()
        startLoop()
    }

    private fun spawnPiece() {
        curPiece = nextPiece
        nextPiece = Random.nextInt(7)
        curRot = 0
        curX = 3
        curY = 0
        nextSpring.value = 1.24f
        if (!isValidPosition(curPiece, curRot, curX, curY)) {
            gameOver()
        }
    }

    private fun gameOver() {
        if (isGameOver) return
        isGameOver = true
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("blockdrop_best", bestScore).apply()
        }
        if (!resultRecorded) {
            resultRecorded = true
            val won = linesClearedTotal >= 5 || score >= 600
            val durationSec = ((System.currentTimeMillis() - roundStartMs) / 1000L).coerceAtLeast(1L)
            GameStats.recordResult(
                gameId = INFO.id,
                score = score,
                won = won,
                durationSec = durationSec,
                difficulty = Progression.difficulty,
                category = INFO.category
            )
            Progression.awardGame(score, bonusCoins = linesClearedTotal * 2)
        }
        hitStop.trigger(0.09f)
        SoundEngine.lose()
        SoundEngine.hit()
        SoundEngine.haptic(app, heavy = true)
        val cx = if (cellSize > 0f) boardLeft + cellSize * BOARD_W * 0.5f else width * 0.5f
        val cy = if (cellSize > 0f) boardTop + cellSize * BOARD_H * 0.45f else height * 0.45f
        floatingTexts.spawn(cx, cy, "STACKED OUT!", 0xFFFF477E.toInt(), 1.3f, 1.1f)
        invalidate()
    }

    private fun updateIntensity() {
        var topRow = BOARD_H
        for (r in 0 until BOARD_H) {
            for (c in 0 until BOARD_W) {
                if (board[r][c] != 0) {
                    topRow = r
                    break
                }
            }
            if (topRow < BOARD_H) break
        }
        val fillFrac = (BOARD_H - topRow).toFloat() / BOARD_H.toFloat()
        SoundEngine.setIntensity((0.25f + fillFrac * 0.75f).coerceIn(0.25f, 1f))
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

    private fun mergePiece(fromHardDrop: Boolean = false) {
        val shape = SHAPES[curPiece][curRot]
        for (i in 0..3) {
            val bx = curX + shape[i][0]
            val by = curY + shape[i][1]
            if (by >= 0 && by < BOARD_H && bx >= 0 && bx < BOARD_W) {
                board[by][bx] = curPiece + 1
            }
        }
        boardBumpSpring.impulse(if (fromHardDrop) Ui.dp(120f) else Ui.dp(50f))
        val cleared = clearLines()
        if (cleared == 0) {
            if (fromHardDrop) {
                hitStop.trigger(0.035f)
                SoundEngine.hit()
                SoundEngine.haptic(app, heavy = true)
            } else {
                SoundEngine.clink()
                SoundEngine.haptic(app, heavy = false)
            }
        }
        updateIntensity()
        spawnPiece()
    }

    private fun clearLines(): Int {
        var linesCleared = 0
        var clearedRowSum = 0f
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
                clearedRowSum += r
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
            val prevLevel = level
            linesClearedTotal += linesCleared
            level = 1 + linesClearedTotal / 5
            dropInterval = computeDropInterval(level)

            val pts = when (linesCleared) {
                1 -> 100 * level
                2 -> 300 * level
                3 -> 500 * level
                else -> 800 * level
            }
            score += pts
            if (score > bestScore) {
                bestScore = score
                prefs.edit().putInt("blockdrop_best", bestScore).apply()
            }

            scoreSpring.value = 1.28f
            hitStop.trigger((0.05f + linesCleared * 0.018f).coerceAtMost(0.115f))
            SoundEngine.merge(linesCleared)
            SoundEngine.perfect(linesCleared)
            if (linesCleared >= 3) SoundEngine.cheer()
            SoundEngine.haptic(app, heavy = true)

            val cx = boardLeft + cellSize * BOARD_W * 0.5f
            val cy = boardTop + (clearedRowSum / linesCleared) * cellSize
            val label = when (linesCleared) {
                1 -> "+$pts"
                2 -> "DOUBLE! +$pts"
                3 -> "TRIPLE! +$pts"
                else -> "QUAD CLEAR! +$pts"
            }
            val color = when {
                linesCleared >= 4 -> 0xFFFFD166.toInt()
                linesCleared >= 2 -> 0xFF4CC9F0.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            floatingTexts.spawn(cx, cy, label, color, 1.0f + linesCleared * 0.14f, 0.95f)
            if (level > prevLevel) {
                floatingTexts.spawn(cx, boardTop + Ui.dp(28f), "LEVEL $level!", 0xFF00F0F0.toInt(), 1.25f, 1.0f)
            }
        }
        return linesCleared
    }

    private fun hardDrop() {
        if (isGameOver) return
        var dist = 0
        while (isValidPosition(curPiece, curRot, curX, curY + dist + 1)) {
            dist++
        }
        curY += dist
        score += dist * 2
        if (dist >= 4) {
            floatingTexts.spawn(
                boardLeft + (curX + 1.5f) * cellSize,
                boardTop + curY * cellSize,
                "+${dist * 2}",
                0xFF9AA3C7.toInt(),
                0.85f,
                0.55f
            )
        }
        mergePiece(fromHardDrop = true)
        invalidate()
    }

    private fun moveLeft() {
        if (!isGameOver && isValidPosition(curPiece, curRot, curX - 1, curY)) {
            curX--
            SoundEngine.click()
            invalidate()
        }
    }

    private fun moveRight() {
        if (!isGameOver && isValidPosition(curPiece, curRot, curX + 1, curY)) {
            curX++
            SoundEngine.click()
            invalidate()
        }
    }

    private fun rotatePiece() {
        if (isGameOver) return
        val newRot = (curRot + 1) % 4
        var rotated = false
        if (isValidPosition(curPiece, newRot, curX, curY)) {
            curRot = newRot
            rotated = true
        } else if (isValidPosition(curPiece, newRot, curX - 1, curY)) {
            curX -= 1
            curRot = newRot
            rotated = true
        } else if (isValidPosition(curPiece, newRot, curX + 1, curY)) {
            curX += 1
            curRot = newRot
            rotated = true
        } else if (isValidPosition(curPiece, newRot, curX, curY - 1)) {
            curY -= 1
            curRot = newRot
            rotated = true
        }
        if (rotated) {
            SoundEngine.flip()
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

        val isShort = h < Ui.dp(500f)
        boardTop = Ui.dp(if (isShort) 52f else 62f)
        val btnH = Ui.dp(if (isShort) 42f else 54f)
        val btnBottomPad = Ui.dp(if (isShort) 10f else 18f)
        val btnY = h - btnBottomPad - btnH

        val maxBoardH = (btnY - Ui.dp(10f) - boardTop).coerceAtLeast(Ui.dp(100f))
        val maxBoardW = minOf(w * 0.72f, (w - Ui.dp(168f)).coerceAtLeast(Ui.dp(100f)))

        cellSize = minOf(maxBoardW / BOARD_W, maxBoardH / BOARD_H)
        val totalBoardW = cellSize * BOARD_W
        boardLeft = (w - totalBoardW) / 2f

        backBtn.rect.set(Ui.dp(12f), Ui.dp(10f), Ui.dp(52f), Ui.dp(50f))

        buttonSet.clear()
        val totalW = w - Ui.dp(24f)
        val gap = Ui.dp(8f)
        val btnW = (totalW - gap * 3) / 4f

        var bx = Ui.dp(12f)
        val bLeft = buttonSet.add(Button("◀", 0xFF2B2553.toInt(), null) { moveLeft() })
        bLeft.rect.set(bx, btnY, bx + btnW, btnY + btnH)
        bx += btnW + gap
        val bRot = buttonSet.add(Button("↻", 0xFF2B2553.toInt(), null) { rotatePiece() })
        bRot.rect.set(bx, btnY, bx + btnW, btnY + btnH)
        bx += btnW + gap
        val bDown = buttonSet.add(Button("▼", 0xFF2B2553.toInt(), null) { softDrop() })
        bDown.rect.set(bx, btnY, bx + btnW, btnY + btnH)
        bx += btnW + gap
        val bDrop = buttonSet.add(Button("⚡", 0xFF3A0CA3.toInt(), null) { hardDrop() })
        bDrop.rect.set(bx, btnY, bx + btnW, btnY + btnH)

        val cardW = minOf(w * 0.8f, Ui.dp(340f))
        val cardH = minOf(Ui.dp(220f), h - Ui.dp(36f))
        val cardX = (w - cardW) / 2f
        val cardY = (h - cardH) / 2f
        restartBtn.rect.set(cardX + Ui.dp(20f), cardY + cardH - Ui.dp(62f), cardX + cardW - Ui.dp(20f), cardY + cardH - Ui.dp(16f))
    }

    override fun update(dt: Float) {
        floatingTexts.update(dt)
        boardBumpSpring.update(dt)
        scoreSpring.update(dt)
        nextSpring.update(dt)
        if (hitStop.update(dt)) return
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
            if (backBtn.rect.contains(e.x, e.y) || (e.x < Ui.dp(60f) && e.y < Ui.dp(60f))) {
                app.back()
                return true
            }

            if (isGameOver) {
                if (restartBtn.rect.contains(e.x, e.y)) {
                    SoundEngine.tap()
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

        Ui.textLeft(c, "Block Fit", Ui.dp(60f), Ui.dp(24f), Ui.dp(20f), Ui.TEXT, true)
        val sScale = scoreSpring.value.coerceIn(0.9f, 1.35f)
        c.save()
        c.scale(sScale, sScale, Ui.dp(95f), Ui.dp(44f))
        Ui.textLeft(c, "SCORE: $score", Ui.dp(60f), Ui.dp(44f), Ui.dp(12f), Ui.MUTED, false)
        c.restore()
        Ui.textLeft(c, "BEST: $bestScore", width - Ui.dp(115f), Ui.dp(24f), Ui.dp(12f), Ui.MUTED, false)
        Ui.textLeft(c, "LVL: $level · ${Progression.diffName}", width - Ui.dp(115f), Ui.dp(44f), Ui.dp(12f), Ui.ACCENT, true)

        val previewX = width - Ui.dp(75f)
        val previewY = Ui.dp(65f)
        val nScale = nextSpring.value.coerceIn(0.9f, 1.3f)
        c.save()
        c.scale(nScale, nScale, previewX + Ui.dp(30f), previewY + Ui.dp(30f))
        rectF.set(previewX, previewY, previewX + Ui.dp(60f), previewY + Ui.dp(60f))
        Ui.roundRect(c, rectF, Ui.dp(8f), 0xFF1B1736.toInt())
        Ui.textCenter(c, "NEXT", previewX + Ui.dp(30f), previewY + Ui.dp(12f), Ui.dp(10f), Ui.MUTED, true)
        
        val nShape = SHAPES[nextPiece][0]
        val nColor = COLORS[nextPiece]
        blockPaint.color = nColor
        val miniCell = Ui.dp(10f)
        for (i in 0..3) {
            val nx = previewX + Ui.dp(15f) + nShape[i][0] * miniCell
            val ny = previewY + Ui.dp(24f) + nShape[i][1] * miniCell
            rectF.set(nx + 1f, ny + 1f, nx + miniCell - 1f, ny + miniCell - 1f)
            Ui.roundRect(c, rectF, Ui.dp(2f), nColor)
        }
        c.restore()

        val totalBoardW = cellSize * BOARD_W
        val totalBoardH = cellSize * BOARD_H
        val bumpY = boardBumpSpring.value.coerceIn(-Ui.dp(10f), Ui.dp(12f))
        c.save()
        c.translate(0f, bumpY)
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
        c.restore()

        buttonSet.draw(c)

        backBtn.draw(c)

        floatingTexts.draw(c, Ui.dp(18f))

        if (isGameOver) {
            rectF.set(0f, 0f, width.toFloat(), height.toFloat())
            blockPaint.color = 0xAA0D0B1E.toInt()
            c.drawRect(rectF, blockPaint)

            val cardW = minOf(width * 0.8f, Ui.dp(340f))
            val cardH = minOf(Ui.dp(220f), height - Ui.dp(36f))
            val cardX = (width - cardW) / 2f
            val cardY = (height - cardH) / 2f
            rectF.set(cardX, cardY, cardX + cardW, cardY + cardH)
            Ui.roundRect(c, rectF, Ui.dp(16f), 0xFF1B1736.toInt())

            Ui.textCenter(c, "GAME OVER", width / 2f, cardY + Ui.dp(35f), Ui.dp(22f), 0xFFFF477E.toInt(), true)
            Ui.textCenter(c, "Final Score: $score", width / 2f, cardY + Ui.dp(75f), Ui.dp(16f), Ui.TEXT, false)
            Ui.textCenter(c, "Best Score: $bestScore", width / 2f, cardY + Ui.dp(100f), Ui.dp(14f), Ui.MUTED, false)

            restartBtn.draw(c)
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
