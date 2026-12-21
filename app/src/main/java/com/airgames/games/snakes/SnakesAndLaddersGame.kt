// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.snakes

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.AppView
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class SnakesAndLaddersGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "snakes",
            name = "Snake & Ladder",
            tagline = "Climb ladders, dodge snakes",
            color = 0xFF2EB872.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> SnakesAndLaddersGame(app, session) }

        // Ladders: start -> end
        val LADDERS = mapOf(
            4 to 14,
            9 to 31,
            20 to 38,
            28 to 84,
            40 to 59,
            51 to 67,
            71 to 91
        )

        // Snakes: start -> end
        val SNAKES = mapOf(
            17 to 7,
            54 to 34,
            62 to 19,
            64 to 60,
            87 to 24,
            93 to 73,
            98 to 78
        )

        val PLAYER_COLORS = intArrayOf(
            0xFFFF5C8A.toInt(), // Red / Pink
            0xFF2EB872.toInt(), // Green
            0xFFFFB84D.toInt(), // Amber
            0xFF4F8CFF.toInt()  // Blue
        )
    }

    // Board layout rect
    private val boardRect = RectF()
    private val diceRect = RectF()
    private val statusRect = RectF()
    private val backBtn = Button("‹", 0x33FFFFFF) { app.back() }
    private val rollBtn = Button("ROLL DICE", Ui.ACCENT) { onRollClicked() }
    private val restartBtn = Button("PLAY AGAIN", Ui.GOOD) { onRestartClicked() }

    // Game state (Host authoritative in online, local in SP)
    private var numPlayers = 2
    private val playerPositions = IntArray(4) { 1 }
    private val playerTypes = Array(4) { "human" } // "human", "bot"
    private var currentTurn = 0 // 0..numPlayers-1
    private var diceValue = 1
    private var isRolling = false
    private var rollAnimTimer = 0f
    private var winner = -1
    private var statusMessage = "Tap ROLL DICE to start!"
    private var extraTurn = false

    // Animation for token movement / hop
    private var animProgress = 1f // 0..1
    private var animatingPlayer = -1
    private var animStartPos = 1
    private var animTargetPos = 1
    private var isSliding = false // ladder climb or snake slide

    // Preallocated paints & paths to avoid allocation in draw()
    private val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tokenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePath = Path()

    init {
        // Determine player count and types based on session
        val sPlayers = session.players
        numPlayers = maxOf(2, minOf(4, sPlayers.size))
        if (!session.isOnline) {
            // SP mode: local human at seat 0, bots at 1..numPlayers-1
            for (i in 0 until 4) {
                playerTypes[i] = if (i == 0) "human" else "bot"
            }
        } else {
            // Online mode: players in session are humans, any missing seats up to max are bots
            for (i in 0 until 4) {
                if (i < sPlayers.size) {
                    playerTypes[i] = "human"
                } else {
                    playerTypes[i] = "bot"
                }
            }
            numPlayers = 4 // full 4 seats with session players + bots
        }
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(12f)
        backBtn.rect.set(pad, pad, pad + Ui.dp(40f), pad + Ui.dp(40f))

        // Compute board square area (centered, leaving room for top header and bottom controls)
        val topArea = pad + Ui.dp(44f)
        val bottomArea = Ui.dp(110f)
        val availW = w - pad * 2
        val availH = h - topArea - bottomArea - pad
        val boardSize = minOf(availW, availH).coerceAtLeast(Ui.dp(200f))

        val left = (w - boardSize) / 2f
        val top = topArea + (availH - boardSize) / 2f
        boardRect.set(left, top, left + boardSize, top + boardSize)

        diceRect.set(boardRect.left, boardRect.bottom + Ui.dp(10f), boardRect.left + Ui.dp(120f), boardRect.bottom + Ui.dp(70f))
        rollBtn.rect.set(diceRect.right + Ui.dp(10f), diceRect.top, boardRect.right, diceRect.bottom)
        restartBtn.rect.set(boardRect.centerX() - Ui.dp(100f), boardRect.centerY() - Ui.dp(25f), boardRect.centerX() + Ui.dp(100f), boardRect.centerY() + Ui.dp(25f))
    }

    override fun update(dt: Float) {
        // Handle roll animation
        if (isRolling) {
            rollAnimTimer -= dt
            diceValue = Random.nextInt(1, 7)
            if (rollAnimTimer <= 0f) {
                isRolling = false
                finishRoll()
            }
        }

        // Handle token movement animation
        if (animatingPlayer != -1) {
            animProgress += dt * 4f // speed of movement
            if (animProgress >= 1f) {
                animProgress = 1f
                val p = animatingPlayer
                val target = animTargetPos
                playerPositions[p] = target

                // Check if target has ladder or snake
                if (!isSliding) {
                    if (LADDERS.containsKey(target)) {
                        val end = LADDERS[target]!!
                        animStartPos = target
                        animTargetPos = end
                        animProgress = 0f
                        isSliding = true
                        statusMessage = "${nameOf(p)} climbed ladder $animStartPos → $end!"
                    } else if (SNAKES.containsKey(target)) {
                        val end = SNAKES[target]!!
                        animStartPos = target
                        animTargetPos = end
                        animProgress = 0f
                        isSliding = true
                        statusMessage = "Oops! Snake bite $animStartPos → $end!"
                    } else {
                        endTurnAfterMove()
                    }
                } else {
                    // Finished slide
                    endTurnAfterMove()
                }
            }
        }

        // Bot turn trigger
        if (winner == -1 && !isRolling && animatingPlayer == -1) {
            val curType = playerTypes[currentTurn]
            if (curType == "bot" && (session.isHost || !session.isOnline)) {
                triggerBotRoll()
            }
        }
    }

    private fun triggerBotRoll() {
        if (isRolling || animatingPlayer != -1 || winner != -1) return
        val roll = Random.nextInt(1, 7)
        executeRoll(currentTurn, roll)
    }

    private fun onRollClicked() {
        if (winner != -1 || isRolling || animatingPlayer != -1) return
        if (playerTypes[currentTurn] != "human") return

        if (session.isOnline && !session.isHost) {
            session.sendToHost("a|roll")
            statusMessage = "Rolling..."
            return
        }

        val roll = Random.nextInt(1, 7)
        executeRoll(currentTurn, roll)
    }

    private fun executeRoll(playerIdx: Int, roll: Int) {
        diceValue = roll
        isRolling = true
        rollAnimTimer = 0.5f // half second rolling animation
        statusMessage = "${nameOf(playerIdx)} rolled a $roll!"
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun finishRoll() {
        val p = currentTurn
        val roll = diceValue
        val startPos = playerPositions[p]
        var targetPos = startPos + roll

        if (targetPos > 100) {
            statusMessage = "${nameOf(p)} rolled $roll (need exact to win, stay put)"
            targetPos = startPos
            animStartPos = startPos
            animTargetPos = targetPos
            animatingPlayer = p
            animProgress = 0f
            isSliding = false
        } else if (targetPos == 100) {
            animStartPos = startPos
            animTargetPos = 100
            animatingPlayer = p
            animProgress = 0f
            isSliding = false
            winner = p
            statusMessage = "${nameOf(p)} WINS THE GAME!"
        } else {
            animStartPos = startPos
            animTargetPos = targetPos
            animatingPlayer = p
            animProgress = 0f
            isSliding = false
            statusMessage = "${nameOf(p)} moves $startPos → $targetPos"
        }

        extraTurn = (roll == 6 && winner == -1)
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun endTurnAfterMove() {
        animatingPlayer = -1
        isSliding = false
        if (winner != -1) return

        if (extraTurn) {
            extraTurn = false
            statusMessage = "${nameOf(currentTurn)} rolled a 6! Extra turn!"
        } else {
            currentTurn = (currentTurn + 1) % numPlayers
            statusMessage = "${nameOf(currentTurn)}'s turn."
        }
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun onRestartClicked() {
        winner = -1
        currentTurn = 0
        for (i in 0 until 4) playerPositions[i] = 1
        statusMessage = "New game! ${nameOf(0)}'s turn."
        if (session.isOnline && session.isHost) {
            broadcastState()
            session.broadcast("a|restart")
        }
    }

    private fun nameOf(idx: Int): String {
        if (session.isOnline) {
            if (idx < session.players.size) return session.players[idx].name
        }
        return if (idx == 0) "You" else "Bot $idx"
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        val type = parts[0]
        if (session.isHost) {
            if (type == "a" && parts.size >= 2) {
                val action = parts[1]
                if (action == "roll" && !isRolling && animatingPlayer == -1 && winner == -1) {
                    val pIdx = session.players.indexOfFirst { it.id == from }
                    if (pIdx != -1 && pIdx == currentTurn) {
                        val roll = Random.nextInt(1, 7)
                        executeRoll(pIdx, roll)
                    }
                } else if (action == "restart") {
                    onRestartClicked()
                }
            }
        } else {
            if (type == "s" && parts.size >= 6) {
                currentTurn = parts[1].toInt()
                diceValue = parts[2].toInt()
                winner = parts[3].toInt()
                statusMessage = parts[4]
                val pParts = parts[5].split(',')
                for (i in 0 until minOf(4, pParts.size)) {
                    playerPositions[i] = pParts[i].toInt()
                }
            } else if (type == "a" && parts.size >= 2 && parts[1] == "restart") {
                onRestartClicked()
            }
        }
    }

    override fun onPlayerLeft(id: Int) {
        if (session.isHost) {
            val pIdx = session.players.indexOfFirst { it.id == id }
            if (pIdx != -1) {
                playerTypes[pIdx] = "bot"
                broadcastState()
            }
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val posStr = playerPositions.joinToString(",")
        val msg = "s|$currentTurn|$diceValue|$winner|$statusMessage|$posStr"
        session.broadcast(msg)
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        Ui.textCenter(c, "Snake & Ladder", boardRect.centerX(), Ui.dp(28f), Ui.dp(20f), Ui.TEXT, true)
        Ui.textCenter(c, statusMessage, boardRect.centerX(), boardRect.top - Ui.dp(16f), Ui.dp(14f), Ui.MUTED, false)

        backBtn.draw(c)

        val sz = boardRect.width()
        val cellSize = sz / 10f

        for (row in 0 until 10) {
            for (col in 0 until 10) {
                val rFromBottom = 9 - row
                val cellNum = if (rFromBottom % 2 == 0) {
                    rFromBottom * 10 + col + 1
                } else {
                    rFromBottom * 10 + (9 - col) + 1
                }

                val x = boardRect.left + col * cellSize
                val y = boardRect.top + row * cellSize

                cellPaint.color = if ((row + col) % 2 == 0) 0xFF1C2246.toInt() else 0xFF262D5A.toInt()
                c.drawRect(x, y, x + cellSize, y + cellSize, cellPaint)

                Ui.textCenter(c, cellNum.toString(), x + cellSize * 0.25f, y + cellSize * 0.25f, cellSize * 0.22f, 0x77FFFFFF.toInt(), false)
            }
        }

        // Draw Ladders
        pathPaint.strokeWidth = Ui.dp(3.5f)
        pathPaint.color = 0xFFFFB84D.toInt()
        for ((start, end) in LADDERS) {
            val p1 = getCellCenter(start, cellSize)
            val p2 = getCellCenter(end, cellSize)
            c.drawLine(p1.x, p1.y, p2.x, p2.y, pathPaint)
        }

        // Draw Snakes
        pathPaint.strokeWidth = Ui.dp(4f)
        pathPaint.color = 0xFFFF5C8A.toInt()
        for ((start, end) in SNAKES) {
            val p1 = getCellCenter(start, cellSize)
            val p2 = getCellCenter(end, cellSize)
            linePath.reset()
            linePath.moveTo(p1.x, p1.y)
            val cx = (p1.x + p2.x) / 2f + Ui.dp(20f)
            val cy = (p1.y + p2.y) / 2f - Ui.dp(20f)
            linePath.quadTo(cx, cy, p2.x, p2.y)
            c.drawPath(linePath, pathPaint)
        }

        // Draw Player Tokens
        for (i in 0 until numPlayers) {
            val posX: Float
            val posY: Float
            if (i == animatingPlayer) {
                val sCoord = getCellCenter(animStartPos, cellSize)
                val tCoord = getCellCenter(animTargetPos, cellSize)
                val prog = animProgress
                posX = sCoord.x + (tCoord.x - sCoord.x) * prog
                posY = sCoord.y + (tCoord.y - sCoord.y) * prog - sin(prog * Math.PI.toFloat()) * Ui.dp(15f)
            } else {
                val cc = getCellCenter(playerPositions[i], cellSize)
                posX = cc.x
                posY = cc.y
            }

            var offsetX = 0f
            var offsetY = 0f
            for (j in 0 until i) {
                if (playerPositions[j] == playerPositions[i] && animatingPlayer != i && animatingPlayer != j) {
                    offsetX += Ui.dp(6f) * (if (j % 2 == 0) 1 else -1)
                    offsetY += Ui.dp(6f) * (if (j > 1) 1 else -1)
                }
            }

            tokenPaint.color = PLAYER_COLORS[i]
            c.drawCircle(posX + offsetX, posY + offsetY, cellSize * 0.28f, tokenPaint)
            tokenPaint.color = 0xFFFFFFFF.toInt()
            tokenPaint.style = Paint.Style.STROKE
            tokenPaint.strokeWidth = Ui.dp(2f)
            c.drawCircle(posX + offsetX, posY + offsetY, cellSize * 0.28f, tokenPaint)
            tokenPaint.style = Paint.Style.FILL

            Ui.textCenter(c, (i + 1).toString(), posX + offsetX, posY + offsetY, cellSize * 0.3f, 0xFFFFFFFF.toInt(), true)
        }

        Ui.roundRect(c, diceRect, Ui.dp(10f), Ui.CARD)
        drawDicePips(c, diceRect, diceValue)

        val isMyTurn = (playerTypes[currentTurn] == "human" && (winner == -1))
        rollBtn.color = if (isMyTurn) Ui.ACCENT else Ui.CARD2
        rollBtn.enabled = isMyTurn && !isRolling && animatingPlayer == -1
        rollBtn.draw(c)

        if (winner != -1) {
            cellPaint.color = 0xAA0F1226.toInt()
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), cellPaint)

            winCardRect.set(restartBtn.rect.left - Ui.dp(20f), restartBtn.rect.top - Ui.dp(50f), restartBtn.rect.right + Ui.dp(20f), restartBtn.rect.bottom + Ui.dp(50f))
            Ui.roundRect(c, winCardRect, Ui.dp(16f), Ui.CARD)
            Ui.textCenter(c, "${nameOf(winner)} Wins!", restartBtn.rect.centerX(), restartBtn.rect.top - Ui.dp(20f), Ui.dp(24f), Ui.TEXT, true)
            restartBtn.draw(c)
        }
    }

    private class Coords(val x: Float, val y: Float)

    private fun getCellCenter(cellNum: Int, cellSize: Float): Coords {
        val n = (cellNum - 1).coerceIn(0, 99)
        val rowFromBottom = n / 10
        val colInRow = n % 10
        val row = 9 - rowFromBottom
        val col = if (rowFromBottom % 2 == 0) colInRow else (9 - colInRow)

        val x = boardRect.left + col * cellSize + cellSize / 2f
        val y = boardRect.top + row * cellSize + cellSize / 2f
        return Coords(x, y)
    }

    private fun drawDicePips(c: Canvas, r: RectF, value: Int) {
        tokenPaint.color = 0xFFFFFFFF.toInt()
        val cx = r.centerX()
        val cy = r.centerY()
        val dotR = r.width() * 0.08f

        val d = r.width() * 0.25f
        when (value) {
            1 -> c.drawCircle(cx, cy, dotR, tokenPaint)
            2 -> {
                c.drawCircle(cx - d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy + d, dotR, tokenPaint)
            }
            3 -> {
                c.drawCircle(cx - d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx, cy, dotR, tokenPaint)
                c.drawCircle(cx + d, cy + d, dotR, tokenPaint)
            }
            4 -> {
                c.drawCircle(cx - d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx - d, cy + d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy + d, dotR, tokenPaint)
            }
            5 -> {
                c.drawCircle(cx - d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx, cy, dotR, tokenPaint)
                c.drawCircle(cx - d, cy + d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy + d, dotR, tokenPaint)
            }
            6 -> {
                c.drawCircle(cx - d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy - d, dotR, tokenPaint)
                c.drawCircle(cx - d, cy, dotR, tokenPaint)
                c.drawCircle(cx + d, cy, dotR, tokenPaint)
                c.drawCircle(cx - d, cy + d, dotR, tokenPaint)
                c.drawCircle(cx + d, cy + d, dotR, tokenPaint)
            }
        }
    }

    private val winCardRect = RectF()
    private val touchSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (winner != -1) touchSet.items.add(restartBtn) else touchSet.items.add(rollBtn)
        return touchSet.onTouch(e, app) || true
    }
}
