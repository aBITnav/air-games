// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.bubbleshoot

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
import kotlin.math.*
import kotlin.random.Random

class BubblePopGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "bubbleshoot",
            name = "Bubble Pop",
            tagline = "Aim, match 3 & clear orbs",
            color = 0xFF4361EE.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> BubblePopGame(app, session) }

        private val COLORS = intArrayOf(
            0xFFEF476F.toInt(), // Red/Pink
            0xFFFFD166.toInt(), // Yellow
            0xFF06D6A0.toInt(), // Green
            0xFF118AB2.toInt(), // Blue
            0xFF9b5de5.toInt()  // Purple
        )
    }

    private val prefs = app.context.getSharedPreferences("airgames_scores", 0)
    private var bestScore = prefs.getInt("bubbleshoot_best", 0)

    private var score = 0
    private var level = 1
    private var gameOver = false
    private var shotsSinceRow = 0
    private val SHOTS_PER_ROW = 7

    // Grid config: 8 columns, multiple rows
    private val cols = 8
    private val rows = 12
    private var bubbleRadius = 24f
    private var gridStartX = 0f
    private var gridStartY = 0f

    // Grid storage: -1 = empty, 0..4 = color index
    private val grid = Array(rows) { IntArray(cols) { -1 } }

    // Current shooter bubble & next bubble
    private var currentX = 0f
    private var currentY = 0f
    private var currentColor = 0
    private var nextColor = 0

    // Flying bubble state
    private var flying = false
    private var flyX = 0f
    private var flyY = 0f
    private var flyVx = 0f
    private var flyVy = 0f
    private var flyColor = 0

    // Aiming touch state
    private var aimAngle = -PI.toFloat() / 2f
    private var isDragging = false

    // Particles
    private class PopParticle(var x: Float, var y: Float, var vx: Float, var vy: Float, var color: Int, var alpha: Float, var life: Float)
    private val particles = ArrayList<PopParticle>()

    // Floating text notifications (e.g. "+300 DROP!")
    private class FloatingText(var text: String, var x: Float, var y: Float, var alpha: Float, var vy: Float)
    private val floatTexts = ArrayList<FloatingText>()

    // UI Buttons
    private val buttons = ButtonSet()
    private val backBtn = Button("‹", 0x33FFFFFF.toInt(), null) { app.back() }
    private val restartBtn = Button("Play Again", 0xFF4361EE.toInt(), null) { resetGame() }

    // Reusable paints / rects for zero-alloc draw
    private val paintCircle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = 0x44FFFFFF.toInt()
    }
    private val paintHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x66FFFFFF.toInt() }
    private val paintDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x88FFFFFF.toInt() }
    private val dotRect = RectF()

    init {
        resetGame()
    }

    private fun resetGame() {
        score = 0
        level = 1
        gameOver = false
        shotsSinceRow = 0
        particles.clear()
        floatTexts.clear()
        
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                grid[r][c] = -1
            }
        }

        // Spawn initial 4 rows of bubbles
        for (r in 0 until 4) {
            for (c in 0 until cols) {
                grid[r][c] = Random.nextInt(COLORS.size)
            }
        }

        currentColor = Random.nextInt(COLORS.size)
        nextColor = Random.nextInt(COLORS.size)
        flying = false
        isDragging = false
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val usableW = w.toFloat()
        bubbleRadius = usableW / (cols.toFloat() * 2f + 1f)
        gridStartX = (usableW - (cols * bubbleRadius * 2f)) / 2f + bubbleRadius
        gridStartY = Ui.dp(60f)

        currentX = w / 2f
        currentY = h.toFloat() - Ui.dp(80f)

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))

        restartBtn.rect.set(w / 2f - Ui.dp(90f), h / 2f + Ui.dp(40f), w / 2f + Ui.dp(90f), h / 2f + Ui.dp(100f))
        buttons.clear()
        buttons.add(backBtn)
    }

    override fun update(dt: Float) {
        if (destroyed) return

        // Update flying bubble
        if (flying) {
            val speed = bubbleRadius * 35f
            flyX += flyVx * speed * dt
            flyY += flyVy * speed * dt

            // Wall bounce
            val leftBound = gridStartX - bubbleRadius
            val rightBound = gridStartX + (cols - 1) * bubbleRadius * 2f + bubbleRadius
            if (flyX < leftBound) {
                flyX = leftBound
                flyVx = -flyVx
            } else if (flyX > rightBound) {
                flyX = rightBound
                flyVx = -flyVx
            }

            // Top bound or collision with existing grid bubbles
            if (flyY <= gridStartY + bubbleRadius) {
                snapFlyingBubble()
            } else {
                // Check collision with grid bubbles
                if (checkGridCollision()) {
                    snapFlyingBubble()
                }
            }
        }

        // Update particles
        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.alpha -= dt * 2f
            p.life -= dt
            if (p.alpha <= 0f || p.life <= 0f) {
                pIter.remove()
            }
        }

        // Update floating texts
        val tIter = floatTexts.iterator()
        while (tIter.hasNext()) {
            val t = tIter.next()
            t.y += t.vy * dt
            t.alpha -= dt * 1.5f
            if (t.alpha <= 0f) {
                tIter.remove()
            }
        }

        if (gameOver) {
            stopLoop()
        }
        invalidate()
    }

    private fun checkGridCollision(): Boolean {
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c] != -1) {
                    val bx = getBubbleX(r, c)
                    val by = getBubbleY(r, c)
                    val dx = flyX - bx
                    val dy = flyY - by
                    val dist = sqrt(dx * dx + dy * dy)
                    if (dist <= bubbleRadius * 1.8f) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun snapFlyingBubble() {
        flying = false
        // Find nearest empty grid cell
        var bestR = 0
        var bestC = 0
        var minDist = Float.MAX_VALUE

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c] == -1) {
                    val bx = getBubbleX(r, c)
                    val by = getBubbleY(r, c)
                    val dx = flyX - bx
                    val dy = flyY - by
                    val dist = dx * dx + dy * dy
                    if (dist < minDist) {
                        minDist = dist
                        bestR = r
                        bestC = c
                    }
                }
            }
        }

        grid[bestR][bestC] = flyColor
        checkMatchesAndDrops(bestR, bestC)

        // Check danger line (bottom rows)
        for (c in 0 until cols) {
            if (grid[rows - 2][c] != -1) {
                gameOver = true
                if (score > bestScore) {
                    bestScore = score
                    prefs.edit().putInt("bubbleshoot_best", bestScore).apply()
                }
                break
            }
        }

        // Check win / clear board
        var hasBubbles = false
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c] != -1) hasBubbles = true
            }
        }
        if (!hasBubbles) {
            level++
            score += 1000 * level
            // Reset with more rows
            for (r in 0 until min(4 + level, rows - 4)) {
                for (c in 0 until cols) {
                    grid[r][c] = Random.nextInt(COLORS.size)
                }
            }
        }

        currentColor = nextColor
        nextColor = Random.nextInt(COLORS.size)

        shotsSinceRow++
        if (shotsSinceRow >= SHOTS_PER_ROW) {
            shotsSinceRow = 0
            shiftRowsDown()
        }
    }

    private fun shiftRowsDown() {
        // Move all rows down by 1
        for (r in rows - 1 downTo 1) {
            for (c in 0 until cols) {
                grid[r][c] = grid[r - 1][c]
            }
        }
        // Top row gets new random bubbles
        for (c in 0 until cols) {
            grid[0][c] = Random.nextInt(COLORS.size)
        }
    }

    private fun checkMatchesAndDrops(startR: Int, startC: Int) {
        val targetColor = grid[startR][startC]
        if (targetColor == -1) return

        // Find connected components of same color using BFS/DFS
        val visited = Array(rows) { BooleanArray(cols) }
        val matched = ArrayList<Pair<Int, Int>>()
        val queue = ArrayList<Pair<Int, Int>>()

        queue.add(Pair(startR, startC))
        visited[startR][startC] = true

        while (queue.isNotEmpty()) {
            val (r, c) = queue.removeAt(0)
            matched.add(Pair(r, c))

            for (n in getNeighbors(r, c)) {
                val nr = n.first
                val nc = n.second
                if (nr in 0 until rows && nc in 0 until cols && !visited[nr][nc]) {
                    if (grid[nr][nc] == targetColor) {
                        visited[nr][nc] = true
                        queue.add(Pair(nr, nc))
                    }
                }
            }
        }

        if (matched.size >= 3) {
            score += matched.size * 50
            for (m in matched) {
                val r = m.first
                val c = m.second
                val bx = getBubbleX(r, c)
                val by = getBubbleY(r, c)
                grid[r][c] = -1
                addPopParticles(bx, by, COLORS[targetColor])
            }

            // Check floating disconnected bubbles
            checkFloatingDrops()
        }
    }

    private fun checkFloatingDrops() {
        val visited = Array(rows) { BooleanArray(cols) }
        val queue = ArrayList<Pair<Int, Int>>()

        // All connected to top row (r=0) are anchored
        for (c in 0 until cols) {
            if (grid[0][c] != -1 && !visited[0][c]) {
                visited[0][c] = true
                queue.add(Pair(0, c))
            }
        }

        while (queue.isNotEmpty()) {
            val (r, c) = queue.removeAt(0)
            for (n in getNeighbors(r, c)) {
                val nr = n.first
                val nc = n.second
                if (nr in 0 until rows && nc in 0 until cols && !visited[nr][nc] && grid[nr][nc] != -1) {
                    visited[nr][nc] = true
                    queue.add(Pair(nr, nc))
                }
            }
        }

        // Any bubble not visited is floating and should drop!
        var droppedCount = 0
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c] != -1 && !visited[r][c]) {
                    val bx = getBubbleX(r, c)
                    val by = getBubbleY(r, c)
                    val colIdx = grid[r][c]
                    grid[r][c] = -1
                    droppedCount++
                    score += 100
                    addPopParticles(bx, by, COLORS[colIdx])
                }
            }
        }

        if (droppedCount > 0) {
            floatTexts.add(FloatingText("+${droppedCount * 100} DROP!", width / 2f, gridStartY + 100f, 1f, -40f))
        }
    }

    private fun getNeighbors(r: Int, c: Int): ArrayList<Pair<Int, Int>> {
        val list = ArrayList<Pair<Int, Int>>()
        val offset = if (r % 2 == 1) 1 else 0
        
        // Standard hex directions
        val dirsEven = arrayOf(
            Pair(-1, -1), Pair(-1, 0),
            Pair(0, -1), Pair(0, 1),
            Pair(1, -1), Pair(1, 0)
        )
        val dirsOdd = arrayOf(
            Pair(-1, 0), Pair(-1, 1),
            Pair(0, -1), Pair(0, 1),
            Pair(1, 0), Pair(1, 1)
        )
        val dirs = if (r % 2 == 1) dirsOdd else dirsEven

        for (d in dirs) {
            list.add(Pair(r + d.first, c + d.second))
        }
        return list
    }

    private fun getBubbleX(r: Int, c: Int): Float {
        val rowOffset = if (r % 2 == 1) bubbleRadius else 0f
        return gridStartX + c * (bubbleRadius * 2f) + rowOffset
    }

    private fun getBubbleY(r: Int, c: Int): Float {
        return gridStartY + r * (bubbleRadius * 1.732f)
    }

    private fun addPopParticles(x: Float, y: Float, color: Int) {
        for (i in 0 until 8) {
            val angle = Random.nextFloat() * 2f * PI.toFloat()
            val speed = Random.nextFloat() * 150f + 50f
            particles.add(PopParticle(x, y, cos(angle) * speed, sin(angle) * speed, color, 1f, 0.6f))
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (gameOver) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                if (restartBtn.rect.contains(e.x, e.y)) {
                    resetGame()
                }
            }
            return true
        }

        when (e.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (e.y < currentY - 50f) {
                    isDragging = true
                    val dx = e.x - currentX
                    val dy = e.y - currentY
                    aimAngle = atan2(dy, dx)
                    // Clamp angle upwards
                    if (aimAngle > -0.1f) aimAngle = -0.1f
                    if (aimAngle < -PI.toFloat() + 0.1f) aimAngle = -PI.toFloat() + 0.1f
                }
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging && !flying) {
                    isDragging = false
                    flying = true
                    flyX = currentX
                    flyY = currentY
                    flyVx = cos(aimAngle)
                    flyVy = sin(aimAngle)
                    flyColor = currentColor
                }
            }
        }
        return true
    }

    override fun draw(c: Canvas) {
        // Background
        c.drawColor(0xFF0F172A.toInt())

        // Draw grid bubbles
        for (r in 0 until rows) {
            for (cIdx in 0 until cols) {
                val col = grid[r][cIdx]
                if (col != -1) {
                    val bx = getBubbleX(r, cIdx)
                    val by = getBubbleY(r, cIdx)
                    drawBubble(c, bx, by, COLORS[col])
                }
            }
        }

        // Draw trajectory dots if aiming
        if (isDragging && !flying) {
            drawTrajectory(c)
        }

        // Draw current shooter bubble
        drawBubble(c, currentX, currentY, COLORS[currentColor])

        // Draw HUD bottom panel
        Ui.roundRect(c, RectF(0f, height - Ui.dp(70f), width.toFloat(), height.toFloat()), 0f, 0xFF1E293B.toInt())
        Ui.textLeft(c, "SCORE: $score", Ui.dp(16f), height - Ui.dp(35f), 16f, Ui.TEXT, true)
        Ui.textLeft(c, "BEST: $bestScore", Ui.dp(150f), height - Ui.dp(35f), 14f, Ui.MUTED, false)
        
        // Next bubble preview
        Ui.textLeft(c, "NEXT:", width - Ui.dp(110f), height - Ui.dp(35f), 14f, Ui.MUTED, false)
        drawBubble(c, width - Ui.dp(40f), height - Ui.dp(35f), COLORS[nextColor], bubbleRadius * 0.75f)

        // Draw particles
        for (p in particles) {
            paintCircle.color = p.color
            paintCircle.alpha = (p.alpha * 255).toInt().coerceIn(0, 255)
            c.drawCircle(p.x, p.y, bubbleRadius * 0.3f, paintCircle)
        }

        // Draw floating texts
        for (ft in floatTexts) {
            Ui.textCenter(c, ft.text, ft.x, ft.y, 18f, 0xFFFFD166.toInt(), true)
        }

        // Top back button
        buttons.draw(c)
        Ui.textCenter(c, "‹", backBtn.rect.centerX(), backBtn.rect.centerY() + 2f, 24f, Ui.TEXT, true)

        // Game Over overlay
        if (gameOver) {
            Ui.roundRect(c, RectF(0f, 0f, width.toFloat(), height.toFloat()), 0f, 0xCC000000.toInt())
            Ui.textCenter(c, "GAME OVER", width / 2f, height / 2f - Ui.dp(40f), 32f, 0xFFEF476F.toInt(), true)
            Ui.textCenter(c, "Final Score: $score", width / 2f, height / 2f, 18f, Ui.TEXT, true)
            restartBtn.draw(c)
            Ui.textCenter(c, "Play Again", restartBtn.rect.centerX(), restartBtn.rect.centerY(), 16f, Ui.TEXT, true)
        }
    }

    private fun drawBubble(c: Canvas, x: Float, y: Float, colorInt: Int, radius: Float = bubbleRadius) {
        paintCircle.color = colorInt
        c.drawCircle(x, y, radius, paintCircle)
        c.drawCircle(x, y, radius, paintStroke)
        // Glossy highlight reflection
        c.drawCircle(x - radius * 0.35f, y - radius * 0.35f, radius * 0.25f, paintHighlight)
    }

    private fun drawTrajectory(c: Canvas) {
        var rx = currentX
        var ry = currentY
        var rvx = cos(aimAngle)
        var rvy = sin(aimAngle)

        val leftBound = gridStartX - bubbleRadius
        val rightBound = gridStartX + (cols - 1) * bubbleRadius * 2f + bubbleRadius

        for (i in 0 until 6) {
            rx += rvx * 30f
            ry += rvy * 30f

            if (rx < leftBound) {
                rx = leftBound
                rvx = -rvx
            } else if (rx > rightBound) {
                rx = rightBound
                rvx = -rvx
            }

            if (ry <= gridStartY) break

            dotRect.set(rx - 4f, ry - 4f, rx + 4f, ry + 4f)
            c.drawRect(dotRect, paintDot)
        }
    }
}
