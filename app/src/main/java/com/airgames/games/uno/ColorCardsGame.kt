// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.uno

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

class ColorCardsGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "uno",
            name = "Color Cards",
            tagline = "Match colors, play wilds, win",
            color = 0xFFE63946.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> ColorCardsGame(app, session) }
    }

    private class Card(val color: Int, val value: Int) {
        fun isWild(): Boolean = color == 4
    }

    private val deck = ArrayList<Card>()
    private val discardPile = ArrayList<Card>()
    private val hand = ArrayList<Card>()
    private val botHands = Array(3) { ArrayList<Card>() }
    private val playerCardCounts = IntArray(4)

    private var turn = 0
    private var direction = 1
    private var currentColor = 0
    private var winner = -1

    private var scoreWins = 0
    private var scoreLosses = 0

    private var showColorPicker = false
    private var pendingWildCardIdx = -1

    private var messageText = ""
    private var messageTimer = 0f

    private val buttons = ButtonSet()

    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }
    private val cardBgPaint = Paint().apply { color = 0xFFFAFAFA.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val cardStrokePaint = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val highlightStroke = Paint().apply { color = 0xFFFFD700.toInt(); strokeWidth = Ui.dp(4f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val cardTextPaint = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    init {
        setupUI()
        resetGame()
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
        deck.clear()
        discardPile.clear()
        hand.clear()
        for (b in botHands) b.clear()
        winner = -1
        turn = 0
        direction = 1
        showColorPicker = false
        pendingWildCardIdx = -1
        messageText = "Game Started! Match color or number."
        messageTimer = 2.0f

        val colors = 4
        for (c in 0 until colors) {
            deck.add(Card(c, 0))
            for (v in 1..12) {
                deck.add(Card(c, v))
                deck.add(Card(c, v))
            }
        }
        for (i in 0 until 4) {
            deck.add(Card(4, 13))
            deck.add(Card(4, 14))
        }
        deck.shuffle()

        val numPlayers = if (session.isOnline) session.players.size else 4
        for (p in 0 until numPlayers) {
            val pHand = if (p == 0) hand else botHands[p - 1]
            for (i in 0 until 7) {
                if (deck.isNotEmpty()) pHand.add(deck.removeAt(0))
            }
        }

        while (deck.isNotEmpty()) {
            val card = deck.removeAt(0)
            discardPile.add(card)
            if (!card.isWild() && card.value <= 9) {
                currentColor = card.color
                break
            } else if (card.isWild()) {
                deck.add(card)
                deck.shuffle()
            } else {
                currentColor = card.color
                break
            }
        }
        if (discardPile.isEmpty()) {
            discardPile.add(Card(0, 5))
            currentColor = 0
        }

        updateCardCounts()
    }

    private fun updateCardCounts() {
        val numPlayers = if (session.isOnline) session.players.size else 4
        for (p in 0 until numPlayers) {
            playerCardCounts[p] = if (p == 0) hand.size else botHands[p - 1].size
        }
    }

    private fun getCardColorInt(color: Int): Int {
        return when (color) {
            0 -> 0xFFE63946.toInt()
            1 -> 0xFF457B9D.toInt()
            2 -> 0xFF2A9D8F.toInt()
            3 -> 0xFFF4A261.toInt()
            else -> 0xFF264653.toInt()
        }
    }

    private fun getCardSymbol(value: Int): String {
        return when (value) {
            in 0..9 -> value.toString()
            10 -> "⊘"
            11 -> "⇄"
            12 -> "+2"
            13 -> "W"
            14 -> "+4"
            else -> "?"
        }
    }

    private fun canPlay(card: Card): Boolean {
        if (card.isWild()) return true
        val top = discardPile.lastOrNull() ?: return true
        if (card.color == currentColor) return true
        if (card.value == top.value) return true
        return false
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
    }

    override fun update(dt: Float) {
        if (messageTimer > 0) {
            messageTimer -= dt
        }

        if (winner != -1) return

        if (!session.isOnline && turn != 0 && winner == -1) {
            val botIdx = turn - 1
            val bHand = botHands[botIdx]
            
            var playedIdx = -1
            for (i in bHand.indices) {
                val card = bHand[i]
                if (card.isWild() || card.color == currentColor || card.value == (discardPile.lastOrNull()?.value ?: -1)) {
                    playedIdx = i
                    break
                }
            }

            if (playedIdx != -1) {
                val card = bHand.removeAt(playedIdx)
                discardPile.add(card)
                if (card.isWild()) {
                    val counts = IntArray(4)
                    for (c in bHand) if (!c.isWild()) counts[c.color]++
                    var bestColor = 0
                    var maxC = -1
                    for (c in 0..3) {
                        if (counts[c] > maxC) {
                            maxC = counts[c]
                            bestColor = c
                        }
                    }
                    currentColor = bestColor
                    messageText = "Bot $turn played Wild (${getColorName(currentColor)})"
                } else {
                    currentColor = card.color
                    messageText = "Bot $turn played ${getCardColorName(card.color)} ${getCardSymbol(card.value)}"
                }
                messageTimer = 1.5f

                applyCardEffect(card)

                if (bHand.isEmpty()) {
                    winner = turn
                    scoreLosses++
                    stopLoop()
                } else {
                    advanceTurn()
                }
            } else {
                if (deck.isNotEmpty()) {
                    val drawn = deck.removeAt(0)
                    bHand.add(drawn)
                    messageText = "Bot $turn drew a card"
                } else {
                    reshuffleDeck()
                    if (deck.isNotEmpty()) bHand.add(deck.removeAt(0))
                }
                messageTimer = 1.2f
                advanceTurn()
            }
            updateCardCounts()
            invalidate()
        }
    }

    private fun getColorName(c: Int): String {
        return when (c) {
            0 -> "Red"
            1 -> "Blue"
            2 -> "Green"
            3 -> "Yellow"
            else -> "Color"
        }
    }

    private fun getCardColorName(c: Int): String = getColorName(c)

    private fun reshuffleDeck() {
        if (discardPile.size > 1) {
            val top = discardPile.removeAt(discardPile.size - 1)
            deck.addAll(discardPile)
            discardPile.clear()
            discardPile.add(top)
            deck.shuffle()
        }
    }

    private fun applyCardEffect(card: Card) {
        val numPlayers = if (session.isOnline) session.players.size else 4
        when (card.value) {
            10 -> {
                turn = (turn + direction * 2 + numPlayers * 10) % numPlayers
            }
            11 -> {
                direction *= -1
                if (numPlayers == 2) {
                    turn = (turn + direction + numPlayers) % numPlayers
                }
            }
            12 -> {
                val nextP = (turn + direction + numPlayers) % numPlayers
                drawCardsForPlayer(nextP, 2)
            }
            14 -> {
                val nextP = (turn + direction + numPlayers) % numPlayers
                drawCardsForPlayer(nextP, 4)
            }
        }
    }

    private fun drawCardsForPlayer(p: Int, count: Int) {
        val pHand = if (p == 0) hand else botHands[p - 1]
        for (i in 0 until count) {
            if (deck.isEmpty()) reshuffleDeck()
            if (deck.isNotEmpty()) pHand.add(deck.removeAt(0))
        }
        updateCardCounts()
    }

    private fun advanceTurn() {
        val numPlayers = if (session.isOnline) session.players.size else 4
        turn = (turn + direction + numPlayers * 10) % numPlayers
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (winner != -1) {
                resetGame()
                startLoop()
                invalidate()
                return true
            }

            if (showColorPicker) {
                val pickerW = Ui.dp(280f)
                val pickerH = Ui.dp(160f)
                val pickerL = (width - pickerW) / 2f
                val pickerT = (height - pickerH) / 2f

                if (x >= pickerL && x <= pickerL + pickerW && y >= pickerT && y <= pickerT + pickerH) {
                    val colW = (pickerW - Ui.dp(32f)) / 4f
                    val btnH = Ui.dp(60f)
                    val btnTop = pickerT + Ui.dp(60f)

                    for (cIdx in 0..3) {
                        val bx = pickerL + Ui.dp(16f) + cIdx * colW + Ui.dp(4f)
                        val bw = colW - Ui.dp(8f)
                        val bRect = RectF(bx, btnTop, bx + bw, btnTop + btnH)
                        if (x >= bRect.left && x <= bRect.right && y >= bRect.top && y <= bRect.bottom) {
                            currentColor = cIdx
                            showColorPicker = false

                            if (pendingWildCardIdx in hand.indices) {
                                val card = hand.removeAt(pendingWildCardIdx)
                                discardPile.add(card)
                                messageText = "You played Wild (${getColorName(currentColor)})"
                                messageTimer = 1.5f
                                applyCardEffect(card)

                                if (hand.isEmpty()) {
                                    winner = 0
                                    scoreWins++
                                    stopLoop()
                                } else {
                                    advanceTurn()
                                }
                                updateCardCounts()
                            }
                            pendingWildCardIdx = -1
                            invalidate()
                            break
                        }
                    }
                }
                return true
            }

            if (turn == 0) {
                val deckRect = RectF(width / 2f - Ui.dp(60f), height / 2f - Ui.dp(50f), width / 2f - Ui.dp(10f), height / 2f + Ui.dp(30f))
                if (deckRect.contains(x, y)) {
                    if (deck.isEmpty()) reshuffleDeck()
                    if (deck.isNotEmpty()) {
                        hand.add(deck.removeAt(0))
                        messageText = "You drew a card"
                        messageTimer = 1.2f
                        advanceTurn()
                        updateCardCounts()
                        invalidate()
                    }
                    return true
                }

                val handTop = height - Ui.dp(150f)
                if (y >= handTop) {
                    val cardW = Ui.dp(56f)
                    val cardH = Ui.dp(84f)
                    val spacing = minOf(cardW * 0.7f, (width - Ui.dp(24f) - cardW) / maxOf(1, hand.size - 1).toFloat())
                    val totalW = cardW + (hand.size - 1) * spacing
                    val startX = (width - totalW) / 2f

                    for (i in hand.indices.reversed()) {
                        val cx = startX + i * spacing
                        val cy = handTop + Ui.dp(20f)
                        val cardRect = RectF(cx, cy, cx + cardW, cy + cardH)
                        if (cardRect.contains(x, y)) {
                            val card = hand[i]
                            if (canPlay(card)) {
                                if (card.isWild()) {
                                    pendingWildCardIdx = i
                                    showColorPicker = true
                                } else {
                                    hand.removeAt(i)
                                    discardPile.add(card)
                                    currentColor = card.color
                                    messageText = "You played ${getCardColorName(card.color)} ${getCardSymbol(card.value)}"
                                    messageTimer = 1.5f
                                    applyCardEffect(card)

                                    if (hand.isEmpty()) {
                                        winner = 0
                                        scoreWins++
                                        stopLoop()
                                    } else {
                                        advanceTurn()
                                    }
                                    updateCardCounts()
                                }
                                invalidate()
                            } else {
                                messageText = "Cannot play that card!"
                                messageTimer = 1.0f
                                invalidate()
                            }
                            break
                        }
                    }
                }
            }
        }
        return true
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        val headerRect = RectF(Ui.dp(12f), Ui.dp(70f), width.toFloat() - Ui.dp(12f), Ui.dp(135f))
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val statStr = "Wins: $scoreWins  |  Losses: $scoreLosses"
        Ui.textCenter(c, statStr, width / 2f, Ui.dp(92f), Ui.dp(13f), Ui.TEXT, true)

        val turnStr = when (winner) {
            0 -> "🎉 You Won! Tap to Play Again"
            in 1..3 -> "Bot $winner Won! Tap to Play Again"
            else -> if (turn == 0) "Your Turn (Tap card or deck)" else "Bot $turn's Turn..."
        }
        Ui.textCenter(c, turnStr, width / 2f, Ui.dp(118f), Ui.dp(13f), if (winner != -1) 0xFFFFD700.toInt() else Ui.MUTED, false)

        val numPlayers = if (session.isOnline) session.players.size else 4
        val oppWidth = (width - Ui.dp(24f)) / 3f
        for (p in 1 until numPlayers) {
            val ox = Ui.dp(12f) + (p - 1) * oppWidth + oppWidth / 2f
            val oy = Ui.dp(155f)
            val isTurn = turn == p
            val oppRect = RectF(ox - oppWidth * 0.45f, oy, ox + oppWidth * 0.45f, oy + Ui.dp(36f))
            c.drawRoundRect(oppRect, Ui.dp(8f), Ui.dp(8f), panelPaint)
            if (isTurn) c.drawRoundRect(oppRect, Ui.dp(8f), Ui.dp(8f), highlightStroke)
            Ui.textCenter(c, "Bot $p: ${playerCardCounts[p]} cards", ox, oy + Ui.dp(22f), Ui.dp(12f), Ui.TEXT, isTurn)
        }

        val centerX = width / 2f
        val centerY = height / 2f - Ui.dp(15f)

        val deckRect = RectF(centerX - Ui.dp(60f), centerY - Ui.dp(50f), centerX - Ui.dp(10f), centerY + Ui.dp(30f))
        c.drawRoundRect(deckRect, Ui.dp(8f), Ui.dp(8f), cardBgPaint)
        c.drawRoundRect(deckRect, Ui.dp(8f), Ui.dp(8f), cardStrokePaint)
        Ui.textCenter(c, "UNO", deckRect.centerX(), deckRect.centerY(), Ui.dp(14f), Ui.ACCENT, true)

        val discRect = RectF(centerX + Ui.dp(10f), centerY - Ui.dp(50f), centerX + Ui.dp(60f), centerY + Ui.dp(30f))
        c.drawRoundRect(discRect, Ui.dp(8f), Ui.dp(8f), cardBgPaint)
        c.drawRoundRect(discRect, Ui.dp(8f), Ui.dp(8f), cardStrokePaint)

        val topCard = discardPile.lastOrNull()
        if (topCard != null) {
            val colorInt = getCardColorInt(topCard.color)
            val innerDisc = RectF(discRect.left + Ui.dp(4f), discRect.top + Ui.dp(4f), discRect.right - Ui.dp(4f), discRect.bottom - Ui.dp(4f))
            Ui.roundRect(c, innerDisc, Ui.dp(6f), colorInt)
            cardTextPaint.color = 0xFFFFFFFF.toInt()
            cardTextPaint.textSize = Ui.dp(20f)
            c.drawText(getCardSymbol(topCard.value), innerDisc.centerX(), innerDisc.centerY() + Ui.dp(7f), cardTextPaint)
        }

        val colorBadge = RectF(centerX - Ui.dp(70f), centerY + Ui.dp(40f), centerX + Ui.dp(70f), centerY + Ui.dp(72f))
        Ui.roundRect(c, colorBadge, Ui.dp(8f), getCardColorInt(currentColor))
        Ui.textCenter(c, "Active Color: ${getColorName(currentColor)}", centerX, colorBadge.centerY() + Ui.dp(4f), Ui.dp(12f), 0xFFFFFFFF.toInt(), true)

        if (messageTimer > 0 && messageText.isNotEmpty()) {
            val msgRect = RectF(centerX - Ui.dp(140f), centerY + Ui.dp(80f), centerX + Ui.dp(140f), centerY + Ui.dp(112f))
            c.drawRoundRect(msgRect, Ui.dp(8f), Ui.dp(8f), panelPaint)
            c.drawRoundRect(msgRect, Ui.dp(8f), Ui.dp(8f), panelStroke)
            Ui.textCenter(c, messageText, centerX, msgRect.centerY() + Ui.dp(4f), Ui.dp(12f), 0xFFFFD700.toInt(), true)
        }

        val handTop = height - Ui.dp(150f)
        val cardW = Ui.dp(56f)
        val cardH = Ui.dp(84f)
        val spacing = minOf(cardW * 0.7f, (width - Ui.dp(24f) - cardW) / maxOf(1, hand.size - 1).toFloat())
        val totalW = cardW + (hand.size - 1) * spacing
        val startX = (width - totalW) / 2f

        for (i in hand.indices) {
            val cx = startX + i * spacing
            val cy = handTop + Ui.dp(20f)
            val cardRect = RectF(cx, cy, cx + cardW, cy + cardH)
            val card = hand[i]
            val playable = (turn == 0 && canPlay(card) && winner == -1)

            c.drawRoundRect(cardRect, Ui.dp(8f), Ui.dp(8f), cardBgPaint)
            c.drawRoundRect(cardRect, Ui.dp(8f), Ui.dp(8f), cardStrokePaint)

            if (playable) {
                c.drawRoundRect(cardRect, Ui.dp(8f), Ui.dp(8f), highlightStroke)
            }

            val innerCard = RectF(cardRect.left + Ui.dp(4f), cardRect.top + Ui.dp(4f), cardRect.right - Ui.dp(4f), cardRect.bottom - Ui.dp(4f))
            Ui.roundRect(c, innerCard, Ui.dp(6f), getCardColorInt(card.color))

            cardTextPaint.color = 0xFFFFFFFF.toInt()
            cardTextPaint.textSize = Ui.dp(22f)
            c.drawText(getCardSymbol(card.value), innerCard.centerX(), innerCard.centerY() + Ui.dp(7f), cardTextPaint)
        }

        if (showColorPicker) {
            val darkOverlay = Paint().apply { color = 0xAA000000.toInt(); style = Paint.Style.FILL }
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), darkOverlay)

            val pickerW = Ui.dp(280f)
            val pickerH = Ui.dp(160f)
            val pickerL = (width - pickerW) / 2f
            val pickerT = (height - pickerH) / 2f
            val pickerRect = RectF(pickerL, pickerT, pickerL + pickerW, pickerT + pickerH)
            c.drawRoundRect(pickerRect, Ui.dp(16f), Ui.dp(16f), panelPaint)
            c.drawRoundRect(pickerRect, Ui.dp(16f), Ui.dp(16f), panelStroke)

            Ui.textCenter(c, "Choose Wild Color", pickerL + pickerW / 2f, pickerT + Ui.dp(30f), Ui.dp(15f), Ui.TEXT, true)

            val colW = (pickerW - Ui.dp(32f)) / 4f
            val btnH = Ui.dp(60f)
            val btnTop = pickerT + Ui.dp(60f)

            for (cIdx in 0..3) {
                val bx = pickerL + Ui.dp(16f) + cIdx * colW + Ui.dp(4f)
                val bw = colW - Ui.dp(8f)
                val bRect = RectF(bx, btnTop, bx + bw, btnTop + btnH)
                Ui.roundRect(c, bRect, Ui.dp(8f), getCardColorInt(cIdx))
                Ui.textCenter(c, getColorName(cIdx), bRect.centerX(), bRect.centerY() + Ui.dp(4f), Ui.dp(11f), 0xFFFFFFFF.toInt(), true)
            }
        }

        buttons.draw(c)
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
