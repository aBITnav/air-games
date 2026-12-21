// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.flappy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class FlappyPlaneGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "flappy",
            name = "Flappy Plane",
            tagline = "Tap to dodge the clouds",
            color = 0xFF48CAE4.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> FlappyPlaneGame(app, session) }

        private const val STATE_READY = 0
        private const val STATE_PLAYING = 1
        private const val STATE_GAMEOVER = 2
    }

    private var gameState = STATE_READY
    private var score = 0
    private var bestScore = 0

    // Plane physics
    private var planeX = 0f
    private var planeY = 0f
    private var planeVy = 0f
    private var planeRadius = 24f
    private var planeRotation = 0f

    // Constants
    private val gravity = 1100f
    private val flapPower = -420f
    private val scrollSpeed = 260f

    // Pipes (Clouds / Towers)
    private class Pipe {
        var x = 0f
        var topHeight = 0f
        var bottomY = 0f
        var passed = false
        var active = false
    }

    private val maxPipes = 4
    private val pipes = Array(maxPipes) { Pipe() }
    private var pipeSpawnTimer = 0f
    private var pipeInterval = 1.6f
    private var pipeGap = 200f
    private var pipeWidth = 72f

    // Parallax clouds & mountains
    private class Cloud(var x: Float, var y: Float, var speed: Float, var size: Float)
    private val clouds = Array(6) { Cloud(0f, 0f, 0f, 0f) }

    // UI & paints
    private val planePath = Path()
    private val tempRect = RectF()
    private val cloudPath = Path()
    private val mountainPath = Path()

    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF
        style = Paint.Style.FILL
    }
    private val mountainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2B3A42.toInt()
        style = Paint.Style.FILL
    }
    private val pipePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3A506B.toInt()
        style = Paint.Style.FILL
    }
    private val pipeCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF5BC0BE.toInt()
        style = Paint.Style.FILL
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF48CAE4.toInt()
        style = Paint.Style.FILL
    }
    private val wingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF70A6.toInt()
        style = Paint.Style.FILL
    }
    private val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE0FBFC.toInt()
        style = Paint.Style.FILL
    }
    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE0FBFC.toInt()
        textSize = 48f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    init {
        loadBestScore()
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("flappy_best", 0)
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("flappy_best", bestScore).apply()
        }
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        planeRadius = Ui.dp(22f)
        pipeWidth = Ui.dp(70f)
        pipeGap = Ui.dp(170f)

        planeX = w * 0.28f
        if (gameState == STATE_READY) {
            planeY = h * 0.45f
            planeVy = 0f
            planeRotation = 0f
        }

        // Initialize parallax clouds
        for (i in clouds.indices) {
            clouds[i].x = Random.nextFloat() * w * 1.5f
            clouds[i].y = Random.nextFloat() * (h * 0.6f)
            clouds[i].speed = scrollSpeed * (0.2f + Random.nextFloat() * 0.3f)
            clouds[i].size = Ui.dp(40f + Random.nextFloat() * 60f)
        }
    }

    private fun resetGame() {
        score = 0
        planeY = height * 0.45f
        planeVy = 0f
        planeRotation = 0f
        pipeSpawnTimer = 0f
        for (p in pipes) {
            p.active = false
        }
        gameState = STATE_PLAYING
        startLoop()
    }

    override fun update(dt: Float) {
        if (width == 0 || height == 0) return

        // Update clouds
        for (c in clouds) {
            c.x -= c.speed * dt
            if (c.x < -c.size * 2f) {
                c.x = width + c.size * 2f
                c.y = Random.nextFloat() * (height * 0.6f)
            }
        }

        if (gameState == STATE_PLAYING) {
            // Apply gravity & velocity
            planeVy += gravity * dt
            planeY += planeVy * dt

            // Smooth rotation based on velocity
            val targetRot = (planeVy / 12f).coerceIn(-45f, 75f)
            planeRotation += (targetRot - planeRotation) * (10f * dt)

            // Floor / ceiling collision
            if (planeY - planeRadius < 0f) {
                planeY = planeRadius
                planeVy = 0f
            }
            if (planeY + planeRadius > height - Ui.dp(60f)) {
                gameState = STATE_GAMEOVER
                saveBestScore()
                stopLoop()
                invalidate()
                return
            }

            // Pipe spawning
            pipeSpawnTimer += dt
            if (pipeSpawnTimer >= pipeInterval) {
                pipeSpawnTimer = 0f
                spawnPipe()
            }

            // Update pipes
            val moveDist = scrollSpeed * dt
            for (p in pipes) {
                if (!p.active) continue
                p.x -= moveDist

                // Check if passed
                if (!p.passed && p.x + pipeWidth < planeX) {
                    p.passed = true
                    score++
                    // Slight progression
                    if (score % 5 == 0 && pipeGap > Ui.dp(130f)) {
                        pipeGap -= Ui.dp(4f)
                    }
                }

                // Recycle offscreen pipe
                if (p.x < -pipeWidth - 20f) {
                    p.active = false
                }

                // Collision detection
                if (isCollidingWithPipe(p)) {
                    gameState = STATE_GAMEOVER
                    saveBestScore()
                    stopLoop()
                    invalidate()
                    return
                }
            }

            invalidate()
        }
    }

    private fun spawnPipe() {
        for (p in pipes) {
            if (!p.active) {
                p.x = width + 50f
                p.passed = false
                val minTop = Ui.dp(60f)
                val maxTop = height - Ui.dp(160f) - pipeGap
                p.topHeight = minTop + Random.nextFloat() * (maxTop - minTop).coerceAtLeast(10f)
                p.bottomY = p.topHeight + pipeGap
                p.active = true
                break
            }
        }
    }

    private fun isCollidingWithPipe(p: Pipe): Boolean {
        // Plane bounding box / circle check against top and bottom pipe rects
        val left = planeX - planeRadius * 0.7f
        val right = planeX + planeRadius * 0.7f
        val top = planeY - planeRadius * 0.7f
        val bottom = planeY + planeRadius * 0.7f

        // Check horizontal overlap with pipe
        if (right > p.x && left < p.x + pipeWidth) {
            // Check vertical gap
            if (top < p.topHeight || bottom > p.bottomY) {
                return true
            }
        }
        return false
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            // Back button check
            if (x < Ui.dp(60f) && y < Ui.dp(60f)) {
                return super.onTouch(e)
            }

            if (gameState == STATE_READY) {
                resetGame()
                return true
            } else if (gameState == STATE_PLAYING) {
                planeVy = flapPower
                planeRotation = -30f
                return true
            } else if (gameState == STATE_GAMEOVER) {
                // Check retry button click if rendered, or tap anywhere
                resetGame()
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        // Background sky gradient simulation (deep night/sunset or bright sky)
        c.drawColor(0xFF1B263B.toInt())

        // Draw parallax clouds
        for (cl in clouds) {
            c.drawCircle(cl.x, cl.y, cl.size, cloudPaint)
            c.drawCircle(cl.x + cl.size * 0.5f, cl.y - cl.size * 0.2f, cl.size * 0.7f, cloudPaint)
        }

        // Draw distant mountains silhouette
        mountainPath.rewind()
        mountainPath.moveTo(0f, height.toFloat())
        var mx = 0f
        var mh = height * 0.75f
        mountainPath.lineTo(0f, mh)
        while (mx < width + 100f) {
            mx += 180f
            mh = height * (0.65f + 0.15f * sin((mx + scrollSpeed * 0.1f).toDouble()).toFloat())
            mountainPath.lineTo(mx, mh)
        }
        mountainPath.lineTo(width.toFloat(), height.toFloat())
        mountainPath.close()
        c.drawPath(mountainPath, mountainPaint)

        // Draw ground strip at bottom
        tempRect.set(0f, height - Ui.dp(50f), width.toFloat(), height.toFloat())
        Ui.roundRect(c, tempRect, 0f, 0xFF0D1B2A.toInt())

        // Draw pipes (Clouds / Towers)
        for (p in pipes) {
            if (!p.active) continue

            // Top pipe
            tempRect.set(p.x, 0f, p.x + pipeWidth, p.topHeight)
            c.drawRoundRect(tempRect, Ui.dp(8f), Ui.dp(8f), pipePaint)
            // Pipe cap lip
            tempRect.set(p.x - Ui.dp(4f), p.topHeight - Ui.dp(16f), p.x + pipeWidth + Ui.dp(4f), p.topHeight)
            c.drawRoundRect(tempRect, Ui.dp(4f), Ui.dp(4f), pipeCapPaint)

            // Bottom pipe
            tempRect.set(p.x, p.bottomY, p.x + pipeWidth, height.toFloat() - Ui.dp(50f))
            c.drawRoundRect(tempRect, Ui.dp(8f), Ui.dp(8f), pipePaint)
            // Pipe cap lip
            tempRect.set(p.x - Ui.dp(4f), p.bottomY, p.x + pipeWidth + Ui.dp(4f), p.bottomY + Ui.dp(16f))
            c.drawRoundRect(tempRect, Ui.dp(4f), Ui.dp(4f), pipeCapPaint)
        }

        // Draw Player Plane
        c.save()
        c.translate(planeX, planeY)
        c.rotate(planeRotation)

        // Plane fuselage (stylish paper/jet shape matching app logo)
        planePath.rewind()
        planePath.moveTo(planeRadius * 1.3f, 0f)       // nose
        planePath.lineTo(-planeRadius * 1.1f, -planeRadius * 0.6f) // top wing/tail
        planePath.lineTo(-planeRadius * 0.6f, 0f)      // body rear
        planePath.lineTo(-planeRadius * 1.1f, planeRadius * 0.6f)  // bottom tail
        planePath.close()
        c.drawPath(planePath, bodyPaint)

        // Wing detail
        planePath.rewind()
        planePath.moveTo(-planeRadius * 0.2f, 0f)
        planePath.lineTo(-planeRadius * 0.8f, -planeRadius * 0.9f)
        planePath.lineTo(-planeRadius * 0.4f, 0f)
        planePath.close()
        c.drawPath(planePath, wingPaint)

        // Cockpit window
        c.drawCircle(planeRadius * 0.3f, -planeRadius * 0.15f, planeRadius * 0.35f, windowPaint)

        c.restore()

        // HUD / Score
        if (gameState == STATE_PLAYING || gameState == STATE_GAMEOVER) {
            scorePaint.textSize = Ui.dp(36f)
            c.drawText(score.toString(), width * 0.5f, Ui.dp(60f), scorePaint)
        }

        // State Overlays
        if (gameState == STATE_READY) {
            Ui.textCenter(c, "TAP TO FLY", width * 0.5f, height * 0.35f, Ui.dp(28f), 0xFFE0FBFC.toInt(), true)
            Ui.textCenter(c, "Tap anywhere to flap and avoid the towers", width * 0.5f, height * 0.42f, Ui.dp(14f), 0xFF8D99AE.toInt(), false)
        } else if (gameState == STATE_GAMEOVER) {
            // Semi-transparent overlay card
            tempRect.set(width * 0.15f, height * 0.3f, width * 0.85f, height * 0.68f)
            Ui.roundRect(c, tempRect, Ui.dp(16f), 0xEE1B263B.toInt())
            Ui.roundRect(c, tempRect, Ui.dp(16f), 0xFF48CAE4.toInt()) // border effect via color

            Ui.textCenter(c, "GAME OVER", width * 0.5f, height * 0.37f, Ui.dp(26f), 0xFFFF70A6.toInt(), true)
            Ui.textCenter(c, "Score: $score", width * 0.5f, height * 0.45f, Ui.dp(20f), 0xFFE0FBFC.toInt(), true)
            Ui.textCenter(c, "Best: $bestScore", width * 0.5f, height * 0.51f, Ui.dp(16f), 0xFF8D99AE.toInt(), false)

            // Retry button prompt
            tempRect.set(width * 0.3f, height * 0.57f, width * 0.7f, height * 0.64f)
            Ui.roundRect(c, tempRect, Ui.dp(22f), 0xFF5BC0BE.toInt())
            Ui.textCenter(c, "PLAY AGAIN", width * 0.5f, height * 0.61f, Ui.dp(16f), 0xFF0D1B2A.toInt(), true)
        }

        // Back button
        tempRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        Ui.roundRect(c, tempRect, Ui.dp(12f), 0x55FFFFFF)
        Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(30f), Ui.dp(28f), 0xFFFFFFFF.toInt(), true)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
