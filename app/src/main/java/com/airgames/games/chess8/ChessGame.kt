// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.chess8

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

class ChessGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "chess8",
            name = "Chess",
            tagline = "Full classic 8×8 chess",
            color = 0xFF343A40.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> ChessGame(app, session) }
    }

    // 8x8 Board: 64 squares (row 0..7, col 0..7 => idx = row * 8 + col)
    // Pieces: 0 = empty, positive = White (1=Pawn, 2=Knight, 3=Bishop, 4=Rook, 5=Queen, 6=King)
    // Negative = Black (-1=Pawn, -2=Knight, -3=Bishop, -4=Rook, -5=Queen, -6=King)
    private val board = IntArray(64)
    private var turn = 0 // 0: White, 1: Black
    private var winner = -1 // -1: active, 0: White wins, 1: Black wins, 2: Draw
    private var selectedIdx = -1

    // State for castling and en passant
    private var whiteKMoved = false
    private var whiteR1Moved = false
    private var whiteR2Moved = false
    private var blackKMoved = false
    private var blackR1Moved = false
    private var blackR2Moved = false
    private var enPassantCol = -1 // column (0..7) where en passant capture is possible (-1 if none)

    private val legalMoves = ArrayList<Move>()
    private class Move(val from: Int, val to: Int, val promotion: Int = 0)

    private val history = ArrayList<BoardStateData>()
    private class BoardStateData(
        val board: IntArray,
        val turn: Int,
        val wk: Boolean, val wr1: Boolean, val wr2: Boolean,
        val bk: Boolean, val br1: Boolean, val br2: Boolean,
        val ep: Int
    )

    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val squareRects = Array(64) { RectF() }

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val lightSquarePaint = Paint().apply { color = 0xFFEFE9D8.toInt(); style = Paint.Style.FILL }
    private val darkSquarePaint = Paint().apply { color = 0xFF7A9A60.toInt(); style = Paint.Style.FILL }
    private val selectedSquarePaint = Paint().apply { color = 0xAA28A745.toInt(); style = Paint.Style.FILL }
    private val targetSquarePaint = Paint().apply { color = 0xAA17A2B8.toInt(); style = Paint.Style.FILL }
    private val lastMovePaint = Paint().apply { color = 0x55FFC107.toInt(); style = Paint.Style.FILL }

    private val whitePiecePaint = Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val whiteTextPaint = Paint().apply { color = 0xFF111111.toInt(); textAlign = Paint.Align.CENTER; isAntiAlias = true }
    private val blackPiecePaint = Paint().apply { color = 0xFF222222.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val blackTextPaint = Paint().apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isAntiAlias = true }

    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }

    private var lastMoveFrom = -1
    private var lastMoveTo = -1
    private var messageText = ""
    private var messageTimer = 0f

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

        buttons.add(Button("Undo", Ui.CARD, null) {
            undoMove()
        })

        buttons.add(Button("New", Ui.CARD, null) {
            if (session.isOnline) {
                if (session.isHost) {
                    session.broadcast("a|restart")
                    resetGame()
                }
            } else {
                resetGame()
            }
        })
    }

    private fun resetGame() {
        for (i in 0..63) board[i] = 0
        // Black pieces (row 0)
        board[0] = -4; board[1] = -2; board[2] = -3; board[3] = -5; board[4] = -6; board[5] = -3; board[6] = -2; board[7] = -4
        // Black pawns (row 1)
        for (c in 0..7) board[8 + c] = -1
        // White pawns (row 6)
        for (c in 0..7) board[48 + c] = 1
        // White pieces (row 7)
        board[56] = 4; board[57] = 2; board[58] = 3; board[59] = 5; board[60] = 6; board[61] = 3; board[62] = 2; board[63] = 4

        turn = 0
        winner = -1
        selectedIdx = -1
        whiteKMoved = false; whiteR1Moved = false; whiteR2Moved = false
        blackKMoved = false; blackR1Moved = false; blackR2Moved = false
        enPassantCol = -1
        lastMoveFrom = -1
        lastMoveTo = -1
        history.clear()
        messageText = ""
        computeLegalMoves()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(16f)
        val topArea = Ui.dp(70f)
        val bottomArea = Ui.dp(80f)
        val availW = w - margin * 2
        val availH = h - topArea - bottomArea - margin

        val boardSize = min(availW, availH)
        val left = (w - boardSize) / 2f
        val top = topArea + (availH - boardSize) / 2f
        boardRect.set(left, top, left + boardSize, top + boardSize)

        val sqSize = boardSize / 8f
        for (r in 0..8) {
            for (c in 0..8) {
                if (r < 8 && c < 8) {
                    val idx = r * 8 + c
                    squareRects[idx].set(
                        boardRect.left + c * sqSize,
                        boardRect.top + r * sqSize,
                        boardRect.left + (c + 1) * sqSize,
                        boardRect.top + (r + 1) * sqSize
                    )
                }
            }
        }

        val btnW = Ui.dp(100f)
        val btnH = Ui.dp(44f)
        val btnY = h - Ui.dp(60f)
        val totalW = btnW * 2 + Ui.dp(16f)
        val startX = (w - totalW) / 2f

        if (buttons.items.size >= 3) {
            buttons.items[1].rect.set(startX, btnY, startX + btnW, btnY + btnH)
            buttons.items[2].rect.set(startX + btnW + Ui.dp(16f), btnY, startX + totalW, btnY + btnH)
        }
    }

    override fun update(dt: Float) {
        if (messageTimer > 0f) {
            messageTimer -= dt
            if (messageTimer <= 0f) messageText = ""
        }

        if (winner == -1 && !session.isOnline && turn == 1) {
            makeAIMove()
        }
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val statusBg = RectF(Ui.dp(70f), Ui.dp(12f), width.toFloat() - Ui.dp(12f), Ui.dp(54f))
        c.drawRoundRect(statusBg, Ui.dp(8f), Ui.dp(8f), panelPaint)
        c.drawRoundRect(statusBg, Ui.dp(8f), Ui.dp(8f), panelStroke)

        val statusStr = when {
            winner == 0 -> "White Wins by Checkmate!"
            winner == 1 -> "Black Wins by Checkmate!"
            winner == 2 -> "Draw / Stalemate!"
            isInCheck(turn) -> if (turn == 0) "White is in CHECK!" else "Black is in CHECK!"
            else -> if (turn == 0) "White's Turn" else "Black's Turn"
        }
        Ui.textCenter(c, statusStr, statusBg.centerX(), statusBg.centerY(), Ui.dp(16f), Ui.TEXT, true)

        val frameRect = RectF(boardRect.left - Ui.dp(4f), boardRect.top - Ui.dp(4f), boardRect.right + Ui.dp(4f), boardRect.bottom + Ui.dp(4f))
        c.drawRoundRect(frameRect, Ui.dp(6f), Ui.dp(6f), panelPaint)
        c.drawRoundRect(frameRect, Ui.dp(6f), Ui.dp(6f), panelStroke)

        for (i in 0..63) {
            val sq = squareRects[i]
            val r = i / 8
            val col = i % 8
            val isDark = (r + col) % 2 == 1
            c.drawRect(sq, if (isDark) darkSquarePaint else lightSquarePaint)

            if (i == lastMoveFrom || i == lastMoveTo) {
                c.drawRect(sq, lastMovePaint)
            }
            if (i == selectedIdx) {
                c.drawRect(sq, selectedSquarePaint)
            }
        }

        for (m in legalMoves) {
            if (m.from == selectedIdx) {
                val sq = squareRects[m.to]
                c.drawRect(sq, targetSquarePaint)
            }
        }

        for (i in 0..63) {
            val p = board[i]
            if (p != 0) {
                val sq = squareRects[i]
                val cx = sq.centerX()
                val cy = sq.centerY()
                val radius = sq.width() * 0.38f

                val isWhite = p > 0
                c.drawCircle(cx, cy, radius, if (isWhite) whitePiecePaint else blackPiecePaint)
                c.drawCircle(cx, cy, radius, panelStroke)

                val glyph = getPieceGlyph(p)
                val paint = if (isWhite) whiteTextPaint else blackTextPaint
                paint.textSize = sq.width() * 0.55f
                c.drawText(glyph, cx, cy + sq.width() * 0.18f, paint)
            }
        }

        if (messageText.isNotEmpty()) {
            val msgRect = RectF(width / 2f - Ui.dp(140f), boardRect.centerY() - Ui.dp(25f), width / 2f + Ui.dp(140f), boardRect.centerY() + Ui.dp(25f))
            c.drawRoundRect(msgRect, Ui.dp(8f), Ui.dp(8f), panelPaint)
            c.drawRoundRect(msgRect, Ui.dp(8f), Ui.dp(8f), panelStroke)
            Ui.textCenter(c, messageText, msgRect.centerX(), msgRect.centerY(), Ui.dp(16f), Ui.ACCENT, true)
        }

        buttons.draw(c)
    }

    private fun getPieceGlyph(p: Int): String {
        return when (p) {
            1 -> "♙"; 2 -> "♘"; 3 -> "♗"; 4 -> "♖"; 5 -> "♕"; 6 -> "♔"
            -1 -> "♟"; -2 -> "♞"; -3 -> "♝"; -4 -> "♜"; -5 -> "♛"; -6 -> "♚"
            else -> ""
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            if (winner != -1) return true

            if (session.isOnline) {
                val myRole = if (session.isHost) 0 else 1
                if (turn != myRole) return true
            } else {
                if (turn == 1) return true
            }

            val x = e.x
            val y = e.y

            if (!boardRect.contains(x, y)) {
                selectedIdx = -1
                return true
            }

            val sqSize = boardRect.width() / 8f
            val col = ((x - boardRect.left) / sqSize).toInt()
            val row = ((y - boardRect.top) / sqSize).toInt()
            if (col !in 0..7 || row !in 0..7) return true

            val idx = row * 8 + col
            val piece = board[idx]

            if (selectedIdx == -1) {
                if ((turn == 0 && piece > 0) || (turn == 1 && piece < 0)) {
                    selectedIdx = idx
                }
            } else {
                if (idx == selectedIdx) {
                    selectedIdx = -1
                    return true
                }

                val foundMove = legalMoves.find { it.from == selectedIdx && it.to == idx }
                if (foundMove != null) {
                    executeMove(foundMove)
                    selectedIdx = -1
                } else {
                    if ((turn == 0 && piece > 0) || (turn == 1 && piece < 0)) {
                        selectedIdx = idx
                    } else {
                        selectedIdx = -1
                    }
                }
            }
            invalidate()
            return true
        }
        return false
    }

    private fun executeMove(m: Move) {
        history.add(BoardStateData(
            board.clone(), turn,
            whiteKMoved, whiteR1Moved, whiteR2Moved,
            blackKMoved, blackR1Moved, blackR2Moved,
            enPassantCol
        ))

        val movingPiece = board[m.from]
        val targetPiece = board[m.to]

        if (abs(movingPiece) == 6 && abs(m.from - m.to) == 2) {
            if (m.to == 62) {
                board[63] = 0; board[61] = 4; whiteKMoved = true; whiteR2Moved = true
            } else if (m.to == 58) {
                board[56] = 0; board[59] = 4; whiteKMoved = true; whiteR1Moved = true
            } else if (m.to == 6) {
                board[7] = 0; board[5] = -4; blackKMoved = true; blackR2Moved = true
            } else if (m.to == 2) {
                board[0] = 0; board[3] = -4; blackKMoved = true; blackR1Moved = true
            }
        }

        if (abs(movingPiece) == 1 && m.to % 8 == enPassantCol && targetPiece == 0 && m.from % 8 != m.to % 8) {
            val capturedPawnIdx = if (movingPiece > 0) m.to + 8 else m.to - 8
            board[capturedPawnIdx] = 0
        }

        if (m.from == 60) whiteKMoved = true
        if (m.from == 56) whiteR1Moved = true
        if (m.from == 63) whiteR2Moved = true
        if (m.from == 4) blackKMoved = true
        if (m.from == 0) blackR1Moved = true
        if (m.from == 7) blackR2Moved = true

        if (abs(movingPiece) == 1 && abs(m.from - m.to) == 16) {
            enPassantCol = m.from % 8
        } else {
            enPassantCol = -1
        }

        board[m.to] = if (m.promotion != 0) (if (movingPiece > 0) m.promotion else -m.promotion) else movingPiece
        board[m.from] = 0

        lastMoveFrom = m.from
        lastMoveTo = m.to

        turn = 1 - turn
        computeLegalMoves()

        if (legalMoves.isEmpty()) {
            if (isInCheck(turn)) {
                winner = 1 - turn
                messageText = if (winner == 0) "Checkmate! White Wins!" else "Checkmate! Black Wins!"
            } else {
                winner = 2
                messageText = "Stalemate / Draw!"
            }
            messageTimer = 5f
            stopLoop()
        } else if (isInsufficientMaterial()) {
            winner = 2
            messageText = "Draw by Insufficient Material!"
            messageTimer = 5f
            stopLoop()
        }

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun undoMove() {
        if (session.isOnline) return
        if (history.isEmpty()) return

        val steps = if (!session.isOnline && turn == 0 && history.size >= 2) 2 else 1
        for (i in 0 until steps) {
            if (history.isNotEmpty()) {
                val state = history.removeAt(history.size - 1)
                for (j in 0..63) board[j] = state.board[j]
                turn = state.turn
                whiteKMoved = state.wk; whiteR1Moved = state.wr1; whiteR2Moved = state.wr2
                blackKMoved = state.bk; blackR1Moved = state.br1; blackR2Moved = state.br2
                enPassantCol = state.ep
                winner = -1
                lastMoveFrom = -1
                lastMoveTo = -1
                messageText = ""
            }
        }
        computeLegalMoves()
        startLoop()
        invalidate()
    }

    private fun computeLegalMoves() {
        legalMoves.clear()
        val pseudoMoves = ArrayList<Move>()

        for (i in 0..63) {
            val p = board[i]
            if (p == 0) continue
            val isWhite = p > 0
            if ((turn == 0 && !isWhite) || (turn == 1 && isWhite)) continue

            getPseudoMoves(i, p, pseudoMoves)
        }

        for (m in pseudoMoves) {
            if (isMoveLegal(m)) {
                legalMoves.add(m)
            }
        }
    }

    private fun getPseudoMoves(idx: Int, p: Int, out: ArrayList<Move>) {
        val r = idx / 8
        val col = idx % 8
        val absP = abs(p)
        val isWhite = p > 0

        when (absP) {
            1 -> {
                val dir = if (isWhite) -1 else 1
                val startRow = if (isWhite) 6 else 1
                val promoRow = if (isWhite) 0 else 7

                val f1 = (r + dir) * 8 + col
                if (r + dir in 0..7 && board[f1] == 0) {
                    if (r + dir == promoRow) {
                        for (promo in 2..5) out.add(Move(idx, f1, promo))
                    } else {
                        out.add(Move(idx, f1))
                    }
                    val f2 = (r + dir * 2) * 8 + col
                    if (r == startRow && board[f2] == 0) {
                        out.add(Move(idx, f2))
                    }
                }

                for (dc in arrayOf(-1, 1)) {
                    val nc = col + dc
                    val nr = r + dir
                    if (nc in 0..7 && nr in 0..7) {
                        val targetIdx = nr * 8 + nc
                        val targetP = board[targetIdx]
                        if (targetP != 0 && (targetP > 0) != isWhite) {
                            if (nr == promoRow) {
                                for (promo in 2..5) out.add(Move(idx, targetIdx, promo))
                            } else {
                                out.add(Move(idx, targetIdx))
                            }
                        }
                        if (nr == (if (isWhite) 2 else 5) && nc == enPassantCol && targetP == 0) {
                            out.add(Move(idx, targetIdx))
                        }
                    }
                }
            }
            2 -> {
                val drs = arrayOf(-2, -2, -1, -1, 1, 1, 2, 2)
                val dcs = arrayOf(-1, 1, -2, 2, -2, 2, -1, 1)
                for (i in 0..7) {
                    val nr = r + drs[i]
                    val nc = col + dcs[i]
                    if (nr in 0..7 && nc in 0..7) {
                        val targetIdx = nr * 8 + nc
                        val tp = board[targetIdx]
                        if (tp == 0 || (tp > 0) != isWhite) {
                            out.add(Move(idx, targetIdx))
                        }
                    }
                }
            }
            3, 4, 5 -> {
                val dirs = when (absP) {
                    3 -> arrayOf(arrayOf(-1, -1), arrayOf(-1, 1), arrayOf(1, -1), arrayOf(1, 1))
                    4 -> arrayOf(arrayOf(-1, 0), arrayOf(1, 0), arrayOf(0, -1), arrayOf(0, 1))
                    else -> arrayOf(
                        arrayOf(-1, -1), arrayOf(-1, 1), arrayOf(1, -1), arrayOf(1, 1),
                        arrayOf(-1, 0), arrayOf(1, 0), arrayOf(0, -1), arrayOf(0, 1)
                    )
                }
                for (d in dirs) {
                    var step = 1
                    while (true) {
                        val nr = r + d[0] * step
                        val nc = col + d[1] * step
                        if (nr !in 0..7 || nc !in 0..7) break
                        val targetIdx = nr * 8 + nc
                        val tp = board[targetIdx]
                        if (tp == 0) {
                            out.add(Move(idx, targetIdx))
                        } else {
                            if ((tp > 0) != isWhite) {
                                out.add(Move(idx, targetIdx))
                            }
                            break
                        }
                        step++
                    }
                }
            }
            6 -> {
                val drs = arrayOf(-1, -1, -1, 0, 0, 1, 1, 1)
                val dcs = arrayOf(-1, 0, 1, -1, 1, -1, 0, 1)
                for (i in 0..7) {
                    val nr = r + drs[i]
                    val nc = col + dcs[i]
                    if (nr in 0..7 && nc in 0..7) {
                        val targetIdx = nr * 8 + nc
                        val tp = board[targetIdx]
                        if (tp == 0 || (tp > 0) != isWhite) {
                            out.add(Move(idx, targetIdx))
                        }
                    }
                }

                if (isWhite) {
                    if (!whiteKMoved && !isInCheck(0)) {
                        if (!whiteR2Moved && board[61] == 0 && board[62] == 0 && !isSquareAttacked(61, 1) && !isSquareAttacked(62, 1)) {
                            out.add(Move(60, 62))
                        }
                        if (!whiteR1Moved && board[59] == 0 && board[58] == 0 && board[57] == 0 && !isSquareAttacked(59, 1) && !isSquareAttacked(58, 1)) {
                            out.add(Move(60, 58))
                        }
                    }
                } else {
                    if (!blackKMoved && !isInCheck(1)) {
                        if (!blackR2Moved && board[5] == 0 && board[6] == 0 && !isSquareAttacked(5, 0) && !isSquareAttacked(6, 0)) {
                            out.add(Move(4, 6))
                        }
                        if (!blackR1Moved && board[3] == 0 && board[2] == 0 && board[1] == 0 && !isSquareAttacked(3, 0) && !isSquareAttacked(2, 0)) {
                            out.add(Move(4, 2))
                        }
                    }
                }
            }
        }
    }

    private fun isMoveLegal(m: Move): Boolean {
        val origFrom = board[m.from]
        val origTo = board[m.to]
        board[m.to] = if (m.promotion != 0) (if (origFrom > 0) m.promotion else -m.promotion) else origFrom
        board[m.from] = 0

        val inCheck = isInCheck(turn)

        board[m.from] = origFrom
        board[m.to] = origTo

        return !inCheck
    }

    private fun isInCheck(player: Int): Boolean {
        val kingVal = if (player == 0) 6 else -6
        var kingIdx = -1
        for (i in 0..63) {
            if (board[i] == kingVal) {
                kingIdx = i
                break
            }
        }
        if (kingIdx == -1) return false
        return isSquareAttacked(kingIdx, 1 - player)
    }

    private fun isSquareAttacked(idx: Int, byPlayer: Int): Boolean {
        val r = idx / 8
        val col = idx % 8
        val isWhiteAttacker = byPlayer == 0

        val pawnDir = if (isWhiteAttacker) 1 else -1
        for (dc in arrayOf(-1, 1)) {
            val pr = r + pawnDir
            val pc = col + dc
            if (pr in 0..7 && pc in 0..7) {
                val p = board[pr * 8 + pc]
                if (p == (if (isWhiteAttacker) 1 else -1)) return true
            }
        }

        val knightVal = if (isWhiteAttacker) 2 else -2
        val drs = arrayOf(-2, -2, -1, -1, 1, 1, 2, 2)
        val dcs = arrayOf(-1, 1, -2, 2, -2, 2, -1, 1)
        for (i in 0..7) {
            val nr = r + drs[i]
            val nc = col + dcs[i]
            if (nr in 0..7 && nc in 0..7) {
                if (board[nr * 8 + nc] == knightVal) return true
            }
        }

        val kingVal = if (isWhiteAttacker) 6 else -6
        for (dr in -1..1) {
            for (dc in -1..1) {
                if (dr == 0 && dc == 0) continue
                val nr = r + dr
                val nc = col + dc
                if (nr in 0..7 && nc in 0..7) {
                    if (board[nr * 8 + nc] == kingVal) return true
                }
            }
        }

        val dirs = arrayOf(
            arrayOf(-1, -1), arrayOf(-1, 1), arrayOf(1, -1), arrayOf(1, 1),
            arrayOf(-1, 0), arrayOf(1, 0), arrayOf(0, -1), arrayOf(0, 1)
        )

        for (d in dirs) {
            var step = 1
            while (true) {
                val nr = r + d[0] * step
                val nc = col + d[1] * step
                if (nr !in 0..7 || nc !in 0..7) break
                val tp = board[nr * 8 + nc]
                if (tp != 0) {
                    val absTp = abs(tp)
                    val isDiagonal = d[0] != 0 && d[1] != 0
                    if (isDiagonal && (absTp == 3 || absTp == 5) && (tp > 0) == isWhiteAttacker) return true
                    if (!isDiagonal && (absTp == 4 || absTp == 5) && (tp > 0) == isWhiteAttacker) return true
                    break
                }
                step++
            }
        }

        return false
    }

    private fun isInsufficientMaterial(): Boolean {
        var whitePieces = 0
        var blackPieces = 0
        var whiteMinors = 0
        var blackMinors = 0

        for (i in 0..63) {
            val p = board[i]
            if (p == 0 || abs(p) == 6) continue
            if (p > 0) {
                whitePieces++
                if (abs(p) == 2 || abs(p) == 3) whiteMinors++
            } else {
                blackPieces++
                if (abs(p) == 2 || abs(p) == 3) blackMinors++
            }
        }

        if (whitePieces == 0 && blackPieces == 0) return true
        if (whitePieces == 1 && blackPieces == 0 && whiteMinors == 1) return true
        if (whitePieces == 0 && blackPieces == 1 && blackMinors == 1) return true

        return false
    }

    private fun makeAIMove() {
        if (legalMoves.isEmpty()) return

        var bestMove = legalMoves[0]
        var bestScore = -99999f

        for (m in legalMoves) {
            val score = evaluateMove(m)
            if (score > bestScore) {
                bestScore = score
                bestMove = m
            }
        }

        executeMove(bestMove)
        invalidate()
    }

    private fun evaluateMove(m: Move): Float {
        var score = Random.nextFloat() * 0.1f

        val targetP = board[m.to]
        if (targetP != 0) {
            score += getPieceValue(abs(targetP)) * 10f
        }

        val tr = m.to / 8
        val tc = m.to % 8
        if (tr in 3..4 && tc in 3..4) {
            score += 1.5f
        }

        if (m.promotion != 0) {
            score += 80f
        }

        return score
    }

    private fun getPieceValue(p: Int): Float {
        return when (p) {
            1 -> 1f
            2 -> 3f
            3 -> 3.25f
            4 -> 5f
            5 -> 9f
            6 -> 100f
            else -> 0f
        }
    }

    private fun broadcastState() {
        val sb = StringBuilder("s|")
        for (i in 0..63) {
            val p = board[i]
            val char = when (p) {
                0 -> '.'
                1 -> 'P'; 2 -> 'N'; 3 -> 'B'; 4 -> 'R'; 5 -> 'Q'; 6 -> 'K'
                -1 -> 'p'; -2 -> 'n'; -3 -> 'b'; -4 -> 'r'; -5 -> 'q'; -6 -> 'k'
                else -> '.'
            }
            sb.append(char)
        }
        sb.append("|$turn|$winner|$enPassantCol")
        session.broadcast(sb.toString())
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return

        if (parts[0] == "a") {
            if (parts.size >= 2 && parts[1] == "restart") {
                resetGame()
                invalidate()
            }
        } else if (parts[0] == "s" && parts.size >= 5) {
            val data = parts[1]
            if (data.length == 64) {
                for (i in 0..63) {
                    val char = data[i]
                    board[i] = when (char) {
                        '.' -> 0
                        'P' -> 1; 'N' -> 2; 'B' -> 3; 'R' -> 4; 'Q' -> 5; 'K' -> 6
                        'p' -> -1; 'n' -> -2; 'b' -> -3; 'r' -> -4; 'q' -> -5; 'k' -> -6
                        else -> 0
                    }
                }
            }
            turn = parts[2].toIntOrNull() ?: 0
            winner = parts[3].toIntOrNull() ?: -1
            enPassantCol = parts[4].toIntOrNull() ?: -1
            computeLegalMoves()
            invalidate()
        }
    }

    override fun onPlayerLeft(id: Int) {
        if (winner == -1) {
            winner = if (session.localId == id) 1 else 0
            messageText = "Opponent left! You win!"
            messageTimer = 10f
            stopLoop()
            invalidate()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
