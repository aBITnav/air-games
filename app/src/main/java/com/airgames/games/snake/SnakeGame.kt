// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.snake

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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

class SnakeGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "snake",
            name = "Snake",
            tagline = "Classic growing snake arcade",
            color = 0xFF06D6A0.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Classic"
        ) { app, session -> SnakeGame(app, session) }

        private const val GRID_W = 16
        private const val GRID_H = 22
        private const val DIR_UP = 0
        private const val DIR_RIGHT = 1
        private const val DIR_DOWN = 2
        private const val DIR_LEFT = 3
    }

    private val prefs by lazy { app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE) }
    private var bestScore = 0

    // Snake arrays (storing encoded coords: x * 100 + y)
    private val maxSegments = GRID_W * GRID_H
    private val snakeX = IntArray(maxSegments)
    private val snakeY = IntArray(maxSegments)
    private var snakeLength = 4
    private var dir = DIR_RIGHT
    private var nextDir = DIR_RIGHT

    // Food
    private var foodX = 5
    private var foodY = 5
    private var goldX = -1
    private var goldY = -1
    private var goldTimer = 0f

    // Game state
    private var score = 0
    private var isGameOver = false
    private var stepInterval = 0.14f
    private var stepTimer = 0f

    // Touch swipe handling
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var hasSwiped = false

    // UI Buttons
    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2, null) { app.back() }
    private val restartBtn = Button("Play Again", 0xFF06D6A0.toInt(), null) { resetGame() }

    // Pre-allocated drawing objects
    private val boardRect = RectF()
    private val cellRect = RectF()
    private val headPath = Path()
    private val foodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF477E.toInt() }
    private val goldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD166.toInt() }
    private val snakeHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF06D6A0.toInt() }
    private val snakeBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF118AB2.toInt() }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF121824.toInt() }
    private val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { 
        color = 0x15FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private var cellSize = 20f
    private var boardLeft = 0f
    private var boardTop = 0f

    init {
        bestScore = prefs.getInt("snake_best", 0)
        resetGame()
    }

    private fun resetGame() {
        score = 0
        snakeLength = 4
        dir = DIR_RIGHT
        nextDir = DIR_RIGHT
        isGameOver = false
        stepInterval = 0.14f
        stepTimer = 0f
        goldX = -1
        goldY = -1
        goldTimer = 0f

        // Initialize snake in middle
        val startX = GRID_W / 2
        val startY = GRID_H / 2
        for (i in 0 until snakeLength) {
            snakeX[i] = startX - i
            snakeY[i] = startY
        }

        spawnFood()
        buttonSet.clear()
        buttonSet.add(backBtn)
        startLoop()
        invalidate()
    }

    private fun spawnFood() {
        var valid = false
        while (!valid) {
            foodX = Random.nextInt(GRID_W)
            foodY = Random.nextInt(GRID_H)
            valid = true
            for (i in 0 until snakeLength) {
                if (snakeX[i] == foodX && snakeY[i] == foodY) {
                    valid = false
                    break
                }
            }
        }

        // Chance to spawn golden bonus orb
        if (goldX == -1 && Random.nextFloat() < 0.35f && score >= 5) {
            var gValid = false
            while (!gValid) {
                goldX = Random.nextInt(GRID_W)
                goldY = Random.nextInt(GRID_H)
                gValid = true
                if (goldX == foodX && goldY == foodY) gValid = false
                for (i in 0 until snakeLength) {
                    if (snakeX[i] == goldX && snakeY[i] == goldY) {
                        gValid = false
                        break
                    }
                }
            }
            goldTimer = 6.0f // fades after 6s
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(16f)
        val topReserved = Ui.dp(70f)
        val availableW = (w - margin * 2).toFloat()
        val availableH = (h - topReserved - margin).toFloat()

        val cellW = availableW / GRID_W
        val cellH = availableH / GRID_H
        cellSize = kotlin.math.min(cellW, cellH)

        val totalBoardW = cellSize * GRID_W
        val totalBoardH = cellSize * GRID_H
        boardLeft = (w - totalBoardW) / 2f
        boardTop = topReserved + (availableH - totalBoardH) / 2f

        boardRect.set(boardLeft, boardTop, boardLeft + totalBoardW, boardTop + totalBoardH)

        backBtn.rect.set(Ui.dp(16f), Ui.dp(12f), Ui.dp(58f), Ui.dp(54f))
        restartBtn.rect.set((w - Ui.dp(180f)) / 2f, boardTop + totalBoardH + Ui.dp(20f), (w + Ui.dp(180f)) / 2f, boardTop + totalBoardH + Ui.dp(68f))
    }

    override fun update(dt: Float) {
        if (isGameOver) return

        // Update golden timer
        if (goldX != -1) {
            goldTimer -= dt
            if (goldTimer <= 0f) {
                goldX = -1
            }
        }

        stepTimer += dt
        if (stepTimer >= stepInterval) {
            stepTimer = 0f
            dir = nextDir

            // Calculate new head position
            var newX = snakeX[0]
            var newY = snakeY[0]
            when (dir) {
                DIR_UP -> newY--
                DIR_RIGHT -> newX++
                DIR_DOWN -> newY++
                DIR_LEFT -> newX--
            }

            // Wall collision
            if (newX < 0 || newX >= GRID_W || newY < 0 || newY >= GRID_H) {
                triggerGameOver()
                return
            }

            // Self collision
            for (i in 0 until snakeLength) {
                if (snakeX[i] == newX && snakeY[i] == newY) {
                    triggerGameOver()
                    return
                }
            }

            // Move body segments
            for (i in snakeLength - 1 downTo 1) {
                snakeX[i] = snakeX[i - 1]
                snakeY[i] = snakeY[i - 1]
            }
            snakeX[0] = newX
            snakeY[0] = newY

            // Check food collision
            if (newX == foodX && newY == foodY) {
                score += 1
                if (snakeLength < maxSegments) {
                    snakeLength++
                    snakeX[snakeLength - 1] = snakeX[snakeLength - 2]
                    snakeY[snakeLength - 1] = snakeY[snakeLength - 2]
                }
                stepInterval = kotlin.math.max(0.06f, 0.14f - (score * 0.003f))
                spawnFood()
            } else if (newX == goldX && newY == goldY) {
                score += 3
                goldX = -1
                if (snakeLength < maxSegments) {
                    snakeLength++
                    snakeX[snakeLength - 1] = snakeX[snakeLength - 2]
                    snakeY[snakeLength - 1] = snakeY[snakeLength - 2]
                }
            }
        }
        invalidate()
    }

    private fun triggerGameOver() {
        isGameOver = true
        stopLoop()
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("snake_best", bestScore).apply()
        }
        buttonSet.clear()
        buttonSet.add(backBtn)
        buttonSet.add(restartBtn)
        invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttonSet.onTouch(e, app)) return true

        if (isGameOver) {
            if (e.action == MotionEvent.ACTION_UP) {
                resetGame()
                return true
            }
            return true
        }

        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = e.x
                touchStartY = e.y
                hasSwiped = false
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (!hasSwiped) {
                    val dx = e.x - touchStartX
                    val dy = e.y - touchStartY
                    val minSwipe = Ui.dp(24f)
                    if (abs(dx) > minSwipe || abs(dy) > minSwipe) {
                        hasSwiped = true
                        if (abs(dx) > abs(dy)) {
                            if (dx > 0 && dir != DIR_LEFT) nextDir = DIR_RIGHT
                            else if (dx < 0 && dir != DIR_RIGHT) nextDir = DIR_LEFT
                        } else {
                            if (dy > 0 && dir != DIR_UP) nextDir = DIR_DOWN
                            else if (dy < 0 && dir != DIR_DOWN) nextDir = DIR_UP
                        }
                    }
                }
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw HUD score info
        Ui.textLeft(c, "Score: $score", Ui.dp(72f), Ui.dp(32f), Ui.dp(18f), Ui.TEXT, true)
        val bestText = "Best: $bestScore"
        Ui.textLeft(c, bestText, width - Ui.dp(120f), Ui.dp(32f), Ui.dp(16f), Ui.MUTED, false)

        // Draw Board Background
        c.drawRect(boardRect, boardBgPaint)
        Ui.roundRect(c, boardRect, Ui.dp(8f), 0x22FFFFFF.toInt())

        // Draw Grid Lines (subtle)
        for (x in 0..GRID_W) {
            val gx = boardLeft + x * cellSize
            c.drawLine(gx, boardRect.top, gx, boardRect.bottom, gridLinePaint)
        }
        for (y in 0..GRID_H) {
            val gy = boardTop + y * cellSize
            c.drawLine(boardRect.left, gy, boardRect.right, gy, gridLinePaint)
        }

        // Draw Food
        cellRect.set(
            boardLeft + foodX * cellSize + 2f,
            boardTop + foodY * cellSize + 2f,
            boardLeft + (foodX + 1) * cellSize - 2f,
            boardTop + (foodY + 1) * cellSize - 2f
        )
        Ui.roundRect(c, cellRect, cellSize * 0.3f, foodPaint.color)

        // Draw Golden Bonus Orb if active
        if (goldX != -1) {
            cellRect.set(
                boardLeft + goldX * cellSize + 2f,
                boardTop + goldY * cellSize + 2f,
                boardLeft + (goldX + 1) * cellSize - 2f,
                boardTop + (goldY + 1) * cellSize - 2f
            )
            Ui.roundRect(c, cellRect, cellSize * 0.3f, goldPaint.color)
        }

        // Draw Snake Body
        for (i in snakeLength - 1 downTo 1) {
            val sx = snakeX[i]
            val sy = snakeY[i]
            cellRect.set(
                boardLeft + sx * cellSize + 1.5f,
                boardTop + sy * cellSize + 1.5f,
                boardLeft + (sx + 1) * cellSize - 1.5f,
                boardTop + (sy + 1) * cellSize - 1.5f
            )
            val fadeRatio = 1f - (i.toFloat() / snakeLength * 0.5f)
            snakeBodyPaint.alpha = (255 * fadeRatio).toInt()
            Ui.roundRect(c, cellRect, cellSize * 0.25f, snakeBodyPaint.color)
        }

        // Draw Snake Head
        val hx = snakeX[0]
        val hy = snakeY[0]
        cellRect.set(
            boardLeft + hx * cellSize + 1f,
            boardTop + hy * cellSize + 1f,
            boardLeft + (hx + 1) * cellSize - 1f,
            boardTop + (hy + 1) * cellSize - 1f
        )
        Ui.roundRect(c, cellRect, cellSize * 0.35f, snakeHeadPaint.color)

        // Draw Eyes on Head based on direction
        val cx = cellRect.centerX()
        val cy = cellRect.centerY()
        val eyeOffset = cellSize * 0.2f
        val eyeRadius = cellSize * 0.12f
        when (dir) {
            DIR_RIGHT -> {
                c.drawCircle(cx + eyeOffset, cy - eyeOffset, eyeRadius, eyePaint)
                c.drawCircle(cx + eyeOffset, cy + eyeOffset, eyeRadius, eyePaint)
            }
            DIR_LEFT -> {
                c.drawCircle(cx - eyeOffset, cy - eyeOffset, eyeRadius, eyePaint)
                c.drawCircle(cx - eyeOffset, cy - eyeOffset, eyeRadius, eyePaint) // wait, left/right symmetrical
                c.drawCircle(cx - eyeOffset, cy + eyeOffset, eyeRadius, eyePaint)
            }
            DIR_UP -> {
                c.drawCircle(cx - eyeOffset, cy - eyeOffset, eyeRadius, eyePaint)
                c.drawCircle(cx + eyeOffset, cy - eyeOffset, eyeRadius, eyePaint)
            }
            DIR_DOWN -> {
                c.drawCircle(cx - eyeOffset, cy + eyeOffset, eyeRadius, eyePaint)
                c.drawCircle(cx + eyeOffset, cy + eyeOffset, eyeRadius, eyePaint)
            }
        }

        // Game Over Overlay
        if (isGameOver) {
            Ui.roundRect(c, boardRect, Ui.dp(8f), 0xAA0B131E.toInt())
            Ui.textCenter(c, "GAME OVER", width / 2f, boardTop + boardRect.height() * 0.35f, Ui.dp(28f), 0xFFFF477E.toInt(), true)
            Ui.textCenter(c, "Score: $score", width / 2f, boardTop + boardRect.height() * 0.46f, Ui.dp(20f), Ui.TEXT, true)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, boardTop + boardRect.height() * 0.54f, Ui.dp(16f), Ui.MUTED, false)
        }

        // Render buttons
        buttonSet.draw(c)
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
