// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.slither

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

class OrbitWormGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "slither",
            name = "Orbit Worm",
            tagline = "Eat orbs, outlast rival worms",
            color = 0xFF00BBF9.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> OrbitWormGame(app, session) }

        private const val WORLD_SIZE = 2400f
        private const val INITIAL_LENGTH = 20
        private const val MAX_SEGMENTS = 300
    }

    private val prefs by lazy { app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE) }
    private var bestScore = 0

    // Player worm state
    private var playerX = WORLD_SIZE / 2f
    private var playerY = WORLD_SIZE / 2f
    private var playerAngle = 0f
    private var playerTargetAngle = 0f
    private var playerLength = INITIAL_LENGTH
    private val playerXHist = FloatArray(MAX_SEGMENTS)
    private val playerYHist = FloatArray(MAX_SEGMENTS)

    // AI Worms (4 rivals)
    private class AiWorm(
        var x: Float,
        var y: Float,
        var angle: Float,
        var length: Int,
        val color: Int,
        val xHist: FloatArray = FloatArray(MAX_SEGMENTS),
        val yHist: FloatArray = FloatArray(MAX_SEGMENTS),
        var changeTimer: Float = 0f
    )

    private val aiWorms = ArrayList<AiWorm>()

    // Food orbs
    private class Food(var x: Float, var y: Float, var color: Int, var size: Float)
    private val foods = ArrayList<Food>()

    // Game stats
    private var score = 0
    private var kills = 0
    private var isGameOver = false

    // UI Buttons
    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2, null) { app.back() }
    private val restartBtn = Button("Play Again", 0xFF00BBF9.toInt(), null) { resetGame() }

    // Pre-allocated paints & rects
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0F19.toInt() }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2200BBF9.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF477E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val playerHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00BBF9.toInt() }
    private val playerBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00F5D4.toInt() }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0F19.toInt() }

    private val aiHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aiBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val foodPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudCardRect = RectF()
    private val restartRect = RectF()
    private val backRect = RectF()

    init {
        bestScore = prefs.getInt("orbitworm_best", 0)
        resetGame()
        startLoop()
    }

    private fun resetGame() {
        score = 0
        kills = 0
        isGameOver = false
        playerX = WORLD_SIZE / 2f
        playerY = WORLD_SIZE / 2f
        playerAngle = 0f
        playerTargetAngle = 0f
        playerLength = INITIAL_LENGTH

        for (i in 0 until MAX_SEGMENTS) {
            playerXHist[i] = playerX
            playerYHist[i] = playerY
        }

        // Initialize AI worms
        aiWorms.clear()
        val aiColors = intArrayOf(0xFFFF007F.toInt(), 0xFFFFB703.toInt(), 0xFF7209B7.toInt(), 0xFF4CC9F0.toInt())
        val rand = Random(System.currentTimeMillis())
        for (i in 0 until 4) {
            val angle = rand.nextFloat() * 2f * PI.toFloat()
            val dist = 600f + rand.nextFloat() * 400f
            val ax = WORLD_SIZE / 2f + cos(angle) * dist
            val ay = WORLD_SIZE / 2f + sin(angle) * dist
            val ai = AiWorm(ax, ay, rand.nextFloat() * 2f * PI.toFloat(), 30 + rand.nextInt(20), aiColors[i % aiColors.size])
            for (j in 0 until MAX_SEGMENTS) {
                ai.xHist[j] = ax
                ai.yHist[j] = ay
            }
            aiWorms.add(ai)
        }

        // Initialize food
        foods.clear()
        for (i in 0..150) {
            spawnRandomFood()
        }
    }

    private fun spawnRandomFood() {
        val rx = 50f + Random.nextFloat() * (WORLD_SIZE - 100f)
        val ry = 50f + Random.nextFloat() * (WORLD_SIZE - 100f)
        val colors = intArrayOf(0xFFFF477E.toInt(), 0xFFFFD166.toInt(), 0xFF06D6A0.toInt(), 0xFF118AB2.toInt(), 0xFF9900FF.toInt())
        val col = colors[Random.nextInt(colors.size)]
        foods.add(Food(rx, ry, col, 8f + Random.nextFloat() * 4f))
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backRect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        backBtn.rect.set(backRect)
        buttonSet.clear()
        buttonSet.add(backBtn)
    }

    override fun update(dt: Float) {
        if (isGameOver) {
            stopLoop()
            return
        }

        val clampedDt = min(dt, 0.05f)

        // Smooth angle interpolation for player
        val angleDiff = atan2(sin(playerTargetAngle - playerAngle), cos(playerTargetAngle - playerAngle))
        playerAngle += angleDiff * min(1f, clampedDt * 10f)

        // Move player forward
        val speed = 240f
        playerX += cos(playerAngle) * speed * clampedDt
        playerY += sin(playerAngle) * speed * clampedDt

        // Check border collision for player
        if (playerX < 30f || playerX > WORLD_SIZE - 30f || playerY < 30f || playerY > WORLD_SIZE - 30f) {
            triggerGameOver()
            return
        }

        // Update player position history (snake trail)
        for (i in playerLength - 1 downTo 1) {
            playerXHist[i] = playerXHist[i - 1]
            playerYHist[i] = playerYHist[i - 1]
        }
        playerXHist[0] = playerX
        playerYHist[0] = playerY

        // Update AI worms
        for (ai in aiWorms) {
            ai.changeTimer -= clampedDt
            if (ai.changeTimer <= 0f) {
                ai.changeTimer = 1.5f + Random.nextFloat() * 2f
                val toCenterX = WORLD_SIZE / 2f - ai.x
                val toCenterY = WORLD_SIZE / 2f - ai.y
                val centerAngle = atan2(toCenterY, toCenterX)
                if (ai.x < 300f || ai.x > WORLD_SIZE - 300f || ai.y < 300f || ai.y > WORLD_SIZE - 300f) {
                    ai.angle = centerAngle + (Random.nextFloat() - 0.5f) * 0.5f
                } else {
                    ai.angle += (Random.nextFloat() - 0.5f) * 1.2f
                }
            }

            val aiSpeed = 200f
            ai.x += cos(ai.angle) * aiSpeed * clampedDt
            ai.y += sin(ai.angle) * aiSpeed * clampedDt

            if (ai.x < 50f || ai.x > WORLD_SIZE - 50f) ai.angle = PI.toFloat() - ai.angle
            if (ai.y < 50f || ai.y > WORLD_SIZE - 50f) ai.angle = -ai.angle

            for (i in ai.length - 1 downTo 1) {
                ai.xHist[i] = ai.xHist[i - 1]
                ai.yHist[i] = ai.yHist[i - 1]
            }
            ai.xHist[0] = ai.x
            ai.yHist[0] = ai.y

            var aiEaten = 0
            val iter = foods.iterator()
            while (iter.hasNext()) {
                val f = iter.next()
                val dx = f.x - ai.x
                val dy = f.y - ai.y
                if (dx * dx + dy * dy < 35f * 35f) {
                    iter.remove()
                    ai.length = min(MAX_SEGMENTS, ai.length + 1)
                    aiEaten++
                }
            }
            repeat(aiEaten) { spawnRandomFood() }
        }

        // Check player eating food
        var playerEaten = 0
        val foodIter = foods.iterator()
        while (foodIter.hasNext()) {
            val f = foodIter.next()
            val dx = f.x - playerX
            val dy = f.y - playerY
            if (dx * dx + dy * dy < 40f * 40f) {
                foodIter.remove()
                score += 10
                playerLength = min(MAX_SEGMENTS, playerLength + 2)
                playerEaten++
            }
        }
        repeat(playerEaten) { spawnRandomFood() }

        // Check collisions between player and AI bodies
        for (ai in aiWorms) {
            for (i in 2 until ai.length) {
                val dx = ai.xHist[i] - playerX
                val dy = ai.yHist[i] - playerY
                if (dx * dx + dy * dy < 18f * 18f) {
                    triggerGameOver()
                    return
                }
            }
            for (i in 2 until playerLength) {
                val dx = playerXHist[i] - ai.x
                val dy = playerYHist[i] - ai.y
                if (dx * dx + dy * dy < 18f * 18f) {
                    kills++
                    score += 200
                    for (k in 0 until 15) {
                        foods.add(Food(ai.x + (Random.nextFloat() - 0.5f) * 80f, ai.y + (Random.nextFloat() - 0.5f) * 80f, ai.color, 12f))
                    }
                    val randAngle = Random.nextFloat() * 2f * PI.toFloat()
                    ai.x = WORLD_SIZE / 2f + cos(randAngle) * 800f
                    ai.y = WORLD_SIZE / 2f + sin(randAngle) * 800f
                    ai.length = 25
                    break
                }
            }
        }

        invalidate()
    }

    private fun triggerGameOver() {
        isGameOver = true
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("orbitworm_best", bestScore).apply()
        }
        val restartW = Ui.dp(200f)
        val restartH = Ui.dp(56f)
        restartRect.set((width - restartW) / 2f, height / 2f + Ui.dp(60f), (width + restartW) / 2f, height / 2f + Ui.dp(60f) + restartH)
        restartBtn.rect.set(restartRect)
        buttonSet.add(restartBtn)
        invalidate()
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(bgPaint.color)

        canvas.save()
        val camX = width / 2f - playerX
        val camY = height / 2f - playerY
        canvas.translate(camX, camY)

        val gridSize = 100f
        var gx = 0f
        while (gx <= WORLD_SIZE) {
            canvas.drawLine(gx, 0f, gx, WORLD_SIZE, gridPaint)
            gx += gridSize
        }
        var gy = 0f
        while (gy <= WORLD_SIZE) {
            canvas.drawLine(0f, gy, WORLD_SIZE, gy, gridPaint)
            gy += gridSize
        }

        canvas.drawRect(0f, 0f, WORLD_SIZE, WORLD_SIZE, borderPaint)

        for (f in foods) {
            foodPaint.color = f.color
            canvas.drawCircle(f.x, f.y, f.size, foodPaint)
        }

        for (ai in aiWorms) {
            aiBodyPaint.color = ai.color
            aiHeadPaint.color = ai.color
            for (i in ai.length - 1 downTo 1) {
                val r = 12f * (1f - 0.3f * (i.toFloat() / ai.length))
                canvas.drawCircle(ai.xHist[i], ai.yHist[i], r, aiBodyPaint)
            }
            canvas.drawCircle(ai.x, ai.y, 16f, aiHeadPaint)
            canvas.drawCircle(ai.x + cos(ai.angle) * 8f, ai.y + sin(ai.angle) * 8f, 5f, eyePaint)
        }

        for (i in playerLength - 1 downTo 1) {
            val r = 14f * (1f - 0.2f * (i.toFloat() / playerLength))
            canvas.drawCircle(playerXHist[i], playerYHist[i], r, playerBodyPaint)
        }
        canvas.drawCircle(playerX, playerY, 18f, playerHeadPaint)
        val eyeDist = 8f
        val leftEyeX = playerX + cos(playerAngle + 1.2f) * eyeDist
        val leftEyeY = playerY + sin(playerAngle + 1.2f) * eyeDist
        val rightEyeX = playerX + cos(playerAngle - 1.2f) * eyeDist
        val rightEyeY = playerY + sin(playerAngle - 1.2f) * eyeDist
        canvas.drawCircle(leftEyeX, leftEyeY, 5f, eyePaint)
        canvas.drawCircle(rightEyeX, rightEyeY, 5f, eyePaint)
        canvas.drawCircle(leftEyeX + cos(playerAngle) * 2f, leftEyeY + sin(playerAngle) * 2f, 2f, pupilPaint)
        canvas.drawCircle(rightEyeX + cos(playerAngle) * 2f, rightEyeY + sin(playerAngle) * 2f, 2f, pupilPaint)

        canvas.restore()

        hudCardRect.set(Ui.dp(64f), Ui.dp(12f), Ui.dp(280f), Ui.dp(54f))
        Ui.roundRect(canvas, hudCardRect, Ui.dp(8f), Ui.CARD)
        Ui.textLeft(canvas, "Score: $score  Kills: $kills", Ui.dp(74f), Ui.dp(39f), 15f, Ui.TEXT, true)

        backBtn.draw(canvas)

        if (isGameOver) {
            canvas.drawColor(0x990B0F19.toInt())
            val panelW = Ui.dp(300f)
            val panelH = Ui.dp(220f)
            val panelRect = RectF((width - panelW) / 2f, (height - panelH) / 2f - Ui.dp(30f), (width + panelW) / 2f, (height + panelH) / 2f - Ui.dp(30f))
            Ui.roundRect(canvas, panelRect, Ui.dp(16f), Ui.CARD)
            Ui.textCenter(canvas, "CRASHED!", panelRect.centerX(), panelRect.top + Ui.dp(40f), 26f, 0xFFFF477E.toInt(), true)
            Ui.textCenter(canvas, "Score: $score  |  Best: $bestScore", panelRect.centerX(), panelRect.top + Ui.dp(85f), 18f, Ui.TEXT, false)
            Ui.textCenter(canvas, "Rival Worms Eliminated: $kills", panelRect.centerX(), panelRect.top + Ui.dp(115f), 15f, Ui.MUTED, false)

            restartBtn.draw(canvas)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttonSet.onTouch(e, app)) return true

        if (!isGameOver && (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE)) {
            val camX = width / 2f - playerX
            val camY = height / 2f - playerY
            val worldTouchX = e.x - camX
            val worldTouchY = e.y - camY
            playerTargetAngle = atan2(worldTouchY - playerY, worldTouchX - playerX)
            return true
        }
        return false
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
