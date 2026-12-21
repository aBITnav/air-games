// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.wordle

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

class FiveGuessGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "wordle",
            name = "Five Guess",
            tagline = "Crack the 5-letter word",
            color = 0xFF2DC653.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> FiveGuessGame(app, session) }

        private val WORDS = arrayOf(
            "APPLE", "BEACH", "CHAIR", "DRIVE", "EAGLE", "FIRST", "GRACE", "HOUSE",
            "IMAGE", "JUICE", "KNIFE", "LEMON", "MOUSE", "NIGHT", "OCEAN", "PAPER",
            "QUEEN", "RIVER", "SMILE", "TRAIN", "UNION", "VOICE", "WATER", "YOUTH",
            "ZEBRA", "AUDIO", "BLACK", "CLOCK", "DANCE", "EARTH", "FLUTE", "GLASS",
            "HEART", "IDEAL", "JETTY", "KARMA", "LIGHT", "MUSIC", "NORTH",
            "PEACE", "QUIET", "RADIO", "SHARK", "TIGER", "UMBRA", "VALUE", "WHALE",
            "XENON", "YACHT", "ZONAL", "AGENT", "BREAD", "CHOPP", "DOZEN", "ELBOW",
            "FROST", "GHOST", "HONEY", "INDEX", "JUMBO", "KNEEL", "LUNCH", "MOTOR",
            "NOBLE", "PLANT", "QUARK", "RADAR", "SCALE", "TORCH", "ULTRA", "VAPOR",
            "WHEAT", "XRAYS", "YIELD", "ZONES", "AMBER", "BRICK", "CRANE", "DRAFT",
            "EVERY", "FLOCK", "GRIND", "HAVEN", "INPUT", "JUDGE", "KNOBBS", "LASER",
            "MAPLE", "NURSE", "OASIS", "PILOT", "QUILT", "ROBOT", "SHINE", "TRACK",
            "UNCLE", "VISOR", "WITCH", "YEAST", "ACORN", "BLADE", "CRYPT", "DIARY",
            "EPOCH", "FEMUR", "GUISE", "HINGE", "IVORY", "JOUST", "KAYAK", "LEMUR"
        ).map { it.uppercase() }.filter { it.length == 5 }.distinct().toTypedArray()
    }

    private var targetWord = "APPLE"
    private val guesses = ArrayList<String>()
    private var currentGuess = StringBuilder()
    private var maxRows = 6
    private var wordLen = 5
    private var gameState = 0 // 0: playing, 1: won, 2: lost
    private var message = "Guess the 5-letter word!"
    private var messageTimer = 0f
    private var shakeOffset = 0f
    private var shakeTimer = 0f

    private val keyboardRows = arrayOf(
        arrayOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
        arrayOf("A", "S", "D", "F", "G", "H", "J", "K", "L"),
        arrayOf("ENTER", "Z", "X", "C", "V", "B", "N", "M", "DEL")
    )

    private val backBtn = Button("‹", 0x33FFFFFF.toInt(), null) { app.back() }
    private val actionBtn = Button("Play Again", Ui.ACCENT, null) {
        if (session.isOnline && session.isHost) {
            resetGame()
            broadcastState()
        } else if (session.isOnline) {
            session.sendToHost("a|restart")
        } else {
            resetGame()
        }
    }
    private val buttons = ButtonSet()

    private val keyButtonMap = HashMap<String, Button>()

    private var winStreak = 0
    private val scores = HashMap<Int, Int>() // playerId -> tries or status (-1 loss, 0 playing, 1-6 won)
    private var myTries = 0

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectF = RectF()

    init {
        loadPrefs()
        initKeyButtons()
        resetGame()
        startLoop()
    }

    private fun loadPrefs() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            winStreak = prefs.getInt("wordle_streak", 0)
        } catch (e: Exception) {
            winStreak = 0
        }
    }

    private fun savePrefs() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("wordle_streak", winStreak).apply()
        } catch (e: Exception) {}
    }

    private fun initKeyButtons() {
        for (row in keyboardRows) {
            for (key in row) {
                val b = Button(key, Ui.CARD2, null) { onKeyPress(key) }
                keyButtonMap[key] = b
                buttons.add(b)
            }
        }
        buttons.add(backBtn)
        buttons.add(actionBtn)
    }

    private fun resetGame() {
        guesses.clear()
        currentGuess.setLength(0)
        gameState = 0
        message = "Guess the 5-letter word!"
        messageTimer = 0f
        myTries = 0

        if (session.isOnline) {
            if (session.isHost) {
                targetWord = WORDS[Random.nextInt(WORDS.size)]
                broadcastState()
            } else {
                targetWord = "APPLE"
            }
        } else {
            targetWord = WORDS[Random.nextInt(WORDS.size)]
        }

        scores.clear()
        for (p in session.players) {
            scores[p.id] = 0
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val sb = StringBuilder("s|")
        sb.append(targetWord).append("|")
        sb.append(if (gameState != 0) session.localId else -1).append("|")
        val csv = StringBuilder()
        for (p in session.players) {
            if (csv.isNotEmpty()) csv.append(",")
            csv.append(p.id).append(":").append(scores[p.id] ?: 0)
        }
        sb.append(csv).append("|").append(gameState)
        session.broadcast(sb.toString())
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        when (parts[0]) {
            "s" -> {
                if (parts.size >= 5) {
                    targetWord = parts[1]
                    val winner = parts[2].toIntOrNull() ?: -1
                    val csv = parts[3]
                    for (entry in csv.split(",")) {
                        val kv = entry.split(":")
                        if (kv.size == 2) {
                            val pid = kv[0].toIntOrNull() ?: continue
                            val st = kv[1].toIntOrNull() ?: continue
                            scores[pid] = st
                        }
                    }
                    val st = parts[4].toIntOrNull() ?: 0
                    if (st != 0 && gameState == 0) {
                        gameState = st
                        if (winner == session.localId) message = "You Won!"
                        else if (winner != -1) message = "${session.nameOf(winner)} Won!"
                    }
                }
            }
            "a" -> {
                if (session.isHost) {
                    if (parts.size >= 3 && parts[1] == "solved") {
                        val tries = parts[2].toIntOrNull() ?: 6
                        scores[from] = tries
                        if (gameState == 0) {
                            gameState = 1
                            message = "${session.nameOf(from)} Won!"
                            broadcastState()
                        }
                    } else if (parts.size >= 2 && parts[1] == "restart") {
                        resetGame()
                        broadcastState()
                    }
                }
            }
        }
    }

    private fun onKeyPress(key: String) {
        if (gameState != 0) return
        if (key == "DEL") {
            if (currentGuess.length > 0) {
                currentGuess.setLength(currentGuess.length - 1)
            }
        } else if (key == "ENTER") {
            if (currentGuess.length < wordLen) {
                triggerShake("Not enough letters")
                return
            }
            val guessStr = currentGuess.toString()
            guesses.add(guessStr)
            myTries = guesses.size
            currentGuess.setLength(0)

            if (guessStr == targetWord) {
                gameState = 1
                winStreak++
                savePrefs()
                message = "Genius! You Won!"
                if (session.isOnline) {
                    if (session.isHost) {
                        scores[session.localId] = myTries
                        broadcastState()
                    } else {
                        session.sendToHost("a|solved|$myTries")
                    }
                }
            } else if (guesses.size >= maxRows) {
                gameState = 2
                winStreak = 0
                savePrefs()
                message = "Game Over! Word was $targetWord"
                if (session.isOnline && session.isHost) {
                    scores[session.localId] = -1
                    broadcastState()
                }
            } else {
                message = ""
            }
        } else {
            if (currentGuess.length < wordLen) {
                currentGuess.append(key)
            }
        }
    }

    private fun triggerShake(msg: String) {
        message = msg
        messageTimer = 1.5f
        shakeTimer = 0.4f
    }

    override fun update(dt: Float) {
        if (shakeTimer > 0f) {
            shakeTimer -= dt
            shakeOffset = if (shakeTimer > 0f) (kotlin.math.sin(shakeTimer * 50f) * 10f) else 0f
        }
        if (messageTimer > 0f) {
            messageTimer -= dt
            if (messageTimer <= 0f && gameState == 0) {
                message = ""
            }
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))

        val kbTop = h - Ui.dp(190f)
        val keyW = (w - Ui.dp(24f) - Ui.dp(36f)) / 10f
        val keyH = Ui.dp(46f)

        var rIdx = 0
        for (row in keyboardRows) {
            val rowW = row.size * keyW + (row.size - 1) * Ui.dp(4f)
            var startX = (w - rowW) / 2f
            for (key in row) {
                val b = keyButtonMap[key]
                if (b != null) {
                    val actualKw = if (key == "ENTER" || key == "DEL") keyW * 1.5f else keyW
                    b.rect.set(startX, kbTop + rIdx * (keyH + Ui.dp(6f)), startX + actualKw, kbTop + rIdx * (keyH + Ui.dp(6f)) + keyH)
                    startX += actualKw + Ui.dp(4f)
                } else {
                    startX += keyW + Ui.dp(4f)
                }
            }
            rIdx++
        }

        actionBtn.rect.set(w / 2f - Ui.dp(70f), kbTop - Ui.dp(56f), w / 2f + Ui.dp(70f), kbTop - Ui.dp(12f))
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        backBtn.draw(c)
        Ui.textCenter(c, "FIVE GUESS", width / 2f, Ui.dp(33f), Ui.dp(18f), Ui.TEXT, true)
        if (winStreak > 0) {
            Ui.textCenter(c, "Streak: $winStreak", width - Ui.dp(50f), Ui.dp(33f), Ui.dp(14f), Ui.ACCENT, true)
        }

        val gridTop = Ui.dp(65f)
        val gridBottom = height - Ui.dp(200f) - Ui.dp(60f)
        val totalH = gridBottom - gridTop
        val cellSize = min((width - Ui.dp(40f)) / 5f, totalH / 6f)
        val gridW = cellSize * 5f
        val gridH = cellSize * 6f
        val startX = (width - gridW) / 2f + shakeOffset
        val startY = gridTop + (totalH - gridH) / 2f

        val exactLetters = HashSet<Char>()
        val presentLetters = HashSet<Char>()
        val absentLetters = HashSet<Char>()

        for (guess in guesses) {
            for (i in 0 until min(guess.length, targetWord.length)) {
                val ch = guess[i]
                if (ch == targetWord[i]) {
                    exactLetters.add(ch)
                } else if (targetWord.contains(ch)) {
                    presentLetters.add(ch)
                } else {
                    absentLetters.add(ch)
                }
            }
        }

        for (r in 0 until maxRows) {
            for (col in 0 until wordLen) {
                val cx = startX + col * (cellSize + Ui.dp(6f))
                val cy = startY + r * (cellSize + Ui.dp(6f))
                rectF.set(cx, cy, cx + cellSize, cy + cellSize)

                var fillCol = Ui.CARD
                var textCol = Ui.TEXT
                var letter = ""

                if (r < guesses.size) {
                    val g = guesses[r]
                    if (col < g.length) {
                        letter = g[col].toString()
                        val ch = g[col]
                        if (ch == targetWord[col]) {
                            fillCol = 0xFF6AAA64.toInt()
                            textCol = 0xFFFFFFFF.toInt()
                        } else if (targetWord.contains(ch)) {
                            fillCol = 0xFFC9B458.toInt()
                            textCol = 0xFFFFFFFF.toInt()
                        } else {
                            fillCol = 0xFF787C7E.toInt()
                            textCol = 0xFFFFFFFF.toInt()
                        }
                    }
                } else if (r == guesses.size) {
                    if (col < currentGuess.length) {
                        letter = currentGuess[col].toString()
                        fillCol = Ui.CARD2
                    }
                }

                Ui.roundRect(c, rectF, Ui.dp(6f), fillCol)
                if (letter.isNotEmpty()) {
                    Ui.textCenter(c, letter, cx + cellSize / 2f, cy + cellSize / 2f + Ui.dp(2f), cellSize * 0.45f, textCol, true)
                }
            }
        }

        if (message.isNotEmpty()) {
            Ui.textCenter(c, message, width / 2f, startY + gridH + Ui.dp(16f), Ui.dp(15f), if (gameState == 1) Ui.ACCENT else Ui.TEXT, true)
        }

        for ((key, btn) in keyButtonMap) {
            if (key.length == 1) {
                val ch = key[0]
                btn.color = if (exactLetters.contains(ch)) 0xFF6AAA64.toInt()
                else if (presentLetters.contains(ch)) 0xFFC9B458.toInt()
                else if (absentLetters.contains(ch)) 0xFF787C7E.toInt()
                else Ui.CARD2
            }
            btn.draw(c)
        }

        if (gameState != 0) {
            actionBtn.draw(c)
        }

        if (session.isOnline && session.players.size > 1) {
            var hudX = Ui.dp(12f)
            val hudY = Ui.dp(55f)
            for (p in session.players) {
                val st = scores[p.id] ?: 0
                val stStr = when {
                    st > 0 -> "${st}tr"
                    st == -1 -> "X"
                    else -> "..."
                }
                paint.color = Ui.MUTED
                paint.textSize = Ui.dp(11f)
                c.drawText("${p.name}: $stStr", hudX, hudY, paint)
                hudX += Ui.dp(80f)
            }
        }
    }
}
