// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.bricks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

class BrickBreakerGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "bricks",
            name = "Brick Breaker",
            tagline = "Smash neon brick walls",
            color = 0xFFE63946.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> BrickBreakerGame(app, session) }

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2
        const val STATE_VICTORY = 3

        const val POWERUP_WIDE = 0
        const val POWERUP_MULTIBALL = 1
        const val POWERUP_LIFE = 2
    }

    private var gameState = STATE_MENU

    // Game stats & scores
    private var score = 0
    private var lives = 3
    private var level = 1
    private var bestScore = 0

    // Dimensions
    private var gameWidth = 0f
    private var gameHeight = 0f
    private var playTop = 0f
    private var playBottom = 0f

    // Paddle
    private var paddleX = 0f
    private var paddleY = 0f
    private var paddleW = 120f
    private var paddleH = 20f
    private var basePaddleW = 120f
    private var wideTimer = 0f

    // Balls (support multi-ball)
    class Ball(
        var x: Float = 0f,
        var y: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var active: Boolean = false,
        var stuck: Boolean = true
    )
    private val maxBalls = 10
    private val balls = Array(maxBalls) { Ball() }

    // Bricks (grid)
    class Brick(
        var x: Float = 0f,
        var y: Float = 0f,
        var w: Float = 0f,
        var h: Float = 0f,
        var hp: Int = 1,
        var maxHp: Int = 1,
        var color: Int = 0,
        var alive: Boolean = false
    )
    private val maxBricks = 64
    private val bricks = Array(maxBricks) { Brick() }
    private var activeBrickCount = 0

    // Power-ups falling
    class PowerUp(
        var x: Float = 0f,
        var y: Float = 0f,
        var vy: Float = 150f,
        var type: Int = 0,
        var active: Boolean = false
    )
    private val maxPowerUps = 8
    private val powerUps = Array(maxPowerUps) { PowerUp() }

    // UI Buttons
    private val playButton = Button("START GAME", 0xFFE63946.toInt()) { startGame() }
    private val restartButton = Button("PLAY AGAIN", 0xFFE63946.toInt()) { startGame() }
    private val nextLevelButton = Button("NEXT LEVEL", 0xFF2EB872.toInt()) { startNextLevel() }
    private val backBtnRect = RectF()

    // Paints (reused to avoid allocation in draw)
    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val rectF = RectF()

    init {
        loadBestScore()
    }

    private fun loadBestScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            bestScore = prefs.getInt("bricks_best", 0)
        } catch (_: Exception) {}
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            try {
                val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
                prefs.edit().putInt("bricks_best", bestScore).apply()
            } catch (_: Exception) {}
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        gameWidth = w.toFloat()
        gameHeight = h.toFloat()

        playTop = Ui.dp(70f)
        playBottom = gameHeight - Ui.dp(20f)

        basePaddleW = gameWidth * 0.22f
        paddleW = basePaddleW
        paddleH = Ui.dp(16f)
        paddleY = playBottom - Ui.dp(30f)
        if (paddleX == 0f) paddleX = (gameWidth - paddleW) / 2f

        // Layout buttons
        val btnW = minOf(gameWidth * 0.7f, Ui.dp(280f))
        val btnH = Ui.dp(56f)
        playButton.rect.set((gameWidth - btnW) / 2f, gameHeight * 0.6f, (gameWidth + btnW) / 2f, gameHeight * 0.6f + btnH)
        restartButton.rect.set((gameWidth - btnW) / 2f, gameHeight * 0.65f, (gameWidth + btnW) / 2f, gameHeight * 0.65f + btnH)
        nextLevelButton.rect.set((gameWidth - btnW) / 2f, gameHeight * 0.65f, (gameWidth + btnW) / 2f, gameHeight * 0.65f + btnH)

        backBtnRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        if (gameState == STATE_PLAYING) {
            startLoop()
        }
    }

    private fun startGame() {
        score = 0
        lives = 3
        level = 1
        gameState = STATE_PLAYING
        initLevel()
        startLoop()
    }

    private fun startNextLevel() {
        level++
        gameState = STATE_PLAYING
        initLevel()
        startLoop()
    }

    private fun initLevel() {
        wideTimer = 0f
        paddleW = basePaddleW
        for (b in balls) b.active = false
        for (p in powerUps) p.active = false

        // Spawn primary ball stuck to paddle
        balls[0].active = true
        balls[0].stuck = true
        balls[0].vx = 0f
        balls[0].vy = 0f

        // Generate bricks layout based on level
        for (b in bricks) b.alive = false
        activeBrickCount = 0

        val cols = 7
        val rows = 4 + minOf(level, 4)
        val marginX = Ui.dp(20f)
        val availableW = gameWidth - (marginX * 2f)
        val brickW = (availableW - (cols - 1) * Ui.dp(6f)) / cols
        val brickH = Ui.dp(24f)
        val startY = playTop + Ui.dp(40f)

        val colors = intArrayOf(0xFFE63946.toInt(), 0xFF4F8CFF.toInt(), 0xFF2EB872.toInt(), 0xFFFFB703.toInt(), 0xFF9D4EDD.toInt(), 0xFFFF5C8A.toInt())

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                // Pattern variations
                if (level % 2 == 0 && (r + c) % 2 != 0) continue // Checkerboard
                if (level % 3 == 0 && (c == 0 || c == cols - 1 || r == 0)) continue // Fortress frame

                val index = r * cols + c
                if (index < maxBricks) {
                    val brick = bricks[index]
                    brick.x = marginX + c * (brickW + Ui.dp(6f))
                    brick.y = startY + r * (brickH + Ui.dp(6f))
                    brick.w = brickW
                    brick.h = brickH
                    brick.maxHp = if (level > 2 && r < 2 && Random.nextFloat() < 0.4f) 2 else 1
                    brick.hp = brick.maxHp
                    brick.color = colors[(r + level) % colors.size]
                    brick.alive = true
                    activeBrickCount++
                }
            }
        }
        if (activeBrickCount == 0) {
            // fallback ensure at least some bricks
            val brick = bricks[0]
            brick.x = gameWidth / 2f - Ui.dp(40f)
            brick.y = playTop + Ui.dp(50f)
            brick.w = Ui.dp(80f)
            brick.h = Ui.dp(24f)
            brick.hp = 1
            brick.maxHp = 1
            brick.color = colors[0]
            brick.alive = true
            activeBrickCount = 1
        }
    }

    override fun update(dt: Float) {
        if (gameState != STATE_PLAYING) return

        // Wide paddle timer
        if (wideTimer > 0f) {
            wideTimer -= dt
            if (wideTimer <= 0f) paddleW = basePaddleW
        }

        // Move stuck ball with paddle
        val pCenterX = paddleX + paddleW / 2f
        for (b in balls) {
            if (b.active && b.stuck) {
                b.x = pCenterX
                b.y = paddleY - Ui.dp(10f)
            }
        }

        // Update active balls
        val baseSpeed = Ui.dp(350f) + level * Ui.dp(25f)
        for (b in balls) {
            if (!b.active || b.stuck) continue

            b.x += b.vx * dt
            b.y += b.vy * dt

            // Wall collisions (Left / Right)
            val r = Ui.dp(8f)
            if (b.x - r < 0f) {
                b.x = r
                b.vx = -b.vx
            } else if (b.x + r > gameWidth) {
                b.x = gameWidth - r
                b.vx = -b.vx
            }

            // Top collision
            if (b.y - r < playTop) {
                b.y = playTop + r
                b.vy = -b.vy
            }

            // Paddle collision
            val paddleRect = RectF(paddleX, paddleY, paddleX + paddleW, paddleY + paddleH)
            if (b.vy > 0f && b.x >= paddleRect.left - r && b.x <= paddleRect.right + r && b.y + r >= paddleRect.top && b.y - r <= paddleRect.bottom) {
                b.y = paddleRect.top - r
                val hitOffset = (b.x - (paddleX + paddleW / 2f)) / (paddleW / 2f) // -1 to 1
                val maxAngle = Math.PI.toFloat() * 0.35f // ~63 deg
                val angle = hitOffset * maxAngle
                val speed = sqrt(b.vx * b.vx + b.vy * b.vy).coerceAtLeast(baseSpeed)
                b.vx = speed * sin(angle)
                b.vy = -speed * cos(angle).absoluteValue
            }

            // Brick collisions
            for (brick in bricks) {
                if (!brick.alive) continue
                val brickRect = RectF(brick.x, brick.y, brick.x + brick.w, brick.y + brick.h)
                if (b.x >= brickRect.left - r && b.x <= brickRect.right + r && b.y >= brickRect.top - r && b.y <= brickRect.bottom + r) {
                    brick.hp--
                    score += 10 * level
                    if (brick.hp <= 0) {
                        brick.alive = false
                        activeBrickCount--
                        // Chance to spawn power-up
                        if (Random.nextFloat() < 0.25f) {
                            spawnPowerUp(brick.x + brick.w / 2f, brick.y + brick.h / 2f)
                        }
                    }
                    b.vy = -b.vy
                    break
                }
            }

            // Bottom out (lost ball)
            if (b.y > gameHeight + Ui.dp(20f)) {
                b.active = false
            }
        }

        // Check if all balls lost
        var anyBallActive = false
        for (b in balls) {
            if (b.active) anyBallActive = true
        }
        if (!anyBallActive) {
            lives--
            if (lives <= 0) {
                gameState = STATE_GAMEOVER
                saveBestScore()
                stopLoop()
            } else {
                // Respawn stuck ball
                balls[0].active = true
                balls[0].stuck = true
                paddleX = (gameWidth - paddleW) / 2f
            }
        }

        // Check victory (all bricks destroyed)
        if (activeBrickCount <= 0) {
            gameState = STATE_VICTORY
            saveBestScore()
            stopLoop()
        }

        // Update power-ups
        for (p in powerUps) {
            if (!p.active) continue
            p.y += p.vy * dt
            // Catch by paddle
            val paddleRect = RectF(paddleX, paddleY, paddleX + paddleW, paddleY + paddleH)
            val pSize = Ui.dp(16f)
            if (p.x + pSize >= paddleRect.left && p.x - pSize <= paddleRect.right && p.y + pSize >= paddleRect.top && p.y - pSize <= paddleRect.bottom) {
                p.active = false
                applyPowerUp(p.type)
            } else if (p.y > gameHeight) {
                p.active = false
            }
        }
    }

    private fun spawnPowerUp(x: Float, y: Float) {
        for (p in powerUps) {
            if (!p.active) {
                p.x = x
                p.y = y
                p.type = Random.nextInt(3)
                p.active = true
                break
            }
        }
    }

    private fun applyPowerUp(type: Int) {
        score += 50
        when (type) {
            POWERUP_WIDE -> {
                paddleW = basePaddleW * 1.5f
                wideTimer = 10f
            }
            POWERUP_MULTIBALL -> {
                var spawned = 0
                for (b in balls) {
                    if (b.active && !b.stuck && spawned < 2) {
                        for (nb in balls) {
                            if (!nb.active) {
                                nb.active = true
                                nb.stuck = false
                                nb.x = b.x
                                nb.y = b.y
                                val angle = (Random.nextFloat() - 0.5f) * 1.2f
                                val speed = sqrt(b.vx * b.vx + b.vy * b.vy)
                                nb.vx = speed * sin(angle)
                                nb.vy = -speed * cos(angle).absoluteValue
                                spawned++
                                break
                            }
                        }
                    }
                }
            }
            POWERUP_LIFE -> {
                lives++
            }
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw Header HUD
        paintFill.color = Ui.CARD
        c.drawRect(0f, 0f, gameWidth, playTop, paintFill)

        Ui.textLeft(c, "SCORE: $score", Ui.dp(70f), playTop / 2f, Ui.dp(16f), Ui.TEXT, true)
        Ui.textCenter(c, "LIVES: $lives", gameWidth * 0.65f, playTop / 2f, Ui.dp(16f), Ui.ACCENT2, true)
        Ui.textLeft(c, "LVL $level", gameWidth * 0.82f, playTop / 2f, Ui.dp(16f), Ui.GOOD, true)

        // Back button
        Ui.roundRect(c, backBtnRect, Ui.dp(10f), Ui.CARD2)
        Ui.textCenter(c, "‹", backBtnRect.centerX(), backBtnRect.centerY(), Ui.dp(24f), Ui.TEXT, true)

        if (gameState == STATE_MENU) {
            Ui.textCenter(c, INFO.name, gameWidth / 2f, gameHeight * 0.35f, Ui.dp(36f), Ui.TEXT, true)
            Ui.textCenter(c, INFO.tagline, gameWidth / 2f, gameHeight * 0.43f, Ui.dp(16f), Ui.MUTED, false)
            Ui.textCenter(c, "BEST SCORE: $bestScore", gameWidth / 2f, gameHeight * 0.50f, Ui.dp(18f), Ui.ACCENT, true)
            playButton.draw(c)
            return
        }

        // Draw Bricks
        for (brick in bricks) {
            if (!brick.alive) continue
            rectF.set(brick.x, brick.y, brick.x + brick.w, brick.y + brick.h)
            Ui.roundRect(c, rectF, Ui.dp(4f), brick.color)
            if (brick.maxHp > 1 && brick.hp < brick.maxHp) {
                paintStroke.color = 0x88FFFFFF.toInt()
                c.drawRoundRect(rectF, Ui.dp(4f), Ui.dp(4f), paintStroke)
            }
        }

        // Draw Paddle
        rectF.set(paddleX, paddleY, paddleX + paddleW, paddleY + paddleH)
        Ui.roundRect(c, rectF, Ui.dp(8f), Ui.ACCENT)

        // Draw Balls
        for (b in balls) {
            if (!b.active) continue
            paintFill.color = Ui.TEXT
            c.drawCircle(b.x, b.y, Ui.dp(8f), paintFill)
        }

        // Draw Power-ups
        for (p in powerUps) {
            if (!p.active) continue
            val pSize = Ui.dp(14f)
            rectF.set(p.x - pSize, p.y - pSize, p.x + pSize, p.y + pSize)
            val pColor = when (p.type) {
                POWERUP_WIDE -> Ui.ACCENT
                POWERUP_MULTIBALL -> Ui.GOOD
                else -> Ui.ACCENT2
            }
            Ui.roundRect(c, rectF, Ui.dp(4f), pColor)
            val label = when (p.type) { POWERUP_WIDE -> "W"; POWERUP_MULTIBALL -> "M"; else -> "+" }
            Ui.textCenter(c, label, p.x, p.y, Ui.dp(12f), Ui.TEXT, true)
        }

        // Game Over / Victory Overlay
        if (gameState == STATE_GAMEOVER) {
            paintFill.color = 0xCC0F1226.toInt()
            c.drawRect(0f, 0f, gameWidth, gameHeight, paintFill)
            Ui.textCenter(c, "GAME OVER", gameWidth / 2f, gameHeight * 0.38f, Ui.dp(36f), Ui.ACCENT2, true)
            Ui.textCenter(c, "Final Score: $score", gameWidth / 2f, gameHeight * 0.46f, Ui.dp(20f), Ui.TEXT, true)
            Ui.textCenter(c, "Best Score: $bestScore", gameWidth / 2f, gameHeight * 0.52f, Ui.dp(16f), Ui.MUTED, false)
            restartButton.draw(c)
        } else if (gameState == STATE_VICTORY) {
            paintFill.color = 0xCC0F1226.toInt()
            c.drawRect(0f, 0f, gameWidth, gameHeight, paintFill)
            Ui.textCenter(c, "LEVEL CLEAR!", gameWidth / 2f, gameHeight * 0.38f, Ui.dp(36f), Ui.GOOD, true)
            Ui.textCenter(c, "Score: $score", gameWidth / 2f, gameHeight * 0.46f, Ui.dp(20f), Ui.TEXT, true)
            nextLevelButton.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y

        if (e.action == MotionEvent.ACTION_DOWN) {
            if (backBtnRect.contains(x, y)) {
                app.back()
                return true
            }
            if (gameState == STATE_MENU) {
                if (playButton.rect.contains(x, y)) {
                    playButton.onClick()
                    return true
                }
            } else if (gameState == STATE_GAMEOVER) {
                if (restartButton.rect.contains(x, y)) {
                    restartButton.onClick()
                    return true
                }
            } else if (gameState == STATE_VICTORY) {
                if (nextLevelButton.rect.contains(x, y)) {
                    nextLevelButton.onClick()
                    return true
                }
            }
        }

        if (gameState == STATE_PLAYING) {
            when (e.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    paddleX = (x - paddleW / 2f).coerceIn(0f, gameWidth - paddleW)
                    if (e.action == MotionEvent.ACTION_DOWN) {
                        for (b in balls) {
                            if (b.active && b.stuck) {
                                b.stuck = false
                                val speed = Ui.dp(350f) + level * Ui.dp(25f)
                                b.vx = 0f
                                b.vy = -speed
                            }
                        }
                    }
                    return true
                }
            }
        }

        return super.onTouch(e)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
