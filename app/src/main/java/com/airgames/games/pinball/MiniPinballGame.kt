// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.pinball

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
import kotlin.math.*
import kotlin.random.Random

class MiniPinballGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "pinball",
            name = "Mini Pinball",
            tagline = "Flip, bump & chase high score",
            color = 0xFFF15BB5.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> MiniPinballGame(app, session) }

        private const val STATE_READY = 0
        private const val STATE_PLAYING = 1
        private const val STATE_GAMEOVER = 2
    }

    private var gameState = STATE_READY
    private var score = 0
    private var bestScore = 0
    private var ballsLeft = 3
    private var multiplier = 1

    // Table geometry bounds (logical coordinates inside 400x700 scaled space)
    private val tableW = 400f
    private val tableH = 700f
    private var scaleX = 1f
    private var scaleY = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    // Ball state
    private var bx = 360f
    private var by = 600f
    private var bvx = 0f
    private var bvy = 0f
    private val bRadius = 10f
    private var ballInPlunger = true
    private var plungerPull = 0f // 0 to 1

    // Flippers
    private var leftFlipperAngle = 30f // degrees
    private var rightFlipperAngle = 150f
    private val flipperLen = 70f
    private val flipperThick = 14f
    private val restLeftAngle = 30f
    private val activeLeftAngle = -25f
    private val restRightAngle = 150f
    private val activeRightAngle = 205f

    private var leftPressed = false
    private var rightPressed = false

    // Bumpers
    private class Bumper(val x: Float, val y: Float, val radius: Float, val points: Int) {
        var flashTimer = 0f
    }
    private val bumpers = arrayOf(
        Bumper(200f, 200f, 24f, 100),
        Bumper(130f, 290f, 20f, 50),
        Bumper(270f, 290f, 20f, 50)
    )

    // UI Buttons
    private val buttons = ButtonSet()
    private lateinit var btnPlayAgain: Button
    private lateinit var btnBack: Button

    // Pre-allocated paints & paths
    private val paintTable = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF121222.toInt(); style = Paint.Style.FILL }
    private val paintBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF15BB5.toInt(); style = Paint.Style.STROKE; strokeWidth = 6f }
    private val paintPlungerLane = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A2A40.toInt(); style = Paint.Style.FILL }
    private val paintFlipper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00F5D4.toInt(); style = Paint.Style.FILL }
    private val paintFlipperGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3300F5D4.toInt(); style = Paint.Style.FILL }
    private val paintBall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFF00.toInt(); style = Paint.Style.FILL }
    private val paintBallGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFF00.toInt(); style = Paint.Style.FILL }
    private val paintSlingshot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9B5DE5.toInt(); style = Paint.Style.FILL }
    private val paintHud = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 16f; isFakeBoldText = true }
    private val pathTemp = Path()
    private val rectTemp = RectF()

    init {
        btnPlayAgain = Button("Play Again", 0xFF00F5D4.toInt()) {
            resetGame()
        }
        btnBack = Button("‹", 0xFF2A2A40.toInt()) {
            app.back()
        }
        buttons.add(btnPlayAgain)
        buttons.add(btnBack)
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("pinball_best", 0)
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("pinball_best", bestScore).apply()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        loadBestScore()

        val targetAspect = tableW / tableH
        val currentAspect = w.toFloat() / h.toFloat()
        if (currentAspect > targetAspect) {
            scaleY = h.toFloat() / tableH
            scaleX = scaleY
            offsetX = (w - tableW * scaleX) / 2f
            offsetY = 0f
        } else {
            scaleX = w.toFloat() / tableW
            scaleY = scaleX
            offsetX = 0f
            offsetY = (h - tableH * scaleY) / 2f
        }

        val btnW = Ui.dp(160f)
        val btnH = Ui.dp(48f)
        btnPlayAgain.rect.set(w / 2f - btnW / 2f, h / 2f + Ui.dp(40f), w / 2f + btnW / 2f, h / 2f + Ui.dp(40f) + btnH)
        
        val backSz = Ui.dp(42f)
        btnBack.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + backSz, Ui.dp(12f) + backSz)

        startLoop()
    }

    private fun resetGame() {
        score = 0
        ballsLeft = 3
        multiplier = 1
        gameState = STATE_PLAYING
        launchNewBall()
    }

    private fun launchNewBall() {
        ballInPlunger = true
        bx = 365f
        by = 580f
        bvx = 0f
        bvy = 0f
        plungerPull = 0f
    }

    override fun update(dt: Float) {
        if (gameState != STATE_PLAYING) return

        val targetLeft = if (leftPressed) activeLeftAngle else restLeftAngle
        val targetRight = if (rightPressed) activeRightAngle else restRightAngle
        leftFlipperAngle += (targetLeft - leftFlipperAngle) * 35f * dt
        rightFlipperAngle += (targetRight - rightFlipperAngle) * 35f * dt

        for (b in bumpers) {
            if (b.flashTimer > 0f) b.flashTimer -= dt
        }

        if (ballInPlunger) {
            plungerPull += 2f * dt
            if (plungerPull > 1f) plungerPull = 1f
            return
        }

        val subSteps = 8
        val subDt = dt / subSteps

        for (step in 0 until subSteps) {
            bvy += 380f * subDt
            bx += bvx * subDt
            by += bvy * subDt
            bvx *= 0.995f
            bvy *= 0.995f

            if (bx - bRadius < 30f) {
                bx = 30f + bRadius
                bvx = -bvx * 0.7f
            }
            if (bx + bRadius > 340f && by < 550f) {
                bx = 340f - bRadius
                bvx = -bvx * 0.7f
            }
            if (bx + bRadius > 390f) {
                bx = 390f - bRadius
                bvx = -bvx * 0.7f
            }

            val dxDome = bx - 200f
            val dyDome = by - 120f
            val distDome = sqrt(dxDome * dxDome + dyDome * dyDome)
            if (distDome < 170f + bRadius && by < 120f) {
                val nx = dxDome / distDome
                val ny = dyDome / distDome
                bx = 200f + nx * (170f + bRadius)
                by = 120f + ny * (170f + bRadius)
                val dot = bvx * nx + bvy * ny
                if (dot < 0) {
                    bvx -= 1.7f * dot * nx
                    bvy -= 1.7f * dot * ny
                }
            }

            for (b in bumpers) {
                val dx = bx - b.x
                val dy = by - b.y
                val dist = sqrt(dx * dx + dy * dy)
                val minDist = b.radius + bRadius
                if (dist < minDist) {
                    val nx = if (dist > 0.001f) dx / dist else 1f
                    val ny = if (dist > 0.001f) dy / dist else 0f
                    bx = b.x + nx * minDist
                    by = b.y + ny * minDist
                    val dot = bvx * nx + bvy * ny
                    if (dot < 0) {
                        bvx = nx * 450f + bvx * 0.2f
                        bvy = ny * 450f + bvy * 0.2f
                    }
                    score += b.points * multiplier
                    b.flashTimer = 0.25f
                }
            }

            if (bx > 70f && bx < 130f && by > 450f && by < 530f) {
                val slopeDist = (bx - 70f) - (by - 450f) * 0.6f
                if (abs(slopeDist) < bRadius + 5f) {
                    bvx = 320f
                    bvy -= 150f
                    score += 25 * multiplier
                }
            }
            if (bx > 270f && bx < 330f && by > 450f && by < 530f) {
                val slopeDist = (330f - bx) - (by - 450f) * 0.6f
                if (abs(slopeDist) < bRadius + 5f) {
                    bvx = -320f
                    bvy -= 150f
                    score += 25 * multiplier
                }
            }

            checkFlipperCollision(150f, 620f, leftFlipperAngle)
            checkFlipperCollision(250f, 620f, rightFlipperAngle)

            if (by > 660f) {
                if (bx < 150f || bx > 250f) {
                    ballsLeft--
                    if (ballsLeft <= 0) {
                        gameState = STATE_GAMEOVER
                        saveBestScore()
                    } else {
                        launchNewBall()
                    }
                    break
                } else {
                    by = 660f
                    bvy = -bvy * 0.5f
                }
            }
        }
    }

    private fun checkFlipperCollision(px: Float, py: Float, angleDeg: Float) {
        val rad = Math.toRadians(angleDeg.toDouble())
        val tipX = px + (flipperLen * cos(rad)).toFloat()
        val tipY = py + (flipperLen * sin(rad)).toFloat()

        val baX = tipX - px
        val baY = tipY - py
        val paX = bx - px
        val paY = by - py
        val baLenSq = baX * baX + baY * baY
        if (baLenSq <= 0.001f) return
        var t = (paX * baX + paY * baY) / baLenSq
        t = t.coerceIn(0f, 1f)

        val closestX = px + t * baX
        val closestY = py + t * baY
        val dx = bx - closestX
        val dy = by - closestY
        val dist = sqrt(dx * dx + dy * dy)
        val minDist = flipperThick / 2f + bRadius

        if (dist < minDist) {
            val nx = if (dist > 0.001f) dx / dist else 0f
            val ny = if (dist > 0.001f) dy / dist else -1f
            bx = closestX + nx * minDist
            by = closestY + ny * minDist

            val swingSpeed = if (leftPressed || rightPressed) 400f else 100f
            bvx = nx * 300f + swingSpeed * (if (px < 200f) 1f else -1f)
            bvy = ny * 300f - swingSpeed * 0.8f
            score += 10 * multiplier
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        val action = e.actionMasked
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_MOVE) {
            leftPressed = false
            rightPressed = false
            for (i in 0 until e.pointerCount) {
                val x = e.getX(i)
                val normX = (x - offsetX) / scaleX
                if (normX < tableW / 2f) {
                    leftPressed = true
                } else {
                    rightPressed = true
                }
            }

            if (gameState == STATE_READY || gameState == STATE_PLAYING && ballInPlunger) {
                if (ballInPlunger) {
                    bvy = -700f * (0.3f + plungerPull * 0.7f)
                    bvx = -50f
                    ballInPlunger = false
                    plungerPull = 0f
                    if (gameState == STATE_READY) gameState = STATE_PLAYING
                }
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_UP) {
            leftPressed = false
            rightPressed = false
            for (i in 0 until e.pointerCount) {
                if (i == e.actionIndex && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)) continue
                val x = e.getX(i)
                val normX = (x - offsetX) / scaleX
                if (normX < tableW / 2f) leftPressed = true
                else rightPressed = true
            }
        }
        return true
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF0A0A12.toInt())

        c.save()
        c.translate(offsetX, offsetY)
        c.scale(scaleX, scaleY)

        rectTemp.set(20f, 20f, 380f, 680f)
        c.drawRoundRect(rectTemp, 24f, 24f, paintTable)
        c.drawRoundRect(rectTemp, 24f, 24f, paintBorder)

        c.drawRect(340f, 150f, 350f, 630f, paintPlungerLane)

        pathTemp.reset()
        pathTemp.addArc(30f, 20f, 370f, 220f, 180f, 180f)
        c.drawPath(pathTemp, paintBorder)

        for (b in bumpers) {
            if (b.flashTimer > 0f) {
                paintBallGlow.color = 0xAA00F5D4.toInt()
                c.drawCircle(b.x, b.y, b.radius + 6f, paintBallGlow)
            }
            paintSlingshot.color = if (b.flashTimer > 0f) 0xFF00F5D4.toInt() else 0xFFF15BB5.toInt()
            c.drawCircle(b.x, b.y, b.radius, paintSlingshot)
            c.drawCircle(b.x, b.y, b.radius * 0.5f, paintTable)
        }

        pathTemp.reset()
        pathTemp.moveTo(70f, 460f)
        pathTemp.lineTo(120f, 520f)
        pathTemp.lineTo(70f, 520f)
        pathTemp.close()
        c.drawPath(pathTemp, paintSlingshot)

        pathTemp.reset()
        pathTemp.moveTo(330f, 460f)
        pathTemp.lineTo(280f, 520f)
        pathTemp.lineTo(330f, 520f)
        pathTemp.close()
        c.drawPath(pathTemp, paintSlingshot)

        drawFlipper(c, 150f, 620f, leftFlipperAngle)
        drawFlipper(c, 250f, 620f, rightFlipperAngle)

        if (ballInPlunger) {
            val plungerY = 630f + plungerPull * 40f
            rectTemp.set(355f, plungerY, 375f, plungerY + 30f)
            Ui.roundRect(c, rectTemp, 6f, 0xFF00F5D4.toInt())
        }

        c.drawCircle(bx, by, bRadius + 4f, paintBallGlow)
        c.drawCircle(bx, by, bRadius, paintBall)

        c.drawText("SCORE: $score", 70f, 50f, paintHud)
        c.drawText("BALL: $ballsLeft", 310f, 50f, paintHud)
        c.drawText("MUL: ${multiplier}x", 200f, 50f, paintHud)

        if (gameState == STATE_READY) {
            rectTemp.set(60f, 240f, 340f, 460f)
            Ui.roundRect(c, rectTemp, 16f, 0xEE121222.toInt())
            c.drawRect(rectTemp, paintBorder)
            Ui.textCenter(c, "MINI PINBALL", 200f, 290f, 24f, 0xFF00F5D4.toInt(), true)
            Ui.textCenter(c, "Tap screen to launch ball!", 200f, 340f, 15f, 0xFFFFFFFF.toInt(), false)
            Ui.textCenter(c, "Left/Right sides flip", 200f, 370f, 14f, 0xFFB8C1EC.toInt(), false)
            Ui.textCenter(c, "Best: $bestScore", 200f, 420f, 16f, 0xFFFF007F.toInt(), true)
        } else if (gameState == STATE_GAMEOVER) {
            rectTemp.set(60f, 220f, 340f, 480f)
            Ui.roundRect(c, rectTemp, 16f, 0xEE121222.toInt())
            c.drawRect(rectTemp, paintBorder)
            Ui.textCenter(c, "GAME OVER", 200f, 270f, 26f, 0xFFFF007F.toInt(), true)
            Ui.textCenter(c, "Score: $score", 200f, 320f, 20f, 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, "Best: $bestScore", 200f, 355f, 16f, 0xFF00F5D4.toInt(), true)
            
            btnPlayAgain.rect.set(100f, 395f, 300f, 445f)
            buttons.draw(c)
        }

        c.restore()
        buttons.draw(c)
    }

    private fun drawFlipper(c: Canvas, px: Float, py: Float, angleDeg: Float) {
        c.save()
        c.translate(px, py)
        c.rotate(angleDeg)
        c.drawCircle(0f, 0f, flipperThick / 2f + 2f, paintFlipperGlow)
        rectTemp.set(0f, -flipperThick / 2f, flipperLen, flipperThick / 2f)
        c.drawRoundRect(rectTemp, flipperThick / 2f, flipperThick / 2f, paintFlipper)
        c.drawCircle(0f, 0f, flipperThick / 2f, paintFlipper)
        c.restore()
    }
}
