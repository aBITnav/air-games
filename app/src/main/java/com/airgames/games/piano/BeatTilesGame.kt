// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.piano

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

class BeatTilesGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "piano",
            name = "Beat Tiles",
            tagline = "Tap every falling black tile",
            color = 0xFF212529.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> BeatTilesGame(app, session) }

        private const val COLS = 4
        private const val MAX_ACTIVE_TILES = 12
    }

    private val prefs by lazy { app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE) }
    private var bestScore = 0

    // Tile structure: col (0..3), y (top position in pixels), active (boolean), hit (boolean)
    private val tileCol = IntArray(MAX_ACTIVE_TILES)
    private val tileY = FloatArray(MAX_ACTIVE_TILES)
    private val tileActive = BooleanArray(MAX_ACTIVE_TILES)
    private val tileHit = BooleanArray(MAX_ACTIVE_TILES)

    private var score = 0
    private var streak = 0
    private var maxStreak = 0
    private var speed = 400f // pixels per second
    private var isGameOver = false
    private var spawnTimer = 0f
    private var spawnInterval = 0.6f

    // Visual flash on miss / wrong tap
    private var flashTimer = 0f

    // UI Buttons
    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2, null) { app.back() }
    private val restartBtn = Button("Play Again", 0xFF06D6A0.toInt(), null) { resetGame() }

    // Pre-allocated paints & rects for zero allocations in draw()
    private val laneRects = Array(COLS) { RectF() }
    private val tileRect = RectF()
    private val flashRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0D1117.toInt() }
    private val lanePaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF161B22.toInt() }
    private val lanePaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F242C.toInt() }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF.toInt()
        strokeWidth = 2f
    }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF212529.toInt() }
    private val tileGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00F5D4.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val hitTilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00B4D8.toInt() }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FF3366.toInt() }

    private var boardLeft = 0f
    private var boardTop = 0f
    private var boardRight = 0f
    private var boardBottom = 0f
    private var colWidth = 0f

    init {
        bestScore = prefs.getInt("piano_best", 0)
        resetGame()
    }

    private fun resetGame() {
        score = 0
        streak = 0
        maxStreak = 0
        speed = 450f
        isGameOver = false
        spawnTimer = 0f
        spawnInterval = 0.55f
        flashTimer = 0f

        for (i in 0 until MAX_ACTIVE_TILES) {
            tileActive[i] = false
            tileHit[i] = false
        }
        startLoop()
        updateButtons()
    }

    private fun updateButtons() {
        buttonSet.clear()
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        buttonSet.add(backBtn)

        if (isGameOver) {
            val btnW = Ui.dp(200f)
            val btnH = Ui.dp(56f)
            val bx = (width - btnW) / 2f
            val by = height / 2f + Ui.dp(80f)
            restartBtn.rect.set(bx, by, bx + btnW, by + btnH)
            buttonSet.add(restartBtn)
        }
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        // Compute 4-lane board layout centered horizontally
        val maxBoardW = Ui.dp(440f)
        val boardW = if (w > maxBoardW) maxBoardW else w.toFloat()
        boardLeft = (w - boardW) / 2f
        boardRight = boardLeft + boardW
        boardTop = 0f
        boardBottom = h.toFloat()

        colWidth = boardW / COLS.toFloat()
        for (i in 0 until COLS) {
            laneRects[i].set(boardLeft + i * colWidth, boardTop, boardLeft + (i + 1) * colWidth, boardBottom)
        }
        flashRect.set(0f, 0f, w.toFloat(), h.toFloat())
        updateButtons()
    }

    override fun update(dt: Float) {
        if (isGameOver || width == 0 || height == 0) return

        if (flashTimer > 0f) {
            flashTimer -= dt
        }

        // Ramp speed and spawn rate continuously with score
        speed = 450f + score * 12f
        spawnInterval = max(0.25f, 0.55f - score * 0.005f)

        // Spawn tiles
        spawnTimer += dt
        if (spawnTimer >= spawnInterval) {
            spawnTimer = 0f
            spawnNewTile()
        }

        // Update active tiles
        for (i in 0 until MAX_ACTIVE_TILES) {
            if (tileActive[i]) {
                tileY[i] += speed * dt

                // Check if tile passed bottom without being tapped
                val tileH = colWidth * 1.3f
                if (tileY[i] > boardBottom) {
                    // Missed!
                    gameOver()
                    return
                }
            }
        }
    }

    private fun spawnNewTile() {
        // Find inactive slot
        for (i in 0 until MAX_ACTIVE_TILES) {
            if (!tileActive[i]) {
                var col = Random.nextInt(COLS)
                tileCol[i] = col
                tileY[i] = -colWidth * 1.3f
                tileActive[i] = true
                tileHit[i] = false
                break
            }
        }
    }

    private fun gameOver() {
        isGameOver = true
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("piano_best", bestScore).apply()
        }
        flashTimer = 0.3f
        stopLoop()
        updateButtons()
        invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttonSet.onTouch(e, app)) {
            invalidate()
            return true
        }

        if (isGameOver) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                resetGame()
                invalidate()
                return true
            }
            return false
        }

        if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_POINTER_DOWN) {
            val tx = e.x
            val ty = e.y

            // Ignore taps above gameplay or on back button area
            if (tx < boardLeft || tx > boardRight || ty < boardTop || ty > boardBottom) {
                return false
            }

            // Determine tapped column
            val tappedCol = ((tx - boardLeft) / colWidth).toInt().coerceIn(0, COLS - 1)

            // Check if any active tile in this column is within touchable vertical bounds
            var hitAny = false
            val tileH = colWidth * 1.3f
            for (i in 0 until MAX_ACTIVE_TILES) {
                if (tileActive[i] && tileCol[i] == tappedCol && !tileHit[i]) {
                    val tTop = tileY[i]
                    val tBot = tileY[i] + tileH
                    if (tBot >= boardTop && tTop <= boardBottom) {
                        // Successful hit!
                        tileHit[i] = true
                        tileActive[i] = false
                        score++
                        streak++
                        if (streak > maxStreak) maxStreak = streak
                        hitAny = true
                        break
                    }
                }
            }

            if (!hitAny) {
                // Tapped wrong column or empty space -> instant Game Over
                streak = 0
                gameOver()
            }
            invalidate()
            return true
        }

        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        // 1. Background
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 2. Lanes
        val tileH = colWidth * 1.3f
        for (i in 0 until COLS) {
            val r = laneRects[i]
            val paint = if (i % 2 == 0) lanePaint1 else lanePaint2
            c.drawRect(r, paint)
            if (i > 0) {
                c.drawLine(r.left, boardTop, r.left, boardBottom, dividerPaint)
            }
        }
        c.drawLine(boardRight, boardTop, boardRight, boardBottom, dividerPaint)

        // 3. Falling Tiles
        for (i in 0 until MAX_ACTIVE_TILES) {
            if (tileActive[i]) {
                val col = tileCol[i]
                val l = boardLeft + col * colWidth + 4f
                val t = tileY[i]
                val r = l + colWidth - 8f
                val b = t + tileH - 4f

                tileRect.set(l, t, r, b)
                Ui.roundRect(c, tileRect, 12f, if (tileHit[i]) 0xFF00B4D8.toInt() else 0xFF212529.toInt())
                c.drawRoundRect(tileRect, 12f, 12f, tileGlowPaint)
            }
        }

        // 4. HUD / Score overlay
        Ui.textCenter(c, "$score", width / 2f, Ui.dp(50f), 48f, 0xFFFFFFFF.toInt(), true)
        if (streak > 1) {
            Ui.textCenter(c, "STREAK x$streak", width / 2f, Ui.dp(92f), 18f, 0xFF00F5D4.toInt(), true)
        }

        // Flash overlay on miss
        if (flashTimer > 0f) {
            c.drawRect(flashRect, flashPaint)
        }

        // 5. Game Over Dialog
        if (isGameOver) {
            val cardW = Ui.dp(320f)
            val cardH = Ui.dp(260f)
            val cx = (width - cardW) / 2f
            val cy = (height - cardH) / 2f - Ui.dp(20f)
            tileRect.set(cx, cy, cx + cardW, cy + cardH)
            Ui.roundRect(c, tileRect, 24f, 0xFF161B22.toInt())

            Ui.textCenter(c, "GAME OVER", width / 2f, cy + Ui.dp(45f), 28f, 0xFFFF3366.toInt(), true)
            Ui.textCenter(c, "Score: $score", width / 2f, cy + Ui.dp(95f), 22f, 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, cy + Ui.dp(130f), 18f, 0xFF8B949E.toInt(), false)
            Ui.textCenter(c, "Max Streak: $maxStreak", width / 2f, cy + Ui.dp(160f), 16f, 0xFF00F5D4.toInt(), false)
        }

        // 6. Buttons
        buttonSet.draw(c)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
