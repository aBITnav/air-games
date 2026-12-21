// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.tictactoe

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
import kotlin.math.min
import kotlin.random.Random

class TicTacToeGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "tictactoe",
            name = "Tic-Tac-Toe",
            tagline = "Quick X vs O showdown",
            color = 0xFF7B61FF.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Classic"
        ) { app, session -> TicTacToeGame(app, session) }
    }

    private val board = CharArray(9) { ' ' }
    private var turn = 0 // 0 for X, 1 for O
    private var winner = -1 // -1: playing, 0: X wins, 1: O wins, 2: draw
    private var winLine: IntArray? = null // start, end indices for winning line

    private var xWins = 0
    private var oWins = 0
    private var draws = 0

    // Bot settings (for single player)
    private var isHardMode = true

    // UI elements
    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val cellRects = Array(9) { RectF() }

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val gridPaint = Paint().apply {
        color = 0xFF3E3B5C.toInt()
        strokeWidth = Ui.dp(4f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val xPaint = Paint().apply {
        color = 0xFFFF5252.toInt()
        strokeWidth = Ui.dp(8f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val oPaint = Paint().apply {
        color = 0xFF448AFF.toInt()
        strokeWidth = Ui.dp(8f)
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val winLinePaint = Paint().apply {
        color = 0xFFFFD740.toInt()
        strokeWidth = Ui.dp(10f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }

    init {
        resetGame()
        setupUI()
    }

    private fun setupUI() {
        buttons.clear()
        // Back button top-left
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })

        // Mode switch / difficulty chip (only in single player when not online)
        if (!session.isOnline) {
            val modeLabel = if (isHardMode) "Mode: Hard" else "Mode: Easy"
            buttons.add(Button(modeLabel, Ui.CARD2, null) {
                isHardMode = !isHardMode
                setupUI()
                resetGame()
                invalidate()
            }.apply {
                rect.set(Ui.dp(66f), Ui.dp(12f), Ui.dp(180f), Ui.dp(54f))
            })
        }
    }

    private fun resetGame() {
        for (i in 0..8) board[i] = ' '
        turn = 0
        winner = -1
        winLine = null
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val side = min(w, h) * 0.72f
        val left = (w - side) / 2f
        val top = (h - side) / 2f + Ui.dp(24f)
        boardRect.set(left, top, left + side, top + side)

        val cellSize = side / 3f
        for (r in 0..2) {
            for (c in 0..2) {
                val idx = r * 3 + c
                val cl = left + c * cellSize
                val ct = top + r * cellSize
                cellRects[idx].set(cl + Ui.dp(6f), ct + Ui.dp(6f), cl + cellSize - Ui.dp(6f), ct + cellSize - Ui.dp(6f))
            }
        }
    }

    override fun update(dt: Float) {
        // AI move check for single player
        if (!session.isOnline && winner == -1 && turn == 1) {
            // It's Bot's turn (O)
            makeBotMove()
        }
    }

    private fun makeBotMove() {
        val move = if (isHardMode) getBestMove() else getRandomMove()
        if (move != -1) {
            applyMove(move, 1)
            checkGameState()
            if (winner == -1) {
                turn = 0
            }
            invalidate()
        }
    }

    private fun getRandomMove(): Int {
        val empty = mutableListOf<Int>()
        for (i in 0..8) if (board[i] == ' ') empty.add(i)
        return if (empty.isNotEmpty()) empty[Random.nextInt(empty.size)] else -1
    }

    private fun getBestMove(): Int {
        var bestScore = Int.MIN_VALUE
        var bestMove = -1
        for (i in 0..8) {
            if (board[i] == ' ') {
                board[i] = 'O'
                val score = minimax(board, 0, false)
                board[i] = ' '
                if (score > bestScore) {
                    bestScore = score
                    bestMove = i
                }
            }
        }
        return if (bestMove != -1) bestMove else getRandomMove()
    }

    private fun minimax(b: CharArray, depth: Int, isMaximizing: Boolean): Int {
        val res = checkWinRaw(b)
        if (res == 1) return 10 - depth
        if (res == 0) return depth - 10
        if (isBoardFull(b)) return 0

        if (isMaximizing) {
            var bestScore = Int.MIN_VALUE
            for (i in 0..8) {
                if (b[i] == ' ') {
                    b[i] = 'O'
                    val score = minimax(b, depth + 1, false)
                    b[i] = ' '
                    bestScore = maxOf(score, bestScore)
                }
            }
            return bestScore
        } else {
            var bestScore = Int.MAX_VALUE
            for (i in 0..8) {
                if (b[i] == ' ') {
                    b[i] = 'X'
                    val score = minimax(b, depth + 1, true)
                    b[i] = ' '
                    bestScore = minOf(score, bestScore)
                }
            }
            return bestScore
        }
    }

    private fun checkWinRaw(b: CharArray): Int {
        val wins = arrayOf(
            intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8),
            intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8),
            intArrayOf(0, 4, 8), intArrayOf(2, 4, 6)
        )
        for (w in wins) {
            if (b[w[0]] != ' ' && b[w[0]] == b[w[1]] && b[w[1]] == b[w[2]]) {
                return if (b[w[0]] == 'O') 1 else 0
            }
        }
        return -1
    }

    private fun isBoardFull(b: CharArray): Boolean {
        for (i in 0..8) if (b[i] == ' ') return false
        return true
    }

    private fun applyMove(idx: Int, player: Int) {
        board[idx] = if (player == 0) 'X' else 'O'
    }

    private fun checkGameState() {
        val wins = arrayOf(
            intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8),
            intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8),
            intArrayOf(0, 4, 8), intArrayOf(2, 4, 6)
        )
        for (w in wins) {
            if (board[w[0]] != ' ' && board[w[0]] == board[w[1]] && board[w[1]] == board[w[2]]) {
                winner = if (board[w[0]] == 'X') 0 else 1
                winLine = w
                if (winner == 0) xWins++ else oWins++
                stopLoop()
                return
            }
        }
        if (isBoardFull(board)) {
            winner = 2 // draw
            draws++
            stopLoop()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            // If game is over, tap anywhere on board to restart
            if (winner != -1) {
                if (session.isOnline) {
                    if (session.isHost) {
                        session.broadcast("a|restart")
                        doRestart()
                    } else {
                        session.sendToHost("a|restart")
                    }
                } else {
                    doRestart()
                }
                return true
            }

            // Check online turn validity
            if (session.isOnline) {
                val mySeat = if (session.isHost) 0 else 1
                if (turn != mySeat) return true // Not our turn
            } else {
                if (turn == 1 && !session.isOnline) return true // Bot's turn
            }

            val x = e.x
            val y = e.y
            for (i in 0..8) {
                if (cellRects[i].contains(x, y) && board[i] == ' ') {
                    if (session.isOnline) {
                        val mySeat = if (session.isHost) 0 else 1
                        if (session.isHost) {
                            applyMove(i, mySeat)
                            checkGameState()
                            if (winner == -1) turn = 1 - turn
                            broadcastState()
                        } else {
                            session.sendToHost("a|move|$i")
                        }
                    } else {
                        applyMove(i, turn)
                        checkGameState()
                        if (winner == -1) {
                            turn = 1 - turn
                            if (turn == 1) startLoop() // start bot ticker
                        }
                    }
                    invalidate()
                    break
                }
            }
        }
        return true
    }

    private fun doRestart() {
        resetGame()
        startLoop()
        invalidate()
    }

    private fun broadcastState() {
        val sb = StringBuilder()
        for (i in 0..8) sb.append(if (board[i] == ' ') '-' else board[i])
        val wLineStr = if (winLine != null) "${winLine!![0]},${winLine!![2]}" else "-1"
        session.broadcast("s|$sb|$turn|$winner|$wLineStr")
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        val type = parts[0]
        if (type == "a" && parts.size >= 2) {
            val action = parts[1]
            if (action == "move" && parts.size >= 3 && session.isHost) {
                val idx = parts[2].toIntOrNull() ?: return
                val guestSeat = 1
                if (turn == guestSeat && board[idx] == ' ') {
                    applyMove(idx, guestSeat)
                    checkGameState()
                    if (winner == -1) turn = 1 - turn
                    broadcastState()
                    invalidate()
                }
            } else if (action == "restart") {
                if (session.isHost) {
                    doRestart()
                    broadcastState()
                } else {
                    doRestart()
                }
            }
        } else if (type == "s" && parts.size >= 5 && !session.isHost) {
            val bStr = parts[1]
            for (i in 0..8) {
                board[i] = if (bStr[i] == '-') ' ' else bStr[i]
            }
            turn = parts[2].toIntOrNull() ?: 0
            winner = parts[3].toIntOrNull() ?: -1
            val wLinePart = parts[4]
            if (wLinePart != "-1") {
                val wp = wLinePart.split(",")
                if (wp.size == 2) {
                    val s = wp[0].toIntOrNull() ?: 0
                    val e = wp[1].toIntOrNull() ?: 0
                    // reconstruct winLine approximately or find winning trio
                    winLine = findWinningTrio(s, e)
                }
            } else {
                winLine = null
            }
            if (winner != -1) stopLoop() else startLoop()
            invalidate()
        }
    }

    private fun findWinningTrio(startIdx: Int, endIdx: Int): IntArray {
        val wins = arrayOf(
            intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8),
            intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8),
            intArrayOf(0, 4, 8), intArrayOf(2, 4, 6)
        )
        for (w in wins) {
            if (w[0] == startIdx && w[2] == endIdx) return w
        }
        return intArrayOf(startIdx, (startIdx + endIdx) / 2, endIdx)
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        // Draw top score / status header
        val headerRect = RectF(Ui.dp(12f), Ui.dp(70f), width.toFloat() - Ui.dp(12f), Ui.dp(130f))
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val scoreText = "X: $xWins  |  Draws: $draws  |  O: $oWins"
        Ui.textCenter(c, scoreText, width / 2f, Ui.dp(92f), Ui.dp(14f), Ui.TEXT, true)

        val turnStr = when (winner) {
            0 -> "X Wins! Tap to Play Again"
            1 -> "O Wins! Tap to Play Again"
            2 -> "Draw! Tap to Play Again"
            else -> if (turn == 0) "Turn: X" else "Turn: O"
        }
        Ui.textCenter(c, turnStr, width / 2f, Ui.dp(116f), Ui.dp(13f), if (winner != -1) 0xFFFFD740.toInt() else Ui.MUTED, false)

        // Draw Board Container
        c.drawRoundRect(boardRect, Ui.dp(16f), Ui.dp(16f), panelPaint)
        c.drawRoundRect(boardRect, Ui.dp(16f), Ui.dp(16f), panelStroke)

        // Draw Grid Lines
        val left = boardRect.left
        val top = boardRect.top
        val right = boardRect.right
        val bottom = boardRect.bottom
        val step = (right - left) / 3f

        // Vertical lines
        c.drawLine(left + step, top + Ui.dp(16f), left + step, bottom - Ui.dp(16f), gridPaint)
        c.drawLine(left + step * 2f, top + Ui.dp(16f), left + step * 2f, bottom - Ui.dp(16f), gridPaint)
        // Horizontal lines
        c.drawLine(left + Ui.dp(16f), top + step, right - Ui.dp(16f), top + step, gridPaint)
        c.drawLine(left + Ui.dp(16f), top + step * 2f, right - Ui.dp(16f), top + step * 2f, gridPaint)

        // Draw X and O marks
        for (i in 0..8) {
            val r = i / 3
            val col = i % 3
            val cx = left + col * step + step / 2f
            val cy = top + r * step + step / 2f
            val pad = step * 0.25f

            if (board[i] == 'X') {
                c.drawLine(cx - pad, cy - pad, cx + pad, cy + pad, xPaint)
                c.drawLine(cx - pad, cy + pad, cx + pad, cy - pad, xPaint)
            } else if (board[i] == 'O') {
                c.drawCircle(cx, cy, pad, oPaint)
            }
        }

        // Draw winning line if any
        if (winLine != null) {
            val startR = winLine!![0] / 3
            val startC = winLine!![0] % 3
            val endR = winLine!![2] / 3
            val endC = winLine!![2] % 3

            val sx = left + startC * step + step / 2f
            val sy = top + startR * step + step / 2f
            val ex = left + endC * step + step / 2f
            val ey = top + endR * step + step / 2f

            c.drawLine(sx, sy, ex, ey, winLinePaint)
        }

        buttons.draw(c)
    }
}
