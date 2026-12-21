// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.sorrychase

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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class SorryChaseGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "sorrychase",
            name = "Sorry Chase",
            tagline = "Draw cards, bump rivals home",
            color = 0xFFFF595E.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> SorryChaseGame(app, session) }

        val PLAYER_COLORS = intArrayOf(
            0xFFFF595E.toInt(), // Red
            0xFF38B000.toInt(), // Green
            0xFFFFB703.toInt(), // Yellow
            0xFF3A86FF.toInt()  // Blue
        )
        val PLAYER_NAMES = arrayOf("Red", "Green", "Yellow", "Blue")
        val TRACK_SIZE = 32
    }

    // Game state
    private var turn = 0 // 0..3
    private var drawnCard = 0 // Card value: 1, 2, 3, 4, 5, 7, 8, 10, -4 (Back 4), 99 (Sorry/Bump)
    private var cardDrawnThisTurn = false
    private var winner = -1
    private var statusText = "Red's Turn to Draw Card"
    private var botTimer = 0f

    // 8 tokens: 4 players * 2 pawns each!
    // -1 = Start (base), 0..31 = Main track, 32..35 = Home stretch (4 steps), 36 = Home (Safe finish)
    private val tokens = IntArray(8) { -1 }

    // UI elements
    private val boardRect = RectF()
    private var cellSize = 0f
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val drawBtn = Button("DRAW CARD", Ui.ACCENT) { onDrawPressed() }
    private val buttonSet = ButtonSet()

    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        buttonSet.add(backBtn)
        buttonSet.add(drawBtn)
        resetGame()
        startLoop()
    }

    private fun resetGame() {
        turn = 0
        drawnCard = 0
        cardDrawnThisTurn = false
        winner = -1
        botTimer = 0f
        for (i in tokens.indices) tokens[i] = -1
        statusText = "${PLAYER_NAMES[0]}'s Turn to Draw"
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        val btnW = width - Ui.dp(40f)
        val btnH = Ui.dp(52f)
        val btnTop = height - Ui.dp(70f)
        drawBtn.rect.set(Ui.dp(20f), btnTop, width - Ui.dp(20f), btnTop + btnH)

        val margin = Ui.dp(16f)
        val topArea = Ui.dp(100f)
        val bottomArea = Ui.dp(90f)
        val availW = width.toFloat() - margin * 2f
        val availH = height.toFloat() - topArea - bottomArea
        val boardSz = minOf(availW, availH)

        val left = (width - boardSz) / 2f
        val top = topArea + (availH - boardSz) / 2f
        boardRect.set(left, top, left + boardSz, top + boardSz)
        cellSize = boardSz / 9f
    }

    override fun update(dt: Float) {
        if (winner != -1) return

        // Single player AI handling
        if (session.isOnline) return // Online handled via net messages

        // If it's bot turn (turn > 0 in single player mode)
        if (turn > 0) {
            botTimer += dt
            if (botTimer > 1.0f) {
                botTimer = 0f
                if (!cardDrawnThisTurn) {
                    botDrawCard()
                } else {
                    botMove()
                }
            }
        }
    }

    private fun botDrawCard() {
        if (cardDrawnThisTurn || winner != -1) return
        drawRandomCard()
        cardDrawnThisTurn = true
        statusText = "${PLAYER_NAMES[turn]} drew card: ${cardDesc(drawnCard)}"

        // Check if bot has any valid moves
        val valid = getValidPawnIndices(turn)
        if (valid.isEmpty()) {
            statusText = "${PLAYER_NAMES[turn]} has no moves. Passing turn."
            post(1000) { nextTurn() }
        }
        invalidate()
    }

    private fun botMove() {
        if (!cardDrawnThisTurn || winner != -1) return
        val valid = getValidPawnIndices(turn)
        if (valid.isNotEmpty()) {
            // Pick first valid pawn
            val pawnLocal = valid[0]
            executeMove(turn, pawnLocal)
        } else {
            nextTurn()
        }
        invalidate()
    }

    private fun cardDesc(card: Int): String {
        return when (card) {
            1 -> "1 (Leave Start / Advance 1)"
            2 -> "2 (Leave Start / Advance 2)"
            4 -> "-4 (Back 4 steps)"
            99 -> "SORRY! (Bump Rival)"
            else -> card.toString()
        }
    }

    private fun drawRandomCard() {
        // Classic Sorry card distribution: 1, 2, 3, 4, 5, 7, 8, 10, -4, 99(Sorry)
        val cards = intArrayOf(1, 1, 2, 2, 3, 4, 5, 7, 8, 10, 4, 99)
        drawnCard = cards[Random.nextInt(cards.size)]
    }

    private fun onDrawPressed() {
        if (winner != -1) {
            if (session.isOnline) {
                if (session.isHost) session.broadcast("a|restart")
            } else {
                resetGame()
            }
            return
        }

        // If local player's turn
        val myPlayer = if (session.isOnline) session.localId else 0
        if (turn != myPlayer) return

        if (!cardDrawnThisTurn) {
            if (session.isOnline && session.isHost) {
                session.broadcast("a|draw")
            }
            executeDrawLocal()
        }
    }

    private fun executeDrawLocal() {
        drawRandomCard()
        cardDrawnThisTurn = true
        statusText = "${PLAYER_NAMES[turn]} drew ${cardDesc(drawnCard)}. Tap pawn to move."

        val valid = getValidPawnIndices(turn)
        if (valid.isEmpty()) {
            statusText = "${PLAYER_NAMES[turn]} has no moves. Passing."
            post(1200) { nextTurn() }
        }
        invalidate()
    }

    private fun getValidPawnIndices(p: Int): ArrayList<Int> {
        val list = ArrayList<Int>()
        for (pawnIdx in 0..1) {
            val tokenIdx = p * 2 + pawnIdx
            val pos = tokens[tokenIdx]

            if (pos == -1) {
                // Can only leave start with 1, 2, or 99 (Sorry)
                if (drawnCard == 1 || drawnCard == 2 || drawnCard == 99) {
                    list.add(pawnIdx)
                }
            } else if (pos == 36) {
                // Already finished
                continue
            } else {
                // Active on track or home stretch
                if (drawnCard == 99) {
                    // Sorry card requires an opponent pawn on the board to bump!
                    if (hasOpponentOnBoard()) list.add(pawnIdx)
                } else {
                    list.add(pawnIdx)
                }
            }
        }
        return list
    }

    private fun hasOpponentOnBoard(): Boolean {
        for (i in tokens.indices) {
            val p = i / 2
            if (p != turn && tokens[i] >= 0 && tokens[i] < 36) return true
        }
        return false
    }

    private fun executeMove(p: Int, pawnIdx: Int) {
        val tokenIdx = p * 2 + pawnIdx
        val pos = tokens[tokenIdx]

        if (pos == -1) {
            // Leave start to entry track cell for player p
            tokens[tokenIdx] = getStartTrackIndex(p)
        } else if (drawnCard == 99) {
            // Sorry! Swap with any opponent on track
            var bumped = false
            for (i in tokens.indices) {
                val opp = i / 2
                if (opp != p && tokens[i] >= 0 && tokens[i] < 32) {
                    val oppPos = tokens[i]
                    tokens[i] = -1 // send back to start
                    tokens[tokenIdx] = oppPos // take their spot
                    bumped = true
                    statusText = "${PLAYER_NAMES[p]} SORRY'D ${PLAYER_NAMES[opp]}!"
                    break
                }
            }
            if (!bumped) {
                advanceToken(tokenIdx, 4, p)
            }
        } else {
            val step = if (drawnCard == 4) -4 else drawnCard
            advanceToken(tokenIdx, step, p)
        }

        // Check win condition for player p
        if (tokens[p * 2] == 36 && tokens[p * 2 + 1] == 36) {
            winner = p
            statusText = "${PLAYER_NAMES[p]} WINS THE GAME!"
            stopLoop()
            invalidate()
            return
        }

        nextTurn()
    }

    private fun getStartTrackIndex(p: Int): Int {
        return (p * 8) % TRACK_SIZE
    }

    private fun advanceToken(tokenIdx: Int, steps: Int, p: Int) {
        val pos = tokens[tokenIdx]
        if (pos >= 32) {
            var newPos = pos + steps
            if (newPos > 36) newPos = 36 - (newPos - 36)
            tokens[tokenIdx] = newPos
            return
        }

        val startTrack = getStartTrackIndex(p)
        var rel = (pos - startTrack + TRACK_SIZE) % TRACK_SIZE
        rel += steps

        val homeEntryRel = TRACK_SIZE - 2

        if (steps > 0 && rel >= homeEntryRel) {
            val stretchStep = rel - homeEntryRel
            tokens[tokenIdx] = if (stretchStep >= 4) 36 else 32 + stretchStep
        } else if (rel < 0) {
            val newRel = (rel + TRACK_SIZE * 10) % TRACK_SIZE
            tokens[tokenIdx] = (startTrack + newRel) % TRACK_SIZE
        } else {
            tokens[tokenIdx] = (startTrack + rel) % TRACK_SIZE
        }

        val finalPos = tokens[tokenIdx]
        if (finalPos in 0..31) {
            for (i in tokens.indices) {
                if (i != tokenIdx && tokens[i] == finalPos) {
                    val rivalPlayer = i / 2
                    if (rivalPlayer != p) {
                        tokens[i] = -1
                        statusText = "${PLAYER_NAMES[p]} bumped ${PLAYER_NAMES[rivalPlayer]}!"
                    }
                }
            }
        }
    }

    private fun nextTurn() {
        turn = (turn + 1) % 4
        cardDrawnThisTurn = false
        drawnCard = 0
        botTimer = 0f
        statusText = "${PLAYER_NAMES[turn]}'s Turn to Draw"
        invalidate()
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttonSet.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            if (winner != -1) return true

            val myPlayer = if (session.isOnline) session.localId else 0
            if (turn != myPlayer) return true
            if (!cardDrawnThisTurn) return true

            val valid = getValidPawnIndices(turn)
            for (pawnIdx in valid) {
                val rect = getPawnScreenRect(turn, pawnIdx)
                if (rect.contains(e.x, e.y)) {
                    if (session.isOnline) {
                        session.sendToHost("a|move|$pawnIdx")
                    } else {
                        executeMove(turn, pawnIdx)
                    }
                    return true
                }
            }
        }
        return super.onTouch(e)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        if (parts[0] == "a") {
            when (parts.getOrNull(1)) {
                "draw" -> {
                    if (session.isHost) {
                        executeDrawLocal()
                        session.broadcast("a|state|$turn|$drawnCard|$cardDrawnThisTurn")
                    }
                }
                "move" -> {
                    val pawnIdx = parts.getOrNull(2)?.toIntOrNull() ?: 0
                    if (session.isHost) {
                        executeMove(turn, pawnIdx)
                        broadcastState()
                    }
                }
                "restart" -> {
                    resetGame()
                }
                "state" -> {
                    turn = parts.getOrNull(2)?.toIntOrNull() ?: 0
                    drawnCard = parts.getOrNull(3)?.toIntOrNull() ?: 0
                    cardDrawnThisTurn = parts.getOrNull(4)?.toBoolean() ?: false
                    invalidate()
                }
            }
        }
    }

    private fun broadcastState() {
        val sb = StringBuilder("a|sync|$turn|$drawnCard|$cardDrawnThisTurn|$winner")
        for (t in tokens) sb.append("|$t")
        session.broadcast(sb.toString())
    }

    private fun getTrackCoordinates(trackIdx: Int): Pair<Float, Float> {
        val cx = boardRect.centerX()
        val cy = boardRect.centerY()
        val radius = boardRect.width() * 0.38f
        val angle = (trackIdx.toFloat() / TRACK_SIZE) * 2f * Math.PI.toFloat() - (Math.PI / 2f).toFloat()
        return Pair(cx + cos(angle) * radius, cy + sin(angle) * radius)
    }

    private fun getPawnScreenRect(p: Int, pawnIdx: Int): RectF {
        val tokenIdx = p * 2 + pawnIdx
        val pos = tokens[tokenIdx]
        val rect = RectF()
        val size = cellSize * 0.7f

        if (pos == -1) {
            val baseBox = getBaseQuadrantRect(p)
            val offsetX = if (pawnIdx == 0) -cellSize * 0.5f else cellSize * 0.5f
            val offsetY = cellSize * 0.5f
            rect.set(baseBox.centerX() + offsetX - size / 2f, baseBox.centerY() + offsetY - size / 2f,
                baseBox.centerX() + offsetX + size / 2f, baseBox.centerY() + offsetY + size / 2f)
        } else if (pos == 36) {
            val cx = boardRect.centerX()
            val cy = boardRect.centerY()
            val offsetX = if (pawnIdx == 0) -size * 0.6f else size * 0.6f
            rect.set(cx + offsetX - size / 2f, cy + (p - 1.5f) * size * 0.5f - size / 2f,
                cx + offsetX + size / 2f, cy + (p - 1.5f) * size * 0.5f + size / 2f)
        } else if (pos >= 32) {
            val stretchStep = pos - 32
            val cx = boardRect.centerX()
            val cy = boardRect.centerY()
            var x = cx
            var y = cy
            when (p) {
                0 -> y = boardRect.bottom - (stretchStep + 1.5f) * cellSize
                1 -> x = boardRect.right - (stretchStep + 1.5f) * cellSize
                2 -> y = boardRect.top + (stretchStep + 1.5f) * cellSize
                3 -> x = boardRect.left + (stretchStep + 1.5f) * cellSize
            }
            rect.set(x - size / 2f, y - size / 2f, x + size / 2f, y + size / 2f)
        } else {
            val coords = getTrackCoordinates(pos)
            rect.set(coords.first - size / 2f, coords.second - size / 2f, coords.first + size / 2f, coords.second + size / 2f)
        }
        return rect
    }

    private fun getBaseQuadrantRect(p: Int): RectF {
        val r = RectF()
        val sz = cellSize * 2.5f
        when (p) {
            0 -> r.set(boardRect.left + cellSize, boardRect.bottom - sz - cellSize, boardRect.left + sz + cellSize, boardRect.bottom - cellSize)
            1 -> r.set(boardRect.right - sz - cellSize, boardRect.bottom - sz - cellSize, boardRect.right - cellSize, boardRect.bottom - cellSize)
            2 -> r.set(boardRect.right - sz - cellSize, boardRect.top + cellSize, boardRect.right - cellSize, boardRect.top + sz + cellSize)
            3 -> r.set(boardRect.left + cellSize, boardRect.top + cellSize, boardRect.left + sz + cellSize, boardRect.top + sz + cellSize)
        }
        return r
    }

    override fun draw(c: Canvas) {
        paintFill.color = Ui.BG
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintFill)

        backBtn.draw(c)
        Ui.textCenter(c, "SORRY CHASE", width / 2f, Ui.dp(25f), Ui.dp(20f), Ui.TEXT, bold = true)
        Ui.textCenter(c, statusText, width / 2f, Ui.dp(55f), Ui.dp(14f), PLAYER_COLORS[turn], bold = false)

        paintFill.color = Ui.CARD
        Ui.roundRect(c, boardRect, Ui.dp(16f), Ui.CARD)

        paintStroke.color = Ui.CARD2
        paintStroke.strokeWidth = 3f
        c.drawRect(boardRect, paintStroke)

        for (p in 0..3) {
            val baseBox = getBaseQuadrantRect(p)
            paintFill.color = PLAYER_COLORS[p]
            paintFill.alpha = 50
            Ui.roundRect(c, baseBox, Ui.dp(8f), PLAYER_COLORS[p])
            paintFill.alpha = 255
            Ui.textCenter(c, PLAYER_NAMES[p], baseBox.centerX(), baseBox.centerY() - Ui.dp(10f), Ui.dp(12f), PLAYER_COLORS[p], bold = true)
        }

        for (i in 0 until TRACK_SIZE) {
            val coords = getTrackCoordinates(i)
            paintFill.color = Ui.CARD2
            c.drawCircle(coords.first, coords.second, cellSize * 0.4f, paintFill)
        }

        for (i in tokens.indices) {
            val p = i / 2
            val pawnIdx = i % 2
            val rect = getPawnScreenRect(p, pawnIdx)

            paintFill.color = PLAYER_COLORS[p]
            c.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.45f, paintFill)

            paintStroke.color = Ui.TEXT
            paintStroke.strokeWidth = 2f
            c.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.45f, paintStroke)

            val myPlayer = if (session.isOnline) session.localId else 0
            if (winner == -1 && turn == myPlayer && cardDrawnThisTurn && turn == p) {
                val valid = getValidPawnIndices(turn)
                if (valid.contains(pawnIdx)) {
                    paintStroke.color = Ui.GOOD
                    paintStroke.strokeWidth = 4f
                    c.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.55f, paintStroke)
                }
            }
        }

        val cx = boardRect.centerX()
        val cy = boardRect.centerY()
        paintFill.color = 0x33FFFFFF
        c.drawCircle(cx, cy, cellSize * 1.2f, paintFill)
        Ui.textCenter(c, "HOME", cx, cy, Ui.dp(12f), Ui.TEXT, bold = true)

        drawBtn.label = if (winner != -1) "PLAY AGAIN" else if (!cardDrawnThisTurn) "DRAW CARD" else "CARD: ${cardDesc(drawnCard)}"
        drawBtn.color = if (winner != -1) Ui.GOOD else if (!cardDrawnThisTurn) Ui.ACCENT else Ui.CARD2
        drawBtn.draw(c)

        if (winner != -1) {
            paintFill.color = 0xAA000000.toInt()
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintFill)
            Ui.textCenter(c, "${PLAYER_NAMES[winner]} WINS!", width / 2f, height / 2f - Ui.dp(20f), Ui.dp(28f), PLAYER_COLORS[winner], bold = true)
        }
    }
}
