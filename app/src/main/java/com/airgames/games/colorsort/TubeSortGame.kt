// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.colorsort

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.min
import kotlin.random.Random

class TubeSortGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "colorsort",
            name = "Tube Sort",
            tagline = "Sort glowing color balls",
            color = 0xFF00C2CB.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> TubeSortGame(app, session) }
    }

    private var level = 1
    private var capacity = 4 // 4 balls per tube
    private var numColors = 4 // starts at 4 colors + 2 empty tubes = 6 tubes total
    private var selectedTube = -1 // -1 means none, 0..numTubes-1 means lifted top ball

    // Tube states: each tube is an ArrayList of color ints (0 = empty, or specific color IDs 1..7)
    private var tubes = ArrayList<ArrayList<Int>>()
    
    // Undo history: list of snapshot states (each state is ArrayList of ArrayList of Int, plus selectedTube)
    private data class StateSnapshot(val tubeStates: List<List<Int>>, val sel: Int)
    private val history = ArrayList<StateSnapshot>()

    private var isWon = false
    private var movesCount = 0

    // UI elements
    private val buttons = ButtonSet()
    private val tubeRects = ArrayList<RectF>()

    // Color palette for glowing balls
    private val ballColors = intArrayOf(
        0xFFFF3366.toInt(), // Pink / Red
        0xFFFF9933.toInt(), // Orange
        0xFFFFEE33.toInt(), // Yellow
        0xFF33CC66.toInt(), // Green
        0xFF00C2CB.toInt(), // Cyan / Teal
        0xFF3366FF.toInt(), // Blue
        0xFF9933FF.toInt()  // Purple
    )

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val tubeGlassPaint = Paint().apply { 
        color = 0x33FFFFFF.toInt() 
        style = Paint.Style.FILL 
    }
    private val tubeRimPaint = Paint().apply { 
        color = 0x88FFFFFF.toInt() 
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(3f)
        isAntiAlias = true
    }
    private val selectedGlowPaint = Paint().apply {
        color = 0x6600C2CB.toInt()
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(4f)
        isAntiAlias = true
    }
    private val ballStrokePaint = Paint().apply {
        color = 0x33000000.toInt()
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(2f)
        isAntiAlias = true
    }

    init {
        initLevel()
        setupUI()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        // Back button top-left
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        })
        // Undo button
        buttons.add(Button("Undo", 0xFF3D405B.toInt(), null) {
            undoMove()
        })
        // Restart button
        buttons.add(Button("Restart", 0xFF3D405B.toInt(), null) {
            initLevel()
        })
    }

    private fun initLevel() {
        // Level scaling: level 1-2: 4 colors (6 tubes), level 3-4: 5 colors (7 tubes), level 5-6: 6 colors (8 tubes), level 7+: 7 colors (9 tubes)
        numColors = when {
            level <= 2 -> 4
            level <= 4 -> 5
            level <= 6 -> 6
            else -> 7
        }
        capacity = 4
        selectedTube = -1
        isWon = false
        movesCount = 0
        history.clear()

        val totalTubes = numColors + 2 // 2 empty helper tubes

        // 1. Build solved state first
        val solvedTubes = ArrayList<ArrayList<Int>>()
        for (c in 0 until numColors) {
            val tube = ArrayList<Int>()
            for (i in 0 until capacity) {
                tube.add(c + 1) // color IDs 1..numColors
            }
            solvedTubes.add(tube)
        }
        // Add 2 empty tubes
        for (i in 0 until 2) {
            solvedTubes.add(ArrayList())
        }

        // 2. Shuffle via valid reverse pours to guarantee solvability
        tubes = deepCopyTubes(solvedTubes)
        val shuffleSteps = 30 + level * 10
        val rand = Random(System.currentTimeMillis())
        var stepsDone = 0
        
        while (stepsDone < shuffleSteps) {
            val srcIdx = rand.nextInt(totalTubes)
            if (tubes[srcIdx].isEmpty()) continue
            
            val tgtIdx = rand.nextInt(totalTubes)
            if (srcIdx == tgtIdx) continue
            
            val srcTube = tubes[srcIdx]
            val tgtTube = tubes[tgtIdx]
            if (tgtTube.size >= capacity) continue
            
            val topColor = srcTube.last()
            var count = 0
            for (i in srcTube.size - 1 downTo 0) {
                if (srcTube[i] == topColor) count++ else break
            }
            
            val space = capacity - tgtTube.size
            val moveCount = min(count, space)
            if (moveCount > 0 && (tgtTube.isEmpty() || tgtTube.last() == topColor)) {
                val moved = ArrayList<Int>()
                for (i in 0 until moveCount) {
                    moved.add(srcTube.removeAt(srcTube.size - 1))
                }
                for (i in moved.indices) {
                    tgtTube.add(moved[i])
                }
                stepsDone++
            }
        }

        if (checkVictory(tubes)) {
            initLevel()
        }
    }

    private fun deepCopyTubes(src: ArrayList<ArrayList<Int>>): ArrayList<ArrayList<Int>> {
        val copy = ArrayList<ArrayList<Int>>()
        for (tube in src) {
            copy.add(ArrayList(tube))
        }
        return copy
    }

    private fun saveState() {
        val snapshot = StateSnapshot(deepCopyTubes(tubes), selectedTube)
        history.add(snapshot)
        if (history.size > 20) {
            history.removeAt(0)
        }
    }

    private fun undoMove() {
        if (history.isNotEmpty()) {
            val last = history.removeAt(history.size - 1)
            tubes = deepCopyTubes(last.tubeStates as ArrayList<ArrayList<Int>>)
            selectedTube = last.sel
            isWon = false
            invalidate()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val dp12 = Ui.dp(12f)
        val dp42 = Ui.dp(42f)
        
        // Back button
        buttons.items[0].rect.set(dp12, dp12, dp12 + dp42, dp12 + dp42)
        // Undo button
        buttons.items[1].rect.set(dp12 + dp42 + dp12, dp12, dp12 + dp42 + dp12 + Ui.dp(70f), dp12 + dp42)
        // Restart button
        buttons.items[2].rect.set(dp12 + dp42 + dp12 + Ui.dp(70f) + dp12, dp12, dp12 + dp42 + dp12 + Ui.dp(70f) + dp12 + Ui.dp(85f), dp12 + dp42)

        // Compute layout for tubes
        tubeRects.clear()
        val totalTubes = tubes.size
        
        val cols = if (totalTubes <= 6) totalTubes else (totalTubes + 1) / 2
        val rows = if (totalTubes <= 6) 1 else 2

        val marginX = Ui.dp(24f)
        val availableW = w - marginX * 2
        val tubeW = min(availableW / cols * 0.7f, Ui.dp(56f))
        val tubeSpacing = (availableW - tubeW * cols) / maxOf(1, cols - 1)
        
        val startY = dp12 + dp42 + Ui.dp(40f)
        val availableH = h - startY - Ui.dp(80f)
        val tubeH = min(availableH / rows * 0.85f, Ui.dp(220f))
        val rowSpacing = if (rows > 1) (availableH - tubeH * rows) / (rows - 1) else 0f

        for (i in 0 until totalTubes) {
            val r = i / cols
            val c = i % cols
            val tx = marginX + c * (tubeW + tubeSpacing) + (availableW - (cols * tubeW + (cols - 1) * tubeSpacing)) / 2f
            val ty = startY + r * (tubeH + rowSpacing)
            tubeRects.add(RectF(tx, ty, tx + tubeW, ty + tubeH))
        }
    }

    override fun update(dt: Float) {
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (buttons.onTouch(e, app)) {
                return true
            }

            if (isWon) {
                level++
                initLevel()
                invalidate()
                return true
            }

            for (i in tubeRects.indices) {
                if (tubeRects[i].contains(x, y)) {
                    handleTubeTap(i)
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    private fun handleTubeTap(idx: Int) {
        if (isWon) return

        if (selectedTube == -1) {
            if (tubes[idx].isNotEmpty()) {
                selectedTube = idx
            }
        } else if (selectedTube == idx) {
            selectedTube = -1
        } else {
            val src = tubes[selectedTube]
            val tgt = tubes[idx]

            if (src.isEmpty()) {
                selectedTube = -1
                return
            }

            val topColor = src.last()
            var count = 0
            for (i in src.size - 1 downTo 0) {
                if (src[i] == topColor) count++ else break
            }

            val space = capacity - tgt.size
            val canAccept = tgt.isEmpty() || tgt.last() == topColor

            if (canAccept && space > 0) {
                val moveCount = min(count, space)
                if (moveCount > 0) {
                    saveState()
                    val movingBalls = ArrayList<Int>()
                    for (i in 0 until moveCount) {
                        movingBalls.add(src.removeAt(src.size - 1))
                    }
                    for (i in movingBalls.indices) {
                        tgt.add(movingBalls[i])
                    }
                    movesCount++
                    selectedTube = -1

                    if (checkVictory(tubes)) {
                        isWon = true
                        stopLoop()
                    }
                } else {
                    selectedTube = idx
                }
            } else {
                selectedTube = if (tgt.isNotEmpty()) idx else -1
            }
        }
    }

    private fun checkVictory(currentTubes: ArrayList<ArrayList<Int>>): Boolean {
        var completedTubes = 0
        for (tube in currentTubes) {
            if (tube.isEmpty()) continue
            if (tube.size < capacity) return false
            val firstColor = tube[0]
            for (ball in tube) {
                if (ball != firstColor) return false
            }
            completedTubes++
        }
        return completedTubes >= numColors
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        Ui.textCenter(c, "Tube Sort — Level $level", width / 2f, Ui.dp(32f), Ui.dp(20f), Ui.TEXT, true)
        Ui.textCenter(c, "Moves: $movesCount", width / 2f, Ui.dp(58f), Ui.dp(14f), Ui.MUTED, false)

        buttons.draw(c)

        for (i in tubeRects.indices) {
            val rect = tubeRects[i]
            val tube = tubes[i]
            val isSelected = (selectedTube == i)

            if (isSelected) {
                val glowRect = RectF(rect.left - Ui.dp(4f), rect.top - Ui.dp(12f), rect.right + Ui.dp(4f), rect.bottom + Ui.dp(2f))
                Ui.roundRect(c, glowRect, Ui.dp(12f), 0x3300C2CB.toInt())
                c.drawRoundRect(glowRect, Ui.dp(12f), Ui.dp(12f), selectedGlowPaint)
            }

            Ui.roundRect(c, rect, Ui.dp(10f), 0x22FFFFFF.toInt())
            c.drawRoundRect(rect, Ui.dp(10f), Ui.dp(10f), tubeRimPaint)

            val ballDiameter = rect.width() * 0.8f
            val ballRadius = ballDiameter / 2f
            val spacing = (rect.height() - Ui.dp(16f) - (capacity * ballDiameter)) / (capacity + 1)
            
            val startY = rect.bottom - Ui.dp(8f) - ballRadius

            for (bIdx in 0 until tube.size) {
                val colorId = tube[bIdx]
                val colorInt = ballColors[(colorId - 1) % ballColors.size]
                
                var ballCy = startY - bIdx * (ballDiameter + spacing)
                if (isSelected && bIdx == tube.size - 1) {
                    ballCy -= Ui.dp(28f)
                }

                val ballCx = rect.centerX()
                
                val ballPaint = Paint().apply { color = colorInt; style = Paint.Style.FILL; isAntiAlias = true }
                c.drawCircle(ballCx, ballCy, ballRadius, ballPaint)
                c.drawCircle(ballCx, ballCy, ballRadius, ballStrokePaint)

                val specPaint = Paint().apply { color = 0x55FFFFFF.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
                c.drawCircle(ballCx - ballRadius * 0.3f, ballCy - ballRadius * 0.3f, ballRadius * 0.25f, specPaint)
            }
        }

        if (isWon) {
            val overlayRect = RectF(width * 0.1f, height * 0.3f, width * 0.9f, height * 0.7f)
            Ui.roundRect(c, overlayRect, Ui.dp(20f), Ui.CARD)
            
            Ui.textCenter(c, "🎉 Level $level Completed!", width / 2f, overlayRect.top + Ui.dp(50f), Ui.dp(24f), Ui.ACCENT, true)
            Ui.textCenter(c, "Fantastic sorting in $movesCount moves!", width / 2f, overlayRect.top + Ui.dp(95f), Ui.dp(15f), Ui.TEXT, false)
            Ui.textCenter(c, "Tap anywhere for Next Level", width / 2f, overlayRect.bottom - Ui.dp(50f), Ui.dp(14f), Ui.MUTED, true)
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
