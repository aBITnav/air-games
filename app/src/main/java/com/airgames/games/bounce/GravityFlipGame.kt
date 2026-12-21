// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.bounce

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
import kotlin.random.Random

class GravityFlipGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "bounce",
            name = "Gravity Flip",
            tagline = "Flip ceiling & floor fast",
            color = 0xFF06D6A0.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> GravityFlipGame(app, session) }
    }

    private enum class State { MENU, PLAYING, GAMEOVER }
    private var gameState = State.MENU

    private var score = 0
    private var bestScore = 0

    // Runner physics & properties
    private var playerX = 100f
    private var playerY = 0f
    private var playerVy = 0f
    private var isGravityTop = false // false = running on floor, true = running on ceiling
    private val playerSize = 36f

    // Scrolling speed & obstacles
    private var gameSpeed = 6f
    private var distanceTraveled = 0f

    private class Obstacle(
        var x: Float,
        var isTop: Boolean, // true = ceiling spike, false = floor spike / gap
        var type: Int, // 0 = spike triangle, 1 = floating block / gap barrier
        var w: Float,
        var h: Float
    )

    private class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var color: Int,
        var alpha: Float,
        var life: Float
    )

    private val obstacles = ArrayList<Obstacle>()
    private val particles = ArrayList<Particle>()
    private val trailPoints = ArrayList<FloatArray>() // x, y for neon ribbon trail

    // Buttons
    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", 0x33FFFFFF, null) {
        app.back()
    }
    private val playBtn = Button("TAP TO START", 0xFF06D6A0.toInt(), null) {
        startGame()
    }
    private val restartBtn = Button("PLAY AGAIN", 0xFF06D6A0.toInt(), null) {
        startGame()
    }

    // Preallocated paints & paths
    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val spikePath = Path()
    private val trailPath = Path()
    private val rectPool = RectF()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", 0)
        bestScore = prefs.getInt("bounce_best", 0)
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))

        val btnW = w * 0.6f
        val btnH = Ui.dp(56f)
        playBtn.rect.set((w - btnW) / 2f, h * 0.62f, (w + btnW) / 2f, h * 0.62f + btnH)
        restartBtn.rect.set((w - btnW) / 2f, h * 0.62f, (w + btnW) / 2f, h * 0.62f + btnH)

        if (gameState == State.MENU) {
            playerX = w * 0.25f
            playerY = h * 0.75f - playerSize
            isGravityTop = false
        }
    }

    private fun startGame() {
        score = 0
        distanceTraveled = 0f
        gameSpeed = width * 0.007f
        gameState = State.PLAYING
        playerX = width * 0.25f
        isGravityTop = false
        playerY = height * 0.75f - playerSize
        playerVy = 0f

        obstacles.clear()
        particles.clear()
        trailPoints.clear()

        startLoop()
    }

    override fun update(dt: Float) {
        if (gameState != State.PLAYING) return

        val floorY = height * 0.75f
        val ceilingY = height * 0.25f

        // Speed ramp up
        gameSpeed += 0.001f

        distanceTraveled += gameSpeed
        score = (distanceTraveled / 20f).toInt()

        // Gravity flip physics
        val targetY = if (isGravityTop) ceilingY else floorY - playerSize
        val gravityForce = if (isGravityTop) -2.5f else 2.5f

        playerVy += gravityForce
        playerY += playerVy

        // Clamp to tracks & snap when close
        if (isGravityTop) {
            if (playerY <= ceilingY) {
                playerY = ceilingY
                playerVy = 0f
            }
        } else {
            if (playerY >= floorY - playerSize) {
                playerY = floorY - playerSize
                playerVy = 0f
            }
        }

        // Add trail point
        trailPoints.add(floatArrayOf(playerX + playerSize / 2f, playerY + playerSize / 2f, if (isGravityTop) 1f else 0f))
        if (trailPoints.size > 40) {
            trailPoints.removeAt(0)
        }

        // Spawn obstacles
        if (obstacles.isEmpty() || obstacles[obstacles.size - 1].x < width - Random.nextInt(220, 420)) {
            val isTop = Random.nextBoolean()
            val type = Random.nextInt(0, 3) // 0: single spike, 1: double spike, 2: floating barrier
            val obsW = if (type == 1) Ui.dp(60f) else Ui.dp(36f)
            val obsH = if (type == 2) Ui.dp(50f) else Ui.dp(44f)
            obstacles.add(Obstacle(width.toFloat() + 50f, isTop, type, obsW, obsH))
        }

        // Update obstacles
        val it = obstacles.iterator()
        while (it.hasNext()) {
            val obs = it.next()
            obs.x -= gameSpeed
            if (obs.x < -100f) {
                it.remove()
                continue
            }

            // Collision detection
            // Player bounding box with slight inset for forgiving hitboxes
            val px = playerX + 6f
            val py = playerY + 6f
            val pw = playerSize - 12f
            val ph = playerSize - 12f

            val ox = obs.x
            val oy = if (obs.isTop) ceilingY else floorY - obs.h
            val oh = obs.h
            val ow = obs.w

            if (px < ox + ow && px + pw > ox && py < oy + oh && py + ph > oy) {
                triggerGameOver()
            }
        }

        // Update particles
        val pit = particles.iterator()
        while (pit.hasNext()) {
            val p = pit.next()
            p.x += p.vx
            p.y += p.vy
            p.life -= dt * 2f
            p.alpha = max(0f, p.life)
            if (p.life <= 0f) pit.remove()
        }

        invalidate()
    }

    private fun spawnFlipParticles() {
        val cx = playerX + playerSize / 2f
        val cy = playerY + playerSize / 2f
        for (i in 0..12) {
            val angle = Random.nextFloat() * kotlin.math.PI.toFloat() * 2f
            val speed = Random.nextFloat() * 6f + 2f
            particles.add(
                Particle(
                    cx, cy,
                    kotlin.math.cos(angle) * speed,
                    kotlin.math.sin(angle) * speed,
                    0xFF06D6A0.toInt(),
                    1f,
                    1f
                )
            )
        }
    }

    private fun triggerGameOver() {
        gameState = State.GAMEOVER
        stopLoop()
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", 0)
            prefs.edit().putInt("bounce_best", bestScore).apply()
        }
        invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            if (gameState == State.MENU) {
                if (backBtn.rect.contains(e.x, e.y)) {
                    app.back()
                    return true
                }
                if (playBtn.rect.contains(e.x, e.y)) {
                    startGame()
                    return true
                }
                // Also tap anywhere to start
                startGame()
                return true
            } else if (gameState == State.PLAYING) {
                // Flip gravity!
                isGravityTop = !isGravityTop
                playerVy = if (isGravityTop) -8f else 8f
                spawnFlipParticles()
                return true
            } else if (gameState == State.GAMEOVER) {
                if (restartBtn.rect.contains(e.x, e.y)) {
                    startGame()
                    return true
                }
                if (backBtn.rect.contains(e.x, e.y)) {
                    app.back()
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        // Background
        paintFill.color = 0xFF0B0914.toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintFill)

        val floorY = height * 0.75f
        val ceilingY = height * 0.25f

        // Tracks / rails background glow & lines
        paintFill.color = 0x1506D6A0.toInt()
        rectPool.set(0f, ceilingY, width.toFloat(), floorY)
        c.drawRect(rectPool, paintFill)

        // Ceiling track line
        paintStroke.color = 0xFF06D6A0.toInt()
        paintStroke.strokeWidth = 6f
        c.drawLine(0f, ceilingY, width.toFloat(), ceilingY, paintStroke)

        // Floor track line
        c.drawLine(0f, floorY, width.toFloat(), floorY, paintStroke)

        // Draw neon trail
        if (trailPoints.size > 1) {
            trailPath.reset()
            var first = true
            for (pt in trailPoints) {
                if (first) {
                    trailPath.moveTo(pt[0], pt[1])
                    first = false
                } else {
                    trailPath.lineTo(pt[0], pt[1])
                }
            }
            paintStroke.color = 0x8806D6A0.toInt()
            paintStroke.strokeWidth = 8f
            c.drawPath(trailPath, paintStroke)
        }

        // Draw obstacles
        for (obs in obstacles) {
            val oy = if (obs.isTop) ceilingY else floorY - obs.h
            if (obs.type == 2) {
                // Floating barrier block
                paintFill.color = 0xFFFF5964.toInt()
                Ui.roundRect(c, rectPool.apply { set(obs.x, oy, obs.x + obs.w, oy + obs.h) }, 8f, 0xFFFF5964.toInt())
            } else {
                // Spike triangles
                paintFill.color = 0xFFFF5964.toInt()
                spikePath.reset()
                if (obs.isTop) {
                    spikePath.moveTo(obs.x, ceilingY)
                    spikePath.lineTo(obs.x + obs.w / 2f, ceilingY + obs.h)
                    spikePath.lineTo(obs.x + obs.w, ceilingY)
                } else {
                    spikePath.moveTo(obs.x, floorY)
                    spikePath.lineTo(obs.x + obs.w / 2f, floorY - obs.h)
                    spikePath.lineTo(obs.x + obs.w, floorY)
                }
                spikePath.close()
                c.drawPath(spikePath, paintFill)
            }
        }

        // Draw particles
        for (p in particles) {
            paintFill.color = p.color
            paintFill.alpha = (p.alpha * 255).toInt()
            c.drawCircle(p.x, p.y, 6f, paintFill)
        }
        paintFill.alpha = 255

        // Draw player cube
        paintFill.color = 0xFFFFEE56.toInt()
        Ui.roundRect(c, rectPool.apply { set(playerX, playerY, playerX + playerSize, playerY + playerSize) }, 8f, 0xFFFFEE56.toInt())

        // Inner glowing core
        paintFill.color = 0xFF06D6A0.toInt()
        Ui.roundRect(c, rectPool.apply { set(playerX + 8f, playerY + 8f, playerX + playerSize - 8f, playerY + playerSize - 8f) }, 4f, 0xFF06D6A0.toInt())

        // HUD Score
        if (gameState == State.PLAYING || gameState == State.GAMEOVER) {
            Ui.textCenter(c, "$score", width / 2f, Ui.dp(50f), 36f, Ui.TEXT, true)
        }

        // Menu / Overlay
        if (gameState == State.MENU) {
            Ui.textCenter(c, "GRAVITY FLIP", width / 2f, height * 0.35f, 40f, Ui.TEXT, true)
            Ui.textCenter(c, "Tap anywhere to flip ceiling & floor!", width / 2f, height * 0.45f, 16f, Ui.MUTED, false)

            buttonSet.clear()
            buttonSet.add(playBtn)
            playBtn.draw(c)
        } else if (gameState == State.GAMEOVER) {
            // Semi-transparent overlay
            paintFill.color = 0xAA0B0914.toInt()
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintFill)

            Ui.textCenter(c, "GAME OVER", width / 2f, height * 0.32f, 40f, 0xFFFF5964.toInt(), true)
            Ui.textCenter(c, "Score: $score", width / 2f, height * 0.43f, 24f, Ui.TEXT, true)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, height * 0.50f, 18f, Ui.MUTED, false)

            buttonSet.clear()
            buttonSet.add(restartBtn)
            restartBtn.draw(c)
        }

        // Back button always visible on menu / playing / gameover
        backBtn.draw(c)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
