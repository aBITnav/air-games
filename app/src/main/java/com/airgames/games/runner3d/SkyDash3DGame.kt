// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.runner3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.engine3d.Mesh3D
import com.airgames.engine3d.MeshBuilder
import com.airgames.engine3d.Shader3D
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.SpringValue
import com.airgames.juice.SurfaceTextures
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

/** True OpenGL ES 3D Subway-Surfers-style endless runner. */
class SkyDash3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "runner3d",
            name = "Sky Dash 3D",
            tagline = "3D city endless runner",
            color = 0xFFFF6B35.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> SkyDash3DGame(app, session) }

        private const val LANE_W = 2.6f
        private const val OBS_COUNT = 16
        private const val COIN_COUNT = 28
        private const val BLDG_COUNT = 26
        private const val TRACK_SEGS = 22
    }

    override val skyR = 0.09f
    override val skyG = 0.06f
    override val skyB = 0.22f
    override val fogDensity = 0.015f

    private var unitBox: Mesh3D? = null
    private var coinMesh: Mesh3D? = null
    private var runnerMesh: Mesh3D? = null
    private var shieldMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("runner3d_best", 0)
    @Volatile private var state = 0 // 0=menu, 1=playing, 2=gameover
    @Volatile private var distance = 0f
    @Volatile private var coins = 0
    @Volatile private var speed = 22f
    @Volatile private var shieldTimer = 0f

    @Volatile private var targetLane = 0 // -1, 0, +1
    private var playerX = 0f
    private var playerY = 0f
    private var playerVy = 0f
    private var slideTimer = 0f
    private var runPhase = 0f
    private var worldZ = 0f

    // Pre-allocated obstacle pool: type 0=barrier(jump), 1=overhead(slide), 2=train(dodge)
    private val obsActive = BooleanArray(OBS_COUNT)
    private val obsLane = IntArray(OBS_COUNT)
    private val obsZ = FloatArray(OBS_COUNT)
    private val obsType = IntArray(OBS_COUNT)
    private val obsColor = IntArray(OBS_COUNT)
    private var nextObsZ = -35f

    // Coins
    private val coinActive = BooleanArray(COIN_COUNT)
    private val coinX = FloatArray(COIN_COUNT)
    private val coinY = FloatArray(COIN_COUNT)
    private val coinZ = FloatArray(COIN_COUNT)
    private var coinSpin = 0f

    // Skyline buildings
    private val bldgX = FloatArray(BLDG_COUNT)
    private val bldgZ = FloatArray(BLDG_COUNT)
    private val bldgH = FloatArray(BLDG_COUNT)
    private val bldgW = FloatArray(BLDG_COUNT)
    private val bldgCol = IntArray(BLDG_COUNT)

    private var downX = 0f
    private var downY = 0f
    private var swiped = false

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("PLAY 3D", 0xFFFF6B35.toInt(), "Swipe lanes · up jump · down roll") { startGame() }
    private val retryBtn = Button("PLAY AGAIN", 0xFFFF6B35.toInt()) { startGame() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()
    private var lastHudTick = 0L

    private val floatingText = FloatingTextPool(24)
    private val runnerScaleSpring = SpringValue(1f, stiffness = 300f, damping = 16f)
    private var wasAirborne = false
    private var nextMilestoneM = 250
    private var runStartMs = 0L

    private val trainColors = intArrayOf(0xFFE63946.toInt(), 0xFF00B4D8.toInt(), 0xFF8338EC.toInt(), 0xFF2EC4B6.toInt())
    private val bldgPalette = intArrayOf(0xFF1A2048.toInt(), 0xFF23265A.toInt(), 0xFF2E1E4E.toInt(), 0xFF183052.toInt())

    init {
        initScenery()
    }

    private fun initScenery() {
        for (i in 0 until BLDG_COUNT) {
            val side = if (i % 2 == 0) -1f else 1f
            bldgX[i] = side * (9.5f + Random.nextFloat() * 8f)
            bldgZ[i] = -i * 6.2f
            bldgH[i] = 10f + Random.nextFloat() * 24f
            bldgW[i] = 3.5f + Random.nextFloat() * 3.5f
            bldgCol[i] = bldgPalette[Random.nextInt(bldgPalette.size)]
        }
    }

    private fun startGame() {
        distance = 0f
        coins = 0
        speed = 23f * Progression.speedMult
        shieldTimer = 0f
        targetLane = 0
        playerX = 0f
        playerY = 0f
        playerVy = 0f
        slideTimer = 0f
        worldZ = 0f
        nextObsZ = -32f
        wasAirborne = false
        nextMilestoneM = 250
        runStartMs = System.currentTimeMillis()
        runnerScaleSpring.snap(1f)
        synchronized(floatingText) { floatingText.clear() }
        for (i in 0 until OBS_COUNT) obsActive[i] = false
        for (i in 0 until COIN_COUNT) coinActive[i] = false
        for (k in 0 until 6) spawnWave()
        state = 1
        SoundEngine.setIntensity(0.45f)
        SoundEngine.boost()
        app.postInvalidate()
    }

    private fun spawnWave() {
        val openLane = Random.nextInt(-1, 2)
        val blockedCount = if (Random.nextFloat() < 0.55f) 2 else 1
        var placed = 0
        for (lane in -1..1) {
            if (lane == openLane) {
                // Line of coins in open lane
                if (Random.nextFloat() < 0.78f) spawnCoinLine(lane, nextObsZ)
                continue
            }
            if (placed >= blockedCount) continue
            val idx = obsActive.indexOfFirst { !it }
            if (idx < 0) break
            obsActive[idx] = true
            obsLane[idx] = lane
            obsZ[idx] = nextObsZ
            val r = Random.nextFloat()
            obsType[idx] = when {
                r < 0.48f -> 2 // train
                r < 0.78f -> 0 // low barrier
                else -> 1      // overhead arch
            }
            obsColor[idx] = trainColors[Random.nextInt(trainColors.size)]
            placed++
        }
        val gapBase = when (Progression.difficulty) {
            0 -> 21f
            2 -> 16f
            3 -> 14.5f
            else -> 18f
        }
        nextObsZ -= (gapBase + Random.nextFloat() * 10f)
    }

    private fun spawnCoinLine(lane: Int, startZ: Float) {
        for (k in 0 until 4) {
            val idx = coinActive.indexOfFirst { !it }
            if (idx < 0) return
            coinActive[idx] = true
            coinX[idx] = lane * LANE_W
            coinY[idx] = 1.1f
            coinZ[idx] = startZ - k * 2.8f
        }
    }

    override fun onGlInit() {
        unitBox = MeshBuilder().box(1f, 1f, 1f).build()
        coinMesh = MeshBuilder().torus(0.42f, 0.14f, 14, 8, 1f, 0.85f, 0.15f).build()
        runnerMesh = MeshBuilder()
            .box(0.7f, 0.85f, 0.42f, 0.25f, 0.65f, 1f, 0f, 0.95f, 0f)     // torso
            .box(0.24f, 0.58f, 0.24f, 0.18f, 0.22f, 0.45f, -0.2f, 0.30f, 0f) // leg L
            .box(0.24f, 0.58f, 0.24f, 0.18f, 0.22f, 0.45f, 0.2f, 0.30f, 0f)  // leg R
            .box(0.20f, 0.52f, 0.20f, 1f, 0.36f, 0.54f, -0.5f, 0.92f, 0f)    // arm L
            .box(0.20f, 0.52f, 0.20f, 1f, 0.36f, 0.54f, 0.5f, 0.92f, 0f)     // arm R
            .build()
        shieldMesh = MeshBuilder().sphere(0.34f, 10, 14, 1f, 0.88f, 0.72f).build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val box = unitBox ?: return
        val cMesh = coinMesh ?: return
        val rMesh = runnerMesh ?: return
        val hMesh = shieldMesh ?: return

        synchronized(floatingText) { floatingText.update(dt) }
        runnerScaleSpring.update(dt)
        coinSpin += dt * 190f
        if (state == 1) {
            val dm = Progression.speedMult
            speed = ((23f + distance * 0.048f) * dm).coerceAtMost(58f)
            targetFov = 62f + ((speed - 22f) * 0.42f).coerceIn(0f, 16f)
            SoundEngine.setIntensity((0.45f + ((speed - 22f) / 36f) * 0.5f).coerceIn(0.4f, 0.98f))
            val dz = speed * dt
            distance += dz
            if (distance >= nextMilestoneM) {
                val m = nextMilestoneM
                nextMilestoneM += 250
                SoundEngine.cheer()
                cameraRig.zoomPunch(-5f)
                if (width > 0 && height > 0) {
                    synchronized(floatingText) {
                        floatingText.spawn(width / 2f, height * 0.28f, "${m}m!", 0xFF28E7C5.toInt(), 1.35f, 0.95f)
                    }
                }
            }
            worldZ = (worldZ + dz) % 6f
            runPhase += dt * speed * 0.48f
            if (shieldTimer > 0f) shieldTimer -= dt
            if (slideTimer > 0f) slideTimer -= dt

            // Smooth lane interpolation
            val desiredX = targetLane * LANE_W
            playerX += (desiredX - playerX) * (dt * 15f).coerceAtMost(1f)

            // Jump physics
            wasAirborne = playerY > 0.05f
            playerVy -= 42f * dt
            playerY += playerVy * dt
            if (playerY <= 0f) {
                playerY = 0f
                playerVy = 0f
                if (wasAirborne) {
                    runnerScaleSpring.value = 0.72f
                    runnerScaleSpring.target = 1f
                    SoundEngine.clink()
                    cameraRig.kick(0f, -0.14f)
                }
            }

            // Move obstacles & collide
            nextObsZ += dz
            if (nextObsZ > -95f) spawnWave()

            for (i in 0 until OBS_COUNT) {
                if (!obsActive[i]) continue
                obsZ[i] += dz
                if (obsZ[i] > 12f) { obsActive[i] = false; continue }

                val ox = obsLane[i] * LANE_W
                val halfZ = if (obsType[i] == 2) 4.2f else 0.7f
                if (abs(obsZ[i]) < halfZ && abs(playerX - ox) < 1.05f) {
                    val hit = when (obsType[i]) {
                        0 -> playerY < 1.25f                  // low barrier
                        1 -> slideTimer <= 0f && playerY < 2.3f // overhead arch
                        else -> playerY < 2.8f                // train
                    }
                    if (hit) {
                        if (shieldTimer > 0f) {
                            shieldTimer = 0f
                            obsActive[i] = false
                            hitStop.trigger(0.06f)
                            shake(0.55f)
                            SoundEngine.perfect(4)
                        } else {
                            endGame()
                        }
                    }
                }
            }

            // Coins
            for (i in 0 until COIN_COUNT) {
                if (!coinActive[i]) continue
                coinZ[i] += dz
                if (coinZ[i] > 10f) { coinActive[i] = false; continue }
                if (abs(coinZ[i]) < 1.1f && abs(playerX - coinX[i]) < 1.15f && abs(playerY + 0.9f - coinY[i]) < 1.4f) {
                    coinActive[i] = false
                    coins++
                    particles.burst(coinX[i], coinY[i], 0f, 0xFFFFD166.toInt(), 8, 5f, 0.18f)
                    SoundEngine.coin(coins % 12)
                    if (coins % 10 == 0) {
                        SoundEngine.perfect(coins / 10)
                        if (width > 0 && height > 0) {
                            synchronized(floatingText) {
                                floatingText.spawn(width / 2f, height * 0.34f, "×$coins COINS!", 0xFFFFD166.toInt(), 1.25f, 0.85f)
                            }
                        }
                    } else if (width > 0 && height > 0) {
                        synchronized(floatingText) {
                            floatingText.spawn(width * (0.5f + targetLane * 0.14f), height * 0.44f, "+15", 0xFFFFD166.toInt(), 0.9f, 0.5f)
                        }
                    }
                    SoundEngine.haptic(app, heavy = false)
                }
            }
        } else if (state == 0) {
            // Attract mode camera orbit/scroll
            worldZ = (worldZ + 12f * dt) % 6f
            runPhase += dt * 7f
        }

        // Move scenery buildings
        val scDz = (if (state == 1) speed else 12f) * dt
        for (i in 0 until BLDG_COUNT) {
            if (state != 2) bldgZ[i] += scDz
            if (bldgZ[i] > 18f) bldgZ[i] -= BLDG_COUNT * 6.2f
        }

        // Camera
        val camX = playerX * 0.45f + shakeOffsetX()
        val camY = 4.6f + playerY * 0.25f + shakeOffsetY()
        val camZ = 8.4f
        mat.setCamera(camX, camY, camZ, playerX * 0.5f, 1.5f + playerY * 0.2f, -18f)
        shader.setCameraPos(camX, camY, camZ)
        shader.setLight(-0.45f, 0.85f, 0.42f)

        val texAsphalt = textureId(SurfaceTextures.TEX_ASPHALT)
        val texNeon = textureId(SurfaceTextures.TEX_NEON_GRID)
        val texMetal = textureId(SurfaceTextures.TEX_METAL)

        // Glowing synthwave grid ground deck
        mat.draw(shader, box, 0f, -0.55f, -52f, 12.2f, 1f, 140f, tintHex = 0xFF171D3C.toInt(), gridMode = 1f, texId = texAsphalt, uvScale = 12f)
        // 3 Neon rail dividers
        for (lane in -1..1) {
            val lx = lane * LANE_W
            for (s in 0 until TRACK_SEGS) {
                val sz = 12f - s * 6f + worldZ
                mat.draw(shader, box, lx, -0.02f, sz, 0.14f, 0.05f, 3.2f, tintHex = 0xFF28E7C5.toInt(), emissive = 0.65f)
            }
        }
        // Track side curbs
        mat.draw(shader, box, -5.0f, 0.2f, -52f, 0.55f, 0.5f, 140f, tintHex = 0xFFFF4D8D.toInt(), emissive = 0.55f)
        mat.draw(shader, box, 5.0f, 0.2f, -52f, 0.55f, 0.5f, 140f, tintHex = 0xFFFF4D8D.toInt(), emissive = 0.55f)

        // Buildings with neon accent roofs
        for (i in 0 until BLDG_COUNT) {
            mat.draw(shader, box, bldgX[i], bldgH[i] * 0.5f - 0.5f, bldgZ[i], bldgW[i], bldgH[i], 4.8f, tintHex = bldgCol[i], texId = texNeon, uvScale = 2f)
            mat.draw(shader, box, bldgX[i], bldgH[i] - 0.3f, bldgZ[i], bldgW[i] + 0.15f, 0.25f, 4.9f, tintHex = if (i % 2 == 0) 0xFF4F8CFF.toInt() else 0xFFFF5C8A.toInt(), emissive = 0.7f)
        }

        // Obstacles
        for (i in 0 until OBS_COUNT) {
            if (!obsActive[i]) continue
            val ox = obsLane[i] * LANE_W
            val oz = obsZ[i]
            when (obsType[i]) {
                0 -> { // Low neon barrier (jump over)
                    mat.draw(shader, box, ox, 0.65f, oz, 2.0f, 1.1f, 0.45f, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.35f, texId = texMetal)
                    mat.draw(shader, box, ox - 0.85f, 0.65f, oz, 0.22f, 1.3f, 0.5f, tintHex = 0xFF22223B.toInt())
                    mat.draw(shader, box, ox + 0.85f, 0.65f, oz, 0.22f, 1.3f, 0.5f, tintHex = 0xFF22223B.toInt())
                }
                1 -> { // High overhead gate (slide under)
                    mat.draw(shader, box, ox, 2.55f, oz, 2.15f, 1.35f, 0.45f, tintHex = 0xFFFF3366.toInt(), emissive = 0.4f, texId = texMetal)
                    mat.draw(shader, box, ox - 1.0f, 1.6f, oz, 0.2f, 3.2f, 0.35f, tintHex = 0xFF555E8A.toInt())
                    mat.draw(shader, box, ox + 1.0f, 1.6f, oz, 0.2f, 3.2f, 0.35f, tintHex = 0xFF555E8A.toInt())
                }
                else -> { // 3D Subway Train car!
                    shadowMesh?.let { mat.drawContactShadow(shader, it, ox, -0.04f, oz, radius = 2.1f, alpha = 0.40f) }
                    mat.draw(shader, box, ox, 1.45f, oz, 2.15f, 2.85f, 8.2f, tintHex = obsColor[i], texId = texMetal, uvScale = 2f)
                    mat.draw(shader, box, ox, 2.05f, oz + 4.12f, 1.75f, 0.72f, 0.08f, tintHex = 0xFFCAF0F8.toInt(), emissive = 0.8f)
                    mat.draw(shader, box, ox - 0.6f, 0.85f, oz + 4.12f, 0.35f, 0.25f, 0.08f, tintHex = 0xFFFFE66D.toInt(), emissive = 0.9f)
                    mat.draw(shader, box, ox + 0.6f, 0.85f, oz + 4.12f, 0.35f, 0.25f, 0.08f, tintHex = 0xFFFFE66D.toInt(), emissive = 0.9f)
                }
            }
        }

        // Spinning 3D gold coins + contact shadows
        for (i in 0 until COIN_COUNT) {
            if (!coinActive[i]) continue
            shadowMesh?.let { mat.drawContactShadow(shader, it, coinX[i], -0.04f, coinZ[i], radius = 0.48f, alpha = 0.32f) }
            mat.draw(shader, cMesh, coinX[i], coinY[i] + sin(coinSpin * 0.04f + i) * 0.14f, coinZ[i], 1f, 1f, 1f, rotY = coinSpin + i * 20f, tintHex = 0xFFFFD166.toInt(), emissive = 0.55f)
        }

        // Player contact shadow & 3D Runner
        shadowMesh?.let {
            val shRad = (1.1f - playerY * 0.12f).coerceIn(0.45f, 1.1f)
            val shAlpha = (0.55f - playerY * 0.08f).coerceIn(0.15f, 0.55f)
            mat.drawContactShadow(shader, it, playerX, -0.04f, 0f, radius = shRad, alpha = shAlpha)
        }
        val squashY = (if (slideTimer > 0f) 0.45f else 1f) * runnerScaleSpring.value
        val bob = if (playerY <= 0.05f && slideTimer <= 0f) abs(sin(runPhase)) * 0.18f else 0f
        val tiltZ = (targetLane * LANE_W - playerX) * -6.5f
        mat.draw(shader, rMesh, playerX, playerY + bob, 0f, 1f / sqrt(runnerScaleSpring.value.coerceAtLeast(0.5f)), squashY, 1f, rotX = if (slideTimer > 0f) -25f else 8f, rotZ = tiltZ)
        mat.draw(shader, hMesh, playerX, playerY + bob + 1.65f * squashY, 0f, 1f, 1f, 1f, tintHex = 0xFFFFD6BA.toInt())

        // Throttle HUD overlay invalidation to ~20 Hz so GL stays silky smooth
        val now = System.currentTimeMillis()
        if (now - lastHudTick > 50) {
            lastHudTick = now
            app.postInvalidate()
        }
    }

    private fun endGame() {
        state = 2
        hitStop.trigger(0.085f)
        cameraRig.zoomPunch(-8f)
        shake(1.1f)
        particles.burst(playerX, playerY + 1f, 0f, 0xFFFF5C8A.toInt(), 28, 10f, 0.3f)
        SoundEngine.explode()
        SoundEngine.lose()
        SoundEngine.haptic(app, heavy = true)
        val score = distance.toInt() + coins * 15
        val durationSec = if (runStartMs > 0L) ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L) else 1L
        val isNewBest = score > bestScore && bestScore > 0
        GameStats.recordResult(INFO.id, score, null, durationSec, Progression.difficulty, category = INFO.category)
        Progression.awardGame(score, bonusCoins = coins)
        if (isNewBest) SoundEngine.cheer()
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("runner3d_best", bestScore).apply()
        }
        app.postInvalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.72f, Ui.dp(320f))
        val bh = Ui.dp(68f)
        playBtn.rect.set((w - bw) / 2f, h * 0.68f, (w + bw) / 2f, h * 0.68f + bh)
        retryBtn.rect.set((w - bw) / 2f, h * 0.58f, (w + bw) / 2f, h * 0.58f + Ui.dp(58f))
        cardRect.set((w - minOf(w * 0.84f, Ui.dp(380f))) / 2f, h * 0.28f, (w + minOf(w * 0.84f, Ui.dp(380f))) / 2f, h * 0.68f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        val score = distance.toInt() + coins * 15
        if (state == 1) {
            Ui.textCenter(c, "${distance.toInt()} m", width / 2f, Ui.dp(34f), Ui.dp(26f))
            Ui.textCenter(c, "🪙 $coins   ·   SCORE $score", width / 2f, Ui.dp(64f), Ui.dp(14f), 0xFFFFD166.toInt())
            synchronized(floatingText) { floatingText.draw(c, Ui.dp(20f)) }
        } else if (state == 0) {
            Ui.textCenter(c, "SKY DASH 3D", width / 2f, height * 0.24f, Ui.dp(38f))
            Ui.textCenter(c, "BEST $bestScore", width / 2f, height * 0.24f + Ui.dp(34f), Ui.dp(15f), 0xFFFFD166.toInt())
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "CRASHED!", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(28f), 0xFFFF5C8A.toInt())
            Ui.textCenter(c, "SCORE: $score", width / 2f, cardRect.top + Ui.dp(92f), Ui.dp(22f))
            Ui.textCenter(c, "Distance ${distance.toInt()}m  ·  Coins $coins", width / 2f, cardRect.top + Ui.dp(124f), Ui.dp(14f), Ui.MUTED, bold = false)
            Ui.textCenter(c, "BEST: $bestScore", width / 2f, cardRect.top + Ui.dp(154f), Ui.dp(16f), 0xFFFFD166.toInt())
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (state == 0) touchSet.items.add(playBtn)
        else if (state == 2) touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true

        if (state != 1) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; swiped = false }
            MotionEvent.ACTION_MOVE -> {
                if (!swiped) {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    val thresh = Ui.dp(28f)
                    if (abs(dx) > thresh || abs(dy) > thresh) {
                        swiped = true
                        if (abs(dx) > abs(dy)) {
                            targetLane = (targetLane + if (dx > 0) 1 else -1).coerceIn(-1, 1)
                            com.airgames.audio.SoundEngine.flip()
                        } else if (dy < 0) {
                            if (playerY <= 0.15f) {
                                playerVy = 16.5f; slideTimer = 0f
                                com.airgames.audio.SoundEngine.jump()
                                com.airgames.audio.SoundEngine.haptic(app, heavy = false)
                            }
                        } else {
                            slideTimer = 0.65f
                            com.airgames.audio.SoundEngine.flip()
                            if (playerY > 0.1f) playerVy = -26f
                        }
                    }
                }
            }
        }
        return true
    }
}
