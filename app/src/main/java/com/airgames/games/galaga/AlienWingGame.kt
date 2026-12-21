// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.galaga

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
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class AlienWingGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "galaga",
            name = "Alien Wing",
            tagline = "Classic alien formation shooter",
            color = 0xFF7209B7.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Action"
        ) { app, session -> AlienWingGame(app, session) }

        private const val STATE_READY = 0
        private const val STATE_PLAYING = 1
        private const val STATE_GAMEOVER = 2
    }

    private var gameState = STATE_READY
    private var score = 0
    private var bestScore = 0
    private var wave = 1
    private var lives = 3

    // Player
    private var playerX = 0f
    private var playerY = 0f
    private var isDragging = false
    private var fireCooldown = 0f

    // Entities
    private class Bullet(
        var x: Float = 0f,
        var y: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var fromEnemy: Boolean = false,
        var active: Boolean = false
    )

    private class Alien(
        var x: Float = 0f,
        var y: Float = 0f,
        var baseX: Float = 0f,
        var baseY: Float = 0f,
        var type: Int = 0,
        var hp: Int = 1,
        var maxHp: Int = 1,
        var active: Boolean = false
    )

    private class Particle(
        var x: Float = 0f,
        var y: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var color: Int = 0,
        var life: Float = 0f,
        var maxLife: Float = 0.4f,
        var size: Float = 4f,
        var active: Boolean = false
    )

    private class Star(
        var x: Float = 0f,
        var y: Float = 0f,
        var speed: Float = 0f,
        var size: Float = 2f
    )

    private val maxBullets = 50
    private val bullets = Array(maxBullets) { Bullet() }

    private val maxAliens = 40
    private val aliens = Array(maxAliens) { Alien() }

    private val maxParticles = 60
    private val particles = Array(maxParticles) { Particle() }

    private val maxStars = 40
    private val stars = Array(maxStars) { Star() }

    // Formation movement
    private var formationX = 0f
    private var formationDir = 1f
    private var formationSpeed = 35f
    private var shootTimer = 0f

    // UI Buttons
    private val buttons = ButtonSet()
    private lateinit var playBtn: Button
    private lateinit var restartBtn: Button

    // Back button rect
    private val backRect = RectF()

    // Preallocated Paints & Paths
    private val bgPaint = Paint().apply { color = 0xFF080711.toInt(); style = Paint.Style.FILL }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88FFFFFF.toInt(); style = Paint.Style.FILL }
    private val playerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4CC9F0.toInt(); style = Paint.Style.FILL }
    private val bulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4CC9F0.toInt(); style = Paint.Style.FILL }
    private val enemyBulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF72585.toInt(); style = Paint.Style.FILL }
    private val alienPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7209B7.toInt(); style = Paint.Style.FILL }
    private val alienPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A0CA3.toInt(); style = Paint.Style.FILL }
    private val alienPaint3 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF72585.toInt(); style = Paint.Style.FILL }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    
    private val shipPath = Path()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("galaga_best", 0)

        playBtn = Button("Play Wave 1", 0xFF7209B7.toInt(), "Destroy the alien fleet!") {
            startGame()
        }
        restartBtn = Button("Play Again", 0xFF7209B7.toInt(), "Try for a high score!") {
            startGame()
        }
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        playerX = w / 2f
        playerY = h - Ui.dp(80f)

        backRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        buttons.clear()
        val btnW = minOf(w.toFloat(), Ui.dp(300f))
        val btnH = Ui.dp(56f)
        val cx = (w - btnW) / 2f
        val cy = h / 2f + Ui.dp(20f)

        playBtn.rect.set(cx, cy, cx + btnW, cy + btnH)
        restartBtn.rect.set(cx, cy, cx + btnW, cy + btnH)

        buttons.add(playBtn)
        buttons.add(restartBtn)

        // Init stars
        for (i in stars.indices) {
            stars[i].x = Random.nextFloat() * w
            stars[i].y = Random.nextFloat() * h
            stars[i].speed = Random.nextFloat() * 40f + 20f
            stars[i].size = Random.nextFloat() * 2f + 1f
        }
    }

    private fun startGame() {
        score = 0
        wave = 1
        lives = 3
        gameState = STATE_PLAYING
        spawnWave()
        startLoop()
    }

    private fun spawnWave() {
        formationX = 0f
        formationDir = 1f
        formationSpeed = 35f + wave * 5f
        shootTimer = 0f

        for (b in bullets) b.active = false

        val rows = 4
        val cols = 8
        val spacingX = (width - Ui.dp(80f)) / cols
        val spacingY = Ui.dp(40f)
        val startX = Ui.dp(40f) + spacingX / 2f
        val startY = Ui.dp(90f)

        var idx = 0
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (idx < maxAliens) {
                    val alien = aliens[idx]
                    alien.active = true
                    alien.type = if (r == 0) 2 else if (r == 1) 1 else 0
                    alien.maxHp = if (r == 0) 2 + wave / 2 else 1
                    alien.hp = alien.maxHp
                    alien.baseX = startX + c * spacingX
                    alien.baseY = startY + r * spacingY
                    alien.x = alien.baseX
                    alien.y = alien.baseY
                    idx++
                }
            }
        }
        for (i in idx until maxAliens) {
            aliens[i].active = false
        }
    }

    private fun spawnBullet(x: Float, y: Float, vx: Float, vy: Float, fromEnemy: Boolean) {
        for (b in bullets) {
            if (!b.active) {
                b.x = x
                b.y = y
                b.vx = vx
                b.vy = vy
                b.fromEnemy = fromEnemy
                b.active = true
                break
            }
        }
    }

    private fun spawnExplosion(x: Float, y: Float, color: Int, count: Int = 12) {
        var spawned = 0
        for (p in particles) {
            if (!p.active) {
                p.x = x
                p.y = y
                val angle = Random.nextFloat() * 6.28318f
                val speed = Random.nextFloat() * 120f + 40f
                p.vx = sin(angle) * speed
                p.vy = kotlin.math.cos(angle) * speed
                p.color = color
                p.life = 0f
                p.maxLife = Random.nextFloat() * 0.3f + 0.2f
                p.size = Random.nextFloat() * 4f + 2f
                p.active = true
                spawned++
                if (spawned >= count) break
            }
        }
    }

    override fun update(dt: Float) {
        if (width == 0 || height == 0) return

        for (s in stars) {
            s.y += s.speed * dt
            if (s.y > height) {
                s.y = 0f
                s.x = Random.nextFloat() * width
            }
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

        if (gameState != STATE_PLAYING) return

        fireCooldown -= dt
        if (fireCooldown <= 0f) {
            fireCooldown = 0.22f
            spawnBullet(playerX - Ui.dp(12f), playerY - Ui.dp(20f), 0f, -600f, false)
            spawnBullet(playerX + Ui.dp(12f), playerY - Ui.dp(20f), 0f, -600f, false)
        }

        for (b in bullets) {
            if (b.active) {
                b.x += b.vx * dt
                b.y += b.vy * dt

                if (b.y < -20f || b.y > height + 20f) {
                    b.active = false
                    continue
                }

                if (b.fromEnemy) {
                    val distSq = (b.x - playerX) * (b.x - playerX) + (b.y - playerY) * (b.y - playerY)
                    if (distSq < Ui.dp(20f) * Ui.dp(20f)) {
                        b.active = false
                        lives--
                        spawnExplosion(playerX, playerY, 0xFF4CC9F0.toInt(), 20)
                        if (lives <= 0) {
                            gameOver()
                        }
                        break
                    }
                } else {
                    for (a in aliens) {
                        if (a.active) {
                            val hitRadius = Ui.dp(18f)
                            if (abs(b.x - a.x) < hitRadius && abs(b.y - a.y) < hitRadius) {
                                b.active = false
                                a.hp--
                                spawnExplosion(b.x, b.y, 0xFF7209B7.toInt(), 5)
                                if (a.hp <= 0) {
                                    a.active = false
                                    score += (a.type + 1) * 100
                                    spawnExplosion(a.x, a.y, 0xFFF72585.toInt(), 16)
                                }
                                break
                            }
                        }
                    }
                }
            }
        }

        formationX += formationDir * formationSpeed * dt
        if (formationX > Ui.dp(40f) || formationX < -Ui.dp(40f)) {
            formationDir *= -1f
            for (a in aliens) {
                if (a.active) {
                    a.baseY += Ui.dp(10f)
                    if (a.baseY > playerY - Ui.dp(50f)) {
                        gameOver()
                    }
                }
            }
        }

        var anyAlienActive = false
        for (a in aliens) {
            if (a.active) {
                anyAlienActive = true
                a.x = a.baseX + formationX
                a.y = a.baseY + sin(System.currentTimeMillis() * 0.005f + a.baseX) * Ui.dp(6f)
            }
        }

        if (!anyAlienActive) {
            wave++
            spawnWave()
        }

        shootTimer += dt
        val shootInterval = (1.2f - wave * 0.1f).coerceAtLeast(0.3f)
        if (shootTimer >= shootInterval) {
            shootTimer = 0f
            val activeAliens = ArrayList<Alien>()
            for (a in aliens) {
                if (a.active) activeAliens.add(a)
            }
            if (activeAliens.isNotEmpty()) {
                val shooter = activeAliens[Random.nextInt(activeAliens.size)]
                spawnBullet(shooter.x, shooter.y + Ui.dp(15f), 0f, 300f + wave * 25f, true)
            }
        }
    }

    private fun gameOver() {
        gameState = STATE_GAMEOVER
        stopLoop()
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("galaga_best", bestScore).apply()
        }
    }

    override fun draw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        c.drawRect(0f, 0f, w, h, bgPaint)

        for (s in stars) {
            c.drawCircle(s.x, s.y, s.size, starPaint)
        }

        for (p in particles) {
            if (p.active) {
                val pPaint = Paint().apply { color = p.color; style = Paint.Style.FILL }
                c.drawCircle(p.x, p.y, p.size, pPaint)
            }
        }

        if (gameState == STATE_PLAYING || gameState == STATE_GAMEOVER) {
            for (a in aliens) {
                if (a.active) {
                    val paint = when (a.type) {
                        2 -> alienPaint3
                        1 -> alienPaint2
                        else -> alienPaint1
                    }
                    val radius = Ui.dp(16f)
                    c.drawCircle(a.x, a.y, radius, paint)
                    c.drawCircle(a.x - Ui.dp(5f), a.y - Ui.dp(3f), Ui.dp(3f), starPaint)
                    c.drawCircle(a.x + Ui.dp(5f), a.y - Ui.dp(3f), Ui.dp(3f), starPaint)
                }
            }

            for (b in bullets) {
                if (b.active) {
                    val bPaint = if (b.fromEnemy) enemyBulletPaint else bulletPaint
                    c.drawCircle(b.x, b.y, Ui.dp(4f), bPaint)
                }
            }

            if (gameState == STATE_PLAYING || lives > 0) {
                shipPath.rewind()
                shipPath.moveTo(playerX, playerY - Ui.dp(22f))
                shipPath.lineTo(playerX - Ui.dp(22f), playerY + Ui.dp(18f))
                shipPath.lineTo(playerX - Ui.dp(10f), playerY + Ui.dp(12f))
                shipPath.lineTo(playerX, playerY + Ui.dp(18f))
                shipPath.lineTo(playerX + Ui.dp(10f), playerY + Ui.dp(12f))
                shipPath.lineTo(playerX + Ui.dp(22f), playerY + Ui.dp(18f))
                shipPath.close()
                c.drawPath(shipPath, playerPaint)

                c.drawCircle(playerX, playerY, Ui.dp(6f), bulletPaint)
            }

            hudPaint.textSize = Ui.dp(16f)
            c.drawText("SCORE: $score", Ui.dp(68f), Ui.dp(32f), hudPaint)
            c.drawText("WAVE: $wave", Ui.dp(68f), Ui.dp(56f), hudPaint)
            c.drawText("LIVES: $lives", w - Ui.dp(110f), Ui.dp(32f), hudPaint)
        }

        Ui.roundRect(c, backRect, Ui.dp(8f), 0x33FFFFFF.toInt())
        Ui.textCenter(c, "‹", backRect.centerX(), backRect.centerY() - Ui.dp(2f), Ui.dp(28f), 0xFFFFFFFF.toInt(), true)

        if (gameState == STATE_READY) {
            c.drawRect(0f, 0f, w, h, Paint().apply { color = 0xAA080711.toInt(); style = Paint.Style.FILL })
            
            Ui.textCenter(c, INFO.name, w / 2f, h / 2f - Ui.dp(90f), Ui.dp(36f), 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, INFO.tagline, w / 2f, h / 2f - Ui.dp(50f), Ui.dp(16f), 0xFFAAAAAA.toInt(), false)

            buttons.draw(c)
        } else if (gameState == STATE_GAMEOVER) {
            c.drawRect(0f, 0f, w, h, Paint().apply { color = 0xBB080711.toInt(); style = Paint.Style.FILL })

            Ui.textCenter(c, "GAME OVER", w / 2f, h / 2f - Ui.dp(100f), Ui.dp(36f), 0xFFF72585.toInt(), true)
            Ui.textCenter(c, "Final Score: $score", w / 2f, h / 2f - Ui.dp(50f), Ui.dp(20f), 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, "Best Score: $bestScore", w / 2f, h / 2f - Ui.dp(20f), Ui.dp(16f), 0xFFAAAAAA.toInt(), false)

            buttons.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y

        if (backRect.contains(x, y)) {
            if (e.action == MotionEvent.ACTION_UP) {
                app.back()
            }
            return true
        }

        if (gameState == STATE_READY || gameState == STATE_GAMEOVER) {
            return buttons.onTouch(e, app)
        }

        if (gameState == STATE_PLAYING) {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    playerX = x.coerceIn(Ui.dp(30f), width - Ui.dp(30f))
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        playerX = x.coerceIn(Ui.dp(30f), width - Ui.dp(30f))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                }
            }
            return true
        }

        return super.onTouch(e)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
