// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.knifethrow

import android.content.Context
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class KnifeHitGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "knifethrow",
            name = "Knife Hit",
            tagline = "Stick blades, dodge steel",
            color = 0xFFFB5607.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> KnifeHitGame(app, session) }
    }

    private enum class State {
        PLAYING, GAMEOVER
    }

    private var state = State.PLAYING
    private var score = 0
    private var bestScore = 0
    private var stage = 1
    private var knivesRemaining = 7

    // Target log
    private var targetAngle = 0f
    private var targetSpeed = 1.5f // degrees per frame
    private var speedTimer = 0f
    private var targetRadius = 0f
    private var targetX = 0f
    private var targetY = 0f

    // Stuck knives on target (angle in degrees relative to target rotation)
    private class StuckKnife(var angle: Float, var hasApple: Boolean)
    private val stuckKnives = ArrayList<StuckKnife>()

    // Flying knife being thrown
    private class FlyingKnife(var x: Float, var y: Float, var targetY: Float, var speed: Float)
    private var flyingKnife: FlyingKnife? = null

    // Particles & Shake effects
    private class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var color: Int, var alpha: Float, var size: Float)
    private val particles = ArrayList<Particle>()
    private var shakeTimer = 0f
    private var shakeIntensity = 0f

    // UI & Touch
    private val backBtn = Button("‹", Ui.CARD, null) {
        app.back()
    }
    private val actionButtons = ButtonSet()

    // Pre-allocated paints & rects
    private val logPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knifePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val applePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardRect = RectF()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("knifethrow_best", 0)
        resetGame()
    }

    private fun resetGame() {
        score = 0
        stage = 1
        knivesRemaining = 7
        targetAngle = 0f
        targetSpeed = 1.5f
        speedTimer = 0f
        stuckKnives.clear()
        flyingKnife = null
        particles.clear()
        shakeTimer = 0f
        state = State.PLAYING

        // Add initial stuck knives
        stuckKnives.add(StuckKnife(0f, false))
        stuckKnives.add(StuckKnife(120f, true))
        stuckKnives.add(StuckKnife(240f, false))

        updateButtons()
        startLoop()
    }

    private fun updateButtons() {
        actionButtons.clear()
        if (state == State.GAMEOVER) {
            val bw = Ui.dp(200f)
            val bh = Ui.dp(56f)
            val cx = width / 2f
            val cy = height / 2f + Ui.dp(120f)
            actionButtons.add(Button("Play Again", 0xFFFB5607.toInt(), null) {
                resetGame()
            })
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        
        targetX = w / 2f
        targetY = h * 0.35f
        targetRadius = Ui.dp(90f)

        updateButtons()
        startLoop()
    }

    private val backSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        backSet.items.clear(); backSet.items.add(backBtn)
        if (backSet.onTouch(e, app)) return true
        if (actionButtons.onTouch(e, app)) return true

        if (state == State.PLAYING && e.action == MotionEvent.ACTION_DOWN) {
            if (flyingKnife == null && knivesRemaining > 0) {
                val startX = width / 2f
                val startY = height - Ui.dp(80f)
                val destY = targetY + targetRadius
                flyingKnife = FlyingKnife(startX, startY, destY, Ui.dp(35f))
                knivesRemaining--
            }
        }
        return true
    }

    override fun update(dt: Float) {
        if (state == State.GAMEOVER) return

        speedTimer += dt
        when (stage % 4) {
            1 -> targetSpeed = 1.8f
            2 -> targetSpeed = -2.2f
            3 -> {
                targetSpeed = 1.5f + 1.5f * kotlin.math.sin(speedTimer * 3f)
            }
            0 -> {
                if ((speedTimer.toInt() % 4) < 2) targetSpeed = 2.5f else targetSpeed = -2.5f
            }
        }
        targetAngle = (targetAngle + targetSpeed) % 360f

        if (shakeTimer > 0f) {
            shakeTimer -= dt
            if (shakeTimer <= 0f) shakeIntensity = 0f
        }

        val fk = flyingKnife
        if (fk != null) {
            fk.y -= fk.speed
            if (fk.y <= fk.targetY) {
                val hitAngleNorm = (360f - targetAngle) % 360f
                
                var collision = false
                for (sk in stuckKnives) {
                    var diff = kotlin.math.abs(sk.angle - hitAngleNorm)
                    if (diff > 180f) diff = 360f - diff
                    if (diff < 22f) {
                        collision = true
                        break
                    }
                }

                if (collision) {
                    triggerSparks(targetX, targetY, 0xFFFF5555.toInt())
                    shakeTimer = 0.4f
                    shakeIntensity = Ui.dp(12f)
                    flyingKnife = null
                    gameOver()
                } else {
                    for (sk in stuckKnives) {
                        if (sk.hasApple) {
                            var diff = kotlin.math.abs(sk.angle - hitAngleNorm)
                            if (diff > 180f) diff = 360f - diff
                            if (diff < 25f) {
                                sk.hasApple = false
                                score += 50
                                break
                            }
                        }
                    }

                    score += 10
                    val hasNewApple = Random.nextFloat() < 0.3f
                    stuckKnives.add(StuckKnife(hitAngleNorm, hasNewApple))
                    triggerSparks(targetX, targetY - targetRadius, 0xFFFFD166.toInt())
                    shakeTimer = 0.2f
                    shakeIntensity = Ui.dp(6f)
                    flyingKnife = null

                    if (score > 0 && score % 70 == 0) {
                        stage++
                    }

                    if (knivesRemaining <= 0) {
                        knivesRemaining = 7
                        stage++
                    }
                }
            }
        }

        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.x += p.vx
            p.y += p.vy
            p.vy += 0.5f
            p.alpha -= dt * 2f
            if (p.alpha <= 0f) {
                pIter.remove()
            }
        }
    }

    private fun triggerSparks(x: Float, y: Float, color: Int) {
        for (i in 0..14) {
            val angle = Random.nextFloat() * kotlin.math.PI.toFloat() * 2f
            val speed = Random.nextFloat() * Ui.dp(8f) + Ui.dp(2f)
            particles.add(Particle(
                x, y,
                cos(angle) * speed,
                sin(angle) * speed,
                color,
                1.0f,
                Random.nextFloat() * Ui.dp(4f) + Ui.dp(2f)
            ))
        }
    }

    private fun gameOver() {
        state = State.GAMEOVER
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("knifethrow_best", bestScore).apply()
        }
        updateButtons()
        stopLoop()
        invalidate()
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        c.save()
        if (shakeTimer > 0f) {
            val sx = (Random.nextFloat() - 0.5f) * shakeIntensity
            val sy = (Random.nextFloat() - 0.5f) * shakeIntensity
            c.translate(sx, sy)
        }

        logPaint.style = Paint.Style.FILL
        logPaint.color = 0xFF8D5B4C.toInt()
        c.drawCircle(targetX, targetY, targetRadius, logPaint)

        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = Ui.dp(4f)
        ringPaint.color = 0xFF5C3A21.toInt()
        c.drawCircle(targetX, targetY, targetRadius * 0.7f, ringPaint)
        c.drawCircle(targetX, targetY, targetRadius * 0.4f, ringPaint)

        ringPaint.color = 0xFFFB5607.toInt()
        c.drawCircle(targetX, targetY, targetRadius, ringPaint)

        for (sk in stuckKnives) {
            val totalAngle = targetAngle + sk.angle
            val rad = Math.toRadians(totalAngle.toDouble())
            val kx = targetX + (targetRadius + Ui.dp(28f)) * sin(rad).toFloat()
            val ky = targetY - (targetRadius + Ui.dp(28f)) * cos(rad).toFloat()

            c.save()
            c.translate(kx, ky)
            c.rotate(totalAngle)
            
            knifePaint.style = Paint.Style.FILL
            knifePaint.color = 0xFFE5E5E5.toInt()
            val bladeRect = RectF(-Ui.dp(3f), -Ui.dp(35f), Ui.dp(3f), 0f)
            c.drawRect(bladeRect, knifePaint)

            knifePaint.color = 0xFF333333.toInt()
            val handleRect = RectF(-Ui.dp(5f), 0f, Ui.dp(5f), Ui.dp(25f))
            c.drawRect(handleRect, knifePaint)
            c.restore()

            if (sk.hasApple) {
                val ax = targetX + targetRadius * sin(rad).toFloat()
                val ay = targetY - targetRadius * cos(rad).toFloat()
                applePaint.style = Paint.Style.FILL
                applePaint.color = 0xFFFF0054.toInt()
                c.drawCircle(ax, ay, Ui.dp(10f), applePaint)
                applePaint.color = 0xFF52B788.toInt()
                c.drawRect(ax - Ui.dp(2f), ay - Ui.dp(14f), ax + Ui.dp(2f), ay - Ui.dp(10f), applePaint)
            }
        }

        val fk = flyingKnife
        if (fk != null) {
            knifePaint.style = Paint.Style.FILL
            knifePaint.color = 0xFFFFFFFF.toInt()
            val bladeRect = RectF(fk.x - Ui.dp(3f), fk.y - Ui.dp(35f), fk.x + Ui.dp(3f), fk.y)
            c.drawRect(bladeRect, knifePaint)

            knifePaint.color = 0xFFFB5607.toInt()
            val handleRect = RectF(fk.x - Ui.dp(5f), fk.y, fk.x + Ui.dp(5f), fk.y + Ui.dp(25f))
            c.drawRect(handleRect, knifePaint)
        }

        for (p in particles) {
            sparkPaint.style = Paint.Style.FILL
            sparkPaint.color = p.color
            sparkPaint.alpha = (p.alpha * 255).toInt().coerceIn(0, 255)
            c.drawCircle(p.x, p.y, p.size, sparkPaint)
        }
        sparkPaint.alpha = 255

        c.restore()

        Ui.textCenter(c, "SCORE: $score", width / 2f, Ui.dp(36f), Ui.dp(22f), Ui.TEXT, true)
        Ui.textCenter(c, "STAGE $stage  •  BEST: $bestScore", width / 2f, Ui.dp(64f), Ui.dp(14f), Ui.MUTED, false)

        var kx = Ui.dp(24f)
        val ky = height - Ui.dp(40f)
        for (i in 0 until knivesRemaining) {
            knifePaint.style = Paint.Style.FILL
            knifePaint.color = 0xFFFB5607.toInt()
            val smallBlade = RectF(kx - Ui.dp(3f), ky - Ui.dp(20f), kx + Ui.dp(3f), ky)
            c.drawRect(smallBlade, knifePaint)
            kx += Ui.dp(18f)
        }

        if (state == State.GAMEOVER) {
            cardRect.set(width / 2f - Ui.dp(160f), height / 2f - Ui.dp(90f), width / 2f + Ui.dp(160f), height / 2f + Ui.dp(90f))
            Ui.roundRect(c, cardRect, Ui.dp(16f), Ui.CARD)

            Ui.textCenter(c, "GAME OVER", width / 2f, height / 2f - Ui.dp(45f), Ui.dp(26f), 0xFFFF5555.toInt(), true)
            Ui.textCenter(c, "Final Score: $score", width / 2f, height / 2f - Ui.dp(10f), Ui.dp(18f), Ui.TEXT, false)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, height / 2f + Ui.dp(16f), Ui.dp(14f), Ui.MUTED, false)
        }

        backBtn.draw(c)
        actionButtons.draw(c)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
