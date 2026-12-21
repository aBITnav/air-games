// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.helix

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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class SpiralBounceGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "helix",
            name = "Spiral Bounce",
            tagline = "Drop ball through ring gaps",
            color = 0xFFFF006E.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> SpiralBounceGame(app, session) }

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2

        const val NUM_RINGS = 12
    }

    private var state = STATE_MENU
    private var score = 0
    private var level = 1
    private var highScore = 0

    // Tower & Rotation
    private var towerAngle = 0f // radians rotation of the whole tower
    private var targetTowerAngle = 0f
    private var dragStartX = 0f

    // Ball physics
    private var ballY = 0f // vertical position in tower units (0 = top ring, NUM_RINGS = bottom)
    private var ballVy = 0f
    private var consecutiveDrops = 0 // smash combo when >= 3 rings passed without stopping
    private var isSmashing = false

    // Rings data: ring i has gap angle (radians), and 4 segments (each 90 degrees or so, some are hazards)
    private val ringGapAngles = FloatArray(NUM_RINGS)
    private val ringHazards = IntArray(NUM_RINGS) // bitmask 0..15 for 4 sectors
    private val ringColors = IntArray(NUM_RINGS)
    private val ringActive = BooleanArray(NUM_RINGS)

    // Shatter particles for broken rings
    private class Particle {
        var x = 0f
        var y = 0f
        var z = 0f
        var vx = 0f
        var vy = 0f
        var vz = 0f
        var color = 0
        var life = 0f
        var active = false
    }
    private val particles = Array(40) { Particle() }

    // UI & Buttons
    private val buttons = ButtonSet()
    private val btnPlay = Button("START BOUNCE", 0xFFFF006E.toInt()) { startGame() }
    private val btnRetry = Button("PLAY AGAIN", 0xFFFF006E.toInt()) { startGame() }
    private val btnMenu = Button("MAIN MENU", Ui.CARD2) { state = STATE_MENU; stopLoop(); app.invalidate() }

    // Reusable Paints & Paths
    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pPillar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 14f; strokeCap = Paint.Cap.ROUND }
    private val pHazard = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 16f; strokeCap = Paint.Cap.ROUND; color = 0xFFFF3333.toInt() }
    private val pBall = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pParticle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectF = RectF()

    init {
        buttons.add(btnPlay)
        buttons.add(btnRetry)
        buttons.add(btnMenu)
        loadHighScore()
    }

    private fun loadHighScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        highScore = prefs.getInt("helix_highscore", 0)
    }

    private fun saveHighScore() {
        if (score > highScore) {
            highScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("helix_highscore", highScore).apply()
        }
    }

    private fun startGame() {
        state = STATE_PLAYING
        score = 0
        level = 1
        towerAngle = 0f
        targetTowerAngle = 0f
        ballY = -1.5f
        ballVy = 0f
        consecutiveDrops = 0
        isSmashing = false

        for (i in 0 until NUM_RINGS) {
            ringActive[i] = true
            ringGapAngles[i] = Random.nextFloat() * kotlin.math.PI.toFloat() * 2f
            ringHazards[i] = if (i > 1 && Random.nextFloat() < 0.4f) (1 shl Random.nextInt(4)) else 0
            ringColors[i] = getRingColor(i)
        }

        for (p in particles) p.active = false

        startLoop()
        app.invalidate()
    }

    private fun getRingColor(idx: Int): Int {
        val palette = intArrayOf(
            0xFFFF006E.toInt(),
            0xFFFFbe0b.toInt(),
            0xFFfb5607.toInt(),
            0xFF8338ec.toInt(),
            0xFF3a86ff.toInt(),
            0xFF06d6a0.toInt()
        )
        return palette[(idx + level - 1) % palette.size]
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        val bw = min(w * 0.7f, Ui.dp(260f))
        val bh = Ui.dp(54f)
        val cx = w / 2f
        val cy = h * 0.78f

        btnPlay.rect.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
        btnRetry.rect.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
        btnMenu.rect.set(cx - bw / 2f, cy + bh * 0.7f, cx + bw / 2f, cy + bh * 1.7f)
    }

    override fun update(dt: Float) {
        if (state != STATE_PLAYING) return

        towerAngle += (targetTowerAngle - towerAngle) * min(1f, dt * 15f)

        if (!isSmashing) {
            ballVy += 18f * dt
            ballY += ballVy * dt
        } else {
            ballY += 25f * dt
            ballVy = 15f
        }

        val currentRingIndex = kotlin.math.floor(ballY).toInt()
        
        if (currentRingIndex >= 0 && currentRingIndex < NUM_RINGS) {
            if (ringActive[currentRingIndex]) {
                val gap = ringGapAngles[currentRingIndex]
                val ballWorldAngle = kotlin.math.PI.toFloat() * 0.5f
                var diff = (gap + towerAngle - ballWorldAngle) % (2f * kotlin.math.PI.toFloat())
                if (diff < 0) diff += 2f * kotlin.math.PI.toFloat()
                if (diff > kotlin.math.PI.toFloat()) diff -= 2f * kotlin.math.PI.toFloat()

                val gapSize = 0.8f

                if (kotlin.math.abs(diff) < gapSize * 0.5f) {
                    ringActive[currentRingIndex] = false
                    score += 10 * level
                    consecutiveDrops++
                    
                    if (consecutiveDrops >= 3) {
                        isSmashing = true
                    }

                    ballVy = -9f
                    spawnShatter(currentRingIndex, ringColors[currentRingIndex])
                } else {
                    if (isSmashing) {
                        ringActive[currentRingIndex] = false
                        score += 20 * level
                        consecutiveDrops++
                        spawnShatter(currentRingIndex, ringColors[currentRingIndex])
                        ballVy = -6f
                    } else {
                        val sector = ((diff + kotlin.math.PI.toFloat()) / (kotlin.math.PI.toFloat() * 0.5f)).toInt() % 4
                        val isHazardHit = (ringHazards[currentRingIndex] and (1 shl sector)) != 0

                        if (isHazardHit) {
                            gameOver()
                            return
                        } else {
                            ballY = currentRingIndex.toFloat()
                            ballVy = -11.5f
                            consecutiveDrops = 0
                            isSmashing = false
                        }
                    }
                }
            }
        }

        if (ballY > NUM_RINGS.toFloat() + 1f) {
            level++
            score += 100 * level
            ballY = -1f
            ballVy = 0f
            consecutiveDrops = 0
            isSmashing = false
            for (i in 0 until NUM_RINGS) {
                ringActive[i] = true
                ringGapAngles[i] = Random.nextFloat() * kotlin.math.PI.toFloat() * 2f
                ringHazards[i] = if (i > 1 && Random.nextFloat() < 0.4f) (1 shl Random.nextInt(4)) else 0
                ringColors[i] = getRingColor(i)
            }
        }

        if (ballY < -2f) {
            ballY = -2f
            ballVy = max(0f, ballVy)
        }

        if (isSmashing && ballVy > 0 && currentRingIndex >= NUM_RINGS - 1) {
            isSmashing = false
        }

        for (p in particles) {
            if (!p.active) continue
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.z += p.vz * dt
            p.vy += 15f * dt
            p.life -= dt
            if (p.life <= 0f) p.active = false
        }

        app.invalidate()
    }

    private fun spawnShatter(ringIdx: Int, color: Int) {
        for (i in 0 until 6) {
            val p = particles.firstOrNull { !it.active } ?: continue
            p.active = true
            p.x = 0f
            p.y = ringIdx.toFloat()
            p.z = 0f
            val angle = Random.nextFloat() * kotlin.math.PI.toFloat() * 2f
            val speed = 4f + Random.nextFloat() * 6f
            p.vx = cos(angle) * speed
            p.vy = -2f - Random.nextFloat() * 4f
            p.vz = sin(angle) * speed
            p.color = color
            p.life = 0.6f + Random.nextFloat() * 0.4f
        }
    }

    private fun gameOver() {
        state = STATE_GAMEOVER
        stopLoop()
        saveHighScore()
        app.invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (state == STATE_MENU) {
            if (e.action == MotionEvent.ACTION_UP && buttons.onTouch(e, app)) return true
        } else if (state == STATE_GAMEOVER) {
            if (e.action == MotionEvent.ACTION_UP && buttons.onTouch(e, app)) return true
        } else if (state == STATE_PLAYING) {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = e.x
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - dragStartX
                    dragStartX = e.x
                    targetTowerAngle += dx * 0.008f
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    override fun onBack(): Boolean {
        if (state == STATE_PLAYING || state == STATE_GAMEOVER) {
            state = STATE_MENU
            stopLoop()
            app.invalidate()
            return true
        }
        return super.onBack()
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }

    override fun draw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        pBg.color = 0xFF0B0914.toInt()
        c.drawRect(0f, 0f, w, h, pBg)

        if (state == STATE_PLAYING || state == STATE_GAMEOVER) {
            pBg.color = 0x33FFFFFF
            rectF.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
            c.drawRoundRect(rectF, Ui.dp(10f), Ui.dp(10f), pBg)
            Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(33f), Ui.dp(28f), Ui.TEXT, true)
        }

        if (state == STATE_MENU) {
            drawMenu(c, w, h)
            return
        }

        val cx = w / 2f
        val startY = h * 0.2f
        val ringSpacing = Ui.dp(38f)
        val towerRadius = min(w * 0.35f, Ui.dp(140f))

        pPillar.color = 0xFF1E1B2E.toInt()
        c.drawRect(cx - Ui.dp(8f), startY - ringSpacing, cx + Ui.dp(8f), startY + (NUM_RINGS + 1) * ringSpacing, pPillar)

        for (i in 0 until NUM_RINGS) {
            if (!ringActive[i]) continue
            val ry = startY + i * ringSpacing
            val ellipseH = towerRadius * 0.35f

            rectF.set(cx - towerRadius, ry - ellipseH, cx + towerRadius, ry + ellipseH)

            pRing.color = ringColors[i]
            pRing.strokeWidth = if (i == kotlin.math.floor(ballY).toInt()) 18f else 12f
            
            val gap = ringGapAngles[i] + towerAngle
            val gapDeg = Math.toDegrees(gap.toDouble()).toFloat()
            
            c.drawArc(rectF, gapDeg + 45f, 270f, false, pRing)

            if (ringHazards[i] != 0) {
                pHazard.color = 0xFFFF3333.toInt()
                c.drawArc(rectF, gapDeg + 135f, 90f, false, pHazard)
            }
        }

        val ballScreenY = startY + ballY * ringSpacing
        val ballRadius = Ui.dp(12f)
        pBall.color = if (isSmashing) 0xFFFFEE00.toInt() else 0xFFFF006E.toInt()
        pGlow.color = 0x44FF006E.toInt()

        c.drawCircle(cx, ballScreenY + 4f, ballRadius * 1.4f, pGlow)
        c.drawCircle(cx, ballScreenY, ballRadius, pBall)

        for (p in particles) {
            if (!p.active) continue
            val px = cx + p.x * (towerRadius * 0.25f)
            val py = startY + p.y * ringSpacing
            pParticle.color = p.color
            c.drawCircle(px, py, Ui.dp(4f) * (p.life / 1f), pParticle)
        }

        Ui.textLeft(c, "SCORE: $score", Ui.dp(20f), Ui.dp(70f), Ui.dp(18f), Ui.TEXT, true)
        Ui.textLeft(c, "LEVEL $level", Ui.dp(20f), Ui.dp(98f), Ui.dp(14f), Ui.ACCENT, true)

        if (consecutiveDrops >= 2) {
            Ui.textCenter(c, "🔥 SMASH COMBO x$consecutiveDrops", cx, h * 0.12f, Ui.dp(16f), 0xFFFFBE0B.toInt(), true)
        }

        if (state == STATE_GAMEOVER) {
            pBg.color = 0xCC0B0914.toInt()
            c.drawRect(0f, 0f, w, h, pBg)

            Ui.textCenter(c, "GAME OVER", cx, h * 0.35f, Ui.dp(36f), 0xFFFF3333.toInt(), true)
            Ui.textCenter(c, "FINAL SCORE: $score", cx, h * 0.44f, Ui.dp(22f), Ui.TEXT, true)
            Ui.textCenter(c, "BEST: $highScore", cx, h * 0.50f, Ui.dp(16f), Ui.MUTED, false)

            buttons.draw(c)
        }
    }

    private fun drawMenu(c: Canvas, w: Float, h: Float) {
        val cx = w / 2f

        Ui.textCenter(c, "SPIRAL BOUNCE", cx, h * 0.28f, Ui.dp(38f), 0xFFFF006E.toInt(), true)
        Ui.textCenter(c, "Drop ball through ring gaps & smash!", cx, h * 0.36f, Ui.dp(15f), Ui.MUTED, false)
        Ui.textCenter(c, "HIGH SCORE: $highScore", cx, h * 0.44f, Ui.dp(18f), Ui.TEXT, true)

        buttons.draw(c)
    }
}
