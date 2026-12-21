// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.rps

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.min
import kotlin.random.Random

class RpsGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "rps",
            name = "Rock Paper Scissors",
            tagline = "Best-of-5 showdown",
            color = 0xFFFF6B6B.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Party"
        ) { app, session -> RpsGame(app, session) }
    }

    // Game state
    // choices: 0 = Rock, 1 = Paper, 2 = Scissors, -1 = None
    private var localPick = -1
    private var opponentPick = -1 // or bot pick
    private var p0Score = 0
    private var p1Score = 0
    private var roundWinner = -2 // -2: waiting, -1: draw, 0: p0 wins round, 1: p1 wins round
    private var matchWinner = -1 // -1: ongoing, 0: p0 wins match, 1: p1 wins match
    private var revealed = 0 // 0: hidden, 1: revealed

    private val buttons = ButtonSet()

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }
    
    private val rockPaint = Paint().apply { color = 0xFF78909C.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val paperPaint = Paint().apply { color = 0xFFECEFF1.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val scissorsPaint = Paint().apply { color = 0xFFFFB74D.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    
    private val strokePaint = Paint().apply { color = 0xFF37474F.toInt(); strokeWidth = Ui.dp(3f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val bladePaint = Paint().apply { color = 0xFF90CAF9.toInt(); strokeWidth = Ui.dp(4f); strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE; isAntiAlias = true }
    private val linePaint = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE; isAntiAlias = true }

    init {
        setupUI()
        startLoop()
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

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
    }

    override fun update(dt: Float) {
        // Continuous check / animation updates if needed
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_UP) {
            val x = e.x
            val y = e.y

            // If match is over, tap anywhere or restart button resets
            if (matchWinner != -1) {
                doRestart()
                return true
            }

            // If round is finished and revealed, tap to start next round
            if (revealed == 1 && roundWinner != -2) {
                nextRound()
                return true
            }

            // Check if tapped one of the 3 choice cards at the bottom
            val cardW = (width - Ui.dp(48f)) / 3f
            val cardH = Ui.dp(100f)
            val top = height - cardH - Ui.dp(24f)
            val leftStart = Ui.dp(16f)

            for (i in 0..2) {
                val cx = leftStart + i * (cardW + Ui.dp(8f))
                val rect = RectF(cx, top, cx + cardW, top + cardH)
                if (rect.contains(x, y)) {
                    makePick(i)
                    break
                }
            }
        }
        return true
    }

    private fun makePick(pick: Int) {
        if (revealed == 1 || matchWinner != -1) return

        if (!session.isOnline) {
            // Single player vs Bot
            localPick = pick
            opponentPick = Random.nextInt(3)
            resolveRound()
        } else {
            // Multiplayer
            localPick = pick
            if (session.isHost) {
                // Host records own pick
                // If guest already picked or we track guest pick separately
                checkHostMultiplayerState()
            } else {
                session.sendToHost("a|pick|$pick")
            }
            invalidate()
        }
    }

    private fun checkHostMultiplayerState() {
        // Host manages state: p0 is host, p1 is guest
        // If guest has already picked, resolve round.
    }

    private fun resolveRound() {
        revealed = 1
        if (localPick == opponentPick) {
            roundWinner = -1
        } else if ((localPick == 0 && opponentPick == 2) ||
                   (localPick == 1 && opponentPick == 0) ||
                   (localPick == 2 && opponentPick == 1)) {
            roundWinner = 0
            p0Score++
        } else {
            roundWinner = 1
            p1Score++
        }

        if (p0Score >= 5) {
            matchWinner = 0
            stopLoop()
        } else if (p1Score >= 5) {
            matchWinner = 1
            stopLoop()
        }
        invalidate()
    }

    private fun nextRound() {
        localPick = -1
        opponentPick = -1
        roundWinner = -2
        revealed = 0
        invalidate()
    }

    private fun doRestart() {
        p0Score = 0
        p1Score = 0
        matchWinner = -1
        nextRound()
        startLoop()
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val msg = "s|$localPick|$opponentPick|$p0Score|$p1Score|$revealed|$roundWinner|$matchWinner"
        session.broadcast(msg)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        val type = parts[0]

        if (type == "a") {
            if (parts.size >= 3 && parts[1] == "pick" && session.isHost) {
                val pick = parts[2].toIntOrNull() ?: return
                opponentPick = pick
                if (localPick != -1) {
                    resolveRound()
                    broadcastState()
                } else {
                    broadcastState()
                }
            } else if (parts.size >= 2 && parts[1] == "restart" && session.isHost) {
                doRestart()
                broadcastState()
            }
        } else if (type == "s" && parts.size >= 8 && !session.isHost) {
            val hostPick = parts[1].toIntOrNull() ?: -1
            val guestPick = parts[2].toIntOrNull() ?: -1
            p0Score = parts[3].toIntOrNull() ?: 0
            p1Score = parts[4].toIntOrNull() ?: 0
            revealed = parts[5].toIntOrNull() ?: 0
            roundWinner = parts[6].toIntOrNull() ?: -2
            matchWinner = parts[7].toIntOrNull() ?: -1

            localPick = guestPick
            opponentPick = hostPick

            if (matchWinner != -1) stopLoop() else startLoop()
            invalidate()
        }
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        val w = width.toFloat()
        val h = height.toFloat()

        // Header score panel
        val headerRect = RectF(Ui.dp(16f), Ui.dp(70f), w - Ui.dp(16f), Ui.dp(130f))
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val p0Name = if (session.isOnline) session.nameOf(session.localId) else "You"
        val p1Name = if (session.isOnline) {
            val remote = session.players.find { it.id != session.localId }
            remote?.name ?: "Opponent"
        } else "Bot"

        Ui.textCenter(c, "$p0Name  $p0Score  -  $p1Score  $p1Name", w / 2f, Ui.dp(92f), Ui.dp(15f), Ui.TEXT, true)
        val subtitle = if (matchWinner != -1) {
            val winnerName = if (matchWinner == 0) p0Name else p1Name
            "🏆 $winnerName wins the Match! Tap to Play Again"
        } else if (revealed == 1) {
            when (roundWinner) {
                -1 -> "Draw! Tap anywhere for next round"
                0 -> "✨ $p0Name wins the round! Tap anywhere"
                else -> "✨ $p1Name wins the round! Tap anywhere"
            }
        } else {
            if (localPick != -1) "Waiting for opponent's pick..." else "Make your choice!"
        }
        Ui.textCenter(c, subtitle, w / 2f, Ui.dp(116f), Ui.dp(13f), if (matchWinner != -1) 0xFFFFD740.toInt() else Ui.MUTED, false)

        // Clash / Reveal Area in Center
        val arenaSize = Ui.dp(220f)
        val arenaRect = RectF((w - arenaSize) / 2f, h / 2f - Ui.dp(110f), (w + arenaSize) / 2f, h / 2f + Ui.dp(110f))
        c.drawRoundRect(arenaRect, Ui.dp(20f), Ui.dp(20f), panelPaint)
        c.drawRoundRect(arenaRect, Ui.dp(20f), Ui.dp(20f), panelStroke)

        val halfW = arenaSize / 2f
        val centerX = arenaRect.left + halfW
        val centerY = arenaRect.top + arenaSize / 2f

        // Left side: Player pick
        drawChoiceIcon(c, centerX - Ui.dp(55f), centerY, localPick)
        Ui.textCenter(c, "You", centerX - Ui.dp(55f), centerY + Ui.dp(55f), Ui.dp(12f), Ui.MUTED, false)

        // Right side: Opponent pick
        val showOpponent = (revealed == 1 || (!session.isOnline && localPick != -1))
        drawChoiceIcon(c, centerX + Ui.dp(55f), centerY, if (showOpponent) opponentPick else -1)
        Ui.textCenter(c, p1Name, centerX + Ui.dp(55f), centerY + Ui.dp(55f), Ui.dp(12f), Ui.MUTED, false)

        Ui.textCenter(c, "VS", centerX, centerY, Ui.dp(16f), Ui.ACCENT, true)

        // Bottom Choice Cards
        if (revealed == 0 && matchWinner == -1) {
            val cardW = (w - Ui.dp(48f)) / 3f
            val cardH = Ui.dp(100f)
            val top = h - cardH - Ui.dp(24f)
            val leftStart = Ui.dp(16f)

            val choices = arrayOf("Rock", "Paper", "Scissors")
            for (i in 0..2) {
                val cx = leftStart + i * (cardW + Ui.dp(8f))
                val rect = RectF(cx, top, cx + cardW, top + cardH)
                val isSelected = (localPick == i)
                c.drawRoundRect(rect, Ui.dp(12f), Ui.dp(12f), if (isSelected) panelStroke else panelPaint)
                c.drawRoundRect(rect, Ui.dp(12f), Ui.dp(12f), panelStroke)

                drawChoiceIcon(c, cx + cardW / 2f, top + Ui.dp(36f), i)
                Ui.textCenter(c, choices[i], cx + cardW / 2f, top + cardH - Ui.dp(18f), Ui.dp(13f), Ui.TEXT, true)
            }
        }

        buttons.draw(c)
    }

    private fun drawChoiceIcon(c: Canvas, x: Float, y: Float, pick: Int) {
        val r = Ui.dp(24f)
        if (pick == -1) {
            c.drawCircle(x, y, r, panelStroke)
            Ui.textCenter(c, "?", x, y + Ui.dp(5f), Ui.dp(20f), Ui.MUTED, true)
            return
        }

        when (pick) {
            0 -> {
                c.drawCircle(x, y, r, rockPaint)
                c.drawCircle(x, y, r, strokePaint)
                c.drawLine(x - r * 0.4f, y - r * 0.2f, x + r * 0.4f, y - r * 0.2f, linePaint)
                c.drawLine(x - r * 0.2f, y + r * 0.2f, x + r * 0.2f, y + r * 0.4f, linePaint)
            }
            1 -> {
                val pw = r * 1.3f
                val ph = r * 1.5f
                val paperRect = RectF(x - pw / 2f, y - ph / 2f, x + pw / 2f, y + ph / 2f)
                c.drawRect(paperRect, paperPaint)
                c.drawRect(paperRect, strokePaint)
                c.drawLine(x - pw * 0.3f, y - ph * 0.1f, x + pw * 0.3f, y - ph * 0.1f, linePaint)
                c.drawLine(x - pw * 0.3f, y + ph * 0.1f, x + pw * 0.3f, y + ph * 0.1f, linePaint)
            }
            2 -> {
                c.drawCircle(x, y, r, scissorsPaint)
                c.drawCircle(x, y, r, strokePaint)
                c.drawLine(x - r * 0.5f, y - r * 0.5f, x + r * 0.5f, y + r * 0.5f, bladePaint)
                c.drawLine(x - r * 0.5f, y + r * 0.5f, x + r * 0.5f, y - r * 0.5f, bladePaint)
            }
        }
    }
}
