// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.gomoku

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

class GomokuGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "gomoku",
            name = "Five in a Row",
            tagline = "Gomoku 11×11 strategy grid",
            color = 0xFF457B9D.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> GomokuGame(app, session) }
    }

    private val BOARD_SIZE = 11
    private val board = IntArray(BOARD_SIZE * BOARD_SIZE) // 0: empty, 1: Black (X), 2: White (O)
    private var turn = 1 // 1: Black (Player 1 / Host), 2: White (Player 2 / Guest or Bot)
    private var winner = 0 // 0: playing, 1: Black wins, 2: White wins, 3: draw
    private var winningStones = IntArray(5) { -1 }
    private var lastMove = -1

    private var blackWins = 0
    private var whiteWins = 0
    private var draws = 0

    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val cellRects = Array(BOARD_SIZE * BOARD_SIZE) { RectF() }

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val boardBgPaint = Paint().apply { color = 0xFFDEB887.toInt(); style = Paint.Style.FILL } // warm bamboo
    private val gridPaint = Paint().apply {
        color = 0xFF8B5A2B.toInt()
        strokeWidth = Ui.dp(1.5f)
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val starPointPaint = Paint().apply {
        color = 0xFF8B5A2B.toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val lastMovePaint = Paint().apply {
        color = 0xFFFF4757.toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val winHighlightPaint = Paint().apply {
        color = 0xFFFFD700.toInt()
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(4f)
        isAntiAlias = true
    }

    private val blackStonePaint = Paint().apply {
        color = 0xFF1E1E1E.toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val blackHighlightPaint = Paint().apply {
        color = 0xFF444444.toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val whiteStonePaint = Paint().apply {
        color = 0xFFF0F0F0.toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val whiteShadowPaint = Paint().apply {
        color = 0xFFD0D0D0.toInt()
        style = Paint.Style.FILL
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
    }

    private fun resetGame() {
        for (i in board.indices) board[i] = 0
        turn = 1
        winner = 0
        winningStones.fill(-1)
        lastMove = -1
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val side = min(w.toFloat(), h * 0.72f) * 0.92f
        val left = (w - side) / 2f
        val top = Ui.dp(130f) + ((h - Ui.dp(140f) - side) / 2f).coerceAtLeast(0f)
        boardRect.set(left, top, left + side, top + side)

        val cellSize = side / BOARD_SIZE
        val stoneRadius = cellSize * 0.42f
        for (r in 0 until BOARD_SIZE) {
            for (c in 0 until BOARD_SIZE) {
                val idx = r * BOARD_SIZE + c
                val cx = left + (c + 0.5f) * cellSize
                val cy = top + (r + 0.5f) * cellSize
                cellRects[idx].set(cx - stoneRadius, cy - stoneRadius, cx + stoneRadius, cy + stoneRadius)
            }
        }
    }

    override fun update(dt: Float) {
        // Single player Bot move (White = 2)
        if (!session.isOnline && winner == 0 && turn == 2) {
            makeBotMove()
        }
    }

    private fun makeBotMove() {
        val move = getBestBotMove()
        if (move != -1) {
            applyMove(move, 2)
            checkGameState()
            if (winner == 0) turn = 1
            invalidate()
        }
    }

    private fun getBestBotMove(): Int {
        var bestScore = Int.MIN_VALUE
        var bestMove = -1
        val emptySpots = mutableListOf<Int>()
        for (i in board.indices) {
            if (board[i] == 0) emptySpots.add(i)
        }
        if (emptySpots.isEmpty()) return -1

        val center = 5 * BOARD_SIZE + 5
        if (board[center] == 0 && emptySpots.size == BOARD_SIZE * BOARD_SIZE) return center

        for (idx in emptySpots) {
            board[idx] = 2
            val scoreO = evaluateBoardForPlayer(2)
            board[idx] = 1
            val scoreD = evaluateBoardForPlayer(1)
            board[idx] = 0

            val totalScore = scoreO * 1.1f + scoreD
            if (totalScore > bestScore) {
                bestScore = totalScore.toInt()
                bestMove = idx
            }
        }
        return if (bestMove != -1) bestMove else emptySpots[Random.nextInt(emptySpots.size)]
    }

    private fun evaluateBoardForPlayer(player: Int): Int {
        var score = 0
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1))

        for (r in 0 until BOARD_SIZE) {
            for (c in 0 until BOARD_SIZE) {
                val idx = r * BOARD_SIZE + c
                if (board[idx] == player) {
                    for (d in dirs) {
                        var count = 1
                        var openEnds = 0
                        var nr = r + d[0]
                        var nc = c + d[1]
                        while (nr in 0 until BOARD_SIZE && nc in 0 until BOARD_SIZE) {
                            val nIdx = nr * BOARD_SIZE + nc
                            if (board[nIdx] == player) {
                                count++
                            } else {
                                if (board[nIdx] == 0) openEnds++
                                break
                            }
                            nr += d[0]
                            nc += d[1]
                        }
                        nr = r - d[0]
                        nc = c - d[1]
                        while (nr in 0 until BOARD_SIZE && nc in 0 until BOARD_SIZE) {
                            val nIdx = nr * BOARD_SIZE + nc
                            if (board[nIdx] == player) {
                                count++
                            } else {
                                if (board[nIdx] == 0) openEnds++
                                break
                            }
                            nr -= d[0]
                            nc -= d[1]
                        }

                        if (count >= 5) score += 100000
                        else if (count == 4) {
                            if (openEnds == 2) score += 10000
                            else if (openEnds == 1) score += 1000
                        } else if (count == 3) {
                            if (openEnds == 2) score += 500
                            else if (openEnds == 1) score += 50
                        } else if (count == 2) {
                            if (openEnds == 2) score += 20
                            else if (openEnds == 1) score += 5
                        }
                    }
                }
            }
        }
        return score
    }

    private fun applyMove(idx: Int, player: Int) {
        board[idx] = player
        lastMove = idx
    }

    private fun checkGameState() {
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1))
        for (r in 0 until BOARD_SIZE) {
            for (c in 0 until BOARD_SIZE) {
                val idx = r * BOARD_SIZE + c
                val p = board[idx]
                if (p == 0) continue

                for (d in dirs) {
                    val line = mutableListOf(idx)
                    var nr = r + d[0]
                    var nc = c + d[1]
                    while (nr in 0 until BOARD_SIZE && nc in 0 until BOARD_SIZE && board[nr * BOARD_SIZE + nc] == p) {
                        line.add(nr * BOARD_SIZE + nc)
                        nr += d[0]
                        nc += d[1]
                    }
                    if (line.size >= 5) {
                        winner = p
                        for (i in 0 until 5) {
                            winningStones[i] = line[i]
                        }
                        if (winner == 1) blackWins++ else whiteWins++
                        stopLoop()
                        return
                    }
                }
            }
        }

        var full = true
        for (i in board.indices) {
            if (board[i] == 0) {
                full = false
                break
            }
        }
        if (full) {
            winner = 3
            draws++
            stopLoop()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            if (winner != 0) {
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

            if (session.isOnline) {
                val mySeat = if (session.isHost) 1 else 2
                if (turn != mySeat) return true
            } else {
                if (turn == 2) return true
            }

            val x = e.x
            val y = e.y
            for (i in board.indices) {
                if (cellRects[i].contains(x, y) && board[i] == 0) {
                    if (session.isOnline) {
                        val mySeat = if (session.isHost) 1 else 2
                        if (session.isHost) {
                            applyMove(i, mySeat)
                            checkGameState()
                            if (winner == 0) turn = 3 - turn
                            broadcastState()
                        } else {
                            session.sendToHost("a|move|$i")
                        }
                    } else {
                        applyMove(i, turn)
                        checkGameState()
                        if (winner == 0) {
                            turn = 3 - turn
                            if (turn == 2) startLoop()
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
        for (i in board.indices) sb.append(board[i])
        val winStr = winningStones.joinToString(",")
        session.broadcast("s|$sb|$turn|$winner|$lastMove|$winStr")
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        val type = parts[0]
        if (type == "a" && parts.size >= 2) {
            val action = parts[1]
            if (action == "move" && parts.size >= 3 && session.isHost) {
                val idx = parts[2].toIntOrNull() ?: return
                val guestSeat = 2
                if (turn == guestSeat && board[idx] == 0) {
                    applyMove(idx, guestSeat)
                    checkGameState()
                    if (winner == 0) turn = 1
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
        } else if (type == "s" && parts.size >= 6 && !session.isHost) {
            val bStr = parts[1]
            for (i in board.indices) {
                board[i] = if (i < bStr.length) bStr[i] - '0' else 0
            }
            turn = parts[2].toIntOrNull() ?: 1
            winner = parts[3].toIntOrNull() ?: 0
            lastMove = parts[4].toIntOrNull() ?: -1
            val winParts = parts[5].split(",")
            for (i in 0 until 5) {
                winningStones[i] = if (i < winParts.size) winParts[i].toIntOrNull() ?: -1 else -1
            }
            if (winner != 0) stopLoop() else startLoop()
            invalidate()
        }
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        // Header Panel
        val headerRect = RectF(Ui.dp(12f), Ui.dp(70f), width.toFloat() - Ui.dp(12f), Ui.dp(130f))
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val scoreText = "Black (X): $blackWins  |  Draws: $draws  |  White (O): $whiteWins"
        Ui.textCenter(c, scoreText, width / 2f, Ui.dp(92f), Ui.dp(13f), Ui.TEXT, true)

        val statusStr = when (winner) {
            1 -> "Black Wins! Tap to Restart"
            2 -> "White Wins! Tap to Restart"
            3 -> "Draw! Tap to Restart"
            else -> if (turn == 1) "Turn: Black" else "Turn: White"
        }
        Ui.textCenter(c, statusStr, width / 2f, Ui.dp(116f), Ui.dp(13f), if (winner != 0) 0xFFFFD700.toInt() else Ui.MUTED, false)

        // Board Background
        c.drawRoundRect(boardRect, Ui.dp(12f), Ui.dp(12f), boardBgPaint)
        c.drawRoundRect(boardRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val left = boardRect.left
        val top = boardRect.top
        val right = boardRect.right
        val bottom = boardRect.bottom
        val step = (right - left) / BOARD_SIZE

        // Draw grid lines
        for (i in 0 until BOARD_SIZE) {
            val offset = (i + 0.5f) * step
            c.drawLine(left + offset, top + step * 0.5f, left + offset, bottom - step * 0.5f, gridPaint)
            c.drawLine(left + step * 0.5f, top + offset, right - step * 0.5f, top + offset, gridPaint)
        }

        // Draw star points (hoshis) for 11x11 (indices 2, 5, 8)
        val starIndices = intArrayOf(2, 5, 8)
        for (sr in starIndices) {
            for (sc in starIndices) {
                val sx = left + (sc + 0.5f) * step
                val sy = top + (sr + 0.5f) * step
                c.drawCircle(sx, sy, Ui.dp(3f), starPointPaint)
            }
        }

        // Draw stones
        val stoneRadius = step * 0.42f
        for (i in board.indices) {
            val p = board[i]
            if (p != 0) {
                val r = i / BOARD_SIZE
                val cIdx = i % BOARD_SIZE
                val cx = left + (cIdx + 0.5f) * step
                val cy = top + (r + 0.5f) * step

                if (p == 1) {
                    c.drawCircle(cx, cy + Ui.dp(1f), stoneRadius, blackStonePaint)
                    c.drawCircle(cx - stoneRadius * 0.3f, cy - stoneRadius * 0.3f, stoneRadius * 0.35f, blackHighlightPaint)
                } else {
                    c.drawCircle(cx, cy + Ui.dp(1.5f), stoneRadius, whiteShadowPaint)
                    c.drawCircle(cx, cy, stoneRadius, whiteStonePaint)
                }

                if (i == lastMove && winner == 0) {
                    c.drawCircle(cx, cy, Ui.dp(4f), lastMovePaint)
                }
            }
        }

        // Highlight winning 5 stones
        for (idx in winningStones) {
            if (idx != -1) {
                val r = idx / BOARD_SIZE
                val cIdx = idx % BOARD_SIZE
                val cx = left + (cIdx + 0.5f) * step
                val cy = top + (r + 0.5f) * step
                c.drawCircle(cx, cy, stoneRadius + Ui.dp(2f), winHighlightPaint)
            }
        }

        buttons.draw(c)
    }
}
