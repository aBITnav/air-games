// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.mastermind

import android.graphics.Canvas
import android.graphics.Paint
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

class CodeBreakerGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "mastermind",
            name = "Code Breaker",
            tagline = "Crack the 4-color code",
            color = 0xFF9D4EDD.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> CodeBreakerGame(app, session) }
    }

    // 6 colors for pegs
    private val pegColors = intArrayOf(
        0xFFEF476F.toInt(), // Red/Pink
        0xFFFFD166.toInt(), // Yellow
        0xFF06D6A0.toInt(), // Green
        0xFF118AB2.toInt(), // Blue
        0xFF9D4EDD.toInt(), // Purple
        0xFFF77F00.toInt()  // Orange
    )

    // Secret code: array of 4 indices (0..5)
    private val secretCode = IntArray(4)

    // Up to 8 guess rows. Each row has 4 color indices (-1 if empty)
    private val guesses = Array(8) { IntArray(4) { -1 } }
    private val feedbackExact = IntArray(8) { -1 }
    private val feedbackNear = IntArray(8) { -1 }

    private var currentRow = 0
    private var currentCol = 0

    private var gameOver = false
    private var won = false
    private var bestMoves = 99

    private val buttons = ButtonSet()
    private val backButton = Button("‹", 0x33FFFFFF.toInt()) { app.back() }
    private val submitButton = Button("Submit", 0xFF06D6A0.toInt()) { submitGuess() }
    private val undoButton = Button("Undo", 0xFFEF476F.toInt()) { undoPeg() }
    private val restartButton = Button("Play Again", 0xFF9D4EDD.toInt()) { initNewGame() }

    private val colorPaletteButtons = Array(6) { i ->
        Button("", pegColors[i]) { selectColor(i) }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectF = RectF()

    init {
        loadBestScore()
        initNewGame()
        startLoop()
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", 0)
        bestMoves = prefs.getInt("mastermind_best_moves", 99)
    }

    private fun saveBestScore() {
        if (won && (currentRow + 1) < bestMoves) {
            bestMoves = currentRow + 1
            val prefs = app.context.getSharedPreferences("airgames_scores", 0)
            prefs.edit().putInt("mastermind_best_moves", bestMoves).apply()
        }
    }

    private fun initNewGame() {
        for (i in 0..3) {
            secretCode[i] = Random.nextInt(6)
        }
        for (r in 0..7) {
            for (c in 0..3) {
                guesses[r][c] = -1
            }
            feedbackExact[r] = -1
            feedbackNear[r] = -1
        }
        currentRow = 0
        currentCol = 0
        gameOver = false
        won = false
    }

    private fun selectColor(colorIdx: Int) {
        if (gameOver) return
        if (currentCol < 4) {
            guesses[currentRow][currentCol] = colorIdx
            currentCol++
        }
    }

    private fun undoPeg() {
        if (gameOver) return
        if (currentCol > 0) {
            currentCol--
            guesses[currentRow][currentCol] = -1
        }
    }

    private fun submitGuess() {
        if (gameOver) return
        if (currentCol < 4) return // Not full row

        var exact = 0
        var near = 0

        val secretMatched = BooleanArray(4)
        val guessMatched = BooleanArray(4)

        // 1. Check exact matches (Green)
        for (i in 0..3) {
            if (guesses[currentRow][i] == secretCode[i]) {
                exact++
                secretMatched[i] = true
                guessMatched[i] = true
            }
        }

        // 2. Check color matches (Amber)
        for (i in 0..3) {
            if (guessMatched[i]) continue
            for (j in 0..3) {
                if (!secretMatched[j] && guesses[currentRow][i] == secretCode[j]) {
                    near++
                    secretMatched[j] = true
                    break
                }
            }
        }

        feedbackExact[currentRow] = exact
        feedbackNear[currentRow] = near

        if (exact == 4) {
            won = true
            gameOver = true
            saveBestScore()
            stopLoop()
            return
        }

        currentRow++
        currentCol = 0

        if (currentRow >= 8) {
            gameOver = true
            stopLoop()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        buttons.clear()

        // Top back button
        backButton.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        buttons.add(backButton)

        if (gameOver) {
            restartButton.rect.set(
                w / 2f - Ui.dp(80f),
                h - Ui.dp(90f),
                w / 2f + Ui.dp(80f),
                h - Ui.dp(40f)
            )
            buttons.add(restartButton)
            return
        }

        // Bottom palette buttons (6 colors + Undo + Submit)
        val bottomY = h - Ui.dp(110f)
        val btnSize = Ui.dp(42f)
        val spacing = Ui.dp(8f)
        val totalPaletteW = 6 * btnSize + 5 * spacing
        val startX = (w - totalPaletteW) / 2f

        for (i in 0..5) {
            colorPaletteButtons[i].rect.set(
                startX + i * (btnSize + spacing),
                bottomY,
                startX + i * (btnSize + spacing) + btnSize,
                bottomY + btnSize
            )
            buttons.add(colorPaletteButtons[i])
        }

        // Undo & Submit buttons below palette
        val actionY = bottomY + btnSize + Ui.dp(12f)
        val actionW = Ui.dp(100f)
        val actionH = Ui.dp(40f)
        val actionSpacing = Ui.dp(16f)

        val totalActionW = 2 * actionW + actionSpacing
        val actionStartX = (w - totalActionW) / 2f

        undoButton.rect.set(
            actionStartX,
            actionY,
            actionStartX + actionW,
            actionY + actionH
        )
        buttons.add(undoButton)

        submitButton.rect.set(
            actionStartX + actionW + actionSpacing,
            actionY,
            actionStartX + actionW + actionSpacing + actionW,
            actionY + actionH
        )
        buttons.add(submitButton)
    }

    override fun draw(c: Canvas) {
        // Background
        paint.color = Ui.BG
        paint.style = Paint.Style.FILL
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        // Title & Best Score
        Ui.textCenter(c, "Code Breaker", width / 2f, Ui.dp(30f), Ui.dp(20f), Ui.TEXT, true)
        val bestStr = if (bestMoves == 99) "Best: --" else "Best: $bestMoves moves"
        Ui.textCenter(c, bestStr, width / 2f, Ui.dp(54f), Ui.dp(13f), Ui.MUTED, false)

        // Draw Guess Rows (8 rows)
        val startY = Ui.dp(76f)
        val rowH = Ui.dp(36f)
        val pegR = Ui.dp(14f)
        val rowW = Ui.dp(280f)
        val rowStartX = (width - rowW) / 2f

        for (r in 0..7) {
            val ry = startY + r * (rowH + Ui.dp(4f))

            // Row background card
            rectF.set(rowStartX, ry, rowStartX + rowW, ry + rowH)
            val cardColor = if (r == currentRow && !gameOver) Ui.CARD2 else Ui.CARD
            Ui.roundRect(c, rectF, Ui.dp(8f), cardColor)

            // Row number / indicator
            Ui.textCenter(c, "${r + 1}", rowStartX + Ui.dp(16f), ry + rowH / 2f, Ui.dp(12f), Ui.MUTED, true)

            // 4 Guess Peg slots
            val slotsStartX = rowStartX + Ui.dp(38f)
            val slotSpacing = Ui.dp(40f)

            for (col in 0..3) {
                val cx = slotsStartX + col * slotSpacing + pegR
                val cy = ry + rowH / 2f

                paint.style = Paint.Style.FILL
                val colorIdx = guesses[r][col]
                if (colorIdx != -1) {
                    paint.color = pegColors[colorIdx]
                    c.drawCircle(cx, cy, pegR, paint)
                    // Highlight gloss
                    paint.color = 0x44FFFFFF.toInt()
                    c.drawCircle(cx - Ui.dp(4f), cy - Ui.dp(4f), Ui.dp(3f), paint)
                } else {
                    paint.color = 0x15FFFFFF.toInt()
                    c.drawCircle(cx, cy, pegR, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = Ui.dp(1.5f)
                    paint.color = 0x33FFFFFF.toInt()
                    c.drawCircle(cx, cy, pegR, paint)
                }
            }

            // Feedback pegs area (4 small pegs on the right)
            val fbStartX = rowStartX + rowW - Ui.dp(74f)
            val exact = feedbackExact[r]
            val near = feedbackNear[r]

            if (exact != -1) {
                var fIdx = 0
                val smallR = Ui.dp(4.5f)
                val fSpacing = Ui.dp(16f)

                // Exact (Green)
                for (i in 0 until exact) {
                    val fx = fbStartX + (fIdx % 2) * fSpacing + smallR
                    val fy = ry + rowH / 2f + if (fIdx < 2) -Ui.dp(6f) else Ui.dp(6f)
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFF06D6A0.toInt()
                    c.drawCircle(fx, fy, smallR, paint)
                    fIdx++
                }
                // Near (Amber)
                for (i in 0 until near) {
                    val fx = fbStartX + (fIdx % 2) * fSpacing + smallR
                    val fy = ry + rowH / 2f + if (fIdx < 2) -Ui.dp(6f) else Ui.dp(6f)
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFFFFD166.toInt()
                    c.drawCircle(fx, fy, smallR, paint)
                    fIdx++
                }
                // Empty feedback slots
                while (fIdx < 4) {
                    val fx = fbStartX + (fIdx % 2) * fSpacing + smallR
                    val fy = ry + rowH / 2f + if (fIdx < 2) -Ui.dp(6f) else Ui.dp(6f)
                    paint.style = Paint.Style.FILL
                    paint.color = 0x15FFFFFF.toInt()
                    c.drawCircle(fx, fy, smallR, paint)
                    fIdx++
                }
            }
        }

        // Secret Code Reveal Bar at top or when game over
        val revealY = startY + 8 * (rowH + Ui.dp(4f)) + Ui.dp(12f)
        rectF.set(rowStartX, revealY, rowStartX + rowW, revealY + Ui.dp(44f))
        Ui.roundRect(c, rectF, Ui.dp(8f), Ui.CARD)

        Ui.textLeft(c, "Secret:", rowStartX + Ui.dp(16f), revealY + Ui.dp(22f), Ui.dp(13f), Ui.MUTED, true)

        val codeStartX = rowStartX + Ui.dp(78f)
        val codeSpacing = Ui.dp(40f)
        val codeR = Ui.dp(13f)

        for (i in 0..3) {
            val cx = codeStartX + i * codeSpacing + codeR
            val cy = revealY + Ui.dp(22f)
            paint.style = Paint.Style.FILL
            if (gameOver) {
                paint.color = pegColors[secretCode[i]]
                c.drawCircle(cx, cy, codeR, paint)
                // Gloss
                paint.color = 0x44FFFFFF.toInt()
                c.drawCircle(cx - Ui.dp(3f), cy - Ui.dp(3f), Ui.dp(2.5f), paint)
            } else {
                paint.color = 0xFF333333.toInt()
                c.drawCircle(cx, cy, codeR, paint)
                Ui.textCenter(c, "?", cx, cy, Ui.dp(14f), Ui.MUTED, true)
            }
        }

        // Game Over Banner / Message
        if (gameOver) {
            val msg = if (won) "You cracked the code in ${currentRow} moves!" else "Game Over! Code not cracked."
            val msgColor = if (won) 0xFF06D6A0.toInt() else 0xFFEF476F.toInt()
            Ui.textCenter(c, msg, width / 2f, height - Ui.dp(140f), Ui.dp(15f), msgColor, true)
            buttons.draw(c)
        } else {
            // Draw Color Palette Buttons
            val btnSize = Ui.dp(42f)
            for (i in 0..5) {
                val b = colorPaletteButtons[i]
                Ui.roundRect(c, b.rect, Ui.dp(21f), pegColors[i])
                // Inner gloss
                paint.style = Paint.Style.FILL
                paint.color = 0x33FFFFFF.toInt()
                c.drawCircle(b.rect.centerX() - Ui.dp(4f), b.rect.centerY() - Ui.dp(4f), Ui.dp(5f), paint)
            }

            // Draw Undo & Submit buttons
            undoButton.draw(c)
            submitButton.draw(c)
        }

        // Draw back button
        backButton.draw(c)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) {
            invalidate()
            return true
        }
        return super.onTouch(e)
    }

    override fun update(dt: Float) {
        // No real-time updates needed for Code Breaker
    }
}
