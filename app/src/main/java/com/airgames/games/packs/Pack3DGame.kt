// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.packs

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
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

/** True OpenGL ES 3D parameterized slalom/ring engine powering all 1,000 3D pack variants. */
class Pack3DGame(app: AppView, session: Session, private val spec: PackSpec) : Game3D(app, session) {
    private val rng = Random(spec.seed)
    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var best = prefs.getInt("pk3d_${spec.id}", 0)

    override val skyR = ((spec.color shr 16) and 0xFF) / 255f * 0.16f
    override val skyG = ((spec.color shr 8) and 0xFF) / 255f * 0.16f
    override val skyB = (spec.color and 0xFF) / 255f * 0.25f + 0.08f
    override val fogDensity = 0.013f

    private var ringMesh: Mesh3D? = null
    private var jetMesh: Mesh3D? = null
    private var cubeMesh: Mesh3D? = null

    private val ringCount = 9
    private val rx = FloatArray(ringCount)
    private val ry = FloatArray(ringCount)
    private val rz = FloatArray(ringCount)
    private val rHit = BooleanArray(ringCount)

    private var px = 0f
    private var py = 0f
    private var tx = 0f
    private var ty = 0f
    private var speed = 22f * spec.speedMult * com.airgames.core.Progression.speedMult
    @Volatile private var score = 0
    @Volatile private var state = 1 // 1=play, 2=gameover
    private var lastX = 0f
    private var lastY = 0f
    private var lastHud = 0L

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val retryBtn = Button("FLY AGAIN", spec.color) { restart() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()

    init { resetRings() }

    private fun resetRings() {
        for (i in 0 until ringCount) {
            rx[i] = (rng.nextFloat() - 0.5f) * 8.5f
            ry[i] = (rng.nextFloat() - 0.5f) * 4.5f
            rz[i] = -24f - i * 20f
            rHit[i] = false
        }
    }

    private fun restart() {
        score = 0; speed = 22f * spec.speedMult
        px = 0f; py = 0f; tx = 0f; ty = 0f
        resetRings()
        state = 1
        app.postInvalidate()
    }

    override fun onGlInit() {
        ringMesh = MeshBuilder().torus(2.6f, 0.22f, 20, 8).build()
        jetMesh = MeshBuilder().jet(0.75f).build()
        cubeMesh = MeshBuilder().box(1f, 1f, 1f).build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val ring = ringMesh ?: return
        val jet = jetMesh ?: return
        val box = cubeMesh ?: return

        val dz = (if (state == 1) speed else 10f) * dt
        if (state == 1) {
            speed += dt * (0.4f + spec.difficulty * 0.12f)
            px += (tx - px) * (dt * 7.5f).coerceAtMost(1f)
            py += (ty - py) * (dt * 7.5f).coerceAtMost(1f)
            for (i in 0 until ringCount) {
                rz[i] += dz
                if (!rHit[i] && abs(rz[i]) < 1.25f && hypot(px - rx[i], py - ry[i]) < 2.85f) {
                    rHit[i] = true
                    score++
                }
                if (rz[i] > 8f) {
                    if (!rHit[i]) {
                        state = 2
                        if (score > best) { best = score; prefs.edit().putInt("pk3d_${spec.id}", best).apply() }
                        app.postInvalidate()
                    }
                    rz[i] -= ringCount * 20f
                    rx[i] = (rng.nextFloat() - 0.5f) * 9.5f
                    ry[i] = (rng.nextFloat() - 0.5f) * 4.8f
                    rHit[i] = false
                }
            }
        }

        mat.setCamera(px * 0.5f, py * 0.5f + 2.1f, 7f, px * 0.3f, py * 0.3f, -24f)
        shader.setCameraPos(px * 0.5f, py * 0.5f + 2.1f, 7f)
        shader.setLight(0.35f, 0.88f, 0.45f)

        val ringCol = if (state == 1) spec.color else 0xFFFF4D6D.toInt()
        for (i in 0 until ringCount) {
            val col = if (rHit[i]) 0xFF2EB872.toInt() else ringCol
            mat.draw(shader, ring, rx[i], ry[i], rz[i], 1f, 1f, 1f, rotZ = (System.currentTimeMillis() * 0.045f + i * 24f), tintHex = col, emissive = 0.72f)
        }
        mat.draw(shader, box, 0f, -8f, -60f, 90f, 1f, 190f, tintHex = 0xFF101530.toInt())
        mat.draw(shader, jet, px, py, 0f, 1f, 1f, 1f, rotZ = (px - tx) * 9f, rotX = (ty - py) * 5f, tintHex = 0xFFFFFFFF.toInt())

        val now = System.currentTimeMillis()
        if (now - lastHud > 60) { lastHud = now; app.postInvalidate() }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.72f, Ui.dp(300f))
        retryBtn.rect.set((w - bw) / 2f, h * 0.56f, (w + bw) / 2f, h * 0.56f + Ui.dp(56f))
        cardRect.set((w - minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.30f, (w + minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.67f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        if (state == 1) {
            Ui.textCenter(c, spec.name, width / 2f, Ui.dp(30f), Ui.dp(16f))
            Ui.textCenter(c, "$score / ${spec.target} RINGS", width / 2f, Ui.dp(58f), Ui.dp(18f), 0xFFFFD166.toInt())
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            val won = score >= spec.target
            Ui.textCenter(c, if (won) "GOAL CLEARED!" else "GAME OVER", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(24f), if (won) Ui.GOOD else Ui.ACCENT2)
            Ui.textCenter(c, "RINGS: $score  ·  BEST: $best", width / 2f, cardRect.top + Ui.dp(96f), Ui.dp(18f))
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear(); touchSet.items.add(backBtn)
        if (state == 2) touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true
        if (state == 1) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y }
                MotionEvent.ACTION_MOVE -> {
                    tx = (tx + (e.x - lastX) * 0.022f).coerceIn(-6f, 6f)
                    ty = (ty - (e.y - lastY) * 0.018f).coerceIn(-3.5f, 3.8f)
                    lastX = e.x; lastY = e.y
                }
            }
        }
        return true
    }
}
