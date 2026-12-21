// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.runner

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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class SkyDashGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "skydash",
            name = "Sky Dash",
            tagline = "3-lane endless runner",
            color = 0xFF00B4D8.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> SkyDashGame(app, session) }

        const val LANE_LEFT = -1f
        const val LANE_CENTER = 0f
        const val LANE_RIGHT = 1f

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2

        const val TYPE_NONE = 0
        const val TYPE_LOW_BARRIER = 1
        const val TYPE_HIGH_BEAM = 2
        const val TYPE_TRAIN = 3
        const val TYPE_COIN = 4
        const val TYPE_SHIELD = 5
        const val TYPE_MAGNET = 6

        const val POOL_SIZE = 30
    }

    // Game state
    private var state = STATE_MENU
    private var distance = 0f
    private var speed = 12f // units per sec
    private var coins = 0
    private var highScore = 0
    private var shieldActive = false
    private var magnetTimer = 0f

    // Player state
    private var playerLane = 0f // -1, 0, 1 target
    private var playerVisualLane = 0f
    private var playerY = 0f // jump offset
    private var playerVy = 0f
    private var isJumping = false
    private var isSliding = false
    private var slideTimer = 0f
    private var hitFlashTimer = 0f

    // Touch tracking
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var touchStartTime = 0L

    // Obstacle & Collectible pool
    private val objType = IntArray(POOL_SIZE)
    private val objLane = FloatArray(POOL_SIZE)
    private val objZ = FloatArray(POOL_SIZE) // distance along track (0 = player, 100 = horizon)
    private val objActive = BooleanArray(POOL_SIZE)
    private var spawnTimer = 0f

    // UI & Buttons
    private val buttons = ButtonSet()
    private val btnPlay = Button("PLAY DASH", Ui.ACCENT) { startGame() }
    private val btnRetry = Button("PLAY AGAIN", Ui.ACCENT) { startGame() }
    private val btnMenu = Button("MAIN MENU", Ui.CARD2) { state = STATE_MENU; stopLoop(); app.invalidate() }

    // Reusable paints & paths
    private val pSky = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF; strokeWidth = 4f; style = Paint.Style.STROKE }
    private val pRail = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT; strokeWidth = 8f; style = Paint.Style.STROKE }
    private val pBuilding = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pathPoly = Path()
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
            highScore = prefs.getInt("skydash_high", 0)
        } catch (_: Exception) {}
    }

    private fun saveHighScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            if (coins > highScore || distance.toInt() > highScore) {
                highScore = max(coins, distance.toInt())
                prefs.edit().putInt("skydash_high", highScore).apply()
            }
        } catch (_: Exception) {}
    }

    private fun startGame() {
        state = STATE_PLAYING
        distance = 0f
        speed = 14f
        coins = 0
        shieldActive = false
        magnetTimer = 0f
        playerLane = 0f
        playerVisualLane = 0f
        playerY = 0f
        playerVy = 0f
        isJumping = false
        isSliding = false
        slideTimer = 0f
        hitFlashTimer = 0f
        spawnTimer = 0f
        for (i in 0 until POOL_SIZE) objActive[i] = false
        startLoop()
        app.invalidate()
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

        // Speed ramp
        speed += dt * 0.35f
        distance += speed * dt * 2.5f

        // Magnet timer
        if (magnetTimer > 0f) {
            magnetTimer -= dt
            if (magnetTimer < 0f) magnetTimer = 0f
        }

        if (hitFlashTimer > 0f) hitFlashTimer -= dt

        // Player lane interpolation
        playerVisualLane += (playerLane - playerVisualLane) * min(1f, dt * 15f)

        // Jump physics
        if (isJumping) {
            playerY += playerVy * dt
            playerVy -= 900f * dt // gravity
            if (playerY <= 0f) {
                playerY = 0f
                isJumping = false
                playerVy = 0f
            }
        }

        // Slide timer
        if (isSliding) {
            slideTimer -= dt
            if (slideTimer <= 0f) isSliding = false
        }

        // Spawn obstacles & collectibles
        spawnTimer -= dt * (speed / 14f)
        if (spawnTimer <= 0f) {
            spawnTimer = max(0.6f, 2.2f - (speed * 0.04f))
            spawnWave()
        }

        // Update pool items
        for (i in 0 until POOL_SIZE) {
            if (!objActive[i]) continue
            objZ[i] -= speed * dt * 1.8f

            // Magnet effect for coins/powerups
            if (magnetTimer > 0f && objZ[i] < 35f && objZ[i] > 2f) {
                if (objType[i] == TYPE_COIN || objType[i] == TYPE_SHIELD || objType[i] == TYPE_MAGNET) {
                    objLane[i] += (playerLane - objLane[i]) * dt * 8f
                }
            }

            // Check collision when item reaches player (Z near 0 to 5)
            if (objZ[i] in 0f..6f) {
                val laneDiff = kotlin.math.abs(objVisualLane(objLane[i]) - playerVisualLane)
                if (laneDiff < 0.6f) {
                    // Collision check
                    val type = objType[i]
                    if (type == TYPE_COIN) {
                        coins++
                        objActive[i] = false
                    } else if (type == TYPE_SHIELD) {
                        shieldActive = true
                        objActive[i] = false
                    } else if (type == TYPE_MAGNET) {
                        magnetTimer = 6f
                        objActive[i] = false
                    } else if (type == TYPE_LOW_BARRIER) {
                        // Must jump over
                        if (!isJumping || playerY < 25f) {
                            handleHit(i)
                        }
                    } else if (type == TYPE_HIGH_BEAM) {
                        // Must slide under
                        if (!isSliding) {
                            handleHit(i)
                        }
                    } else if (type == TYPE_TRAIN) {
                        // Must avoid lane completely
                        handleHit(i)
                    }
                }
            }

            // Deactivate if passed behind player
            if (objZ[i] < -5f) {
                objActive[i] = false
            }
        }

        app.invalidate()
    }

    private fun handleHit(index: Int) {
        if (shieldActive) {
            shieldActive = false
            objActive[index] = false
            hitFlashTimer = 0.4f
        } else {
            state = STATE_GAMEOVER
            stopLoop()
            saveHighScore()
        }
    }

    private fun objVisualLane(lane: Float): Float = lane

    private fun spawnWave() {
        // Find inactive slot
        val slot = findFreeSlot() ?: return
        val laneChoice = (-1..1).random().toFloat()
        val r = (1..100).random()

        when {
            r < 35 -> {
                // Low barrier (jump)
                objType[slot] = TYPE_LOW_BARRIER
                objLane[slot] = laneChoice
                objZ[slot] = 95f
                objActive[slot] = true
            }
            r < 60 -> {
                // High beam (slide)
                objType[slot] = TYPE_HIGH_BEAM
                objLane[slot] = laneChoice
                objZ[slot] = 95f
                objActive[slot] = true
            }
            r < 80 -> {
                // Train (switch lane)
                objType[slot] = TYPE_TRAIN
                objLane[slot] = laneChoice
                objZ[slot] = 95f
                objActive[slot] = true
            }
            r < 92 -> {
                // Coin line (3 coins)
                for (c in 0..2) {
                    val cs = findFreeSlot()
                    if (cs != null) {
                        objType[cs] = TYPE_COIN
                        objLane[cs] = laneChoice
                        objZ[cs] = 95f + (c * 6f)
                        objActive[cs] = true
                    }
                }
            }
            r < 96 -> {
                // Shield powerup
                objType[slot] = TYPE_SHIELD
                objLane[slot] = laneChoice
                objZ[slot] = 95f
                objActive[slot] = true
            }
            else -> {
                // Magnet powerup
                objType[slot] = TYPE_MAGNET
                objLane[slot] = laneChoice
                objZ[slot] = 95f
                objActive[slot] = true
            }
        }
    }

    private fun findFreeSlot(): Int? {
        for (i in 0 until POOL_SIZE) {
            if (!objActive[i]) return i
        }
        return null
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
                    touchStartX = e.x
                    touchStartY = e.y
                    touchStartTime = System.currentTimeMillis()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - touchStartX
                    val dy = e.y - touchStartY
                    val dt = System.currentTimeMillis() - touchStartTime

                    if (kotlin.math.abs(dx) < Ui.dp(20f) && kotlin.math.abs(dy) < Ui.dp(20f) && dt < 250f) {
                        // Tap in upper screen = Jump
                        if (e.y < height * 0.5f && !isJumping) {
                            isJumping = true
                            playerVy = 420f
                            isSliding = false
                        } else if (e.y >= height * 0.5f && !isSliding) {
                            // Tap in lower screen = Slide
                            isSliding = true
                            slideTimer = 0.6f
                            if (isJumping) { playerY = 0f; isJumping = false; playerVy = 0f }
                        }
                    } else if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        // Horizontal swipe
                        if (dx > Ui.dp(30f)) {
                            playerLane = min(1f, playerLane + 1f)
                        } else if (dx < -Ui.dp(30f)) {
                            playerLane = max(-1f, playerLane - 1f)
                        }
                    } else {
                        // Vertical swipe
                        if (dy < -Ui.dp(30f)) {
                            // Swipe up = Jump
                            if (!isJumping) {
                                isJumping = true
                                playerVy = 450f
                                isSliding = false
                            }
                        } else if (dy > Ui.dp(30f)) {
                            // Swipe down = Slide / Quick drop
                            if (isJumping) {
                                playerVy = -800f
                            } else {
                                isSliding = true
                                slideTimer = 0.6f
                            }
                        }
                    }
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

        // 1. Sky Gradient & Background
        pSky.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.55f, 0xFF0A0F29.toInt(), 0xFF1B264F.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h * 0.55f, pSky)

        // Distant skyline silhouette
        pBuilding.color = 0xFF131B38.toInt()
        c.drawRect(0f, h * 0.45f - Ui.dp(40f), w, h * 0.55f, pBuilding)
        c.drawRect(w * 0.1f, h * 0.45f - Ui.dp(80f), w * 0.25f, h * 0.55f, pBuilding)
        c.drawRect(w * 0.6f, h * 0.45f - Ui.dp(100f), w * 0.8f, h * 0.55f, pBuilding)

        // 2. Track & Vanishing Point
        val horizonY = h * 0.55f
        pTrack.color = 0xFF141933.toInt()
        c.drawRect(0f, horizonY, w, h, pTrack)

        // Perspective track trapezium
        val trackBottomW = w * 0.9f
        val trackTopW = w * 0.15f
        val cx = w / 2f

        pathPoly.reset()
        pathPoly.moveTo(cx - trackTopW / 2f, horizonY)
        pathPoly.lineTo(cx + trackTopW / 2f, horizonY)
        pathPoly.lineTo(cx + trackBottomW / 2f, h)
        pathPoly.lineTo(cx - trackBottomW / 2f, h)
        pathPoly.close()

        pTrack.color = 0xFF1A2242.toInt()
        c.drawPath(pathPoly, pTrack)

        // Side rails
        c.drawLine(cx - trackTopW / 2f, horizonY, cx - trackBottomW / 2f, h, pRail)
        c.drawLine(cx + trackTopW / 2f, horizonY, cx + trackBottomW / 2f, h, pRail)

        // Lane dividers (moving with distance)
        val offsetZ = (distance * 0.5f) % 15f
        for (i in 0..6) {
            val z1 = i * 15f - offsetZ
            val z2 = z1 + 8f
            if (z1 < 100f && z2 > 0f) {
                val py1 = horizonY + (1f - (z1 / 100f)) * (h - horizonY)
                val py2 = horizonY + (1f - (z2 / 100f)) * (h - horizonY)
                val pw1 = trackTopW + (trackBottomW - trackTopW) * (z1 / 100f)
                val pw2 = trackTopW + (trackBottomW - trackTopW) * (z2 / 100f)

                // Left divider
                c.drawLine(cx - pw1 * 0.16f, py1, cx - pw2 * 0.16f, py2, pLine)
                // Right divider
                c.drawLine(cx + pw1 * 0.16f, py1, cx + pw2 * 0.16f, py2, pLine)
            }
        }

        // 3. Draw sorted obstacles / collectibles by Z (furthest first)
        // Simple bubble sort indices by Z descending
        val indices = IntArray(POOL_SIZE) { it }
        for (i in 0 until POOL_SIZE) {
            for (j in i + 1 until POOL_SIZE) {
                if (objZ[indices[i]] < objZ[indices[j]]) {
                    val temp = indices[i]; indices[i] = indices[j]; indices[j] = temp
                }
            }
        }

        for (idx in indices) {
            if (!objActive[idx]) continue
            val z = objZ[idx]
            if (z !in 0f..100f) continue

            val factor = 1f - (z / 100f)
            val py = horizonY + factor * (h - horizonY)
            val currentTrackW = trackTopW + (trackBottomW - trackTopW) * factor
            val laneX = cx + objLane[idx] * (currentTrackW * 0.33f)
            val scale = 0.2f + 0.8f * factor

            drawObject(c, objType[idx], laneX, py, scale)
        }

        // 4. Draw Player character (runner)
        val playerScreenX = cx + playerVisualLane * (trackBottomW * 0.33f) * 0.7f
        val playerScreenY = h - Ui.dp(100f) - (playerY * 0.8f)
        val playerSize = Ui.dp(54f) * (0.8f + 0.2f * (playerVisualLane * playerVisualLane * 0.1f))

        // Shadow
        Ui.fill.color = 0x44000000
        c.drawOval(playerScreenX - playerSize * 0.35f, h - Ui.dp(85f), playerScreenX + playerSize * 0.35f, h - Ui.dp(73f), Ui.fill)

        // Runner body
        val runnerCol = if (hitFlashTimer > 0f && (hitFlashTimer * 10f).toInt() % 2 == 0) 0xFFFF5C8A.toInt() else 0xFF00B4D8.toInt()
        Ui.fill.color = runnerCol
        rectF.set(
            playerScreenX - playerSize * 0.3f,
            if (isSliding) playerScreenY + playerSize * 0.3f else playerScreenY - playerSize * 0.5f,
            playerScreenX + playerSize * 0.3f,
            playerScreenY + playerSize * 0.6f
        )
        c.drawRoundRect(rectF, Ui.dp(10f), Ui.dp(10f), Ui.fill)

        // Head
        Ui.fill.color = 0xFFFFD166.toInt()
        val headY = if (isSliding) playerScreenY + playerSize * 0.1f else playerScreenY - playerSize * 0.45f
        c.drawCircle(playerScreenX, headY, playerSize * 0.22f, Ui.fill)

        // Shield aura
        if (shieldActive) {
            Ui.stroke.color = 0xFF4F8CFF.toInt()
            Ui.stroke.strokeWidth = Ui.dp(4f)
            c.drawCircle(playerScreenX, playerScreenY, playerSize * 0.7f, Ui.stroke)
        }

        // 5. HUD
        if (state == STATE_PLAYING) {
            // Back button
            Ui.roundRect(c, RectF(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f)), Ui.dp(12f), Ui.CARD)
            Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(31f), Ui.dp(28f), Ui.TEXT)

            // Score & Coins card
            Ui.roundRect(c, RectF(w - Ui.dp(160f), Ui.dp(12f), w - Ui.dp(12f), Ui.dp(64f)), Ui.dp(12f), Ui.CARD)
            Ui.textLeft(c, "dist: ${distance.toInt()}m", w - Ui.dp(148f), Ui.dp(30f), Ui.dp(14f), Ui.MUTED, bold = true)
            Ui.textLeft(c, "🪙 $coins", w - Ui.dp(148f), Ui.dp(48f), Ui.dp(16f), 0xFFFFD166.toInt(), bold = true)

            // Magnet active bar
            if (magnetTimer > 0f) {
                Ui.roundRect(c, RectF(w / 2f - Ui.dp(60f), Ui.dp(16f), w / 2f + Ui.dp(60f), Ui.dp(36f)), Ui.dp(8f), 0xFF262D5A.toInt())
                Ui.fill.color = 0xFF2EB872.toInt()
                c.drawRect(w / 2f - Ui.dp(58f), Ui.dp(18f), w / 2f - Ui.dp(58f) + (116f * (magnetTimer / 6f)).let { Ui.dp(it) }, Ui.dp(34f), Ui.fill)
                Ui.textCenter(c, "MAGNET", w / 2f, Ui.dp(27f), Ui.dp(11f), Ui.TEXT, bold = true)
            }
        }

        // 6. Menu / Game Over overlays
        if (state == STATE_MENU) {
            // Title card
            Ui.textCenter(c, "SKY DASH", cx, h * 0.28f, Ui.dp(42f), Ui.TEXT, bold = true)
            Ui.textCenter(c, "3-lane endless runner", cx, h * 0.35f, Ui.dp(16f), Ui.MUTED, bold = false)
            Ui.textCenter(c, "BEST: $highScore", cx, h * 0.42f, Ui.dp(18f), 0xFFFFD166.toInt(), bold = true)

            btnPlay.draw(c)
        } else if (state == STATE_GAMEOVER) {
            // Dim overlay
            Ui.fill.color = 0xCC090C1A.toInt()
            c.drawRect(0f, 0f, w, h, Ui.fill)

            // Game Over Card
            val cardW = min(w * 0.85f, Ui.dp(320f))
            val cardH = Ui.dp(300f)
            val cardR = RectF(cx - cardW/2f, h/2f - cardH/2f - Ui.dp(20f), cx + cardW/2f, h/2f + cardH/2f - Ui.dp(20f))
            Ui.roundRect(c, cardR, Ui.dp(20f), Ui.CARD)

            Ui.textCenter(c, "GAME OVER", cx, cardR.top + Ui.dp(40f), Ui.dp(28f), Ui.ACCENT2, bold = true)

            Ui.textCenter(c, "Distance: ${distance.toInt()}m", cx, cardR.top + Ui.dp(95f), Ui.dp(18f), Ui.TEXT, bold = false)
            Ui.textCenter(c, "Coins Collected: $coins", cx, cardR.top + Ui.dp(130f), Ui.dp(18f), 0xFFFFD166.toInt(), bold = true)
            Ui.textCenter(c, "High Score: $highScore", cx, cardR.top + Ui.dp(165f), Ui.dp(16f), Ui.MUTED, bold = false)

            btnRetry.rect.set(cardR.left + Ui.dp(24f), cardR.bottom - Ui.dp(110f), cardR.right - Ui.dp(24f), cardR.bottom - Ui.dp(60f))
            btnMenu.rect.set(cardR.left + Ui.dp(24f), cardR.bottom - Ui.dp(50f), cardR.right - Ui.dp(24f), cardR.bottom - Ui.dp(10f))

            btnRetry.draw(c)
            btnMenu.draw(c)
        }
    }

    private fun drawObject(c: Canvas, type: Int, x: Float, y: Float, scale: Float) {
        val size = Ui.dp(44f) * scale
        when (type) {
            TYPE_LOW_BARRIER -> {
                // Barrier bar
                Ui.fill.color = 0xFFFF5C8A.toInt()
                rectF.set(x - size * 0.9f, y - size * 0.3f, x + size * 0.9f, y + size * 0.1f)
                c.drawRoundRect(rectF, Ui.dp(6f), Ui.dp(6f), Ui.fill)
                // Supports
                Ui.fill.color = 0xFF9AA3C7.toInt()
                c.drawRect(x - size * 0.8f, y + size * 0.1f, x - size * 0.6f, y + size * 0.5f, Ui.fill)
                c.drawRect(x + size * 0.6f, y + size * 0.1f, x + size * 0.8f, y + size * 0.5f, Ui.fill)
            }
            TYPE_HIGH_BEAM -> {
                // Overhead beam
                Ui.fill.color = 0xFFFFD166.toInt()
                rectF.set(x - size * 1.1f, y - size * 1.2f, x + size * 1.1f, y - size * 0.8f)
                c.drawRoundRect(rectF, Ui.dp(6f), Ui.dp(6f), Ui.fill)
                // Side pillars
                Ui.fill.color = 0xFF9AA3C7.toInt()
                c.drawRect(x - size * 1.0f, y - size * 0.8f, x - size * 0.85f, y + size * 0.2f, Ui.fill)
                c.drawRect(x + size * 0.85f, y - size * 0.8f, x + size * 1.0f, y + size * 0.2f, Ui.fill)
            }
            TYPE_TRAIN -> {
                // Full train car
                Ui.fill.color = 0xFF4F8CFF.toInt()
                rectF.set(x - size * 1.0f, y - size * 1.0f, x + size * 1.0f, y + size * 0.4f)
                c.drawRoundRect(rectF, Ui.dp(10f), Ui.dp(10f), Ui.fill)
                // Windows
                Ui.fill.color = 0xFFFFFFFF.toInt()
                c.drawRect(x - size * 0.7f, y - size * 0.7f, x - size * 0.2f, y - size * 0.3f, Ui.fill)
                c.drawRect(x + size * 0.2f, y - size * 0.7f, x + size * 0.7f, y - size * 0.3f, Ui.fill)
            }
            TYPE_COIN -> {
                // Spinning coin
                val rotFactor = kotlin.math.abs(sin(distance * 0.1f + x))
                val coinW = size * 0.45f * max(0.2f, rotFactor)
                Ui.fill.color = 0xFFFFD166.toInt()
                c.drawOval(x - coinW, y - size * 0.4f, x + coinW, y, Ui.fill)
            }
            TYPE_SHIELD -> {
                // Shield token
                Ui.fill.color = 0xFF4F8CFF.toInt()
                c.drawCircle(x, y - size * 0.2f, size * 0.35f, Ui.fill)
                Ui.textCenter(c, "S", x, y - size * 0.2f, size * 0.35f, Ui.TEXT, bold = true)
            }
            TYPE_MAGNET -> {
                // Magnet token
                Ui.fill.color = 0xFF2EB872.toInt()
                c.drawCircle(x, y - size * 0.2f, size * 0.35f, Ui.fill)
                Ui.textCenter(c, "M", x, y - size * 0.2f, size * 0.35f, Ui.TEXT, bold = true)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
