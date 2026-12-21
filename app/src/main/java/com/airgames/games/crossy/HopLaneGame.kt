// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.crossy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class HopLaneGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "crossy",
            name = "Hop Lane",
            tagline = "Cross roads & rushing rivers",
            color = 0xFF74C69D.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> HopLaneGame(app, session) }

        const val STATE_MENU = 0
        const val STATE_PLAYING = 1
        const val STATE_GAMEOVER = 2

        const val LANE_GRASS = 0
        const val LANE_ROAD = 1
        const val LANE_RIVER = 2

        const val POOL_OBJS = 40
    }

    private var state = STATE_MENU
    private var score = 0
    private var bestScore = 0

    // Player grid coordinates
    private var gridX = 0 // -3 to 3 (lane columns)
    private var gridZ = 0 // forward row index
    private var maxGridZ = 0
    private var jumpProgress = 1f // 0 to 1 animating hop
    private var startGridX = 0
    private var startGridZ = 0
    private var targetGridX = 0
    private var targetGridZ = 0
    private var hopDuration = 0.15f
    private var isDead = false
    private var deathReason = ""

    // Camera follow offset
    private var cameraZ = 0f

    // Lanes array (procedural generated ahead)
    private val laneTypes = IntArray(200)

    // Obstacles / Vehicles / Logs
    private val objLaneRow = IntArray(POOL_OBJS) // which row
    private val objX = FloatArray(POOL_OBJS) // offset along lane
    private val objSpeed = FloatArray(POOL_OBJS) // speed
    private val objWidth = FloatArray(POOL_OBJS) // width in grid units
    private val objType = IntArray(POOL_OBJS) // 0=car, 1=truck, 2=log, 3=tree
    private val objActive = BooleanArray(POOL_OBJS)

    // Touch tracking
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L

    // UI & Buttons
    private val buttons = ButtonSet()
    private val btnPlay = Button("TAP TO HOP", Ui.ACCENT) { startGame() }
    private val btnRetry = Button("PLAY AGAIN", Ui.ACCENT) { startGame() }
    private val btnMenu = Button("MAIN MENU", Ui.CARD2) { state = STATE_MENU; stopLoop(); app.invalidate() }

    // Reusable paints & paths
    private val pGrass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF52B788.toInt() }
    private val pGrassAlt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF74C69D.toInt() }
    private val pRoad = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF343A40.toInt() }
    private val pRiver = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0077B6.toInt() }
    private val pWhiteLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = 3f; style = Paint.Style.STROKE }
    private val pTreeTrunk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8D6E63.toInt() }
    private val pTreeLeaves = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2D6A4F.toInt() }
    private val pDuckBody = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB703.toInt() }
    private val pDuckBeak = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFB8500.toInt() }
    private val pDuckEye = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF212529.toInt() }

    private val rectF = RectF()

    init {
        buttons.add(btnPlay)
        buttons.add(btnRetry)
        buttons.add(btnMenu)
        loadHighScore()
        generateLanesUpTo(50)
    }

    private fun loadHighScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("crossy_best", 0)
    }

    private fun saveHighScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("crossy_best", bestScore).apply()
        }
    }

    private fun startGame() {
        state = STATE_PLAYING
        score = 0
        gridX = 0
        gridZ = 0
        maxGridZ = 0
        startGridX = 0
        startGridZ = 0
        targetGridX = 0
        targetGridZ = 0
        jumpProgress = 1f
        isDead = false
        deathReason = ""
        cameraZ = 0f

        for (i in 0 until POOL_OBJS) {
            objActive[i] = false
        }

        generateLanesUpTo(80)
        spawnInitialObjects()
        startLoop()
        app.invalidate()
    }

    private fun generateLanesUpTo(maxZ: Int) {
        val rng = kotlin.random.Random(12345)
        for (z in 0..maxZ) {
            if (z < 3) {
                laneTypes[z] = LANE_GRASS
            } else {
                val prev = laneTypes[z - 1]
                val prev2 = if (z >= 2) laneTypes[z - 2] else -1
                
                if (prev == LANE_GRASS && prev2 == LANE_GRASS) {
                    laneTypes[z] = if (rng.nextFloat() < 0.6f) LANE_ROAD else LANE_RIVER
                } else if (prev == LANE_ROAD) {
                    val r = rng.nextFloat()
                    laneTypes[z] = if (r < 0.5f) LANE_ROAD else (if (r < 0.8f) LANE_GRASS else LANE_RIVER)
                } else if (prev == LANE_RIVER) {
                    val riverStreak = (2..z).takeWhile { laneTypes[it - 1] == LANE_RIVER }.count()
                    if (riverStreak >= 3) {
                        laneTypes[z] = if (rng.nextFloat() < 0.6f) LANE_GRASS else LANE_ROAD
                    } else {
                        laneTypes[z] = if (rng.nextFloat() < 0.7f) LANE_RIVER else LANE_GRASS
                    }
                } else {
                    val r = rng.nextFloat()
                    laneTypes[z] = if (r < 0.4f) LANE_GRASS else (if (r < 0.7f) LANE_ROAD else LANE_RIVER)
                }
            }
        }
    }

    private fun spawnInitialObjects() {
        for (z in 4 until 70) {
            val type = laneTypes[z]
            if (type == LANE_ROAD) {
                spawnObjectOnRow(z, 0)
                if (kotlin.random.Random.Default.nextFloat() < 0.4f) {
                    spawnObjectOnRow(z, 1)
                }
            } else if (type == LANE_RIVER) {
                spawnObjectOnRow(z, 0)
                spawnObjectOnRow(z, 1)
                spawnObjectOnRow(z, 2)
            } else if (type == LANE_GRASS) {
                if (kotlin.random.Random.Default.nextFloat() < 0.3f) {
                    spawnObjectOnRow(z, 3)
                }
            }
        }
    }

    private fun spawnObjectOnRow(z: Int, slot: Int) {
        for (i in 0 until POOL_OBJS) {
            if (!objActive[i]) {
                objActive[i] = true
                objLaneRow[i] = z
                val type = laneTypes[z]
                if (type == LANE_ROAD) {
                    objType[i] = if (kotlin.random.Random.Default.nextFloat() < 0.3f) 1 else 0
                    objWidth[i] = if (objType[i] == 1) 2.5f else 1.5f
                    objSpeed[i] = (2.5f + kotlin.random.Random.Default.nextFloat() * 2f) * if (z % 2 == 0) 1f else -1f
                    objX[i] = slot * 6f + kotlin.random.Random.Default.nextFloat() * 3f - 10f
                } else if (type == LANE_RIVER) {
                    objType[i] = 2
                    objWidth[i] = 2.5f + kotlin.random.Random.Default.nextFloat() * 1f
                    objSpeed[i] = (1.5f + kotlin.random.Random.Default.nextFloat() * 1f) * if (z % 2 == 0) 1f else -1f
                    objX[i] = slot * 7f + kotlin.random.Random.Default.nextFloat() * 2f - 10f
                } else if (type == LANE_GRASS) {
                    objType[i] = 3
                    objWidth[i] = 1f
                    objSpeed[i] = 0f
                    objX[i] = (-3 + slot * 2).toFloat()
                }
                break
            }
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val side = min(w, h).toFloat()
        btnPlay.rect.set(w / 2f - side * 0.35f, h * 0.72f, w / 2f + side * 0.35f, h * 0.72f + side * 0.13f)
        btnRetry.rect.set(w / 2f - side * 0.35f, h * 0.65f, w / 2f + side * 0.35f, h * 0.65f + side * 0.13f)
        btnMenu.rect.set(w / 2f - side * 0.35f, h * 0.81f, w / 2f + side * 0.35f, h * 0.81f + side * 0.13f)
    }

    override fun update(dt: Float) {
        if (state != STATE_PLAYING) return

        if (jumpProgress < 1f) {
            jumpProgress += dt / hopDuration
            if (jumpProgress >= 1f) {
                jumpProgress = 1f
                gridX = targetGridX
                gridZ = targetGridZ
                checkCollisions()
            }
        }

        for (i in 0 until POOL_OBJS) {
            if (objActive[i]) {
                if (objSpeed[i] != 0f) {
                    objX[i] += objSpeed[i] * dt
                    if (objX[i] > 8f) objX[i] = -8f
                    if (objX[i] < -8f) objX[i] = 8f
                }
            }
        }

        if (jumpProgress >= 1f && !isDead) {
            val currentLaneType = laneTypes[gridZ]
            if (currentLaneType == LANE_RIVER) {
                var onLog = false
                for (i in 0 until POOL_OBJS) {
                    if (objActive[i] && objLaneRow[i] == gridZ && objType[i] == 2) {
                        val logLeft = objX[i] - objWidth[i] / 2f
                        val logRight = objX[i] + objWidth[i] / 2f
                        if (gridX.toFloat() >= logLeft && gridX.toFloat() <= logRight) {
                            onLog = true
                        }
                    }
                }
                if (!onLog) {
                    triggerDeath("Splash! Fell in the river")
                }
            }
        }

        val targetCamZ = gridZ.toFloat()
        cameraZ += (targetCamZ - cameraZ) * min(1f, dt * 8f)

        if (gridZ.toFloat() < cameraZ - 5f) {
            triggerDeath("Pushed off screen!")
        }

        if (gridZ > 50) {
            generateLanesUpTo(gridZ + 40)
        }

        app.invalidate()
    }

    private fun checkCollisions() {
        if (isDead) return
        val z = gridZ
        val type = laneTypes[z]

        if (type == LANE_ROAD) {
            for (i in 0 until POOL_OBJS) {
                if (objActive[i] && objLaneRow[i] == z) {
                    val carLeft = objX[i] - objWidth[i] / 2f + 0.1f
                    val carRight = objX[i] + objWidth[i] / 2f - 0.1f
                    if (gridX.toFloat() >= carLeft && gridX.toFloat() <= carRight) {
                        triggerDeath("Hit by vehicle!")
                    }
                }
            }
        }
    }

    private fun triggerDeath(reason: String) {
        if (isDead) return
        isDead = true
        deathReason = reason
        state = STATE_GAMEOVER
        stopLoop()
        saveHighScore()
        app.invalidate()
    }

    private fun hop(dz: Int, dx: Int) {
        if (state != STATE_PLAYING || jumpProgress < 1f || isDead) return

        val newZ = gridZ + dz
        val newX = gridX + dx

        if (newX < -3 || newX > 3) return
        if (newZ < 0) return

        if (laneTypes[newZ] == LANE_GRASS) {
            for (i in 0 until POOL_OBJS) {
                if (objActive[i] && objLaneRow[i] == newZ && objType[i] == 3) {
                    if (objX[i].toInt() == newX) {
                        return
                    }
                }
            }
        }

        startGridX = gridX
        startGridZ = gridZ
        targetGridX = newX
        targetGridZ = newZ
        jumpProgress = 0f

        if (targetGridZ > maxGridZ) {
            maxGridZ = targetGridZ
            score = maxGridZ
        }

        app.invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        // Back button check anytime top-left
        if (e.action == MotionEvent.ACTION_DOWN) {
            if (e.x >= Ui.dp(12f) && e.x <= Ui.dp(54f) && e.y >= Ui.dp(12f) && e.y <= Ui.dp(54f)) {
                app.back()
                return true
            }
        }

        if (state == STATE_MENU) {
            if (buttons.onTouch(e, app)) return true
            if (e.action == MotionEvent.ACTION_DOWN) {
                startGame()
                return true
            }
            return true
        }

        if (state == STATE_GAMEOVER) {
            if (buttons.onTouch(e, app)) return true
            if (e.action == MotionEvent.ACTION_DOWN) {
                startGame()
                return true
            }
            return true
        }

        if (state == STATE_PLAYING) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                touchDownX = e.x
                touchDownY = e.y
                touchDownTime = System.currentTimeMillis()
                return true
            } else if (e.action == MotionEvent.ACTION_UP) {
                val dx = e.x - touchDownX
                val dy = e.y - touchDownY
                val dt = System.currentTimeMillis() - touchDownTime

                val dist = kotlin.math.hypot(dx, dy)
                if (dist < 30f || dt < 200L) {
                    hop(1, 0)
                } else {
                    if (abs(dx) > abs(dy)) {
                        if (dx > 0) hop(0, 1) else hop(0, -1)
                    } else {
                        if (dy > 0) hop(-1, 0) else hop(1, 0)
                    }
                }
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF2B2D42.toInt())

        val w = width.toFloat()
        val h = height.toFloat()

        if (w <= 0f || h <= 0f) return

        val laneHeight = h / 9f
        val centerY = h * 0.6f

        val minVisibleZ = max(0, (cameraZ - 3f).toInt())
        val maxVisibleZ = min(laneTypes.size - 1, (cameraZ + 8f).toInt())

        for (z in minVisibleZ..maxVisibleZ) {
            val zOffset = z.toFloat() - cameraZ
            val laneY = centerY - zOffset * laneHeight

            rectF.set(0f, laneY - laneHeight, w, laneY)
            val type = laneTypes[z]
            if (type == LANE_GRASS) {
                c.drawRect(rectF, if (z % 2 == 0) pGrass else pGrassAlt)
                c.drawLine(0f, laneY, w, laneY, pWhiteLine)
            } else if (type == LANE_ROAD) {
                c.drawRect(rectF, pRoad)
                c.drawLine(0f, laneY, w, laneY, pWhiteLine)
            } else if (type == LANE_RIVER) {
                c.drawRect(rectF, pRiver)
                c.drawLine(0f, laneY, w, laneY, pWhiteLine)
            }
        }

        for (i in 0 until POOL_OBJS) {
            if (objActive[i]) {
                val z = objLaneRow[i]
                if (z in minVisibleZ..maxVisibleZ) {
                    val zOffset = z.toFloat() - cameraZ
                    val laneY = centerY - zOffset * laneHeight

                    val colWidth = w / 7f
                    val centerXCoord = w / 2f + objX[i] * colWidth
                    val objW = objWidth[i] * colWidth

                    rectF.set(centerXCoord - objW / 2f, laneY - laneHeight * 0.85f, centerXCoord + objW / 2f, laneY - laneHeight * 0.15f)

                    val type = objType[i]
                    if (type == 0) {
                        Ui.roundRect(c, rectF, 12f, 0xFFE63946.toInt())
                    } else if (type == 1) {
                        Ui.roundRect(c, rectF, 12f, 0xFF1D3557.toInt())
                    } else if (type == 2) {
                        Ui.roundRect(c, rectF, 16f, 0xFFB08968.toInt())
                    } else if (type == 3) {
                        val treeX = w / 2f + objX[i] * colWidth
                        val treeY = laneY - laneHeight * 0.5f
                        rectF.set(treeX - colWidth * 0.2f, treeY - laneHeight * 0.4f, treeX + colWidth * 0.2f, treeY)
                        c.drawRect(rectF, pTreeTrunk)
                        c.drawCircle(treeX, treeY - laneHeight * 0.4f, colWidth * 0.4f, pTreeLeaves)
                    }
                }
            }
        }

        val pZ = startGridZ.toFloat() + (targetGridZ - startGridZ).toFloat() * jumpProgress
        val pX = startGridX.toFloat() + (targetGridX - startGridX).toFloat() * jumpProgress
        val pZOffset = pZ - cameraZ
        val playerScreenY = centerY - pZOffset * laneHeight - laneHeight * 0.5f
        val colWidth = w / 7f
        val playerScreenX = w / 2f + pX * colWidth

        val jumpArc = sin(jumpProgress * Math.PI.toFloat()) * laneHeight * 0.4f

        val duckRadius = colWidth * 0.35f
        c.drawCircle(playerScreenX, playerScreenY - jumpArc, duckRadius, pDuckBody)
        c.drawRect(playerScreenX + duckRadius * 0.6f, playerScreenY - jumpArc - duckRadius * 0.2f, playerScreenX + duckRadius * 1.1f, playerScreenY - jumpArc + duckRadius * 0.2f, pDuckBeak)
        c.drawCircle(playerScreenX + duckRadius * 0.3f, playerScreenY - jumpArc - duckRadius * 0.3f, duckRadius * 0.15f, pDuckEye)

        Ui.textCenter(c, "SCORE: $score", w / 2f, h * 0.08f, 48f, Ui.TEXT, true)
        Ui.textCenter(c, "BEST: $bestScore", w / 2f, h * 0.14f, 32f, Ui.MUTED, false)

        rectF.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        Ui.roundRect(c, rectF, Ui.dp(8f), Ui.CARD)
        Ui.textCenter(c, "‹", rectF.centerX(), rectF.centerY() - Ui.dp(2f), 36f, Ui.TEXT, true)

        if (state == STATE_MENU) {
            c.drawColor(0xAA0F172A.toInt())
            Ui.textCenter(c, "HOP LANE", w / 2f, h * 0.30f, 64f, 0xFF74C69D.toInt(), true)
            Ui.textCenter(c, "Tap to hop forward • Swipe to dodge", w / 2f, h * 0.38f, 28f, Ui.MUTED, false)
            buttons.draw(c)
        } else if (state == STATE_GAMEOVER) {
            c.drawColor(0xBB0F172A.toInt())
            Ui.textCenter(c, "GAME OVER", w / 2f, h * 0.30f, 56f, 0xFFE63946.toInt(), true)
            Ui.textCenter(c, deathReason, w / 2f, h * 0.38f, 32f, Ui.TEXT, false)
            Ui.textCenter(c, "Final Score: $score", w / 2f, h * 0.46f, 40f, Ui.ACCENT, true)
            buttons.draw(c)
        }
    }
}
