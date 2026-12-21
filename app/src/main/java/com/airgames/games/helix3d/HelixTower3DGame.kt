// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.helix3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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

/** True OpenGL ES 3D Helix Jump tower with extruded wedges, glossy bouncing ball & smash combos. */
class HelixTower3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "helix3d",
            name = "Helix Tower 3D",
            tagline = "3D rotating spiral drop",
            color = 0xFFFF006E.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> HelixTower3DGame(app, session) }

        private const val SEG_COUNT = 12
        private const val RING_COUNT = 22
        private const val RING_SPACING = 3.2f
    }

    override val skyR = 0.08f
    override val skyG = 0.05f
    override val skyB = 0.16f
    override val fogDensity = 0.016f

    private var pillarMesh: Mesh3D? = null
    private var wedgeMesh: Mesh3D? = null
    private var ballMesh: Mesh3D? = null
    private var boxMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("helix3d_best", 0)
    @Volatile private var state = 0 // 0=menu, 1=playing, 2=gameover
    @Volatile private var score = 0
    @Volatile private var streak = 0

    // Each ring has 12 angular wedges: 0=gap, 1=safe, 2=hazard
    private val ringData = Array(RING_COUNT) { IntArray(SEG_COUNT) }
    private val ringY = FloatArray(RING_COUNT)
    private val ringHue = FloatArray(RING_COUNT)
    private val ringColor = IntArray(RING_COUNT)
    private val ringBroken = BooleanArray(RING_COUNT)

    private var towerRotDeg = 0f
    private var ballY = 2.0f
    private var ballVy = 0f
    private var camY = 5.0f
    private var lastX = 0f
    private var lastHud = 0L

    private val floatingText = FloatingTextPool(24)
    private val ballPopSpring = SpringValue(1f, stiffness = 310f, damping = 16f)
    private var runStartMs = 0L

    override fun onGlInit() {
        pillarMesh = MeshBuilder().cylinder(1.05f, 120f, 18, 0.85f, 0.88f, 0.96f).build()
        wedgeMesh = MeshBuilder().ringWedge(1.05f, 3.35f, 0.48f, -15f, 30f, 5, 1f, 1f, 1f).build()
        ballMesh = MeshBuilder().sphere(0.46f, 14, 18, 1f, 1f, 1f).build()
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
    }

    init { buildRings() }

    private fun buildRings() {
        score = 0
        streak = 0
        towerRotDeg = 0f
        ballY = 1.6f
        ballVy = 0f
        camY = 5.2f
        for (r in 0 until RING_COUNT) {
            ringY[r] = -r * RING_SPACING
            ringBroken[r] = false
            ringHue[r] = (195f + r * 18f) % 360f
            ringColor[r] = Color.HSVToColor(floatArrayOf(ringHue[r], 0.55f, 0.88f))
            val arr = ringData[r]
            for (s in 0 until SEG_COUNT) arr[s] = 1
            // Leave guaranteed gap of 2–3 wedges
            val gapStart = if (r == 0) 4 else Random.nextInt(SEG_COUNT)
            val gapLen = if (r < 4) 3 else 2
            for (g in 0 until gapLen) arr[(gapStart + g) % SEG_COUNT] = 0
            // Add hazard wedges after first ring, scaled by Progression.difficulty
            if (r > 0) {
                val hazards = (1 + r / 6 + (Progression.difficulty - 1).coerceAtLeast(0)).coerceAtMost(4)
                var h = 0
                var tries = 0
                while (h < hazards && tries < 24) {
                    val idx = Random.nextInt(SEG_COUNT)
                    if (arr[idx] == 1) { arr[idx] = 2; h++ }
                    tries++
                }
            }
        }
    }

    private fun safeColFor(r: Int): Int = ringColor[r]

    private fun spawnPopup(text: String, color: Int, scale: Float = 1f, duration: Float = 0.75f) {
        if (width <= 0 || height <= 0) return
        synchronized(floatingText) {
            floatingText.spawn(width / 2f, height * 0.38f, text, color, scale, duration)
        }
    }

    private fun startGame() {
        buildRings()
        runStartMs = System.currentTimeMillis()
        ballPopSpring.snap(1f)
        synchronized(floatingText) { floatingText.clear() }
        SoundEngine.setIntensity(0.40f)
        state = 1
        app.postInvalidate()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val pillar = pillarMesh ?: return
        val wedge = wedgeMesh ?: return
        val ball = ballMesh ?: return

        synchronized(floatingText) { floatingText.update(dt) }
        ballPopSpring.update(dt)

        val dm = Progression.speedMult
        val bounceVy = 11.8f * sqrt(dm)

        if (state == 0) {
            towerRotDeg += 26f * dt
            ballY = 1.2f + abs(sin(System.currentTimeMillis() * 0.004f)) * 1.4f
        } else if (state == 1) {
            ballVy -= 34f * dm * dt
            val prevY = ballY
            ballY += ballVy * dt

            // Check ring collisions at front angle (90 deg = +Z toward camera)
            for (r in 0 until RING_COUNT) {
                if (ringBroken[r]) continue
                val top = ringY[r] + 0.24f + 0.46f
                if (prevY >= top - 0.3f && ballY <= top) {
                    val relAngle = ((90f - towerRotDeg) % 360f + 360f) % 360f
                    val seg = (((relAngle + 15f) / 30f).toInt()) % SEG_COUNT
                    when (ringData[r][seg]) {
                        0 -> {
                            // Fell through gap!
                            ringBroken[r] = true
                            val pts = 1 + streak
                            score += pts
                            streak++
                            SoundEngine.setIntensity((0.40f + streak * 0.14f).coerceIn(0.35f, 1.0f))
                            particles.burst(0f, ringY[r], 2.2f, safeColFor(r), 10, 7f, 0.2f)
                            SoundEngine.coin(streak)
                            if (streak >= 3) {
                                SoundEngine.perfect(streak)
                                cameraRig.zoomPunch(-3.5f)
                                spawnPopup("SMASH ×$streak!", 0xFFFFD166.toInt(), 1.25f, 0.75f)
                            } else {
                                spawnPopup("+$pts", 0xFF00F5D4.toInt(), 1.0f, 0.6f)
                            }
                            SoundEngine.haptic(app, heavy = false)
                            if (r == RING_COUNT - 1) {
                                val curScore = score
                                buildRings()
                                score = curScore
                            }
                        }
                        2 -> {
                            if (streak >= 3) {
                                ringBroken[r] = true
                                score += 5
                                streak = 0
                                SoundEngine.setIntensity(0.45f)
                                ballVy = bounceVy
                                ballY = top
                                ballPopSpring.value = 1.45f
                                ballPopSpring.target = 1f
                                hitStop.trigger(0.065f)
                                cameraRig.zoomPunch(-7f)
                                shake(0.65f)
                                particles.burst(0f, ringY[r], 2.2f, 0xFFFFD166.toInt(), 20, 10f, 0.28f)
                                SoundEngine.explode()
                                SoundEngine.cheer()
                                SoundEngine.haptic(app, heavy = true)
                                spawnPopup("SMASH +5!", 0xFFFFD166.toInt(), 1.45f, 0.85f)
                            } else {
                                state = 2
                                hitStop.trigger(0.085f)
                                cameraRig.zoomPunch(-8f)
                                shake(0.95f)
                                particles.burst(0f, ballY, 2.35f, 0xFFFF2A5F.toInt(), 26, 9f, 0.28f)
                                SoundEngine.explode()
                                SoundEngine.lose()
                                SoundEngine.haptic(app, heavy = true)
                                val durationSec = if (runStartMs > 0L) ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L) else 1L
                                val isNewBest = score > bestScore && bestScore > 0
                                GameStats.recordResult(INFO.id, score, null, durationSec, Progression.difficulty, category = INFO.category)
                                Progression.awardGame(score)
                                if (isNewBest) SoundEngine.cheer()
                                if (score > bestScore) {
                                    bestScore = score
                                    prefs.edit().putInt("helix3d_best", bestScore).apply()
                                }
                                app.postInvalidate()
                            }
                        }
                        else -> {
                            if (streak >= 3) {
                                ringBroken[r] = true
                                score += 3
                                streak = 0
                                SoundEngine.setIntensity(0.45f)
                                ballVy = bounceVy
                                ballY = top
                                ballPopSpring.value = 1.4f
                                ballPopSpring.target = 1f
                                hitStop.trigger(0.055f)
                                cameraRig.zoomPunch(-6f)
                                shake(0.55f)
                                particles.burst(0f, ringY[r], 2.2f, 0xFFFFD166.toInt(), 18, 9f, 0.24f)
                                SoundEngine.explode()
                                SoundEngine.cheer()
                                SoundEngine.haptic(app, heavy = true)
                                spawnPopup("CRUSH +3!", 0xFFFFD166.toInt(), 1.35f, 0.8f)
                            } else {
                                streak = 0
                                SoundEngine.setIntensity(0.38f)
                                ballY = top
                                ballVy = bounceVy
                                ballPopSpring.value = 0.72f
                                ballPopSpring.target = 1f
                                SoundEngine.jump()
                                SoundEngine.clink()
                            }
                        }
                    }
                }
            }
        }

        val targetCamY = ballY + 4.4f
        camY += (targetCamY - camY) * (dt * 6f).coerceAtMost(1f)
        val camX = shakeOffsetX()
        val camYSh = camY + shakeOffsetY()
        mat.setCamera(camX, camYSh, 10.6f, 0f, ballY - 1.4f, 0f)
        shader.setCameraPos(camX, camYSh, 10.6f)
        shader.setLight(0.45f, 0.85f, 0.65f)

        val texMetal = textureId(SurfaceTextures.TEX_METAL)
        val texMarble = textureId(SurfaceTextures.TEX_MARBLE)
        val texNeon = textureId(SurfaceTextures.TEX_NEON_GRID)

        // Central 3D tower pillar
        mat.draw(shader, pillar, 0f, camY - 30f, 0f, 1f, 1f, 1f, tintHex = 0xFF39426A.toInt(), texId = texMetal, uvScale = 4f)

        // Draw rings
        for (r in 0 until RING_COUNT) {
            if (ringBroken[r]) continue
            if (abs(ringY[r] - ballY) > 26f) continue
            val safeCol = ringColor[r]
            val arr = ringData[r]
            for (s in 0 until SEG_COUNT) {
                if (arr[s] == 0) continue
                val isHaz = arr[s] == 2
                val col = if (isHaz) 0xFFFF2A5F.toInt() else safeCol
                val em = if (isHaz) 0.55f else 0.05f
                val wTex = if (isHaz) texNeon else texMarble
                mat.draw(shader, wedge, 0f, ringY[r], 0f, 1f, 1f, 1f, rotY = towerRotDeg + s * 30f, tintHex = col, emissive = em, texId = wTex)
            }
        }

        // Ball contact shadow on nearest unbroken solid ring below ball
        shadowMesh?.let { sm ->
            val relAngle = ((90f - towerRotDeg) % 360f + 360f) % 360f
            val frontSeg = (((relAngle + 15f) / 30f).toInt()) % SEG_COUNT
            for (r in 0 until RING_COUNT) {
                if (ringBroken[r]) continue
                val ringTop = ringY[r] + 0.24f
                if (ringTop < ballY + 0.05f) {
                    if (ringData[r][frontSeg] != 0) {
                        val hDiff = (ballY - ringTop).coerceAtLeast(0f)
                        val shRad = (0.64f - hDiff * 0.05f).coerceIn(0.24f, 0.64f)
                        val shAlpha = (0.50f - hDiff * 0.06f).coerceIn(0.14f, 0.50f)
                        mat.drawContactShadow(shader, sm, 0f, ringTop, 2.35f, radius = shRad, alpha = shAlpha)
                    }
                    break
                }
            }
        }

        // Bouncing 3D ball (glows gold when smash-charged!)
        val ballCol = if (streak >= 3) 0xFFFFD166.toInt() else 0xFF00F5D4.toInt()
        val sq = (if (abs(ballVy) > 9f) 0.85f else 1f) * ballPopSpring.value
        val invSq = 1f / sqrt(sq.coerceAtLeast(0.45f))
        mat.draw(shader, ball, 0f, ballY, 2.35f, invSq, sq, invSq, tintHex = ballCol, emissive = if (streak >= 3) 0.7f else 0.25f)

        val now = System.currentTimeMillis()
        if (now - lastHud > 60) { lastHud = now; app.postInvalidate() }
    }

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("START 3D", 0xFFFF006E.toInt(), "Drag left/right to spin tower") { startGame() }
    private val retryBtn = Button("PLAY AGAIN", 0xFFFF006E.toInt()) { startGame() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.72f, Ui.dp(320f))
        playBtn.rect.set((w - bw) / 2f, h * 0.72f, (w + bw) / 2f, h * 0.72f + Ui.dp(66f))
        retryBtn.rect.set((w - bw) / 2f, h * 0.60f, (w + bw) / 2f, h * 0.60f + Ui.dp(56f))
        cardRect.set((w - minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.32f, (w + minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.70f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        if (state == 1) {
            Ui.textCenter(c, "$score", width / 2f, Ui.dp(60f), Ui.dp(42f))
            if (streak >= 3) Ui.textCenter(c, "SMASH READY!", width / 2f, Ui.dp(100f), Ui.dp(16f), 0xFFFFD166.toInt())
            synchronized(floatingText) { floatingText.draw(c, Ui.dp(20f)) }
        } else if (state == 0) {
            Ui.textCenter(c, "HELIX TOWER 3D", width / 2f, height * 0.22f, Ui.dp(34f))
            Ui.textCenter(c, "BEST $bestScore", width / 2f, height * 0.22f + Ui.dp(34f), Ui.dp(15f), 0xFFFFD166.toInt())
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "SPLAT!", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(28f), 0xFFFF006E.toInt())
            Ui.textCenter(c, "SCORE: $score", width / 2f, cardRect.top + Ui.dp(96f), Ui.dp(24f))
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
                MotionEvent.ACTION_DOWN -> lastX = e.x
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - lastX
                    lastX = e.x
                    towerRotDeg += dx * 0.55f
                }
            }
        }
        return true
    }
}
