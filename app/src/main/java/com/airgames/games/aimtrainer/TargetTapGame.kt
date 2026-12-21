// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.aimtrainer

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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class TargetTapGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "aimtrainer",
            name = "Target Tap",
            tagline = "30-second flick aim trainer",
            color = 0xFFFF595E.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> TargetTapGame(app, session) }
    }

    private enum class State {
        LOBBY, PLAYING, GAMEOVER
    }

    private var state = State.LOBBY
    private var timeLeft = 30.0f
    private var score = 0
    private var bestScore = 0
    private var hits = 0
    private var totalShots = 0
    private var sumReactionMs = 0L
    private var streak = 0

    private class Target(
        var x: Float,
        var y: Float,
        var radius: Float,
        var maxRadius: Float,
        var age: Float,
        var lifespan: Float,
        var spawnTime: Long
    )

    private val targets = ArrayList<Target>()
    private var spawnTimer = 0f

    // UI & Touch
    private val backBtn = Button("‹", Ui.CARD, null) {
        app.back()
    }
    private val actionButtons = ButtonSet()
    private val bgRect = RectF()
    private val cardRect = RectF()
    private val timerBarRect = RectF()
    private val targetRect = RectF()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("targettap_best", 0)
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        updateButtons()
        startLoop()
    }

    private fun updateButtons() {
        actionButtons.clear()
        val bw = Ui.dp(220f)
        val bh = Ui.dp(56f)
        val cx = width / 2f
        val cy = height / 2f + Ui.dp(100f)

        when (state) {
            State.LOBBY -> {
                actionButtons.add(Button("Start Rush", Ui.ACCENT, null) {
                    startRush()
                })
            }
            State.GAMEOVER -> {
                actionButtons.add(Button("Play Again", Ui.ACCENT, null) {
                    startRush()
                })
            }
            else -> {}
        }
        if (actionButtons.items.isNotEmpty()) {
            val b = actionButtons.items[0]
            b.rect.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
        }
    }

    private fun startRush() {
        state = State.PLAYING
        timeLeft = 30.0f
        score = 0
        hits = 0
        totalShots = 0
        sumReactionMs = 0L
        streak = 0
        targets.clear()
        spawnTimer = 0f
        updateButtons()
        invalidate()
    }

    override fun update(dt: Float) {
        if (state != State.PLAYING) return

        timeLeft -= dt
        if (timeLeft <= 0f) {
            timeLeft = 0f
            endGame()
            return
        }

        // Spawn targets
        spawnTimer -= dt
        if (spawnTimer <= 0f) {
            spawnTimer = max(0.4f, 1.2f - (30.0f - timeLeft) * 0.025f)
            spawnTarget()
        }

        // Update existing targets (lifespan shrinking)
        val iterator = targets.iterator()
        while (iterator.hasNext()) {
            val t = iterator.next()
            t.age += dt
            if (t.age >= t.lifespan) {
                iterator.remove()
                streak = 0 // missed target
                totalShots++ // counts as missed shot
            }
        }

        invalidate()
    }

    private fun spawnTarget() {
        val margin = Ui.dp(70f)
        val minX = margin
        val maxX = width - margin
        val minY = Ui.dp(120f)
        val maxY = height - Ui.dp(140f)

        if (maxX <= minX || maxY <= minY) return

        val x = Random.nextFloat() * (maxX - minX) + minX
        val y = Random.nextFloat() * (maxY - minY) + minY
        val r = Ui.dp(36f)
        val lifespan = max(0.9f, 2.0f - (30.0f - timeLeft) * 0.02f)

        targets.add(Target(x, y, 0f, r, 0f, lifespan, System.currentTimeMillis()))
    }

    private fun endGame() {
        state = State.GAMEOVER
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("targettap_best", bestScore).apply()
        }
        updateButtons()
        stopLoop()
        invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (backBtn.rect.contains(x, y)) {
                app.back()
                return true
            }

            if (state == State.LOBBY || state == State.GAMEOVER) {
                if (actionButtons.onTouch(e, app)) return true
            } else if (state == State.PLAYING) {
                totalShots++
                var hitIndex = -1
                var bestDist = Float.MAX_VALUE

                for (i in 0 until targets.size) {
                    val t = targets[i]
                    val dist = hypot(x - t.x, y - t.y)
                    val currentR = t.maxRadius * min(1f, t.age / 0.2f)
                    if (dist <= currentR && dist < bestDist) {
                        bestDist = dist
                        hitIndex = i
                    }
                }

                if (hitIndex != -1) {
                    val t = targets.removeAt(hitIndex)
                    hits++
                    streak++
                    val reaction = System.currentTimeMillis() - t.spawnTime
                    sumReactionMs += reaction

                    val currentR = t.maxRadius * min(1f, t.age / 0.2f)
                    if (bestDist <= currentR * 0.35f) {
                        score += 30 + (streak * 2)
                    } else {
                        score += 10 + streak
                    }
                } else {
                    streak = 0
                    score = max(0, score - 5)
                }
                invalidate()
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        bgRect.set(Ui.dp(16f), Ui.dp(70f), width - Ui.dp(16f), height - Ui.dp(16f))
        Ui.roundRect(c, bgRect, Ui.dp(16f), Ui.CARD)

        Ui.textLeft(c, "Target Tap", Ui.dp(68f), Ui.dp(37f), Ui.dp(18f), Ui.TEXT, true)
        backBtn.draw(c)

        if (state == State.LOBBY) {
            cardRect.set(width / 2f - Ui.dp(160f), height / 2f - Ui.dp(140f), width / 2f + Ui.dp(160f), height / 2f + Ui.dp(30f))
            Ui.roundRect(c, cardRect, Ui.dp(12f), Ui.CARD2)

            Ui.textCenter(c, "REFLEX AIM TRAINER", width / 2f, height / 2f - Ui.dp(100f), Ui.dp(15f), Ui.ACCENT, true)
            Ui.textCenter(c, "Tap targets as fast as you can!", width / 2f, height / 2f - Ui.dp(60f), Ui.dp(14f), Ui.TEXT, false)
            Ui.textCenter(c, "Bullseye = +30 + Streak bonus", width / 2f, height / 2f - Ui.dp(30f), Ui.dp(13f), Ui.MUTED, false)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, height / 2f, Ui.dp(15f), Ui.GOOD, true)

            actionButtons.draw(c)
        } else if (state == State.PLAYING) {
            val hudY = Ui.dp(100f)
            Ui.textLeft(c, "Score: $score", Ui.dp(32f), hudY, Ui.dp(18f), Ui.ACCENT, true)
            Ui.textCenter(c, "Streak: x$streak", width / 2f, hudY, Ui.dp(16f), Ui.GOOD, true)
            
            val timeStr = "%.1fs".format(java.util.Locale.US, timeLeft)
            val timePaintX = width - Ui.dp(32f)
            Ui.textLeft(c, timeStr, timePaintX - Ui.dp(60f), hudY, Ui.dp(18f), if (timeLeft < 5f) 0xFFFF595E.toInt() else Ui.TEXT, true)

            timerBarRect.set(Ui.dp(32f), Ui.dp(116f), width - Ui.dp(32f), Ui.dp(122f))
            Ui.roundRect(c, timerBarRect, Ui.dp(3f), Ui.CARD2)
            val fillW = (width - Ui.dp(64f)) * (timeLeft / 30.0f)
            if (fillW > 0f) {
                timerBarRect.set(Ui.dp(32f), Ui.dp(116f), Ui.dp(32f) + fillW, Ui.dp(122f))
                Ui.roundRect(c, timerBarRect, Ui.dp(3f), Ui.ACCENT)
            }

            for (i in 0 until targets.size) {
                constrainTargetDraw(c, targets[i])
            }
        } else if (state == State.GAMEOVER) {
            cardRect.set(width / 2f - Ui.dp(170f), height / 2f - Ui.dp(160f), width / 2f + Ui.dp(170f), height / 2f + Ui.dp(40f))
            Ui.roundRect(c, cardRect, Ui.dp(16f), Ui.CARD2)

            Ui.textCenter(c, "TIME'S UP!", width / 2f, height / 2f - Ui.dp(120f), Ui.dp(22f), Ui.ACCENT, true)
            Ui.textCenter(c, "Final Score: $score", width / 2f, height / 2f - Ui.dp(75f), Ui.dp(18f), Ui.TEXT, true)

            val acc = if (totalShots > 0) (hits * 100) / totalShots else 0
            val avgMs = if (hits > 0) sumReactionMs / hits else 0L
            Ui.textCenter(c, "Accuracy: $acc%  |  Avg: ${avgMs}ms", width / 2f, height / 2f - Ui.dp(40f), Ui.dp(14f), Ui.MUTED, false)
            Ui.textCenter(c, "Best Score: $bestScore", width / 2f, height / 2f - Ui.dp(10f), Ui.dp(15f), Ui.GOOD, true)
            Ui.textCenter(c, if (score >= bestScore && score > 0) "NEW RECORD!" else "", width / 2f, height / 2f + Ui.dp(20f), Ui.dp(14f), Ui.ACCENT, true)

            actionButtons.draw(c)
        }
    }

    private fun constrainTargetDraw(c: Canvas, t: Target) {
        val scale = min(1f, t.age / 0.2f)
        val r = t.maxRadius * scale

        targetRect.set(t.x - r, t.y - r, t.x + r, t.y + r)
        Ui.roundRect(c, targetRect, r, 0xFFFF595E.toInt())

        val r2 = r * 0.65f
        targetRect.set(t.x - r2, t.y - r2, t.x + r2, t.y + r2)
        Ui.roundRect(c, targetRect, r2, 0xFFFFFFFF.toInt())

        val r3 = r * 0.3f
        targetRect.set(t.x - r3, t.y - r3, t.x + r3, t.y + r3)
        Ui.roundRect(c, targetRect, r3, 0xFFFFB703.toInt())
    }
}
