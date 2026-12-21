// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.dots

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

class DotsAndBoxesGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "dots",
            name = "Dots & Boxes",
            tagline = "Close boxes, claim the grid",
            color = 0xFF2EC4B6.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Classic"
        ) { app, session -> DotsAndBoxesGame(app, session) }
    }

    private val gridCols = 5
    private val gridRows = 5
    private val hEdges = 20 // 5 rows of 4 cols
    private val vEdges = 20 // 4 rows of 5 cols
    private val totalBoxes = 16

    // Bitmasks or arrays for state
    private var hBits = 0 // 20 bits
    private var vBits = 0 // 20 bits
    private val boxOwners = IntArray(totalBoxes) { -1 } // -1 = unowned, else player index
    private val scores = IntArray(4) { 0 }
    private var currentTurn = 0
    private var winner = -1 // -1 = ongoing, 4 = tie, 0-3 = winner

    // Player colors
    private val playerColors = intArrayOf(
        0xFFE71D36.toInt(),
        0xFF3A86FF.toInt(),
        0xFFFF9F1C.toInt(),
        0xFF2EC4B6.toInt()
    )

    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", 0x33FFFFFF, null) {
        app.back()
    }

    private val restartBtn = Button("Play Again", 0xFF2EC4B6.toInt(), null) {
        restartGame()
    }

    // Drawing / Layout variables
    private var boardLeft = 0f
    private var boardTop = 0f
    private var boardSize = 0f
    private var dotSpacing = 0f
    private var dotRadius = 8f

    // Pre-allocated paints & rects to avoid allocations in draw()
    private val bgPaint = Paint().apply { color = 0xFF0F172A.toInt(); style = Paint.Style.FILL }
    private val gridDotPaint = Paint().apply { color = 0xFF94A3B8.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val edgePaint = Paint().apply { strokeCap = Paint.Cap.ROUND; isAntiAlias = true }
    private val hitRect = RectF()
    private val boxRect = RectF()

    init {
        for (i in 0 until totalBoxes) {
            boxOwners[i] = -1
        }
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        boardSize = min(w.toFloat() * 0.85f, h.toFloat() * 0.6f)
        boardLeft = (w - boardSize) / 2f
        boardTop = h * 0.22f
        dotSpacing = boardSize / (gridCols - 1)
        dotRadius = maxOf(4f, dotSpacing * 0.06f)

        buttonSet.clear()
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        buttonSet.items.add(backBtn)

        if (winner != -1) {
            val btnW = Ui.dp(160f)
            val btnH = Ui.dp(48f)
            restartBtn.rect.set((w - btnW) / 2f, boardTop + boardSize + Ui.dp(24f), (w + btnW) / 2f, boardTop + boardSize + Ui.dp(24f) + btnH)
            buttonSet.items.add(restartBtn)
        }
    }

    override fun update(dt: Float) {
        // Handle single player AI turn
        if (winner == -1 && session.isHost && isSinglePlayerBotTurn()) {
            makeBotMove()
        }
    }

    private fun isSinglePlayerBotTurn(): Boolean {
        if (!session.isOnline && currentTurn > 0) {
            // In single player, player 0 is human, player 1 is bot
            return currentTurn == 1
        }
        return false
    }

    private fun makeBotMove() {
        // Simple bot: look for boxes to close, else pick random available edge, avoid giving 3-sided boxes if possible
        val availableH = ArrayList<Int>()
        for (i in 0 until hEdges) {
            if ((hBits and (1 shl i)) == 0) availableH.add(i)
        }
        val availableV = ArrayList<Int>()
        for (i in 0 until vEdges) {
            if ((vBits and (1 shl i)) == 0) availableV.add(i)
        }

        // 1. Check if any move completes a box
        for (h in availableH) {
            if (testsCompletesBoxH(h)) {
                applyEdgeMove(true, h)
                syncOrBroadcastState()
                return
            }
        }
        for (v in availableV) {
            if (testsCompletesBoxV(v)) {
                applyEdgeMove(false, v)
                syncOrBroadcastState()
                return
            }
        }

        // 2. Pick any move that doesn't give a box (i.e. doesn't leave 3 sides)
        val safeH = ArrayList<Int>()
        for (h in availableH) {
            if (!leadsToScoringForOpponentH(h)) safeH.add(h)
        }
        val safeV = ArrayList<Int>()
        for (v in availableV) {
            if (!leadsToScoringForOpponentV(v)) safeV.add(v)
        }

        val totalSafe = safeH.size + safeV.size
        if (totalSafe > 0) {
            val pick = Random.nextInt(totalSafe)
            if (pick < safeH.size) {
                applyEdgeMove(true, safeH[pick])
            } else {
                applyEdgeMove(false, safeV[pick - safeH.size])
            }
        } else {
            // Take any
            val totalAvail = availableH.size + availableV.size
            if (totalAvail > 0) {
                val pick = Random.nextInt(totalAvail)
                if (pick < availableH.size) {
                    applyEdgeMove(true, availableH[pick])
                } else {
                    applyEdgeMove(false, availableV[pick - availableH.size])
                }
            }
        }
        syncOrBroadcastState()
    }

    private fun testsCompletesBoxH(idx: Int): Boolean {
        // Find which boxes use this horizontal edge
        val r = idx / 4
        val c = idx % 4
        // Box above is r-1, c (if r > 0)
        // Box below is r, c (if r < 4)
        var completes = false
        if (r > 0) {
            if (isBoxCompleteAfterH(r - 1, c, idx)) completes = true
        }
        if (r < 4) {
            if (isBoxCompleteAfterH(r, c, idx)) completes = true
        }
        return completes
    }

    private fun testsCompletesBoxV(idx: Int): Boolean {
        val r = idx / 5
        val c = idx % 5
        var completes = false
        if (c > 0) {
            if (isBoxCompleteAfterV(r, c - 1, idx)) completes = true
        }
        if (c < 4) {
            if (isBoxCompleteAfterV(r, c, idx)) completes = true
        }
        return completes
    }

    private fun isBoxCompleteAfterH(br: Int, bc: Int, hIdx: Int): Boolean {
        // Box at (br, bc) has 4 edges:
        // top: h(br, bc) -> br * 4 + bc
        // bottom: h(br+1, bc) -> (br+1) * 4 + bc
        // left: v(br, bc) -> br * 5 + bc
        // right: v(br, bc+1) -> br * 5 + bc + 1
        val top = br * 4 + bc
        val bot = (br + 1) * 4 + bc
        val left = br * 5 + bc
        val right = br * 5 + bc + 1

        val tOn = (hBits and (1 shl top)) != 0 || top == hIdx
        val bOn = (hBits and (1 shl bot)) != 0 || bot == hIdx
        val lOn = (vBits and (1 shl left)) != 0
        val rOn = (vBits and (1 shl right)) != 0
        return tOn && bOn && lOn && rOn
    }

    private fun isBoxCompleteAfterV(br: Int, bc: Int, vIdx: Int): Boolean {
        val top = br * 4 + bc
        val bot = (br + 1) * 4 + bc
        val left = br * 5 + bc
        val right = br * 5 + bc + 1

        val tOn = (hBits and (1 shl top)) != 0
        val bOn = (hBits and (1 shl bot)) != 0
        val lOn = (vBits and (1 shl left)) != 0 || left == vIdx
        val rOn = (vBits and (1 shl right)) != 0 || right == vIdx
        return tOn && bOn && lOn && rOn
    }

    private fun leadsToScoringForOpponentH(hIdx: Int): Boolean {
        // Check if drawing this edge leaves any adjacent box with 3 sides (so opponent can take it)
        val r = hIdx / 4
        val c = hIdx % 4
        if (r > 0 && boxHas3SidesAfterH(r - 1, c, hIdx)) return true
        if (r < 4 && boxHas3SidesAfterH(r, c, hIdx)) return true
        return false
    }

    private fun leadsToScoringForOpponentV(vIdx: Int): Boolean {
        val r = vIdx / 5
        val c = vIdx % 5
        if (c > 0 && boxHas3SidesAfterV(r, c - 1, vIdx)) return true
        if (c < 4 && boxHas3SidesAfterV(r, c, vIdx)) return true
        return false
    }

    private fun boxHas3SidesAfterH(br: Int, bc: Int, hIdx: Int): Boolean {
        val top = br * 4 + bc
        val bot = (br + 1) * 4 + bc
        val left = br * 5 + bc
        val right = br * 5 + bc + 1

        val tOn = (hBits and (1 shl top)) != 0 || top == hIdx
        val bOn = (hBits and (1 shl bot)) != 0 || bot == hIdx
        val lOn = (vBits and (1 shl left)) != 0
        val rOn = (vBits and (1 shl right)) != 0
        val count = (if (tOn) 1 else 0) + (if (bOn) 1 else 0) + (if (lOn) 1 else 0) + (if (rOn) 1 else 0)
        return count == 3
    }

    private fun boxHas3SidesAfterV(br: Int, bc: Int, vIdx: Int): Boolean {
        val top = br * 4 + bc
        val bot = (br + 1) * 4 + bc
        val left = br * 5 + bc
        val right = br * 5 + bc + 1

        val tOn = (hBits and (1 shl top)) != 0
        val bOn = (hBits and (1 shl bot)) != 0
        val lOn = (vBits and (1 shl left)) != 0 || left == vIdx
        val rOn = (vBits and (1 shl right)) != 0 || right == vIdx
        val count = (if (tOn) 1 else 0) + (if (bOn) 1 else 0) + (if (lOn) 1 else 0) + (if (rOn) 1 else 0)
        return count == 3
    }

    override fun draw(c: Canvas) {
        c.drawColor(bgPaint.color)

        // Draw header / scores
        val totalPlayers = if (session.isOnline) session.players.size else 2
        val scoreY = Ui.dp(70f)
        val cardW = width.toFloat() / totalPlayers - Ui.dp(12f)
        val cardH = Ui.dp(44f)
        for (i in 0 until totalPlayers) {
            val cx = Ui.dp(8f) + i.toFloat() * (cardW + Ui.dp(12f))
            boxRect.set(cx, scoreY, cx + cardW, scoreY + cardH)
            val isCurrent = (currentTurn == i && winner == -1)
            val bgColor = if (isCurrent) playerColors[i % playerColors.size] else 0x22FFFFFF
            Ui.roundRect(c, boxRect, Ui.dp(8f), bgColor)

            val name = if (session.isOnline) session.nameOf(session.players[i].id) else if (i == 0) "You" else "Bot"
            Ui.textCenter(c, "$name: ${scores[i]}", boxRect.centerX(), boxRect.centerY(), Ui.dp(13f), Ui.TEXT, isCurrent)
        }

        // Draw Board Grid
        // 1. Horizontal edges
        for (r in 0 until gridRows) {
            for (col in 0 until (gridCols - 1)) {
                val idx = r * 4 + col
                val x1 = boardLeft + col * dotSpacing
                val y1 = boardTop + r * dotSpacing
                val x2 = x1 + dotSpacing
                val y2 = y1

                val active = (hBits and (1 shl idx)) != 0
                edgePaint.strokeWidth = if (active) dotSpacing * 0.15f else dotSpacing * 0.08f
                edgePaint.color = if (active) playerColors[getEdgeOwnerH(idx)] else 0x33FFFFFF
                c.drawLine(x1, y1, x2, y2, edgePaint)
            }
        }

        // 2. Vertical edges
        for (r in 0 until (gridRows - 1)) {
            for (col in 0 until gridCols) {
                val idx = r * 5 + col
                val x1 = boardLeft + col * dotSpacing
                val y1 = boardTop + r * dotSpacing
                val x2 = x1
                val y2 = y1 + dotSpacing

                val active = (vBits and (1 shl idx)) != 0
                edgePaint.strokeWidth = if (active) dotSpacing * 0.15f else dotSpacing * 0.08f
                edgePaint.color = if (active) playerColors[getEdgeOwnerV(idx)] else 0x33FFFFFF
                c.drawLine(x1, y1, x2, y2, edgePaint)
            }
        }

        // 3. Boxes fill
        for (br in 0 until 4) {
            for (bc in 0 until 4) {
                val bIdx = br * 4 + bc
                val owner = boxOwners[bIdx]
                if (owner != -1) {
                    val bx1 = boardLeft + bc * dotSpacing + dotSpacing * 0.05f
                    val by1 = boardTop + br * dotSpacing + dotSpacing * 0.05f
                    val bx2 = boardLeft + (bc + 1) * dotSpacing - dotSpacing * 0.05f
                    val by2 = boardTop + (br + 1) * dotSpacing - dotSpacing * 0.05f
                    boxRect.set(bx1, by1, bx2, by2)
                    Ui.roundRect(c, boxRect, Ui.dp(6f), (playerColors[owner % playerColors.size] and 0x55FFFFFF.toInt()))
                    Ui.textCenter(c, getInitials(owner), boxRect.centerX(), boxRect.centerY(), dotSpacing * 0.4f, Ui.TEXT, true)
                }
            }
        }

        // 4. Dots
        for (r in 0 until gridRows) {
            for (col in 0 until gridCols) {
                val dx = boardLeft + col * dotSpacing
                val dy = boardTop + r * dotSpacing
                c.drawCircle(dx, dy, dotRadius, gridDotPaint)
            }
        }

        // Winner overlay banner
        if (winner != -1) {
            val bannerY = boardTop + boardSize + Ui.dp(12f)
            val msg = if (winner == 4) "It's a Tie!" else "${if (session.isOnline) session.nameOf(session.players[winner].id) else if (winner == 0) "You" else "Bot"} Wins!"
            Ui.textCenter(c, msg, width / 2f, bannerY, Ui.dp(20f), Ui.TEXT, true)
        }

        buttonSet.draw(c)
    }

    private fun getEdgeOwnerH(idx: Int): Int {
        // Simplified: color by whoever completed adjacent box or current turn approximation
        return currentTurn % playerColors.size
    }

    private fun getEdgeOwnerV(idx: Int): Int {
        return currentTurn % playerColors.size
    }

    private fun getInitials(owner: Int): String {
        val name = if (session.isOnline) session.nameOf(session.players[owner].id) else if (owner == 0) "P1" else "P2"
        return if (name.isNotEmpty()) name.substring(0, 1).uppercase() else "P"
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttonSet.onTouch(e, app)) return true
        if (e.action == MotionEvent.ACTION_DOWN) {
            if (winner != -1) return true

            // If online and not our turn, ignore
            if (session.isOnline && !session.isHost && currentTurn != getLocalPlayerIndex()) return true
            if (!session.isOnline && isSinglePlayerBotTurn()) return true

            val tx = e.x
            val ty = e.y

            // Check touch against horizontal edges
            for (r in 0 until gridRows) {
                for (col in 0 until (gridCols - 1)) {
                    val idx = r * 4 + col
                    if ((hBits and (1 shl idx)) == 0) {
                        val x1 = boardLeft + col * dotSpacing
                        val y1 = boardTop + r * dotSpacing
                        val x2 = x1 + dotSpacing
                        val y2 = y1
                        hitRect.set(x1 - dotSpacing * 0.2f, y1 - dotSpacing * 0.25f, x2 + dotSpacing * 0.2f, y2 + dotSpacing * 0.25f)
                        if (hitRect.contains(tx, ty)) {
                            handleEdgeTap(true, idx)
                            return true
                        }
                    }
                }
            }

            // Check touch against vertical edges
            for (r in 0 until (gridRows - 1)) {
                for (col in 0 until gridCols) {
                    val idx = r * 5 + col
                    if ((vBits and (1 shl idx)) == 0) {
                        val x1 = boardLeft + col * dotSpacing
                        val y1 = boardTop + r * dotSpacing
                        val x2 = x1
                        val y2 = y1 + dotSpacing
                        hitRect.set(x1 - dotSpacing * 0.25f, y1 - dotSpacing * 0.2f, x2 + dotSpacing * 0.25f, y2 + dotSpacing * 0.2f)
                        if (hitRect.contains(tx, ty)) {
                            handleEdgeTap(false, idx)
                            return true
                        }
                    }
                }
            }
        }
        return true
    }

    private fun getLocalPlayerIndex(): Int {
        val localId = session.localId
        for (i in 0 until session.players.size) {
            if (session.players[i].id == localId) return i
        }
        return 0
    }

    private fun handleEdgeTap(isHorizontal: Boolean, idx: Int) {
        if (session.isOnline) {
            if (session.isHost) {
                applyAndBroadcastEdge(isHorizontal, idx)
            } else {
                val hStr = if (isHorizontal) "h" else "v"
                session.sendToHost("a|edge|$hStr|$idx")
            }
        } else {
            applyAndBroadcastEdge(isHorizontal, idx)
        }
    }

    private fun applyAndBroadcastEdge(isHorizontal: Boolean, idx: Int) {
        val scored = applyEdgeMove(isHorizontal, idx)
        syncOrBroadcastState()
    }

    private fun applyEdgeMove(isHorizontal: Boolean, idx: Int): Boolean {
        if (isHorizontal) {
            hBits = hBits or (1 shl idx)
        } else {
            vBits = vBits or (1 shl idx)
        }

        // Check if any box was completed
        var boxesCompleted = 0
        if (isHorizontal) {
            val r = idx / 4
            val c = idx % 4
            if (r > 0 && boxOwners[(r - 1) * 4 + c] == -1 && isBoxComplete(r - 1, c)) {
                boxOwners[(r - 1) * 4 + c] = currentTurn
                boxesCompleted++
            }
            if (r < 4 && boxOwners[r * 4 + c] == -1 && isBoxComplete(r, c)) {
                boxOwners[r * 4 + c] = currentTurn
                boxesCompleted++
            }
        } else {
            val r = idx / 5
            val c = idx % 5
            if (c > 0 && boxOwners[r * 4 + (c - 1)] == -1 && isBoxComplete(r, c - 1)) {
                boxOwners[r * 4 + (c - 1)] = currentTurn
                boxesCompleted++
            }
            if (c < 4 && boxOwners[r * 4 + c] == -1 && isBoxComplete(r, c)) {
                boxOwners[r * 4 + c] = currentTurn
                boxesCompleted++
            }
        }

        if (boxesCompleted > 0) {
            scores[currentTurn] += boxesCompleted
            checkGameOver()
            return true
        } else {
            // Switch turn
            val totalPlayers = if (session.isOnline) session.players.size else 2
            currentTurn = (currentTurn + 1) % totalPlayers
            return false
        }
    }

    private fun isBoxComplete(br: Int, bc: Int): Boolean {
        val top = br * 4 + bc
        val bot = (br + 1) * 4 + bc
        val left = br * 5 + bc
        val right = br * 5 + bc + 1
        val tOn = (hBits and (1 shl top)) != 0
        val bOn = (hBits and (1 shl bot)) != 0
        val lOn = (vBits and (1 shl left)) != 0
        val rOn = (vBits and (1 shl right)) != 0
        return tOn && bOn && lOn && rOn
    }

    private fun checkGameOver() {
        var filled = true
        for (i in 0 until totalBoxes) {
            if (boxOwners[i] == -1) {
                filled = false
                break
            }
        }
        if (filled) {
            val totalPlayers = if (session.isOnline) session.players.size else 2
            var maxScore = -1
            var bestPlayer = 0
            var tie = false
            for (i in 0 until totalPlayers) {
                if (scores[i] > maxScore) {
                    maxScore = scores[i]
                    bestPlayer = i
                    tie = false
                } else if (scores[i] == maxScore) {
                    tie = true
                }
            }
            winner = if (tie) 4 else bestPlayer
            stopLoop()
            layout(width, height)
        }
    }

    private fun syncOrBroadcastState() {
        if (session.isHost) {
            val ownersCsv = boxOwners.joinToString(",")
            val scoresCsv = scores.joinToString(",")
            session.broadcast("s|$hBits|$vBits|$ownersCsv|$currentTurn|$winner|$scoresCsv")
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        if (parts[0] == "a" && session.isHost) {
            if (parts.size >= 4 && parts[1] == "edge") {
                val isH = parts[2] == "h"
                val idx = parts[3].toIntOrNull() ?: return
                // Verify player turn
                var pIdx = 0
                for (i in 0 until session.players.size) {
                    if (session.players[i].id == from) pIdx = i
                }
                if (currentTurn == pIdx && winner == -1) {
                    val isEdgeUnused = if (isH) (hBits and (1 shl idx)) == 0 else (vBits and (1 shl idx)) == 0
                    if (isEdgeUnused) {
                        applyEdgeMove(isH, idx)
                        syncOrBroadcastState()
                    }
                }
            } else if (parts.size >= 2 && parts[1] == "restart") {
                restartGame()
            }
        } else if (parts[0] == "s" && !session.isHost) {
            if (parts.size >= 7) {
                hBits = parts[1].toIntOrNull() ?: hBits
                vBits = parts[2].toIntOrNull() ?: vBits
                val ownersArr = parts[3].split(",")
                for (i in 0 until min(totalBoxes, ownersArr.size)) {
                    boxOwners[i] = ownersArr[i].toIntOrNull() ?: -1
                }
                currentTurn = parts[4].toIntOrNull() ?: currentTurn
                winner = parts[5].toIntOrNull() ?: winner
                val scoresArr = parts[6].split(",")
                for (i in 0 until min(scores.size, scoresArr.size)) {
                    scores[i] = scoresArr[i].toIntOrNull() ?: 0
                }
                if (winner != -1) {
                    stopLoop()
                } else {
                    startLoop()
                }
                layout(width, height)
            }
        }
    }

    private fun restartGame() {
        if (session.isOnline) {
            if (session.isHost) {
                resetInternalState()
                syncOrBroadcastState()
                startLoop()
                layout(width, height)
            } else {
                session.sendToHost("a|restart")
            }
        } else {
            resetInternalState()
            startLoop()
            layout(width, height)
        }
    }

    private fun resetInternalState() {
        hBits = 0
        vBits = 0
        for (i in 0 until totalBoxes) boxOwners[i] = -1
        for (i in scores.indices) scores[i] = 0
        currentTurn = 0
        winner = -1
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
