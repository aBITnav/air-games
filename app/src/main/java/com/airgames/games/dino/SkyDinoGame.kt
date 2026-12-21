// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.dino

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
import kotlin.math.max
import kotlin.random.Random

class SkyDinoGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "dino",
            name = "Sky Dino",
            tagline = "Jump cacti, duck drones",
            color = 0xFF52B788.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> SkyDinoGame(app, session) }
    }

    private val prefs = app.context.getSharedPreferences("airgames_scores", 0)
    private val bestKey = "dino_best"

    private enum class State { MENU, PLAYING, GAMEOVER }
    private var state = State.MENU

    private var score = 0f
    private var bestScore = 0
    private var speed = 400f
    private var distance = 0f

    // Dino state
    private val dino = Dino()
    private val obstacles = ArrayList<Obstacle>()
    private val clouds = ArrayList<Cloud>()
    private val stars = ArrayList<Star>()
    private val particles = ArrayList<Particle>()

    private val backBtn = Button("‹", 0xFF333333.toInt(), onClick = { app.back() })
    private val playBtn = Button("Play Game", INFO.color, onClick = { startGame() })
    private val restartBtn = Button("Play Again", INFO.color, onClick = { startGame() })
    private val menuBtn = Button("Main Menu", 0xFF333333.toInt(), onClick = { state = State.MENU; updateButtons() })
    private val buttons = ButtonSet()

    // Paints
    private val pDino = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2D6A4F.toInt() }
    private val pDinoEye = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val pDinoPupil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1B4332.toInt() }
    private val pCactus = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF40916C.toInt() }
    private val pDrone = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD87093.toInt() }
    private val pDroneWing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE0E0E0.toInt() }
    private val pGround = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1B4332.toInt() }
    private val pGroundLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF52B788.toInt() }

    private val dinoRect = RectF()
    private val groundRect = RectF()
    private val obsRect = RectF()
    private val cloudRect = RectF()
    private val starRect = RectF()
    private val partRect = RectF()

    private var groundY = 0f
    private var touchStartY = 0f
    private var isSwiping = false

    init {
        bestScore = prefs.getInt(bestKey, 0)
        for (i in 0..5) {
            clouds.add(Cloud(Random.nextFloat() * 2000f, Random.nextFloat() * 400f, Random.nextFloat() * 60f + 40f, Random.nextFloat() * 30f + 20f, Random.nextFloat() * 50f + 20f))
        }
        for (i in 0..15) {
            stars.add(Star(Random.nextFloat() * 2000f, Random.nextFloat() * 600f, Random.nextFloat() * 4f + 2f))
        }
        updateButtons()
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return
        groundY = h - Ui.dp(100f)
        dino.groundY = groundY

        val bw = Ui.dp(200f)
        val bh = Ui.dp(56f)
        val cx = w / 2f
        val cy = h / 2f + Ui.dp(60f)

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        playBtn.rect.set(cx - bw / 2f, cy, cx + bw / 2f, cy + bh)
        restartBtn.rect.set(cx - bw / 2f, cy - Ui.dp(30f), cx + bw / 2f, cy - Ui.dp(30f) + bh)
        menuBtn.rect.set(cx - bw / 2f, cy + Ui.dp(36f), cx + bw / 2f, cy + Ui.dp(36f) + bh)

        updateButtons()
    }

    private fun updateButtons() {
        buttons.clear()
        buttons.add(backBtn)
        if (state == State.MENU) {
            buttons.add(playBtn)
        } else if (state == State.GAMEOVER) {
            buttons.add(restartBtn)
            buttons.add(menuBtn)
        }
    }

    private fun startGame() {
        score = 0f
        speed = 450f
        distance = 0f
        obstacles.clear()
        particles.clear()
        dino.reset()
        state = State.PLAYING
        updateButtons()
        startLoop()
    }

    override fun update(dt: Float) {
        if (state != State.PLAYING) return

        distance += speed * dt
        score = distance / 10f
        speed = 450f + distance * 0.02f
        if (speed > 1100f) speed = 1100f

        dino.update(dt)

        // Spawn obstacles
        if (obstacles.isEmpty() || obstacles.last().x < width - Random.nextFloat() * 350f - 300f) {
            val type = if (score > 150 && Random.nextFloat() < 0.35f) ObstacleType.DRONE else ObstacleType.CACTUS
            val size = if (type == ObstacleType.CACTUS) Random.nextFloat() * 25f + 45f else 40f
            val h = if (type == ObstacleType.CACTUS) size else 35f
            val y = if (type == ObstacleType.DRONE) groundY - Random.nextFloat() * 120f - 50f else groundY - h
            obstacles.add(Obstacle(width.toFloat() + 50f, y, size, h, type))
        }

        // Update obstacles
        val it = obstacles.iterator()
        while (it.hasNext()) {
            val obs = it.next()
            obs.x -= speed * dt
            if (obs.x + obs.w < -50f) {
                it.remove()
            }
        }

        // Update clouds & stars
        for (c in clouds) {
            c.x -= (speed * 0.2f) * dt
            if (c.x + c.w < -100f) {
                c.x = width.toFloat() + 100f
                c.y = Random.nextFloat() * (groundY - 200f)
            }
        }
        for (s in stars) {
            s.x -= (speed * 0.05f) * dt
            if (s.x < -10f) {
                s.x = width.toFloat() + 10f
                s.y = Random.nextFloat() * groundY
            }
        }

        // Update particles
        val pit = particles.iterator()
        while (pit.hasNext()) {
            val p = pit.next()
            p.x -= speed * dt
            p.y += p.vy * dt
            p.life -= dt
            if (p.life <= 0f) pit.remove()
        }

        // Check collisions
        dino.getRect(dinoRect)
        for (obs in obstacles) {
            obs.getRect(obsRect)
            if (RectF.intersects(dinoRect, obsRect)) {
                gameOver()
                break
            }
        }

        if (dino.y >= groundY && dino.vy > 0f) {
            dino.y = groundY
            dino.vy = 0f
            dino.isJumping = false
            dino.isDuck = false
        }
    }

    private fun gameOver() {
        state = State.GAMEOVER
        if (score > bestScore) {
            bestScore = score.toInt()
            prefs.edit().putInt(bestKey, bestScore).apply()
        }
        updateButtons()
        stopLoop()
        invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) {
            invalidate()
            return true
        }

        if (state == State.PLAYING) {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartY = e.y
                    isSwiping = false
                    if (!dino.isJumping && !dino.isDuck) {
                        dino.jump()
                        spawnDust()
                    } else if (dino.isJumping) {
                        dino.doubleJump()
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.y - touchStartY
                    if (dy > Ui.dp(30f) && !isSwiping) {
                        isSwiping = true
                        dino.duck()
                        invalidate()
                    } else if (dy < -Ui.dp(30f) && !isSwiping && dino.isDuck) {
                        isSwiping = true
                        dino.standUp()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dino.isDuck && !isSwiping) {
                        dino.standUp()
                    }
                    isSwiping = false
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    private fun spawnDust() {
        for (i in 0..4) {
            particles.add(Particle(dino.x + 20f, groundY - 5f, Random.nextFloat() * 40f - 20f, Random.nextFloat() * -30f - 10f, Random.nextFloat() * 0.4f + 0.2f))
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF183028.toInt())

        // Stars & Clouds
        for (s in stars) {
            starRect.set(s.x, s.y, s.x + s.size, s.y + s.size)
            Ui.roundRect(c, starRect, s.size / 2f, 0x88FFFFFF.toInt())
        }
        for (cl in clouds) {
            cloudRect.set(cl.x, cl.y, cl.x + cl.w, cl.y + cl.h)
            Ui.roundRect(c, cloudRect, cl.h / 2f, 0x22FFFFFF.toInt())
        }

        // Ground
        groundRect.set(0f, groundY, width.toFloat(), height.toFloat())
        c.drawRect(groundRect, pGround)
        groundRect.set(0f, groundY, width.toFloat(), groundY + Ui.dp(4f))
        c.drawRect(groundRect, pGroundLine)

        // Particles
        for (p in particles) {
            partRect.set(p.x, p.y, p.x + Ui.dp(6f), p.y + Ui.dp(6f))
            Ui.roundRect(c, partRect, Ui.dp(3f), 0xFF74C69D.toInt())
        }

        // Obstacles
        for (obs in obstacles) {
            obs.getRect(obsRect)
            if (obs.type == ObstacleType.CACTUS) {
                Ui.roundRect(c, obsRect, Ui.dp(6f), 0xFF40916C.toInt())
                val armRect = RectF(obsRect.left - Ui.dp(8f), obsRect.top + Ui.dp(10f), obsRect.left, obsRect.top + Ui.dp(25f))
                Ui.roundRect(c, armRect, Ui.dp(3f), 0xFF40916C.toInt())
                val armRect2 = RectF(obsRect.right, obsRect.top + Ui.dp(20f), obsRect.right + Ui.dp(8f), obsRect.top + Ui.dp(35f))
                Ui.roundRect(c, armRect2, Ui.dp(3f), 0xFF40916C.toInt())
            } else {
                Ui.roundRect(c, obsRect, Ui.dp(8f), 0xFFD87093.toInt())
                val wingRect = RectF(obsRect.left - Ui.dp(10f), obsRect.top - Ui.dp(6f), obsRect.right + Ui.dp(10f), obsRect.top - Ui.dp(2f))
                Ui.roundRect(c, wingRect, Ui.dp(2f), 0xFFE0E0E0.toInt())
            }
        }

        // Dino
        dino.draw(c, dinoRect, pDino, pDinoEye, pDinoPupil)

        // HUD / Score
        if (state == State.PLAYING || state == State.GAMEOVER) {
            Ui.textLeft(c, "HI: ${bestScore.toString().padStart(5, '0')}", Ui.dp(70f), Ui.dp(30f), Ui.dp(16f), 0x88FFFFFF.toInt(), true)
            Ui.textLeft(c, score.toInt().toString().padStart(5, '0'), Ui.dp(70f), Ui.dp(55f), Ui.dp(24f), 0xFFFFFFFF.toInt(), true)
        }

        // Overlays
        if (state == State.MENU) {
            Ui.textCenter(c, INFO.name, width / 2f, height / 2f - Ui.dp(80f), Ui.dp(40f), 0xFF52B788.toInt(), true)
            Ui.textCenter(c, INFO.tagline, width / 2f, height / 2f - Ui.dp(35f), Ui.dp(16f), 0xFFB7E4C7.toInt(), false)
        } else if (state == State.GAMEOVER) {
            Ui.textCenter(c, "GAME OVER", width / 2f, height / 2f - Ui.dp(90f), Ui.dp(36f), 0xFFE07A5F.toInt(), true)
            Ui.textCenter(c, "Score: ${score.toInt()}", width / 2f, height / 2f - Ui.dp(50f), Ui.dp(20f), 0xFFFFFFFF.toInt(), true)
        }

        buttons.draw(c)
        backBtn.draw(c)
    }

    private class Dino {
        var x = 80f
        var y = 0f
        var groundY = 0f
        var vy = 0f
        var isJumping = false
        var isDuck = false
        var legAnim = 0f

        fun reset() {
            y = groundY
            vy = 0f
            isJumping = false
            isDuck = false
            legAnim = 0f
        }

        fun jump() {
            vy = -850f
            isJumping = true
            isDuck = false
        }

        fun doubleJump() {
            vy = -650f
        }

        fun duck() {
            if (isJumping) {
                vy += 400f
            } else {
                isDuck = true
            }
        }

        fun standUp() {
            isDuck = false
        }

        fun update(dt: Float) {
            vy += 2200f * dt
            y += vy * dt
            if (y > groundY) {
                y = groundY
                vy = 0f
                isJumping = false
            }
            if (!isJumping && !isDuck) {
                legAnim += dt * 15f
            }
        }

        fun getRect(out: RectF) {
            val w = Ui.dp(44f)
            val h = if (isDuck) Ui.dp(28f) else Ui.dp(52f)
            val topY = if (isDuck) y - h else y - h
            out.set(Ui.dp(x), topY, Ui.dp(x) + w, topY + h)
        }

        fun draw(c: Canvas, rect: RectF, pBody: Paint, pEye: Paint, pPupil: Paint) {
            getRect(rect)
            Ui.roundRect(c, rect, Ui.dp(10f), pBody.color)

            val headRect = RectF(rect.right - Ui.dp(16f), rect.top - Ui.dp(16f), rect.right + Ui.dp(16f), rect.top + Ui.dp(10f))
            Ui.roundRect(c, headRect, Ui.dp(8f), pBody.color)

            val eyeX = headRect.left + Ui.dp(12f)
            val eyeY = headRect.top + Ui.dp(8f)
            c.drawCircle(eyeX, eyeY, Ui.dp(3.5f), pEye)
            c.drawCircle(eyeX + Ui.dp(1f), eyeY, Ui.dp(1.5f), pPupil)

            if (!isJumping && !isDuck) {
                val legOffset = kotlin.math.sin(legAnim).toFloat() * Ui.dp(10f)
                val leg1 = RectF(rect.left + Ui.dp(8f), rect.bottom, rect.left + Ui.dp(14f), rect.bottom + Ui.dp(12f) + legOffset)
                val leg2 = RectF(rect.right - Ui.dp(14f), rect.bottom, rect.right - Ui.dp(8f), rect.bottom + Ui.dp(12f) - legOffset)
                Ui.roundRect(c, leg1, Ui.dp(3f), pBody.color)
                Ui.roundRect(c, leg2, Ui.dp(3f), pBody.color)
            }
        }
    }

    private enum class ObstacleType { CACTUS, DRONE }

    private class Obstacle(var x: Float, val y: Float, val w: Float, val h: Float, val type: ObstacleType) {
        fun getRect(out: RectF) {
            out.set(x, y, x + w, y + h)
        }
    }

    private class Cloud(var x: Float, var y: Float, val w: Float, val h: Float, val speed: Float)
    private class Star(var x: Float, var y: Float, val size: Float)
    private class Particle(var x: Float, var y: Float, val vx: Float, val vy: Float, var life: Float)
}
