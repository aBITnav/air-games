// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.racer3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.engine3d.Mesh3D
import com.airgames.engine3d.MeshBuilder
import com.airgames.engine3d.Shader3D
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

/** True OpenGL ES 3D Outrun/Cyberpunk highway traffic racer. */
class TurboDrift3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "racer3d",
            name = "Turbo Drift 3D",
            tagline = "3D neon highway racer",
            color = 0xFFE63946.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> TurboDrift3DGame(app, session) }

        private const val LANES = 4
        private const val LANE_W = 2.4f
        private const val TRAFFIC = 14
        private const val LAMPS = 14
    }

    override val skyR = 0.05f
    override val skyG = 0.04f
    override val skyB = 0.14f
    override val fogDensity = 0.013f

    private var playerCarMesh: Mesh3D? = null
    private var trafficCarMesh: Mesh3D? = null
    private var boxMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("racer3d_best", 0)
    @Volatile private var state = 0 // 0=menu, 1=playing, 2=gameover
    @Volatile private var score = 0f
    @Volatile private var speed = 28f
    @Volatile private var nearMiss = 0f

    private var carX = 0f
    private var targetX = 0f
    private var tilt = 0f
    private var roadZ = 0f
    private var lastTouchX = 0f
    private var dragging = false
    private var lastHud = 0L

    private val trActive = BooleanArray(TRAFFIC)
    private val trX = FloatArray(TRAFFIC)
    private val trZ = FloatArray(TRAFFIC)
    private val trSpeed = FloatArray(TRAFFIC)
    private val trCol = IntArray(TRAFFIC)
    private val trPassed = BooleanArray(TRAFFIC)
    private var spawnTimer = 0f
    private val palette = intArrayOf(0xFF00B4D8.toInt(), 0xFFFFBE0B.toInt(), 0xFF8338EC.toInt(), 0xFF2EB872.toInt(), 0xFFF77F00.toInt())

    override fun onGlInit() {
        playerCarMesh = MeshBuilder().car(1f, 0.2f, 0.34f).build()
        trafficCarMesh = MeshBuilder().car(1f, 1f, 1f).build()
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
    }

    private fun startGame() {
        score = 0f
        speed = 30f * com.airgames.core.Progression.speedMult
        carX = 0f
        targetX = 0f
        nearMiss = 0f
        spawnTimer = 0f
        for (i in 0 until TRAFFIC) trActive[i] = false
        for (k in 0 until 5) spawnCar(-38f - k * 24f)
        state = 1
        com.airgames.audio.SoundEngine.boost()
        app.postInvalidate()
    }

    private fun spawnCar(zPos: Float) {
        val i = trActive.indexOfFirst { !it }
        if (i < 0) return
        val lane = Random.nextInt(LANES)
        trActive[i] = true
        trX[i] = (lane - 1.5f) * LANE_W
        trZ[i] = zPos
        trSpeed[i] = 10f + Random.nextFloat() * 10f
        trCol[i] = palette[Random.nextInt(palette.size)]
        trPassed[i] = false
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val pCar = playerCarMesh ?: return
        val tCar = trafficCarMesh ?: return
        val box = boxMesh ?: return

        if (nearMiss > 0f) nearMiss -= dt

        if (state == 1) {
            val dm = com.airgames.core.Progression.speedMult
            speed = ((30f + score * 0.018f) * dm).coerceAtMost(72f)
            targetFov = 62f + ((speed - 28f) * 0.45f).coerceIn(0f, 18f)
            val dz = speed * dt
            score += dz * 0.45f
            roadZ = (roadZ + dz) % 8f

            val prevX = carX
            carX += (targetX - carX) * (dt * 12f).coerceAtMost(1f)
            tilt = ((carX - prevX) / dt) * -1.4f

            spawnTimer -= dt
            if (spawnTimer <= 0f) {
                spawnCar(-110f)
                spawnTimer = (0.95f - speed * 0.008f).coerceAtLeast(0.32f)
            }

            for (i in 0 until TRAFFIC) {
                if (!trActive[i]) continue
                trZ[i] += (speed - trSpeed[i]) * dt
                if (trZ[i] > 14f) { trActive[i] = false; continue }

                val dx = abs(carX - trX[i])
                val dzAbs = abs(trZ[i])
                if (dx < 1.25f && dzAbs < 2.35f) {
                    state = 2
                    shake(1.2f)
                    particles.burst(carX, 0.8f, 0f, 0xFFFF4D6D.toInt(), 30, 11f, 0.34f)
                    com.airgames.audio.SoundEngine.explode()
                    com.airgames.audio.SoundEngine.lose()
                    com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                    val s = score.toInt()
                    com.airgames.core.Progression.awardGame(s)
                    if (s > bestScore) {
                        bestScore = s
                        prefs.edit().putInt("racer3d_best", bestScore).apply()
                    }
                    app.postInvalidate()
                } else if (!trPassed[i] && trZ[i] > 2.4f && dx < 2.2f) {
                    trPassed[i] = true
                    score += 25f
                    nearMiss = 0.7f
                    particles.burst(carX, 0.6f, 0.8f, 0xFFFFD166.toInt(), 10, 6f, 0.18f)
                    com.airgames.audio.SoundEngine.coin(5)
                    com.airgames.audio.SoundEngine.haptic(app, heavy = false)
                }
            }
        } else {
            roadZ = (roadZ + 14f * dt) % 8f
            tilt = sin(System.currentTimeMillis() * 0.001f) * 3f
        }

        val camX = carX * 0.55f + shakeOffsetX()
        mat.setCamera(camX, 4.3f + shakeOffsetY(), 8.2f, carX * 0.4f, 0.8f, -20f)
        shader.setCameraPos(camX, 4.3f, 8.2f)
        shader.setLight(-0.35f, 0.9f, 0.45f)

        // Glowing synthwave grid asphalt highway
        mat.draw(shader, box, 0f, -0.5f, -55f, LANES * LANE_W + 2.4f, 1f, 150f, tintHex = 0xFF191D32.toInt(), gridMode = 1f)
        // Guardrails
        val railX = LANES * LANE_W * 0.5f + 0.8f
        mat.draw(shader, box, -railX, 0.45f, -55f, 0.4f, 0.75f, 150f, tintHex = 0xFFFF2A5F.toInt(), emissive = 0.6f)
        mat.draw(shader, box, railX, 0.45f, -55f, 0.4f, 0.75f, 150f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.6f)

        // Dashed lane markings & neon overhead arches
        for (s in 0 until 20) {
            val z = 12f - s * 8f + roadZ
            for (d in -1..1) {
                mat.draw(shader, box, d * LANE_W, 0.01f, z, 0.14f, 0.04f, 3.6f, tintHex = 0xFFE9ECEF.toInt(), emissive = 0.35f)
            }
        }
        for (l in 0 until LAMPS) {
            val z = 8f - l * 10f + roadZ
            mat.draw(shader, box, -railX - 0.6f, 2.8f, z, 0.25f, 5.6f, 0.25f, tintHex = 0xFF39426A.toInt())
            mat.draw(shader, box, railX + 0.6f, 2.8f, z, 0.25f, 5.6f, 0.25f, tintHex = 0xFF39426A.toInt())
            mat.draw(shader, box, 0f, 5.6f, z, railX * 2f + 1.6f, 0.18f, 0.22f, tintHex = if (l % 2 == 0) 0xFF00F5D4.toInt() else 0xFFFF5C8A.toInt(), emissive = 0.85f)
        }

        // Traffic cars
        for (i in 0 until TRAFFIC) {
            if (!trActive[i]) continue
            mat.draw(shader, tCar, trX[i], 0f, trZ[i], 1f, 1f, 1f, tintHex = trCol[i])
        }

        // Player car
        mat.draw(shader, pCar, carX, 0f, 0f, 1f, 1f, 1f, rotY = tilt * 1.4f, rotZ = tilt)

        val now = System.currentTimeMillis()
        if (now - lastHud > 55) { lastHud = now; app.postInvalidate() }
    }

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("DRIVE 3D", 0xFFE63946.toInt(), "Drag left/right to steer") { startGame() }
    private val retryBtn = Button("RACE AGAIN", 0xFFE63946.toInt()) { startGame() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.72f, Ui.dp(320f))
        playBtn.rect.set((w - bw) / 2f, h * 0.70f, (w + bw) / 2f, h * 0.70f + Ui.dp(66f))
        retryBtn.rect.set((w - bw) / 2f, h * 0.60f, (w + bw) / 2f, h * 0.60f + Ui.dp(56f))
        cardRect.set((w - minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.30f, (w + minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.69f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        if (state == 1) {
            Ui.textCenter(c, "${score.toInt()}", width / 2f, Ui.dp(38f), Ui.dp(32f))
            Ui.textCenter(c, "${(speed * 3.8f).toInt()} km/h", width / 2f, Ui.dp(68f), Ui.dp(14f), 0xFF00F5D4.toInt())
            if (nearMiss > 0f) Ui.textCenter(c, "NEAR MISS +25!", width / 2f, Ui.dp(106f), Ui.dp(18f), 0xFFFFD166.toInt())
        } else if (state == 0) {
            Ui.textCenter(c, "TURBO DRIFT 3D", width / 2f, height * 0.22f, Ui.dp(34f))
            Ui.textCenter(c, "BEST $bestScore", width / 2f, height * 0.22f + Ui.dp(34f), Ui.dp(15f), 0xFFFFD166.toInt())
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "WRECKED!", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(28f), 0xFFFF4D6D.toInt())
            Ui.textCenter(c, "SCORE: ${score.toInt()}", width / 2f, cardRect.top + Ui.dp(96f), Ui.dp(24f))
            Ui.textCenter(c, "BEST: $bestScore", width / 2f, cardRect.top + Ui.dp(132f), Ui.dp(16f), 0xFFFFD166.toInt())
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (state == 0) touchSet.items.add(playBtn)
        else if (state == 2) touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true

        if (state == 1) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastTouchX = e.x; dragging = true }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    val dx = e.x - lastTouchX
                    lastTouchX = e.x
                    targetX = (targetX + dx * 0.018f).coerceIn(-3.8f, 3.8f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
            }
        }
        return true
    }
}
