// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.chess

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
import kotlin.math.min
import kotlin.random.Random

class MiniChessGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "chess",
            name = "Mini Chess",
            tagline = "Fast 6×6 Los Alamos chess",
            color = 0xFF6C757D.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> MiniChessGame(app, session) }
    }

    // 6x6 Board representation: 36 squares (row 0..5, col 0..5 => idx = row * 6 + col)
    // Pieces: 0 = empty, positive = White (Player 0), negative = Black (Player 1)
    // 1 = Pawn, 2 = Knight, 3 = Rook, 4 = Queen, 5 = King
    private val board = IntArray(36)
    private var turn = 0 // 0: White, 1: Black
    private var winner = -1 // -1: active, 0: White wins, 1: Black wins, 2: Draw
    private var selectedIdx = -1

    private val legalMoves = ArrayList<Move>()
    private class Move(val from: Int, val to: Int)

    private var whiteWins = 0
    private var blackWins = 0

    // UI elements
    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val squareRects = Array(36) { RectF() }

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val boardBgPaint = Paint().apply { color = 0xFF343A40.toInt(); style = Paint.Style.FILL }
    private val lightSquarePaint = Paint().apply { color = 0xFFCED4DA.toInt(); style = Paint.Style.FILL }
    private val darkSquarePaint = Paint().apply { color = 0xFF495057.toInt(); style = Paint.Style.FILL }
    private val selectedSquarePaint = Paint().apply { color = 0xAA28A745.toInt(); style = Paint.Style.FILL }
    private val targetSquarePaint = Paint().apply { color = 0xAA17A2B8.toInt(); style = Paint.Style.FILL }

    private val whitePiecePaint = Paint().apply { color = 0xFFF8F9FA.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val whiteTextPaint = Paint().apply { color = 0xFF212529.toInt(); textAlign = Paint.Align.CENTER; isAntiAlias = true }
    private val blackPiecePaint = Paint().apply { color = 0xFF212529.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val blackTextPaint = Paint().apply { color = 0xFFF8F9FA.toInt(); textAlign = Paint.Align.CENTER; isAntiAlias = true }

    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }

    init {
        resetGame()
        setupUI()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })
    }

    private fun resetGame() {
        for (i in 0..35) board[i] = 0
        // Los Alamos Chess initial setup:
        // Black pieces (row 0): R N Q K N R (-3, -2, -4, -5, -2, -3)
        board[0] = -3; board[1] = -2; board[2] = -4; board[3] = -5; board[4] = -2; board[5] = -3
        // Black pawns (row 1):
        for (c in 0..5) board[6 + c] = -1

        // White pawns (row 4):
        for (c in 0..5) board[24 + c] = 1
        // White pieces (row 5): R N Q K N R (3, 2, 4, 5, 2, 3)
        board[30] = 3; board[31] = 2; board[32] = 4; board[33] = 5; board[34] = 2; board[35] = 3

        turn = 0
        winner = -1
        selectedIdx = -1
        computeLegalMoves()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(16f)
        val topArea = Ui.dp(70f)
        val bottomArea = Ui.dp(90f)
        val availW = w - margin * 2f
        val availH = h - topArea - bottomArea - margin * 2f
        val boardSize = min(availW, availH)

        val left = (w - boardSize) / 2f
        val top = topArea + (availH - boardSize) / 2f
        boardRect.set(left, top, left + boardSize, top + boardSize)

        val sqSize = boardSize / 6f
        for (r in 0..5) {
            for (c in 0..5) {
                val idx = r * 6 + c
                squareRects[idx].set(
                    left + c * sqSize,
                    top + r * sqSize,
                    left + (c + 1) * sqSize,
                    top + (r + 1) * sqSize
                )
            }
        }
    }

    private fun computeLegalMoves() {
        legalMoves.clear()
        if (winner != -1) return

        val isWhite = (turn == 0)

        for (i in 0..35) {
            val p = board[i]
            if (p == 0) continue
            if (isWhite && p < 0) continue
            if (!isWhite && p > 0) continue

            val r = i / 6
            val c = i % 6
            val absP = abs(p)

            when (absP) {
                1 -> { // Pawn
                    val dir = if (isWhite) -1 else 1
                    val nextR = r + dir
                    if (nextR in 0..5) {
                        val targetIdx = nextR * 6 + c
                        if (board[targetIdx] == 0) {
                            legalMoves.add(Move(i, targetIdx))
                        }
                        for (dc in arrayOf(-1, 1)) {
                            val nextC = c + dc
                            if (nextC in 0..5) {
                                val capIdx = nextR * 6 + nextC
                                val tp = board[capIdx]
                                if (tp != 0 && ((isWhite && tp < 0) || (!isWhite && tp > 0))) {
                                    legalMoves.add(Move(i, capIdx))
                                }
                            }
                        }
                    }
                }
                2 -> { // Knight
                    val jumps = arrayOf(
                        -2 to -1, -2 to 1, -1 to -2, -1 to 2,
                        1 to -2, 1 to 2, 2 to -1, 2 to 1
                    )
                    for (j in jumps) {
                        val nr = r + j.first
                        val nc = c + j.second
                        if (nr in 0..5 && nc in 0..5) {
                            val targetIdx = nr * 6 + nc
                            val tp = board[targetIdx]
                            if (tp == 0 || (isWhite && tp < 0) || (!isWhite && tp > 0)) {
                                legalMoves.add(Move(i, targetIdx))
                            }
                        }
                    }
                }
                3, 4, 5 -> { // Rook (3), Queen (4), King (5)
                    val dirs = if (absP == 3) {
                        arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
                    } else if (absP == 4) {
                        arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
                    } else {
                        arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
                    }

                    val maxStep = if (absP == 5) 1 else 5
                    for (d in dirs) {
                        for (step in 1..maxStep) {
                            val nr = r + d.first * step
                            val nc = c + d.second * step
                            if (nr !in 0..5 || nc !in 0..5) break
                            val targetIdx = nr * 6 + nc
                            val tp = board[targetIdx]
                            if (tp == 0) {
                                legalMoves.add(Move(i, targetIdx))
                            } else {
                                if ((isWhite && tp < 0) || (!isWhite && tp > 0)) {
                                    legalMoves.add(Move(i, targetIdx))
                                }
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    private fun makeMove(from: Int, to: Int): Boolean {
        var valid = false
        for (m in legalMoves) {
            if (m.from == from && m.to == to) {
                valid = true
                break
            }
        }
        if (!valid) return false

        val targetPiece = board[to]
        board[to] = board[from]
        board[from] = 0

        // Pawn promotion to Queen on last rank
        val p = board[to]
        val toR = to / 6
        if (p == 1 && toR == 0) board[to] = 4
        if (p == -1 && toR == 5) board[to] = -4

        // Check if King was captured
        if (targetPiece == 5) {
            winner = 0 // White wins
            whiteWins++
            stopLoop()
        } else if (targetPiece == -5) {
            winner = 1 // Black wins
            blackWins++
            stopLoop()
        } else {
            turn = 1 - turn
            computeLegalMoves()
            if (legalMoves.isEmpty()) {
                winner = 1 - turn
                if (turn == 0) blackWins++ else whiteWins++
                stopLoop()
            }
        }

        selectedIdx = -1
        return true
    }

    override fun update(dt: Float) {
        if (winner == -1 && !session.isOnline && turn == 1) {
            computeLegalMoves()
            if (legalMoves.isNotEmpty()) {
                var bestMove = legalMoves[0]
                var bestScore = -99999
                for (m in legalMoves) {
                    val target = board[m.to]
                    var score = Random.nextInt(10)
                    if (target != 0) {
                        val tp = abs(target)
                        score += when (tp) {
                            5 -> 1000
                            4 -> 90
                            3 -> 50
                            2 -> 30
                            1 -> 10
                            else -> 5
                        }
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestMove = m
                    }
                }
                makeMove(bestMove.from, bestMove.to)
                invalidate()
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            if (winner != -1) {
                resetGame()
                startLoop()
                invalidate()
                return true
            }

            if (session.isOnline && !session.isHost && turn == 0) return true
            if (session.isOnline && session.isHost && turn == 1) return true

            val x = e.x
            val y = e.y

            for (i in 0..35) {
                if (squareRects[i].contains(x, y)) {
                    val p = board[i]
                    val isOurPiece = (turn == 0 && p > 0) || (turn == 1 && p < 0)

                    if (selectedIdx == -1) {
                        if (isOurPiece) {
                            selectedIdx = i
                            invalidate()
                        }
                    } else {
                        if (selectedIdx == i) {
                            selectedIdx = -1
                            invalidate()
                        } else if (isOurPiece) {
                            selectedIdx = i
                            invalidate()
                        } else {
                            val from = selectedIdx
                            val to = i
                            if (makeMove(from, to)) {
                                if (session.isOnline) {
                                    val stateStr = getStateString()
                                    session.broadcast("s|$stateStr|$turn|$winner")
                                }
                            }
                            invalidate()
                        }
                    }
                    return true
                }
            }
        }
        return true
    }

    private fun getStateString(): String {
        val sb = StringBuilder()
        for (i in 0..35) sb.append(board[i]).append(",")
        return sb.toString()
    }

    override fun onNetMessage(from: Int, msg: String) {
        if (msg.startsWith("s|")) {
            val parts = msg.split("|")
            if (parts.size >= 4) {
                val pVals = parts[1].split(",")
                for (i in 0..35) {
                    if (i < pVals.size && pVals[i].isNotEmpty()) {
                        board[i] = pVals[i].toInt()
                    }
                }
                turn = parts[2].toInt()
                winner = parts[3].toInt()
                computeLegalMoves()
                if (winner != -1) stopLoop()
                invalidate()
            }
        }
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        buttons.draw(c)

        val title = if (winner != -1) {
            when (winner) {
                0 -> "White Wins!"
                1 -> "Black Wins!"
                else -> "Draw!"
            }
        } else {
            if (turn == 0) "White's Turn" else "Black's Turn"
        }
        Ui.textCenter(c, title, width / 2f, Ui.dp(36f), Ui.dp(20f), Ui.TEXT, true)

        val cardRect = RectF(Ui.dp(70f), Ui.dp(12f), width - Ui.dp(12f), Ui.dp(58f))
        Ui.roundRect(c, cardRect, Ui.dp(8f), Ui.CARD)
        c.drawRect(cardRect, panelStroke)
        Ui.textCenter(c, "White: $whiteWins  |  Black: $blackWins", cardRect.centerX(), cardRect.centerY(), Ui.dp(14f), Ui.TEXT, false)

        c.drawRect(boardRect, boardBgPaint)

        for (r in 0..5) {
            for (col in 0..5) {
                val idx = r * 6 + col
                val rect = squareRects[idx]
                val isLight = (r + col) % 2 == 0
                c.drawRect(rect, if (isLight) lightSquarePaint else darkSquarePaint)

                if (selectedIdx == idx) {
                    c.drawRect(rect, selectedSquarePaint)
                }

                if (selectedIdx != -1) {
                    for (m in legalMoves) {
                        if (m.from == selectedIdx && m.to == idx) {
                            c.drawRect(rect, targetSquarePaint)
                        }
                    }
                }

                val p = board[idx]
                if (p != 0) {
                    val isWhite = p > 0
                    val cx = rect.centerX()
                    val cy = rect.centerY()
                    val radius = rect.width() * 0.38f

                    c.drawCircle(cx, cy, radius, if (isWhite) whitePiecePaint else blackPiecePaint)

                    val label = when (abs(p)) {
                        1 -> "P"
                        2 -> "N"
                        3 -> "R"
                        4 -> "Q"
                        5 -> "K"
                        else -> ""
                    }
                    val textPaint = if (isWhite) whiteTextPaint else blackTextPaint
                    textPaint.textSize = radius * 1.1f
                    c.drawText(label, cx, cy + radius * 0.38f, textPaint)
                }
            }
        }

        if (winner != -1) {
            val bannerRect = RectF(width / 2f - Ui.dp(140f), boardRect.centerY() - Ui.dp(40f), width / 2f + Ui.dp(140f), boardRect.centerY() + Ui.dp(40f))
            Ui.roundRect(c, bannerRect, Ui.dp(12f), Ui.CARD)
            c.drawRect(bannerRect, panelStroke)
            Ui.textCenter(c, "Tap anywhere to Play Again", bannerRect.centerX(), bannerRect.centerY(), Ui.dp(15f), Ui.ACCENT, true)
        }
    }
}
