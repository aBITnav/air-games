// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.doodle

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
import kotlin.math.max
import kotlin.math.min

class CloudJumpGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "doodle",
            name = "Cloud Jump",
            tagline = "Bounce high across the sky",
            color = 0xFF90E0EF.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> CloudJumpGame(app, session) }

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2

        const val PLAT_STATIC = 0
        const val PLAT_MOVING = 1
        const val PLAT_FRAGILE = 2
        const val PLAT_SPRING = 3

        const val POOL_SIZE = 12
    }

    // Game state
    private var state = STATE_MENU
    private var score = 0f // altitude in meters
    private var maxAltitude = 0f
    private var highScore = 0
    private var cameraY = 0f

    // Player state
    private var playerX = 0f
    private var playerY = 0f
    private var playerVx = 0f
    private var playerVy = 0f
    private var isFacingLeft = false

    // Touch control
    private var dragTargetX = 0f

    // Platforms pool
    private val platX = FloatArray(POOL_SIZE)
    private val platY = FloatArray(POOL_SIZE)
    private val platType = IntArray(POOL_SIZE)
    private val platDir = FloatArray(POOL_SIZE) // speed for moving platforms
    private val platActive = BooleanArray(POOL_SIZE)
    private val platBroken = BooleanArray(POOL_SIZE)

    // UI & Buttons
    private val buttons = ButtonSet()
    private val btnPlay = Button("PLAY JUMP", 0xFF00B4D8.toInt()) { startGame() }
    private val btnRetry = Button("PLAY AGAIN", 0xFF00B4D8.toInt()) { startGame() }
    private val btnMenu = Button("MAIN MENU", Ui.CARD2) { state = STATE_MENU; stopLoop(); app.invalidate() }

    // Reusable paints & paths
    private val pSky = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectF = RectF()

    init {
        buttons.add(btnPlay)
        buttons.add(btnRetry)
        buttons.add(btnMenu)
        loadHighScore()
    }

    private fun loadHighScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            highScore = prefs.getInt("doodle_high", 0)
        } catch (_: Exception) {}
    }

    private fun saveHighScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            val finalScore = maxAltitude.toInt()
            if (finalScore > highScore) {
                highScore = finalScore
                prefs.edit().putInt("doodle_high", highScore).apply()
            }
        } catch (_: Exception) {}
    }

    private fun startGame() {
        state = STATE_PLAYING
        score = 0f
        maxAltitude = 0f
        playerX = width / 2f
        playerY = height * 0.7f
        playerVx = 0f
        playerVy = -850f // initial upward boost
        cameraY = 0f
        dragTargetX = playerX

        // Initialize platforms starting from bottom up
        for (i in 0 until POOL_SIZE) {
            spawnPlatform(i, height - (i * (height / POOL_SIZE).toFloat()))
        }
        // Ensure first platform is right under player
        platX[0] = playerX - Ui.dp(35f)
        platY[0] = playerY + Ui.dp(40f)
        platType[0] = PLAT_STATIC
        platActive[0] = true
        platBroken[0] = false

        startLoop()
        app.invalidate()
    }

    private fun spawnPlatform(index: Int, yPos: Float) {
        platX[index] = (Math.random() * (width - Ui.dp(90f))).toFloat() + Ui.dp(10f)
        platY[index] = yPos
        platBroken[index] = false

        val r = (1..100).random()
        when {
            r < 45 -> platType[index] = PLAT_STATIC
            r < 75 -> {
                platType[index] = PLAT_MOVING
                platDir[index] = if ((1..2).random() == 1) 120f else -120f
            }
            r < 90 -> platType[index] = PLAT_FRAGILE
            else -> platType[index] = PLAT_SPRING
        }
        platActive[index] = true
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val bw = min(w * 0.7f, Ui.dp(280f))
        val bh = Ui.dp(56f)
        val cx = w / 2f
        val cy = h / 2f

        btnPlay.rect.set(cx - bw/2f, cy + Ui.dp(60f), cx + bw/2f, cy + Ui.dp(60f) + bh)
        btnPlay.textSize = Ui.dp(18f)

        btnRetry.rect.set(cx - bw/2f, cy + Ui.dp(40f), cx + bw/2f, cy + Ui.dp(40f) + bh)
        btnRetry.textSize = Ui.dp(18f)

        btnMenu.rect.set(cx - bw/2f, cy + Ui.dp(110f), cx + bw/2f, cy + Ui.dp(110f) + bh)
        btnMenu.textSize = Ui.dp(18f)
    }

    override fun update(dt: Float) {
        if (state != STATE_PLAYING) return

        // Horizontal movement towards touch drag target with screen wrapping
        val targetVx = (dragTargetX - playerX) * 18f
        playerVx += (targetVx - playerVx) * min(1f, dt * 20f)
        playerX += playerVx * dt

        if (playerX < -Ui.dp(20f)) playerX = width + Ui.dp(20f)
        if (playerX > width + Ui.dp(20f)) playerX = -Ui.dp(20f)

        if (playerVx < -5f) isFacingLeft = true
        else if (playerVx > 5f) isFacingLeft = false

        // Vertical physics (gravity)
        playerVy += 1600f * dt
        playerY += playerVy * dt

        // Camera scrolling upwards as player climbs higher
        val targetCameraY = playerY - height * 0.4f
        if (targetCameraY < cameraY) {
            val diff = cameraY - targetCameraY
            cameraY -= diff * min(1f, dt * 10f)
            score = max(score, (height * 10f - cameraY) * 0.1f)
            maxAltitude = max(maxAltitude, score)
        }

        // Platform collision checks (only when falling downwards)
        if (playerVy > 0f) {
            val pWidth = Ui.dp(72f)
            val pHeight = Ui.dp(16f)
            val playerRadius = Ui.dp(20f)

            for (i in 0 until POOL_SIZE) {
                if (!platActive[i] || platBroken[i]) continue

                val px = platX[i]
                val py = platY[i] - cameraY

                // Check landing bounds
                if (playerX + playerRadius > px && playerX - playerRadius < px + pWidth) {
                    val footY = playerY - cameraY + playerRadius
                    if (footY >= py && footY <= py + pHeight + Ui.dp(12f) && playerVy > 0f) {
                        // Landed!
                        if (platType[i] == PLAT_FRAGILE) {
                            platBroken[i] = true
                        } else if (platType[i] == PLAT_SPRING) {
                            playerVy = -1350f // super spring jump!
                        } else {
                            playerVy = -880f // standard jump
                        }
                        break
                    }
                }
            }
        }

        // Update platforms & recycle off-screen bottom ones
        val pWidth = Ui.dp(72f)
        for (i in 0 until POOL_SIZE) {
            // Moving platforms horizontal oscillation
            if (platType[i] == PLAT_MOVING) {
                platX[i] += platDir[i] * dt
                if (platX[i] < Ui.dp(10f) || platX[i] > width - pWidth - Ui.dp(10f)) {
                    platDir[i] = -platDir[i]
                }
            }

            // Recycle platform if it falls way below current camera view
            if (platY[i] - cameraY > height + Ui.dp(100f)) {
                // Find highest platform currently active
                var minY = Float.MAX_VALUE
                for (j in 0 until POOL_SIZE) {
                    if (platY[j] < minY) minY = platY[j]
                }
                spawnPlatform(i, minY - ((60..90).random().toFloat()))
            }
        }

        // Check Game Over (player falls below bottom of screen)
        if (playerY - cameraY > height + Ui.dp(50f)) {
            state = STATE_GAMEOVER
            stopLoop()
            saveHighScore()
        }

        app.invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (state == STATE_MENU) {
            if (buttons.onTouch(e, app)) return true
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                startGame()
                return true
            }
        } else if (state == STATE_GAMEOVER) {
            if (buttons.onTouch(e, app)) return true
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                startGame()
                return true
            }
        } else if (state == STATE_PLAYING) {
            val backRect = RectF(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (backRect.contains(e.x, e.y)) {
                        state = STATE_MENU
                        stopLoop()
                        app.invalidate()
                        return true
                    }
                    dragTargetX = e.x
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    dragTargetX = e.x
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    dragTargetX = e.x
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        // 1. Sky Gradient Background
        pSky.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, 0xFF90E0EF.toInt(), 0xFFCAF0F8.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, pSky)

        // Subtle cloud background elements floating downward with camera
        Ui.fill.color = 0x33FFFFFF.toInt()
        val cloudScroll = (cameraY * 0.3f) % h
        c.drawCircle(w * 0.2f, (h * 0.2f + cloudScroll) % h, Ui.dp(50f), Ui.fill)
        c.drawCircle(w * 0.8f, (h * 0.6f + cloudScroll) % h, Ui.dp(70f), Ui.fill)
        c.drawCircle(w * 0.5f, (h * 0.9f + cloudScroll) % h, Ui.dp(40f), Ui.fill)

        // 2. Draw Platforms
        val pWidth = Ui.dp(72f)
        val pHeight = Ui.dp(16f)

        for (i in 0 until POOL_SIZE) {
            if (!platActive[i]) continue
            val px = platX[i]
            val py = platY[i] - cameraY

            // Cull if off screen vertically
            if (py < -Ui.dp(50f) || py > h + Ui.dp(50f)) continue

            rectF.set(px, py, px + pWidth, py + pHeight)

            when (platType[i]) {
                PLAT_STATIC -> {
                    Ui.roundRect(c, rectF, Ui.dp(8f), 0xFF2EB872.toInt())
                }
                PLAT_MOVING -> {
                    Ui.roundRect(c, rectF, Ui.dp(8f), 0xFF00B4D8.toInt())
                }
                PLAT_FRAGILE -> {
                    if (platBroken[i]) {
                        // Draw shattered fragments falling apart
                        Ui.fill.color = 0xFFFF5C8A.toInt()
                        c.drawRect(px, py, px + pWidth * 0.4f, py + pHeight * 0.5f, Ui.fill)
                        c.drawRect(px + pWidth * 0.6f, py + pHeight * 0.5f, px + pWidth, py + pHeight, Ui.fill)
                        continue
                    }
                    Ui.roundRect(c, rectF, Ui.dp(8f), 0xFFFFB703.toInt())
                }
                PLAT_SPRING -> {
                    Ui.roundRect(c, rectF, Ui.dp(8f), 0xFF2EB872.toInt())
                    // Draw coiled spring on top
                    Ui.fill.color = 0xFFFFD166.toInt()
                    rectF.set(px + pWidth * 0.35f, py - Ui.dp(10f), px + pWidth * 0.65f, py)
                    c.drawRoundRect(rectF, Ui.dp(4f), Ui.dp(4f), Ui.fill)
                }
            }
        }

        // 3. Draw Player Character (Cute bouncing sprite)
        val playerScreenX = playerX
        val playerScreenY = playerY - cameraY
        val spriteSize = Ui.dp(48f)

        // Shadow
        Ui.fill.color = 0x33000000
        c.drawOval(playerScreenX - spriteSize * 0.35f, playerScreenY + spriteSize * 0.4f, playerScreenX + spriteSize * 0.35f, playerScreenY + spriteSize * 0.52f, Ui.fill)

        // Body
        Ui.fill.color = 0xFFFFD166.toInt()
        rectF.set(playerScreenX - spriteSize * 0.4f, playerScreenY - spriteSize * 0.4f, playerScreenX + spriteSize * 0.4f, playerScreenY + spriteSize * 0.45f)
        c.drawRoundRect(rectF, Ui.dp(16f), Ui.dp(16f), Ui.fill)

        // Eyes & face
        Ui.fill.color = 0xFF03071E.toInt()
        val eyeOffset = if (isFacingLeft) -Ui.dp(10f) else Ui.dp(2f)
        c.drawCircle(playerScreenX + eyeOffset, playerScreenY - Ui.dp(8f), Ui.dp(4f), Ui.fill)
        c.drawCircle(playerScreenX + eyeOffset + Ui.dp(10f), playerScreenY - Ui.dp(8f), Ui.dp(4f), Ui.fill)

        // Snout/Beak
        Ui.fill.color = 0xFFFF5C8A.toInt()
        c.drawCircle(playerScreenX + eyeOffset + Ui.dp(5f), playerScreenY, Ui.dp(5f), Ui.fill)

        // 4. HUD
        if (state == STATE_PLAYING) {
            // Back button
            Ui.roundRect(c, RectF(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f)), Ui.dp(12f), Ui.CARD)
            Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(31f), Ui.dp(28f), Ui.TEXT)

            // Score card
            Ui.roundRect(c, RectF(w - Ui.dp(150f), Ui.dp(12f), w - Ui.dp(12f), Ui.dp(60f)), Ui.dp(12f), Ui.CARD)
            Ui.textLeft(c, "ALTITUDE", w - Ui.dp(138f), Ui.dp(28f), Ui.dp(11f), Ui.MUTED, bold = true)
            Ui.textLeft(c, "${score.toInt()}m", w - Ui.dp(138f), Ui.dp(48f), Ui.dp(18f), 0xFF00B4D8.toInt(), bold = true)
        }

        // 5. Menu / Game Over Overlays
        if (state == STATE_MENU) {
            // Title card
            Ui.textCenter(c, "CLOUD JUMP", w / 2f, h * 0.28f, Ui.dp(42f), 0xFF03071E.toInt(), bold = true)
            Ui.textCenter(c, "Bounce high across the sky", w / 2f, h * 0.35f, Ui.dp(16f), 0xFF1D3557.toInt(), bold = false)
            Ui.textCenter(c, "BEST: ${highScore}m", w / 2f, h * 0.42f, Ui.dp(18f), 0xFFFF5C8A.toInt(), bold = true)

            btnPlay.draw(c)
        } else if (state == STATE_GAMEOVER) {
            // Dim overlay
            Ui.fill.color = 0xCC03071E.toInt()
            c.drawRect(0f, 0f, w, h, Ui.fill)

            // Game Over Card
            val cardW = min(w * 0.85f, Ui.dp(320f))
            val cardH = Ui.dp(280f)
            val cardR = RectF(w/2f - cardW/2f, h/2f - cardH/2f - Ui.dp(20f), w/2f + cardW/2f, h/2f + cardH/2f - Ui.dp(20f))
            Ui.roundRect(c, cardR, Ui.dp(20f), Ui.CARD)

            Ui.textCenter(c, "FALLEN!", w/2f, cardR.top + Ui.dp(45f), Ui.dp(28f), 0xFFFF5C8A.toInt(), bold = true)
            Ui.textCenter(c, "Reached Altitude: ${maxAltitude.toInt()}m", w/2f, cardR.top + Ui.dp(100f), Ui.dp(18f), Ui.TEXT, bold = false)
            Ui.textCenter(c, "Best Score: ${highScore}m", w/2f, cardR.top + Ui.dp(135f), Ui.dp(16f), 0xFFFFD166.toInt(), bold = true)

            btnRetry.rect.set(cardR.left + Ui.dp(24f), cardR.bottom - Ui.dp(105f), cardR.right - Ui.dp(24f), cardR.bottom - Ui.dp(55f))
            btnMenu.rect.set(cardR.left + Ui.dp(24f), cardR.bottom - Ui.dp(45f), cardR.right - Ui.dp(24f), cardR.bottom - Ui.dp(10f))

            btnRetry.draw(c)
            btnMenu.draw(c)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
