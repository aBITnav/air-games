// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.arena3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.engine3d.Mesh3D
import com.airgames.engine3d.MeshBuilder
import com.airgames.engine3d.Shader3D
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

/** True OpenGL ES 3D Monster Wave Survival Shooter! Auto-fire plasma, bosses, bomb shockwaves & shake! */
class NeonArena3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "arena3d",
            name = "Monster Arena 3D",
            tagline = "3D wave shooter & mega bosses",
            color = 0xFFFF006E.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> NeonArena3DGame(app, session) }

        private const val MAX_ENEMIES = 28
        private const val MAX_BULLETS = 32
    }

    override val skyR = 0.06f
    override val skyG = 0.03f
    override val skyB = 0.14f
    override val fogDensity = 0.014f
    override val musicMood = SoundEngine.Mood.TENSE

    private var box: Mesh3D? = null
    private var sphere: Mesh3D? = null
    private var jet: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var best = prefs.getInt("arena3d_best", 0)
    @Volatile private var state = 0 // 0=menu, 1=play, 2=over
    @Volatile private var score = 0
    @Volatile private var wave = 1
    @Volatile private var hp = 5
    @Volatile private var bombCharge = 100f

    private var px = 0f
    private var targetPx = 0f
    private var fireCd = 0f
    private var spawnCd = 0f
    private var waveKills = 0
    private var waveNeed = 10
    private var waveFlash = 0f

    // Enemy pool: type 0=swarmer, 1=zigzagger, 2=brute, 3=BOSS
    private val eActive = BooleanArray(MAX_ENEMIES)
    private val ex = FloatArray(MAX_ENEMIES)
    private val ez = FloatArray(MAX_ENEMIES)
    private val ehp = IntArray(MAX_ENEMIES)
    private val eType = IntArray(MAX_ENEMIES)
    private val eSpeed = FloatArray(MAX_ENEMIES)
    private val ePhase = FloatArray(MAX_ENEMIES)

    // Bullet pool
    private val bActive = BooleanArray(MAX_BULLETS)
    private val bx = FloatArray(MAX_BULLETS)
    private val bz = FloatArray(MAX_BULLETS)
    private val bvx = FloatArray(MAX_BULLETS)
    private val bvz = FloatArray(MAX_BULLETS)

    private var lastHud = 0L
    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("FIGHT 3D", 0xFFFF006E.toInt(), "Drag to strafe · auto-fire plasma") { startGame() }
    private val bombBtn = Button("💥 BOMB", 0xFFFFBE0B.toInt()) { triggerBomb() }
    private val retryBtn = Button("PLAY AGAIN", 0xFFFF006E.toInt()) { startGame() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()

    private fun startGame() {
        score = 0; wave = 1; hp = 5; bombCharge = 100f
        px = 0f; targetPx = 0f; waveKills = 0; waveNeed = 10; waveFlash = 1.6f
        for (i in 0 until MAX_ENEMIES) eActive[i] = false
        for (i in 0 until MAX_BULLETS) bActive[i] = false
        state = 1
        SoundEngine.boost()
        app.postInvalidate()
    }

    private fun triggerBomb() {
        if (state != 1 || bombCharge < 100f) return
        bombCharge = 0f
        shake(1.1f)
        SoundEngine.explode()
        SoundEngine.haptic(app, heavy = true)
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            particles.burst(ex[i], 1f, ez[i], 0xFFFFBE0B.toInt(), 12, 10f, 0.35f)
            if (eType[i] == 3) { ehp[i] -= 10; if (ehp[i] <= 0) killEnemy(i) }
            else killEnemy(i)
        }
    }

    private fun killEnemy(i: Int) {
        val col = when (eType[i]) { 3 -> 0xFFFF006E.toInt(); 2 -> 0xFFFF595E.toInt(); 1 -> 0xFFFFBE0B.toInt(); else -> 0xFF9B5DE5.toInt() }
        particles.burst(ex[i], 1.1f, ez[i], col, if (eType[i] == 3) 34 else 14, 9f, 0.3f)
        eActive[i] = false
        score += when (eType[i]) { 3 -> 250; 2 -> 40; 1 -> 20; else -> 10 }
        bombCharge = (bombCharge + (if (eType[i] == 3) 35f else 9f)).coerceAtMost(100f)
        waveKills++
        SoundEngine.coin(wave)
        if (waveKills >= waveNeed) {
            wave++
            waveKills = 0
            waveNeed = 10 + wave * 3
            waveFlash = 1.8f
            SoundEngine.perfect(wave)
            if (wave % 4 == 0) spawnEnemy(isBoss = true)
        }
    }

    private fun spawnEnemy(isBoss: Boolean = false) {
        val i = eActive.indexOfFirst { !it }
        if (i < 0) return
        eActive[i] = true
        ex[i] = (Random.nextFloat() - 0.5f) * 14f
        ez[i] = -38f
        ePhase[i] = Random.nextFloat() * 6.28f
        if (isBoss) {
            eType[i] = 3; ehp[i] = 18 + wave * 4; eSpeed[i] = 3.2f
        } else {
            val r = Random.nextFloat()
            when {
                r < 0.52f -> { eType[i] = 0; ehp[i] = 1 + wave / 4; eSpeed[i] = 7.5f + wave * 0.45f }
                r < 0.82f -> { eType[i] = 1; ehp[i] = 2 + wave / 3; eSpeed[i] = 6.2f + wave * 0.35f }
                else -> { eType[i] = 2; ehp[i] = 5 + wave / 2; eSpeed[i] = 4.2f + wave * 0.25f }
            }
        }
    }

    private fun firePlasma() {
        val spread = if (wave >= 3) floatArrayOf(-3.2f, 0f, 3.2f) else floatArrayOf(-1.1f, 1.1f)
        for (vx in spread) {
            val i = bActive.indexOfFirst { !it }
            if (i < 0) break
            bActive[i] = true
            bx[i] = px
            bz[i] = -0.8f
            bvx[i] = vx
            bvz[i] = -36f
        }
        SoundEngine.laser()
    }

    override fun onGlInit() {
        box = MeshBuilder().box(1f, 1f, 1f).build()
        sphere = MeshBuilder().sphere(0.6f, 10, 12).build()
        jet = MeshBuilder().jet(0.8f).build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val b = box ?: return
        val s = sphere ?: return
        val j = jet ?: return

        if (waveFlash > 0f) waveFlash -= dt
        if (state == 1) {
            px += (targetPx - px) * (dt * 12f).coerceAtMost(1f)
            fireCd -= dt
            if (fireCd <= 0f) { firePlasma(); fireCd = (0.20f - wave * 0.008f).coerceAtLeast(0.11f) }
            spawnCd -= dt
            if (spawnCd <= 0f) { spawnEnemy(); spawnCd = (0.95f - wave * 0.06f).coerceAtLeast(0.28f) }

            for (i in 0 until MAX_BULLETS) {
                if (!bActive[i]) continue
                bx[i] += bvx[i] * dt; bz[i] += bvz[i] * dt
                if (bz[i] < -44f) { bActive[i] = false; continue }
                for (k in 0 until MAX_ENEMIES) {
                    if (!eActive[k]) continue
                    val rad = when (eType[k]) { 3 -> 2.4f; 2 -> 1.4f; else -> 1.05f }
                    if (abs(bx[i] - ex[k]) < rad && abs(bz[i] - ez[k]) < rad) {
                        bActive[i] = false
                        ehp[k]--
                        particles.burst(bx[i], 0.9f, bz[i], 0xFF00F5D4.toInt(), 4, 4f, 0.16f)
                        if (ehp[k] <= 0) killEnemy(k)
                        break
                    }
                }
            }

            for (i in 0 until MAX_ENEMIES) {
                if (!eActive[i]) continue
                ez[i] += eSpeed[i] * dt
                if (eType[i] == 1) {
                    ePhase[i] += dt * 4.5f
                    ex[i] = (ex[i] + sin(ePhase[i]) * 7f * dt).coerceIn(-8f, 8f)
                }
                if (ez[i] > 1.8f) {
                    eActive[i] = false
                    hp--
                    shake(0.85f)
                    SoundEngine.hit()
                    SoundEngine.haptic(app, heavy = true)
                    if (hp <= 0) {
                        state = 2
                        if (score > best) { best = score; prefs.edit().putInt("arena3d_best", best).apply() }
                        Progression.awardGame(score, bonusCoins = wave * 5)
                        SoundEngine.lose()
                        app.postInvalidate()
                    }
                }
            }
        } else {
            px = sin(elapsedTime * 1.4f) * 3f
        }

        targetFov = if (waveFlash > 0.5f) 69f else 62f
        val camX = px * 0.45f + shakeOffsetX()
        val camY = 9.5f + shakeOffsetY()
        mat.setCamera(camX, camY, 10.2f, px * 0.35f, 0.5f, -18f)
        shader.setCameraPos(camX, camY, 10.2f)
        shader.setLight(-0.35f, 0.92f, 0.55f)

        // Glowing synthwave grid arena floor
        mat.draw(shader, b, 0f, -0.55f, -20f, 22f, 1f, 56f, tintHex = 0xFF191138.toInt(), gridMode = 1f)
        // Neon arena side rails
        mat.draw(shader, b, -10.8f, 0.5f, -20f, 0.45f, 1.2f, 56f, tintHex = 0xFFFF006E.toInt(), emissive = 0.7f)
        mat.draw(shader, b, 10.8f, 0.5f, -20f, 0.45f, 1.2f, 56f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.7f)

        // Monsters
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            val sc = when (eType[i]) { 3 -> 3.4f; 2 -> 1.85f; 1 -> 1.15f; else -> 0.95f }
            val col = when (eType[i]) { 3 -> 0xFFFF006E.toInt(); 2 -> 0xFFFF595E.toInt(); 1 -> 0xFFFFBE0B.toInt(); else -> 0xFF9B5DE5.toInt() }
            val bob = abs(sin(elapsedTime * 6f + i)) * 0.4f
            mat.draw(shader, b, ex[i], sc * 0.5f + bob, ez[i], sc, sc, sc, rotY = elapsedTime * 90f + i * 22f, tintHex = col, emissive = 0.25f, gridMode = 2f)
            // Glowing monster eyes
            mat.draw(shader, s, ex[i] - sc * 0.22f, sc * 0.65f + bob, ez[i] + sc * 0.48f, sc * 0.22f, sc * 0.22f, sc * 0.15f, tintHex = 0xFFFFFFFF.toInt(), emissive = 1f)
            mat.draw(shader, s, ex[i] + sc * 0.22f, sc * 0.65f + bob, ez[i] + sc * 0.48f, sc * 0.22f, sc * 0.22f, sc * 0.15f, tintHex = 0xFFFFFFFF.toInt(), emissive = 1f)
        }

        // Plasma bolts
        for (i in 0 until MAX_BULLETS) {
            if (!bActive[i]) continue
            mat.draw(shader, b, bx[i], 0.9f, bz[i], 0.22f, 0.22f, 1.4f, tintHex = 0xFF00F5D4.toInt(), emissive = 1f)
        }

        // Player starfighter turret
        mat.draw(shader, j, px, 0.8f, 0f, 1f, 1f, 1f, rotZ = (px - targetPx) * 8f)

        val now = System.currentTimeMillis()
        if (now - lastHud > 55) { lastHud = now; app.postInvalidate() }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.72f, Ui.dp(320f))
        playBtn.rect.set((w - bw) / 2f, h * 0.70f, (w + bw) / 2f, h * 0.70f + Ui.dp(66f))
        bombBtn.rect.set(w - Ui.dp(116f), h - Ui.dp(74f), w - Ui.dp(16f), h - Ui.dp(20f))
        bombBtn.textSize = Ui.dp(14f)
        retryBtn.rect.set((w - bw) / 2f, h * 0.60f, (w + bw) / 2f, h * 0.60f + Ui.dp(56f))
        cardRect.set((w - minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.30f, (w + minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.69f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        if (state == 1) {
            Ui.textCenter(c, "WAVE $wave   ·   SCORE $score", width / 2f, Ui.dp(34f), Ui.dp(20f))
            Ui.textCenter(c, "❤".repeat(hp.coerceAtLeast(0)), width / 2f, Ui.dp(62f), Ui.dp(16f), 0xFFFF5C8A.toInt())
            if (waveFlash > 0f) Ui.textCenter(c, if (wave % 4 == 0) "⚠ BOSS WAVE $wave!" else "WAVE $wave!", width / 2f, height * 0.25f, Ui.dp(30f), 0xFFFFD166.toInt())
            bombBtn.color = if (bombCharge >= 100f) 0xFFFFBE0B.toInt() else Ui.CARD
            bombBtn.enabled = bombCharge >= 100f
            bombBtn.label = if (bombCharge >= 100f) "💥 BOMB" else "${bombCharge.toInt()}%"
            bombBtn.draw(c)
        } else if (state == 0) {
            Ui.textCenter(c, "MONSTER ARENA 3D", width / 2f, height * 0.22f, Ui.dp(30f))
            Ui.textCenter(c, "BEST $best", width / 2f, height * 0.22f + Ui.dp(34f), Ui.dp(15f), 0xFFFFD166.toInt())
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "OVERRUN!", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(28f), 0xFFFF006E.toInt())
            Ui.textCenter(c, "SCORE: $score · WAVE $wave", width / 2f, cardRect.top + Ui.dp(92f), Ui.dp(20f))
            Ui.textCenter(c, "BEST: $best", width / 2f, cardRect.top + Ui.dp(124f), Ui.dp(16f), 0xFFFFD166.toInt())
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear(); touchSet.items.add(backBtn)
        if (state == 0) touchSet.items.add(playBtn)
        else if (state == 1) touchSet.items.add(bombBtn)
        else touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true
        if (state == 1) {
            targetPx = ((e.x / width.coerceAtLeast(1)) * 16f - 8f).coerceIn(-7.5f, 7.5f)
        }
        return true
    }
}
