// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.highlow

import android.content.Context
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
import kotlin.math.min
import kotlin.random.Random

class HighLowGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "highlow",
            name = "High or Low",
            tagline = "Guess the next card streak",
            color = 0xFFD62828.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> HighLowGame(app, session) }
    }

    private data class Card(val value: Int, val suit: Int) {
        val name: String get() = when(value) {
            11 -> "J"
            12 -> "Q"
            13 -> "K"
            14 -> "A"
            else -> value.toString()
        }
        val suitSymbol: String get() = when(suit) {
            0 -> "♥"
            1 -> "♦"
            2 -> "♣"
            else -> "♠"
        }
        val isRed: Boolean get() = suit == 0 || suit == 1
    }

    private var currentCard = randomCard()
    private var nextCard = randomCard()
    private var streak = 0
    private var bestStreak = 0
    private var round = 1
    private var status = 0 // 0: playing, 2: game over
    private var lastGuessResult = 0

    private val history = ArrayList<Card>()
    private val scores = IntArray(4) { 0 }
    private var activePlayer = 0
    private var winnerId = -1

    private val buttons = ButtonSet()
    private val cardRect = RectF()
    private val historyRects = Array(5) { RectF() }

    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardStroke = Paint().apply { color = 0xFFE0E0E0.toInt(); strokeWidth = Ui.dp(3f); style = Paint.Style.STROKE; isAntiAlias = true }

    init {
        loadBestStreak()
        history.add(currentCard)
        setupUI()
        if (session.isOnline) {
            startLoop()
        }
    }

    private fun randomCard(): Card {
        return Card(Random.nextInt(2, 15), Random.nextInt(0, 4))
    }

    private fun loadBestStreak() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestStreak = prefs.getInt("highlow_best", 0)
    }

    private fun saveBestStreak() {
        if (streak > bestStreak) {
            bestStreak = streak
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("highlow_best", bestStreak).apply()
        }
    }

    private fun setupUI() {
        buttons.clear()

        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })

        if (status == 2) {
            val sw = width.toFloat()
            val sh = height.toFloat()
            buttons.add(Button("Play Again", 0xFFE63946.toInt(), null) {
                restartGame()
            }.apply {
                rect.set(sw / 2f - Ui.dp(100f), sh / 2f + Ui.dp(90f), sw / 2f + Ui.dp(100f), sh / 2f + Ui.dp(150f))
            })
        } else if (!session.isOnline || session.isHost) {
            val sw = width.toFloat()
            val sh = height.toFloat()
            val btnW = min(sw * 0.4f, Ui.dp(180f))
            val btnH = Ui.dp(70f)
            val centerY = sh * 0.72f

            buttons.add(Button("HIGHER ▲", 0xFF2A9D8F.toInt(), null) {
                makeGuess(true)
            }.apply {
                rect.set(sw / 2f - btnW - Ui.dp(12f), centerY, sw / 2f - Ui.dp(6f), centerY + btnH)
            })

            buttons.add(Button("LOWER ▼", 0xFFE76F51.toInt(), null) {
                makeGuess(false)
            }.apply {
                rect.set(sw / 2f + Ui.dp(6f), centerY, sw / 2f + btnW + Ui.dp(12f), centerY + btnH)
            })
        }
    }

    private fun restartGame() {
        currentCard = randomCard()
        nextCard = randomCard()
        streak = 0
        round = 1
        status = 0
        lastGuessResult = 0
        history.clear()
        history.add(currentCard)
        for (i in scores.indices) scores[i] = 0
        winnerId = -1
        setupUI()
        broadcastState()
    }

    private fun makeGuess(higher: Boolean) {
        if (status == 2) return

        if (session.isOnline && !session.isHost) {
            val guessStr = if (higher) "hi" else "lo"
            session.sendToHost("a|g|$guessStr")
            return
        }

        processGuess(higher)
    }

    private fun processGuess(higher: Boolean) {
        val diff = nextCard.value - currentCard.value
        val correct = if (higher) diff >= 0 else diff <= 0

        if (diff == 0) {
            lastGuessResult = 2
        } else if (correct) {
            lastGuessResult = 1
            streak++
            saveBestStreak()
            if (session.isOnline) {
                val localIdx = session.players.indexOfFirst { it.id == session.localId }
                if (localIdx >= 0 && localIdx < scores.size) {
                    scores[localIdx]++
                }
            }
        } else {
            lastGuessResult = -1
            if (!session.isOnline) {
                status = 2
            } else {
                activePlayer = (activePlayer + 1) % session.players.size
            }
        }

        currentCard = nextCard
        nextCard = randomCard()
        history.add(0, currentCard)
        if (history.size > 5) history.removeAt(history.size - 1)
        round++

        setupUI()
        broadcastState()
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val scoresCsv = scores.joinToString(",")
        val msg = "s|${currentCard.value}:${currentCard.suit}|$streak|$round|$winnerId|$scoresCsv|$status"
        session.broadcast(msg)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        if (parts[0] == "s" && !session.isHost && parts.size >= 7) {
            val cardParts = parts[1].split(":")
            if (cardParts.size == 2) {
                currentCard = Card(cardParts[0].toInt(), cardParts[1].toInt())
            }
            streak = parts[2].toInt()
            round = parts[3].toInt()
            winnerId = parts[4].toInt()
            val scoreParts = parts[5].split(",")
            for (i in scoreParts.indices) {
                if (i < scores.size) scores[i] = scoreParts[i].toInt()
            }
            status = parts[6].toInt()
            setupUI()
            invalidate()
        } else if (parts[0] == "a" && session.isHost) {
            if (parts.size >= 2 && parts[1] == "g") {
                val higher = parts.getOrNull(2) == "hi"
                processGuess(higher)
            } else if (parts.size >= 2 && parts[1] == "restart") {
                restartGame()
            }
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)
        setupUI()
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val sw = width.toFloat()
        val sh = height.toFloat()

        Ui.textCenter(c, "HIGH OR LOW", sw / 2f, Ui.dp(36f), Ui.dp(22f), 0xFFF1FAEE.toInt(), true)
        
        if (session.isOnline) {
            val pName = session.players.getOrNull(activePlayer)?.name ?: "Player"
            Ui.textCenter(c, "Turn: $pName  |  Streak: $streak", sw / 2f, Ui.dp(68f), Ui.dp(15f), 0xFFA8DADC.toInt(), false)
        } else {
            Ui.textCenter(c, "Streak: $streak  |  Best: $bestStreak", sw / 2f, Ui.dp(68f), Ui.dp(15f), 0xFFA8DADC.toInt(), false)
        }

        val cardW = min(sw * 0.55f, Ui.dp(200f))
        val cardH = cardW * 1.4f
        val cardLeft = (sw - cardW) / 2f
        val cardTop = sh * 0.22f
        cardRect.set(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)

        Ui.roundRect(c, cardRect, Ui.dp(16f), 0xFFFFFFFF.toInt())
        c.drawRect(cardRect, cardStroke)

        val isRed = currentCard.isRed
        val textColor = if (isRed) 0xFFE63946.toInt() else 0xFF1D3557.toInt()

        Ui.textLeft(c, currentCard.name, cardRect.left + Ui.dp(12f), cardRect.top + Ui.dp(24f), Ui.dp(20f), textColor, true)
        Ui.textLeft(c, currentCard.suitSymbol, cardRect.left + Ui.dp(12f), cardRect.top + Ui.dp(46f), Ui.dp(18f), textColor, true)

        Ui.textCenter(c, currentCard.suitSymbol, cardRect.centerX(), cardRect.centerY(), Ui.dp(64f), textColor, true)

        Ui.textLeft(c, currentCard.name, cardRect.right - Ui.dp(28f), cardRect.bottom - Ui.dp(28f), Ui.dp(20f), textColor, true)

        val histY = cardRect.bottom + Ui.dp(24f)
        Ui.textCenter(c, "Recent Cards", sw / 2f, histY, Ui.dp(13f), Ui.MUTED, false)
        
        val miniW = Ui.dp(36f)
        val miniH = Ui.dp(48f)
        val startX = sw / 2f - (history.size * (miniW + Ui.dp(8f))) / 2f
        for (i in history.indices) {
            val hCard = history[i]
            val hx = startX + i * (miniW + Ui.dp(8f))
            val hy = histY + Ui.dp(14f)
            historyRects[i].set(hx, hy, hx + miniW, hy + miniH)
            Ui.roundRect(c, historyRects[i], Ui.dp(6f), 0xFFFFFFFF.toInt())
            c.drawRect(historyRects[i], cardStroke)
            val hColor = if (hCard.isRed) 0xFFE63946.toInt() else 0xFF1D3557.toInt()
            Ui.textCenter(c, hCard.name, historyRects[i].centerX(), historyRects[i].centerY(), Ui.dp(14f), hColor, true)
        }

        if (status == 2) {
            Ui.roundRect(c, RectF(sw * 0.15f, sh * 0.35f, sw * 0.85f, sh * 0.65f), Ui.dp(16f), 0xEE1D3557.toInt())
            Ui.textCenter(c, "GAME OVER", sw / 2f, sh * 0.43f, Ui.dp(28f), 0xFFE63946.toInt(), true)
            Ui.textCenter(c, "Final Streak: $streak", sw / 2f, sh * 0.51f, Ui.dp(18f), 0xFFF1FAEE.toInt(), false)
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
}
