// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.simonsays

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.min
import kotlin.random.Random

class PatternPulseGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "simonsays",
            name = "Pattern Pulse",
            tagline = "Repeat the glowing sequence",
            color = 0xFF00F5D4.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> PatternPulseGame(app, session) }

        const val PAD_EMERALD = 0
        const val PAD_RED = 1
        const val PAD_BLUE = 2
        const val PAD_AMBER = 3

        const val STATE_READY = 0
        const val STATE_PLAYBACK = 1
        const val STATE_PLAYER_TURN = 2
        const val STATE_CORRECT_STEP = 3
        const val STATE_GAME_OVER = 4

        val PAD_COLORS = intArrayOf(
            0xFF06D6A0.toInt(), // Emerald
            0xFFFF5C8A.toInt(), // Coral Red
            0xFF4F8CFF.toInt(), // Sapphire Blue
            0xFFFFD166.toInt()  // Amber Gold
        )

        val PAD_GLOW_COLORS = intArrayOf(
            0xFF50F6C9.toInt(),
            0xFFFF8FA3.toInt(),
            0xFF85B1FF.toInt(),
            0xFFFFE39F.toInt()
        )
    }

    private var level = 1
    private var bestLevel = 1
    private var state = STATE_READY

    private val sequence = IntArray(100) { 0 }
    private var seqLength = 0
    private var playbackIndex = 0
    private var playerInputIndex = 0

    private var flashTimer = 0f
    private val flashDuration = 0.4f
    private val flashPause = 0.25f
    private var isFlashingSequence = false
    private var activeFlashPad = -1

    private var playerFlashTimer = 0f
    private var playerActivePad = -1

    private var statusMessage = "Tap Start Game"
    private var gameOver = false

    private val padRects = Array(4) { RectF() }
    private val backButton = Button("‹", Ui.CARD2) { app.back() }
    private val startOrRetryButton = Button("Start Game", Ui.ACCENT) { startGame() }
    private val buttons = ButtonSet()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        buttons.add(backButton)
        buttons.add(startOrRetryButton)
        loadBestLevel()
        stopLoop() // start only when playing / animating
    }

    private fun loadBestLevel() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestLevel = prefs.getInt("simonsays_best_level", 1)
    }

    private fun saveBestLevel(lvl: Int) {
        if (lvl > bestLevel) {
            bestLevel = lvl
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("simonsays_best_level", bestLevel).apply()
        }
    }

    private fun startGame() {
        level = 1
        seqLength = 0
        gameOver = false
        startOrRetryButton.visible = false
        nextLevel()
    }

    private fun nextLevel() {
        statusMessage = "Watch sequence…"
        state = STATE_PLAYBACK
        playbackIndex = 0
        playerInputIndex = 0
        
        // Add one random step to sequence
        if (seqLength < sequence.size) {
            sequence[seqLength] = Random.nextInt(4)
            seqLength++
        }

        flashTimer = 0f
        isFlashingSequence = true
        activeFlashPad = -1
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backButton.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))

        // Center 2x2 grid
        val boardSize = min(w.toFloat() * 0.8f, h.toFloat() * 0.55f)
        val left = (w - boardSize) / 2f
        val top = h * 0.32f
        val padW = (boardSize - Ui.dp(16f)) / 2f
        val padH = padW

        padRects[PAD_EMERALD].set(left, top, left + padW, top + padH)
        padRects[PAD_RED].set(left + padW + Ui.dp(16f), top, left + boardSize, top + padH)
        padRects[PAD_BLUE].set(left, top + padH + Ui.dp(16f), left + padW, top + boardSize)
        padRects[PAD_AMBER].set(left + padW + Ui.dp(16f), top + padH + Ui.dp(16f), left + boardSize, top + boardSize)

        startOrRetryButton.rect.set(
            (w - Ui.dp(180f)) / 2f,
            top + boardSize + Ui.dp(24f),
            (w + Ui.dp(180f)) / 2f,
            top + boardSize + Ui.dp(68f)
        )
    }

    override fun update(dt: Float) {
        if (destroyed) return

        if (state == STATE_PLAYBACK && isFlashingSequence) {
            flashTimer += dt
            // Speed up slightly as level increases
            val currentPause = flashPause * maxOf(0.5f, 1f - (level - 1) * 0.03f)
            val currentDuration = flashDuration * maxOf(0.5f, 1f - (level - 1) * 0.03f)

            if (activeFlashPad == -1) {
                if (flashTimer >= currentPause) {
                    if (playbackIndex < seqLength) {
                        activeFlashPad = sequence[playbackIndex]
                        flashTimer = 0f
                    } else {
                        isFlashingSequence = false
                        state = STATE_PLAYER_TURN
                        statusMessage = "Your turn!"
                        playbackIndex = 0
                        stopLoop()
                    }
                }
            } else {
                if (flashTimer >= currentDuration) {
                    activeFlashPad = -1
                    flashTimer = 0f
                    playbackIndex++
                }
            }
        }

        if (playerActivePad != -1) {
            playerFlashTimer += dt
            if (playerFlashTimer >= 0.2f) {
                playerActivePad = -1
                if (state != STATE_PLAYER_TURN && state != STATE_GAME_OVER) {
                    stopLoop()
                }
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (gameOver || state != STATE_PLAYER_TURN) return false

        if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) {
            val x = e.x
            val y = e.y
            for (i in 0 until 4) {
                if (padRects[i].contains(x, y)) {
                    if (e.action == MotionEvent.ACTION_DOWN) {
                        handlePlayerPadPress(i)
                    }
                    return true
                }
            }
        }
        return true
    }

    private fun handlePlayerPadPress(pad: Int) {
        playerActivePad = pad
        playerFlashTimer = 0f
        startLoop()

        if (pad == sequence[playerInputIndex]) {
            playerInputIndex++
            if (playerInputIndex >= seqLength) {
                // Level completed!
                saveBestLevel(level)
                statusMessage = "Great! Level $level Complete"
                state = STATE_CORRECT_STEP
                level++
                post(700L) {
                    if (!destroyed) {
                        nextLevel()
                    }
                }
            }
        } else {
            // Game Over
            gameOver = true
            state = STATE_GAME_OVER
            statusMessage = "Wrong! Game Over"
            saveBestLevel(level)
            startOrRetryButton.label = "Play Again"
            startOrRetryButton.visible = true
            startLoop()
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Top info header
        Ui.textCenter(c, "PATTERN PULSE", width / 2f, Ui.dp(36f), Ui.dp(22f), Ui.TEXT, true)
        Ui.textCenter(c, statusMessage, width / 2f, Ui.dp(68f), Ui.dp(15f), Ui.ACCENT, false)

        // Level & Best badges
        Ui.textLeft(c, "Level: $level", Ui.dp(20f), Ui.dp(100f), Ui.dp(14f), Ui.MUTED, false)
        val bestText = "Best: $bestLevel"
        val tempPaint = Paint().apply { textSize = Ui.dp(14f) }
        val bestW = tempPaint.measureText(bestText)
        Ui.textLeft(c, bestText, width - Ui.dp(20f) - bestW, Ui.dp(100f), Ui.dp(14f), Ui.MUTED, false)

        // Draw 4 Arcade Pads
        for (i in 0 until 4) {
            val rect = padRects[i]
            val isLit = (activeFlashPad == i) || (playerActivePad == i)
            val baseColor = PAD_COLORS[i]
            val drawColor = if (isLit) PAD_GLOW_COLORS[i] else baseColor

            Ui.roundRect(c, rect, Ui.dp(20f), drawColor)

            // Inner glowing border / highlight
            strokePaint.color = 0x40FFFFFF.toInt()
            strokePaint.strokeWidth = Ui.dp(3f)
            c.drawRoundRect(rect, Ui.dp(20f), Ui.dp(20f), strokePaint)
        }

        // Center hub badge
        val centerX = width / 2f
        val centerY = (padRects[0].bottom + padRects[2].top) / 2f
        val hubRadius = Ui.dp(36f)

        fillPaint.color = Ui.CARD
        c.drawCircle(centerX, centerY, hubRadius, fillPaint)

        strokePaint.color = Ui.CARD2
        strokePaint.strokeWidth = Ui.dp(4f)
        c.drawCircle(centerX, centerY, hubRadius, strokePaint)

        val hubText = if (state == STATE_PLAYBACK) "WATCH" else if (state == STATE_PLAYER_TURN) "$playerInputIndex/$seqLength" else "$level"
        Ui.textCenter(c, hubText, centerX, centerY, Ui.dp(16f), Ui.TEXT, true)

        buttons.draw(c)
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
