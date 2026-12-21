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
import com.airgames.games.Game
import com.airgames.net.Session
import kotlin.math.*
import kotlin.random.Random

/** Shared configuration driving each of the 1,000 procedural games per category. */
class PackSpec(
    val id: String,
    val name: String,
    val tagline: String,
    val category: String,
    val color: Int,
    val seed: Int,
    val speedMult: Float,
    val gridSize: Int,
    val target: Int,
    val difficulty: Int // 1..5
)

/** Real-time neon dodge & collect engine powering Action / Arcade / Viral pack variants. */
class ActionPackGame(app: AppView, session: Session, private val spec: PackSpec) : Game(app, session) {
    private val rng = Random(spec.seed)
    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    private var best = prefs.getInt("pk_${spec.id}", 0)

    private val lanes = spec.gridSize.coerceIn(3, 6)
    private val obsCount = 14
    private val obsActive = BooleanArray(obsCount)
    private val obsLane = IntArray(obsCount)
    private val obsY = FloatArray(obsCount)
    private val obsIsCoin = BooleanArray(obsCount)

    private var playerLane = lanes / 2
    private var playerX = 0f
    private var score = 0
    private var lives = (4 - spec.difficulty / 2).coerceIn(1, 3)
    private var speed = 260f * spec.speedMult * com.airgames.core.Progression.speedMult
    private var spawnTimer = 0f
    private var state = 1 // 1=play, 2=gameover
    private var hitFlash = 0f

    private val rect = RectF()
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val retryBtn = Button("PLAY AGAIN", spec.color) { restart() }
    private val touchSet = ButtonSet()

    init {
        playerLane = lanes / 2
        startLoop()
    }

