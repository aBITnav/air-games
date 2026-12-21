// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.sudoku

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

class SudokuGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "sudoku",
            name = "Sudoku",
            tagline = "Classic 9×9 logic puzzle",
            color = 0xFF2B2D42.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> SudokuGame(app, session) }
    }

    // Board state: 0 = empty, 1..9 = digit
    private val solutionBoard = IntArray(81)
    private val puzzleBoard = IntArray(81)
    private val initialBoard = BooleanArray(81) // true if given clue

    private var selectedCell = -1 // 0..80, -1 = none
    private var isMedium = false // false = Easy (32 blanks), true = Medium (44 blanks)
    private var isCompleted = false
    private var timerSeconds = 0f

    // UI elements
    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val cellRects = Array(81) { RectF() }
    private val keypadRects = Array(10) { RectF() } // 1..9 digits, 9 = Erase

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val cellGivenPaint = Paint().apply { color = Ui.CARD2; style = Paint.Style.FILL }
    private val cellUserPaint = Paint().apply { color = 0xFF202235.toInt(); style = Paint.Style.FILL }
    private val cellSelectedPaint = Paint().apply { color = 0xFF3D405B.toInt(); style = Paint.Style.FILL }
    private val cellHighlightPaint = Paint().apply { color = 0xFF2A2E48.toInt(); style = Paint.Style.FILL }
    private val cellConflictPaint = Paint().apply { color = 0xFF4A252A.toInt(); style = Paint.Style.FILL }

    private val gridFinePaint = Paint().apply {
        color = 0xFF3E3B5C.toInt()
        strokeWidth = Ui.dp(1f)
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val gridThickPaint = Paint().apply {
        color = 0xFF8D99AE.toInt()
        strokeWidth = Ui.dp(3f)
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val borderPaint = Paint().apply {
        color = 0xFFEDF2F4.toInt()
        strokeWidth = Ui.dp(4f)
        style = Paint.Style.STROKE
        isAntiAlias = true
    }

    private val textGiven = Paint().apply {
        color = 0xFFEDF2F4.toInt()
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }
    private val textUser = Paint().apply {
        color = 0xFF8AB4F8.toInt()
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }
    private val textConflict = Paint().apply {
        color = 0xFFFF6B6B.toInt()
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }

    init {
        generateNewPuzzle()
        setupUI()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        // Back button top-left
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })

        // Difficulty toggle chip top-right
        val diffLabel = if (isMedium) "Medium (44)" else "Easy (32)"
        buttons.add(Button(diffLabel, Ui.CARD2, null) {
            isMedium = !isMedium
            generateNewPuzzle()
            setupUI()
        }.apply {
            // Will be positioned in layout()
        })

        // New Game button top-right
        buttons.add(Button("New", Ui.ACCENT, null) {
            generateNewPuzzle()
        }.apply {
            // Will be positioned in layout()
        })
    }

    private fun generateNewPuzzle() {
        timerSeconds = 0f
        isCompleted = false
        selectedCell = -1

        // Base valid solved Sudoku template
        val base = intArrayOf(
            5,3,4,6,7,8,9,1,2,
            6,7,2,1,9,5,3,4,8,
            1,9,8,3,4,2,5,6,7,
            8,5,9,7,6,1,4,2,3,
            4,2,6,8,5,3,7,9,1,
            7,1,3,9,2,4,8,5,6,
            9,6,1,5,3,7,2,8,4,
            2,8,7,4,1,9,6,3,5,
            3,4,5,2,8,6,1,7,9
        )

        // Apply digit permutation
        val digitMap = IntArray(10)
        val digits = (1..9).shuffled(Random(System.currentTimeMillis()))
        for (i in 1..9) digitMap[i] = digits[i - 1]

        for (i in 0 until 81) {
            solutionBoard[i] = digitMap[base[i]]
        }

        System.arraycopy(solutionBoard, 0, puzzleBoard, 0, 81)
        for (i in 0 until 81) initialBoard[i] = true

        val blanks = if (isMedium) 44 else 32
        val indices = (0 until 81).shuffled(Random(System.currentTimeMillis()))
        var removed = 0
        for (idx in indices) {
            if (removed >= blanks) break
            puzzleBoard[idx] = 0
            initialBoard[idx] = false
            removed++
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return

        val topY = Ui.dp(12f)
        val btnH = Ui.dp(42f)
        val rightX = w - Ui.dp(12f)

        val newBtnW = Ui.dp(64f)
        val diffBtnW = Ui.dp(120f)

        if (buttons.items.size >= 3) {
            buttons.items[2].rect.set(rightX - newBtnW, topY, rightX, topY + btnH)
            buttons.items[1].rect.set(rightX - newBtnW - Ui.dp(8f) - diffBtnW, topY, rightX - newBtnW - Ui.dp(8f), topY + btnH)
        }

        val margin = Ui.dp(16f)
        val availableW = w - margin * 2
        val availableH = h - topY - btnH - Ui.dp(160f)
        val boardSize = min(availableW, availableH).coerceAtLeast(Ui.dp(240f))

        val boardLeft = (w - boardSize) / 2f
        val boardTop = topY + btnH + Ui.dp(16f)
        boardRect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)

        val cellSize = boardSize / 9f
        for (r in 0 until 9) {
            for (c in 0 until 9) {
                val idx = r * 9 + c
                val l = boardLeft + c * cellSize
                val t = boardTop + r * cellSize
                cellRects[idx].set(l, t, l + cellSize, t + cellSize)
            }
        }

        val keypadTop = boardRect.bottom + Ui.dp(16f)
        val keypadW = w - margin * 2
        val keypadH = h - keypadTop - Ui.dp(16f)

        val colCount = 6
        val keyW = (keypadW - Ui.dp(5f) * (colCount - 1)) / colCount
        val keyH = min(keypadH / 2f, Ui.dp(44f))

        for (i in 0 until 10) {
            val row = i / colCount
            val col = i % colCount
            val l = margin + col * (keyW + Ui.dp(5f))
            val t = keypadTop + row * (keyH + Ui.dp(6f))
            keypadRects[i].set(l, t, l + keyW, t + keyH)
        }
        keypadRects[9].set(
            margin + 3 * (keyW + Ui.dp(5f)),
            keypadTop + 1 * (keyH + Ui.dp(6f)),
            margin + 6 * keyW + Ui.dp(25f),
            keypadTop + 1 * (keyH + Ui.dp(6f)) + keyH
        )
    }

    override fun update(dt: Float) {
        if (!isCompleted) {
            timerSeconds += dt
            invalidate()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (isCompleted) {
                // Check if clicked new game modal button
                generateNewPuzzle()
                invalidate()
                return true
            }

            for (i in 0 until 81) {
                if (cellRects[i].contains(x, y)) {
                    selectedCell = i
                    invalidate()
                    return true
                }
            }

            for (i in 0..9) {
                if (keypadRects[i].contains(x, y)) {
                    if (selectedCell != -1 && !initialBoard[selectedCell]) {
                        if (i < 9) {
                            puzzleBoard[selectedCell] = i + 1
                        } else {
                            puzzleBoard[selectedCell] = 0
                        }
                        checkCompletion()
                        invalidate()
                    }
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    private fun checkCompletion() {
        for (i in 0 until 81) {
            if (puzzleBoard[i] != solutionBoard[i]) return
        }
        isCompleted = true
        stopLoop()
    }

    private fun hasConflict(idx: Int): Boolean {
        val v = puzzleBoard[idx]
        if (v == 0) return false
        val r = idx / 9
        val c = idx % 9

        for (i in 0 until 9) {
            if (i != c && puzzleBoard[r * 9 + i] == v) return true
            if (i != r && puzzleBoard[i * 9 + c] == v) return true
        }

        val br = (r / 3) * 3
        val bc = (c / 3) * 3
        for (dr in 0 until 3) {
            for (dc in 0 until 3) {
                val nr = br + dr
                val nc = bc + dc
                val nidx = nr * 9 + nc
                if (nidx != idx && puzzleBoard[nidx] == v) return true
            }
        }
        return false
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val minutes = (timerSeconds / 60).toInt()
        val secs = (timerSeconds % 60).toInt()
        val timeStr = String.format("%02d:%02d", minutes, secs)
        Ui.textLeft(c, "Sudoku  $timeStr", Ui.dp(16f), Ui.dp(33f), Ui.dp(18f), Ui.TEXT, true)

        c.drawRect(boardRect, cardPaint)

        val selR = if (selectedCell != -1) selectedCell / 9 else -1
        val selC = if (selectedCell != -1) selectedCell % 9 else -1
        val selVal = if (selectedCell != -1) puzzleBoard[selectedCell] else 0

        for (i in 0 until 81) {
            val r = i / 9
            val cIndex = i % 9
            val rect = cellRects[i]

            val isGiven = initialBoard[i]
            val v = puzzleBoard[i]
            val conflict = hasConflict(i)

            val paint = when {
                conflict -> cellConflictPaint
                i == selectedCell -> cellSelectedPaint
                selR != -1 && (r == selR || cIndex == selC || (r / 3 == selR / 3 && cIndex / 3 == selC / 3)) -> cellHighlightPaint
                isGiven -> cellGivenPaint
                else -> cellUserPaint
            }
            c.drawRect(rect, paint)

            if (v != 0) {
                val textPaint = when {
                    conflict -> textConflict
                    isGiven -> textGiven
                    else -> textUser
                }
                textPaint.textSize = rect.height() * 0.55f
                val cx = rect.centerX()
                val cy = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                c.drawText(v.toString(), cx, cy, textPaint)
            }
        }

        for (i in 0..9) {
            val offset = i * (boardRect.width() / 9f)
            c.drawLine(boardRect.left + offset, boardRect.top, boardRect.left + offset, boardRect.bottom, gridFinePaint)
            c.drawLine(boardRect.left, boardRect.top + offset, boardRect.right, boardRect.top + offset, gridFinePaint)
        }

        for (i in 0..3) {
            val offset = i * (boardRect.width() / 3f)
            c.drawLine(boardRect.left + offset, boardRect.top, boardRect.left + offset, boardRect.bottom, gridThickPaint)
            c.drawLine(boardRect.left, boardRect.top + offset, boardRect.right, boardRect.top + offset, gridThickPaint)
        }
        c.drawRect(boardRect, borderPaint)

        for (i in 0..9) {
            val rect = keypadRects[i]
            Ui.roundRect(c, rect, Ui.dp(6f), if (i < 9) Ui.CARD2 else 0xFF4A252A.toInt())
            val label = if (i < 9) (i + 1).toString() else "Erase"
            val p = if (i < 9) textUser else textConflict
            p.textSize = rect.height() * 0.45f
            val cx = rect.centerX()
            val cy = rect.centerY() - (p.descent() + p.ascent()) / 2f
            c.drawText(label, cx, cy, p)
        }

        if (isCompleted) {
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = 0xAA000000.toInt() })
            val cardW = width * 0.8f
            val cardH = Ui.dp(200f)
            val cardRect = RectF((width - cardW) / 2f, (height - cardH) / 2f, (width + cardW) / 2f, (height + cardH) / 2f)
            Ui.roundRect(c, cardRect, Ui.dp(16f), Ui.CARD)

            Ui.textCenter(c, "Puzzle Solved! 🎉", cardRect.centerX(), cardRect.top + Ui.dp(40f), Ui.dp(24f), Ui.TEXT, true)
            Ui.textCenter(c, "Time: $timeStr", cardRect.centerX(), cardRect.top + Ui.dp(80f), Ui.dp(18f), Ui.MUTED, false)

            val btnRect = RectF(cardRect.centerX() - Ui.dp(100f), cardRect.bottom - Ui.dp(70f), cardRect.centerX() + Ui.dp(100f), cardRect.bottom - Ui.dp(20f))
            Ui.roundRect(c, btnRect, Ui.dp(8f), Ui.ACCENT)
            Ui.textCenter(c, "New Puzzle", btnRect.centerX(), btnRect.centerY(), Ui.dp(16f), 0xFFFFFFFF.toInt(), true)
        }

        buttons.draw(c)
    }

    override fun onBack(): Boolean {
        app.back()
        return true
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
