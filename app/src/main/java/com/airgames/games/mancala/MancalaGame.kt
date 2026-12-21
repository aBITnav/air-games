// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.mancala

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

class MancalaGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "mancala",
            name = "Mancala",
            tagline = "Sow seeds & capture pits",
            color = 0xFFBC6C25.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> MancalaGame(app, session) }
    }

    // Board state: 14 pits total
    // 0..5: Player 0 (bottom) pits
    // 6: Player 0 store
    // 7..12: Player 1 (top) pits
    // 13: Player 1 store
    private val pits = IntArray(14) { i -> if (i == 6 || i == 13) 0 else 4 }
    private var currentTurn = 0 // 0 or 1
    private var winner = -1 // -1: active, 0: P0 wins, 1: P1 wins, 2: tie
    private var statusMessage = "Your turn!"
    
    // UI elements
    private val buttons = ButtonSet()
    private val backButton = Button("‹", 0x44000000) { app.back() }
    private val restartButton = Button("Play Again", 0xFFBC6C25.toInt()) { resetGame() }

    // Touch feedback / animation helper
    private var lastTouchedPit = -1

    // Layout cache
    private val innerBoardRect = RectF()
    private val boardRect = RectF()
    private val pitRects = Array(14) { RectF() }
    private val store0Rect = RectF()
    private val store1Rect = RectF()

    init {
        buttons.add(backButton)
        buttons.add(restartButton)
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(16f)
        val topBarH = Ui.dp(56f)

        backButton.rect.set(pad, pad, pad + Ui.dp(40f), pad + Ui.dp(40f))

        // Position the wooden board in the middle
        val boardW = (w - pad * 2).coerceAtMost(Ui.dp(600f))
        val boardH = (h - topBarH - pad * 3).coerceAtMost(Ui.dp(420f))
        val boardLeft = (w - boardW) / 2f
        val boardTop = topBarH + pad + (h - topBarH - pad * 3 - boardH) / 2f

        boardRect.set(boardLeft, boardTop, boardLeft + boardW, boardTop + boardH)

        // Layout stores and pits inside boardRect
        val storeW = boardW * 0.15f
        val pitAreaW = boardW - storeW * 2f
        val pitW = pitAreaW / 6f

        // Store 0 (bottom right / right side) or stores on sides
        // Standard layout: Store 1 on left, Store 0 on right, pits in between 2 rows
        store1Rect.set(boardLeft + pad * 0.5f, boardTop + pad * 0.5f, boardLeft + storeW - pad * 0.5f, boardTop + boardH - pad * 0.5f)
        store0Rect.set(boardLeft + boardW - storeW + pad * 0.5f, boardTop + pad * 0.5f, boardLeft + boardW - pad * 0.5f, boardTop + boardH - pad * 0.5f)

        val pitsLeft = boardLeft + storeW
        val rowH = (boardH - pad * 2f) / 2f

        // Top row (Player 1 pits: 12 down to 7 from left to right on screen? Let's map 7..12)
        // Usually index 12 is top-left, index 7 is top-right
        for (i in 0..5) {
            val pitIndex = 12 - i // 12, 11, 10, 9, 8, 7 from left to right
            val px = pitsLeft + i * pitW + pitW * 0.1f
            val py = boardTop + pad + pitW * 0.1f
            val pw = pitW * 0.8f
            pitRects[pitIndex].set(px, py, px + pw, py + rowH - pad * 0.5f)
        }

        // Bottom row (Player 0 pits: 0 to 5 from left to right)
        for (i in 0..5) {
            val pitIndex = i // 0, 1, 2, 3, 4, 5 from left to right
            val px = pitsLeft + i * pitW + pitW * 0.1f
            val py = boardTop + boardH / 2f + pitW * 0.1f
            val pw = pitW * 0.8f
            pitRects[pitIndex].set(px, py, px + pw, py + rowH - pad * 0.5f)
        }

        // Restart button at bottom center if game over
        val btnW = Ui.dp(160f)
        val btnH = Ui.dp(48f)
        restartButton.rect.set((w - btnW) / 2f, h - pad - btnH, (w + btnW) / 2f, h - pad)
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw wooden board background
        Ui.roundRect(c, boardRect, Ui.dp(16f), 0xFF8D5524.toInt())
        innerBoardRect.set(boardRect.left + Ui.dp(6f), boardRect.top + Ui.dp(6f), boardRect.right - Ui.dp(6f), boardRect.bottom - Ui.dp(6f))
        Ui.roundRect(c, innerBoardRect, Ui.dp(12f), 0xFFD4A373.toInt())

        // Draw stores
        Ui.roundRect(c, store1Rect, Ui.dp(12f), 0xFFBC6C25.toInt())
        Ui.roundRect(c, store0Rect, Ui.dp(12f), 0xFFBC6C25.toInt())

        // Draw store counts
        Ui.textCenter(c, "${pits[13]}", store1Rect.centerX(), store1Rect.centerY(), Ui.dp(24f), 0xFFFEFAE0.toInt(), true)
        Ui.textCenter(c, "P2 Store", store1Rect.centerX(), store1Rect.top + Ui.dp(16f), Ui.dp(10f), 0xFFCCD5AE.toInt(), false)

        Ui.textCenter(c, "${pits[6]}", store0Rect.centerX(), store0Rect.centerY(), Ui.dp(24f), 0xFFFEFAE0.toInt(), true)
        Ui.textCenter(c, "P1 Store", store0Rect.centerX(), store0Rect.top + Ui.dp(16f), Ui.dp(10f), 0xFFCCD5AE.toInt(), false)

        // Draw pits
        for (i in 0..13) {
            if (i == 6 || i == 13) continue
            val rect = pitRects[i]
            val isMyPit = (localPlayerRole() == 0 && i in 0..5) || (localPlayerRole() == 1 && i in 7..12)
            val pitColor = if (isMyPit && winner == -1 && currentTurn == localPlayerRole()) 0xFFD4A373.toInt() else 0xFFBC6C25.toInt()
            Ui.roundRect(c, rect, rect.width() / 2f, pitColor)

            // Draw seeds count
            Ui.textCenter(c, "${pits[i]}", rect.centerX(), rect.centerY(), Ui.dp(18f), 0xFFFEFAE0.toInt(), true)
            
            // Pit owner label small
            val label = if (i in 0..5) "P1" else "P2"
            Ui.textCenter(c, label, rect.centerX(), rect.bottom - Ui.dp(10f), Ui.dp(9f), 0xFFFEFAE0.toInt(), false)
        }

        // Top bar HUD
        val myRole = localPlayerRole()
        val turnText = if (winner != -1) {
            when (winner) {
                2 -> "It's a Tie!"
                else -> if (winner == myRole) "You Won!" else "Player $winner Won!"
            }
        } else {
            if (currentTurn == myRole) "Your Turn ($statusMessage)" else "Opponent's Turn..."
        }
        Ui.textCenter(c, turnText, width / 2f, Ui.dp(30f), Ui.dp(16f), Ui.TEXT, true)

        buttons.draw(c)
        if (winner != -1) {
            restartButton.draw(c)
        }
    }

    override fun update(dt: Float) {
        // AI move check for single player
        if (winner == -1 && !session.isOnline && currentTurn == 1) {
            botMove()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (winner != -1) {
            if (e.action == MotionEvent.ACTION_UP && restartButton.rect.contains(e.x, e.y)) {
                resetGame()
                return true
            }
            return true
        }

        val myRole = localPlayerRole()
        if (currentTurn != myRole && session.isOnline) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            for (i in 0..13) {
                if (i == 6 || i == 13) continue
                if (pitRects[i].contains(e.x, e.y)) {
                    lastTouchedPit = i
                    val valid = if (myRole == 0) i in 0..5 else i in 7..12
                    if (valid && pits[i] > 0) {
                        makeMove(i)
                    }
                    break
                }
            }
        }
        return true
    }

    private fun localPlayerRole(): Int {
        if (!session.isOnline) return 0
        return if (session.isHost) 0 else 1
    }

    private fun makeMove(pitIndex: Int) {
        if (winner != -1) return
        val myRole = localPlayerRole()
        if (currentTurn != myRole && session.isOnline) return

        if (myRole == 0 && pitIndex !in 0..5) return
        if (myRole == 1 && pitIndex !in 7..12) return
        if (pits[pitIndex] == 0) return

        if (session.isOnline && session.isHost) {
            executeMoveLocally(pitIndex)
            broadcastState()
        } else if (session.isOnline && !session.isHost) {
            session.sendToHost("a|pit|$pitIndex")
        } else {
            executeMoveLocally(pitIndex)
        }
        invalidate()
    }

    private fun executeMoveLocally(startPit: Int) {
        var count = pits[startPit]
        pits[startPit] = 0
        var current = startPit

        val myStore = if (currentTurn == 0) 6 else 13
        val oppStore = if (currentTurn == 0) 13 else 6

        while (count > 0) {
            current = (current + 1) % 14
            if (current == oppStore) continue
            pits[current]++
            count--
        }

        var extraTurn = (current == myStore)

        val isMySide = (currentTurn == 0 && current in 0..5) || (currentTurn == 1 && current in 7..12)
        if (!extraTurn && isMySide && pits[current] == 1) {
            val oppositePit = 12 - current
            if (pits[oppositePit] > 0) {
                val captured = pits[oppositePit] + 1
                pits[oppositePit] = 0
                pits[current] = 0
                pits[myStore] += captured
                statusMessage = "Captured $captured seeds!"
            }
        }

        checkGameOver()

        if (!extraTurn && winner == -1) {
            currentTurn = 1 - currentTurn
            statusMessage = "Turn switched."
        } else if (extraTurn && winner == -1) {
            statusMessage = "Extra turn!"
        }
    }

    private fun checkGameOver() {
        val p0Pits = (0..5).sumOf { pits[it] }
        val p1Pits = (7..12).sumOf { pits[it] }

        if (p0Pits == 0 || p1Pits == 0) {
            for (i in 0..5) {
                pits[6] += pits[i]
                pits[i] = 0
            }
            for (i in 7..12) {
                pits[13] += pits[i]
                pits[i] = 0
            }

            winner = when {
                pits[6] > pits[13] -> 0
                pits[13] > pits[6] -> 1
                else -> 2
            }
            stopLoop()
        }
    }

    private fun botMove() {
        val validPits = (7..12).filter { pits[it] > 0 }
        if (validPits.isEmpty()) return

        var chosen = validPits.random()
        for (p in validPits) {
            val seeds = pits[p]
            val landing = (p + seeds) % 14
            if (landing == 13) {
                chosen = p
                break
            }
        }

        executeMoveLocally(chosen)
        invalidate()
    }

    private fun resetGame() {
        for (i in 0..13) {
            pits[i] = if (i == 6 || i == 13) 0 else 4
        }
        currentTurn = 0
        winner = -1
        statusMessage = "New game!"
        startLoop()
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
        invalidate()
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val csv = pits.joinToString(",")
        session.broadcast("s|$csv|$currentTurn|$winner|$statusMessage")
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        when (parts[0]) {
            "a" -> {
                if (parts.size >= 3 && parts[1] == "pit") {
                    val pit = parts[2].toIntOrNull() ?: return
                    if (session.isHost && winner == -1) {
                        executeMoveLocally(pit)
                        broadcastState()
                        invalidate()
                    }
                } else if (parts.size >= 2 && parts[1] == "restart") {
                    if (session.isHost) {
                        resetGame()
                        broadcastState()
                        invalidate()
                    }
                }
            }
            "s" -> {
                if (parts.size >= 5) {
                    val csvParts = parts[1].split(",")
                    for (i in 0..13) {
                        if (i < csvParts.size) {
                            pits[i] = csvParts[i].toIntOrNull() ?: 0
                        }
                    }
                    currentTurn = parts[2].toIntOrNull() ?: 0
                    winner = parts[3].toIntOrNull() ?: -1
                    statusMessage = parts[4]
                    invalidate()
                }
            }
        }
    }

    override fun onSessionClosed(reason: String) {
        statusMessage = "Session closed: $reason"
        invalidate()
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
