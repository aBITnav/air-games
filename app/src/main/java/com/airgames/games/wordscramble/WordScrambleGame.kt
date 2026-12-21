// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.wordscramble

import android.content.Context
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

class WordScrambleGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "wordscramble",
            name = "Word Scramble",
            tagline = "Unscramble letters fast",
            color = 0xFFE76F51.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> WordScrambleGame(app, session) }

        private val WORD_LIST = arrayOf(
            Pair("PLANET", "Astronomy"),
            Pair("SOCKET", "Technology"),
            Pair("GUITAR", "Music"),
            Pair("BRIDGE", "Architecture"),
            Pair("FOREST", "Nature"),
            Pair("CASTLE", "History"),
            Pair("ORANGE", "Food"),
            Pair("CAMERA", "Photography"),
            Pair("PURPLE", "Colors"),
            Pair("WINTER", "Seasons"),
            Pair("DRAGON", "Mythology"),
            Pair("OCEANS", "Geography"),
            Pair("ROCKET", "Space"),
            Pair("CIPHER", "Security"),
            Pair("FALCON", "Animals"),
            Pair("GALAXY", "Astronomy"),
            Pair("HABITAT", "Nature"),
            Pair("JACKET", "Clothing"),
            Pair("MAGNET", "Physics"),
            Pair("NUGGET", "Food"),
            Pair("PENGUIN", "Animals"),
            Pair("QUARTZ", "Minerals"),
            Pair("RIBBON", "Crafts"),
            Pair("SUMMIT", "Geography"),
            Pair("TURTLE", "Animals"),
            Pair("VECTOR", "Math"),
            Pair("WALRUS", "Animals"),
            Pair("XYLOPH", "Music"),
            Pair("YELLOW", "Colors"),
            Pair("ZEBRAS", "Animals"),
            Pair("ANCHOR", "Nautical"),
            Pair("BASKET", "Sports"),
            Pair("CANDLE", "Home"),
            Pair("DAISY", "Plants"),
            Pair("EAGLE", "Animals"),
            Pair("FABRIC", "Materials"),
            Pair("GARDEN", "Home"),
            Pair("HAMMER", "Tools"),
            Pair("IGLOO", "Architecture"),
            Pair("JUNGLE", "Nature"),
            Pair("KETTLE", "Kitchen"),
            Pair("LANTERN", "Lighting"),
            Pair("MARBLE", "Minerals"),
            Pair("NEEDLE", "Tools"),
            Pair("OASIS", "Geography"),
            Pair("PALACE", "Architecture"),
            Pair("QUIVER", "Archery"),
            Pair("RADAR", "Technology"),
            Pair("SADDLE", "Equipment"),
            Pair("TEMPLE", "History"),
            Pair("UMBREL", "Accessories"),
            Pair("VALLEY", "Geography"),
            Pair("WAGON", "Vehicles"),
            Pair("YACHT", "Vehicles"),
            Pair("ZENITH", "Astronomy"),
            Pair("BADGER", "Animals"),
            Pair("CRATER", "Space"),
            Pair("DAZZLE", "Light"),
            Pair("ECLIPSE", "Astronomy"),
            Pair("FOSSIL", "History"),
            Pair("GLACIER", "Nature"),
            Pair("HARBOR", "Geography"),
            Pair("INSECT", "Animals"),
            Pair("JUGGLE", "Skills"),
            Pair("KODAK", "Brands"),
            Pair("LAGOON", "Geography"),
            Pair("MOSAIC", "Art"),
            Pair("NEBULA", "Space"),
            Pair("ORACLE", "Mythology"),
            Pair("PYRAMID", "History"),
            Pair("QUARRY", "Industry"),
            Pair("RABBIT", "Animals"),
            Pair("SAFARI", "Travel"),
            Pair("TUNDRA", "Nature"),
            Pair("URBAN", "City"),
            Pair("VELVET", "Fabric"),
            Pair("WHISPER", "Sound"),
            Pair("YOGURT", "Food")
        )
    }

    private var currentWord = "PLANET"
    private var currentHint = "Astronomy"
    private var scrambledLetters = CharArray(0)
    private var slotAnswers = CharArray(0)
    private var tileUsed = BooleanArray(0)

    // Single player state
    private var score = 0
    private var streak = 0
    private var bestScore = 0
    private var timeLeft = 60f
    private var gameOver = false

    // Multiplayer state
    private var round = 1
    private var winnerId = 0
    private val scores = HashMap<Int, Int>()

    private val backButton = Button("‹", Ui.CARD2) { app.back() }
    private val clearButton = Button("Clear", Ui.CARD2) { clearSlots() }
    private val skipButton = Button("Skip", Ui.CARD2) { skipWord() }
    private val restartButton = Button("Play Again", Ui.ACCENT) { requestRestart() }
    private val buttons = ButtonSet()

    private val tileRects = ArrayList<RectF>()
    private val slotRects = ArrayList<RectF>()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        buttons.add(backButton)
        buttons.add(clearButton)
        buttons.add(skipButton)
        buttons.add(restartButton)

        loadBestScore()
        if (session.isOnline && session.isHost) {
            pickNewWord()
            broadcastState()
        } else if (!session.isOnline) {
            pickNewWord()
        }
        startLoop()
    }

    private fun loadBestScore() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            bestScore = prefs.getInt("wordscramble_best", 0)
        } catch (e: Exception) {
            bestScore = 0
        }
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            try {
                val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
                prefs.edit().putInt("wordscramble_best", bestScore).apply()
            } catch (e: Exception) {
            }
        }
    }

    private fun pickNewWord() {
        val entry = WORD_LIST[Random.nextInt(WORD_LIST.size)]
        currentWord = entry.first
        currentHint = entry.second
        val chars = currentWord.toCharArray()
        chars.shuffle()
        if (String(chars) == currentWord && chars.size > 1) {
            val temp = chars[0]
            chars[0] = chars[1]
            chars[1] = temp
        }
        scrambledLetters = chars
        slotAnswers = CharArray(currentWord.length) { ' ' }
        tileUsed = BooleanArray(currentWord.length) { false }
    }

    private fun clearSlots() {
        if (gameOver) return
        for (i in slotAnswers.indices) slotAnswers[i] = ' '
        for (i in tileUsed.indices) tileUsed[i] = false
    }

    private fun skipWord() {
        if (gameOver) return
        if (!session.isOnline) {
            streak = 0
            pickNewWord()
        } else if (session.isHost) {
            pickNewWord()
            broadcastState()
        }
    }

    private fun requestRestart() {
        if (!session.isOnline) {
            score = 0
            streak = 0
            timeLeft = 60f
            gameOver = false
            pickNewWord()
        } else if (session.isHost) {
            round = 1
            scores.clear()
            winnerId = 0
            gameOver = false
            pickNewWord()
            broadcastState()
        } else {
            session.sendToHost("a|restart")
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val scrambledStr = String(scrambledLetters)
        val scoresCsv = session.players.joinToString(",") { p -> "${p.id}:${scores[p.id] ?: 0}" }
        session.broadcast("s|$scrambledStr|$currentHint|$round|$winnerId|$scoresCsv|$currentWord")
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        when (parts[0]) {
            "s" -> {
                if (parts.size >= 7) {
                    scrambledLetters = parts[1].toCharArray()
                    currentHint = parts[2]
                    round = parts[3].toIntOrNull() ?: 1
                    winnerId = parts[4].toIntOrNull() ?: 0
                    val scoresPart = parts[5]
                    scores.clear()
                    if (scoresPart.isNotEmpty()) {
                        for (entry in scoresPart.split(",")) {
                            val kv = entry.split(":")
                            if (kv.size == 2) {
                                scores[kv[0].toIntOrNull() ?: 0] = kv[1].toIntOrNull() ?: 0
                            }
                        }
                    }
                    currentWord = parts[6]
                    slotAnswers = CharArray(currentWord.length) { ' ' }
                    tileUsed = BooleanArray(scrambledLetters.size) { false }
                }
            }
            "a" -> {
                if (session.isHost && parts.size >= 3 && parts[1] == "solve") {
                    val ans = parts[2]
                    if (ans.uppercase() == currentWord && winnerId == 0) {
                        winnerId = from
                        val cur = scores[from] ?: 0
                        scores[from] = cur + 1
                        broadcastState()
                    }
                } else if (session.isHost && parts.size >= 2 && parts[1] == "restart") {
                    round++
                    winnerId = 0
                    pickNewWord()
                    broadcastState()
                }
            }
        }
        invalidate()
    }

    override fun update(dt: Float) {
        if (gameOver) return
        if (!session.isOnline) {
            timeLeft -= dt
            if (timeLeft <= 0f) {
                timeLeft = 0f
                gameOver = true
                saveBestScore()
                stopLoop()
            }
            invalidate()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backButton.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        
        val pad = Ui.dp(16f)
        val btnW = Ui.dp(80f)
        val btnH = Ui.dp(44f)
        
        clearButton.rect.set(width - pad - btnW * 2 - Ui.dp(10f), Ui.dp(12f), width - pad - btnW - Ui.dp(10f), Ui.dp(12f) + btnH)
        skipButton.rect.set(width - pad - btnW, Ui.dp(12f), width - pad, Ui.dp(12f) + btnH)
        restartButton.rect.set(width / 2 - Ui.dp(90f), height / 2 + Ui.dp(80f), width / 2 + Ui.dp(90f), height / 2 + Ui.dp(136f))
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        Ui.textCenter(c, INFO.name, width / 2f, Ui.dp(34f), Ui.dp(20f), Ui.TEXT, true)

        if (!session.isOnline) {
            Ui.textLeft(c, "Score: $score", Ui.dp(16f), Ui.dp(80f), Ui.dp(16f), Ui.ACCENT, true)
            Ui.textLeft(c, "Streak: $streak", width / 2f - Ui.dp(40f), Ui.dp(80f), Ui.dp(16f), Ui.GOOD, true)
            val timeStr = "${timeLeft.toInt()}s"
            val timeCol = if (timeLeft < 10f) 0xFFE76F51.toInt() else Ui.TEXT
            Ui.textLeft(c, timeStr, width - Ui.dp(70f), Ui.dp(80f), Ui.dp(16f), timeCol, true)
        } else {
            Ui.textCenter(c, "Round $round", width / 2f, Ui.dp(80f), Ui.dp(16f), Ui.MUTED, true)
            var scoreX = Ui.dp(16f)
            for (p in session.players) {
                val s = scores[p.id] ?: 0
                val txt = "${p.name}: $s"
                Ui.textLeft(c, txt, scoreX, Ui.dp(104f), Ui.dp(14f), if (p.id == winnerId) Ui.GOOD else Ui.TEXT, false)
                scoreX += Ui.dp(100f)
            }
        }

        val hintCard = RectF(Ui.dp(16f), Ui.dp(120f), width - Ui.dp(16f), Ui.dp(176f))
        Ui.roundRect(c, hintCard, Ui.dp(12f), Ui.CARD)
        Ui.textCenter(c, "Hint: $currentHint", hintCard.centerX(), hintCard.centerY(), Ui.dp(16f), Ui.ACCENT, true)

        slotRects.clear()
        val n = currentWord.length
        val totalSlotW = n * Ui.dp(44f) + (n - 1) * Ui.dp(8f)
        var startX = (width - totalSlotW) / 2f
        val slotY = Ui.dp(210f)
        val slotSize = Ui.dp(44f)

        for (i in 0 until n) {
            val r = RectF(startX + i * (slotSize + Ui.dp(8f)), slotY, startX + i * (slotSize + Ui.dp(8f)) + slotSize, slotY + slotSize)
            slotRects.add(r)
            val filled = slotAnswers[i] != ' '
            Ui.roundRect(c, r, Ui.dp(8f), if (filled) Ui.CARD2 else Ui.CARD)
            strokePaint.color = if (filled) Ui.ACCENT else Ui.MUTED
            strokePaint.strokeWidth = Ui.dp(2f)
            c.drawRoundRect(r, Ui.dp(8f), Ui.dp(8f), strokePaint)

            if (filled) {
                Ui.textCenter(c, slotAnswers[i].toString(), r.centerX(), r.centerY(), Ui.dp(22f), Ui.TEXT, true)
            }
        }

        tileRects.clear()
        val tCount = scrambledLetters.size
        if (tCount > 0) {
            val tileSz = Ui.dp(52f)
            val totalTileW = tCount * tileSz + (tCount - 1) * Ui.dp(10f)
            var tStartX = (width - totalTileW) / 2f
            val tileY = slotY + slotSize + Ui.dp(40f)

            for (i in 0 until tCount) {
                val tr = RectF(tStartX + i * (tileSz + Ui.dp(10f)), tileY, tStartX + i * (tileSz + Ui.dp(10f)) + tileSz, tileY + tileSz)
                tileRects.add(tr)
                val used = tileUsed[i]

                fillPaint.color = if (used) Ui.CARD else Ui.ACCENT
                c.drawRoundRect(tr, Ui.dp(10f), Ui.dp(10f), fillPaint)

                val charStr = scrambledLetters[i].toString()
                Ui.textCenter(c, charStr, tr.centerX(), tr.centerY(), Ui.dp(26f), if (used) Ui.MUTED else 0xFFFFFFFF.toInt(), true)
            }
        }

        if (gameOver || winnerId != 0) {
            val overlay = RectF(Ui.dp(32f), height / 2f - Ui.dp(90f), width - Ui.dp(32f), height / 2f + Ui.dp(90f))
            Ui.roundRect(c, overlay, Ui.dp(16f), Ui.CARD)
            strokePaint.color = Ui.ACCENT
            strokePaint.strokeWidth = Ui.dp(3f)
            c.drawRoundRect(overlay, Ui.dp(16f), Ui.dp(16f), strokePaint)

            if (gameOver) {
                Ui.textCenter(c, "Time's Up!", overlay.centerX(), overlay.centerY() - Ui.dp(35f), Ui.dp(24f), Ui.ACCENT, true)
                Ui.textCenter(c, "Final Score: $score (Best: $bestScore)", overlay.centerX(), overlay.centerY() + Ui.dp(5f), Ui.dp(16f), Ui.TEXT, false)
            } else if (winnerId != 0) {
                val winnerName = if (winnerId == session.localId) "You" else session.nameOf(winnerId)
                Ui.textCenter(c, "$winnerName Scored!", overlay.centerX(), overlay.centerY() - Ui.dp(35f), Ui.dp(24f), Ui.GOOD, true)
                Ui.textCenter(c, "Word was: $currentWord", overlay.centerX(), overlay.centerY() + Ui.dp(5f), Ui.dp(16f), Ui.TEXT, false)
            }

            restartButton.rect.set(overlay.centerX() - Ui.dp(90f), overlay.bottom - Ui.dp(60f), overlay.centerX() + Ui.dp(90f), overlay.bottom - Ui.dp(16f))
            restartButton.draw(c)
        }

        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (e.action != MotionEvent.ACTION_UP) return true

        if (gameOver || winnerId != 0) {
            if (restartButton.rect.contains(e.x, e.y)) {
                restartButton.onClick()
                invalidate()
                return true
            }
            return true
        }

        for (i in slotRects.indices) {
            if (slotRects[i].contains(e.x, e.y)) {
                if (slotAnswers[i] != ' ') {
                    val charToRemove = slotAnswers[i]
                    for (t in tileUsed.indices) {
                        if (tileUsed[t] && scrambledLetters[t] == charToRemove) {
                            tileUsed[t] = false
                            break
                        }
                    }
                    slotAnswers[i] = ' '
                    invalidate()
                }
                return true
            }
        }

        for (i in tileRects.indices) {
            if (tileRects[i].contains(e.x, e.y)) {
                if (!tileUsed[i]) {
                    for (s in slotAnswers.indices) {
                        if (slotAnswers[s] == ' ') {
                            slotAnswers[s] = scrambledLetters[i]
                            tileUsed[i] = true
                            checkCompletion()
                            break
                        }
                    }
                    invalidate()
                }
                return true
            }
        }

        return super.onTouch(e)
    }

    private fun checkCompletion() {
        for (s in slotAnswers) {
            if (s == ' ') return
        }

        val attempt = String(slotAnswers)
        if (attempt == currentWord) {
            if (!session.isOnline) {
                score += 10 + streak * 2
                streak++
                timeLeft = min(60f, timeLeft + 5f)
                pickNewWord()
            } else {
                session.sendToHost("a|solve|$attempt")
            }
        } else {
            if (!session.isOnline) {
                streak = 0
            }
        }
    }

    override fun onDestroy() {
        saveBestScore()
        super.onDestroy()
    }
}
