// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.blackjack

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

class BlackjackGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "blackjack",
            name = "21 Royale",
            tagline = "Beat dealer to 21",
            color = 0xFF1B4332.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Classic"
        ) { app, session -> BlackjackGame(app, session) }
    }

    // Game States
    enum class State {
        BETTING,
        PLAYER_TURN,
        DEALER_TURN,
        ROUND_OVER
    }

    private var gameState = State.BETTING
    private var chips = 500
    private var currentBet = 50

    // Card representation: suit (0..3: Hearts, Diamonds, Clubs, Spades), rank (1..13: Ace to King)
    class Card(val suit: Int, val rank: Int) {
        fun value(): Int {
            if (rank == 1) return 11
            if (rank >= 10) return 10
            return rank
        }
        val isAce: Boolean get() = rank == 1
    }

    private val deck = ArrayList<Card>()
    private val playerHand = ArrayList<Card>()
    private val dealerHand = ArrayList<Card>()

    private var message = "Place your bet and tap DEAL"
    private var lastResult = "" // "WIN", "BLACKJACK", "BUST", "DEALER BUST", "PUSH", "LOSE"

    // UI elements
    private val buttons = ButtonSet()
    private val cardRect = RectF()
    private val feltRect = RectF()

    // Preallocated paints for zero allocations in draw()
    private val bgPaint = Paint().apply { color = 0xFF0D2818.toInt(); style = Paint.Style.FILL }
    private val feltPaint = Paint().apply { color = 0xFF1B4332.toInt(); style = Paint.Style.FILL }
    private val feltBorderPaint = Paint().apply { color = 0xFF2D6A4F.toInt(); strokeWidth = Ui.dp(3f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val cardBgPaint = Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val cardBackPaint = Paint().apply { color = 0xFF1A237E.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val cardBackDetailPaint = Paint().apply { color = 0xFF3F51B5.toInt(); strokeWidth = Ui.dp(1.5f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val cardStrokePaint = Paint().apply { color = 0xFFB0BEC5.toInt(); strokeWidth = Ui.dp(1f); style = Paint.Style.STROKE; isAntiAlias = true }
    
    private val textRedPaint = Paint().apply { color = 0xFFD32F2F.toInt(); isAntiAlias = true }
    private val textBlackPaint = Paint().apply { color = 0xFF212121.toInt(); isAntiAlias = true }
    private val textGoldPaint = Paint().apply { color = 0xFFFFD700.toInt(); isAntiAlias = true }
    private val textWhitePaint = Paint().apply { color = 0xFFFFFFFF.toInt(); isAntiAlias = true }
    private val textMutedPaint = Paint().apply { color = 0xFF94A3B8.toInt(); isAntiAlias = true }

    init {
        loadChips()
        buildDeck()
        setupUI()
    }

    private fun loadChips() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", android.content.Context.MODE_PRIVATE)
            chips = prefs.getInt("blackjack_chips", 500)
            if (chips < 25) chips = 500 // auto-reload if broke
        } catch (e: Exception) {
            chips = 500
        }
    }

    private fun saveChips() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", android.content.Context.MODE_PRIVATE)
            prefs.edit().putInt("blackjack_chips", chips).apply()
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun buildDeck() {
        deck.clear()
        for (suit in 0..3) {
            for (rank in 1..13) {
                deck.add(Card(suit, rank))
            }
        }
        deck.shuffle(Random(System.currentTimeMillis()))
    }

    private fun drawCard(): Card {
        if (deck.size < 10) {
            buildDeck()
        }
        return deck.removeAt(deck.size - 1)
    }

    private fun setupUI() {
        buttons.clear()

        // Back button top-left
        buttons.add(Button("‹", 0xFF2D6A4F.toInt(), null) {
            saveChips()
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })

        val w = width.toFloat().coerceAtLeast(300f)
        val h = height.toFloat().coerceAtLeast(400f)

        if (gameState == State.BETTING) {
            val btnW = Ui.dp(85f)
            val btnH = Ui.dp(46f)
            val y = h - Ui.dp(80f)
            val startX = (w - (btnW * 4 + Ui.dp(30f))) / 2f

            // +25
            buttons.add(Button("+25", Ui.CARD, "Bet") {
                if (chips >= 25) {
                    currentBet += 25
                    chips -= 25
                }
            }.apply {
                rect.set(startX, y, startX + btnW, y + btnH)
            })

            // +100
            buttons.add(Button("+100", Ui.CARD, "Bet") {
                if (chips >= 100) {
                    currentBet += 100
                    chips -= 100
                }
            }.apply {
                rect.set(startX + btnW + Ui.dp(10f), y, startX + btnW * 2 + Ui.dp(10f), y + btnH)
            })

            // CLEAR
            buttons.add(Button("Clear", Ui.CARD2, "Bet") {
                chips += currentBet
                currentBet = 0
            }.apply {
                rect.set(startX + btnW * 2 + Ui.dp(20f), y, startX + btnW * 3 + Ui.dp(20f), y + btnH)
            })

            // DEAL
            buttons.add(Button("DEAL", Ui.ACCENT, "Start") {
                if (currentBet <= 0) {
                    currentBet = min(50, chips)
                    if (currentBet <= 0) currentBet = 25
                    chips -= currentBet
                }
                startRound()
            }.apply {
                rect.set(startX + btnW * 3 + Ui.dp(30f), y, startX + btnW * 4 + Ui.dp(30f), y + btnH)
            })

        } else if (gameState == State.PLAYER_TURN) {
            val btnW = Ui.dp(100f)
            val btnH = Ui.dp(48f)
            val y = h - Ui.dp(80f)
            val spacing = Ui.dp(14f)
            val totalW = btnW * 3 + spacing * 2
            val startX = (w - totalW) / 2f

            // HIT
            buttons.add(Button("HIT", 0xFF2E7D32.toInt(), "Card") {
                playerHand.add(drawCard())
                val score = calculateHandScore(playerHand)
                if (score > 21) {
                    lastResult = "BUST!"
                    message = "You busted over 21!"
                    gameState = State.ROUND_OVER
                    setupUI()
                } else if (score == 21) {
                    standDealer()
                }
            }.apply {
                rect.set(startX, y, startX + btnW, y + btnH)
            })

            // STAND
            buttons.add(Button("STAND", 0xFFC62828.toInt(), "Hold") {
                standDealer()
            }.apply {
                rect.set(startX + btnW + spacing, y, startX + btnW * 2 + spacing, y + btnH)
            })

            // DOUBLE
            val canDouble = playerHand.size == 2 && chips >= currentBet
            val doubleColor = if (canDouble) 0xFFF57F17.toInt() else 0xFF37474F.toInt()
            buttons.add(Button("DOUBLE", doubleColor, "2x") {
                if (canDouble) {
                    chips -= currentBet
                    currentBet *= 2
                    playerHand.add(drawCard())
                    val score = calculateHandScore(playerHand)
                    if (score > 21) {
                        lastResult = "BUST!"
                        message = "You busted after doubling!"
                        gameState = State.ROUND_OVER
                        setupUI()
                    } else {
                        standDealer()
                    }
                }
            }.apply {
                rect.set(startX + (btnW + spacing) * 2, y, startX + totalW, y + btnH)
            })

        } else if (gameState == State.ROUND_OVER) {
            val btnW = Ui.dp(160f)
            val btnH = Ui.dp(50f)
            val y = h - Ui.dp(85f)
            val startX = (w - btnW) / 2f

            buttons.add(Button("NEW ROUND", Ui.ACCENT, "Continue") {
                if (chips < 25) {
                    chips = 500 // Auto-reload if broke
                }
                currentBet = 50
                if (chips >= 50) {
                    chips -= 50
                    currentBet = 50
                } else {
                    currentBet = chips
                    chips = 0
                }
                gameState = State.BETTING
                message = "Place your bet and tap DEAL"
                setupUI()
            }.apply {
                rect.set(startX, y, startX + btnW, y + btnH)
            })
        }
    }

    private fun startRound() {
        playerHand.clear()
        dealerHand.clear()
        lastResult = ""

        playerHand.add(drawCard())
        dealerHand.add(drawCard())
        playerHand.add(drawCard())
        dealerHand.add(drawCard())

        val pScore = calculateHandScore(playerHand)
        val dScore = calculateHandScore(dealerHand)

        if (pScore == 21 && dScore == 21) {
            lastResult = "PUSH"
            message = "Both have Blackjack! Push."
            chips += currentBet
            currentBet = 0
            gameState = State.ROUND_OVER
        } else if (pScore == 21) {
            lastResult = "BLACKJACK!"
            message = "Natural Blackjack! You win 3:2!"
            chips += (currentBet * 2.5).toInt()
            currentBet = 0
            gameState = State.ROUND_OVER
        } else if (dScore == 21) {
            lastResult = "DEALER BJ"
            message = "Dealer has Blackjack! You lose."
            currentBet = 0
            gameState = State.ROUND_OVER
        } else {
            gameState = State.PLAYER_TURN
            message = "Your turn: Hit, Stand, or Double"
        }
        setupUI()
        saveChips()
    }

    private fun standDealer() {
        gameState = State.DEALER_TURN
        val pScore = calculateHandScore(playerHand)

        // Dealer draws until 17 or higher
        while (calculateHandScore(dealerHand) < 17) {
            dealerHand.add(drawCard())
        }

        val dScore = calculateHandScore(dealerHand)

        if (dScore > 21) {
            lastResult = "DEALER BUST!"
            message = "Dealer busts! You win!"
            chips += currentBet * 2
            currentBet = 0
        } else if (pScore > dScore) {
            lastResult = "YOU WIN!"
            message = "Your $pScore beats dealer's $dScore!"
            chips += currentBet * 2
            currentBet = 0
        } else if (pScore < dScore) {
            lastResult = "DEALER WINS"
            message = "Dealer's $dScore beats your $pScore."
            currentBet = 0
        } else {
            lastResult = "PUSH"
            message = "Push! Tie score of $pScore."
            chips += currentBet
            currentBet = 0
        }

        gameState = State.ROUND_OVER
        setupUI()
        saveChips()
    }

    private fun calculateHandScore(hand: List<Card>): Int {
        var score = 0
        var aces = 0
        for (card in hand) {
            score += card.value()
            if (card.isAce) aces++
        }
        while (score > 21 && aces > 0) {
            score -= 10
            aces--
        }
        return score
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return
        feltRect.set(Ui.dp(16f), Ui.dp(70f), w.toFloat() - Ui.dp(16f), h.toFloat() - Ui.dp(105f))
        setupUI()
    }

    override fun update(dt: Float) {
        // Continuous loop not strictly needed unless animations, but keep active during turns
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        // Background
        c.drawRect(0f, 0f, w, h, bgPaint)

        // Casino Felt Table
        Ui.roundRect(c, feltRect, Ui.dp(20f), 0xFF1B4332.toInt())
        c.drawRoundRect(feltRect, Ui.dp(20f), Ui.dp(20f), feltBorderPaint)

        // Table Branding / Header info inside felt
        Ui.textCenter(c, "21 ROYALE BLACKJACK", w / 2f, feltRect.top + Ui.dp(22f), Ui.dp(15f), 0xFF52B788.toInt(), true)
        Ui.textCenter(c, "Dealer stands on all 17s • Blackjack pays 3:2", w / 2f, feltRect.top + Ui.dp(40f), Ui.dp(11f), 0xFF74C69D.toInt(), false)

        // Chips & Bet HUD
        Ui.textLeft(c, "Chips: $chips", feltRect.left + Ui.dp(16f), feltRect.top + Ui.dp(32f), Ui.dp(14f), 0xFFFFD700.toInt(), true)
        Ui.textLeft(c, "Bet: $currentBet", feltRect.right - Ui.dp(100f), feltRect.top + Ui.dp(32f), Ui.dp(14f), 0xFFFFD700.toInt(), true)

        // Dealer Hand Area
        Ui.textLeft(c, "DEALER", feltRect.left + Ui.dp(20f), feltRect.top + Ui.dp(75f), Ui.dp(12f), 0xFFB7E4C7.toInt(), true)
        val dScoreText = if (gameState == State.BETTING || gameState == State.PLAYER_TURN) {
            if (dealerHand.isNotEmpty()) "${dealerHand[0].value()} + ?" else "0"
        } else {
            "${calculateHandScore(dealerHand)}"
        }
        Ui.textLeft(c, "Score: $dScoreText", feltRect.left + Ui.dp(90f), feltRect.top + Ui.dp(75f), Ui.dp(12f), 0xFFB7E4C7.toInt(), false)

        drawHand(c, dealerHand, feltRect.left + Ui.dp(20f), feltRect.top + Ui.dp(90f), gameState == State.BETTING || gameState == State.PLAYER_TURN)

        // Player Hand Area
        val playerAreaY = feltRect.top + Ui.dp(215f)
        Ui.textLeft(c, "PLAYER", feltRect.left + Ui.dp(20f), playerAreaY, Ui.dp(12f), 0xFFB7E4C7.toInt(), true)
        val pScoreText = if (playerHand.isNotEmpty()) "${calculateHandScore(playerHand)}" else "0"
        Ui.textLeft(c, "Score: $pScoreText", feltRect.left + Ui.dp(90f), playerAreaY, Ui.dp(12f), 0xFFB7E4C7.toInt(), false)

        drawHand(c, playerHand, feltRect.left + Ui.dp(20f), playerAreaY + Ui.dp(15f), false)

        // Status message banner
        if (message.isNotEmpty()) {
            val bannerY = playerAreaY + Ui.dp(115f)
            Ui.textCenter(c, message, w / 2f, bannerY, Ui.dp(15f), if (lastResult.contains("WIN") || lastResult.contains("BLACKJACK") || lastResult.contains("BUST")) 0xFFFFD700.toInt() else 0xFFFFFFFF.toInt(), true)
        }

        // Draw buttons
        buttons.draw(c)
    }

    private fun drawHand(c: Canvas, hand: List<Card>, startX: Float, startY: Float, hideSecond: Boolean) {
        val cardW = Ui.dp(56f)
        val cardH = Ui.dp(80f)
        val spacing = Ui.dp(24f)

        for (i in hand.indices) {
            val cx = startX + i * (cardW + spacing)
            val cy = startY
            cardRect.set(cx, cy, cx + cardW, cy + cardH)

            if (hideSecond && i == 1) {
                // Draw card back
                Ui.roundRect(c, cardRect, Ui.dp(6f), 0xFF1A237E.toInt())
                c.drawRoundRect(cardRect, Ui.dp(6f), Ui.dp(6f), cardBackDetailPaint)
                // Pattern inside card back
                val inner = RectF(cardRect.left + Ui.dp(6f), cardRect.top + Ui.dp(6f), cardRect.right - Ui.dp(6f), cardRect.bottom - Ui.dp(6f))
                c.drawRect(inner, cardBackDetailPaint)
            } else {
                // Draw card face
                val card = hand[i]
                Ui.roundRect(c, cardRect, Ui.dp(6f), 0xFFFFFFFF.toInt())
                c.drawRoundRect(cardRect, Ui.dp(6f), Ui.dp(6f), cardStrokePaint)

                val isRed = card.suit == 0 || card.suit == 1 // Hearts, Diamonds
                val suitSymbol = when (card.suit) {
                    0 -> "♥"
                    1 -> "♦"
                    2 -> "♣"
                    else -> "♠"
                }
                val rankSymbol = when (card.rank) {
                    1 -> "A"
                    11 -> "J"
                    12 -> "Q"
                    13 -> "K"
                    else -> "${card.rank}"
                }

                val paint = if (isRed) textRedPaint else textBlackPaint
                paint.textSize = Ui.dp(14f)
                
                // Top-left rank & suit
                c.drawText(rankSymbol, cardRect.left + Ui.dp(6f), cardRect.top + Ui.dp(15f), paint)
                c.drawText(suitSymbol, cardRect.left + Ui.dp(6f), cardRect.top + Ui.dp(28f), paint)

                // Center symbol
                paint.textSize = Ui.dp(24f)
                val textW = paint.measureText(suitSymbol)
                c.drawText(suitSymbol, cardRect.left + (cardW - textW) / 2f, cardRect.top + cardH / 2f + Ui.dp(8f), paint)
            }
        }
    }
}
