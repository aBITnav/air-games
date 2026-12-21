// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.dominoes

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
import kotlin.random.Random

class DominoesGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "dominoes",
            name = "Dominoes",
            tagline = "Match pips, empty your hand",
            color = 0xFF3A86FF.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> DominoesGame(app, session) }
    }

    // Domino tile data class
    data class Tile(val id: Int, val a: Int, val b: Int) {
        val isDouble: Boolean get() = a == b
        val totalPips: Int get() = a + b
    }

    // Placed tile on board: tile, orientation/side played, values as oriented (leftVal, rightVal)
    data class PlacedTile(val tile: Tile, var leftVal: Int, var rightVal: Int, var isDouble: Boolean, var x: Float, var y: Float, var angle: Float)

    // Game state
    private val boneyard = ArrayList<Tile>()
    private val hands = Array(2) { ArrayList<Tile>() }
    private val boardTrain = ArrayList<PlacedTile>()
    
    private var leftEndVal = -1
    private var rightEndVal = -1
    
    private var currentTurn = 0 // 0: P0 (local/bottom), 1: P1 (opponent/bot/top)
    private var winner = -1 // -1: active, 0: P0 wins, 1: P1 wins, 2: tie
    private var statusMessage = "Your turn! Tap a matching tile."

    // Pending choice when a tile matches BOTH ends
    private var pendingTileIdx = -1

    // UI elements
    private val buttons = ButtonSet()
    private val backButton = Button("‹", 0x44000000) { app.back() }
    private val restartButton = Button("Play Again", 0xFF3A86FF.toInt()) { resetGame() }
    private val drawButton = Button("Draw / Pass", 0xFF3A86FF.toInt()) { onDrawClicked() }
    private val choiceLeftButton = Button("Play on Left End", 0xFF2A9D8F.toInt()) { playPending(true) }
    private val choiceRightButton = Button("Play on Right End", 0xFFE76F51.toInt()) { playPending(false) }

    // Layout caches
    private val boardArea = RectF()
    private val handArea = RectF()
    private val handTileRects = ArrayList<RectF>()

    // Paints (zero allocations in draw)
    private val paintBg = Paint().apply { color = 0xFF121216.toInt(); style = Paint.Style.FILL }
    private val paintBoard = Paint().apply { color = 0xFF1A1A24.toInt(); style = Paint.Style.FILL }
    private val paintBoardBorder = Paint().apply { color = 0xFF333344.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val paintTileBg = Paint().apply { color = 0xFFFFF8EE.toInt(); style = Paint.Style.FILL }
    private val paintTileBorder = Paint().apply { color = 0xFF222222.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f }
    private val paintDivider = Paint().apply { color = 0xFFCCCCCC.toInt(); strokeWidth = 2f }
    private val paintPip = Paint().apply { color = 0xFF111111.toInt(); style = Paint.Style.FILL }
    private val paintText = Paint().apply { color = 0xFFFFFFFF.toInt(); isAntiAlias = true; textSize = 28f }

    init {
        buttons.add(backButton)
        buttons.add(restartButton)
        buttons.add(drawButton)
        buttons.add(choiceLeftButton)
        buttons.add(choiceRightButton)

        resetGame()
    }

    private fun resetGame() {
        winner = -1
        currentTurn = 0
        pendingTileIdx = -1
        boneyard.clear()
        hands[0].clear()
        hands[1].clear()
        boardTrain.clear()
        leftEndVal = -1
        rightEndVal = -1

        // Create 28 double-six dominoes
        val allTiles = ArrayList<Tile>()
        var idCounter = 0
        for (a in 0..6) {
            for (b in a..6) {
                allTiles.add(Tile(idCounter++, a, b))
            }
        }
        allTiles.shuffle(Random(System.currentTimeMillis()))

        // Deal 7 tiles each for 2 players
        for (i in 0..6) {
            hands[0].add(allTiles.removeAt(allTiles.size - 1))
            hands[1].add(allTiles.removeAt(allTiles.size - 1))
        }
        boneyard.addAll(allTiles)

        // Decide starting player (highest double, or highest total pips)
        currentTurn = determineStartingPlayer()
        statusMessage = if (currentTurn == 0) "Your turn! Tap a tile." else "Opponent's turn..."

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun determineStartingPlayer(): Int {
        var bestP0 = -1
        var bestP1 = -1
        for (t in hands[0]) {
            val score = if (t.isDouble) 100 + t.totalPips else t.totalPips
            if (score > bestP0) bestP0 = score
        }
        for (t in hands[1]) {
            val score = if (t.isDouble) 100 + t.totalPips else t.totalPips
            if (score > bestP1) bestP1 = score
        }
        return if (bestP1 > bestP0) 1 else 0
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(12f)
        val topBarH = Ui.dp(56f)

        backButton.rect.set(pad, pad, pad + Ui.dp(40f), pad + Ui.dp(40f))

        boardArea.set(pad, topBarH + pad, w - pad, h - Ui.dp(160f) - pad)
        handArea.set(pad, h - Ui.dp(150f), w - pad, h - pad)

        restartButton.rect.set(w / 2f - Ui.dp(70f), topBarH + pad, w / 2f + Ui.dp(70f), topBarH + pad + Ui.dp(40f))
        
        val btnW = Ui.dp(130f)
        val btnH = Ui.dp(44f)
        drawButton.rect.set(w - pad - btnW, handArea.top - Ui.dp(50f), w - pad, handArea.top - pad)
        
        choiceLeftButton.rect.set(w / 2f - btnW - Ui.dp(8f), handArea.top - Ui.dp(50f), w / 2f - Ui.dp(8f), handArea.top - pad)
        choiceRightButton.rect.set(w / 2f + Ui.dp(8f), handArea.top - Ui.dp(50f), w / 2f + btnW + Ui.dp(8f), handArea.top - pad)

        updateHandRects()
    }

    private fun updateHandRects() {
        handTileRects.clear()
        val hand = hands[0]
        if (hand.isEmpty()) return
        val totalW = handArea.width()
        val maxTileW = Ui.dp(50f)
        val tileW = (totalW / hand.size).coerceAtMost(maxTileW)
        val tileH = handArea.height() * 0.85f
        val startX = handArea.left + (totalW - (tileW * hand.size)) / 2f

        for (i in hand.indices) {
            val tx = startX + i * tileW
            val ty = handArea.top + (handArea.height() - tileH) / 2f
            handTileRects.add(RectF(tx + Ui.dp(2f), ty, tx + tileW - Ui.dp(2f), ty + tileH))
        }
    }

    override fun update(dt: Float) {
        if (winner != -1) return

        // If single player and opponent's turn (turn 1), run bot AI
        if (winner == -1 && currentTurn == 1 && (!session.isOnline || (session.isHost && session.players.size == 1))) {
            runBotTurn()
        }
    }

    private fun runBotTurn() {
        val botHand = hands[1]
        val validIndices = ArrayList<Int>()
        for (i in botHand.indices) {
            val t = botHand[i]
            if (boardTrain.isEmpty()) {
                validIndices.add(i)
            } else {
                if (t.a == leftEndVal || t.b == leftEndVal || t.a == rightEndVal || t.b == rightEndVal) {
                    validIndices.add(i)
                }
            }
        }

        if (validIndices.isNotEmpty()) {
            val idx = validIndices[Random.nextInt(validIndices.size)]
            val t = botHand[idx]
            botHand.removeAt(idx)

            if (boardTrain.isEmpty()) {
                playTileOnBoard(t, t.a, t.b, true)
            } else {
                if (t.a == leftEndVal || t.b == leftEndVal) {
                    playTileOnBoard(t, t.a, t.b, true)
                } else {
                    playTileOnBoard(t, t.a, t.b, false)
                }
            }

            if (botHand.isEmpty()) {
                winner = 1
                statusMessage = "Opponent emptied hand! Opponent wins."
                stopLoop()
            } else {
                currentTurn = 0
                statusMessage = "Your turn! Tap a tile."
            }
        } else {
            if (boneyard.isNotEmpty()) {
                val drawn = boneyard.removeAt(0)
                botHand.add(drawn)
                statusMessage = "Opponent drew a tile from boneyard."
            } else {
                currentTurn = 0
                statusMessage = "Opponent passed. Your turn!"
            }
        }

        updateHandRects()
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun playTileOnBoard(tile: Tile, valA: Int, valB: Int, onLeft: Boolean) {
        val cx = boardArea.centerX()
        val cy = boardArea.centerY()

        if (boardTrain.isEmpty()) {
            leftEndVal = valA
            rightEndVal = valB
            boardTrain.add(PlacedTile(tile, valA, valB, tile.isDouble, cx, cy, 0f))
        } else {
            if (onLeft) {
                val matchVal = leftEndVal
                val newEndVal = if (tile.a == matchVal) tile.b else tile.a
                leftEndVal = newEndVal
                val first = boardTrain.first()
                val leftMapped = if (tile.a == matchVal) tile.b else tile.a
                val rightMapped = if (tile.a == matchVal) tile.a else tile.b
                boardTrain.add(0, PlacedTile(tile, leftMapped, rightMapped, tile.isDouble, first.x - Ui.dp(55f), first.y, 0f))
            } else {
                val matchVal = rightEndVal
                val newEndVal = if (tile.a == matchVal) tile.b else tile.a
                rightEndVal = newEndVal
                val last = boardTrain.last()
                val leftMapped = if (tile.a == matchVal) tile.a else tile.b
                val rightMapped = if (tile.a == matchVal) tile.b else tile.a
                boardTrain.add(PlacedTile(tile, leftMapped, rightMapped, tile.isDouble, last.x + Ui.dp(55f), last.y, 0f))
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (winner != -1) return true
        if (currentTurn != 0) return true

        if (e.action == MotionEvent.ACTION_UP) {
            if (pendingTileIdx != -1) {
                if (choiceLeftButton.rect.contains(e.x, e.y)) {
                    playPending(true)
                    return true
                }
                if (choiceRightButton.rect.contains(e.x, e.y)) {
                    playPending(false)
                    return true
                }
                return true
            }

            if (drawButton.rect.contains(e.x, e.y)) {
                onDrawClicked()
                return true
            }

            for (i in handTileRects.indices) {
                if (handTileRects[i].contains(e.x, e.y)) {
                    onHandTileClicked(i)
                    return true
                }
            }
        }
        return true
    }

    private fun onHandTileClicked(idx: Int) {
        if (idx < 0 || idx >= hands[0].size) return
        val tile = hands[0][idx]

        if (boardTrain.isEmpty()) {
            hands[0].removeAt(idx)
            playTileOnBoard(tile, tile.a, tile.b, true)
            checkWinCondition()
            if (winner == -1) {
                currentTurn = 1
                statusMessage = "Opponent's turn..."
                startLoop()
            }
            updateHandRects()
            if (session.isOnline) sendMove("play|$idx|left")
            return
        }

        val matchesLeft = (tile.a == leftEndVal || tile.b == leftEndVal)
        val matchesRight = (tile.a == rightEndVal || tile.b == rightEndVal)

        if (!matchesLeft && !matchesRight) {
            statusMessage = "Tile does not match either end! Try another or Draw."
            return
        }

        if (matchesLeft && matchesRight) {
            pendingTileIdx = idx
            statusMessage = "Choose end to play tile on:"
            return
        }

        hands[0].removeAt(idx)
        playTileOnBoard(tile, tile.a, tile.b, matchesLeft)
        checkWinCondition()
        if (winner == -1) {
            currentTurn = 1
            statusMessage = "Opponent's turn..."
            startLoop()
        }
        updateHandRects()
        if (session.isOnline) sendMove("play|$idx|${if (matchesLeft) "left" else "right"}")
    }

    private fun playPending(onLeft: Boolean) {
        if (pendingTileIdx == -1 || pendingTileIdx >= hands[0].size) return
        val idx = pendingTileIdx
        val tile = hands[0].removeAt(idx)
        pendingTileIdx = -1

        playTileOnBoard(tile, tile.a, tile.b, onLeft)
        checkWinCondition()
        if (winner == -1) {
            currentTurn = 1
            statusMessage = "Opponent's turn..."
            startLoop()
        }
        updateHandRects()
        if (session.isOnline) sendMove("play|$idx|${if (onLeft) "left" else "right"}")
    }

    private fun onDrawClicked() {
        if (boneyard.isNotEmpty()) {
            val drawn = boneyard.removeAt(0)
            hands[0].add(drawn)
            statusMessage = "Drew ${drawn.a}-${drawn.b} from boneyard."
            updateHandRects()
            if (session.isOnline) sendMove("draw")
        } else {
            currentTurn = 1
            statusMessage = "Passed turn to opponent."
            startLoop()
            if (session.isOnline) sendMove("pass")
        }
    }

    private fun checkWinCondition() {
        if (hands[0].isEmpty()) {
            winner = 0
            statusMessage = "You emptied your hand! You win!"
            stopLoop()
        } else if (hands[1].isEmpty()) {
            winner = 1
            statusMessage = "Opponent emptied hand! Opponent wins."
            stopLoop()
        } else if (boneyard.isEmpty() && !hasValidMoves(0) && !hasValidMoves(1)) {
            val p0Pips = hands[0].sumOf { it.totalPips }
            val p1Pips = hands[1].sumOf { it.totalPips }
            winner = when {
                p0Pips < p1Pips -> 0
                p1Pips < p0Pips -> 1
                else -> 2
            }
            statusMessage = when (winner) {
                0 -> "Game blocked! You have fewer pips ($p0Pips vs $p1Pips). You win!"
                1 -> "Game blocked! Opponent has fewer pips ($p1Pips vs $p0Pips). Opponent wins."
                else -> "Game blocked! Tie on pips ($p0Pips)."
            }
            stopLoop()
        }
    }

    private fun hasValidMoves(playerIdx: Int): Boolean {
        if (boardTrain.isEmpty()) return hands[playerIdx].isNotEmpty()
        for (t in hands[playerIdx]) {
            if (t.a == leftEndVal || t.b == leftEndVal || t.a == rightEndVal || t.b == rightEndVal) return true
        }
        return false
    }

    private fun sendMove(moveStr: String) {
        if (session.isOnline) {
            if (session.isHost) {
                session.broadcast("g|$moveStr")
            } else {
                session.sendToHost("g|$moveStr")
            }
        }
    }

    private fun broadcastState() {}

    override fun onNetMessage(from: Int, msg: String) {
        if (!msg.startsWith("g|")) return
        val parts = msg.substring(2).split("|")
        if (parts.isEmpty()) return

        when (parts[0]) {
            "play" -> {
                if (parts.size >= 3) {
                    val idx = parts[1].toIntOrNull() ?: return
                    val side = parts[2]
                    val opponentHand = if (session.isHost) hands[1] else hands[0]
                    if (idx in opponentHand.indices) {
                        val tile = opponentHand.removeAt(idx)
                        playTileOnBoard(tile, tile.a, tile.b, side == "left")
                        currentTurn = if (session.isHost) 0 else 1
                        statusMessage = if (currentTurn == 0) "Your turn!" else "Opponent's turn..."
                        updateHandRects()
                        checkWinCondition()
                    }
                }
            }
            "draw" -> {
                val opponentHand = if (session.isHost) hands[1] else hands[0]
                if (boneyard.isNotEmpty()) {
                    opponentHand.add(boneyard.removeAt(0))
                }
                currentTurn = if (session.isHost) 0 else 1
                statusMessage = if (currentTurn == 0) "Your turn!" else "Opponent's turn..."
                updateHandRects()
            }
            "pass" -> {
                currentTurn = if (session.isHost) 0 else 1
                statusMessage = if (currentTurn == 0) "Your turn!" else "Opponent's turn..."
            }
        }
        invalidate()
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintBg)

        c.drawRect(boardArea, paintBoard)
        c.drawRect(boardArea, paintBoardBorder)

        for (pt in boardTrain) {
            drawTile(c, pt.tile, pt.x, pt.y, false)
        }

        Ui.textCenter(c, statusMessage, width / 2f, boardArea.top + Ui.dp(24f), 16f, 0xFFFFFFFF.toInt(), true)
        Ui.textCenter(c, "Boneyard: ${boneyard.size} tiles", width / 2f, boardArea.top + Ui.dp(48f), 14f, 0xFF888899.toInt(), false)

        if (boardTrain.isNotEmpty()) {
            Ui.textCenter(c, "Ends: [$leftEndVal] ... [$rightEndVal]", width / 2f, boardArea.bottom - Ui.dp(24f), 14f, 0xFF3A86FF.toInt(), true)
        }

        c.drawRect(handArea, paintBoard)
        c.drawRect(handArea, paintBoardBorder)
        Ui.textLeft(c, "Your Hand (${hands[0].size}):", handArea.left + Ui.dp(12f), handArea.top + Ui.dp(20f), 14f, 0xFF888899.toInt(), false)

        for (i in hands[0].indices) {
            val r = handTileRects[i]
            val t = hands[0][i]
            val isHighlighted = pendingTileIdx == i || (currentTurn == 0 && (boardTrain.isEmpty() || t.a == leftEndVal || t.b == leftEndVal || t.a == rightEndVal || t.b == rightEndVal))
            drawTile(c, t, r.centerX(), r.centerY(), isHighlighted)
        }

        buttons.draw(c)

        if (pendingTileIdx != -1) {
            choiceLeftButton.draw(c)
            choiceRightButton.draw(c)
        } else if (currentTurn == 0) {
            drawButton.draw(c)
        }

        if (winner != -1) {
            restartButton.draw(c)
        }
    }

    private fun drawTile(c: Canvas, tile: Tile, cx: Float, cy: Float, highlighted: Boolean) {
        val tw = Ui.dp(42f)
        val th = Ui.dp(78f)
        val left = cx - tw / 2f
        val top = cy - th / 2f
        val right = cx + tw / 2f
        val bottom = cy + th / 2f

        val rect = RectF(left, top, right, bottom)
        Ui.roundRect(c, rect, 6f, if (highlighted) 0xFFFFFFEE.toInt() else 0xFFFFF8EE.toInt())
        c.drawRect(rect, paintTileBorder)

        c.drawLine(left, cy, right, cy, paintDivider)

        drawPips(c, left, top, tw, th / 2f, tile.a)
        drawPips(c, left, cy, tw, th / 2f, tile.b)
    }

    private fun drawPips(c: Canvas, l: Float, t: Float, w: Float, h: Float, count: Int) {
        val r = Ui.dp(3.5f)
        val cx = l + w / 2f
        val cy = t + h / 2f
        val qx1 = l + w * 0.28f
        val qx2 = l + w * 0.72f
        val qy1 = t + h * 0.28f
        val qy2 = t + h * 0.72f

        when (count) {
            1 -> {
                c.drawCircle(cx, cy, r, paintPip)
            }
            2 -> {
                c.drawCircle(qx1, qy1, r, paintPip)
                c.drawCircle(qx2, qy2, r, paintPip)
            }
            3 -> {
                c.drawCircle(qx1, qy1, r, paintPip)
                c.drawCircle(cx, cy, r, paintPip)
                c.drawCircle(qx2, qy2, r, paintPip)
            }
            4 -> {
                c.drawCircle(qx1, qy1, r, paintPip)
                c.drawCircle(qx2, qy1, r, paintPip)
                c.drawCircle(qx1, qy2, r, paintPip)
                c.drawCircle(qx2, qy2, r, paintPip)
            }
            5 -> {
                c.drawCircle(qx1, qy1, r, paintPip)
                c.drawCircle(qx2, qy1, r, paintPip)
                c.drawCircle(cx, cy, r, paintPip)
                c.drawCircle(qx1, qy2, r, paintPip)
                c.drawCircle(qx2, qy2, r, paintPip)
            }
            6 -> {
                c.drawCircle(qx1, qy1, r, paintPip)
                c.drawCircle(qx2, qy1, r, paintPip)
                c.drawCircle(qx1, cy, r, paintPip)
                c.drawCircle(qx2, cy, r, paintPip)
                c.drawCircle(qx1, qy2, r, paintPip)
                c.drawCircle(qx2, qy2, r, paintPip)
            }
        }
    }
}
