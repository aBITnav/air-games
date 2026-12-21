// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.asteroids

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

class StarBlasterGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "asteroids",
            name = "Star Blaster",
            tagline = "Blast splitting space rocks",
            color = 0xFF4CC9F0.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Action"
        ) { app, session -> StarBlasterGame(app, session) }

        private const val STATE_READY = 0
        private const val STATE_PLAYING = 1
        private const val STATE_GAMEOVER = 2

        private const val AST_LARGE = 0
        private const val AST_MEDIUM = 1
        private const val AST_SMALL = 2

        private const val MAX_BULLETS = 40
        private const val MAX_ASTEROIDS = 60
        private const val MAX_PARTICLES = 100
        private const val MAX_STARS = 50
    }

    private var gameState = STATE_READY
    private var score = 0
    private var bestScore = 0
    private var lives = 3
    private var wave = 1

    // Player State
    private var px = 0f
    private var py = 0f
    private var pAngle = -90f // degrees
    private var pVx = 0f
    private var pVy = 0f
    private var pThrusting = false
    private var invulnerableTimer = 0f
    private var fireCooldown = 0f

    // Controls state
    private var btnRotateLeft = false
    private var btnRotateRight = false
    private var btnThrust = false
    private var btnFire = false

    // Pools
    private class Bullet {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var life = 0f
        var active = false
    }

    private class Asteroid {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var size = AST_LARGE
        var radius = 48f
        var angle = 0f
        var vAngle = 0f
        var active = false
        val offsets = FloatArray(10) // jagged vertices
    }

    private class Particle {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var color = 0
        var life = 0f
        var maxLife = 0.5f
        var radius = 3f
        var active = false
    }

    private class Star {
        var x = 0f
        var y = 0f
        var brightness = 0.5f
        var twinkleSpeed = 2f
    }

    private val bullets = Array(MAX_BULLETS) { Bullet() }
    private val asteroids = Array(MAX_ASTEROIDS) { Asteroid() }
    private val particles = Array(MAX_PARTICLES) { Particle() }
    private val stars = Array(MAX_STARS) { Star() }

    // UI Buttons
    private val buttons = ButtonSet()
    private val backButtonRect = RectF()

    // Paints
    private val paintShip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4CC9F0.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val paintThrust = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF5722.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val paintAsteroid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF72585.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val paintBullet = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4CC9F0.toInt()
        style = Paint.Style.FILL
    }
    private val paintParticle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val paintStar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }

    private val shipPath = Path()
    private val thrustPath = Path()
    private val asteroidPath = Path()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("asteroids_best", 0)

        // Init stars
        for (i in stars.indices) {
            stars[i].x = Random.nextFloat()
            stars[i].y = Random.nextFloat()
            stars[i].brightness = Random.nextFloat() * 0.7f + 0.3f
            stars[i].twinkleSpeed = Random.nextFloat() * 3f + 1f
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)

        backButtonRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        buttons.clear()
        if (gameState != STATE_PLAYING) {
            val btnW = Ui.dp(200f)
            val btnH = Ui.dp(50f)
            val label = if (gameState == STATE_READY) "PLAY" else "PLAY AGAIN"
            buttons.add(Button(label, Ui.ACCENT, null) {
                startGame()
            })
        }
    }

    private fun startGame() {
        gameState = STATE_PLAYING
        score = 0
        lives = 3
        wave = 1
        px = width / 2f
        py = height / 2f
        pAngle = -90f
        pVx = 0f
        pVy = 0f
        invulnerableTimer = 2f

        clearEntities()
        spawnWave()
        startLoop()
        layout(width, height)
    }

    private fun clearEntities() {
        for (b in bullets) b.active = false
        for (a in asteroids) a.active = false
        for (p in particles) p.active = false
    }

    private fun spawnWave() {
        val count = 3 + wave * 2
        val minSpawnDist = 150f

        for (i in 0 until count) {
            if (i >= MAX_ASTEROIDS) break
            var ax: Float
            var ay: Float
            var attempts = 0
            do {
                ax = Random.nextFloat() * width
                ay = Random.nextFloat() * height
                attempts++
            } while (hypot(ax - px, ay - py) < minSpawnDist && attempts < 20)

            spawnAsteroid(ax, ay, AST_LARGE)
        }
    }

    private fun spawnAsteroid(x: Float, y: Float, size: Int) {
        for (a in asteroids) {
            if (!a.active) {
                a.active = true
                a.x = x
                a.y = y
                a.size = size
                a.radius = when (size) {
                    AST_LARGE -> 48f
                    AST_MEDIUM -> 26f
                    else -> 14f
                }
                val speed = when (size) {
                    AST_LARGE -> Random.nextFloat() * 1.5f + 1f
                    AST_MEDIUM -> Random.nextFloat() * 2.5f + 1.5f
                    else -> Random.nextFloat() * 3.5f + 2f
                }
                val angle = Random.nextFloat() * (2 * PI.toFloat())
                a.vx = cos(angle) * speed * (0.5f + wave * 0.1f)
                a.vy = sin(angle) * speed * (0.5f + wave * 0.1f)
                a.angle = Random.nextFloat() * 360f
                a.vAngle = (Random.nextFloat() - 0.5f) * 120f

                for (j in a.offsets.indices) {
                    a.offsets[j] = 0.8f + Random.nextFloat() * 0.4f
                }
                break
            }
        }
    }

    private fun spawnParticle(x: Float, y: Float, color: Int, speedScale: Float = 1f) {
        for (p in particles) {
            if (!p.active) {
                p.active = true
                p.x = x
                p.y = y
                val angle = Random.nextFloat() * (2 * PI.toFloat())
                val speed = (Random.nextFloat() * 80f + 20f) * speedScale
                p.vx = cos(angle) * speed
                p.vy = sin(angle) * speed
                p.color = color
                p.life = 0f
                p.maxLife = Random.nextFloat() * 0.4f + 0.2f
                p.radius = Random.nextFloat() * 2.5f + 1.5f
                break
            }
        }
    }

    private fun fireBullet() {
        if (fireCooldown > 0f) return
        for (b in bullets) {
            if (!b.active) {
                b.active = true
                val rad = Math.toRadians(pAngle.toDouble())
                val tipX = px + cos(rad).toFloat() * 20f
                val tipY = py + sin(rad).toFloat() * 20f
                b.x = tipX
                b.y = tipY
                val speed = 550f
                b.vx = pVx + cos(rad).toFloat() * speed
                b.vy = pVy + sin(rad).toFloat() * speed
                b.life = 1.2f
                fireCooldown = 0.18f

                for (k in 0..2) {
                    spawnParticle(px - cos(rad).toFloat() * 15f, py - sin(rad).toFloat() * 15f, 0xFF4CC9F0.toInt(), 0.5f)
                }
                break
            }
        }
    }

    override fun update(dt: Float) {
        if (gameState != STATE_PLAYING) return

        if (fireCooldown > 0f) fireCooldown -= dt
        if (invulnerableTimer > 0f) invulnerableTimer -= dt

        if (btnRotateLeft) pAngle -= 220f * dt
        if (btnRotateRight) pAngle += 220f * dt

        if (btnThrust) {
            pThrusting = true
            val rad = Math.toRadians(pAngle.toDouble())
            val accel = 320f * dt
            pVx += cos(rad).toFloat() * accel
            pVy += sin(rad).toFloat() * accel

            val speed = hypot(pVx, pVy)
            val maxSpeed = 450f
            if (speed > maxSpeed) {
                pVx = (pVx / speed) * maxSpeed
                pVy = (pVy / speed) * maxSpeed
            }

            if (Random.nextFloat() < 0.6f) {
                val backX = px - cos(rad).toFloat() * 16f
                val backY = py - sin(rad).toFloat() * 16f
                spawnParticle(backX, backY, 0xFFFF5722.toInt(), 0.6f)
            }
        } else {
            pThrusting = false
            pVx *= (1f - 0.5f * dt)
            pVy *= (1f - 0.5f * dt)
        }

        px += pVx * dt
        py += pVy * dt
        if (px < 0) px += width
        if (px > width) px -= width
        if (py < 0) py += height
        if (py > height) py -= height

        if (btnFire) {
            fireBullet()
        }

        for (b in bullets) {
            if (b.active) {
                b.x += b.vx * dt
                b.y += b.vy * dt
                b.life -= dt
                if (b.life <= 0 || b.x < 0 || b.x > width || b.y < 0 || b.y > height) {
                    b.active = false
                }
            }
        }

        var activeAsteroidsCount = 0
        for (a in asteroids) {
            if (a.active) {
                activeAsteroidsCount++
                a.x += a.vx * dt
                a.y += a.vy * dt
                a.angle += a.vAngle * dt

                if (a.x < -a.radius) a.x += width + a.radius * 2
                if (a.x > width + a.radius) a.x -= width + a.radius * 2
                if (a.y < -a.radius) a.y += height + a.radius * 2
                if (a.y > height + a.radius) a.y -= height + a.radius * 2

                if (invulnerableTimer <= 0f) {
                    val dist = hypot(a.x - px, a.y - py)
                    if (dist < a.radius + 16f) {
                        lives--
                        for (p in 0..25) {
                            spawnParticle(px, py, 0xFF4CC9F0.toInt(), 1.5f)
                        }
                        if (lives <= 0) {
                            gameOver()
                        } else {
                            px = width / 2f
                            py = height / 2f
                            pVx = 0f
                            pVy = 0f
                            pAngle = -90f
                            invulnerableTimer = 2.5f
                        }
                    }
                }

                for (b in bullets) {
                    if (b.active) {
                        val bDist = hypot(a.x - b.x, a.y - b.y)
                        if (bDist < a.radius) {
                            b.active = false
                            a.active = false

                            score += when (a.size) {
                                AST_LARGE -> 20
                                AST_MEDIUM -> 50
                                else -> 100
                            }

                            for (p in 0..12) {
                                spawnParticle(a.x, a.y, 0xFFF72585.toInt())
                            }

                            if (a.size == AST_LARGE) {
                                spawnAsteroid(a.x, a.y, AST_MEDIUM)
                                spawnAsteroid(a.x, a.y, AST_MEDIUM)
                            } else if (a.size == AST_MEDIUM) {
                                spawnAsteroid(a.x, a.y, AST_SMALL)
                                spawnAsteroid(a.x, a.y, AST_SMALL)
                            }
                            break
                        }
                    }
                }
            }
        }

        if (activeAsteroidsCount == 0) {
            wave++
            spawnWave()
        }

        for (p in particles) {
            if (p.active) {
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.life += dt
                if (p.life >= p.maxLife) {
                    p.active = false
                }
            }
        }

        invalidate()
    }

    private fun gameOver() {
        gameState = STATE_GAMEOVER
        stopLoop()
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("asteroids_best", bestScore).apply()
        }
        layout(width, height)
        invalidate()
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF0B0914.toInt())

        for (st in stars) {
            st.brightness += (Random.nextFloat() - 0.5f) * 0.1f
            if (st.brightness < 0.1f) st.brightness = 0.1f
            if (st.brightness > 1f) st.brightness = 1f
            paintStar.alpha = (st.brightness * 255).toInt()
            c.drawCircle(st.x * width, st.y * height, 1.5f, paintStar)
        }
        paintStar.alpha = 255

        for (a in asteroids) {
            if (!a.active) continue
            asteroidPath.rewind()
            val steps = a.offsets.size
            for (i in 0 until steps) {
                val theta = Math.toRadians((a.angle + i * (360f / steps)).toDouble())
                val r = a.radius * a.offsets[i]
                val nx = a.x + cos(theta).toFloat() * r
                val ny = a.y + sin(theta).toFloat() * r
                if (i == 0) asteroidPath.moveTo(nx, ny)
                else asteroidPath.lineTo(nx, ny)
            }
            asteroidPath.close()
            c.drawPath(asteroidPath, paintAsteroid)
        }

        for (b in bullets) {
            if (b.active) {
                c.drawCircle(b.x, b.y, 3f, paintBullet)
            }
        }

        for (p in particles) {
            if (p.active) {
                val alpha = ((1f - (p.life / p.maxLife)) * 255).toInt().coerceIn(0, 255)
                paintParticle.color = p.color
                paintParticle.alpha = alpha
                c.drawCircle(p.x, p.y, p.radius, paintParticle)
            }
        }

        if (gameState == STATE_PLAYING) {
            val showShip = invulnerableTimer <= 0f || (System.currentTimeMillis() / 120 % 2 == 0L)
            if (showShip) {
                shipPath.rewind()
                val rad = Math.toRadians(pAngle.toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()

                val tipX = px + cosA * 20f
                val tipY = py + sinA * 20f
                val rlX = px - cosA * 14f - sinA * 12f
                val rlY = py - sinA * 14f + cosA * 12f
                val rrX = px - cosA * 14f + sinA * 12f
                val rrY = py - sinA * 14f - cosA * 12f

                shipPath.moveTo(tipX, tipY)
                shipPath.lineTo(rlX, rlY)
                shipPath.lineTo(px - cosA * 6f, py - sinA * 6f)
                shipPath.lineTo(rrX, rrY)
                shipPath.close()
                c.drawPath(shipPath, paintShip)

                if (pThrusting) {
                    thrustPath.rewind()
                    val flameTipX = px - cosA * 24f
                    val flameTipY = py - sinA * 24f
                    thrustPath.moveTo(rlX, rlY)
                    thrustPath.lineTo(flameTipX, flameTipY)
                    thrustPath.lineTo(rrX, rrY)
                    c.drawPath(thrustPath, paintThrust)
                }
            }
        }

        if (gameState == STATE_PLAYING) {
            Ui.textLeft(c, "SCORE: $score", Ui.dp(70f), Ui.dp(30f), 16f, Ui.TEXT, true)
            Ui.textLeft(c, "WAVE: $wave", Ui.dp(70f), Ui.dp(52f), 13f, Ui.MUTED, false)
            Ui.textLeft(c, "LIVES: $lives", width - Ui.dp(120f), Ui.dp(30f), 16f, Ui.ACCENT, true)

            val padY = height - Ui.dp(110f)
            val padH = Ui.dp(90f)
            val btnW = Ui.dp(60f)
            val spacing = Ui.dp(12f)
            var curX = Ui.dp(20f)

            val rlRect = RectF(curX, padY, curX + btnW, padY + padH)
            Ui.roundRect(c, rlRect, 12f, if (btnRotateLeft) 0xFF3A3050.toInt() else 0xFF221E33.toInt())
            Ui.textCenter(c, "⟲", rlRect.centerX(), rlRect.centerY(), 28f, Ui.TEXT, true)
            curX += btnW + spacing

            val thRect = RectF(curX, padY, curX + btnW, padY + padH)
            Ui.roundRect(c, thRect, 12f, if (btnThrust) 0xFF3A3050.toInt() else 0xFF221E33.toInt())
            Ui.textCenter(c, "▲", thRect.centerX(), thRect.centerY(), 26f, Ui.TEXT, true)
            curX += btnW + spacing

            val rrRect = RectF(curX, padY, curX + btnW, padY + padH)
            Ui.roundRect(c, rrRect, 12f, if (btnRotateRight) 0xFF3A3050.toInt() else 0xFF221E33.toInt())
            Ui.textCenter(c, "⟳", rrRect.centerX(), rrRect.centerY(), 28f, Ui.TEXT, true)

            val fireW = Ui.dp(130f)
            val fireRect = RectF(width - Ui.dp(20f) - fireW, padY, width - Ui.dp(20f), padY + padH)
            Ui.roundRect(c, fireRect, 16f, if (btnFire) 0xFFFF5722.toInt() else 0xFFE63946.toInt())
            Ui.textCenter(c, "FIRE", fireRect.centerX(), fireRect.centerY(), 20f, 0xFFFFFFFF.toInt(), true)

        } else if (gameState == STATE_READY) {
            Ui.textCenter(c, "STAR BLASTER", width / 2f, height / 2f - Ui.dp(70f), 32f, Ui.TEXT, true)
            Ui.textCenter(c, "Best Score: $bestScore", width / 2f, height / 2f - Ui.dp(25f), 16f, Ui.MUTED, false)
            buttons.draw(c)
        } else if (gameState == STATE_GAMEOVER) {
            Ui.textCenter(c, "GAME OVER", width / 2f, height / 2f - Ui.dp(90f), 34f, 0xFFE63946.toInt(), true)
            Ui.textCenter(c, "Score: $score", width / 2f, height / 2f - Ui.dp(40f), 20f, Ui.TEXT, true)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, height / 2f - Ui.dp(10f), 15f, Ui.MUTED, false)
            buttons.draw(c)
        }

        Ui.roundRect(c, backButtonRect, 10f, 0xFF221E33.toInt())
        Ui.textCenter(c, "‹", backButtonRect.centerX(), backButtonRect.centerY() - Ui.dp(2f), 24f, Ui.TEXT, true)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y
        val action = e.actionMasked

        if (action == MotionEvent.ACTION_DOWN && backButtonRect.contains(x, y)) {
            app.back()
            return true
        }

        if (gameState == STATE_PLAYING) {
            val padY = height - Ui.dp(110f)
            val padH = Ui.dp(90f)
            val btnW = Ui.dp(60f)
            val spacing = Ui.dp(12f)
            var curX = Ui.dp(20f)

            val rlRect = RectF(curX, padY, curX + btnW, padY + padH)
            curX += btnW + spacing
            val thRect = RectF(curX, padY, curX + btnW, padY + padH)
            curX += btnW + spacing
            val rrRect = RectF(curX, padY, curX + btnW, padY + padH)

            val fireW = Ui.dp(130f)
            val fireRect = RectF(width - Ui.dp(20f) - fireW, padY, width - Ui.dp(20f), padY + padH)

            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                var touchingRL = false
                var touchingTH = false
                var touchingRR = false
                var touchingFire = false

                for (i in 0 until e.pointerCount) {
                    val pxCoord = e.getX(i)
                    val pyCoord = e.getY(i)
                    if (rlRect.contains(pxCoord, pyCoord)) touchingRL = true
                    if (thRect.contains(pxCoord, pyCoord)) touchingTH = true
                    if (rrRect.contains(pxCoord, pyCoord)) touchingRR = true
                    if (fireRect.contains(pxCoord, pyCoord)) touchingFire = true
                }

                btnRotateLeft = touchingRL
                btnThrust = touchingTH
                btnRotateRight = touchingRR
                btnFire = touchingFire
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                btnRotateLeft = false
                btnThrust = false
                btnRotateRight = false
                btnFire = false
            }
            return true
        } else {
            return buttons.onTouch(e, app)
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