    private fun restart() {
        score = 0
        lives = (4 - spec.difficulty / 2).coerceIn(1, 3)
        speed = 260f * spec.speedMult * com.airgames.core.Progression.speedMult
        playerLane = lanes / 2
        for (i in 0 until obsCount) obsActive[i] = false
        state = 1
        startLoop()
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(56f), Ui.dp(56f))
        backBtn.textSize = Ui.dp(26f)
        val bw = minOf(w * 0.7f, Ui.dp(280f))
        retryBtn.rect.set((w - bw) / 2f, h * 0.56f, (w + bw) / 2f, h * 0.56f + Ui.dp(54f))
        playerX = laneCenter(playerLane)
    }

    private fun laneWidth() = (width - Ui.dp(32f)) / lanes
    private fun laneCenter(l: Int) = Ui.dp(16f) + laneWidth() * (l + 0.5f)

    override fun update(dt: Float) {
        if (state != 1 || width == 0) return
        if (hitFlash > 0f) hitFlash -= dt
        speed += dt * (8f + spec.difficulty * 3f) * com.airgames.core.Progression.speedMult
        val desiredX = laneCenter(playerLane)
        playerX += (desiredX - playerX) * (dt * 16f).coerceAtMost(1f)

        spawnTimer -= dt
        if (spawnTimer <= 0f) {
            spawnTimer = (0.72f / spec.speedMult - spec.difficulty * 0.05f).coerceAtLeast(0.24f)
            val idx = obsActive.indexOfFirst { !it }
            if (idx >= 0) {
                obsActive[idx] = true
                obsLane[idx] = rng.nextInt(lanes)
                obsY[idx] = -Ui.dp(30f)
                obsIsCoin[idx] = rng.nextFloat() < 0.36f
            }
        }

        val py = height - Ui.dp(110f)
        for (i in 0 until obsCount) {
            if (!obsActive[i]) continue
            obsY[i] += Ui.dp(speed) * dt
            if (obsY[i] > height + Ui.dp(40f)) {
                obsActive[i] = false
                if (!obsIsCoin[i]) score += 1
                continue
            }
            if (abs(obsY[i] - py) < Ui.dp(28f) && abs(laneCenter(obsLane[i]) - playerX) < laneWidth() * 0.4f) {
                obsActive[i] = false
                if (obsIsCoin[i]) {
                    score += 5
                    com.airgames.audio.SoundEngine.coin(score / 10)
                } else {
                    lives--
                    hitFlash = 0.25f
                    com.airgames.audio.SoundEngine.hit()
                    com.airgames.audio.SoundEngine.haptic(app, heavy = true)
                    if (lives <= 0) {
                        state = 2
                        stopLoop()
                        if (score > best) { best = score; prefs.edit().putInt("pk_${spec.id}", best).apply() }
                        com.airgames.core.Progression.awardGame(score)
                        com.airgames.audio.SoundEngine.lose()
                    }
                }
            }
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(if (hitFlash > 0f) 0xFF3A0F1D.toInt() else Ui.BG)
        val lw = laneWidth()
        // Lanes
        for (l in 0 until lanes) {
            val x = Ui.dp(16f) + l * lw
            rect.set(x + Ui.dp(3f), Ui.dp(72f), x + lw - Ui.dp(3f), height - Ui.dp(24f))
            Ui.roundRect(c, rect, Ui.dp(10f), if (l % 2 == 0) 0xFF141836.toInt() else 0xFF191F42.toInt())
        }
        // Objects
        for (i in 0 until obsCount) {
            if (!obsActive[i]) continue
            val cx = laneCenter(obsLane[i])
            val cy = obsY[i]
            if (obsIsCoin[i]) {
                Ui.fill.color = 0xFFFFD166.toInt()
                c.drawCircle(cx, cy, Ui.dp(14f), Ui.fill)
            } else {
                val r = lw * 0.34f
                rect.set(cx - r, cy - Ui.dp(16f), cx + r, cy + Ui.dp(16f))
                Ui.roundRect(c, rect, Ui.dp(8f), spec.color)
            }
        }
        // Player
        val py = height - Ui.dp(110f)
        rect.set(playerX - Ui.dp(20f), py - Ui.dp(20f), playerX + Ui.dp(20f), py + Ui.dp(20f))
        Ui.roundRect(c, rect, Ui.dp(10f), 0xFF00F5D4.toInt())
        Ui.textCenter(c, "▲", playerX, py, Ui.dp(18f), 0xFF0F1226.toInt())

        // HUD
        backBtn.draw(c)
        Ui.textCenter(c, spec.name, width / 2f, Ui.dp(28f), Ui.dp(15f))
        Ui.textCenter(c, "SCORE $score / ${spec.target}  ·  ${"❤".repeat(lives)}", width / 2f, Ui.dp(54f), Ui.dp(13f), 0xFFFFD166.toInt())

        if (state == 2) {
            rect.set(width * 0.1f, height * 0.30f, width * 0.9f, height * 0.68f)
            Ui.roundRect(c, rect, Ui.dp(18f), 0xEE10142C.toInt())
            val won = score >= spec.target
            Ui.textCenter(c, if (won) "GOAL CLEARED!" else "GAME OVER", width / 2f, height * 0.39f, Ui.dp(26f), if (won) Ui.GOOD else Ui.ACCENT2)
            Ui.textCenter(c, "SCORE: $score   BEST: $best", width / 2f, height * 0.48f, Ui.dp(18f))
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear(); touchSet.items.add(backBtn)
        if (state == 2) touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true
        if (state == 1 && (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE)) {
            playerLane = (((e.x - Ui.dp(16f)) / laneWidth()).toInt()).coerceIn(0, lanes - 1)
        }
        return true
    }
}

/** Parameterized neon grid toggle/target puzzle powering Puzzle / Classic / Board / Party pack variants. */
class GridPackGame(app: AppView, session: Session, private val spec: PackSpec) : Game(app, session) {
    private val rng = Random(spec.seed)
    private val size = spec.gridSize.coerceIn(3, 6)
    private val cells = BooleanArray(size * size)
    private val rect = RectF()
    private val gridRect = RectF()
    private var moves = 0
    private var won = false
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val resetBtn = Button("NEW BOARD", spec.color) { setup() }
    private val touchSet = ButtonSet()

    init { setup() }

    private fun setup() {
        moves = 0; won = false
        for (i in cells.indices) cells[i] = false
        val taps = (2 + spec.difficulty * 2 + (spec.seed and 3)).coerceIn(3, 12)
        repeat(taps) { applyTap(rng.nextInt(size), rng.nextInt(size)) }
        if (cells.all { !it }) applyTap(size / 2, size / 2)
        invalidate()
    }

    private fun applyTap(r: Int, c: Int) {
        val dirs = arrayOf(intArrayOf(0, 0), intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
        for (d in dirs) {
            val nr = r + d[0]; val nc = c + d[1]
            if (nr in 0 until size && nc in 0 until size) {
                cells[nr * size + nc] = !cells[nr * size + nc]
            }
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(56f), Ui.dp(56f))
        backBtn.textSize = Ui.dp(26f)
        val boardSz = minOf(w - Ui.dp(40f), h - Ui.dp(220f))
        gridRect.set((w - boardSz) / 2f, Ui.dp(110f), (w + boardSz) / 2f, Ui.dp(110f) + boardSz)
        val bw = minOf(w * 0.68f, Ui.dp(260f))
        resetBtn.rect.set((w - bw) / 2f, gridRect.bottom + Ui.dp(24f), (w + bw) / 2f, gridRect.bottom + Ui.dp(76f))
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)
        backBtn.draw(c)
        Ui.textCenter(c, spec.name, width / 2f, Ui.dp(30f), Ui.dp(18f))
        Ui.textCenter(c, "Turn all tiles off  ·  Moves: $moves / par ${spec.target}", width / 2f, Ui.dp(62f), Ui.dp(13f), Ui.MUTED)

        val gap = Ui.dp(8f)
        val cs = (gridRect.width() - gap * (size + 1)) / size
        for (r in 0 until size) for (col in 0 until size) {
            val on = cells[r * size + col]
            val l = gridRect.left + gap + col * (cs + gap)
            val t = gridRect.top + gap + r * (cs + gap)
            rect.set(l, t, l + cs, t + cs)
            Ui.roundRect(c, rect, Ui.dp(12f), if (on) spec.color else Ui.CARD)
            if (on) {
                rect.inset(cs * 0.22f, cs * 0.22f)
                Ui.roundRect(c, rect, Ui.dp(8f), 0x55FFFFFF)
            }
        }
        resetBtn.draw(c)
        if (won) {
            Ui.textCenter(c, "SOLVED IN $moves MOVES!", width / 2f, gridRect.top - Ui.dp(16f), Ui.dp(18f), Ui.GOOD)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear(); touchSet.items.add(backBtn); touchSet.items.add(resetBtn)
        if (touchSet.onTouch(e, app)) return true
        if (!won && e.actionMasked == MotionEvent.ACTION_UP && gridRect.contains(e.x, e.y)) {
            val col = (((e.x - gridRect.left) / gridRect.width()) * size).toInt().coerceIn(0, size - 1)
            val r = (((e.y - gridRect.top) / gridRect.height()) * size).toInt().coerceIn(0, size - 1)
            applyTap(r, col)
            moves++
            if (cells.all { !it }) won = true
            invalidate()
        }
        return true
    }
}

/** Parameterized fast-tap reflex rush engine for Party & Viral pack variants. */
class ReflexPackGame(app: AppView, session: Session, private val spec: PackSpec) : Game(app, session) {
    private val rng = Random(spec.seed)
    private var score = 0
    private var timeLeft = 30f / (0.7f + spec.speedMult * 0.25f)
    private var targetIdx = rng.nextInt(9)
    private var state = 1
    private val pads = Array(9) { RectF() }
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val retryBtn = Button("PLAY AGAIN", spec.color) { restart() }
    private val touchSet = ButtonSet()

    init { startLoop() }

    private fun restart() {
        score = 0
        timeLeft = 30f / (0.7f + spec.speedMult * 0.25f)
        targetIdx = rng.nextInt(9)
        state = 1
        startLoop()
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(56f), Ui.dp(56f))
        backBtn.textSize = Ui.dp(26f)
        val sz = minOf(w - Ui.dp(40f), h - Ui.dp(220f))
        val gap = Ui.dp(10f)
        val cell = (sz - gap * 4) / 3f
        val left = (w - sz) / 2f
        val top = Ui.dp(120f)
        for (i in 0 until 9) {
            val r = i / 3; val c = i % 3
            val l = left + gap + c * (cell + gap)
            val t = top + gap + r * (cell + gap)
            pads[i].set(l, t, l + cell, t + cell)
        }
        val bw = minOf(w * 0.7f, Ui.dp(260f))
        retryBtn.rect.set((w - bw) / 2f, top + sz + Ui.dp(18f), (w + bw) / 2f, top + sz + Ui.dp(72f))
    }

    override fun update(dt: Float) {
        if (state != 1) return
        timeLeft -= dt
        if (timeLeft <= 0f) { timeLeft = 0f; state = 2; stopLoop() }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)
        backBtn.draw(c)
        Ui.textCenter(c, spec.name, width / 2f, Ui.dp(30f), Ui.dp(18f))
        Ui.textCenter(c, "SCORE $score / ${spec.target}  ·  ${"%.1f".format(timeLeft)}s", width / 2f, Ui.dp(62f), Ui.dp(15f), 0xFFFFD166.toInt())
        for (i in 0 until 9) {
            val active = i == targetIdx && state == 1
            Ui.roundRect(c, pads[i], Ui.dp(16f), if (active) spec.color else Ui.CARD)
            if (active) Ui.textCenter(c, "TAP!", pads[i].centerX(), pads[i].centerY(), Ui.dp(18f))
        }
        if (state == 2) {
            val won = score >= spec.target
            Ui.textCenter(c, if (won) "TARGET BEAT! ($score)" else "TIME UP! ($score)", width / 2f, Ui.dp(94f), Ui.dp(18f), if (won) Ui.GOOD else Ui.ACCENT2)
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear(); touchSet.items.add(backBtn)
        if (state == 2) touchSet.items.add(retryBtn)
        if (touchSet.onTouch(e, app)) return true
        if (state == 1 && e.actionMasked == MotionEvent.ACTION_DOWN) {
            for (i in 0 until 9) {
                if (pads[i].contains(e.x, e.y)) {
                    if (i == targetIdx) {
                        score++
                        var next = rng.nextInt(9)
                        if (next == targetIdx) next = (next + 1) % 9
                        targetIdx = next
                    } else {
                        score = max(0, score - 1)
                    }
                    invalidate()
                    break
                }
            }
        }
        return true
    }
}

/** Smoothly shifts a color's hue for unique variant palettes. */
fun shiftHue(base: Int, deg: Float): Int {
    val hsv = FloatArray(3)
    Color.colorToHSV(base, hsv)
    hsv[0] = (hsv[0] + deg + 360f) % 360f
    return Color.HSVToColor(hsv)
}
