// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.doubleup3d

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

/** True OpenGL ES 3D Double Up! — glossy 3D doubling cubes (2→4→8→16...) with 10-theme Game Maker! */
class DoubleUp3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "doubleup3d",
            name = "Double Up 3D",
            tagline = "3D merge & 10-theme maker",
            color = 0xFF9B5DE5.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> DoubleUp3DGame(app, session) }

        private const val COLS = 5
        private const val ROWS = 7
        private const val PARTICLES = 48

        val THEME_NAMES = arrayOf("Numbers", "Space", "Fruits", "Animals", "Gems", "Ocean", "Vehicles", "Weather", "Sports", "Food")
        val TIER_COLORS = intArrayOf(
            0xFF3A86FF.toInt(), 0xFF00BBF9.toInt(), 0xFF00F5D4.toInt(), 0xFF2EC4B6.toInt(),
            0xFF80ED99.toInt(), 0xFFFFD166.toInt(), 0xFFFF9F1C.toInt(), 0xFFFF595E.toInt(),
            0xFFFF006E.toInt(), 0xFF9B5DE5.toInt(), 0xFF7209B7.toInt()
        )
        val THEME_LABELS = arrayOf(
            arrayOf("2", "4", "8", "16", "32", "64", "128", "256", "512", "1K", "2K"),
            arrayOf("Dust", "Rock", "Moon", "Mars", "Earth", "Nep", "Sat", "Jup", "Sun", "Nova", "Gal"),
            arrayOf("Seed", "Bry", "Plum", "Kiwi", "Lime", "Pch", "Apl", "Org", "Mln", "Pin", "Crn"),
            arrayOf("Ant", "Bug", "Frg", "Mse", "Chk", "Cat", "Dog", "Fox", "Br", "Lion", "Drg"),
            arrayOf("Flt", "Col", "Qrt", "Jde", "Amb", "Opl", "Tpz", "Rby", "Sph", "Dmd", "Str"),
            arrayOf("Drp", "Shl", "Crb", "Shr", "Cln", "Tun", "Sqd", "Ray", "Shk", "Orc", "Whl"),
            arrayOf("Skt", "Bik", "Krt", "Sct", "Car", "Van", "Bus", "Trn", "Jet", "Rkt", "UFO"),
            arrayOf("Mst", "Dew", "Rn", "Brz", "Cld", "Hal", "Frs", "Gle", "Blt", "Str", "Aur"),
            arrayOf("Png", "Glf", "Tns", "Bsb", "Pck", "Vly", "Bwl", "Ftb", "Bsk", "Trp", "Lgd"),
            arrayOf("Crm", "Fry", "Tco", "Dnt", "Slc", "Brg", "Rmn", "Ssh", "Cke", "Fst", "Chf")
        )
    }

    override val skyR = 0.06f
    override val skyG = 0.05f
    override val skyB = 0.17f
    override val fogDensity = 0.012f
    override val musicMood = com.airgames.audio.SoundEngine.Mood.CHILL

    private var cubeMesh: Mesh3D? = null
    private var sphereMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("doubleup3d_best", 0)
    @Volatile private var state = 0 // 0=theme maker, 1=playing, 2=gameover
    @Volatile private var themeIdx = 0
    @Volatile private var score = 0
    @Volatile private var maxTier = 0

    // Board: grid[col][row] (row 0 = bottom, row ROWS-1 = top), value = 0 empty or tier 1..11
    private val grid = Array(COLS) { IntArray(ROWS) }
    private val scalePop = Array(COLS) { FloatArray(ROWS) }
    @Volatile private var aimCol = 2
    @Volatile private var curTier = 1
    @Volatile private var nextTier = 2

    // Dropping block animation
    private var dropping = false
    private var dropCol = 2
    private var dropY = 8.4f
    private var dropTargetRow = 0
    private var dropTier = 1

    // 3D particle burst cubes
    private val pActive = BooleanArray(PARTICLES)
    private val px = FloatArray(PARTICLES)
    private val py = FloatArray(PARTICLES)
    private val pz = FloatArray(PARTICLES)
    private val pvx = FloatArray(PARTICLES)
    private val pvy = FloatArray(PARTICLES)
    private val pvz = FloatArray(PARTICLES)
    private val plife = FloatArray(PARTICLES)
    private val pcol = IntArray(PARTICLES)
    private var pPtr = 0

    private val backBtn = Button("‹", 0x9912162E.toInt()) { if (state == 1) { state = 0; app.postInvalidate() } else app.back() }
    private val playBtn = Button("PLAY 3D", 0xFF9B5DE5.toInt(), "Drop & chain-merge cubes") { startGame() }
    private val themeBtn = Button("Theme: Numbers", Ui.CARD2) {
        themeIdx = (themeIdx + 1) % THEME_NAMES.size
        syncThemeLabel()
        app.postInvalidate()
    }
    private val retryBtn = Button("PLAY AGAIN", 0xFF9B5DE5.toInt()) { startGame() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()
    private var lastHud = 0L

    private fun syncThemeLabel() {
        themeBtn.label = "Theme: ${THEME_NAMES[themeIdx]}"
        themeBtn.sub = THEME_LABELS[themeIdx].take(5).joinToString(" → ")
    }

    init { syncThemeLabel() }

    private fun startGame() {
        for (c in 0 until COLS) for (r in 0 until ROWS) { grid[c][r] = 0; scalePop[c][r] = 1f }
        score = 0; maxTier = 0; aimCol = 2
        curTier = Random.nextInt(1, 4)
        nextTier = Random.nextInt(1, 4)
        dropping = false
        for (i in 0 until PARTICLES) pActive[i] = false
        state = 1
        app.postInvalidate()
    }

    private fun spawnBurst(x: Float, y: Float, col: Int) {
        for (k in 0 until 10) {
            val i = pPtr % PARTICLES; pPtr++
            pActive[i] = true
            px[i] = x; py[i] = y; pz[i] = 0f
            pvx[i] = (Random.nextFloat() - 0.5f) * 9f
            pvy[i] = 2f + Random.nextFloat() * 7f
            pvz[i] = (Random.nextFloat() - 0.5f) * 7f
            plife[i] = 0.7f
            pcol[i] = col
        }
    }

    private fun colToX(c: Int) = (c - 2) * 1.28f
    private fun rowToY(r: Int) = r * 1.24f + 0.65f

    private fun triggerDrop() {
        if (dropping || state != 1) return
        var landing = -1
        for (r in 0 until ROWS) if (grid[aimCol][r] == 0) { landing = r; break }
        if (landing < 0) {
            endGame(); return
        }
        dropping = true
        dropCol = aimCol
        dropTier = curTier
        dropTargetRow = landing
        dropY = ROWS * 1.24f + 1.1f
        curTier = nextTier
        nextTier = Random.nextInt(1, 4)
    }

    private fun resolveMerges() {
        var changed = true
        var combo = 0
        while (changed) {
            changed = false
            // Gravity down
            for (c in 0 until COLS) {
                var write = 0
                for (r in 0 until ROWS) {
                    if (grid[c][r] != 0) {
                        if (write != r) {
                            grid[c][write] = grid[c][r]
                            grid[c][r] = 0
                            changed = true
                        }
                        write++
                    }
                }
            }
            // Merge adjacent matches
            outer@ for (c in 0 until COLS) {
                for (r in 0 until ROWS) {
                    val t = grid[c][r]
                    if (t == 0 || t >= 11) continue
                    val neighbors = arrayOf(intArrayOf(c, r - 1), intArrayOf(c - 1, r), intArrayOf(c + 1, r))
                    for (nb in neighbors) {
                        val nc = nb[0]; val nr = nb[1]
                        if (nc in 0 until COLS && nr in 0 until ROWS && grid[nc][nr] == t) {
                            grid[c][r] = t + 1
                            grid[nc][nr] = 0
                            scalePop[c][r] = 1.48f
                            combo++
                            score += (1 shl t) * combo
                            com.airgames.audio.SoundEngine.merge(combo)
                            com.airgames.audio.SoundEngine.haptic(app, heavy = combo >= 2)
                            shake(0.18f * combo.coerceAtMost(4))
                            particles.burst(colToX(c), rowToY(r), 0f, TIER_COLORS[t.coerceIn(0, 10)], 14, 8f, 0.25f)
                            if (t + 1 > maxTier) maxTier = t + 1
                            spawnBurst(colToX(c), rowToY(r), TIER_COLORS[t.coerceIn(0, 10)])
                            changed = true
                            break@outer
                        }
                    }
                }
            }
        }
    }

    private fun endGame() {
        state = 2
        com.airgames.core.Progression.awardGame(score, bonusCoins = maxTier * 4)
        com.airgames.audio.SoundEngine.lose()
        if (score > bestScore) { bestScore = score; prefs.edit().putInt("doubleup3d_best", bestScore).apply() }
        app.postInvalidate()
    }

    override fun onGlInit() {
        cubeMesh = MeshBuilder().box(1.12f, 1.12f, 1.12f).build()
        sphereMesh = MeshBuilder().sphere(0.32f, 8, 10).build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val cube = cubeMesh ?: return
        val sph = sphereMesh ?: return

        if (dropping) {
            dropY -= 26f * dt
            val targetY = rowToY(dropTargetRow)
            if (dropY <= targetY) {
                dropping = false
                grid[dropCol][dropTargetRow] = dropTier
                scalePop[dropCol][dropTargetRow] = 1.25f
                if (dropTier > maxTier) maxTier = dropTier
                resolveMerges()
                app.postInvalidate()
            }
        }

        // Pop spring-back
        for (c in 0 until COLS) for (r in 0 until ROWS) {
            if (scalePop[c][r] > 1f) scalePop[c][r] = max(1f, scalePop[c][r] - dt * 2.8f)
        }

        // Particles
        for (i in 0 until PARTICLES) {
            if (!pActive[i]) continue
            plife[i] -= dt
            pvy[i] -= 18f * dt
            px[i] += pvx[i] * dt; py[i] += pvy[i] * dt; pz[i] += pvz[i] * dt
            if (plife[i] <= 0f) pActive[i] = false
        }

        val orbit = if (state == 0) sin(System.currentTimeMillis() * 0.0007f) * 3.8f else sin(System.currentTimeMillis() * 0.0003f) * 0.45f
        mat.setCamera(orbit, 6.2f, 13.8f, 0f, 4.4f, 0f)
        shader.setCameraPos(orbit, 6.2f, 13.8f)
        shader.setLight(0.45f, 0.85f, 0.72f)

        // 3D Stage Frame
        mat.draw(shader, cube, 0f, -0.55f, 0f, 6.2f, 0.9f, 1.8f, tintHex = 0xFF1F2652.toInt())
        mat.draw(shader, cube, -3.5f, 4.3f, 0f, 0.28f, 8.2f, 1.5f, tintHex = 0xFF4F8CFF.toInt(), emissive = 0.35f)
        mat.draw(shader, cube, 3.5f, 4.3f, 0f, 0.28f, 8.2f, 1.5f, tintHex = 0xFFFF5C8A.toInt(), emissive = 0.35f)

        // Showcase cubes on theme picker screen
        if (state == 0) {
            val t = System.currentTimeMillis() * 0.05f
            for (k in 0 until 5) {
                mat.draw(shader, cube, (k - 2) * 1.32f, 4.2f + sin(t * 0.05f + k) * 0.35f, 0f, 0.95f, 0.95f, 0.95f, rotY = t + k * 25f, rotX = 18f, tintHex = TIER_COLORS[k], emissive = 0.25f)
            }
            return
        }

        // Grid cubes
        for (c in 0 until COLS) {
            for (r in 0 until ROWS) {
                val tier = grid[c][r]
                if (tier == 0) continue
                val s = scalePop[c][r]
                mat.draw(shader, cube, colToX(c), rowToY(r), 0f, s, s, s, tintHex = TIER_COLORS[(tier - 1).coerceIn(0, 10)], emissive = if (tier >= 7) 0.45f else 0.1f, gridMode = 2f)
            }
        }

        // Hover aim cube
        if (state == 1 && !dropping) {
            mat.draw(shader, cube, colToX(aimCol), ROWS * 1.24f + 1.0f, 0f, 0.96f, 0.96f, 0.96f, rotY = (System.currentTimeMillis() * 0.06f), tintHex = TIER_COLORS[(curTier - 1).coerceIn(0, 10)], emissive = 0.35f)
        }
        // Dropping cube
        if (dropping) {
            mat.draw(shader, cube, colToX(dropCol), dropY, 0f, 1f, 1f, 1f, tintHex = TIER_COLORS[(dropTier - 1).coerceIn(0, 10)], emissive = 0.3f)
        }
        // Burst particles
        for (i in 0 until PARTICLES) {
            if (!pActive[i]) continue
            val sc = (plife[i] / 0.7f).coerceAtLeast(0.1f)
            mat.draw(shader, sph, px[i], py[i], pz[i], sc, sc, sc, tintHex = pcol[i], emissive = 0.8f)
        }

        val now = System.currentTimeMillis()
        if (now - lastHud > 65) { lastHud = now; app.postInvalidate() }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.80f, Ui.dp(360f))
        themeBtn.rect.set((w - bw) / 2f, h * 0.62f, (w + bw) / 2f, h * 0.62f + Ui.dp(68f))
        playBtn.rect.set((w - bw) / 2f, h * 0.62f + Ui.dp(82f), (w + bw) / 2f, h * 0.62f + Ui.dp(150f))
        retryBtn.rect.set((w - bw * 0.85f) / 2f, h * 0.58f, (w + bw * 0.85f) / 2f, h * 0.58f + Ui.dp(56f))
        cardRect.set((w - minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.30f, (w + minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.68f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        if (state == 0) {
            Ui.textCenter(c, "DOUBLE UP 3D", width / 2f, height * 0.20f, Ui.dp(34f))
            Ui.textCenter(c, "10-THEME GAME MAKER · BEST $bestScore", width / 2f, height * 0.20f + Ui.dp(32f), Ui.dp(13f), 0xFFFFD166.toInt())
            themeBtn.draw(c)
            playBtn.draw(c)
        } else if (state == 1) {
            Ui.textCenter(c, "SCORE $score", width / 2f, Ui.dp(38f), Ui.dp(24f))
            val curLbl = THEME_LABELS[themeIdx][(curTier - 1).coerceIn(0, 10)]
            val nxtLbl = THEME_LABELS[themeIdx][(nextTier - 1).coerceIn(0, 10)]
            Ui.textCenter(c, "${THEME_NAMES[themeIdx]}  ·  NOW: $curLbl  ·  NEXT: $nxtLbl", width / 2f, Ui.dp(66f), Ui.dp(13f), 0xFFFFD166.toInt())
            Ui.textCenter(c, "Tap column to drop · Drag to aim", width / 2f, height - Ui.dp(26f), Ui.dp(12f), Ui.MUTED, bold = false)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "TOWER FULL", width / 2f, cardRect.top + Ui.dp(46f), Ui.dp(26f), 0xFFFF5C8A.toInt())
            Ui.textCenter(c, "SCORE: $score", width / 2f, cardRect.top + Ui.dp(96f), Ui.dp(24f))
            Ui.textCenter(c, "BEST: $bestScore", width / 2f, cardRect.top + Ui.dp(132f), Ui.dp(16f), 0xFFFFD166.toInt())
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (state == 0) { touchSet.items.add(themeBtn); touchSet.items.add(playBtn) }
        else if (state == 2) touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true

        if (state == 1) {
            val col = ((e.x / width.coerceAtLeast(1)) * COLS).toInt().coerceIn(0, COLS - 1)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> aimCol = col
                MotionEvent.ACTION_UP -> { aimCol = col; triggerDrop() }
            }
        }
        return true
    }
}
