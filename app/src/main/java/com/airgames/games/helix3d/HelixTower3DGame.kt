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
    private val ringBroken = BooleanArray(RING_COUNT)

    private var towerRotDeg = 0f
    private var ballY = 2.0f
    private var ballVy = 0f
    private var camY = 5.0f
    private var lastX = 0f
    private var lastHud = 0L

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
            val arr = ringData[r]
            for (s in 0 until SEG_COUNT) arr[s] = 1
            // Leave guaranteed gap of 2–3 wedges
            val gapStart = if (r == 0) 4 else Random.nextInt(SEG_COUNT)
            val gapLen = if (r < 4) 3 else 2
            for (g in 0 until gapLen) arr[(gapStart + g) % SEG_COUNT] = 0
            // Add hazard wedges after first ring
            if (r > 0) {
                val hazards = (1 + r / 6).coerceAtMost(3)
                var h = 0
                var tries = 0
                while (h < hazards && tries < 20) {
                    val idx = Random.nextInt(SEG_COUNT)
                    if (arr[idx] == 1) { arr[idx] = 2; h++ }
                    tries++
                }
            }
        }
    }

    private fun safeColFor(r: Int): Int = Color.HSVToColor(floatArrayOf(ringHue[r], 0.65f, 0.95f))

    private fun startGame() {
        buildRings()
        state = 1
        app.postInvalidate()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val pillar = pillarMesh ?: return
        val wedge = wedgeMesh ?: return
        val ball = ballMesh ?: return

        if (state == 0) {
            towerRotDeg += 26f * dt
            ballY = 1.2f + abs(sin(System.currentTimeMillis() * 0.004f)) * 1.4f
        } else if (state == 1) {
            ballVy -= 34f * dt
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
                            score += 1 + streak
                            streak++
                            particles.burst(0f, ringY[r], 2.2f, safeColFor(r), 10, 7f, 0.2f)
                            com.airgames.audio.SoundEngine.coin(streak)
                            com.airgames.audio.SoundEngine.haptic(app, heavy = false)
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
                                ballVy = 11.5f
                                ballY = top
                                shake(0.65f)
                                particles.burst(0f, ringY[r], 2.2f, 0xFFFFD166.toInt(), 20, 10f, 0.28f)
                                com.airgames.audio.SoundEngine.explode()
                                com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                            } else {
                                state = 2
                                shake(0.95f)
                                particles.burst(0f, ballY, 2.35f, 0xFFFF2A5F.toInt(), 26, 9f, 0.28f)
                                com.airgames.audio.SoundEngine.explode()
                                com.airgames.audio.SoundEngine.lose()
                                com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                                com.airgames.core.Progression.awardGame(score)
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
                                ballVy = 11.2f
                                ballY = top
                                shake(0.55f)
                                particles.burst(0f, ringY[r], 2.2f, 0xFFFFD166.toInt(), 18, 9f, 0.24f)
                                com.airgames.audio.SoundEngine.explode()
                                com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                            } else {
                                streak = 0
                                ballY = top
                                ballVy = 11.8f
                                com.airgames.audio.SoundEngine.jump()
                            }
                        }
                    }
                }
            }
        }

        val targetCamY = ballY + 4.4f
        camY += (targetCamY - camY) * (dt * 6f).coerceAtMost(1f)
        mat.setCamera(shakeOffsetX(), camY + shakeOffsetY(), 10.6f, 0f, ballY - 1.4f, 0f)
        shader.setCameraPos(0f, camY, 10.6f)
        shader.setLight(0.45f, 0.85f, 0.65f)

        // Central 3D tower pillar
        mat.draw(shader, pillar, 0f, camY - 30f, 0f, 1f, 1f, 1f, tintHex = 0xFF39426A.toInt())

        // Draw rings
        for (r in 0 until RING_COUNT) {
            if (ringBroken[r]) continue
            if (abs(ringY[r] - ballY) > 26f) continue
            val safeCol = Color.HSVToColor(floatArrayOf(ringHue[r], 0.55f, 0.88f))
            val arr = ringData[r]
            for (s in 0 until SEG_COUNT) {
                if (arr[s] == 0) continue
                val col = if (arr[s] == 2) 0xFFFF2A5F.toInt() else safeCol
                val em = if (arr[s] == 2) 0.55f else 0.05f
                mat.draw(shader, wedge, 0f, ringY[r], 0f, 1f, 1f, 1f, rotY = towerRotDeg + s * 30f, tintHex = col, emissive = em)
            }
        }

        // Bouncing 3D ball (glows gold when smash-charged!)
        val ballCol = if (streak >= 3) 0xFFFFD166.toInt() else 0xFF00F5D4.toInt()
        val sq = if (abs(ballVy) > 9f) 0.85f else 1f
        mat.draw(shader, ball, 0f, ballY, 2.35f, 1f / sq, sq, 1f / sq, tintHex = ballCol, emissive = if (streak >= 3) 0.7f else 0.25f)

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
