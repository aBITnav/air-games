// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.hangman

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

class HangmanGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "hangman",
            name = "Hangman",
            tagline = "Guess the hidden word",
            color = 0xFF8E44AD.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> HangmanGame(app, session) }

        private data class WordItem(val word: String, val category: String)

        private val WORD_BANK = listOf(
            // Travel
            WordItem("PARIS", "Travel"),
            WordItem("TOKYO", "Travel"),
            WordItem("LONDON", "Travel"),
            WordItem("SYDNEY", "Travel"),
            WordItem("VENICE", "Travel"),
            WordItem("HAWAII", "Travel"),
            WordItem("ALASKA", "Travel"),
            WordItem("BERLIN", "Travel"),
            WordItem("ICELAND", "Travel"),
            WordItem("SAFARI", "Travel"),
            // Aviation
            WordItem("BOEING", "Aviation"),
            WordItem("AIRBUS", "Aviation"),
            WordItem("COCKPIT", "Aviation"),
            WordItem("TURBINE", "Aviation"),
            WordItem("RUNWAY", "Aviation"),
            WordItem("AVIONICS", "Aviation"),
            WordItem("RADAR", "Aviation"),
            WordItem("ALTITUDE", "Aviation"),
            WordItem("GLIDER", "Aviation"),
            WordItem("JETSTREAM", "Aviation"),
            // Food
            WordItem("BURGER", "Food"),
            WordItem("PIZZA", "Food"),
            WordItem("SUSHI", "Food"),
            WordItem("PASTA", "Food"),
            WordItem("TACO", "Food"),
            WordItem("CHOCOLATE", "Food"),
            WordItem("PANCAKE", "Food"),
            WordItem("ESPRESSO", "Food"),
            WordItem("CROISSANT", "Food"),
            WordItem("VANILLA", "Food"),
            // Animals
            WordItem("ELEPHANT", "Animals"),
            WordItem("GIRAFFE", "Animals"),
            WordItem("PENGUIN", "Animals"),
            WordItem("DOLPHIN", "Animals"),
            WordItem("KANGAROO", "Animals"),
            WordItem("CHEETAH", "Animals"),
            WordItem("OCTOPUS", "Animals"),
            WordItem("FLAMINGO", "Animals"),
            WordItem("PANTHER", "Animals"),
            WordItem("KOALA", "Animals"),
            // Space
            WordItem("GALAXY", "Space"),
            WordItem("NEBULA", "Space"),
            WordItem("ECLIPSE", "Space"),
            WordItem("JUPITER", "Space"),
            WordItem("METEOR", "Space"),
            WordItem("ASTEROID", "Space"),
            WordItem("SATURN", "Space"),
            WordItem("SUPERNOVA", "Space"),
            WordItem("COSMOS", "Space"),
            WordItem("ORBIT", "Space"),
            // Tech
            WordItem("ROBOT", "Tech"),
            WordItem("LASER", "Tech"),
            WordItem("CYBER", "Tech"),
            WordItem("PIXEL", "Tech"),
            WordItem("CIRCUIT", "Tech"),
            WordItem("SATELLITE", "Tech"),
            WordItem("ALGORITHM", "Tech"),
            WordItem("FIREWALL", "Tech"),
            WordItem("QUANTUM", "Tech"),
            WordItem("ANDROID", "Tech")
        )
    }

    private var secretWord = "AIRBUS"
    private var category = "Aviation"
    private val guessedLetters = mutableSetOf<Char>()
    private var wrongCount = 0
    private val maxWrong = 6

    // Multiplayer / turn management
    private var currentTurnPlayerId = 0
    private var gameStatus = 0 // 0: playing, 1: won, 2: lost

    private val buttons = ButtonSet()
    private val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    // Paints
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val panelPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val panelStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }
    private val gallowsPaint = Paint().apply {
        color = 0xFF4E5D6C.toInt()
        strokeWidth = Ui.dp(6f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    val manPaint = Paint().apply {
        color = 0xFFFF5252.toInt()
        strokeWidth = Ui.dp(5f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    val manFill = Paint().apply {
        color = 0xFFFF5252.toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    init {
        pickRandomWord()
        setupUI()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        setupUI()
    }

    private fun pickRandomWord() {
        val item = WORD_BANK.random()
        secretWord = item.word
        category = item.category
        guessedLetters.clear()
        wrongCount = 0
        gameStatus = 0
        currentTurnPlayerId = session.localId
    }

    private fun setupUI() {
        buttons.clear()

        // Back button top-left
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })

        // Restart / New Word Button top-right (if single player or host)
        if (!session.isOnline || session.isHost) {
            buttons.add(Button("New Word", Ui.ACCENT, null) {
                pickRandomWord()
                setupUI()
                broadcastState()
            }.apply {
                rect.set(width - Ui.dp(110f), Ui.dp(12f), width - Ui.dp(12f), Ui.dp(54f))
            })
        }

        // A-Z Keyboard Grid at bottom
        val kbTop = height - Ui.dp(210f)
        val cols = 7
        val margin = Ui.dp(6f)
        val availableW = width - Ui.dp(24f) - margin * (cols - 1)
        val keyW = availableW / cols
        val keyH = Ui.dp(40f)

        for (i in alphabet.indices) {
            val ch = alphabet[i]
            val r = i / cols
            val c = i % cols
            val left = Ui.dp(12f) + c * (keyW + margin)
            val top = kbTop + r * (keyH + margin)

            val isGuessed = guessedLetters.contains(ch)
            val isCorrect = isGuessed && secretWord.contains(ch)

            val btnColor = when {
                isCorrect -> 0xFF2ECC71.toInt()
                isGuessed -> 0xFF34495E.toInt()
                else -> Ui.CARD2
            }

            buttons.add(Button(ch.toString(), btnColor, null) {
                onLetterChosen(ch)
            }.apply {
                rect.set(left, top, left + keyW, top + keyH)
            })
        }
    }

    private fun onLetterChosen(ch: Char) {
        if (gameStatus != 0) return
        if (guessedLetters.contains(ch)) return

        if (session.isOnline && !session.isHost) {
            // Send guess to host
            session.sendToHost("guess|$ch")
            return
        }

        guessedLetters.add(ch)

        if (secretWord.contains(ch)) {
            if (secretWord.all { guessedLetters.contains(it) }) {
                gameStatus = 1
            }
        } else {
            wrongCount++
            if (wrongCount >= maxWrong) {
                gameStatus = 2
            }
        }

        setupUI()
        broadcastState()
    }

    private fun broadcastState() {
        if (!session.isOnline) return
        val guessedStr = guessedLetters.joinToString("")
        val msg = "g|$secretWord|$category|$wrongCount|$guessedStr|$gameStatus"
        session.broadcast(msg)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        when (parts[0]) {
            "g" -> {
                if (parts.size >= 6) {
                    secretWord = parts[1]
                    category = parts[2]
                    wrongCount = parts[3].toIntOrNull() ?: 0
                    val guessedStr = parts[4]
                    guessedLetters.clear()
                    for (ch in guessedStr) {
                        guessedLetters.add(ch)
                    }
                    gameStatus = parts[5].toIntOrNull() ?: 0
                    setupUI()
                    invalidate()
                }
            }
            "guess" -> {
                if (parts.size >= 2 && session.isHost) {
                    val ch = parts[1][0]
                    if (!guessedLetters.contains(ch)) {
                        guessedLetters.add(ch)
                        if (!secretWord.contains(ch)) {
                            wrongCount++
                            if (wrongCount >= maxWrong) gameStatus = 2
                        } else {
                            if (secretWord.all { guessedLetters.contains(it) }) gameStatus = 1
                        }
                        setupUI()
                        broadcastState()
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) {
            invalidate()
            return true
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        // Title & Category Hint
        Ui.textCenter(c, "HANGMAN", width / 2f, Ui.dp(36f), Ui.dp(20f), 0xFFE0E0E0.toInt(), true)
        Ui.textCenter(c, "Category: $category", width / 2f, Ui.dp(64f), Ui.dp(14f), Ui.ACCENT, false)

        // Gallows & Stickman Area
        val gallowsLeft = width / 2f - Ui.dp(90f)
        val gallowsTop = Ui.dp(85f)
        val gallowsW = Ui.dp(180f)
        val gallowsH = Ui.dp(170f)

        val beamLeft = gallowsLeft + Ui.dp(20f)
        val baseTop = gallowsTop + gallowsH
        
        // Base line
        c.drawLine(beamLeft - Ui.dp(30f), baseTop, beamLeft + Ui.dp(90f), baseTop, gallowsPaint)
        // Vertical post
        c.drawLine(beamLeft, baseTop, beamLeft, gallowsTop, gallowsPaint)
        // Top beam
        c.drawLine(beamLeft, gallowsTop, beamLeft + Ui.dp(90f), gallowsTop, gallowsPaint)
        // Rope
        c.drawLine(beamLeft + Ui.dp(90f), gallowsTop, beamLeft + Ui.dp(90f), gallowsTop + Ui.dp(30f), gallowsPaint)

        val headX = beamLeft + Ui.dp(90f)
        val headY = gallowsTop + Ui.dp(45f)
        val headR = Ui.dp(15f)

        if (wrongCount >= 1) {
            c.drawCircle(headX, headY, headR, manPaint)
        }
        if (wrongCount >= 2) {
            c.drawLine(headX, headY + headR, headX, headY + headR + Ui.dp(50f), manPaint)
        }
        if (wrongCount >= 3) {
            c.drawLine(headX, headY + headR + Ui.dp(15f), headX - Ui.dp(25f), headY + headR + Ui.dp(35f), manPaint)
        }
        if (wrongCount >= 4) {
            c.drawLine(headX, headY + headR + Ui.dp(15f), headX + Ui.dp(25f), headY + headR + Ui.dp(35f), manPaint)
        }
        if (wrongCount >= 5) {
            c.drawLine(headX, headY + headR + Ui.dp(50f), headX - Ui.dp(25f), headY + headR + Ui.dp(90f), manPaint)
        }
        if (wrongCount >= 6) {
            c.drawLine(headX, headY + headR + Ui.dp(50f), headX + Ui.dp(25f), headY + headR + Ui.dp(90f), manPaint)
        }

        // Word blanks display
        val blanksY = gallowsTop + gallowsH + Ui.dp(35f)
        val charSpacing = Ui.dp(36f)
        val totalWordW = secretWord.length * charSpacing
        var startX = width / 2f - totalWordW / 2f + charSpacing / 2f

        for (i in secretWord.indices) {
            val ch = secretWord[i]
            val revealed = guessedLetters.contains(ch) || gameStatus == 2

            c.drawLine(startX - Ui.dp(14f), blanksY + Ui.dp(10f), startX + Ui.dp(14f), blanksY + Ui.dp(10f), gallowsPaint)

            if (revealed) {
                val textColor = if (guessedLetters.contains(ch)) 0xFF2ECC71.toInt() else 0xFFFF5252.toInt()
                Ui.textCenter(c, ch.toString(), startX, blanksY - Ui.dp(4f), Ui.dp(24f), textColor, true)
            }

            startX += charSpacing
        }

        // Game Over / Win Banner Overlay if finished
        if (gameStatus != 0) {
            val bannerRect = RectF(width / 2f - Ui.dp(160f), blanksY + Ui.dp(30f), width / 2f + Ui.dp(160f), blanksY + Ui.dp(100f))
            Ui.roundRect(c, bannerRect, Ui.dp(12f), Ui.CARD)
            c.drawRect(bannerRect, panelStroke)

            val msg = if (gameStatus == 1) "YOU WIN! 🎉" else "GAME OVER 💀"
            val msgColor = if (gameStatus == 1) 0xFF2ECC71.toInt() else 0xFFFF5252.toInt()
            Ui.textCenter(c, msg, width / 2f, blanksY + Ui.dp(55f), Ui.dp(18f), msgColor, true)
            Ui.textCenter(c, "Tap 'New Word' to play again", width / 2f, blanksY + Ui.dp(80f), Ui.dp(12f), Ui.MUTED, false)
        }

        buttons.draw(c)
    }
}
