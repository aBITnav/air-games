// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.flight3d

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

/** True OpenGL ES 3D signature Air Games jet flight game — fly through glowing canyon rings! */
class AirCanyon3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "flight3d",
            name = "Air Canyon 3D",
            tagline = "Fly a 3D jet through rings",
            color = 0xFF4F8CFF.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> AirCanyon3DGame(app, session) }

        private const val RINGS = 10
        private const val PILLARS = 18
    }

    override val skyR = 0.06f
    override val skyG = 0.12f
    override val skyB = 0.28f
    override val fogDensity = 0.011f

    private var jetMesh: Mesh3D? = null
    private var ringMesh: Mesh3D? = null
    private var boxMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("flight3d_best", 0)
    @Volatile private var state = 0 // 0=menu, 1=playing, 2=gameover
    @Volatile private var score = 0
    @Volatile private var speed = 26f

    private var jx = 0f
    private var jy = 0f
    private var tx = 0f
    private var ty = 0f
    private var roll = 0f
    private var pitch = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastHud = 0L

    private val ringX = FloatArray(RINGS)
    private val ringY = FloatArray(RINGS)
    private val ringZ = FloatArray(RINGS)
    private val ringHit = BooleanArray(RINGS)

    private val pilX = FloatArray(PILLARS)
    private val pilZ = FloatArray(PILLARS)
    private val pilH = FloatArray(PILLARS)

    override fun onGlInit() {
        jetMesh = MeshBuilder().jet(0.85f).build()
        ringMesh = MeshBuilder().torus(2.65f, 0.24f, 24, 10, 1f, 1f, 1f).build()
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
    }

    init { resetWorld() }

    private fun resetWorld() {
        score = 0; speed = 26f
        jx = 0f; jy = 0f; tx = 0f; ty = 0f; roll = 0f; pitch = 0f
        for (i in 0 until RINGS) {
            ringX[i] = (Random.nextFloat() - 0.5f) * 9f
            ringY[i] = (Random.nextFloat() - 0.5f) * 4.5f
            ringZ[i] = -28f - i * 22f
            ringHit[i] = false
        }
        for (i in 0 until PILLARS) {
            val side = if (i % 2 == 0) -1f else 1f
            pilX[i] = side * (9f + Random.nextFloat() * 14f)
            pilZ[i] = -i * 11f
            pilH[i] = 12f + Random.nextFloat() * 22f
        }
    }

    private fun startGame() { resetWorld(); state = 1; app.postInvalidate() }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val jet = jetMesh ?: return
        val ring = ringMesh ?: return
        val box = boxMesh ?: return

        val dz = (if (state == 1) speed else 14f) * dt
        if (state == 1) {
            speed = ((26f + score * 0.45f) * com.airgames.core.Progression.speedMult).coerceAtMost(64f)
            targetFov = 62f + ((speed - 25f) * 0.42f).coerceIn(0f, 16f)
            val ox = jx; val oy = jy
            jx += (tx - jx) * (dt * 7f).coerceAtMost(1f)
            jy += (ty - jy) * (dt * 7f).coerceAtMost(1f)
            roll = ((jx - ox) / dt) * -4.2f
            pitch = ((jy - oy) / dt) * 2.8f

            for (i in 0 until RINGS) {
                ringZ[i] += dz
                if (!ringHit[i] && abs(ringZ[i]) < 1.3f) {
                    val dist = hypot(jx - ringX[i], jy - ringY[i])
                    if (dist < 2.9f) {
                        ringHit[i] = true
                        score++
                        particles.burst(ringX[i], ringY[i], 0f, 0xFF2EB872.toInt(), 16, 8f, 0.24f)
                        com.airgames.audio.SoundEngine.coin(score % 12)
                        com.airgames.audio.SoundEngine.haptic(app, heavy = false)
                        shake(0.2f)
                    }
                }
                if (ringZ[i] > 10f) {
                    if (!ringHit[i]) {
                        // Missed a ring!
                        state = 2
                        shake(0.9f)
                        com.airgames.audio.SoundEngine.lose()
                        com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                        com.airgames.core.Progression.awardGame(score * 15)
                        if (score > bestScore) { bestScore = score; prefs.edit().putInt("flight3d_best", bestScore).apply() }
                        app.postInvalidate()
                    }
                    ringZ[i] -= RINGS * 22f
                    ringX[i] = (Random.nextFloat() - 0.5f) * 10f
                    ringY[i] = (Random.nextFloat() - 0.5f) * 5f
                    ringHit[i] = false
                }
            }
        } else {
            jx = sin(System.currentTimeMillis() * 0.0012f) * 1.6f
            jy = cos(System.currentTimeMillis() * 0.0017f) * 0.8f
            roll = cos(System.currentTimeMillis() * 0.0012f) * -14f
            for (i in 0 until RINGS) {
                ringZ[i] += dz
                if (ringZ[i] > 10f) ringZ[i] -= RINGS * 22f
            }
        }

        for (i in 0 until PILLARS) {
            pilZ[i] += dz
            if (pilZ[i] > 16f) pilZ[i] -= PILLARS * 11f
        }

        mat.setCamera(jx * 0.55f + shakeOffsetX(), jy * 0.55f + 2.2f + shakeOffsetY(), 7.2f, jx * 0.35f, jy * 0.35f, -24f)
        shader.setCameraPos(jx * 0.55f, jy * 0.55f + 2.2f, 7.2f)
        shader.setLight(0.3f, 0.9f, 0.45f)

        // Glowing synthwave grid ocean / canyon floor deck
        mat.draw(shader, box, 0f, -8.5f, -70f, 80f, 1f, 200f, tintHex = 0xFF0E224A.toInt(), gridMode = 1f)

        // Canyon rock pillars
        for (i in 0 until PILLARS) {
            mat.draw(shader, box, pilX[i], -8f + pilH[i] * 0.5f, pilZ[i], 5f, pilH[i], 5f, tintHex = 0xFF283A66.toInt())
        }

        // Glowing rings
        for (i in 0 until RINGS) {
            val col = if (ringHit[i]) 0xFF2EB872.toInt() else 0xFFFFD166.toInt()
            mat.draw(shader, ring, ringX[i], ringY[i], ringZ[i], 1f, 1f, 1f, rotZ = (System.currentTimeMillis() * 0.04f + i * 25f), tintHex = col, emissive = 0.72f)
        }

        // Player 3D jet
        mat.draw(shader, jet, jx, jy, 0f, 1f, 1f, 1f, rotX = pitch.coerceIn(-25f, 25f), rotZ = roll.coerceIn(-38f, 38f))

        val now = System.currentTimeMillis()
        if (now - lastHud > 60) { lastHud = now; app.postInvalidate() }
    }

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("LAUNCH 3D", 0xFF4F8CFF.toInt(), "Drag anywhere to fly through rings") { startGame() }
    private val retryBtn = Button("FLY AGAIN", 0xFF4F8CFF.toInt()) { startGame() }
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
            Ui.textCenter(c, "$score", width / 2f, Ui.dp(46f), Ui.dp(40f), 0xFFFFD166.toInt())
            Ui.textCenter(c, "RINGS CLEARED", width / 2f, Ui.dp(76f), Ui.dp(12f), Ui.MUTED)
        } else if (state == 0) {
            Ui.textCenter(c, "AIR CANYON 3D", width / 2f, height * 0.22f, Ui.dp(34f))
            Ui.textCenter(c, "BEST $bestScore", width / 2f, height * 0.22f + Ui.dp(34f), Ui.dp(15f), 0xFFFFD166.toInt())
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "RING MISSED!", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(26f), 0xFFFF5C8A.toInt())
            Ui.textCenter(c, "RINGS: $score", width / 2f, cardRect.top + Ui.dp(96f), Ui.dp(26f))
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
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - lastX
                    val dy = e.y - lastY
                    lastX = e.x; lastY = e.y
                    tx = (tx + dx * 0.022f).coerceIn(-6.2f, 6.2f)
                    ty = (ty - dy * 0.018f).coerceIn(-3.6f, 3.8f)
                }
            }
        }
        return true
    }
}
