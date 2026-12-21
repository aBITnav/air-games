// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.ludo3d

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

/** True OpenGL ES 3D Ludo board! Orbit camera, tumbling 3D die, hopping 3D pawns & capture bursts! */
class Ludo3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "ludo3d",
            name = "Ludo 3D",
            tagline = "3D board, tumbling die & hops",
            color = 0xFFE84855.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> Ludo3DGame(app, session) }

        private val PLAYER_COLORS = intArrayOf(0xFFE63946.toInt(), 0xFF2EB872.toInt(), 0xFFFFBE0B.toInt(), 0xFF3A86FF.toInt())
        private val PLAYER_NAMES = arrayOf("Red", "Green", "Gold", "Blue")
        private val START_OFFSET = intArrayOf(0, 13, 26, 39)
        private val SAFE = setOf(0, 8, 13, 21, 26, 34, 39, 47)

        // 52-step outer loop in board grid coords (0..14)
        private val TRACK = arrayOf(
            intArrayOf(6, 13), intArrayOf(6, 12), intArrayOf(6, 11), intArrayOf(6, 10), intArrayOf(6, 9),
            intArrayOf(5, 8), intArrayOf(4, 8), intArrayOf(3, 8), intArrayOf(2, 8), intArrayOf(1, 8), intArrayOf(0, 8),
            intArrayOf(0, 7), intArrayOf(0, 6),
            intArrayOf(1, 6), intArrayOf(2, 6), intArrayOf(3, 6), intArrayOf(4, 6), intArrayOf(5, 6),
            intArrayOf(6, 5), intArrayOf(6, 4), intArrayOf(6, 3), intArrayOf(6, 2), intArrayOf(6, 1), intArrayOf(6, 0),
            intArrayOf(7, 0), intArrayOf(8, 0),
            intArrayOf(8, 1), intArrayOf(8, 2), intArrayOf(8, 3), intArrayOf(8, 4), intArrayOf(8, 5),
            intArrayOf(9, 6), intArrayOf(10, 6), intArrayOf(11, 6), intArrayOf(12, 6), intArrayOf(13, 6), intArrayOf(14, 6),
            intArrayOf(14, 7), intArrayOf(14, 8),
            intArrayOf(13, 8), intArrayOf(12, 8), intArrayOf(11, 8), intArrayOf(10, 8), intArrayOf(9, 8),
            intArrayOf(8, 9), intArrayOf(8, 10), intArrayOf(8, 11), intArrayOf(8, 12), intArrayOf(8, 13), intArrayOf(8, 14),
            intArrayOf(7, 14), intArrayOf(6, 14)
        )
        private val HOME_COL = arrayOf(
            arrayOf(intArrayOf(7, 13), intArrayOf(7, 12), intArrayOf(7, 11), intArrayOf(7, 10), intArrayOf(7, 9)),
            arrayOf(intArrayOf(1, 7), intArrayOf(2, 7), intArrayOf(3, 7), intArrayOf(4, 7), intArrayOf(5, 7)),
            arrayOf(intArrayOf(7, 1), intArrayOf(7, 2), intArrayOf(7, 3), intArrayOf(7, 4), intArrayOf(7, 5)),
            arrayOf(intArrayOf(13, 7), intArrayOf(12, 7), intArrayOf(11, 7), intArrayOf(10, 7), intArrayOf(9, 7))
        )
    }

    override val skyR = 0.05f
    override val skyG = 0.07f
    override val skyB = 0.16f
    override val fogDensity = 0.008f
    override val musicMood = SoundEngine.Mood.CHILL

    private var tileMesh: Mesh3D? = null
    private var pawnMesh: Mesh3D? = null
    private var dieMesh: Mesh3D? = null
    private var sphereMesh: Mesh3D? = null

    // 4 players × 2 pawns each for snappy exciting games!
    private val pos = Array(4) { IntArray(2) { -1 } } // -1 base, 0..50 track, 51..55 home col, 56 finish
    private val pawnX = Array(4) { FloatArray(2) }
    private val pawnZ = FloatArray(4)
    private val pawnHop = Array(4) { FloatArray(2) }

    @Volatile private var turn = 0
    @Volatile private var dice = 6
    @Volatile private var rolled = false
    @Volatile private var winner = -1
    @Volatile private var status = "Tap ROLL to start!"
    private var dieSpinTimer = 0f
    private var dieRotX = 0f
    private var dieRotY = 0f
    private var botTimer = 0f

    // Orbit camera
    private var camAngle = 0f
    private var lastX = 0f
    private var lastHud = 0L

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val rollBtn = Button("🎲 ROLL DICE", 0xFFE63946.toInt()) { onRollOrMove() }
    private val restartBtn = Button("PLAY AGAIN", 0xFF2EB872.toInt()) { reset() }
    private val touchSet = ButtonSet()
    private val cardRect = RectF()

    init { reset() }

    private fun reset() {
        for (p in 0..3) for (t in 0..1) {
            pos[p][t] = -1
            pawnHop[p][t] = 0f
        }
        turn = 0; dice = 6; rolled = false; winner = -1
        status = "Your turn! Tap ROLL"
        botTimer = 0f
        syncPawnTargets(instant = true)
        app.postInvalidate()
    }

    private fun gridToWorldX(gx: Float) = (gx - 7f) * 0.92f
    private fun gridToWorldZ(gz: Float) = (gz - 7f) * 0.92f

    private fun baseSpot(p: Int, t: Int): FloatArray {
        val bx = if (p == 0 || p == 1) 2.2f else 11.8f
        val bz = if (p == 0 || p == 3) 11.8f else 2.2f
        val ox = if (t == 0) -1.0f else 1.0f
        return floatArrayOf(gridToWorldX(bx + ox), gridToWorldZ(bz))
    }

    private fun tokenWorldPos(p: Int, t: Int): FloatArray {
        val st = pos[p][t]
        return when {
            st < 0 -> baseSpot(p, t)
            st <= 50 -> {
                val g = TRACK[(START_OFFSET[p] + st) % 52]
                floatArrayOf(gridToWorldX(g[0].toFloat()), gridToWorldZ(g[1].toFloat()))
            }
            st < 56 -> {
                val g = HOME_COL[p][(st - 51).coerceIn(0, 4)]
                floatArrayOf(gridToWorldX(g[0].toFloat()), gridToWorldZ(g[1].toFloat()))
            }
            else -> floatArrayOf((if (p == 0 || p == 1) -0.45f else 0.45f), (if (p == 0 || p == 3) 0.45f else -0.45f))
        }
    }

    private fun syncPawnTargets(instant: Boolean = false) {
        if (instant) {
            for (p in 0..3) for (t in 0..1) {
                val wp = tokenWorldPos(p, t)
                pawnX[p][t] = wp[0]
            }
        }
    }

    private fun canMove(p: Int, t: Int, d: Int): Boolean {
        val st = pos[p][t]
        if (st >= 56) return false
        if (st < 0) return d == 6
        return st + d <= 56
    }

    private fun onRollOrMove() {
        if (winner != -1 || turn != 0 || dieSpinTimer > 0f) return
        if (!rolled) {
            doRoll()
        } else {
            // Auto-move first legal pawn (smart: prefer leaving base or capturing!)
            val legal = (0..1).filter { canMove(0, it, dice) }
            if (legal.isNotEmpty()) executeMove(0, legal.maxByOrNull { pos[0][it] } ?: legal[0])
        }
    }

    private fun doRoll() {
        dice = Random.nextInt(1, 7)
        rolled = true
        dieSpinTimer = 0.55f
        SoundEngine.dice()
        SoundEngine.haptic(app, heavy = false)
        val legal = (0..1).filter { canMove(turn, it, dice) }
        if (legal.isEmpty()) {
            status = "${PLAYER_NAMES[turn]} rolled $dice — no move"
            botTimer = 0.9f
        } else if (turn == 0) {
            status = "Rolled $dice! Tap MOVE (${PLAYER_NAMES[0]})"
            rollBtn.label = "MOVE PAWN ($dice)"
        } else {
            status = "${PLAYER_NAMES[turn]} rolled $dice"
            botTimer = 0.85f
        }
        app.postInvalidate()
    }

    private fun executeMove(p: Int, t: Int) {
        val was = pos[p][t]
        val nxt = if (was < 0) 0 else was + dice
        pos[p][t] = nxt
        pawnHop[p][t] = 1f
        SoundEngine.jump()
        SoundEngine.haptic(app, heavy = false)
        var extra = dice == 6 || nxt == 56

        // Capture opponent on shared track
        if (nxt in 0..50) {
            val absIdx = (START_OFFSET[p] + nxt) % 52
            if (absIdx !in SAFE) {
                for (op in 0..3) if (op != p) {
                    for (ot in 0..1) {
                        val os = pos[op][ot]
                        if (os in 0..50 && (START_OFFSET[op] + os) % 52 == absIdx) {
                            val wp = tokenWorldPos(op, ot)
                            particles.burst(wp[0], 0.8f, wp[1], PLAYER_COLORS[op], 18, 7f, 0.25f)
                            pos[op][ot] = -1
                            extra = true
                            shake(0.55f)
                            SoundEngine.explode()
                            SoundEngine.haptic(app, heavy = true)
                            status = "${PLAYER_NAMES[p]} CAPTURED ${PLAYER_NAMES[op]}!"
                        }
                    }
                }
            }
        }

        if (pos[p][0] >= 56 && pos[p][1] >= 56) {
            winner = p
            particles.burst(0f, 1.5f, 0f, PLAYER_COLORS[p], 40, 10f, 0.35f)
            if (p == 0) {
                SoundEngine.win()
                Progression.awardGame(250, bonusCoins = 60)
            } else {
                SoundEngine.lose()
                Progression.awardGame(60, bonusCoins = 10)
            }
            app.postInvalidate()
            return
        }

        rolled = false
        rollBtn.label = "🎲 ROLL DICE"
        if (!extra) turn = (turn + 1) % 4
        if (turn == 0) status = if (extra) "Bonus turn! Roll again!" else "Your turn! Roll dice"
        else botTimer = 0.7f
        app.postInvalidate()
    }

    override fun onGlInit() {
        tileMesh = MeshBuilder().box(1f, 1f, 1f).build()
        pawnMesh = MeshBuilder().pawn(1f, 1f, 1f).build()
        dieMesh = MeshBuilder().box(1.45f, 1.45f, 1.45f).build()
        sphereMesh = MeshBuilder().sphere(0.32f, 10, 14).build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val tile = tileMesh ?: return
        val pawn = pawnMesh ?: return
        val die = dieMesh ?: return

        if (dieSpinTimer > 0f) {
            dieSpinTimer = (dieSpinTimer - dt).coerceAtLeast(0f)
            dieRotX += dt * 520f
            dieRotY += dt * 390f
        } else {
            dieRotY += dt * 28f
        }

        // Bot pacing
        if (winner == -1 && turn != 0 && dieSpinTimer <= 0f) {
            botTimer -= dt
            if (botTimer <= 0f) {
                if (!rolled) doRoll()
                else {
                    val legal = (0..1).filter { canMove(turn, it, dice) }
                    if (legal.isEmpty()) { rolled = false; turn = (turn + 1) % 4; botTimer = 0.5f }
                    else executeMove(turn, legal.maxByOrNull { pos[turn][it] } ?: legal[0])
                }
            }
        } else if (winner == -1 && turn == 0 && rolled && dieSpinTimer <= 0f) {
            val legal = (0..1).filter { canMove(0, it, dice) }
            if (legal.isEmpty()) {
                botTimer -= dt
                if (botTimer <= 0f) { rolled = false; rollBtn.label = "🎲 ROLL DICE"; turn = 1; botTimer = 0.5f }
            }
        }

        // Orbit camera
        val cx = sin(camAngle) * 16.5f + shakeOffsetX()
        val cz = cos(camAngle) * 16.5f
        val cy = 14.5f + shakeOffsetY()
        mat.setCamera(cx, cy, cz, 0f, 0f, 0f)
        shader.setCameraPos(cx, cy, cz)
        shader.setLight(0.45f, 0.9f, 0.5f)

        // Base glossy wood/slate slab
        mat.draw(shader, tile, 0f, -0.55f, 0f, 15.2f, 0.9f, 15.2f, tintHex = 0xFF1D2345.toInt(), gridMode = 2f)

        // 4 Raised colored base quadrants
        val baseCenters = arrayOf(floatArrayOf(2.2f, 11.8f), floatArrayOf(2.2f, 2.2f), floatArrayOf(11.8f, 2.2f), floatArrayOf(11.8f, 11.8f))
        for (p in 0..3) {
            mat.draw(shader, tile, gridToWorldX(baseCenters[p][0]), 0.08f, gridToWorldZ(baseCenters[p][1]), 5.2f, 0.3f, 5.2f, tintHex = PLAYER_COLORS[p], gridMode = 2f)
        }

        // 52 outer track tiles
        for (i in TRACK.indices) {
            val g = TRACK[i]
            val col = when {
                i == 0 -> PLAYER_COLORS[0]
                i == 13 -> PLAYER_COLORS[1]
                i == 26 -> PLAYER_COLORS[2]
                i == 39 -> PLAYER_COLORS[3]
                i in SAFE -> 0xFFFFD166.toInt()
                else -> 0xFFECEFF4.toInt()
            }
            mat.draw(shader, tile, gridToWorldX(g[0].toFloat()), 0.06f, gridToWorldZ(g[1].toFloat()), 0.84f, 0.16f, 0.84f, tintHex = col, emissive = if (i in SAFE) 0.25f else 0f)
        }
        // Colored home columns
        for (p in 0..3) for (g in HOME_COL[p]) {
            mat.draw(shader, tile, gridToWorldX(g[0].toFloat()), 0.07f, gridToWorldZ(g[1].toFloat()), 0.84f, 0.18f, 0.84f, tintHex = PLAYER_COLORS[p], emissive = 0.2f)
        }
        // Center crown plinth
        mat.draw(shader, tile, 0f, 0.18f, 0f, 2.5f, 0.36f, 2.5f, tintHex = 0xFFFFD166.toInt(), emissive = 0.4f)

        // Floating tumbling 3D die above board
        val dieY = 2.6f + sin(elapsedTime * 3.5f) * 0.28f + if (dieSpinTimer > 0f) sin(dieSpinTimer * 16f) * 1.4f else 0f
        mat.draw(shader, die, 0f, dieY, 0f, 1f, 1f, 1f, rotX = dieRotX, rotY = dieRotY, tintHex = PLAYER_COLORS[turn], emissive = 0.35f, gridMode = 2f)

        // 3D Pawn tokens with smooth parabolic hops
        for (p in 0..3) for (t in 0..1) {
            val wp = tokenWorldPos(p, t)
            pawnX[p][t] += (wp[0] - pawnX[p][t]) * (dt * 10f).coerceAtMost(1f)
            if (pawnHop[p][t] > 0f) pawnHop[p][t] = (pawnHop[p][t] - dt * 2.5f).coerceAtLeast(0f)
            val hopY = sin(pawnHop[p][t] * PI.toFloat()) * 1.9f
            val curZ = wp[1]
            val pulse = if (p == turn && canMove(p, t, dice) && rolled) 1.15f + sin(elapsedTime * 8f) * 0.08f else 1f
            mat.draw(shader, pawn, pawnX[p][t], 0.2f + hopY, curZ, pulse, pulse, pulse, tintHex = PLAYER_COLORS[p], emissive = if (p == turn) 0.25f else 0f)
        }

        val now = System.currentTimeMillis()
        if (now - lastHud > 80) { lastHud = now; app.postInvalidate() }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(58f), Ui.dp(58f))
        backBtn.textSize = Ui.dp(28f)
        val bw = minOf(w * 0.72f, Ui.dp(320f))
        rollBtn.rect.set((w - bw) / 2f, h - Ui.dp(92f), (w + bw) / 2f, h - Ui.dp(28f))
        retryBtn.rect.set((w - bw) / 2f, h * 0.58f, (w + bw) / 2f, h * 0.58f + Ui.dp(58f))
        cardRect.set((w - minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.30f, (w + minOf(w * 0.82f, Ui.dp(340f))) / 2f, h * 0.68f)
    }

    private val retryBtn get() = restartBtn

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        Ui.textCenter(c, "LUDO 3D", width / 2f, Ui.dp(32f), Ui.dp(22f))
        Ui.textCenter(c, status, width / 2f, Ui.dp(62f), Ui.dp(14f), PLAYER_COLORS[turn])
        Ui.textCenter(c, "🎲 $dice   ·   Drag board to orbit", width / 2f, height - Ui.dp(110f), Ui.dp(13f), 0xFFFFD166.toInt())
        if (winner == -1) {
            rollBtn.enabled = (turn == 0 && dieSpinTimer <= 0f)
            rollBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            Ui.textCenter(c, "${PLAYER_NAMES[winner]} WINS!", width / 2f, cardRect.top + Ui.dp(56f), Ui.dp(28f), PLAYER_COLORS[winner])
            Ui.textCenter(c, if (winner == 0) "+250 XP · +60 🪙" else "+60 XP · +10 🪙", width / 2f, cardRect.top + Ui.dp(102f), Ui.dp(16f), 0xFF00F5D4.toInt())
            restartBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear(); touchSet.items.add(backBtn)
        if (winner == -1) touchSet.items.add(rollBtn) else touchSet.items.add(restartBtn)
        if (touchSet.onTouch(e, app)) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> lastX = e.x
            MotionEvent.ACTION_MOVE -> {
                camAngle -= (e.x - lastX) * 0.008f
                lastX = e.x
            }
        }
        return true
    }
}
