// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.fruitninja

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
import com.airgames.net.Session
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class NeonSliceGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "fruitninja",
            name = "Neon Slice",
            tagline = "Swipe fruits, dodge bombs",
            color = 0xFFFF4D6D.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> NeonSliceGame(app, session) }

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2

        const val TYPE_WATERMELON = 1
        const val TYPE_ORANGE = 2
        const val TYPE_LEMON = 3
        const val TYPE_BERRY = 4
        const val TYPE_KIWI = 5
        const val TYPE_BOMB = 6

        const val POOL_SIZE = 20
        const val PARTICLE_POOL = 60
        const val TRAIL_POINTS = 15
    }

    private var state = STATE_MENU
    private var score = 0
    private var misses = 0
    private var highScore = 0
    private var comboTimer = 0f
    private var comboCount = 0

    // Fruit pool
    private val objType = IntArray(POOL_SIZE)
    private val objX = FloatArray(POOL_SIZE)
    private val objY = FloatArray(POOL_SIZE)
    private val objVx = FloatArray(POOL_SIZE)
    private val objVy = FloatArray(POOL_SIZE)
    private val objRot = FloatArray(POOL_SIZE)
    private val objVrot = FloatArray(POOL_SIZE)
    private val objSliced = BooleanArray(POOL_SIZE)
    private val objActive = BooleanArray(POOL_SIZE)
    private var spawnTimer = 0f

    // Halves pool
    private val halfX1 = FloatArray(POOL_SIZE)
    private val halfY1 = FloatArray(POOL_SIZE)
    private val halfVx1 = FloatArray(POOL_SIZE)
    private val halfVy1 = FloatArray(POOL_SIZE)
    private val halfX2 = FloatArray(POOL_SIZE)
    private val halfY2 = FloatArray(POOL_SIZE)
    private val halfVx2 = FloatArray(POOL_SIZE)
    private val halfVy2 = FloatArray(POOL_SIZE)
    private val halfType = IntArray(POOL_SIZE)
    private val halfRot1 = FloatArray(POOL_SIZE)
    private val halfRot2 = FloatArray(POOL_SIZE)
    private val halfActive = BooleanArray(POOL_SIZE)

    // Juice & Spark particles
    private val partX = FloatArray(PARTICLE_POOL)
    private val partY = FloatArray(PARTICLE_POOL)
    private val partVx = FloatArray(PARTICLE_POOL)
    private val partVy = FloatArray(PARTICLE_POOL)
    private val partColor = IntArray(PARTICLE_POOL)
    private val partLife = FloatArray(PARTICLE_POOL)
    private val partActive = BooleanArray(PARTICLE_POOL)

    // Slash trail points
    private val trailX = FloatArray(TRAIL_POINTS)
    private val trailY = FloatArray(TRAIL_POINTS)
    private val trailT = LongArray(TRAIL_POINTS)
    private var trailHead = 0
    private var isDragging = false

    // UI Buttons
    private val hudButtons = ButtonSet()
    private val menuButtons = ButtonSet()
    private val overButtons = ButtonSet()
    private val btnBack = Button("‹", Ui.CARD) { onHudBack() }
    private val btnPlay = Button("START SLICING", Ui.ACCENT) { startGame() }
    private val btnRetry = Button("PLAY AGAIN", Ui.ACCENT) { startGame() }
    private val btnMenu = Button("MAIN MENU", Ui.CARD2) { state = STATE_MENU; stopLoop(); app.invalidate() }

    // Reusable paints & rects (zero allocations in draw)
    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0D0F18.toInt() }
    private val pFruit = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pSeed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val pFuse = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF8800.toInt(); strokeWidth = 4f; style = Paint.Style.STROKE }
    private val pSlash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF55AA.toInt(); strokeWidth = 10f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rectF = RectF()
    private val menuCardRect = RectF()
    private val overCardRect = RectF()

    // JuiceKit & Stats
    private val floatingTexts = FloatingTextPool(32)
    private val hitStop = HitStop()
    private val scoreSpring = SpringValue(1f, stiffness = 340f, damping = 16f)
    private val comboSpring = SpringValue(1f, stiffness = 360f, damping = 14f)
    private val shakeSpring = SpringValue(0f, stiffness = 420f, damping = 13f)
    private var maxCombo = 0
    private var roundStartMs = System.currentTimeMillis()
    private var resultRecorded = false

    init {
        hudButtons.add(btnBack)
        menuButtons.add(btnPlay)
        overButtons.add(btnRetry)
        overButtons.add(btnMenu)
    }

    private fun onHudBack() {
        if (state == STATE_PLAYING) {
            state = STATE_MENU
            stopLoop()
            app.invalidate()
        } else {
            app.back()
        }
    }

    private fun startGame() {
        state = STATE_PLAYING
        score = 0
        misses = 0
        spawnTimer = 0f
        comboTimer = 0f
        comboCount = 0
        maxCombo = 0
        hitStop.reset()
        floatingTexts.clear()
        scoreSpring.snap(1f)
        comboSpring.snap(1f)
        shakeSpring.snap(0f)
        roundStartMs = System.currentTimeMillis()
        resultRecorded = false
        SoundEngine.setIntensity(0.35f)
        for (i in 0 until POOL_SIZE) {
            objActive[i] = false
            halfActive[i] = false
        }
        for (i in 0 until PARTICLE_POOL) {
            partActive[i] = false
        }
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        highScore = prefs.getInt("fruitninja_highscore", 0)
        startLoop()
        app.invalidate()
    }

    private fun gameOver(fromBomb: Boolean = false) {
        if (state == STATE_GAMEOVER) return
        state = STATE_GAMEOVER
        isDragging = false
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        if (score > highScore) {
            highScore = score
            prefs.edit().putInt("fruitninja_highscore", highScore).apply()
        }
        if (!resultRecorded) {
            resultRecorded = true
            val won = score >= 15
            val durationSec = ((System.currentTimeMillis() - roundStartMs) / 1000L).coerceAtLeast(1L)
            GameStats.recordResult(
                gameId = INFO.id,
                score = score,
                won = won,
                durationSec = durationSec,
                difficulty = Progression.difficulty,
                category = INFO.category
            )
            Progression.awardGame(score * 5, bonusCoins = maxCombo)
            Progression.recordCombo(maxCombo)
        }
        if (fromBomb) {
            hitStop.trigger(0.11f)
            shakeSpring.impulse(Ui.dp(300f))
            SoundEngine.explode()
        } else {
            hitStop.trigger(0.08f)
            SoundEngine.hit()
        }
        SoundEngine.lose()
        SoundEngine.haptic(app, heavy = true)
        app.invalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        btnBack.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        val isLandscapeShort = h < Ui.dp(500f)
        val cardW = minOf(Ui.dp(340f), w - Ui.dp(32f))
        val cx = (w - cardW) / 2f
        val bh = Ui.dp(if (isLandscapeShort) 42f else 50f)

        // Menu card & Play button
        val menuH = minOf(Ui.dp(if (isLandscapeShort) 230f else 280f), h - Ui.dp(32f))
        val menuTop = (h - menuH) / 2f
        menuCardRect.set(cx, menuTop, cx + cardW, menuTop + menuH)
        val playW = minOf(Ui.dp(220f), cardW - Ui.dp(32f))
        btnPlay.rect.set((w - playW) / 2f, menuCardRect.bottom - bh - Ui.dp(16f), (w + playW) / 2f, menuCardRect.bottom - Ui.dp(16f))

        // Game Over card & Retry/Menu buttons
        if (isLandscapeShort) {
            val overH = minOf(Ui.dp(230f), h - Ui.dp(28f))
            val overTop = (h - overH) / 2f
            overCardRect.set(cx, overTop, cx + cardW, overTop + overH)
            val gap = Ui.dp(12f)
            val halfW = (cardW - Ui.dp(32f) - gap) / 2f
            val btnY = overCardRect.bottom - bh - Ui.dp(16f)
            btnRetry.rect.set(cx + Ui.dp(16f), btnY, cx + Ui.dp(16f) + halfW, btnY + bh)
            btnMenu.rect.set(cx + Ui.dp(16f) + halfW + gap, btnY, overCardRect.right - Ui.dp(16f), btnY + bh)
        } else {
            val overH = minOf(Ui.dp(330f), h - Ui.dp(32f))
            val overTop = (h - overH) / 2f
            overCardRect.set(cx, overTop, cx + cardW, overTop + overH)
            val bw = minOf(Ui.dp(220f), cardW - Ui.dp(32f))
            val bx = (w - bw) / 2f
            val menuBtnBottom = overCardRect.bottom - Ui.dp(16f)
            btnMenu.rect.set(bx, menuBtnBottom - bh, bx + bw, menuBtnBottom)
            val retryBottom = btnMenu.rect.top - Ui.dp(10f)
            btnRetry.rect.set(bx, retryBottom - bh, bx + bw, retryBottom)
        }
    }

    override fun update(dt: Float) {
        floatingTexts.update(dt)
        scoreSpring.update(dt)
        comboSpring.update(dt)
        shakeSpring.update(dt)

        if (state == STATE_MENU) return

        if (hitStop.update(dt)) {
            app.invalidate()
            return
        }

        for (i in 0 until POOL_SIZE) {
            if (!halfActive[i]) continue
            halfX1[i] += halfVx1[i] * dt
            halfY1[i] += halfVy1[i] * dt
            halfVy1[i] += 900f * dt
            halfRot1[i] += 5f * dt

            halfX2[i] += halfVx2[i] * dt
            halfY2[i] += halfVy2[i] * dt
            halfVy2[i] += 900f * dt
            halfRot2[i] -= 5f * dt

            if (halfY1[i] > height + Ui.dp(80f) && halfY2[i] > height + Ui.dp(80f)) {
                halfActive[i] = false
            }
        }

        for (i in 0 until PARTICLE_POOL) {
            if (!partActive[i]) continue
            partX[i] += partVx[i] * dt
            partY[i] += partVy[i] * dt
            partVy[i] += 600f * dt
            partLife[i] -= dt
            if (partLife[i] <= 0f) {
                partActive[i] = false
            }
        }

        if (state != STATE_PLAYING) {
            app.invalidate()
            return
        }

        if (comboTimer > 0f) {
            comboTimer -= dt
            if (comboTimer <= 0f) {
                comboCount = 0
            }
        }

        spawnTimer -= dt
        if (spawnTimer <= 0f) {
            spawnTimer = (Random.nextFloat() * 0.55f + 0.35f) / Progression.speedMult
            spawnObject()
            if (Progression.difficulty >= 2 && Random.nextFloat() < 0.35f) {
                spawnObject()
            }
        }

        for (i in 0 until POOL_SIZE) {
            if (!objActive[i]) continue
            objX[i] += objVx[i] * dt
            objY[i] += objVy[i] * dt
            objVy[i] += 800f * dt
            objRot[i] += objVrot[i] * dt

            if (objY[i] > height + Ui.dp(60f)) {
                objActive[i] = false
                if (objType[i] != TYPE_BOMB && !objSliced[i]) {
                    misses++
                    SoundEngine.hit()
                    SoundEngine.haptic(app, heavy = true)
                    shakeSpring.impulse(Ui.dp(140f))
                    SoundEngine.setIntensity((0.35f + comboCount * 0.1f + misses * 0.18f).coerceIn(0.3f, 1f))
                    floatingTexts.spawn(
                        objX[i].coerceIn(Ui.dp(40f), max(Ui.dp(40f), width - Ui.dp(40f))),
                        height - Ui.dp(42f),
                        "MISS!",
                        0xFFFF5555.toInt(),
                        1.15f,
                        0.85f
                    )
                    if (misses >= 3) {
                        gameOver(fromBomb = false)
                        return
                    }
                }
            }
        }

        if (isDragging) {
            checkSlices()
        }

        app.invalidate()
    }

    private fun spawnObject() {
        val idx = findInactiveObject() ?: return
        objActive[idx] = true
        objSliced[idx] = false

        val bombChance = when (Progression.difficulty) {
            0 -> 0.10f
            2 -> 0.24f
            3 -> 0.30f
            else -> 0.18f
        }
        val isBomb = Random.nextFloat() < bombChance
        objType[idx] = if (isBomb) TYPE_BOMB else Random.nextInt(1, 6)

        val side = Random.nextBoolean()
        objX[idx] = if (side) Random.nextFloat() * (width * 0.3f) + width * 0.1f else Random.nextFloat() * (width * 0.3f) + width * 0.6f
        objY[idx] = height + Ui.dp(30f)

        val targetX = width * 0.5f + (Random.nextFloat() - 0.5f) * width * 0.4f
        val targetY = height * Random.nextFloat() * 0.3f + height * 0.2f

        val speedFactor = 0.85f + 0.15f * Progression.speedMult
        val timeToApex = (Random.nextFloat() * 0.4f + 0.9f) / speedFactor
        objVx[idx] = (targetX - objX[idx]) / timeToApex
        objVy[idx] = (targetY - objY[idx] - 0.5f * 800f * timeToApex * timeToApex) / timeToApex
        objRot[idx] = Random.nextFloat() * 360f
        objVrot[idx] = (Random.nextFloat() - 0.5f) * 6f
    }

    private fun findInactiveObject(): Int? {
        for (i in 0 until POOL_SIZE) {
            if (!objActive[i]) return i
        }
        return null
    }

    private fun checkSlices() {
        val prevIdx = (trailHead - 1 + TRAIL_POINTS) % TRAIL_POINTS
        if (trailT[trailHead] == 0L || trailT[prevIdx] == 0L) return
        val x1 = trailX[trailHead]
        val y1 = trailY[trailHead]
        val x2 = trailX[prevIdx]
        val y2 = trailY[prevIdx]

        for (i in 0 until POOL_SIZE) {
            if (!objActive[i] || objSliced[i]) continue
            val fx = objX[i]
            val fy = objY[i]
            val radius = Ui.dp(32f)

            val dist = pointToSegmentDist(fx, fy, x1, y1, x2, y2)
            if (dist < radius) {
                if (objType[i] == TYPE_BOMB) {
                    objActive[i] = false
                    for (p in 0..14) {
                        spawnParticle(fx, fy, if (p % 2 == 0) 0xFFFF4D6D.toInt() else 0xFFFF9F1C.toInt())
                    }
                    floatingTexts.spawn(fx, fy, "BOOM!", 0xFFFF4D6D.toInt(), 1.55f, 1.1f)
                    gameOver(fromBomb = true)
                    return
                } else {
                    sliceObject(i, atan2(y2 - y1, x2 - x1))
                }
            }
        }
    }

    private fun pointToSegmentDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        if (dx == 0f && dy == 0f) return hypot(px - x1, py - y1)
        var t = ((px - x1) * dx + (py - y1) * dy) / (dx * dx + dy * dy)
        t = max(0f, min(1f, t))
        val nx = x1 + t * dx
        val ny = y1 + t * dy
        return hypot(px - nx, py - ny)
    }

    private fun sliceObject(idx: Int, angle: Float) {
        objActive[idx] = false
        objSliced[idx] = true

        val hIdx = findInactiveHalf()
        if (hIdx != null) {
            halfActive[hIdx] = true
            halfType[hIdx] = objType[idx]
            halfX1[hIdx] = objX[idx]
            halfY1[hIdx] = objY[idx]
            halfX2[hIdx] = objX[idx]
            halfY2[hIdx] = objY[idx]
            val perp = angle + Math.PI.toFloat() / 2f
            val speed = 150f
            halfVx1[hIdx] = objVx[idx] + cos(perp) * speed
            halfVy1[hIdx] = objVy[idx] + sin(perp) * speed
            halfVx2[hIdx] = objVx[idx] - cos(perp) * speed
            halfVy2[hIdx] = objVy[idx] - sin(perp) * speed
            halfRot1[hIdx] = objRot[idx]
            halfRot2[hIdx] = objRot[idx]
        }

        val color = getFruitColor(objType[idx])
        for (p in 0..6) {
            spawnParticle(objX[idx], objY[idx], color)
        }

        score++
        comboCount++
        if (comboCount > maxCombo) maxCombo = comboCount
        comboTimer = 0.8f

        scoreSpring.value = 1.28f
        if (comboCount >= 2) comboSpring.value = 1.32f
        if (comboCount >= 3) {
            hitStop.trigger(0.045f)
            shakeSpring.impulse(Ui.dp(100f))
        }

        SoundEngine.cardSnap()
        if (comboCount >= 2) SoundEngine.perfect(comboCount) else SoundEngine.coin(0)
        if (comboCount >= 4) SoundEngine.cheer()
        SoundEngine.haptic(app, heavy = comboCount >= 3)
        SoundEngine.setIntensity((0.35f + comboCount * 0.1f + misses * 0.18f).coerceIn(0.3f, 1f))

        val popupText = if (comboCount >= 2) "+1  ${comboCount}x!" else "+1"
        floatingTexts.spawn(
            objX[idx],
            objY[idx],
            popupText,
            color,
            if (comboCount >= 2) 1.2f else 0.95f,
            0.75f
        )
    }

    private fun findInactiveHalf(): Int? {
        for (i in 0 until POOL_SIZE) {
            if (!halfActive[i]) return i
        }
        return 0
    }

    private fun spawnParticle(x: Float, y: Float, color: Int) {
        for (i in 0 until PARTICLE_POOL) {
            if (!partActive[i]) {
                partActive[i] = true
                partX[i] = x
                partY[i] = y
                val ang = Random.nextFloat() * Math.PI.toFloat() * 2f
                val spd = Random.nextFloat() * 200f + 50f
                partVx[i] = cos(ang) * spd
                partVy[i] = sin(ang) * spd
                partColor[i] = color
                partLife[i] = Random.nextFloat() * 0.4f + 0.3f
                return
            }
        }
    }

    private fun getFruitColor(type: Int): Int {
        return when (type) {
            TYPE_WATERMELON -> 0xFFFF3355.toInt()
            TYPE_ORANGE -> 0xFFFF8800.toInt()
            TYPE_LEMON -> 0xFFFFEE00.toInt()
            TYPE_BERRY -> 0xFF9933FF.toInt()
            TYPE_KIWI -> 0xFF88CC44.toInt()
            else -> 0xFFFF5555.toInt()
        }
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), pBg)

        c.save()
        c.translate(shakeSpring.value * 0.12f, -shakeSpring.value * 0.08f)

        for (i in 0 until POOL_SIZE) {
            if (objActive[i]) {
                drawFruit(c, objType[i], objX[i], objY[i], objRot[i], 1f)
            }
        }

        for (i in 0 until POOL_SIZE) {
            if (halfActive[i]) {
                drawFruitHalf(c, halfType[i], halfX1[i], halfY1[i], halfRot1[i], true)
                drawFruitHalf(c, halfType[i], halfX2[i], halfY2[i], halfRot2[i], false)
            }
        }

        for (i in 0 until PARTICLE_POOL) {
            if (partActive[i]) {
                pFruit.color = partColor[i]
                c.drawCircle(partX[i], partY[i], Ui.dp(4f), pFruit)
            }
        }

        if (isDragging) {
            for (i in 0 until TRAIL_POINTS - 1) {
                val idx1 = (trailHead - i + TRAIL_POINTS) % TRAIL_POINTS
                val idx2 = (trailHead - i - 1 + TRAIL_POINTS) % TRAIL_POINTS
                if (trailT[idx1] == 0L || trailT[idx2] == 0L) continue
                val age = (System.currentTimeMillis() - trailT[idx1]).toFloat() / 200f
                if (age > 1f) continue
                pSlash.alpha = ((1f - age) * 255).toInt().coerceIn(0, 255)
                c.drawLine(trailX[idx1], trailY[idx1], trailX[idx2], trailY[idx2], pSlash)
            }
        }

        c.restore()

        if (state == STATE_PLAYING) {
            val sScale = scoreSpring.value.coerceIn(0.9f, 1.35f)
            c.save()
            c.scale(sScale, sScale, Ui.dp(60f), Ui.dp(40f))
            Ui.textLeft(c, "SCORE: $score", Ui.dp(16f), Ui.dp(40f), Ui.dp(20f), Ui.TEXT, true)
            c.restore()
            Ui.textLeft(c, "MISSES: $misses/3 · ${Progression.diffName}", Ui.dp(16f), Ui.dp(70f), Ui.dp(16f), 0xFFFF5555.toInt(), true)

            if (comboCount >= 2 && comboTimer > 0f) {
                val cScale = comboSpring.value.coerceIn(0.9f, 1.4f)
                c.save()
                c.scale(cScale, cScale, width / 2f, height * 0.2f)
                Ui.textCenter(c, "$comboCount x COMBO!", width / 2f, height * 0.2f, Ui.dp(26f), 0xFFFFEE00.toInt(), true)
                c.restore()
            }
        }

        floatingTexts.draw(c, Ui.dp(20f))

        if (state == STATE_MENU) {
            Ui.roundRect(c, menuCardRect, Ui.dp(16f), Ui.CARD)
            val mH = menuCardRect.height()
            Ui.textCenter(c, INFO.name, menuCardRect.centerX(), menuCardRect.top + mH * 0.20f, Ui.dp(30f), Ui.ACCENT, true)
            Ui.textCenter(c, INFO.tagline, menuCardRect.centerX(), menuCardRect.top + mH * 0.37f, Ui.dp(15f), Ui.MUTED, false)
            Ui.textCenter(c, "HIGH SCORE: $highScore · ${Progression.diffName}", menuCardRect.centerX(), menuCardRect.top + mH * 0.53f, Ui.dp(16f), Ui.TEXT, true)
            menuButtons.draw(c)
        } else if (state == STATE_GAMEOVER) {
            Ui.roundRect(c, overCardRect, Ui.dp(16f), Ui.CARD)
            val oH = overCardRect.height()
            Ui.textCenter(c, "GAME OVER", overCardRect.centerX(), overCardRect.top + oH * 0.16f, Ui.dp(28f), 0xFFFF4D6D.toInt(), true)
            Ui.textCenter(c, "Score: $score", overCardRect.centerX(), overCardRect.top + oH * 0.32f, Ui.dp(20f), Ui.TEXT, true)
            Ui.textCenter(c, "Best: $highScore", overCardRect.centerX(), overCardRect.top + oH * 0.45f, Ui.dp(16f), Ui.MUTED, false)
            overButtons.draw(c)
        }

        hudButtons.draw(c)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }

    private fun drawFruit(c: Canvas, type: Int, x: Float, y: Float, rot: Float, scale: Float) {
        c.save()
        c.translate(x, y)
        c.rotate(rot)
        val r = Ui.dp(32f) * scale

        if (type == TYPE_BOMB) {
            pFruit.color = 0xFF1A1A1A.toInt()
            c.drawCircle(0f, 0f, r, pFruit)
            pFruit.color = 0xFFFF3333.toInt()
            for (i in 0..7) {
                c.drawRect(-Ui.dp(3f), -r - Ui.dp(6f), Ui.dp(3f), -r, pFruit)
                c.rotate(45f)
            }
            c.drawRect(-Ui.dp(2f), -r - Ui.dp(10f), Ui.dp(2f), -r - Ui.dp(4f), pFuse)
        } else {
            pFruit.color = getFruitColor(type)
            c.drawCircle(0f, 0f, r, pFruit)

            if (type == TYPE_WATERMELON) {
                pFruit.color = 0xFF226622.toInt()
                c.drawCircle(0f, 0f, r * 0.85f, pFruit)
                pFruit.color = 0xFFFF2244.toInt()
                c.drawCircle(0f, 0f, r * 0.7f, pFruit)
                c.drawCircle(0f, 0f, Ui.dp(4f), pSeed)
            } else if (type == TYPE_ORANGE || type == TYPE_LEMON) {
                pFruit.color = 0xFFFFFFFF.toInt()
                pFruit.alpha = 80
                c.drawCircle(0f, 0f, r * 0.6f, pFruit)
                pFruit.alpha = 255
            } else if (type == TYPE_KIWI) {
                pFruit.color = 0xFF553311.toInt()
                c.drawCircle(0f, 0f, r, pFruit)
                pFruit.color = 0xFFCCDD88.toInt()
                c.drawCircle(0f, 0f, r * 0.8f, pFruit)
            }
        }
        c.restore()
    }

    private fun drawFruitHalf(c: Canvas, type: Int, x: Float, y: Float, rot: Float, leftSide: Boolean) {
        c.save()
        c.translate(x, y)
        c.rotate(rot)
        val r = Ui.dp(32f)

        pFruit.color = getFruitColor(type)
        rectF.set(-r, -r, r, r)
        c.drawArc(rectF, if (leftSide) 90f else 270f, 180f, true, pFruit)

        c.restore()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y

        if (hudButtons.onTouch(e, app)) return true

        if (state == STATE_MENU) {
            return menuButtons.onTouch(e, app)
        }
        if (state == STATE_GAMEOVER) {
            return overButtons.onTouch(e, app)
        }

        if (state == STATE_PLAYING) {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    trailHead = 0
                    for (i in 0 until TRAIL_POINTS) {
                        trailX[i] = x
                        trailY[i] = y
                        trailT[i] = System.currentTimeMillis()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        trailHead = (trailHead + 1) % TRAIL_POINTS
                        trailX[trailHead] = x
                        trailY[trailHead] = y
                        trailT[trailHead] = System.currentTimeMillis()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    for (i in 0 until TRAIL_POINTS) {
                        trailT[i] = 0L
                    }
                }
            }
            return true
        }
        return false
    }

    override fun onBack(): Boolean {
        if (state == STATE_PLAYING) {
            state = STATE_MENU
            stopLoop()
            app.invalidate()
            return true
        }
        return false
    }
}
