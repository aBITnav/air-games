// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.stack3d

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

/** True OpenGL ES 3D Tower Stack with specular slabs, slicing physics & shifting sky colors. */
class StackSpire3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "stack3d",
            name = "Stack Spire 3D",
            tagline = "3D slicing tower builder",
            color = 0xFFFF9F1C.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> StackSpire3DGame(app, session) }

        private const val MAX_SLABS = 120
        private const val MAX_DEBRIS = 24
        private const val SLAB_H = 0.62f
    }

    private var box: Mesh3D? = null
    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("stack3d_best", 0)
    @Volatile private var state = 0 // 0=menu, 1=playing, 2=gameover
    @Volatile private var score = 0
    @Volatile private var combo = 0
    @Volatile private var perfectBanner = 0f

    // Tower slabs
    private val sx = FloatArray(MAX_SLABS)
    private val sz = FloatArray(MAX_SLABS)
    private val sw = FloatArray(MAX_SLABS)
    private val sd = FloatArray(MAX_SLABS)
    private val scol = IntArray(MAX_SLABS)
    private var slabCount = 1

    // Moving slab
    private var moveAxisX = true
    private var curX = 0f
    private var curZ = 0f
    private var curW = 4.2f
    private var curD = 4.2f
    private var moveDir = 1f
    private var moveSpeed = 6.2f
    private var camY = 6.5f
    private var hue = 25f

    // Falling cut-off slices
    private val debActive = BooleanArray(MAX_DEBRIS)
    private val dx = FloatArray(MAX_DEBRIS)
    private val dy = FloatArray(MAX_DEBRIS)
    private val dz = FloatArray(MAX_DEBRIS)
    private val dw = FloatArray(MAX_DEBRIS)
    private val dd = FloatArray(MAX_DEBRIS)
    private val dvy = FloatArray(MAX_DEBRIS)
    private val dvx = FloatArray(MAX_DEBRIS)
    private val dvz = FloatArray(MAX_DEBRIS)
    private val drot = FloatArray(MAX_DEBRIS)
    private val dcol = IntArray(MAX_DEBRIS)
    private var debPtr = 0

    override val fogDensity = 0.011f
    override var skyR = 0.07f
    override var skyG = 0.09f
    override var skyB = 0.20f

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("START 3D", 0xFFFF9F1C.toInt(), "Tap to drop & slice") { startGame() }
    private val retryBtn = Button("PLAY AGAIN", 0xFFFF9F1C.toInt()) { startGame() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()
    private var lastHud = 0L

    init { resetTower() }

    private fun nextColor(): Int {
        hue = (hue + 14f) % 360f
        return Color.HSVToColor(floatArrayOf(hue, 0.72f, 0.96f))
    }

    private fun resetTower() {
        score = 0
        combo = 0
        perfectBanner = 0f
        hue = 200f
        slabCount = 1
        sx[0] = 0f; sz[0] = 0f; sw[0] = 4.2f; sd[0] = 4.2f; scol[0] = nextColor()
        curW = 4.2f; curD = 4.2f; curX = -5.5f; curZ = 0f
        moveAxisX = true; moveDir = 1f; moveSpeed = 6.2f
        for (i in 0 until MAX_DEBRIS) debActive[i] = false
        camY = 6.5f
    }

    private fun startGame() {
        resetTower()
        state = 1
        app.postInvalidate()
    }

    private fun spawnDebris(x: Float, y: Float, z: Float, w: Float, d: Float, vx: Float, vz: Float, col: Int) {
        val i = debPtr % MAX_DEBRIS; debPtr++
        debActive[i] = true
        dx[i] = x; dy[i] = y; dz[i] = z
        dw[i] = w; dd[i] = d
        dvx[i] = vx; dvy[i] = 1.5f; dvz[i] = vz
        drot[i] = 0f; dcol[i] = col
    }

    private fun dropSlab() {
        val top = slabCount - 1
        val py = slabCount * SLAB_H
        val tol = 0.22f
        val newCol = nextColor()

        if (moveAxisX) {
            val delta = curX - sx[top]
            if (abs(delta) >= curW) {
                spawnDebris(curX, py, curZ, curW, curD, delta * 0.5f, 0f, newCol)
                endGame(); return
            }
            if (abs(delta) <= tol) {
                curX = sx[top]; combo++
                perfectBanner = 0.85f
                particles.burst(curX, py + 0.3f, curZ, 0xFFFFD166.toInt(), 18, 7f, 0.22f)
                com.airgames.audio.SoundEngine.perfect(combo)
                com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                shake(0.28f)
                if (combo >= 5 && curW < 4.5f) curW = (curW + 0.18f).coerceAtMost(4.5f)
            } else {
                combo = 0
                com.airgames.audio.SoundEngine.click()
                com.airgames.audio.SoundEngine.haptic(app, heavy = false)
                val overlap = curW - abs(delta)
                val cutW = abs(delta)
                val cutX = curX + (if (delta > 0) overlap * 0.5f else -overlap * 0.5f)
                spawnDebris(cutX, py, curZ, cutW, curD, if (delta > 0) 2.5f else -2.5f, 0f, newCol)
                curW = overlap
                curX = sx[top] + delta * 0.5f
            }
        } else {
            val delta = curZ - sz[top]
            if (abs(delta) >= curD) {
                spawnDebris(curX, py, curZ, curW, curD, 0f, delta * 0.5f, newCol)
                endGame(); return
            }
            if (abs(delta) <= tol) {
                curZ = sz[top]; combo++
                perfectBanner = 0.85f
                particles.burst(curX, py + 0.3f, curZ, 0xFFFFD166.toInt(), 18, 7f, 0.22f)
                com.airgames.audio.SoundEngine.perfect(combo)
                com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                shake(0.28f)
                if (combo >= 5 && curD < 4.5f) curD = (curD + 0.18f).coerceAtMost(4.5f)
            } else {
                combo = 0
                com.airgames.audio.SoundEngine.click()
                com.airgames.audio.SoundEngine.haptic(app, heavy = false)
                val overlap = curD - abs(delta)
                val cutD = abs(delta)
                val cutZ = curZ + (if (delta > 0) overlap * 0.5f else -overlap * 0.5f)
                spawnDebris(curX, py, cutZ, curW, cutD, 0f, if (delta > 0) 2.5f else -2.5f, newCol)
                curD = overlap
                curZ = sz[top] + delta * 0.5f
            }
        }

        val idx = slabCount % MAX_SLABS
        if (slabCount < MAX_SLABS) slabCount++
        else {
            // Shift down smoothly so tower can go forever
            for (k in 0 until MAX_SLABS - 1) {
                sx[k] = sx[k + 1]; sz[k] = sz[k + 1]; sw[k] = sw[k + 1]; sd[k] = sd[k + 1]; scol[k] = scol[k + 1]
            }
        }
        val put = slabCount - 1
        sx[put] = curX; sz[put] = curZ; sw[put] = curW; sd[put] = curD; scol[put] = newCol
        score++
        val dm = com.airgames.core.Progression.speedMult
        moveSpeed = ((6.2f + score * 0.12f) * dm).coerceAtMost(17f)
        moveAxisX = !moveAxisX
        moveDir = if (score % 2 == 0) 1f else -1f
        if (moveAxisX) { curX = -moveDir * 5.8f; curZ = sz[put] }
        else { curZ = -moveDir * 5.8f; curX = sx[put] }
        app.postInvalidate()
    }

    private fun endGame() {
        state = 2
        shake(0.75f)
        com.airgames.audio.SoundEngine.lose()
        com.airgames.audio.SoundEngine.haptic(app, heavy = true)
        com.airgames.core.Progression.awardGame(score * 8)
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("stack3d_best", bestScore).apply()
        }
        app.postInvalidate()
    }

    override fun onGlInit() {
        box = MeshBuilder().box(1f, 1f, 1f).build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val m = box ?: return
        if (perfectBanner > 0f) perfectBanner -= dt

        // Shift sky hue subtly as score grows
        val t = (score % 60) / 60f
        skyR = 0.06f + 0.09f * sin(t * 2f * PI.toFloat()).coerceAtLeast(0f)
        skyG = 0.07f + 0.08f * sin((t + 0.33f) * 2f * PI.toFloat()).coerceAtLeast(0f)
        skyB = 0.18f + 0.10f * sin((t + 0.66f) * 2f * PI.toFloat()).coerceAtLeast(0f)

        val topY = slabCount * SLAB_H
        if (state == 1) {
            if (moveAxisX) {
                curX += moveDir * moveSpeed * dt
                if (curX > 6.2f) { curX = 6.2f; moveDir = -1f }
                if (curX < -6.2f) { curX = -6.2f; moveDir = 1f }
            } else {
                curZ += moveDir * moveSpeed * dt
                if (curZ > 6.2f) { curZ = 6.2f; moveDir = -1f }
                if (curZ < -6.2f) { curZ = -6.2f; moveDir = 1f }
            }
        }

        // Update tumbling cut slices
        for (i in 0 until MAX_DEBRIS) {
            if (!debActive[i]) continue
            dvy[i] -= 22f * dt
            dx[i] += dvx[i] * dt
            dy[i] += dvy[i] * dt
            dz[i] += dvz[i] * dt
            drot[i] += 130f * dt
            if (dy[i] < topY - 22f) debActive[i] = false
        }

        // Smooth camera follow
        val targetCamY = topY + 7.2f
        camY += (targetCamY - camY) * (dt * 4.5f).coerceAtMost(1f)
        val orbit = if (state == 0) sin(System.currentTimeMillis() * 0.0005f) * 2.5f else 0f
        mat.setCamera(9.2f + orbit, camY, 9.2f, 0f, topY - 1.5f, 0f)
        shader.setCameraPos(9.2f + orbit, camY, 9.2f)
        shader.setLight(0.55f, 0.9f, 0.45f)

        // Base plinth
        mat.draw(shader, m, 0f, -2.5f, 0f, 4.2f, 4.5f, 4.2f, tintHex = 0xFF1F2752.toInt())

        // Tower slabs
        val start = (slabCount - 30).coerceAtLeast(0)
        for (i in start until slabCount) {
            val em = if (i == slabCount - 1 && perfectBanner > 0f) 0.55f else 0f
            mat.draw(shader, m, sx[i], i * SLAB_H, sz[i], sw[i], SLAB_H, sd[i], tintHex = scol[i], emissive = em, gridMode = 2f)
        }

        // Active moving slab
        if (state == 1) {
            mat.draw(shader, m, curX, topY, curZ, curW, SLAB_H, curD, tintHex = Color.HSVToColor(floatArrayOf((hue + 14f) % 360f, 0.72f, 0.98f)), emissive = 0.15f)
        }

        // Debris slices
        for (i in 0 until MAX_DEBRIS) {
            if (!debActive[i]) continue
            mat.draw(shader, m, dx[i], dy[i], dz[i], dw[i], SLAB_H, dd[i], rotX = drot[i], rotZ = drot[i] * 0.6f, tintHex = dcol[i])
        }

        val now = System.currentTimeMillis()
        if (now - lastHud > 60) { lastHud = now; app.postInvalidate() }
    }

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
            Ui.textCenter(c, "$score", width / 2f, Ui.dp(62f), Ui.dp(46f))
            if (perfectBanner > 0f) {
                Ui.textCenter(c, if (combo > 1) "PERFECT ×$combo!" else "PERFECT!", width / 2f, Ui.dp(106f), Ui.dp(20f), 0xFFFFD166.toInt())
            }
        } else if (state == 0) {
            Ui.textCenter(c, "STACK SPIRE 3D", width / 2f, height * 0.22f, Ui.dp(34f))
            Ui.textCenter(c, "BEST $bestScore", width / 2f, height * 0.22f + Ui.dp(34f), Ui.dp(15f), 0xFFFFD166.toInt())
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "TOWER COMPLETE", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(24f), 0xFFFF9F1C.toInt())
            Ui.textCenter(c, "HEIGHT: $score", width / 2f, cardRect.top + Ui.dp(96f), Ui.dp(28f))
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

        if (state == 1 && e.actionMasked == MotionEvent.ACTION_DOWN) {
            dropSlab()
            return true
        }
        return true
    }
}
