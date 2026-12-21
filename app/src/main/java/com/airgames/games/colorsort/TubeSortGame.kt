// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.colorsort

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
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

    // JuiceKit & Stats
    private val floatingTexts = FloatingTextPool(24)
    private val hitStop = HitStop()
    private val liftSpring = SpringValue(0f, stiffness = 360f, damping = 16f)
    private val pourSpring = SpringValue(1f, stiffness = 320f, damping = 15f)
    private val winSpring = SpringValue(0.85f, stiffness = 280f, damping = 14f)
    private var lastPouredTube = -1
    private var roundStartMs = System.currentTimeMillis()
    private var resultRecorded = false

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
    private val ballPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val specPaint = Paint().apply { color = 0x55FFFFFF.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val glowRect = RectF()
    private val overlayRect = RectF()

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
        // Level & Progression.difficulty scaling
        val baseColors = when {
            level <= 2 -> 4
            level <= 4 -> 5
            level <= 6 -> 6
            else -> 7
        }
        val diffOffset = when (Progression.difficulty) {
            0 -> -1
            2 -> 1
            3 -> 2
            else -> 0
        }
        numColors = (baseColors + diffOffset).coerceIn(3, 7)
        capacity = 4
        selectedTube = -1
        isWon = false
        movesCount = 0
        history.clear()
        hitStop.reset()
        floatingTexts.clear()
        liftSpring.snap(0f)
        pourSpring.snap(1f)
        winSpring.snap(0.85f)
        lastPouredTube = -1
        roundStartMs = System.currentTimeMillis()
        resultRecorded = false
        SoundEngine.setIntensity(0.25f)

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

        // 2. Shuffle balls across tubes using Random.Default (bounded attempts, no recursion)
        val shuffleSteps = when (Progression.difficulty) {
            0 -> 20 + level * 8
            2 -> 45 + level * 12
            3 -> 60 + level * 15
            else -> 30 + level * 10
        }
        val rand = Random.Default

        for (attempt in 0 until 25) {
            tubes = deepCopyTubes(solvedTubes)
            var stepsDone = 0
            var guard = 0
            val maxGuard = shuffleSteps * 6

            while (stepsDone < shuffleSteps && guard < maxGuard) {
                guard++
                val srcIdx = rand.nextInt(totalTubes)
                val srcTube = tubes[srcIdx]
                if (srcTube.isEmpty()) continue

                val tgtIdx = rand.nextInt(totalTubes)
                if (srcIdx == tgtIdx) continue
                val tgtTube = tubes[tgtIdx]
                val space = capacity - tgtTube.size
                if (space <= 0) continue

                val topColor = srcTube.last()
                var topRun = 0
                for (i in srcTube.size - 1 downTo 0) {
                    if (srcTube[i] == topColor) topRun++ else break
                }

                val maxMove = min(topRun, space)
                val moveCount = if (maxMove > 1) rand.nextInt(1, maxMove + 1) else 1
                for (i in 0 until moveCount) {
                    tgtTube.add(srcTube.removeAt(srcTube.size - 1))
                }
                stepsDone++
            }

            // Repack any balls in helper tubes back into the first numColors tubes so 2 helper tubes start empty
            for (hIdx in numColors until totalTubes) {
                val helper = tubes[hIdx]
                while (helper.isNotEmpty()) {
                    var placed = false
                    for (tIdx in 0 until numColors) {
                        if (tubes[tIdx].size < capacity) {
                            tubes[tIdx].add(helper.removeAt(helper.size - 1))
                            placed = true
                            break
                        }
                    }
                    if (!placed) break
                }
            }

            if (!checkVictory(tubes)) {
                break
            }
        }

        // Guaranteed non-solved fallback if all bounded attempts still yielded a solved board
        if (checkVictory(tubes) && numColors >= 2 && tubes[0].size == capacity && tubes[1].size == capacity) {
            val tmp = tubes[0][capacity - 1]
            tubes[0][capacity - 1] = tubes[1][capacity - 1]
            tubes[1][capacity - 1] = tmp
        }
        if (width > 0 && height > 0) {
            layout(width, height)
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
            liftSpring.snap(if (selectedTube != -1) 1f else 0f)
            SoundEngine.tap()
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
        floatingTexts.update(dt)
        liftSpring.update(dt)
        pourSpring.update(dt)
        if (isWon) winSpring.update(dt)
        hitStop.update(dt)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) {
            return true
        }

        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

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

    private fun isTubeComplete(tube: List<Int>): Boolean {
        if (tube.size < capacity) return false
        val first = tube[0]
        for (b in tube) if (b != first) return false
        return true
    }

    private fun countCompletedTubes(): Int {
        var count = 0
        for (t in tubes) if (isTubeComplete(t)) count++
        return count
    }

    private fun handleTubeTap(idx: Int) {
        if (isWon) return

        if (selectedTube == -1) {
            if (tubes[idx].isNotEmpty()) {
                selectedTube = idx
                liftSpring.snap(0f)
                liftSpring.target = 1f
                liftSpring.impulse(3.5f)
                SoundEngine.click()
                SoundEngine.haptic(app, heavy = false)
            }
        } else if (selectedTube == idx) {
            selectedTube = -1
            liftSpring.target = 0f
            SoundEngine.tap()
        } else {
            val src = tubes[selectedTube]
            val tgt = tubes[idx]

            if (src.isEmpty()) {
                selectedTube = -1
                liftSpring.target = 0f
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
                    liftSpring.snap(0f)
                    lastPouredTube = idx
                    pourSpring.value = 1.18f
                    pourSpring.impulse(2.4f)

                    val completedCount = countCompletedTubes()
                    SoundEngine.setIntensity((0.25f + completedCount.toFloat() / numColors * 0.75f).coerceIn(0.25f, 1f))
                    val tgtDone = isTubeComplete(tgt)
                    val tRect = tubeRects.getOrNull(idx)

                    if (tgtDone) {
                        hitStop.trigger(0.055f)
                        SoundEngine.perfect(completedCount)
                        SoundEngine.haptic(app, heavy = true)
                        if (tRect != null) {
                            floatingTexts.spawn(
                                tRect.centerX(),
                                tRect.top - Ui.dp(10f),
                                "SORTED! ★",
                                ballColors[(topColor - 1) % ballColors.size],
                                1.2f,
                                0.9f
                            )
                        }
                    } else {
                        SoundEngine.clink()
                        SoundEngine.haptic(app, heavy = false)
                        if (tRect != null && moveCount > 1) {
                            floatingTexts.spawn(
                                tRect.centerX(),
                                tRect.top - Ui.dp(6f),
                                "+$moveCount",
                                0xFFFFFFFF.toInt(),
                                0.95f,
                                0.65f
                            )
                        }
                    }

                    if (checkVictory(tubes)) {
                        isWon = true
                        winSpring.value = 0.75f
                        winSpring.target = 1f
                        winSpring.impulse(2.5f)
                        hitStop.trigger(0.085f)
                        SoundEngine.win()
                        SoundEngine.cheer()
                        SoundEngine.haptic(app, heavy = true)
                        floatingTexts.spawn(width / 2f, height * 0.25f, "LEVEL $level CLEAR!", 0xFFFFD166.toInt(), 1.4f, 1.1f)
                        if (!resultRecorded) {
                            resultRecorded = true
                            val parMoves = numColors * 4
                            val efficiency = (parMoves - movesCount).coerceAtLeast(0) * 15
                            val score = (level * 120 + numColors * 40 + efficiency).coerceAtLeast(100)
                            val durationSec = ((System.currentTimeMillis() - roundStartMs) / 1000L).coerceAtLeast(1L)
                            GameStats.recordResult(
                                gameId = INFO.id,
                                score = score,
                                won = true,
                                durationSec = durationSec,
                                difficulty = Progression.difficulty,
                                category = INFO.category
                            )
                            Progression.awardGame(score, bonusCoins = level * 5)
                        }
                    }
                } else {
                    selectedTube = idx
                    liftSpring.snap(0f)
                    liftSpring.target = 1f
                    SoundEngine.click()
                }
            } else {
                if (tgt.isNotEmpty()) {
                    selectedTube = idx
                    liftSpring.snap(0f)
                    liftSpring.target = 1f
                    liftSpring.impulse(3.5f)
                    SoundEngine.click()
                } else {
                    selectedTube = -1
                    liftSpring.target = 0f
                    SoundEngine.hit()
                    SoundEngine.haptic(app, heavy = false)
                }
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
        Ui.textCenter(c, "Moves: $movesCount · ${Progression.diffName}", width / 2f, Ui.dp(58f), Ui.dp(14f), Ui.MUTED, false)

        buttons.draw(c)

        for (i in tubeRects.indices) {
            val rect = tubeRects[i]
            val tube = tubes[i]
            val isSelected = (selectedTube == i)
            val pScale = if (i == lastPouredTube) pourSpring.value.coerceIn(0.9f, 1.25f) else 1f

            c.save()
            if (pScale != 1f) {
                c.scale(pScale, pScale, rect.centerX(), rect.bottom)
            }

            if (isSelected) {
                glowRect.set(rect.left - Ui.dp(4f), rect.top - Ui.dp(12f), rect.right + Ui.dp(4f), rect.bottom + Ui.dp(2f))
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
                    ballCy -= Ui.dp(28f) * liftSpring.value.coerceIn(0f, 1.3f)
                }

                val ballCx = rect.centerX()
                
                ballPaint.color = colorInt
                c.drawCircle(ballCx, ballCy, ballRadius, ballPaint)
                c.drawCircle(ballCx, ballCy, ballRadius, ballStrokePaint)

                c.drawCircle(ballCx - ballRadius * 0.3f, ballCy - ballRadius * 0.3f, ballRadius * 0.25f, specPaint)
            }
            c.restore()
        }

        floatingTexts.draw(c, Ui.dp(18f))

        if (isWon) {
            overlayRect.set(width * 0.1f, height * 0.3f, width * 0.9f, height * 0.7f)
            val wScale = winSpring.value.coerceIn(0.6f, 1.25f)
            c.save()
            c.scale(wScale, wScale, overlayRect.centerX(), overlayRect.centerY())
            Ui.roundRect(c, overlayRect, Ui.dp(20f), Ui.CARD)
            
            Ui.textCenter(c, "🎉 Level $level Completed!", width / 2f, overlayRect.top + Ui.dp(50f), Ui.dp(24f), Ui.ACCENT, true)
            Ui.textCenter(c, "Fantastic sorting in $movesCount moves!", width / 2f, overlayRect.top + Ui.dp(95f), Ui.dp(15f), Ui.TEXT, false)
            Ui.textCenter(c, "Tap anywhere for Next Level", width / 2f, overlayRect.bottom - Ui.dp(50f), Ui.dp(14f), Ui.MUTED, true)
            c.restore()
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
