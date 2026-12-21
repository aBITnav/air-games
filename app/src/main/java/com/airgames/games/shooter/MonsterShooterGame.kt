// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.shooter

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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class MonsterShooterGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "monsters",
            name = "Monster Wave",
            tagline = "Blast incoming monster waves",
            color = 0xFFFF3366.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Action"
        ) { app, session -> MonsterShooterGame(app, session) }

        private const val STATE_READY = 0
        private const val STATE_PLAYING = 1
        private const val STATE_GAMEOVER = 2

        // Enemy types
        private const val TYPE_SWARMER = 0
        private const val TYPE_ZIGZAGGER = 1
        private const val TYPE_BRUTE = 2
        private const val TYPE_BOSS = 3

        // Drop types
        private const val DROP_TRIPLE = 0
        private const val DROP_RAPID = 1
        private const val DROP_SHIELD = 2
        private const val DROP_REPAIR = 3
        private const val DROP_BOMB = 4
    }

    private var gameState = STATE_READY
    private var score = 0
    private var bestScore = 0
    private var wave = 1
    private var kills = 0

    // Player
    private var playerX = 0f
    private var playerY = 0f
    private var playerRadius = 24f
    private var playerHp = 3
    private var playerMaxHp = 3
    private var shieldActive = false
    private var tripleShotTimer = 0f
    private var rapidFireTimer = 0f
    private var fireCooldown = 0f
    private var bombCharge = 100f // 0 to 100
    private var isDragging = false

    // Pools
    private class Bullet {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var active = false
    }

    private class Enemy {
        var type = TYPE_SWARMER
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var hp = 1
        var maxHp = 1
        var radius = 20f
        var phase = 0f
        var shootTimer = 0f
        var active = false
    }

    private class EnemyBullet {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var active = false
    }

    private class Drop {
        var type = DROP_TRIPLE
        var x = 0f
        var y = 0f
        var vy = 120f
        var active = false
    }

    private class Particle {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var color = 0
        var life = 0f
        var maxLife = 0.5f
        var radius = 4f
        var active = false
    }

    private val maxBullets = 40
    private val bullets = Array(maxBullets) { Bullet() }

    private val maxEnemies = 30
    private val enemies = Array(maxEnemies) { Enemy() }

    private val maxEnemyBullets = 40
    private val enemyBullets = Array(maxEnemyBullets) { EnemyBullet() }

    private val maxDrops = 10
    private val drops = Array(maxDrops) { Drop() }

    private val maxParticles = 60
    private val particles = Array(maxParticles) { Particle() }

    // Wave management
    private var enemiesToSpawn = 0
    private var enemiesSpawned = 0
    private var spawnTimer = 0f
    private var waveBannerTimer = 0f
    private var waveBannerText = ""

    // Starfield background
    private class Star(var x: Float, var y: Float, var speed: Float, var size: Float, var alpha: Int)
    private val stars = Array(40) { Star(0f, 0f, 0f, 0f, 255) }

    // Paints
    private val bgPaint = Paint().apply { color = 0xFF0B0F19.toInt(); style = Paint.Style.FILL }
    private val gridPaint = Paint().apply { color = 0x15FFFFFF; strokeWidth = 1f; style = Paint.Style.STROKE }
    private val starPaint = Paint().apply { color = 0x88FFFFFF.toInt(); style = Paint.Style.FILL }
    private val playerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF3366.toInt(); style = Paint.Style.FILL }
    private val playerCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL }
    private val shieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5500E5FF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val bulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD700.toInt(); style = Paint.Style.FILL }
    private val enemyBulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF4444.toInt(); style = Paint.Style.FILL }

    private val swarmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9C27B0.toInt(); style = Paint.Style.FILL }
    private val zigzaggerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF9800.toInt(); style = Paint.Style.FILL }
    private val brutePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE91E63.toInt(); style = Paint.Style.FILL }
    private val bossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF44336.toInt(); style = Paint.Style.FILL }

    private val hpBarBg = Paint().apply { color = 0x55000000; style = Paint.Style.FILL }
    private val hpBarFill = Paint().apply { color = 0xFF4CAF50.toInt(); style = Paint.Style.FILL }
    private val bossHpFill = Paint().apply { color = 0xFFFF3366.toInt(); style = Paint.Style.FILL }

    private val tempRect = RectF()
    private val bombButtonRect = RectF()

    init {
        loadBestScore()
    }

    private fun loadBestScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            bestScore = prefs.getInt("monsters_best", 0)
        } catch (e: Exception) {
            bestScore = 0
        }
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            try {
                val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
                prefs.edit().putInt("monsters_best", bestScore).apply()
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)

        if (gameState == STATE_READY) {
            playerX = w / 2f
            playerY = h - 120f
        }

        // Init stars
        val rng = Random(42)
        for (i in stars.indices) {
            stars[i].x = rng.nextFloat() * w
            stars[i].y = rng.nextFloat() * h
            stars[i].speed = 40f + rng.nextFloat() * 120f
            stars[i].size = 1f + rng.nextFloat() * 2.5f
            stars[i].alpha = 100 + rng.nextInt(155)
        }
    }

    private fun startGame() {
        score = 0
        wave = 1
        kills = 0
        playerHp = 3
        playerMaxHp = 3
        shieldActive = false
        tripleShotTimer = 0f
        rapidFireTimer = 0f
        bombCharge = 100f
        fireCooldown = 0f
        playerX = width / 2f
        playerY = height - 120f

        clearAllEntities()
        startWave()

        gameState = STATE_PLAYING
        startLoop()
    }

    private fun clearAllEntities() {
        for (b in bullets) b.active = false
        for (e in enemies) e.active = false
        for (eb in enemyBullets) eb.active = false
        for (d in drops) d.active = false
        for (p in particles) p.active = false
    }

    private fun startWave() {
        waveBannerText = if (wave % 5 == 0) "BOSS WAVE!" else "WAVE $wave"
        waveBannerTimer = 2.0f

        enemiesSpawned = 0
        enemiesToSpawn = 4 + wave * 2
        if (wave % 5 == 0) {
            enemiesToSpawn = 1 // Just the boss
        }
        spawnTimer = 0.5f
    }

    private fun spawnEnemy() {
        var e: Enemy? = null
        for (item in enemies) {
            if (!item.active) {
                e = item
                break
            }
        }
        if (e == null) return

        e.active = true
        e.phase = Random.nextFloat() * 6.28f
        e.shootTimer = 0f

        if (wave % 5 == 0) {
            e.type = TYPE_BOSS
            e.radius = 48f
            e.maxHp = 30 + wave * 10
            e.hp = e.maxHp
            e.x = width / 2f
            e.y = -60f
            e.vx = 80f
            e.vy = 40f
        } else {
            val roll = Random.nextFloat()
            if (wave >= 3 && roll < 0.25f) {
                e.type = TYPE_BRUTE
                e.radius = 32f
                e.maxHp = 6 + wave
                e.hp = e.maxHp
                e.x = 50f + Random.nextFloat() * (width - 100f)
                e.y = -40f
                e.vx = (Random.nextFloat() - 0.5f) * 40f
                e.vy = 50f + wave * 2f
            } else if (wave >= 2 && roll < 0.6f) {
                e.type = TYPE_ZIGZAGGER
                e.radius = 22f
                e.maxHp = 2
                e.hp = e.maxHp
                e.x = 40f + Random.nextFloat() * (width - 80f)
                e.y = -30f
                e.vx = 0f
                e.vy = 90f + wave * 3f
            } else {
                e.type = TYPE_SWARMER
                e.radius = 18f
                e.maxHp = 1
                e.hp = e.maxHp
                e.x = 30f + Random.nextFloat() * (width - 60f)
                e.y = -30f
                e.vx = (Random.nextFloat() - 0.5f) * 60f
                e.vy = 130f + wave * 4f
            }
        }
        enemiesSpawned++
    }

    private fun spawnDrop(x: Float, y: Float) {
        if (Random.nextFloat() > 0.35f) return
        var d: Drop? = null
        for (item in drops) {
            if (!item.active) {
                d = item
                break
            }
        }
        if (d == null) return
        d.active = true
        d.x = x
        d.y = y
        val roll = Random.nextFloat()
        d.type = when {
            roll < 0.25f -> DROP_TRIPLE
            roll < 0.50f -> DROP_RAPID
            roll < 0.70f -> DROP_SHIELD
            roll < 0.85f -> DROP_REPAIR
            else -> DROP_BOMB
        }
    }

    private fun spawnParticles(x: Float, y: Float, color: Int, count: Int = 8) {
        var spawned = 0
        for (p in particles) {
            if (!p.active) {
                p.active = true
                p.x = x
                p.y = y
                val angle = Random.nextFloat() * 6.28f
                val speed = 50f + Random.nextFloat() * 180f
                p.vx = cos(angle) * speed
                p.vy = sin(angle) * speed
                p.color = color
                p.life = 0f
                p.maxLife = 0.3f + Random.nextFloat() * 0.3f
                p.radius = 3f + Random.nextFloat() * 3f
                spawned++
                if (spawned >= count) break
            }
        }
    }

    private fun fireBullet() {
        val isTriple = tripleShotTimer > 0f
        val count = if (isTriple) 3 else 1

        for (i in 0 until count) {
            var b: Bullet? = null
            for (item in bullets) {
                if (!item.active) {
                    b = item
                    break
                }
            }
            if (b == null) break

            b.active = true
            b.x = playerX
            b.y = playerY - playerRadius
            b.vy = -750f

            if (isTriple) {
                if (i == 0) {
                    b.vx = -120f
                } else if (i == 2) {
                    b.vx = 120f
                } else {
                    b.vx = 0f
                }
            } else {
                b.vx = 0f
            }
        }
    }

    private fun triggerBomb() {
        if (bombCharge < 100f) return
        bombCharge = 0f

        for (eb in enemyBullets) eb.active = false
        for (e in enemies) {
            if (e.active) {
                e.hp -= 25
                spawnParticles(e.x, e.y, 0xFFFFD700.toInt(), 12)
                if (e.hp <= 0) {
                    e.active = false
                    score += when (e.type) {
                        TYPE_SWARMER -> 100
                        TYPE_ZIGZAGGER -> 200
                        TYPE_BRUTE -> 500
                        else -> 2000
                    }
                    kills++
                    spawnDrop(e.x, e.y)
                }
            }
        }
        spawnParticles(width / 2f, height / 2f, 0xFFFF3366.toInt(), 30)
    }

    override fun update(dt: Float) {
        if (gameState != STATE_PLAYING) return

        for (s in stars) {
            s.y += s.speed * dt
            if (s.y > height) {
                s.y = 0f
                s.x = Random.nextFloat() * width
            }
        }

        if (waveBannerTimer > 0f) {
            waveBannerTimer -= dt
        }

        if (tripleShotTimer > 0f) tripleShotTimer -= dt
        if (rapidFireTimer > 0f) rapidFireTimer -= dt
        if (bombCharge < 100f) {
            bombCharge = (bombCharge + dt * 12f).coerceAtMost(100f)
        }

        val interval = if (rapidFireTimer > 0f) 0.10f else 0.22f
        fireCooldown -= dt
        if (fireCooldown <= 0f) {
            fireBullet()
            fireCooldown = interval
        }

        if (enemiesSpawned < enemiesToSpawn) {
            spawnTimer -= dt
            if (spawnTimer <= 0f) {
                spawnEnemy()
                spawnTimer = if (wave % 5 == 0) 2.5f else 0.6f
            }
        } else {
            var anyActive = false
            for (e in enemies) {
                if (e.active) {
                    anyActive = true
                    break
                }
            }
            if (!anyActive) {
                wave++
                startWave()
            }
        }

        for (b in bullets) {
            if (!b.active) continue
            b.x += b.vx * dt
            b.y += b.vy * dt
            if (b.y < -20f || b.x < -20f || b.x > width + 20f) {
                b.active = false
            }
        }

        for (eb in enemyBullets) {
            if (!eb.active) continue
            eb.x += eb.vx * dt
            eb.y += eb.vy * dt
            if (eb.y > height + 20f || eb.y < -20f || eb.x < -20f || eb.x > width + 20f) {
                eb.active = false
            }

            val dx = eb.x - playerX
            val dy = eb.y - playerY
            if (dx * dx + dy * dy < (playerRadius + 6f) * (playerRadius + 6f)) {
                eb.active = false
                if (shieldActive) {
                    shieldActive = false
                    spawnParticles(playerX, playerY, 0xFF00E5FF.toInt(), 10)
                } else {
                    playerHp--
                    spawnParticles(playerX, playerY, 0xFFFF3366.toInt(), 12)
                    if (playerHp <= 0) {
                        gameOver()
                    }
                }
            }
        }

        for (e in enemies) {
            if (!e.active) continue

            e.phase += dt * 3f
            if (e.type == TYPE_ZIGZAGGER) {
                e.vx = sin(e.phase) * 160f
                e.x += e.vx * dt
                e.y += e.vy * dt
            } else if (e.type == TYPE_BOSS) {
                e.x += e.vx * dt
                if (e.x < e.radius + 20f || e.x > width - e.radius - 20f) {
                    e.vx = -e.vx
                }
                e.y = 120f + sin(e.phase * 0.5f) * 30f

                e.shootTimer += dt
                if (e.shootTimer >= 1.2f) {
                    e.shootTimer = 0f
                    for (i in -2..2) {
                        var eb: EnemyBullet? = null
                        for (item in enemyBullets) {
                            if (!item.active) {
                                eb = item
                                break
                            }
                        }
                        if (eb != null) {
                            eb.active = true
                            eb.x = e.x
                            eb.y = e.y + e.radius
                            val angle = 1.57f + i * 0.35f
                            val speed = 240f
                            eb.vx = cos(angle) * speed
                            eb.vy = sin(angle) * speed
                        }
                    }
                }
            } else {
                e.x += e.vx * dt
                e.y += e.vy * dt
            }

            if (e.x < e.radius) { e.x = e.radius; e.vx = -e.vx }
            if (e.x > width - e.radius) { e.x = width - e.radius; e.vx = -e.vx }

            if (e.y > height + 60f) {
                e.active = false
            }

            val pdx = e.x - playerX
            val pdy = e.y - playerY
            if (pdx * pdx + pdy * pdy < (e.radius + playerRadius) * (e.radius + playerRadius)) {
                e.active = false
                spawnParticles(playerX, playerY, 0xFFFF3366.toInt(), 15)
                if (shieldActive) {
                    shieldActive = false
                } else {
                    playerHp--
                    if (playerHp <= 0) {
                        gameOver()
                    }
                }
            }

            for (b in bullets) {
                if (!b.active) continue
                val bdx = b.x - e.x
                val bdy = b.y - e.y
                if (bdx * bdx + bdy * bdy < (e.radius + 8f) * (e.radius + 8f)) {
                    b.active = false
                    e.hp--
                    spawnParticles(b.x, b.y, 0xFFFFD700.toInt(), 4)
                    if (e.hp <= 0) {
                        e.active = false
                        score += when (e.type) {
                            TYPE_SWARMER -> 100
                            TYPE_ZIGZAGGER -> 200
                            TYPE_BRUTE -> 500
                            else -> 3000
                        }
                        kills++
                        spawnDrop(e.x, e.y)
                        spawnParticles(e.x, e.y, 0xFFE91E63.toInt(), 12)
                    }
                }
            }
        }

        for (d in drops) {
            if (!d.active) continue
            d.y += d.vy * dt
            if (d.y > height + 20f) {
                d.active = false
            }

            val dx = d.x - playerX
            val dy = d.y - playerY
            if (dx * dx + dy * dy < (playerRadius + 18f) * (playerRadius + 18f)) {
                d.active = false
                spawnParticles(playerX, playerY, 0xFF4CAF50.toInt(), 10)
                when (d.type) {
                    DROP_TRIPLE -> tripleShotTimer = 8.0f
                    DROP_RAPID -> rapidFireTimer = 8.0f
                    DROP_SHIELD -> shieldActive = true
                    DROP_REPAIR -> if (playerHp < playerMaxHp) playerHp++
                    DROP_BOMB -> bombCharge = 100f
                }
            }
        }

        for (p in particles) {
            if (!p.active) continue
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.life += dt
            if (p.life >= p.maxLife) {
                p.active = false
            }
        }

        invalidate()
    }

    private fun gameOver() {
        gameState = STATE_GAMEOVER
        saveBestScore()
        stopLoop()
        invalidate()
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val gridSize = Ui.dp(40f)
        val startX = (playerX * 0.1f) % gridSize
        var x = startX
        while (x < width) {
            c.drawLine(x, 0f, x, height.toFloat(), gridPaint)
            x += gridSize
        }
        var y = (System.currentTimeMillis() * 0.05f) % gridSize
        while (y < height) {
            c.drawLine(0f, y, width.toFloat(), y, gridPaint)
            y += gridSize
        }

        for (s in stars) {
            starPaint.alpha = s.alpha
            c.drawCircle(s.x, s.y, s.size, starPaint)
        }

        for (d in drops) {
            if (!d.active) continue
            val color = when (d.type) {
                DROP_TRIPLE -> 0xFFFFD700.toInt()
                DROP_RAPID -> 0xFF00E5FF.toInt()
                DROP_SHIELD -> 0xFF2196F3.toInt()
                DROP_REPAIR -> 0xFF4CAF50.toInt()
                else -> 0xFFFF3366.toInt()
            }
            playerPaint.color = color
            c.drawCircle(d.x, d.y, 14f, playerPaint)
            val label = when (d.type) {
                DROP_TRIPLE -> "3X"
                DROP_RAPID -> "RF"
                DROP_SHIELD -> "SH"
                DROP_REPAIR -> "+"
                else -> "BM"
            }
            Ui.textCenter(c, label, d.x, d.y, 10f, 0xFFFFFFFF.toInt(), true)
        }

        for (e in enemies) {
            if (!e.active) continue
            drawEnemy(c, e)
        }

        for (b in bullets) {
            if (!b.active) continue
            c.drawRect(b.x - 3f, b.y - 10f, b.x + 3f, b.y + 10f, bulletPaint)
        }

        for (eb in enemyBullets) {
            if (!eb.active) continue
            c.drawCircle(eb.x, eb.y, 5f, enemyBulletPaint)
        }

        for (p in particles) {
            if (!p.active) continue
            val alpha = ((1.0f - (p.life / p.maxLife)) * 255f).toInt().coerceIn(0, 255)
            playerPaint.color = p.color
            playerPaint.alpha = alpha
            c.drawCircle(p.x, p.y, p.radius, playerPaint)
        }

        if (gameState == STATE_PLAYING || gameState == STATE_READY) {
            val path = Path().apply {
                moveTo(playerX, playerY - playerRadius)
                lineTo(playerX - playerRadius * 0.8f, playerY + playerRadius)
                lineTo(playerX + playerRadius * 0.8f, playerY + playerRadius)
                close()
            }
            playerPaint.color = 0xFFFF3366.toInt()
            playerPaint.alpha = 255
            c.drawPath(path, playerPaint)

            c.drawCircle(playerX, playerY, 8f, playerCorePaint)

            if (shieldActive) {
                c.drawCircle(playerX, playerY, playerRadius + 8f, shieldPaint)
            }
        }

        drawHud(c)

        if (waveBannerTimer > 0f) {
            Ui.textCenter(c, waveBannerText, width / 2f, height / 3f, 32f, 0xFFFFD700.toInt(), true)
        }

        if (gameState == STATE_READY) {
            c.drawColor(0x88000000.toInt())
            Ui.textCenter(c, "MONSTER WAVE", width / 2f, height / 2f - 60f, 36f, 0xFFFF3366.toInt(), true)
            Ui.textCenter(c, "Drag to move & auto-fire. Bomb button bottom-right.", width / 2f, height / 2f - 10f, 14f, Ui.MUTED, false)
            Ui.textCenter(c, "TAP ANYWHERE TO START", width / 2f, height / 2f + 50f, 18f, 0xFFFFFFFF.toInt(), true)
        } else if (gameState == STATE_GAMEOVER) {
            c.drawColor(0x99000000.toInt())
            
            val cardW = Ui.dp(300f)
            val cardH = Ui.dp(340f)
            val cardX = (width - cardW) / 2f
            val cardY = (height - cardH) / 2f
            tempRect.set(cardX, cardY, cardX + cardW, cardY + cardH)
            Ui.roundRect(c, tempRect, Ui.dp(16f), Ui.CARD)

            Ui.textCenter(c, "GAME OVER", width / 2f, cardY + Ui.dp(40f), 28f, 0xFFFF3366.toInt(), true)

            Ui.textCenter(c, "Wave Reached: $wave", width / 2f, cardY + Ui.dp(95f), 18f, Ui.TEXT, true)
            Ui.textCenter(c, "Enemies Destroyed: $kills", width / 2f, cardY + Ui.dp(130f), 16f, Ui.MUTED, false)
            Ui.textCenter(c, "Score: $score", width / 2f, cardY + Ui.dp(165f), 22f, 0xFFFFD700.toInt(), true)
            Ui.textCenter(c, "Best: $bestScore", width / 2f, cardY + Ui.dp(200f), 16f, Ui.MUTED, false)

            val btnW = Ui.dp(200f)
            val btnH = Ui.dp(48f)
            val btnX = (width - btnW) / 2f
            val btnY = cardY + cardH - Ui.dp(70f)
            tempRect.set(btnX, btnY, btnX + btnW, btnY + btnH)
            Ui.roundRect(c, tempRect, Ui.dp(24f), 0xFFFF3366.toInt())
            Ui.textCenter(c, "PLAY AGAIN", width / 2f, btnY + btnH / 2f + 6f, 16f, 0xFFFFFFFF.toInt(), true)
        }

        val backBtnSize = Ui.dp(42f)
        tempRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + backBtnSize, Ui.dp(12f) + backBtnSize)
        Ui.roundRect(c, tempRect, Ui.dp(8f), Ui.CARD2)
        Ui.textCenter(c, "‹", tempRect.centerX(), tempRect.centerY() + 2f, 24f, Ui.TEXT, true)
    }

    private fun drawEnemy(c: Canvas, e: Enemy) {
        when (e.type) {
            TYPE_SWARMER -> {
                c.drawCircle(e.x, e.y, e.radius, swarmerPaint)
                c.drawCircle(e.x - 6f, e.y - 4f, 3f, playerCorePaint)
                c.drawCircle(e.x + 6f, e.y - 4f, 3f, playerCorePaint)
            }
            TYPE_ZIGZAGGER -> {
                val path = Path().apply {
                    moveTo(e.x, e.y - e.radius)
                    lineTo(e.x + e.radius, e.y)
                    lineTo(e.x, e.y + e.radius)
                    lineTo(e.x - e.radius, e.y)
                    close()
                }
                c.drawPath(path, zigzaggerPaint)
                c.drawCircle(e.x, e.y, 5f, playerCorePaint)
            }
            TYPE_BRUTE -> {
                c.drawCircle(e.x, e.y, e.radius, brutePaint)
                val barW = e.radius * 2f
                tempRect.set(e.x - barW / 2f, e.y - e.radius - 10f, e.x + barW / 2f, e.y - e.radius - 5f)
                c.drawRect(tempRect, hpBarBg)
                val fillW = barW * (e.hp.toFloat() / e.maxHp.toFloat())
                tempRect.set(e.x - barW / 2f, e.y - e.radius - 10f, e.x - barW / 2f + fillW, e.y - e.radius - 5f)
                c.drawRect(tempRect, hpBarFill)
            }
            TYPE_BOSS -> {
                c.drawCircle(e.x, e.y, e.radius, bossPaint)
                val hornPath = Path().apply {
                    moveTo(e.x - e.radius * 0.8f, e.y - e.radius * 0.5f)
                    lineTo(e.x - e.radius * 1.3f, e.y - e.radius * 1.4f)
                    lineTo(e.x - e.radius * 0.3f, e.y - e.radius * 0.8f)
                    close()
                }
                c.drawPath(hornPath, bossPaint)
                val hornPath2 = Path().apply {
                    moveTo(e.x + e.radius * 0.8f, e.y - e.radius * 0.5f)
                    lineTo(e.x + e.radius * 1.3f, e.y - e.radius * 1.4f)
                    lineTo(e.x + e.radius * 0.3f, e.y - e.radius * 0.8f)
                    close()
                }
                c.drawPath(hornPath2, bossPaint)

                val barW = width * 0.7f
                val barH = 10f
                val barX = (width - barW) / 2f
                val barY = Ui.dp(60f)
                tempRect.set(barX, barY, barX + barW, barY + barH)
                c.drawRect(tempRect, hpBarBg)
                val fillW = barW * (e.hp.toFloat() / e.maxHp.toFloat())
                tempRect.set(barX, barY, barX + fillW, barY + barH)
                c.drawRect(tempRect, bossHpFill)
                Ui.textCenter(c, "BOSS", width / 2f, barY - 8f, 12f, 0xFFFF3366.toInt(), true)
            }
        }
    }

    private fun drawHud(c: Canvas) {
        Ui.textLeft(c, "SCORE: $score", Ui.dp(64f), Ui.dp(24f), 16f, Ui.TEXT, true)
        Ui.textLeft(c, "WAVE $wave", Ui.dp(64f), Ui.dp(44f), 14f, Ui.MUTED, false)

        for (i in 0 until playerMaxHp) {
            val hx = Ui.dp(64f) + i * Ui.dp(22f)
            val hy = Ui.dp(66f)
            val color = if (i < playerHp) 0xFFFF3366.toInt() else 0x55FFFFFF.toInt()
            playerPaint.color = color
            c.drawCircle(hx, hy, 8f, playerPaint)
        }

        var badgeY = Ui.dp(90f)
        if (tripleShotTimer > 0f) {
            Ui.textLeft(c, "TRIPLE: ${tripleShotTimer.toInt()}s", Ui.dp(64f), badgeY, 12f, 0xFFFFD700.toInt(), true)
            badgeY += Ui.dp(18f)
        }
        if (rapidFireTimer > 0f) {
            Ui.textLeft(c, "RAPID: ${rapidFireTimer.toInt()}s", Ui.dp(64f), badgeY, 12f, 0xFF00E5FF.toInt(), true)
            badgeY += Ui.dp(18f)
        }
        if (shieldActive) {
            Ui.textLeft(c, "SHIELD ACTIVE", Ui.dp(64f), badgeY, 12f, 0xFF2196F3.toInt(), true)
        }

        val btnSize = Ui.dp(64f)
        val btnX = width - btnSize - Ui.dp(16f)
        val btnY = height - btnSize - Ui.dp(16f)
        bombButtonRect.set(btnX, btnY, btnX + btnSize, btnY + btnSize)

        val isReady = bombCharge >= 100f
        val bombColor = if (isReady) 0xFFFF3366.toInt() else 0xFF333333.toInt()
        Ui.roundRect(c, bombButtonRect, btnSize / 2f, bombColor)
        Ui.textCenter(c, "BOMB", bombButtonRect.centerX(), bombButtonRect.centerY() + 4f, 14f, 0xFFFFFFFF.toInt(), true)

        if (!isReady) {
            Ui.textCenter(c, "${bombCharge.toInt()}%", bombButtonRect.centerX(), bombButtonRect.centerY() - 10f, 10f, Ui.MUTED, false)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y

        val backBtnSize = Ui.dp(42f)
        if (x >= Ui.dp(12f) && x <= Ui.dp(12f) + backBtnSize && y >= Ui.dp(12f) && y <= Ui.dp(12f) + backBtnSize) {
            if (e.action == MotionEvent.ACTION_UP) {
                stopLoop()
                app.back()
            }
            return true
        }

        if (gameState == STATE_READY) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                startGame()
            }
            return true
        }

        if (gameState == STATE_GAMEOVER) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                val cardW = Ui.dp(300f)
                val cardH = Ui.dp(340f)
                val cardX = (width - cardW) / 2f
                val cardY = (height - cardH) / 2f
                val btnW = Ui.dp(200f)
                val btnH = Ui.dp(48f)
                val btnX = (width - btnW) / 2f
                val btnY = cardY + cardH - Ui.dp(70f)

                if (x >= btnX && x <= btnX + btnW && y >= btnY && y <= btnY + btnH) {
                    startGame()
                }
            }
            return true
        }

        if (gameState == STATE_PLAYING) {
            if (bombButtonRect.contains(x, y)) {
                if (e.action == MotionEvent.ACTION_DOWN) {
                    triggerBomb()
                }
                return true
            }

            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    playerX = x.coerceIn(playerRadius, width - playerRadius)
                    playerY = y.coerceIn(playerRadius + 50f, height - playerRadius - 50f)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        playerX = x.coerceIn(playerRadius, width - playerRadius)
                        playerY = y.coerceIn(playerRadius + 50f, height - playerRadius - 50f)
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
