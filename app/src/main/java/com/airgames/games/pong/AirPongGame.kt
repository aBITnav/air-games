// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.pong

import android.graphics.Canvas
import android.graphics.Paint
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class AirPongGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "pong",
            name = "Air Pong",
            tagline = "Neon paddle duel to 7",
            color = 0xFF3F88C5.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Arcade"
        ) { app, session -> AirPongGame(app, session) }

        private const val STATE_READY = 0
        private const val STATE_PLAYING = 1
        private const val STATE_GAMEOVER = 2

        private const val WIN_SCORE = 7
    }

    private var gameState = STATE_READY
    private var scoreHost = 0
    private var scoreGuest = 0
    private var winner = -1 // 0 = host, 1 = guest

    // Court dimensions (logical)
    private val courtW = 600f
    private val courtH = 1000f
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    // Paddles & Ball
    private var paddleW = 140f
    private var paddleH = 24f
    private var p0X = 300f // bottom (host / local in SP)
    private var p1X = 300f // top (guest / bot)
    private var p0Y = 920f
    private var p1Y = 80f

    private var ballX = 300f
    private var ballY = 500f
    private var ballVx = 0f
    private var ballVy = 0f
    private var ballRadius = 14f
    private var ballSpeed = 500f

    // Trail points ring buffer
    private class TrailPoint {
        var x = 0f
        var y = 0f
    }
    private val trail = Array(10) { TrailPoint() }
    private var trailIndex = 0
    private var trailTimer = 0f

    // Controls
    private var dragging = false
    private var lastNetSync = 0f

    // UI Buttons
    private val buttons = ButtonSet()
    private val backBtnRect = RectF()

    // Paints (zero allocation in draw)
    private val paintCourtBg = Paint().apply { color = 0xFF0D1B2A.toInt(); style = Paint.Style.FILL }
    private val paintCourtBorder = Paint().apply { color = 0xFF1B263B.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f }
    private val paintNet = Paint().apply { color = 0xFF415A77.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(15f, 15f), 0f) }
    private val paintPaddleHost = Paint().apply { color = 0xFF3F88C5.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val paintPaddleGuest = Paint().apply { color = 0xFFFF5964.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val paintBall = Paint().apply { color = 0xFFE0FBFC.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val paintBallGlow = Paint().apply { color = 0x33E0FBFC.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val paintTrail = Paint().apply { color = 0x553F88C5.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val paintText = Paint().apply { color = 0xFFE0FBFC.toInt(); isAntiAlias = true; textAlign = Paint.Align.CENTER }
    private val rectF = RectF()

    init {
        setupButtons()
    }

    private fun setupButtons() {
        buttons.clear()
        buttons.add(Button("Tap to Start", 0xFF3F88C5.toInt(), null) {
            startMatch()
        })
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        // Fit court maintaining aspect ratio inside screen with some padding for HUD/back button
        val availH = h.toFloat() - Ui.dp(80f)
        val availW = w.toFloat() - Ui.dp(32f)

        scale = min(availW / courtW, availH / courtH)
        offsetX = (w.toFloat() - courtW * scale) / 2f
        offsetY = Ui.dp(50f) + (availH - courtH * scale) / 2f

        backBtnRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
    }

    private fun startMatch() {
        scoreHost = 0
        scoreGuest = 0
        winner = -1
        gameState = STATE_PLAYING
        resetBall(Random.nextBoolean())
        startLoop()
    }

    private fun resetBall(towardsHost: Boolean) {
        ballX = courtW / 2f
        ballY = courtH / 2f
        ballSpeed = 500f
        val angle = (Random.nextFloat() * 0.6f - 0.3f) * kotlin.math.PI.toFloat()
        val dir = if (towardsHost) 1f else -1f
        ballVx = ballSpeed * sin(angle)
        ballVy = ballSpeed * cos(angle) * dir
        for (tp in trail) {
            tp.x = ballX
            tp.y = ballY
        }
    }

    override fun update(dt: Float) {
        if (gameState != STATE_PLAYING) return

        val isHost = session.isHost || !session.isOnline

        if (isHost) {
            // Host logic / Single player bot logic
            if (!session.isOnline) {
                // Bot logic for top paddle (p1)
                val targetX = ballX
                val diff = targetX - p1X
                val botSpeed = 400f * dt
                p1X += if (abs(diff) < botSpeed) diff else kotlin.math.sign(diff) * botSpeed
                p1X = p1X.coerceIn(paddleW / 2f, courtW - paddleW / 2f)
            }

            // Ball physics
            ballX += ballVx * dt
            ballY += ballVy * dt

            // Wall bounces (left/right)
            if (ballX < ballRadius) {
                ballX = ballRadius
                ballVx = -ballVx
            } else if (ballX > courtW - ballRadius) {
                ballX = courtW - ballRadius
                ballVx = -ballVx
            }

            // Paddle collisions
            val p0Rect = RectF(p0X - paddleW / 2f, p0Y - paddleH / 2f, p0X + paddleW / 2f, p0Y + paddleH / 2f)
            val p1Rect = RectF(p1X - paddleW / 2f, p1Y - paddleH / 2f, p1X + paddleW / 2f, p1Y + paddleH / 2f)

            // Bottom paddle (Host / p0)
            if (ballY + ballRadius >= p0Rect.top && ballY - ballRadius <= p0Rect.bottom && ballX >= p0Rect.left && ballX <= p0Rect.right && ballVy > 0) {
                val hitOffset = (ballX - p0X) / (paddleW / 2f) // -1 to 1
                val bounceAngle = hitOffset * 1.1f // max ~63 degrees
                ballSpeed = min(ballSpeed * 1.05f, 950f)
                ballVx = ballSpeed * sin(bounceAngle)
                ballVy = -ballSpeed * cos(bounceAngle)
                ballY = p0Rect.top - ballRadius
            }

            // Top paddle (Guest / p1)
            if (ballY - ballRadius <= p1Rect.bottom && ballY + ballRadius >= p1Rect.top && ballX >= p1Rect.left && ballX <= p1Rect.right && ballVy < 0) {
                val hitOffset = (ballX - p1X) / (paddleW / 2f)
                val bounceAngle = hitOffset * 1.1f
                ballSpeed = min(ballSpeed * 1.05f, 950f)
                ballVx = ballSpeed * sin(bounceAngle)
                ballVy = -ballSpeed * cos(bounceAngle)
                ballY = p1Rect.bottom + ballRadius
            }

            // Scoring / Out of bounds
            if (ballY < 0f) {
                // Host scores
                scoreHost++
                if (scoreHost >= WIN_SCORE) {
                    winner = 0
                    gameState = STATE_GAMEOVER
                    stopLoop()
                } else {
                    resetBall(true)
                }
            } else if (ballY > courtH) {
                // Guest scores
                scoreGuest++
                if (scoreGuest >= WIN_SCORE) {
                    winner = 1
                    gameState = STATE_GAMEOVER
                    stopLoop()
                } else {
                    resetBall(false)
                }
            }

            // Trail update
            trailTimer += dt
            if (trailTimer >= 0.03f) {
                trailTimer = 0f
                trail[trailIndex].x = ballX
                trail[trailIndex].y = ballY
                trailIndex = (trailIndex + 1) % trail.size
            }

            // Broadcast state if online host
            if (session.isOnline) {
                lastNetSync += dt
                if (lastNetSync >= 0.04f) {
                    lastNetSync = 0f
                    val bx = (ballX / courtW * 1000f).toInt()
                    val by = (ballY / courtH * 1000f).toInt()
                    val p0x = (p0X / courtW * 1000f).toInt()
                    val p1x = (p1X / courtW * 1000f).toInt()
                    session.broadcast("s|$bx|$by|$p0x|$p1x|$scoreHost|$scoreGuest|$winner")
                }
            }
        } else {
            // Guest logic: send paddle position to host
            lastNetSync += dt
            if (lastNetSync >= 0.04f) {
                lastNetSync = 0f
                val myNorm = (p0X / courtW * 1000f).toInt()
                session.sendToHost("a|p|$myNorm")
            }
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        val isHost = session.isHost

        if (isHost && parts[0] == "a" && parts.size >= 3 && parts[1] == "p") {
            // Guest sent paddle pos
            val norm = parts[2].toFloatOrNull() ?: 500f
            // Guest's paddle is p1 on host side, mapped inverted if needed, but here p1X is top
            p1X = (norm / 1000f) * courtW
            p1X = p1X.coerceIn(paddleW / 2f, courtW - paddleW / 2f)
        } else if (!isHost && parts[0] == "s" && parts.size >= 8) {
            // Received state update from host
            val bx = parts[1].toFloat() / 1000f * courtW
            val by = parts[2].toFloat() / 1000f * courtH
            // On guest screen, invert coordinates so guest is always at the bottom!
            ballX = courtW - bx
            ballY = courtH - by

            val hostP0 = parts[3].toFloat() / 1000f * courtW
            val guestP1 = parts[4].toFloat() / 1000f * courtW

            // Guest sees host's paddle at top (p1) and their own paddle at bottom (p0)
            p1X = courtW - hostP0
            p0X = courtW - guestP1

            scoreHost = parts[5].toIntOrNull() ?: scoreHost
            scoreGuest = parts[6].toIntOrNull() ?: scoreGuest
            winner = parts[7].toIntOrNull() ?: -1

            if (winner != -1 && gameState != STATE_GAMEOVER) {
                // Remap winner for guest perspective
                gameState = STATE_GAMEOVER
                stopLoop()
            } else if (gameState == STATE_READY) {
                gameState = STATE_PLAYING
                startLoop()
            }

            // Trail update for guest
            trailTimer += 0.02f
            if (trailTimer >= 0.03f) {
                trailTimer = 0f
                trail[trailIndex].x = ballX
                trail[trailIndex].y = ballY
                trailIndex = (trailIndex + 1) % trail.size
            }
        } else if (parts[0] == "a" && parts.size >= 2 && parts[1] == "restart") {
            startMatch()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y

        // Back button check
        if (backBtnRect.contains(x, y)) {
            if (e.action == MotionEvent.ACTION_UP) {
                app.back()
            }
            return true
        }

        if (gameState == STATE_READY || gameState == STATE_GAMEOVER) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                if (gameState == STATE_GAMEOVER && session.isOnline && session.isHost) {
                    session.broadcast("a|restart")
                }
                startMatch()
            }
            return true
        }

        // Gameplay touch: drag horizontally in bottom half
        when (e.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                // Convert screen x to logical court x
                val logicalX = (x - offsetX) / scale
                p0X = logicalX.coerceIn(paddleW / 2f, courtW - paddleW / 2f)
                dragging = true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
            }
        }
        return true
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF0B132B.toInt())

        c.save()
        c.translate(offsetX, offsetY)
        c.scale(scale, scale)

        // Court background
        rectF.set(0f, 0f, courtW, courtH)
        c.drawRect(rectF, paintCourtBg)
        c.drawRect(rectF, paintCourtBorder)

        // Center net
        c.drawLine(0f, courtH / 2f, courtW, courtH / 2f, paintNet)

        // Center circle
        c.drawCircle(courtW / 2f, courtH / 2f, 80f, paintNet)

        // Ball trail
        for (i in trail.indices) {
            val tp = trail[(trailIndex + i) % trail.size]
            val alphaFactor = (i + 1).toFloat() / trail.size
            paintTrail.alpha = (80 * alphaFactor).toInt()
            c.drawCircle(tp.x, tp.y, ballRadius * alphaFactor, paintTrail)
        }

        // Ball glow & ball
        c.drawCircle(ballX, ballY, ballRadius * 1.8f, paintBallGlow)
        c.drawCircle(ballX, ballY, ballRadius, paintBall)

        // Paddles
        // Host / Bottom paddle (p0)
        rectF.set(p0X - paddleW / 2f, p0Y - paddleH / 2f, p0X + paddleW / 2f, p0Y + paddleH / 2f)
        Ui.roundRect(c, rectF, 12f, paintPaddleHost.color)

        // Guest / Top paddle (p1)
        rectF.set(p1X - paddleW / 2f, p1Y - paddleH / 2f, p1X + paddleW / 2f, p1Y + paddleH / 2f)
        Ui.roundRect(c, rectF, 12f, paintPaddleGuest.color)

        // Scores inside court (subtle)
        paintText.textSize = 64f
        paintText.color = 0x33FFFFFF.toInt()
        c.drawText(scoreGuest.toString(), courtW / 2f, courtH / 2f - 40f, paintText)
        c.drawText(scoreHost.toString(), courtW / 2f, courtH / 2f + 90f, paintText)

        c.restore()

        // Top HUD & Scores
        Ui.textLeft(c, "Host: $scoreHost", Ui.dp(70f), Ui.dp(35f), 18f, 0xFF3F88C5.toInt(), true)
        val guestLabel = if (session.isOnline) {
            val remoteId = session.players.firstOrNull { it.id != session.localId }?.id
            if (remoteId != null) session.nameOf(remoteId) else "Guest"
        } else {
            "Bot"
        }
        Ui.textLeft(c, "$guestLabel: $scoreGuest", Ui.dp(220f), Ui.dp(35f), 18f, 0xFFFF5964.toInt(), true)

        // Draw back button
        Ui.roundRect(c, backBtnRect, Ui.dp(10f), 0xFF1B263B.toInt())
        Ui.textCenter(c, "‹", backBtnRect.centerX(), backBtnRect.centerY() + Ui.dp(2f), 28f, 0xFFE0FBFC.toInt(), true)

        // Game Over overlay
        if (gameState == STATE_GAMEOVER) {
            rectF.set(0f, 0f, app.width.toFloat(), app.height.toFloat())
            paintCourtBg.alpha = 200
            c.drawRect(rectF, paintCourtBg)
            paintCourtBg.alpha = 255

            val winText = if (winner == 0) "You Win! 🎉" else "$guestLabel Wins!"
            Ui.textCenter(c, winText, app.width / 2f, app.height / 2f - 40f, 36f, 0xFFE0FBFC.toInt(), true)
            Ui.textCenter(c, "Tap anywhere to play again", app.width / 2f, app.height / 2f + 20f, 18f, 0xFF8D99AE.toInt(), false)
        } else if (gameState == STATE_READY) {
            Ui.textCenter(c, "Drag horizontally to move paddle", app.width / 2f, app.height - Ui.dp(60f), 16f, 0xFF8D99AE.toInt(), false)
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
