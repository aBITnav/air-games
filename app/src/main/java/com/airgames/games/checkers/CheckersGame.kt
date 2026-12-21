// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.checkers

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

class CheckersGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "checkers",
            name = "Checkers",
            tagline = "Classic 8×8 jump & king",
            color = 0xFFC0392B.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> CheckersGame(app, session) }
    }

    // Board representation: 64 squares (row 0..7, col 0..7 => idx = row * 8 + col)
    // 0: empty, 1: Red piece (player 0), 2: Red king, 3: Cream piece (player 1), 4: Cream king
    private val board = IntArray(64)
    private var turn = 0 // 0: Red, 1: Cream/Blue
    private var winner = -1 // -1: active, 0: Red wins, 1: Cream wins, 2: Draw
    private var selectedIdx = -1
    private var forcedJumpPiece = -1 // If a jump was made and multi-jump is possible, lock to this piece (-1 otherwise)

    private val legalMoves = ArrayList<Move>()
    private class Move(val from: Int, val to: Int, val isJump: Int, val jumped: Int)

    private var redWins = 0
    private var creamWins = 0

    // UI elements
    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val squareRects = Array(64) { RectF() }

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val boardBgPaint = Paint().apply { color = 0xFF2C3E50.toInt(); style = Paint.Style.FILL }
    private val lightSquarePaint = Paint().apply { color = 0xFFE0D0C0.toInt(); style = Paint.Style.FILL }
    private val darkSquarePaint = Paint().apply { color = 0xFF7F5539.toInt(); style = Paint.Style.FILL }
    private val selectedSquarePaint = Paint().apply { color = 0xAA27AE60.toInt(); style = Paint.Style.FILL }
    private val targetSquarePaint = Paint().apply { color = 0xAA2ECC71.toInt(); style = Paint.Style.FILL }
    private val forcedTargetPaint = Paint().apply { color = 0xAAE74C3C.toInt(); style = Paint.Style.FILL }

    private val redPiecePaint = Paint().apply { color = 0xFFE74C3C.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val redInnerPaint = Paint().apply { color = 0xFFC0392B.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val creamPiecePaint = Paint().apply { color = 0xFFECF0F1.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val creamInnerPaint = Paint().apply { color = 0xFFBDC3C7.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val crownPaint = Paint().apply { color = 0xFFF1C40F.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val crownStroke = Paint().apply { color = 0xFFB7950B.toInt(); strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE; isAntiAlias = true }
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
        for (i in 0..63) board[i] = 0
        // Setup initial pieces
        // Red pieces at rows 0..2 on dark squares
        for (r in 0..2) {
            for (col in 0..7) {
                if ((r + col) % 2 == 1) {
                    board[r * 8 + col] = 1
                }
            }
        }
        // Cream pieces at rows 5..7 on dark squares
        for (r in 5..7) {
            for (col in 0..7) {
                if ((r + col) % 2 == 1) {
                    board[r * 8 + col] = 3
                }
            }
        }
        turn = 0
        winner = -1
        selectedIdx = -1
        forcedJumpPiece = -1
        updateLegalMoves()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val side = min(w, h) * 0.82f
        val left = (w - side) / 2f
        val top = (h - side) / 2f + Ui.dp(20f)
        boardRect.set(left, top, left + side, top + side)

        val cellSize = side / 8f
        for (r in 0..7) {
            for (c in 0..7) {
                val idx = r * 8 + c
                val cl = left + c * cellSize
                val ct = top + r * cellSize
                squareRects[idx].set(cl, ct, cl + cellSize, ct + cellSize)
            }
        }
    }

    private fun isRed(piece: Int) = piece == 1 || piece == 2
    private fun isCream(piece: Int) = piece == 3 || piece == 4
    private fun isKing(piece: Int) = piece == 2 || piece == 4

    private fun updateLegalMoves() {
        legalMoves.clear()
        val hasJump = calculateMovesForPlayer(turn, legalMoves, true)
        if (!hasJump) {
            calculateMovesForPlayer(turn, legalMoves, false)
        }

        // If locked to a forced jump piece (multi-jump chain), filter moves only for that piece
        if (forcedJumpPiece != -1) {
            val iterator = legalMoves.iterator()
            while (iterator.hasNext()) {
                val m = iterator.next()
                if (m.from != forcedJumpPiece || m.isJump == 0) {
                    iterator.remove()
                }
            }
        }
    }

    private fun calculateMovesForPlayer(player: Int, list: ArrayList<Move>, jumpOnly: Boolean): Boolean {
        var foundJump = false
        for (i in 0..63) {
            val p = board[i]
            if (p == 0) continue
            val isP1Red = isRed(p)
            if ((player == 0 && !isP1Red) || (player == 1 && isP1Red)) continue

            val r = i / 8
            val col = i % 8
            val isK = isKing(p)

            val dirs = ArrayList<Int>()
            if (isP1Red || isK) {
                dirs.add(1) // Down
            }
            if (!isP1Red || isK) {
                dirs.add(-1) // Up
            }

            for (dr in dirs) {
                for (dc in intArrayOf(-1, 1)) {
                    // Check jump first
                    val jR = r + dr * 2
                    val jC = col + dc * 2
                    if (jR in 0..7 && jC in 0..7) {
                        val midR = r + dr
                        val midC = col + dc
                        val midIdx = midR * 8 + midC
                        val targetIdx = jR * 8 + jC
                        val midP = board[midIdx]
                        val targetP = board[targetIdx]

                        if (midP != 0 && targetP == 0) {
                            val midIsRed = isRed(midP)
                            if (midIsRed != isP1Red) {
                                list.add(Move(i, targetIdx, 1, midIdx))
                                foundJump = true
                            }
                        }
                    }

                    // Check normal step if not jumpOnly
                    if (!jumpOnly) {
                        val sR = r + dr
                        val sC = col + dc
                        if (sR in 0..7 && sC in 0..7) {
                            val targetIdx = sR * 8 + sC
                            if (board[targetIdx] == 0) {
                                list.add(Move(i, targetIdx, 0, -1))
                            }
                        }
                    }
                }
            }
        }
        return foundJump
    }

    override fun update(dt: Float) {
        // AI move check for single player (if player 1 and not online)
        if (!session.isOnline && winner == -1 && turn == 1) {
            makeBotMove()
        }
    }

    private fun makeBotMove() {
        if (legalMoves.isEmpty()) return
        // Pick best move: prioritize jumps, then random
        val jumps = ArrayList<Move>()
        for (m in legalMoves) {
            if (m.isJump == 1) jumps.add(m)
        }

        val chosen = if (jumps.isNotEmpty()) {
            jumps[Random.nextInt(jumps.size)]
        } else {
            legalMoves[Random.nextInt(legalMoves.size)]
        }

        applyMoveAndContinue(chosen.from, chosen.to)
    }

    private fun applyMoveAndContinue(from: Int, to: Int) {
        var m: Move? = null
        for (move in legalMoves) {
            if (move.from == from && move.to == to) {
                m = move
                break
            }
        }
        if (m == null) return

        val piece = board[m.from]
        board[m.from] = 0
        board[m.to] = piece

        var wasJump = false
        if (m.isJump == 1) {
            board[m.jumped] = 0
            // Check for multi-jump opportunity for this same piece
            val extraJumps = ArrayList<Move>()
            forcedJumpPiece = m.to
            calculateMovesForPlayer(turn, extraJumps, true)
            // Filter extraJumps for m.to
            var hasMoreJumps = false
            for (ej in extraJumps) {
                if (ej.from == m.to && ej.isJump == 1) {
                    hasMoreJumps = true
                    break
                }
            }
            if (hasMoreJumps) {
                wasJump = true
            }
        }

        // King promotion
        val toRow = m.to / 8
        if (piece == 1 && toRow == 7) board[m.to] = 2
        if (piece == 3 && toRow == 0) board[m.to] = 4

        if (wasJump) {
            selectedIdx = m.to
            updateLegalMoves()
            invalidate()
        } else {
            forcedJumpPiece = -1
            selectedIdx = -1
            turn = 1 - turn
            updateLegalMoves()
            checkGameOver()
            if (session.isOnline && session.isHost) {
                broadcastState()
            }
            invalidate()
        }
    }

    private fun checkGameOver() {
        var redCount = 0
        var creamCount = 0
        for (i in 0..63) {
            if (isRed(board[i])) redCount++
            if (isCream(board[i])) creamCount++
        }

        if (redCount == 0) {
            winner = 1
            creamWins++
        } else if (creamCount == 0) {
            winner = 0
            redWins++
        } else if (legalMoves.isEmpty()) {
            winner = 1 - turn
            if (winner == 0) redWins++ else creamWins++
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val bStr = StringBuilder()
        for (i in 0..63) {
            bStr.append(board[i])
        }
        session.broadcast("s|$bStr|$turn|$winner|$redWins|$creamWins")
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (e.action != MotionEvent.ACTION_DOWN) return true

        if (winner != -1) {
            if (session.isOnline) {
                if (session.isHost) {
                    resetGame()
                    broadcastState()
                    startLoop()
                    invalidate()
                } else {
                    session.sendToHost("a|restart")
                }
            } else {
                resetGame()
                startLoop()
                invalidate()
            }
            return true
        }

        if (session.isOnline) {
            val mySeat = if (session.isHost) 0 else 1
            if (turn != mySeat) return true
        } else {
            if (turn == 1) return true
        }

        val x = e.x
        val y = e.y

        for (i in 0..63) {
            if (squareRects[i].contains(x, y)) {
                handleSquareClick(i)
                break
            }
        }
        return true
    }

    private fun handleSquareClick(idx: Int) {
        val p = board[idx]
        val isP1Red = isRed(p)
        val isMyPiece = (turn == 0 && isP1Red) || (turn == 1 && isCream(p))

        if (isMyPiece) {
            if (forcedJumpPiece != -1 && idx != forcedJumpPiece) {
                return
            }
            selectedIdx = idx
            invalidate()
        } else if (selectedIdx != -1 && board[idx] == 0) {
            var isLegal = false
            for (m in legalMoves) {
                if (m.from == selectedIdx && m.to == idx) {
                    isLegal = true
                    break
                }
            }

            if (isLegal) {
                if (session.isOnline && !session.isHost) {
                    session.sendToHost("a|move|$selectedIdx|$idx")
                } else {
                    applyMoveAndContinue(selectedIdx, idx)
                }
            }
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        val type = parts[0]

        if (type == "a" && parts.size >= 4) {
            val action = parts[1]
            if (action == "move" && session.isHost) {
                val from = parts[2].toIntOrNull() ?: return
                val to = parts[3].toIntOrNull() ?: return
                val guestSeat = 1
                if (turn == guestSeat) {
                    var legal = false
                    for (m in legalMoves) {
                        if (m.from == from && m.to == to) {
                            legal = true
                            break
                        }
                    }
                    if (legal) {
                        applyMoveAndContinue(from, to)
                    }
                }
            } else if (action == "restart" && session.isHost) {
                resetGame()
                broadcastState()
                startLoop()
                invalidate()
            }
        } else if (type == "s" && parts.size >= 6 && !session.isHost) {
            val bStr = parts[1]
            for (i in 0..63) {
                board[i] = bStr[i].toString().toIntOrNull() ?: 0
            }
            turn = parts[2].toIntOrNull() ?: 0
            winner = parts[3].toIntOrNull() ?: -1
            redWins = parts[4].toIntOrNull() ?: 0
            creamWins = parts[5].toIntOrNull() ?: 0
            updateLegalMoves()
            if (winner != -1) stopLoop() else startLoop()
            invalidate()
        }
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        val headerRect = RectF(Ui.dp(12f), Ui.dp(70f), width.toFloat() - Ui.dp(12f), Ui.dp(130f))
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val scoreStr = "Red: $redWins  |  Cream: $creamWins"
        Ui.textCenter(c, scoreStr, width / 2f, Ui.dp(92f), Ui.dp(14f), Ui.TEXT, true)

        val turnStr = when (winner) {
            0 -> "Red Wins! Tap to Play Again"
            1 -> "Cream Wins! Tap to Play Again"
            2 -> "Draw! Tap to Play Again"
            else -> if (turn == 0) "Turn: Red" else "Turn: Cream"
        }
        Ui.textCenter(c, turnStr, width / 2f, Ui.dp(116f), Ui.dp(13f), if (winner != -1) 0xFFFFD740.toInt() else Ui.MUTED, false)

        c.drawRoundRect(boardRect, Ui.dp(12f), Ui.dp(12f), boardBgPaint)

        for (r in 0..7) {
            for (col in 0..7) {
                val idx = r * 8 + col
                val rect = squareRects[idx]
                val isDark = (r + col) % 2 == 1

                val paint = if (!isDark) lightSquarePaint else darkSquarePaint
                c.drawRect(rect, paint)

                if (idx == selectedIdx) {
                    c.drawRect(rect, selectedSquarePaint)
                }

                if (selectedIdx != -1) {
                    for (m in legalMoves) {
                        if (m.from == selectedIdx && m.to == idx) {
                            if (m.isJump == 1) {
                                c.drawRect(rect, forcedTargetPaint)
                            } else {
                                c.drawRect(rect, targetSquarePaint)
                            }
                        }
                    }
                }

                val p = board[idx]
                if (p != 0) {
                    val cx = rect.centerX()
                    val cy = rect.centerY()
                    val radius = rect.width() * 0.38f

                    val outerP = if (isRed(p)) redPiecePaint else creamPiecePaint
                    val innerP = if (isRed(p)) redInnerPaint else creamInnerPaint

                    c.drawCircle(cx, cy, radius, outerP)
                    c.drawCircle(cx, cy, radius * 0.75f, innerP)

                    if (isKing(p)) {
                        c.drawCircle(cx, cy, radius * 0.35f, crownPaint)
                        c.drawCircle(cx, cy, radius * 0.35f, crownStroke)
                    }
                }
            }
        }

        buttons.draw(c)
    }
}
