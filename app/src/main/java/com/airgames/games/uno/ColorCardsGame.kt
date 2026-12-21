// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.uno

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
import com.airgames.net.Session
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

        private const val TOTAL_SEATS = 4
    }

    private class Card(val color: Int, val value: Int) {
        fun isWild(): Boolean = color == 4
    }

    private val deck = ArrayList<Card>()
    private val discardPile = ArrayList<Card>()
    private val seatHands = Array(TOTAL_SEATS) { ArrayList<Card>() }
    private val seatPlayerIds = IntArray(TOTAL_SEATS) { -1 }
    private val playerCardCounts = IntArray(TOTAL_SEATS)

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

    // JuiceKit & Stats
    private val floatingTexts = FloatingTextPool(24)
    private val hitStop = HitStop()
    private val discardSpring = SpringValue(1f, stiffness = 340f, damping = 16f)
    private val badgeSpring = SpringValue(1f, stiffness = 300f, damping = 15f)
    private var botThinkTimer = 0.45f
    private var roundStartMs = System.currentTimeMillis()
    private var resultRecorded = false

    // Responsive layout metrics (updated in layout(), zero allocations in draw())
    private var compactLayout = false
    private var handCardW = 0f
    private var handCardH = 0f
    private var handY = 0f

    // Pre-allocated Paints and RectFs for zero allocations in draw()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }
    private val cardBgPaint = Paint().apply { color = 0xFFFAFAFA.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val cardStrokePaint = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val highlightStroke = Paint().apply { color = 0xFFFFD700.toInt(); strokeWidth = Ui.dp(4f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val cardTextPaint = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val darkOverlayPaint = Paint().apply { color = 0xAA000000.toInt(); style = Paint.Style.FILL }
    private val headerRect = RectF()
    private val oppRects = Array(3) { RectF() }
    private val deckRect = RectF()
    private val discRect = RectF()
    private val badgeRect = RectF()
    private val msgRect = RectF()
    private val pickerRect = RectF()
    private val pickerBtnRects = Array(4) { RectF() }
    private val tmpRect = RectF()
    private val tmpRect2 = RectF()

    init {
        setupUI()
        if (!session.isOnline || session.isHost) {
            resetGame()
        } else {
            seatPlayerIds[0] = 0
            messageText = "Syncing table with host..."
            messageTimer = 3.0f
            session.sendToHost("a|sync")
        }
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(10f), Ui.dp(54f), Ui.dp(52f))
        })
    }

    private fun seatOf(playerId: Int): Int {
        if (!session.isOnline) return 0
        val idx = seatPlayerIds.indexOfFirst { it == playerId }
        if (idx >= 0) return idx
        val sorted = session.players.sortedBy { it.id }
        val pIdx = sorted.indexOfFirst { it.id == playerId }
        return if (pIdx in 0 until TOTAL_SEATS) pIdx else 0
    }

    private val mySeat: Int
        get() = if (!session.isOnline) 0 else seatOf(session.localId).coerceIn(0, TOTAL_SEATS - 1)

    private fun seatLabel(seat: Int): String {
        if (seat == mySeat) return "You"
        val pid = seatPlayerIds[seat]
        return if (pid >= 0) session.nameOf(pid) else "Bot $seat"
    }

    private fun resetGame() {
        if (session.isOnline && !session.isHost) return

        deck.clear()
        discardPile.clear()
        for (h in seatHands) h.clear()
        winner = -1
        turn = 0
        direction = 1
        showColorPicker = false
        pendingWildCardIdx = -1
        messageText = "Game Started! Match color or number."
        messageTimer = 2.0f
        hitStop.reset()
        floatingTexts.clear()
        discardSpring.snap(1f)
        badgeSpring.snap(1f)
        botThinkTimer = (0.48f / Progression.speedMult).coerceIn(0.22f, 0.85f)
        roundStartMs = System.currentTimeMillis()
        resultRecorded = false
        SoundEngine.setIntensity(0.35f)

        if (session.isOnline) {
            val sorted = session.players.sortedBy { it.id }
            for (s in 0 until TOTAL_SEATS) {
                seatPlayerIds[s] = sorted.getOrNull(s)?.id ?: -1
            }
        } else {
            seatPlayerIds[0] = 0
            for (s in 1 until TOTAL_SEATS) seatPlayerIds[s] = -1
        }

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

        for (p in 0 until TOTAL_SEATS) {
            val pHand = seatHands[p]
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
        broadcastState()
    }

    private fun updateCardCounts() {
        for (p in 0 until TOTAL_SEATS) {
            playerCardCounts[p] = seatHands[p].size
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val top = discardPile.lastOrNull()
        val topStr = if (top != null) "${top.color}:${top.value}" else "-1:-1"
        val sb = StringBuilder("s|")
            .append(turn).append('|')
            .append(direction).append('|')
            .append(currentColor).append('|')
            .append(winner).append('|')
            .append(topStr).append('|')
        for (i in 0 until TOTAL_SEATS) {
            if (i > 0) sb.append(',')
            sb.append(playerCardCounts[i])
        }
        sb.append('|')
        for (i in 0 until TOTAL_SEATS) {
            if (i > 0) sb.append(',')
            sb.append(seatPlayerIds[i])
        }
        sb.append('|')
        for (s in 0 until TOTAL_SEATS) {
            if (s > 0) sb.append(';')
            val h = seatHands[s]
            for (j in h.indices) {
                if (j > 0) sb.append(',')
                sb.append(h[j].color).append(':').append(h[j].value)
            }
        }
        sb.append('|').append(messageText.replace('|', ' ').replace('\n', ' '))
        session.broadcast(sb.toString())
    }

    override fun onNetMessage(from: Int, msg: String) {
        if (!session.isOnline) return
        if (!session.isHost) {
            if (msg.startsWith("s|")) {
                applyNetState(msg)
            }
            return
        }

        // Host handles guest intents
        if (!msg.startsWith("a|")) return
        val parts = msg.split('|')
        val action = parts.getOrNull(1) ?: return
        when (action) {
            "sync" -> broadcastState()
            "restart" -> if (winner != -1) {
                resetGame()
                startLoop()
                invalidate()
            }
            "draw" -> {
                val seat = seatOf(from)
                if (winner == -1 && seat == turn && seatPlayerIds[seat] == from) {
                    executeDraw(seat)
                }
            }
            "play" -> {
                val seat = seatOf(from)
                val idx = parts.getOrNull(2)?.toIntOrNull() ?: return
                val wildColor = parts.getOrNull(3)?.toIntOrNull() ?: 0
                if (winner == -1 && seat == turn && seatPlayerIds[seat] == from) {
                    executePlay(seat, idx, wildColor)
                }
            }
        }
    }

    override fun onPlayerLeft(id: Int) {
        if (!session.isOnline || !session.isHost) return
        val seat = seatOf(id)
        if (seat in 1 until TOTAL_SEATS && seatPlayerIds[seat] == id) {
            seatPlayerIds[seat] = -1
            messageText = "${session.nameOf(id)} left - Bot took over"
            messageTimer = 2.0f
            botThinkTimer = 0.45f
            broadcastState()
            invalidate()
        }
    }

    private fun applyNetState(msg: String) {
        val parts = msg.split('|')
        if (parts.size < 10) return

        val prevWinner = winner
        val prevTop = discardPile.lastOrNull()
        val prevTopC = prevTop?.color ?: -1
        val prevTopV = prevTop?.value ?: -1
        val prevColor = currentColor
        val prevTurn = turn

        turn = (parts[1].toIntOrNull() ?: turn).coerceIn(0, TOTAL_SEATS - 1)
        direction = if ((parts[2].toIntOrNull() ?: 1) < 0) -1 else 1
        currentColor = (parts[3].toIntOrNull() ?: currentColor).coerceIn(0, 3)
        val newWinner = parts[4].toIntOrNull() ?: -1

        val topParts = parts[5].split(':')
        val topC = topParts.getOrNull(0)?.toIntOrNull() ?: -1
        val topV = topParts.getOrNull(1)?.toIntOrNull() ?: -1
        if (topC >= 0 && topV >= 0) {
            discardPile.clear()
            discardPile.add(Card(topC, topV))
        }

        val cntParts = parts[6].split(',')
        for (i in 0 until TOTAL_SEATS) {
            playerCardCounts[i] = cntParts.getOrNull(i)?.toIntOrNull() ?: 0
        }

        val seatParts = parts[7].split(',')
        for (i in 0 until TOTAL_SEATS) {
            seatPlayerIds[i] = seatParts.getOrNull(i)?.toIntOrNull() ?: -1
        }

        val handsParts = parts[8].split(';')
        for (s in 0 until TOTAL_SEATS) {
            seatHands[s].clear()
            val rawHand = handsParts.getOrNull(s).orEmpty()
            if (rawHand.isNotEmpty()) {
                for (tok in rawHand.split(',')) {
                    val cv = tok.split(':')
                    val c = cv.getOrNull(0)?.toIntOrNull()
                    val v = cv.getOrNull(1)?.toIntOrNull()
                    if (c != null && v != null) seatHands[s].add(Card(c, v))
                }
            }
        }

        messageText = parts[9]
        if (messageText.isNotEmpty()) messageTimer = 1.6f

        if (prevWinner != -1 && newWinner == -1) {
            winner = -1
            showColorPicker = false
            pendingWildCardIdx = -1
            hitStop.reset()
            floatingTexts.clear()
            discardSpring.snap(1f)
            badgeSpring.snap(1f)
            roundStartMs = System.currentTimeMillis()
            resultRecorded = false
        } else {
            winner = newWinner
            val cardChanged = (topC != prevTopC || topV != prevTopV || currentColor != prevColor) && topC >= 0
            if (cardChanged && topC >= 0) {
                onCardPlayedFeedback(Card(topC, topV), playerCardCounts[prevTurn].coerceAtLeast(0))
            } else if (turn != prevTurn) {
                SoundEngine.cardSnap()
                updateIntensity()
            }
        }

        if (prevWinner == -1 && newWinner != -1) {
            val won = (newWinner == mySeat)
            if (won) scoreWins++ else scoreLosses++
            recordMatchStats(won)
            playMatchEndFeedback(newWinner)
        }
        invalidate()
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
        val pad = Ui.dp(12f)
        compactLayout = h < Ui.dp(520f)

        val backSize = Ui.dp(if (compactLayout) 40f else 42f)
        if (buttons.items.isNotEmpty()) {
            buttons.items[0].rect.set(pad, Ui.dp(10f), pad + backSize, Ui.dp(10f) + backSize)
        }

        if (compactLayout) {
            headerRect.set(pad + backSize + Ui.dp(8f), Ui.dp(10f), w - pad, Ui.dp(10f) + backSize)
        } else {
            headerRect.set(pad, Ui.dp(62f), w - pad, Ui.dp(122f))
        }

        val oppTop = headerRect.bottom + Ui.dp(if (compactLayout) 6f else 10f)
        val oppH = Ui.dp(if (compactLayout) 28f else 36f)
        val oppSlotW = (w - pad * 2) / 3f
        for (i in 0..2) {
            val ox = pad + i * oppSlotW + oppSlotW * 0.5f
            val halfW = oppSlotW * 0.46f
            oppRects[i].set(ox - halfW, oppTop, ox + halfW, oppTop + oppH)
        }

        handCardH = Ui.dp(if (compactLayout) 60f else 84f)
        handCardW = Ui.dp(if (compactLayout) 42f else 56f)
        val handBottomPad = Ui.dp(if (compactLayout) 8f else 22f)
        handY = h - handBottomPad - handCardH

        val arenaTop = oppTop + oppH + Ui.dp(if (compactLayout) 6f else 10f)
        val arenaBottom = handY - Ui.dp(if (compactLayout) 6f else 10f)
        val arenaH = (arenaBottom - arenaTop).coerceAtLeast(Ui.dp(80f))

        val badgeH = Ui.dp(if (compactLayout) 24f else 30f)
        val msgH = Ui.dp(if (compactLayout) 24f else 28f)
        val msgBeside = compactLayout && w > h * 1.35f && arenaH < Ui.dp(130f)
        val stackReserve = badgeH + Ui.dp(6f) + if (msgBeside) 0f else (msgH + Ui.dp(6f))
        val midCardH = minOf(Ui.dp(if (compactLayout) 56f else 80f), (arenaH - stackReserve).coerceAtLeast(Ui.dp(36f)))
        val midCardW = midCardH * 0.64f

        val centerX = if (msgBeside) w * 0.38f else w * 0.5f
        val topOfCards = arenaTop + maxOf(0f, (arenaH - midCardH - stackReserve) * 0.45f)
        deckRect.set(centerX - midCardW - Ui.dp(8f), topOfCards, centerX - Ui.dp(8f), topOfCards + midCardH)
        discRect.set(centerX + Ui.dp(8f), topOfCards, centerX + midCardW + Ui.dp(8f), topOfCards + midCardH)

        val badgeTop = discRect.bottom + Ui.dp(6f)
        badgeRect.set(centerX - Ui.dp(74f), badgeTop, centerX + Ui.dp(74f), badgeTop + badgeH)

        if (msgBeside) {
            val msgLeft = discRect.right + Ui.dp(14f)
            val msgRight = (w - pad).coerceAtLeast(msgLeft + Ui.dp(120f))
            val msgTop = deckRect.centerY() - msgH * 0.5f
            msgRect.set(msgLeft, msgTop, msgRight, msgTop + msgH)
        } else {
            val msgTop = minOf(badgeRect.bottom + Ui.dp(6f), arenaBottom - msgH)
            val halfMsgW = minOf(Ui.dp(145f), (w - pad * 2) * 0.5f)
            msgRect.set(centerX - halfMsgW, msgTop, centerX + halfMsgW, msgTop + msgH)
        }

        val pickerW = minOf(Ui.dp(280f), w - Ui.dp(32f))
        val pickerH = minOf(Ui.dp(160f), h - Ui.dp(32f))
        val pickerL = (w - pickerW) / 2f
        val pickerT = (h - pickerH) / 2f
        pickerRect.set(pickerL, pickerT, pickerL + pickerW, pickerT + pickerH)
        val colW = (pickerW - Ui.dp(32f)) / 4f
        val pBtnH = minOf(Ui.dp(60f), pickerH * 0.42f)
        val pBtnTop = pickerT + pickerH * 0.38f
        for (cIdx in 0..3) {
            val bx = pickerL + Ui.dp(16f) + cIdx * colW + Ui.dp(4f)
            val bw = colW - Ui.dp(8f)
            pickerBtnRects[cIdx].set(bx, pBtnTop, bx + bw, pBtnTop + pBtnH)
        }
    }

    private fun updateIntensity() {
        var minCards = seatHands[mySeat].size
        for (p in 0 until TOTAL_SEATS) {
            minCards = minOf(minCards, playerCardCounts[p])
        }
        SoundEngine.setIntensity((0.30f + (7 - minCards).coerceIn(0, 6) * 0.11f).coerceIn(0.25f, 1f))
    }

    private fun onCardPlayedFeedback(card: Card, cardsLeft: Int) {
        discardSpring.value = 1.28f
        discardSpring.impulse(2.4f)
        badgeSpring.value = 1.22f

        val fx = if (discRect.width() > 0f) discRect.centerX() else width / 2f + Ui.dp(35f)
        val fy = if (discRect.height() > 0f) discRect.top else height / 2f - Ui.dp(35f)

        SoundEngine.cardSnap()
        when (card.value) {
            10 -> {
                hitStop.trigger(0.055f)
                SoundEngine.hit()
                SoundEngine.haptic(app, heavy = false)
                floatingTexts.spawn(fx, fy, "SKIP ⊘", 0xFFFF9F1C.toInt(), 1.15f, 0.9f)
            }
            11 -> {
                hitStop.trigger(0.045f)
                SoundEngine.clink()
                SoundEngine.haptic(app, heavy = false)
                floatingTexts.spawn(fx, fy, "REVERSE ⇄", 0xFF4CC9F0.toInt(), 1.15f, 0.9f)
            }
            12 -> {
                hitStop.trigger(0.06f)
                SoundEngine.hit()
                SoundEngine.haptic(app, heavy = true)
                floatingTexts.spawn(fx, fy, "+2 DRAW!", 0xFFFF5C8A.toInt(), 1.25f, 0.95f)
            }
            13 -> {
                hitStop.trigger(0.05f)
                SoundEngine.perfect(1)
                SoundEngine.haptic(app, heavy = false)
                floatingTexts.spawn(fx, fy, "WILD!", 0xFFE9C46A.toInt(), 1.2f, 0.9f)
            }
            14 -> {
                hitStop.trigger(0.075f)
                SoundEngine.hit()
                SoundEngine.perfect(2)
                SoundEngine.haptic(app, heavy = true)
                floatingTexts.spawn(fx, fy, "+4 WILD!", 0xFFFF006E.toInt(), 1.35f, 1.0f)
            }
            else -> {
                SoundEngine.haptic(app, heavy = false)
            }
        }

        if (cardsLeft == 1) {
            hitStop.trigger(0.065f)
            SoundEngine.perfect(4)
            floatingTexts.spawn(width / 2f, maxOf(Ui.dp(90f), discRect.top - Ui.dp(24f)), "UNO!", 0xFFFFD166.toInt(), 1.5f, 1.0f)
        }
        updateIntensity()
    }

    private fun recordMatchStats(won: Boolean) {
        if (resultRecorded) return
        resultRecorded = true
        var oppCards = 0
        for (p in 0 until TOTAL_SEATS) {
            if (p != mySeat) oppCards += playerCardCounts[p]
        }
        val mySize = seatHands[mySeat].size
        val score = if (won) 150 + oppCards * 20 else maxOf(10, (10 - mySize).coerceAtLeast(1) * 10)
        val durationSec = ((System.currentTimeMillis() - roundStartMs) / 1000L).coerceAtLeast(1L)
        GameStats.recordResult(
            gameId = INFO.id,
            score = score,
            won = won,
            durationSec = durationSec,
            difficulty = Progression.difficulty,
            category = INFO.category
        )
        Progression.awardGame(score, bonusCoins = if (won) 20 else 4)
    }

    private fun playMatchEndFeedback(winSeat: Int) {
        hitStop.trigger(0.085f)
        discardSpring.value = 1.35f
        discardSpring.impulse(3f)
        val won = (winSeat == mySeat)
        if (won) {
            SoundEngine.win()
            SoundEngine.cheer()
            SoundEngine.haptic(app, heavy = true)
            floatingTexts.spawn(width / 2f, height * 0.38f, "YOU WIN!", 0xFFFFD166.toInt(), 1.45f, 1.2f)
        } else {
            SoundEngine.lose()
            SoundEngine.hit()
            SoundEngine.haptic(app, heavy = true)
            floatingTexts.spawn(width / 2f, height * 0.38f, "${seatLabel(winSeat).uppercase()} WINS", 0xFFFF5C8A.toInt(), 1.2f, 1.2f)
        }
    }

    private fun finishMatch(winSeat: Int) {
        winner = winSeat
        val won = (winSeat == mySeat)
        if (won) scoreWins++ else scoreLosses++
        recordMatchStats(won)
        playMatchEndFeedback(winSeat)
        broadcastState()
    }

    private fun executePlay(seat: Int, cardIdx: Int, wildColor: Int) {
        if (winner != -1 || seat != turn) return
        val pHand = seatHands[seat]
        if (cardIdx !in pHand.indices) return
        val card = pHand[cardIdx]
        if (!canPlay(card)) return

        pHand.removeAt(cardIdx)
        discardPile.add(card)
        if (card.isWild()) {
            currentColor = wildColor.coerceIn(0, 3)
            messageText = "${seatLabel(seat)} played Wild (${getColorName(currentColor)})"
        } else {
            currentColor = card.color
            messageText = "${seatLabel(seat)} played ${getCardColorName(card.color)} ${getCardSymbol(card.value)}"
        }
        messageTimer = 1.5f

        onCardPlayedFeedback(card, pHand.size)
        applyCardEffect(card)

        if (pHand.isEmpty()) {
            updateCardCounts()
            finishMatch(seat)
        } else {
            advanceTurn()
            updateCardCounts()
            broadcastState()
        }
        invalidate()
    }

    private fun executeDraw(seat: Int) {
        if (winner != -1 || seat != turn) return
        if (deck.isEmpty()) reshuffleDeck()
        if (deck.isNotEmpty()) {
            seatHands[seat].add(deck.removeAt(0))
            SoundEngine.cardSnap()
            if (seat == mySeat) {
                SoundEngine.haptic(app, heavy = false)
                floatingTexts.spawn(deckRect.centerX(), deckRect.top, "+1 CARD", 0xFF9AA3C7.toInt(), 0.9f, 0.7f)
            }
            messageText = "${seatLabel(seat)} drew a card"
            messageTimer = 1.2f
        }
        updateIntensity()
        advanceTurn()
        updateCardCounts()
        broadcastState()
        invalidate()
    }

    private fun chooseBotCardIndex(bHand: List<Card>): Int {
        val topVal = discardPile.lastOrNull()?.value ?: -1
        val playable = ArrayList<Int>()
        for (i in bHand.indices) {
            val c = bHand[i]
            if (c.isWild() || c.color == currentColor || c.value == topVal) {
                playable.add(i)
            }
        }
        if (playable.isEmpty()) return -1

        val iq = Progression.botIQ
        if (Random.nextFloat() > iq) {
            return playable[Random.nextInt(playable.size)]
        }

        val nextP = (turn + direction + TOTAL_SEATS * 10) % TOTAL_SEATS
        val nextCards = playerCardCounts[nextP]

        val colorCounts = IntArray(4)
        for (c in bHand) if (!c.isWild()) colorCounts[c.color]++

        var bestIdx = playable[0]
        var bestScore = Int.MIN_VALUE
        for (idx in playable) {
            val c = bHand[idx]
            var s = 0
            if (c.isWild()) {
                s -= 20
                if (c.value == 14 && nextCards <= 2) s += 45
            } else {
                s += colorCounts[c.color] * 5
                if (c.value in 10..12) {
                    s += if (nextCards <= 3) 35 else 12
                }
            }
            if (s > bestScore) {
                bestScore = s
                bestIdx = idx
            }
        }
        return bestIdx
    }

    override fun update(dt: Float) {
        floatingTexts.update(dt)
        discardSpring.update(dt)
        badgeSpring.update(dt)

        if (messageTimer > 0) {
            messageTimer -= dt
        }

        if (hitStop.update(dt)) return
        if (winner != -1) return

        // Clients never run bot AI locally
        if (session.isOnline && !session.isHost) return

        // Host (or offline) executes AI only for bot seats (seatPlayerIds[turn] == -1)
        if (seatPlayerIds[turn] == -1) {
            botThinkTimer -= dt
            if (botThinkTimer > 0f) return
            botThinkTimer = (0.48f / Progression.speedMult).coerceIn(0.22f, 0.85f)

            val bHand = seatHands[turn]
            val playedIdx = chooseBotCardIndex(bHand)
            if (playedIdx != -1) {
                val card = bHand[playedIdx]
                var bestColor = card.color
                if (card.isWild()) {
                    val counts = IntArray(4)
                    for (c in bHand) if (!c.isWild()) counts[c.color]++
                    bestColor = 0
                    var maxC = -1
                    for (c in 0..3) {
                        if (counts[c] > maxC) {
                            maxC = counts[c]
                            bestColor = c
                        }
                    }
                }
                executePlay(turn, playedIdx, bestColor)
            } else {
                executeDraw(turn)
            }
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
        when (card.value) {
            10 -> {
                turn = (turn + direction * 2 + TOTAL_SEATS * 10) % TOTAL_SEATS
            }
            11 -> {
                direction *= -1
            }
            12 -> {
                val nextP = (turn + direction + TOTAL_SEATS * 10) % TOTAL_SEATS
                drawCardsForPlayer(nextP, 2)
            }
            14 -> {
                val nextP = (turn + direction + TOTAL_SEATS * 10) % TOTAL_SEATS
                drawCardsForPlayer(nextP, 4)
            }
        }
    }

    private fun drawCardsForPlayer(p: Int, count: Int) {
        val pHand = seatHands[p]
        for (i in 0 until count) {
            if (deck.isEmpty()) reshuffleDeck()
            if (deck.isNotEmpty()) pHand.add(deck.removeAt(0))
        }
        updateCardCounts()
    }

    private fun advanceTurn() {
        turn = (turn + direction + TOTAL_SEATS * 10) % TOTAL_SEATS
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (winner != -1) {
                if (!session.isOnline || session.isHost) {
                    resetGame()
                    startLoop()
                    invalidate()
                } else {
                    session.sendToHost("a|restart")
                }
                return true
            }

            if (showColorPicker) {
                if (pickerRect.contains(x, y)) {
                    for (cIdx in 0..3) {
                        if (pickerBtnRects[cIdx].contains(x, y)) {
                            showColorPicker = false
                            val idx = pendingWildCardIdx
                            pendingWildCardIdx = -1
                            val myHand = seatHands[mySeat]
                            if (idx in myHand.indices && turn == mySeat) {
                                if (!session.isOnline || session.isHost) {
                                    executePlay(mySeat, idx, cIdx)
                                } else {
                                    session.sendToHost("a|play|$idx|$cIdx")
                                }
                            }
                            invalidate()
                            break
                        }
                    }
                }
                return true
            }

            if (turn == mySeat) {
                if (deckRect.contains(x, y)) {
                    if (!session.isOnline || session.isHost) {
                        executeDraw(mySeat)
                    } else {
                        session.sendToHost("a|draw")
                    }
                    return true
                }

                val myHand = seatHands[mySeat]
                if (y >= handY - Ui.dp(10f) && myHand.isNotEmpty()) {
                    val spacing = minOf(handCardW * 0.7f, (width - Ui.dp(24f) - handCardW) / maxOf(1, myHand.size - 1).toFloat())
                    val totalW = handCardW + (myHand.size - 1) * spacing
                    val startX = (width - totalW) / 2f

                    for (i in myHand.indices.reversed()) {
                        val cx = startX + i * spacing
                        tmpRect.set(cx, handY, cx + handCardW, handY + handCardH)
                        if (tmpRect.contains(x, y)) {
                            val card = myHand[i]
                            if (canPlay(card)) {
                                if (card.isWild()) {
                                    pendingWildCardIdx = i
                                    showColorPicker = true
                                    SoundEngine.click()
                                } else if (!session.isOnline || session.isHost) {
                                    executePlay(mySeat, i, card.color)
                                } else {
                                    session.sendToHost("a|play|$i|${card.color}")
                                }
                                invalidate()
                            } else {
                                SoundEngine.hit()
                                SoundEngine.haptic(app, heavy = false)
                                floatingTexts.spawn(tmpRect.centerX(), tmpRect.top, "NO MATCH!", 0xFFFF5C8A.toInt(), 0.9f, 0.65f)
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

        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelPaint)
        c.drawRoundRect(headerRect, Ui.dp(12f), Ui.dp(12f), panelStroke)

        val statStr = "Wins: $scoreWins  |  Losses: $scoreLosses  |  ${Progression.diffName}"
        val turnStr = when {
            winner == mySeat -> "🎉 You Won! Tap to Play Again"
            winner != -1 -> "${seatLabel(winner)} Won! Tap to Play Again"
            turn == mySeat -> "Your Turn (Tap card or deck)"
            else -> "${seatLabel(turn)}'s Turn..."
        }
        if (compactLayout) {
            Ui.textCenter(c, statStr, headerRect.centerX(), headerRect.top + Ui.dp(13f), Ui.dp(11f), Ui.TEXT, true)
            Ui.textCenter(c, turnStr, headerRect.centerX(), headerRect.bottom - Ui.dp(11f), Ui.dp(11f), if (winner != -1) 0xFFFFD700.toInt() else Ui.MUTED, false)
        } else {
            Ui.textCenter(c, statStr, headerRect.centerX(), headerRect.top + Ui.dp(20f), Ui.dp(13f), Ui.TEXT, true)
            Ui.textCenter(c, turnStr, headerRect.centerX(), headerRect.bottom - Ui.dp(16f), Ui.dp(13f), if (winner != -1) 0xFFFFD700.toInt() else Ui.MUTED, false)
        }

        val seat = mySeat
        for (i in 0..2) {
            val p = (seat + 1 + i) % TOTAL_SEATS
            val oppRect = oppRects[i]
            val isTurn = turn == p && winner == -1
            c.drawRoundRect(oppRect, Ui.dp(8f), Ui.dp(8f), panelPaint)
            if (isTurn) c.drawRoundRect(oppRect, Ui.dp(8f), Ui.dp(8f), highlightStroke)
            val label = "${seatLabel(p).take(8)}: ${playerCardCounts[p]}"
            Ui.textCenter(c, label, oppRect.centerX(), oppRect.centerY(), Ui.dp(if (compactLayout) 11f else 12f), Ui.TEXT, isTurn)
        }

        c.drawRoundRect(deckRect, Ui.dp(8f), Ui.dp(8f), cardBgPaint)
        c.drawRoundRect(deckRect, Ui.dp(8f), Ui.dp(8f), cardStrokePaint)
        Ui.textCenter(c, "UNO", deckRect.centerX(), deckRect.centerY(), Ui.dp(if (compactLayout) 12f else 14f), Ui.ACCENT, true)

        val dScale = discardSpring.value.coerceIn(0.8f, 1.5f)
        c.save()
        c.scale(dScale, dScale, discRect.centerX(), discRect.centerY())
        c.drawRoundRect(discRect, Ui.dp(8f), Ui.dp(8f), cardBgPaint)
        c.drawRoundRect(discRect, Ui.dp(8f), Ui.dp(8f), cardStrokePaint)

        val topCard = discardPile.lastOrNull()
        if (topCard != null) {
            val colorInt = getCardColorInt(topCard.color)
            tmpRect2.set(discRect.left + Ui.dp(4f), discRect.top + Ui.dp(4f), discRect.right - Ui.dp(4f), discRect.bottom - Ui.dp(4f))
            Ui.roundRect(c, tmpRect2, Ui.dp(6f), colorInt)
            cardTextPaint.color = 0xFFFFFFFF.toInt()
            cardTextPaint.textSize = Ui.dp(if (compactLayout) 16f else 20f)
            c.drawText(getCardSymbol(topCard.value), tmpRect2.centerX(), tmpRect2.centerY() + Ui.dp(6f), cardTextPaint)
        }
        c.restore()

        val bScale = badgeSpring.value.coerceIn(0.85f, 1.35f)
        c.save()
        c.scale(bScale, bScale, badgeRect.centerX(), badgeRect.centerY())
        Ui.roundRect(c, badgeRect, Ui.dp(8f), getCardColorInt(currentColor))
        Ui.textCenter(c, "Active: ${getColorName(currentColor)}", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(if (compactLayout) 11f else 12f), 0xFFFFFFFF.toInt(), true)
        c.restore()

        if (messageTimer > 0 && messageText.isNotEmpty()) {
            c.drawRoundRect(msgRect, Ui.dp(8f), Ui.dp(8f), panelPaint)
            c.drawRoundRect(msgRect, Ui.dp(8f), Ui.dp(8f), panelStroke)
            Ui.textCenter(c, messageText, msgRect.centerX(), msgRect.centerY(), Ui.dp(if (compactLayout) 11f else 12f), 0xFFFFD700.toInt(), true)
        }

        val myHand = seatHands[seat]
        if (myHand.isNotEmpty()) {
            val spacing = minOf(handCardW * 0.7f, (width - Ui.dp(24f) - handCardW) / maxOf(1, myHand.size - 1).toFloat())
            val totalW = handCardW + (myHand.size - 1) * spacing
            val startX = (width - totalW) / 2f

            for (i in myHand.indices) {
                val cx = startX + i * spacing
                tmpRect.set(cx, handY, cx + handCardW, handY + handCardH)
                val card = myHand[i]
                val playable = (turn == seat && canPlay(card) && winner == -1)

                c.drawRoundRect(tmpRect, Ui.dp(8f), Ui.dp(8f), cardBgPaint)
                c.drawRoundRect(tmpRect, Ui.dp(8f), Ui.dp(8f), cardStrokePaint)

                if (playable) {
                    c.drawRoundRect(tmpRect, Ui.dp(8f), Ui.dp(8f), highlightStroke)
                }

                tmpRect2.set(tmpRect.left + Ui.dp(4f), tmpRect.top + Ui.dp(4f), tmpRect.right - Ui.dp(4f), tmpRect.bottom - Ui.dp(4f))
                Ui.roundRect(c, tmpRect2, Ui.dp(6f), getCardColorInt(card.color))

                cardTextPaint.color = 0xFFFFFFFF.toInt()
                cardTextPaint.textSize = Ui.dp(if (compactLayout) 17f else 22f)
                c.drawText(getCardSymbol(card.value), tmpRect2.centerX(), tmpRect2.centerY() + Ui.dp(6f), cardTextPaint)
            }
        }

        if (showColorPicker) {
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), darkOverlayPaint)

            c.drawRoundRect(pickerRect, Ui.dp(16f), Ui.dp(16f), panelPaint)
            c.drawRoundRect(pickerRect, Ui.dp(16f), Ui.dp(16f), panelStroke)

            Ui.textCenter(c, "Choose Wild Color", pickerRect.centerX(), pickerRect.top + Ui.dp(28f), Ui.dp(15f), Ui.TEXT, true)

            for (cIdx in 0..3) {
                val bRect = pickerBtnRects[cIdx]
                Ui.roundRect(c, bRect, Ui.dp(8f), getCardColorInt(cIdx))
                Ui.textCenter(c, getColorName(cIdx), bRect.centerX(), bRect.centerY(), Ui.dp(11f), 0xFFFFFFFF.toInt(), true)
            }
        }

        floatingTexts.draw(c, Ui.dp(18f))
        buttons.draw(c)
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
