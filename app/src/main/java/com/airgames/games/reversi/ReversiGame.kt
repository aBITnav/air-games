// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.reversi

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
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

class ReversiGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "reversi",
            name = "Reversi",
            tagline = "Flip discs, own the corners",
            color = 0xFF2A9D8F.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> ReversiGame(app, session) }
    }

    // Board state: 64 cells. 0 = empty, 1 = Black, 2 = White
    private val board = IntArray(64)
    private var currentTurn = 1 // 1 = Black, 2 = White
    private var gameOver = false
    private var winner = 0 // 0 = tie, 1 = Black, 2 = White, 3 = In progress

    // Preallocated paints
    private val bgPaint = Paint().apply { color = 0xFF1D2D44.toInt(); style = Paint.Style.FILL }
    private val boardBgPaint = Paint().apply { color = 0xFF2A9D8F.toInt(); style = Paint.Style.FILL }
    private val gridPaint = Paint().apply { color = 0xFF133833.toInt(); strokeWidth = 3f; style = Paint.Style.STROKE }
    private val cellHoverPaint = Paint().apply { color = 0x33FFFFFF; style = Paint.Style.FILL }
    private val hintPaint = Paint().apply { color = 0x66FFFFFF; style = Paint.Style.FILL }
    private val blackDiscPaint = Paint().apply { color = 0xFF212529.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val blackRimPaint = Paint().apply { color = 0xFF495057.toInt(); strokeWidth = 4f; style = Paint.Style.STROKE; isAntiAlias = true }
    private val whiteDiscPaint = Paint().apply { color = 0xFFF8F9FA.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val whiteRimPaint = Paint().apply { color = 0xFFCED4DA.toInt(); strokeWidth = 4f; style = Paint.Style.STROKE; isAntiAlias = true }
    private val panelPaint = Paint().apply { color = 0xFF1E3A5F.toInt(); style = Paint.Style.FILL }

    private val cellRect = RectF()
    private val boardRect = RectF()
    private val backBtn = Button("‹", 0xFF4A5568.toInt()) { app.back() }
    private val buttonSet = ButtonSet()
    private val restartBtn = Button("Play Again", 0xFF2A9D8F.toInt()) { restartGame() }

    private var boardSize = 0f
    private var boardLeft = 0f
    private var boardTop = 0f
    private var cellSize = 0f

    init {
        initBoard()
        startLoop()
    }

    private fun initBoard() {
        board.fill(0)
        // Standard starting position
        board[3 * 8 + 3] = 2
        board[3 * 8 + 4] = 1
        board[4 * 8 + 3] = 1
        board[4 * 8 + 4] = 2
        currentTurn = 1
        gameOver = false
        winner = 0
        buttonSet.clear()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(16f)
        val topArea = Ui.dp(80f)
        val bottomArea = Ui.dp(70f)
        val availW = (w - margin * 2).toFloat()
        val availH = (h - topArea - bottomArea - margin).toFloat()
        
        boardSize = min(availW, availH)
        boardLeft = (w - boardSize) / 2f
        boardTop = topArea + (availH - boardSize) / 2f
        cellSize = boardSize / 8f

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        
        restartBtn.rect.set(
            (w - Ui.dp(160f)) / 2f,
            boardTop + boardSize + Ui.dp(12f),
            (w + Ui.dp(160f)) / 2f,
            boardTop + boardSize + Ui.dp(54f)
        )
    }

    override fun update(dt: Float) {
        if (gameOver) return

        // Single player bot turn (Bot is White = 2)
        if (session.isOnline) {
            // Net handled
        } else if (singlePlayerGame() && currentTurn == 2 && !gameOver) {
            // Simple AI delay or instant move
            makeBotMove()
        }
    }

    private fun singlePlayerGame(): Boolean {
        return !session.isOnline
    }

    private fun hasValidMoves(player: Int): Boolean {
        for (i in 0 until 64) {
            if (isValidMove(i, player)) return true
        }
        return false
    }

    private fun isValidMove(idx: Int, player: Int): Boolean {
        if (board[idx] != 0) return false
        val r = idx / 8
        val c = idx % 8
        val opponent = if (player == 1) 2 else 1

        val dirs = arrayOf(
            intArrayOf(-1, -1), intArrayOf(-1, 0), intArrayOf(-1, 1),
            intArrayOf(0, -1), intArrayOf(0, 1),
            intArrayOf(1, -1), intArrayOf(1, 0), intArrayOf(1, 1)
        )

        for (dir in dirs) {
            var nr = r + dir[0]
            var nc = c + dir[1]
            var flipped = false
            while (nr in 0..7 && nc in 0..7) {
                val cell = board[nr * 8 + nc]
                if (cell == opponent) {
                    flipped = true
                } else if (cell == player && flipped) {
                    return true
                } else {
                    break
                }
                nr += dir[0]
                nc += dir[1]
            }
        }
        return false
    }

    private fun applyMove(idx: Int, player: Int): Boolean {
        if (!isValidMove(idx, player)) return false
        val r = idx / 8
        val c = idx % 8
        val opponent = if (player == 1) 2 else 1
        board[idx] = player

        val dirs = arrayOf(
            intArrayOf(-1, -1), intArrayOf(-1, 0), intArrayOf(-1, 1),
            intArrayOf(0, -1), intArrayOf(0, 1),
            intArrayOf(1, -1), intArrayOf(1, 0), intArrayOf(1, 1)
        )

        for (dir in dirs) {
            var nr = r + dir[0]
            var nc = c + dir[1]
            val path = ArrayList<Int>()
            while (nr in 0..7 && nc in 0..7) {
                val cell = board[nr * 8 + nc]
                if (cell == opponent) {
                    path.add(nr * 8 + nc)
                } else if (cell == player && path.isNotEmpty()) {
                    for (p in path) {
                        board[p] = player
                    }
                    break
                } else {
                    break
                }
                nr += dir[0]
                nc += dir[1]
            }
        }

        // Switch turn
        val nextPlayer = if (player == 1) 2 else 1
        if (hasValidMoves(nextPlayer)) {
            currentTurn = nextPlayer
        } else if (hasValidMoves(player)) {
            // Opponent has no moves, player goes again
            currentTurn = player
        } else {
            // Game Over
            gameOver = true
            calcWinner()
        }

        if (session.isOnline && session.isHost) {
            broadcastState()
        }

        return true
    }

    private fun calcWinner() {
        var bCount = 0
        var wCount = 0
        for (cell in board) {
            if (cell == 1) bCount++
            else if (cell == 2) wCount++
        }
        winner = when {
            bCount > wCount -> 1
            wCount > bCount -> 2
            else -> 0
        }
    }

    private fun makeBotMove() {
        val validMoves = ArrayList<Int>()
        for (i in 0 until 64) {
            if (isValidMove(i, 2)) validMoves.add(i)
        }
        if (validMoves.isEmpty()) return

        // Smart bot: evaluate corners, edges, and disc counts
        var bestMove = validMoves[0]
        var bestScore = -9999

        for (m in validMoves) {
            var score = 0
            val r = m / 8
            val c = m % 8
            // Corner weight
            if ((r == 0 || r == 7) && (c == 0 || c == 7)) score += 50
            // Edge weight
            else if (r == 0 || r == 7 || c == 0 || c == 7) score += 10
            else score += 5

            if (score > bestScore) {
                bestScore = score
                bestMove = m
            }
        }

        applyMove(bestMove, 2)
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Top info header
        Ui.textCenter(c, "REVERSI", width / 2f, Ui.dp(32f), Ui.dp(20f), Ui.TEXT, true)

        var bCount = 0
        var wCount = 0
        for (cell in board) {
            if (cell == 1) bCount++
            else if (cell == 2) wCount++
        }

        // HUD scores
        val scoreY = Ui.dp(60f)
        c.drawCircle(width / 2f - Ui.dp(90f), scoreY, Ui.dp(10f), blackDiscPaint)
        c.drawCircle(width / 2f - Ui.dp(90f), scoreY, Ui.dp(10f), blackRimPaint)
        Ui.textLeft(c, "$bCount", width / 2f - Ui.dp(72f), scoreY + Ui.dp(5f), Ui.dp(16f), Ui.TEXT, true)

        c.drawCircle(width / 2f + Ui.dp(50f), scoreY, Ui.dp(10f), whiteDiscPaint)
        c.drawCircle(width / 2f + Ui.dp(50f), scoreY, Ui.dp(10f), whiteRimPaint)
        Ui.textLeft(c, "$wCount", width / 2f + Ui.dp(68f), scoreY + Ui.dp(5f), Ui.dp(16f), Ui.TEXT, true)

        // Turn indicator
        val turnText = if (gameOver) {
            when (winner) {
                1 -> "Black Wins!"
                2 -> "White Wins!"
                else -> "It's a Tie!"
            }
        } else {
            if (currentTurn == 1) "Black's Turn" else "White's Turn"
        }
        Ui.textCenter(c, turnText, width / 2f, Ui.dp(85f), Ui.dp(14f), Ui.ACCENT, false)

        // Draw Board Background
        boardRect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)
        Ui.roundRect(c, boardRect, Ui.dp(8f), 0xFF2A9D8F.toInt())
        c.drawRect(boardRect, boardBgPaint)

        // Draw Grid & Discs
        for (r in 0 until 8) {
            for (col in 0 until 8) {
                val idx = r * 8 + col
                val x = boardLeft + col * cellSize
                val y = boardTop + r * cellSize
                cellRect.set(x, y, x + cellSize, y + cellSize)
                c.drawRect(cellRect, gridPaint)

                val state = board[idx]
                val cx = x + cellSize / 2f
                val cy = y + cellSize / 2f
                val radius = cellSize * 0.38f

                if (state == 1) {
                    c.drawCircle(cx, cy, radius, blackDiscPaint)
                    c.drawCircle(cx, cy, radius, blackRimPaint)
                } else if (state == 2) {
                    c.drawCircle(cx, cy, radius, whiteDiscPaint)
                    c.drawCircle(cx, cy, radius, whiteRimPaint)
                } else if (!gameOver && isValidMove(idx, currentTurn)) {
                    // Show subtle hint dot for valid local / host / guest move
                    if (!session.isOnline || (session.isHost && currentTurn == 1) || (!session.isHost && currentTurn == 2)) {
                        c.drawCircle(cx, cy, radius * 0.3f, hintPaint)
                    }
                }
            }
        }

        backBtn.draw(c)

        if (gameOver) {
            restartBtn.draw(c)
        }
    }

    private val touchSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (gameOver) touchSet.items.add(restartBtn)
        if (touchSet.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_UP && !gameOver) {
            val x = e.x
            val y = e.y
            if (x >= boardLeft && x <= boardLeft + boardSize && y >= boardTop && y <= boardTop + boardSize) {
                val c = ((x - boardLeft) / cellSize).toInt()
                val r = ((y - boardTop) / cellSize).toInt()
                if (r in 0..7 && c in 0..7) {
                    val idx = r * 8 + c
                    if (session.isOnline) {
                        val myPlayerId = if (session.isHost) 1 else 2
                        if (currentTurn == myPlayerId) {
                            if (applyMove(idx, myPlayerId)) {
                                session.broadcast("a|move|$idx")
                            }
                        }
                    } else {
                        // Single player or local 2p
                        if (currentTurn == 1 || !singlePlayerGame()) {
                            applyMove(idx, currentTurn)
                        }
                    }
                }
            }
        }
        return true
    }

    private fun restartGame() {
        initBoard()
        if (session.isOnline && session.isHost) {
            session.broadcast("a|restart")
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.size >= 2 && parts[0] == "a") {
            when (parts[1]) {
                "move" -> {
                    val idx = parts[2].toInt()
                    val remotePlayer = if (session.isHost) 2 else 1
                    applyMove(idx, remotePlayer)
                }
                "restart" -> {
                    initBoard()
                }
            }
        } else if (parts.size >= 4 && parts[0] == "s") {
            // Host state sync if needed
            val boardStr = parts[1]
            for (i in 0 until 64) {
                if (i < boardStr.length) {
                    board[i] = boardStr[i] - '0'
                }
            }
            currentTurn = parts[2].toInt()
            gameOver = parts[3].toInt() == 1
            winner = parts[4].toInt()
        }
    }

    private fun broadcastState() {
        val sb = StringBuilder("s|")
        for (cell in board) sb.append(cell)
        sb.append("|$currentTurn|${if (gameOver) 1 else 0}|$winner")
        session.broadcast(sb.toString())
    }
}
