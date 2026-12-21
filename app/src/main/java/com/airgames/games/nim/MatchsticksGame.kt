// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.nim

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

class MatchsticksGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "nim",
            name = "Matchsticks",
            tagline = "Take 1-3, avoid the last",
            color = 0xFFE07A5F.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Classic"
        ) { app, session -> MatchsticksGame(app, session) }
    }

    private var matchsticksLeft = 21
    private var turn = 0 // 0: Player 1 / Local user, 1: Player 2 / Bot
    private var winner = -1 // -1: playing, 0: P1 wins, 1: P2 wins

    // Bot settings (for single player)
    private var isHardMode = true

    // UI elements
    private val buttons = ButtonSet()
    private val stickRects = Array(21) { RectF() }

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val stickHeadPaint = Paint().apply { color = 0xFFE07A5F.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val stickBodyPaint = Paint().apply { color = 0xFFF4F1DE.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val stickShadowPaint = Paint().apply { color = 0xFF2D2327.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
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

        // Mode switch / difficulty chip (only in single player when not online)
        if (!session.isOnline) {
            val modeLabel = if (isHardMode) "Mode: Hard" else "Mode: Easy"
            buttons.add(Button(modeLabel, Ui.CARD2, null) {
                isHardMode = !isHardMode
                setupUI()
                resetGame()
            }.apply {
                rect.set(width - Ui.dp(120f), Ui.dp(12f), width - Ui.dp(12f), Ui.dp(54f))
            })
        }

        // Take buttons (Take 1, Take 2, Take 3)
        val btnW = Ui.dp(96f)
        val btnH = Ui.dp(56f)
        val gap = Ui.dp(16f)
        val totalW = btnW * 3 + gap * 2
        val startX = (width - totalW) / 2f
        val startY = height - Ui.dp(100f)

        for (i in 1..3) {
            val bx = startX + (i - 1) * (btnW + gap)
            buttons.add(Button("Take $i", 0xFFE07A5F.toInt(), null) {
                if (winner == -1 && isMyTurn()) {
                    playerTake(i)
                }
            }.apply {
                rect.set(bx, startY, bx + btnW, startY + btnH)
            })
        }

        // Play Again button (shown when game over)
        if (winner != -1) {
            val paW = Ui.dp(180f)
            val paH = Ui.dp(54f)
            val paX = (width - paW) / 2f
            val paY = height - Ui.dp(160f)
            buttons.add(Button("Play Again", Ui.ACCENT, null) {
                if (session.isOnline) {
                    if (session.isHost) {
                        session.broadcast("a|restart")
                        resetGame()
                    } else {
                        session.sendToHost("a|restart")
                    }
                } else {
                    resetGame()
                }
            }.apply {
                rect.set(paX, paY, paX + paW, paY + paH)
            })
        }
    }

    private fun isMyTurn(): Boolean {
        if (session.isOnline) {
            val myIndex = if (session.isHost) 0 else 1
            return turn == myIndex
        } else {
            return turn == 0 // In single player, player is 0, bot is 1
        }
    }

    private fun resetGame() {
        matchsticksLeft = 21
        turn = 0
        winner = -1
        setupUI()
        invalidate()
    }

    private fun playerTake(count: Int) {
        if (count < 1 || count > 3 || count > matchsticksLeft) return

        if (session.isOnline) {
            if (session.isHost) {
                applyTake(0, count)
            } else {
                session.sendToHost("a|take|$count")
            }
        } else {
            // Single player
            applyTake(0, count)
            if (winner == -1 && turn == 1) {
                post(400) {
                    botTake()
                }
            }
        }
    }

    private fun applyTake(player: Int, count: Int) {
        if (winner != -1) return
        matchsticksLeft -= count
        if (matchsticksLeft <= 0) {
            // Misère rule: whoever takes the last matchstick LOSES!
            winner = if (player == 0) 1 else 0
        } else {
            turn = if (player == 0) 1 else 0
        }

        if (session.isOnline && session.isHost) {
            session.broadcast("s|$matchsticksLeft|$turn|$winner")
        }

        setupUI()
        invalidate()

        if (!session.isOnline && winner == -1 && turn == 1) {
            post(500) {
                botTake()
            }
        }
    }

    private fun botTake() {
        if (winner != -1 || turn != 1) return

        val takeCount = if (isHardMode) {
            val rem = (matchsticksLeft - 1) % 4
            when (rem) {
                0 -> 1
                1 -> 1
                2 -> 2
                3 -> 3
                else -> 1
            }.coerceIn(1, min(3, matchsticksLeft))
        } else {
            Random.nextInt(1, min(3, matchsticksLeft) + 1)
        }

        applyTake(1, takeCount)
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return
        setupUI()
    }

    override fun update(dt: Float) {
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val panelR = RectF(Ui.dp(16f), Ui.dp(70f), width - Ui.dp(16f), Ui.dp(140f))
        Ui.roundRect(c, panelR, Ui.dp(12f), Ui.CARD)
        c.drawRect(panelR, panelStroke)

        val statusText = if (winner != -1) {
            if (session.isOnline) {
                val myIndex = if (session.isHost) 0 else 1
                if (winner == myIndex) "You Won!" else "${session.nameOf(if (myIndex == 0) session.players.getOrNull(1)?.id ?: 1 else session.players.getOrNull(0)?.id ?: 0)} Won!"
            } else {
                if (winner == 0) "You Won!" else "Bot Won!"
            }
        } else {
            if (session.isOnline) {
                val myTurn = isMyTurn()
                if (myTurn) "Your Turn (Take 1-3)" else "Opponent's Turn..."
            } else {
                if (turn == 0) "Your Turn (Take 1-3)" else "Bot Thinking..."
            }
        }

        Ui.textCenter(c, "Matchsticks Left: $matchsticksLeft", width / 2f, Ui.dp(95f), Ui.dp(18f), Ui.TEXT, true)
        Ui.textCenter(c, statusText, width / 2f, Ui.dp(122f), Ui.dp(14f), if (winner != -1) Ui.ACCENT else Ui.MUTED, true)

        val areaTop = Ui.dp(160f)
        val areaBottom = height - Ui.dp(180f)
        val areaLeft = Ui.dp(32f)
        val areaRight = width - Ui.dp(32f)
        val areaW = areaRight - areaLeft
        val areaH = areaBottom - areaTop

        val cols = min(7, maxOf(3, matchsticksLeft))
        val rows = (matchsticksLeft + cols - 1) / cols

        val cellW = areaW / cols
        val cellH = areaH / maxOf(1, rows)

        for (i in 0 until matchsticksLeft) {
            val r = i / cols
            val col = i % cols
            val cx = areaLeft + col * cellW + cellW / 2f
            val cy = areaTop + r * cellH + cellH / 2f

            val stickW = Ui.dp(8f)
            val stickH = Ui.dp(70f)
            val l = cx - stickW / 2f
            val t = cy - stickH / 2f
            val b = cy + stickH / 2f

            c.drawRect(l + Ui.dp(3f), t + Ui.dp(3f), l + stickW + Ui.dp(3f), b + Ui.dp(3f), stickShadowPaint)
            c.drawRect(l, t + Ui.dp(12f), l + stickW, b, stickBodyPaint)
            val headR = RectF(l - Ui.dp(2f), t, l + stickW + Ui.dp(2f), t + Ui.dp(16f))
            c.drawOval(headR, stickHeadPaint)
        }

        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) {
            invalidate()
            return true
        }
        return super.onTouch(e)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return

        if (session.isHost) {
            if (parts[0] == "a") {
                if (parts.size >= 2 && parts[1] == "take" && parts.size >= 3) {
                    val count = parts[2].toIntOrNull() ?: 1
                    if (turn == 1 && winner == -1) {
                        applyTake(1, count)
                    }
                } else if (parts.size >= 2 && parts[1] == "restart") {
                    resetGame()
                }
            }
        } else {
            if (parts[0] == "s" && parts.size >= 4) {
                matchsticksLeft = parts[1].toIntOrNull() ?: matchsticksLeft
                turn = parts[2].toIntOrNull() ?: turn
                winner = parts[3].toIntOrNull() ?: winner
                setupUI()
                invalidate()
            } else if (parts[0] == "a" && parts.size >= 2 && parts[1] == "restart") {
                resetGame()
            }
        }
    }
}
