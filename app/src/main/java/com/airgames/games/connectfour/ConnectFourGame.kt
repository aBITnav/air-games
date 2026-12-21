// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.connectfour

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
import kotlin.math.abs
import kotlin.math.min

/**
 * Connect Four game implementation.
 * 7 columns × 6 rows. Red vs Gold. Winning 4 highlighted.
 */
class ConnectFourGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "connect4",
            name = "Connect Four",
            tagline = "Drop discs, line up four",
            color = 0xFF3A86FF.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> ConnectFourGame(app, session) }

        private const val COLS = 7
        private const val ROWS = 6
    }

    // Board state: 0 = empty, 1 = Player 1 (Red), 2 = Player 2 (Gold)
    private val board = Array(COLS) { IntArray(ROWS) }
    
    // Game state
    private var turn = 1 // 1 or 2
    private var winner = 0 // 0 = playing, 1 = P1 wins, 2 = P2 wins, 3 = draw
    private val winningCells = BooleanArray(COLS * ROWS)
    
    // Scores
    private var p1Score = 0
    private var p2Score = 0

    // Layout metrics
    private val boardRect = RectF()
    private var cellRadius = 0f
    private var cellSpacing = 0f
    private var startX = 0f
    private var startY = 0f

    // UI Buttons
    private val buttons = ButtonSet()
    private val restartBtn = Button("Play Again", Ui.ACCENT) {
        resetGame()
    }

    // Drop animation
    private var droppingCol = -1
    private var droppingRow = -1
    private var droppingPlayer = 0
    private var dropYAnim = 0f
    private var targetYAnim = 0f
    private var animating = false

    // Preallocated paints
    private val paintBoard = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF22326C.toInt() }
    private val paintHole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BG }
    private val paintP1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF4B5C.toInt() } // Coral-red
    private val paintP2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB703.toInt() } // Amber-gold
    private val paintHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(4f)
        color = 0xFFFFFFFF.toInt()
    }

    init {
        buttons.add(restartBtn)
        restartBtn.visible = false
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        
        // Board area sizing (leave room for top HUD and bottom buttons/scores)
        val hudH = Ui.dp(80f)
        val botH = Ui.dp(100f)
        val availW = w.toFloat() - Ui.dp(24f)
        val availH = h.toFloat() - hudH - botH - Ui.dp(24f)

        // 7 columns by 6 rows aspect ratio
        val maxCellW = availW / COLS.toFloat()
        val maxCellH = availH / ROWS.toFloat()
        val cellSize = min(maxCellW, maxCellH)

        val totalBoardW = cellSize * COLS
        val totalBoardH = cellSize * ROWS

        startX = (w - totalBoardW) / 2f
        startY = hudH + (availH - totalBoardH) / 2f
        boardRect.set(startX, startY, startX + totalBoardW, startY + totalBoardH)
        cellRadius = cellSize * 0.4f
        cellSpacing = cellSize

        // Restart button
        val btnW = min(w - Ui.dp(48f), Ui.dp(220f))
        val btnH = Ui.dp(48f)
        restartBtn.rect.set((w - btnW) / 2f, h - btnH - Ui.dp(24f), (w + btnW) / 2f, h - Ui.dp(24f))
    }

    private fun resetGame() {
        for (c in 0 until COLS) {
            for (r in 0 until ROWS) {
                board[c][r] = 0
            }
        }
        winner = 0
        winningCells.fill(false)
        turn = 1
        animating = false
        restartBtn.visible = false

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    override fun update(dt: Float) {
        if (animating) {
            dropYAnim += (targetYAnim - dropYAnim) * dt * 20f
            if (abs(targetYAnim - dropYAnim) < 2f) {
                dropYAnim = targetYAnim
                animating = false
                board[droppingCol][droppingRow] = droppingPlayer
                checkWinOrSwitch()
            }
            invalidate()
        }
    }

    private fun checkWinOrSwitch() {
        val w = checkWinner()
        if (w != 0) {
            winner = w
            restartBtn.visible = true
            if (w == 1) p1Score++
            else if (w == 2) p2Score++
        } else {
            turn = if (turn == 1) 2 else 1
            if (!session.isOnline && turn == 2 && winner == 0) {
                post(400) { makeBotMove() }
            }
        }

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun makeBotMove() {
        if (winner != 0 || turn != 2) return

        var col = findWinningMove(2)
        if (col == -1) {
            col = findWinningMove(1)
        }
        if (col == -1) {
            val colsOrder = listOf(3, 2, 4, 1, 5, 0, 6)
            for (c in colsOrder) {
                if (board[c][0] == 0) {
                    col = c
                    break
                }
            }
        }

        if (col != -1) {
            dropDisc(col, 2)
        }
    }

    private fun findWinningMove(player: Int): Int {
        for (c in 0 until COLS) {
            val r = getLowestEmptyRow(c)
            if (r != -1) {
                board[c][r] = player
                val isWin = checkWinner() == player
                board[c][r] = 0
                if (isWin) return c
            }
        }
        return -1
    }

    private fun getLowestEmptyRow(col: Int): Int {
        for (r in ROWS - 1 downTo 0) {
            if (board[col][r] == 0) return r
        }
        return -1
    }

    private fun dropDisc(col: Int, player: Int) {
        val row = getLowestEmptyRow(col)
        if (row == -1 || winner != 0 || animating) return

        if (session.isOnline && !session.isHost && session.localId != 1) {
            session.sendToHost("a|col|$col")
            return
        }

        if (session.isOnline && session.isHost && player != turn) return

        droppingCol = col
        droppingRow = row
        droppingPlayer = player
        dropYAnim = startY - cellSpacing
        targetYAnim = startY + colRowToY(row)
        animating = true

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
        invalidate()
    }

    private fun colRowToY(row: Int): Float {
        return row * cellSpacing + cellSpacing / 2f
    }

    private fun checkWinner(): Int {
        winningCells.fill(false)
        var hasEmpty = false

        for (c in 0 until COLS) {
            for (r in 0 until ROWS) {
                val p = board[c][r]
                if (p == 0) {
                    hasEmpty = true
                    continue
                }

                if (c + 3 < COLS && p == board[c+1][r] && p == board[c+2][r] && p == board[c+3][r]) {
                    markWin(c, r, 1, 0)
                    return p
                }
                if (r + 3 < ROWS && p == board[c][r+1] && p == board[c][r+2] && p == board[c][r+3]) {
                    markWin(c, r, 0, 1)
                    return p
                }
                if (c + 3 < COLS && r + 3 < ROWS && p == board[c+1][r+1] && p == board[c+2][r+2] && p == board[c+3][r+3]) {
                    markWin(c, r, 1, 1)
                    return p
                }
                if (c - 3 >= 0 && r + 3 < ROWS && p == board[c-1][r+1] && p == board[c-2][r+2] && p == board[c-3][r+3]) {
                    markWin(c, r, -1, 1)
                    return p
                }
            }
        }

        if (!hasEmpty) return 3
        return 0
    }

    private fun markWin(startC: Int, startR: Int, dc: Int, dr: Int) {
        for (i in 0..3) {
            val c = startC + i * dc
            val r = startR + i * dr
            winningCells[c * ROWS + r] = true
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        val w = width.toFloat()

        Ui.textCenter(c, "Connect Four", w / 2f, Ui.dp(32f), Ui.dp(20f), Ui.TEXT, bold = true)
        
        val statusText = when {
            winner == 1 -> if (session.isOnline) "${session.nameOf(1)} Wins!" else "Red Wins!"
            winner == 2 -> if (session.isOnline) "${session.nameOf(if (session.players.size > 1) session.players[1].id else 2)} Wins!" else (if (session.isOnline) "Player 2 Wins!" else "Bot Wins!")
            winner == 3 -> "It's a Draw!"
            else -> {
                val pName = if (turn == 1) (if (session.isOnline && session.players.isNotEmpty()) session.players[0].name else "Red")
                            else (if (session.isOnline && session.players.size > 1) session.players[1].name else (if (session.isOnline) "Player 2" else "Bot"))
                "$pName's Turn"
            }
        }
        val statusColor = if (turn == 1) paintP1.color else paintP2.color
        Ui.textCenter(c, statusText, w / 2f, Ui.dp(60f), Ui.dp(14f), if (winner != 0) Ui.TEXT else statusColor, bold = true)

        val p1Label = if (session.isOnline && session.players.isNotEmpty()) session.players[0].name else "Red"
        val p2Label = if (session.isOnline && session.players.size > 1) session.players[1].name else (if (session.isOnline) "Player 2" else "Bot")
        Ui.textLeft(c, "$p1Label: $p1Score", Ui.dp(20f), Ui.dp(32f), Ui.dp(13f), paintP1.color, bold = true)
        val p2W = Ui.text.measureText("$p2Label: $p2Score")
        Ui.textLeft(c, "$p2Label: $p2Score", w - Ui.dp(20f) - p2W, Ui.dp(32f), Ui.dp(13f), paintP2.color, bold = true)

        val r = Ui.dp(16f)
        c.drawRoundRect(boardRect, r, r, paintBoard)

        for (col in 0 until COLS) {
            for (row in 0 until ROWS) {
                val cx = startX + col * cellSpacing + cellSpacing / 2f
                val cy = startY + row * cellSpacing + cellSpacing / 2f

                if (animating && droppingCol == col && droppingRow == row) continue

                val pVal = board[col][row]
                if (pVal == 0) {
                    c.drawCircle(cx, cy, cellRadius, paintHole)
                } else {
                    val paintDisc = if (pVal == 1) paintP1 else paintP2
                    c.drawCircle(cx, cy, cellRadius, paintDisc)
                    
                    if (winningCells[col * ROWS + row]) {
                        c.drawCircle(cx, cy, cellRadius * 0.75f, paintHighlight)
                    }
                }
            }
        }

        if (animating) {
            val cx = startX + droppingCol * cellSpacing + cellSpacing / 2f
            val paintDisc = if (droppingPlayer == 1) paintP1 else paintP2
            c.drawCircle(cx, dropYAnim, cellRadius, paintDisc)
        }

        val backRect = RectF(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        Ui.roundRect(c, backRect, Ui.dp(12f), Ui.CARD)
        Ui.textCenter(c, "‹", backRect.centerX(), backRect.centerY() - Ui.dp(2f), Ui.dp(24f), Ui.TEXT)

        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        val x = e.x
        val y = e.y

        if (e.action == MotionEvent.ACTION_UP) {
            if (x >= Ui.dp(12f) && x <= Ui.dp(54f) && y >= Ui.dp(12f) && y <= Ui.dp(54f)) {
                app.back()
                return true
            }
        }

        if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) {
            if (winner == 0 && !animating) {
                if (session.isOnline) {
                    val myIndex = if (session.localId == session.players.getOrNull(0)?.id) 1 else 2
                    if (turn != myIndex) return true
                } else {
                    if (turn == 2) return true
                }

                if (x >= startX && x <= startX + COLS * cellSpacing && y >= startY && y <= startY + ROWS * cellSpacing) {
                    val col = ((x - startX) / cellSpacing).toInt()
                    if (col in 0 until COLS) {
                        dropDisc(col, turn)
                        return true
                    }
                }
            }
        }

        return true
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return

        when (parts[0]) {
            "s" -> {
                if (parts.size >= 4 && !session.isHost) {
                    val boardStr = parts[1]
                    if (boardStr.length == COLS * ROWS) {
                        var idx = 0
                        for (c in 0 until COLS) {
                            for (r in 0 until ROWS) {
                                board[c][r] = boardStr[idx++] - '0'
                            }
                        }
                    }
                    turn = parts[2].toIntOrNull() ?: 1
                    winner = parts[3].toIntOrNull() ?: 0
                    if (winner != 0) {
                        restartBtn.visible = true
                    } else {
                        restartBtn.visible = false
                    }
                    invalidate()
                }
            }
            "a" -> {
                if (session.isHost) {
                    if (parts.size >= 3 && parts[1] == "col") {
                        val col = parts[2].toIntOrNull() ?: -1
                        val myIndex = if (from == session.players.getOrNull(0)?.id) 1 else 2
                        if (col in 0 until COLS && turn == myIndex && winner == 0 && !animating) {
                            dropDisc(col, myIndex)
                        }
                    } else if (parts.size >= 2 && parts[1] == "restart") {
                        resetGame()
                    }
                }
            }
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val sb = StringBuilder("s|")
        for (c in 0 until COLS) {
            for (r in 0 until ROWS) {
                sb.append(board[c][r])
            }
        }
        sb.append("|$turn|$winner")
        session.broadcast(sb.toString())
    }

    override fun onPlayerLeft(id: Int) {
        if (winner == 0) {
            winner = if (session.localId == id) 2 else 1
            restartBtn.visible = true
            invalidate()
        }
    }
}
