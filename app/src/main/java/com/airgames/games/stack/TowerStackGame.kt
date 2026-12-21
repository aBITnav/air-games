// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.stack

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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class TowerStackGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "stack",
            name = "Tower Stack",
            tagline = "Slice & stack sky high",
            color = 0xFFF77F00.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> TowerStackGame(app, session) }

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2

        const val INITIAL_WIDTH = 220f
        const val BLOCK_HEIGHT = 45f
        const val TOLERANCE = 6f
    }

    private var state = STATE_MENU
    private var score = 0
    private var bestScore = 0
    private var combo = 0
    private var cameraY = 0f
    private var targetCameraY = 0f

    // Slab sliding state
    private var currentX = 0f
    private var currentWidth = INITIAL_WIDTH
    private var slideSpeed = 220f
    private var slideDir = 1f

    // Stacked blocks list (y, x, w, colorIndex)
    private class StackBlock(var y: Float, var x: Float, var w: Float, var colorIndex: Int)
    private val stack = ArrayList<StackBlock>()

    // Falling slice debris (x, y, w, vx, vy, colorIndex, alpha)
    private class Debris(var x: Float, var y: Float, var w: Float, var vx: Float, var vy: Float, var colorIndex: Int, var alpha: Float)
    private val debrisList = ArrayList<Debris>()

    // Perfect flash / feedback
    private var flashTimer = 0f
    private var flashText = ""

    // UI & Buttons
    private val buttons = ButtonSet()
    private val btnPlay = Button("START STACKING", Ui.ACCENT) { startGame() }
    private val btnRetry = Button("PLAY AGAIN", Ui.ACCENT) { startGame() }
    private val btnMenu = Button("MAIN MENU", Ui.CARD2) { state = STATE_MENU; stopLoop(); app.invalidate() }

    // Reusable paints & paths
    private val pBlock = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pDebris = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f }
    private val rectF = RectF()
    private val pathPoly = Path()

    init {
        buttons.add(btnPlay)
        buttons.add(btnRetry)
        buttons.add(btnMenu)
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return
        val bw = min(w * 0.7f, Ui.dp(280f))
        val bh = Ui.dp(54f)
        val bx = (w - bw) / 2f
        val by = h - Ui.dp(110f)

        btnPlay.rect.set(bx, by, bx + bw, by + bh)
        btnRetry.rect.set(bx, by, bx + bw, by + bh)
        btnMenu.rect.set(bx, by + Ui.dp(64f), bx + bw, by + Ui.dp(64f) + bh)

        if (state == STATE_MENU && stack.isEmpty()) {
            resetGame()
        }
    }

    private fun loadHighScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("stack_best", 0)
    }

    private fun saveHighScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("stack_best", bestScore).apply()
        }
    }

    private fun resetGame() {
        loadHighScore()
        score = 0
        combo = 0
        stack.clear()
        debrisList.clear()
        cameraY = 0f
        targetCameraY = 0f

        val startW = Ui.dp(180f)
        val startX = (width - startW) / 2f
        val startY = height * 0.65f

        // Base block
        stack.add(StackBlock(startY, startX, startW, 0))

        // First moving block
        currentWidth = startW
        currentX = startX - 150f
        slideSpeed = 240f
        slideDir = 1f
    }

    private fun startGame() {
        resetGame()
        state = STATE_PLAYING
        startLoop()
        app.invalidate()
    }

    private fun getBlockColor(index: Int): Int {
        // Pastel / neon shifting gradient up the tower
        val hue = (index * 18f) % 360f
        return android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.75f, 0.95f))
    }

    override fun update(dt: Float) {
        if (state != STATE_PLAYING) return

        // Smooth camera panning
        cameraY += (targetCameraY - cameraY) * min(1f, dt * 8f)

        // Flash timer
        if (flashTimer > 0f) {
            flashTimer -= dt
        }

        // Slide moving block
        currentX += slideSpeed * slideDir * dt
        val minX = width * 0.1f - currentWidth * 0.2f
        val maxX = width * 0.9f - currentWidth * 0.8f
        if (currentX < minX) {
            currentX = minX
            slideDir = 1f
        } else if (currentX > maxX) {
            currentX = maxX
            slideDir = -1f
        }

        // Update debris
        val it = debrisList.iterator()
        while (it.hasNext()) {
            val d = it.next()
            d.x += d.vx * dt
            d.y += d.vy * dt
            d.vy += 800f * dt // gravity
            d.alpha -= dt * 1.2f
            if (d.alpha <= 0f || d.y > height + 200f) {
                it.remove()
            }
        }

        app.invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            // Check top-left back button
            val touchX = e.x
            val touchY = e.y
            if (touchX >= Ui.dp(12f) && touchX <= Ui.dp(54f) && touchY >= Ui.dp(12f) && touchY <= Ui.dp(54f)) {
                app.back()
                return true
            }

            if (state == STATE_MENU) {
                startGame()
                return true
            } else if (state == STATE_PLAYING) {
                dropBlock()
                return true
            } else if (state == STATE_GAMEOVER) {
                startGame()
                return true
            }
        }
        return false
    }

    private fun dropBlock() {
        val topBlock = stack.last()
        val diff = currentX - topBlock.x

        // Check total miss
        if (abs(diff) >= currentWidth) {
            // Game Over
            state = STATE_GAMEOVER
            stopLoop()
            saveHighScore()
            app.invalidate()
            return
        }

        // Check perfect drop
        val isPerfect = abs(diff) <= TOLERANCE
        val nextWidth: Float
        val nextX: Float

        if (isPerfect) {
            combo++
            score += 1 + combo
            flashTimer = 0.6f
            flashText = if (combo >= 3) "COMBO x$combo!" else "PERFECT!"
            nextWidth = topBlock.w
            nextX = topBlock.x

            // Combo growth reward (8+ grows block slightly!)
            if (combo >= 8 && currentWidth < width * 0.6f) {
                currentWidth = min(width * 0.6f, currentWidth + Ui.dp(8f))
            }
        } else {
            combo = 0
            score++
            flashText = ""

            if (diff > 0f) {
                // Sliced right side off
                nextWidth = currentWidth - diff
                nextX = topBlock.x
                val debrisW = diff
                val debrisX = topBlock.x + nextWidth
                debrisList.add(Debris(debrisX, topBlock.y - Ui.dp(BLOCK_HEIGHT), debrisW, 150f, -100f, stack.size, 1f))
            } else {
                // Sliced left side off
                val cut = abs(diff)
                nextWidth = currentWidth - cut
                nextX = currentX
                val debrisW = cut
                val debrisX = topBlock.x - cut
                debrisList.add(Debris(debrisX, topBlock.y - Ui.dp(BLOCK_HEIGHT), debrisW, -150f, -100f, stack.size, 1f))
            }
        }

        currentWidth = nextWidth
        val nextY = topBlock.y - Ui.dp(BLOCK_HEIGHT)
        stack.add(StackBlock(nextY, nextX, currentWidth, stack.size))

        // Adjust camera target
        if (stack.size > 5) {
            targetCameraY = (stack.size - 5) * Ui.dp(BLOCK_HEIGHT)
        }

        // Increase speed slightly with score
        slideSpeed = min(450f, 240f + score * 6f)
        currentX = if (slideDir > 0f) width * 0.1f else width * 0.9f - currentWidth
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        if (width == 0 || height == 0) return

        c.save()
        c.translate(0f, cameraY)

        // Draw tower stack
        for (i in 0 until stack.size) {
            val b = stack[i]
            val color = getBlockColor(b.colorIndex)

            // Isometric 2.5D slab effect
            pBlock.color = color
            rectF.set(b.x, b.y, b.x + b.w, b.y + Ui.dp(BLOCK_HEIGHT) - 4f)
            Ui.roundRect(c, rectF, Ui.dp(6f), color)

            // Top highlight
            pBlock.color = 0x44FFFFFF
            rectF.set(b.x + 4f, b.y + 2f, b.x + b.w - 4f, b.y + Ui.dp(6f))
            Ui.roundRect(c, rectF, Ui.dp(3f), 0x44FFFFFF.toInt())
        }

        // Draw moving current slab
        if (state == STATE_PLAYING) {
            val movingColor = getBlockColor(stack.size)
            val movingY = stack.last().y - Ui.dp(BLOCK_HEIGHT)
            pBlock.color = movingColor
            rectF.set(currentX, movingY, currentX + currentWidth, movingY + Ui.dp(BLOCK_HEIGHT) - 4f)
            Ui.roundRect(c, rectF, Ui.dp(6f), movingColor)

            // Moving top highlight
            rectF.set(currentX + 4f, movingY + 2f, currentX + currentWidth - 4f, movingY + Ui.dp(6f))
            Ui.roundRect(c, rectF, Ui.dp(3f), 0x44FFFFFF.toInt())
        }

        // Draw debris
        for (d in debrisList) {
            pDebris.color = getBlockColor(d.colorIndex)
            pDebris.alpha = (d.alpha * 255).toInt().coerceIn(0, 255)
            rectF.set(d.x, d.y, d.x + d.w, d.y + Ui.dp(BLOCK_HEIGHT) - 4f)
            c.drawRect(rectF, pDebris)
        }

        c.restore()

        // HUD (Fixed overlay)
        // Top score display
        Ui.textCenter(c, "$score", width / 2f, Ui.dp(60f), 48f, Ui.TEXT, true)
        if (combo > 1) {
            Ui.textCenter(c, "COMBO x$combo", width / 2f, Ui.dp(105f), 18f, Ui.ACCENT, true)
        }

        // Perfect flash banner
        if (flashTimer > 0f && flashText.isNotEmpty()) {
            val alpha = (flashTimer / 0.6f * 255).toInt().coerceIn(0, 255)
            Ui.textCenter(c, flashText, width / 2f, height * 0.3f, 28f, Ui.ACCENT2, true)
        }

        // Back button top-left
        pBlock.color = Ui.CARD
        rectF.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        Ui.roundRect(c, rectF, Ui.dp(12f), Ui.CARD)
        Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(33f), 28f, Ui.TEXT, true)

        // Menu / Game Over UI overlay
        if (state == STATE_MENU) {
            // Darken backdrop
            c.drawColor(0x88000000.toInt())
            Ui.textCenter(c, "TOWER STACK", width / 2f, height * 0.32f, 36f, Ui.TEXT, true)
            Ui.textCenter(c, "Slice & stack sky high", width / 2f, height * 0.38f, 16f, Ui.MUTED, false)
            buttons.draw(c)
        } else if (state == STATE_GAMEOVER) {
            c.drawColor(0x99000000.toInt())
            Ui.textCenter(c, "GAME OVER", width / 2f, height * 0.30f, 36f, 0xFFFF5555.toInt(), true)
            Ui.textCenter(c, "Score: $score  |  Best: $bestScore", width / 2f, height * 0.37f, 18f, Ui.TEXT, true)
            buttons.draw(c)
        }
    }
}
