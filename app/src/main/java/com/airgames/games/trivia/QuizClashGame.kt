// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.trivia

import android.graphics.Canvas
import android.graphics.Paint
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

class QuizClashGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "trivia",
            name = "Quiz Clash",
            tagline = "Offline trivia party race",
            color = 0xFF5E60CE.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Party"
        ) { app, session -> QuizClashGame(app, session) }
    }

    data class Q(val cat: String, val q: String, val opts: Array<String>, val ans: Int)

    private val questions = listOf(
        // Geography
        Q("Geography", "Which country has the most natural lakes?", arrayOf("Canada", "Russia", "USA", "Brazil"), 0),
        Q("Geography", "What is the capital of Australia?", arrayOf("Sydney", "Melbourne", "Canberra", "Perth"), 2),
        Q("Geography", "Which desert is the largest hot desert in the world?", arrayOf("Gobi", "Kalahari", "Sahara", "Arabian"), 2),
        Q("Geography", "Mount Everest is located in which mountain range?", arrayOf("Andes", "Alps", "Himalayas", "Rockies"), 2),
        Q("Geography", "Which river flows through Paris?", arrayOf("Thames", "Seine", "Danube", "Rhine"), 1),
        Q("Geography", "What is the smallest country in the world by area?", arrayOf("Monaco", "Liechtenstein", "Vatican City", "San Marino"), 2),
        Q("Geography", "Which African country has the highest population?", arrayOf("Egypt", "South Africa", "Nigeria", "Ethiopia"), 2),
        Q("Geography", "In which US state is Yellowstone National Park mostly located?", arrayOf("Montana", "Wyoming", "Idaho", "Colorado"), 1),

        // Space
        Q("Space", "Which planet in our solar system is the hottest?", arrayOf("Mercury", "Venus", "Mars", "Jupiter"), 1),
        Q("Space", "What is the name of our galaxy?", arrayOf("Andromeda", "Sombrero", "Milky Way", "Triangulum"), 2),
        Q("Space", "Who was the first human to journey into outer space?", arrayOf("Neil Armstrong", "Yuri Gagarin", "Buzz Aldrin", "John Glenn"), 1),
        Q("Space", "Which moon is the largest in our solar system?", arrayOf("Titan", "Europa", "Ganymede", "Io"), 2),
        Q("Space", "What force keeps planets in orbit around the Sun?", arrayOf("Magnetism", "Gravity", "Centrifugal force", "Dark energy"), 1),
        Q("Space", "Approximately how long does light take to travel from the Sun to Earth?", arrayOf("8 seconds", "8 minutes", "8 hours", "1 day"), 1),

        // Science
        Q("Science", "What is the chemical symbol for gold?", arrayOf("Ag", "Fe", "Au", "Pb"), 2),
        Q("Science", "At what temperature are Celsius and Fahrenheit equal?", arrayOf("0", "-40", "32", "100"), 1),
        Q("Science", "Which gas makes up the majority of Earth's atmosphere?", arrayOf("Oxygen", "Carbon Dioxide", "Nitrogen", "Hydrogen"), 2),
        Q("Science", "What is the powerhouse of the cell?", arrayOf("Nucleus", "Ribosome", "Mitochondria", "Golgi body"), 2),
        Q("Science", "What is the hardest natural substance on Earth?", arrayOf("Gold", "Iron", "Diamond", "Quartz"), 2),
        Q("Science", "Which vitamin is primarily produced when skin is exposed to sunlight?", arrayOf("Vitamin A", "Vitamin B12", "Vitamin C", "Vitamin D"), 3),

        // Aviation
        Q("Aviation", "Who made the first controlled, sustained powered flight in 1903?", arrayOf("Amelia Earhart", "Wright Brothers", "Charles Lindbergh", "Santos-Dumont"), 1),
        Q("Aviation", "What does 'FAA' stand for in US aviation?", arrayOf("Federal Aviation Administration", "Flight Aeronautics Agency", "Fast Air Association", "Federal Aero Authority"), 0),
        Q("Aviation", "What is the busiest airport in the world by passenger traffic?", arrayOf("London Heathrow", "Atlanta Hartsfield-Jackson", "Dubai International", "Tokyo Haneda"), 1),
        Q("Aviation", "Which aircraft was the world's first supersonic passenger jet?", arrayOf("Concorde", "Boeing 747", "Airbus A380", "Tu-144"), 0),
        Q("Aviation", "What instrument measures an aircraft's height above the ground or sea level?", arrayOf("Airspeed indicator", "Altimeter", "Attitude indicator", "Compass"), 1),

        // Pop Culture
        Q("Pop Culture", "Which wizarding school did Harry Potter attend?", arrayOf("Beauxbatons", "Durmstrang", "Hogwarts", "Ilvermorny"), 2),
        Q("Pop Culture", "In which fictional city are Batman's adventures set?", arrayOf("Metropolis", "Gotham", "Central City", "Star City"), 1),
        Q("Pop Culture", "Who painted the Mona Lisa?", arrayOf("Van Gogh", "Picasso", "Leonardo da Vinci", "Rembrandt"), 2),
        Q("Pop Culture", "What is the best-selling video game of all time?", arrayOf("Grand Theft Auto V", "Tetris", "Minecraft", "Super Mario Bros"), 2),
        Q("Pop Culture", "Which band released the hit album 'Abbey Road'?", arrayOf("The Rolling Stones", "The Beatles", "Led Zeppelin", "Pink Floyd"), 1),
        Q("Pop Culture", "What is the name of the kingdom where Disney's Frozen is set?", arrayOf("Arendelle", "Corona", "Agrabah", "Atlantica"), 0),

        // Sports
        Q("Sports", "How many players are on the field for one team in a standard soccer match?", arrayOf("9", "10", "11", "12"), 2),
        Q("Sports", "In which sport do competitors sweep the ice?", arrayOf("Curling", "Bobsled", "Luge", "Speed Skating"), 0),
        Q("Sports", "How many rings are on the Olympic flag?", arrayOf("4", "5", "6", "7"), 1),
        Q("Sports", "Which country won the FIFA World Cup in 2022?", arrayOf("France", "Brazil", "Argentina", "Germany"), 2),
        Q("Sports", "In basketball, how many points is a shot made from beyond the arc worth?", arrayOf("1", "2", "3", "4"), 2),
        Q("Sports", "What is the championship game of the US NFL called?", arrayOf("World Series", "Stanley Cup", "Super Bowl", "NBA Finals"), 2),

        // History
        Q("History", "In which year did World War II end?", arrayOf("1943", "1945", "1950", "1939"), 1),
        Q("History", "Who was the first President of the United States?", arrayOf("Thomas Jefferson", "Benjamin Franklin", "George Washington", "Abraham Lincoln"), 2),
        Q("History", "The ancient city of Rome was built on how many hills?", arrayOf("5", "7", "10", "12"), 1),
        Q("History", "Who discovered penicillin in 1928?", arrayOf("Louis Pasteur", "Alexander Fleming", "Marie Curie", "Albert Einstein"), 1),
        Q("History", "In which year did the Titanic sink on her maiden voyage?", arrayOf("1910", "1912", "1915", "1918"), 1),
        Q("History", "The Berlin Wall fell in which year?", arrayOf("1987", "1989", "1991", "1993"), 1)
    )

    private var activeQuestions = mutableListOf<Q>()
    private var qIdx = 0
    private var round = 1
    private var revealed = false
    private var winner = -1
    private var status = "playing" // playing, gameover

    private val totalRounds = 10
    private var questionTimer = 12.0f
    private val maxQuestionTime = 12.0f

    // Scores for players: Map of playerId -> score
    private val scores = mutableMapOf<Int, Int>()
    // Chosen answer by local player for current question (-1 if none)
    private var localSelectedAns = -1
    // Map of playerId -> selected answer index (-1 if none)
    private val roundAnswers = mutableMapOf<Int, Int>()

    // Best score tracking
    private val prefs by lazy { app.context.getSharedPreferences("airgames_scores", 0) }
    private var bestScore = 0

    private val buttons = ButtonSet()
    private val cardRect = RectF()
    private val optRects = Array(4) { RectF() }

    // Preallocated paints
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val cardStroke = Paint().apply { color = Ui.CARD2; strokeWidth = Ui.dp(2f); style = Paint.Style.STROKE }
    private val textPaint = Paint().apply { color = Ui.TEXT; isAntiAlias = true }
    private val mutedPaint = Paint().apply { color = Ui.MUTED; isAntiAlias = true }
    private val timerPaint = Paint().apply { color = Ui.ACCENT; style = Paint.Style.FILL; isAntiAlias = true }
    private val optNormalPaint = Paint().apply { color = Ui.CARD2; style = Paint.Style.FILL; isAntiAlias = true }
    private val optCorrectPaint = Paint().apply { color = 0xFF4CAF50.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val optWrongPaint = Paint().apply { color = 0xFFE53935.toInt(); style = Paint.Style.FILL; isAntiAlias = true }

    init {
        bestScore = prefs.getInt("trivia_best", 0)
        resetMatch()
        startLoop()
    }

    private fun resetMatch() {
        activeQuestions = questions.shuffled(Random(System.currentTimeMillis())).take(totalRounds).toMutableList()
        qIdx = 0
        round = 1
        revealed = false
        winner = -1
        status = "playing"
        questionTimer = maxQuestionTime
        scores.clear()
        for (p in session.players) {
            scores[p.id] = 0
        }
        localSelectedAns = -1
        roundAnswers.clear()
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

        if (status == "gameover") {
            buttons.add(Button("Play Again", Ui.ACCENT, null) {
                if (session.isOnline) {
                    if (session.isHost) {
                        session.broadcast("a|restart")
                        resetMatch()
                        broadcastState()
                    } else {
                        session.sendToHost("a|restart")
                    }
                } else {
                    resetMatch()
                }
            }.apply {
                val bw = Ui.dp(200f)
                val bh = Ui.dp(50f)
                rect.set((width - bw) / 2f, height * 0.75f - bh / 2f, (width + bw) / 2f, height * 0.75f + bh / 2f)
            })
        }
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return
        setupUI()
    }

    override fun update(dt: Float) {
        if (status != "playing") return

        if (session.isOnline) {
            if (session.isHost) {
                questionTimer -= dt
                if (questionTimer <= 0f && !revealed) {
                    revealAndAdvance()
                }
            }
        } else {
            // Single player
            questionTimer -= dt
            if (questionTimer <= 0f && !revealed) {
                if (localSelectedAns == -1) {
                    localSelectedAns = -2
                }
                revealed = true
                questionTimer = 2.5f
            } else if (revealed) {
                questionTimer -= dt
                if (questionTimer <= 0f) {
                    nextQuestion()
                }
            }
        }
    }

    private fun revealAndAdvance() {
        revealed = true
        val currentQ = activeQuestions.getOrNull(qIdx)
        if (currentQ != null) {
            for ((pid, ans) in roundAnswers) {
                if (ans == currentQ.ans) {
                    scores[pid] = (scores[pid] ?: 0) + 100
                }
            }
            if (!session.isOnline && localSelectedAns == currentQ.ans) {
                scores[session.localId] = (scores[session.localId] ?: 0) + 100
            }
        }

        if (session.isHost) {
            broadcastState()
            post(2500) {
                if (!destroyed && status == "playing") {
                    nextQuestionHost()
                }
            }
        }
    }

    private fun nextQuestionHost() {
        qIdx++
        round++
        revealed = false
        localSelectedAns = -1
        roundAnswers.clear()
        if (round > totalRounds || qIdx >= activeQuestions.size) {
            status = "gameover"
            val myScore = scores[session.localId] ?: 0
            if (myScore > bestScore) {
                bestScore = myScore
                prefs.edit().putInt("trivia_best", bestScore).apply()
            }
            winner = scores.maxByOrNull { it.value }?.key ?: session.localId
            setupUI()
        } else {
            questionTimer = maxQuestionTime
        }
        broadcastState()
    }

    private fun nextQuestion() {
        qIdx++
        round++
        revealed = false
        localSelectedAns = -1
        roundAnswers.clear()
        if (round > totalRounds || qIdx >= activeQuestions.size) {
            status = "gameover"
            val myScore = scores[session.localId] ?: 0
            if (myScore > bestScore) {
                bestScore = myScore
                prefs.edit().putInt("trivia_best", bestScore).apply()
            }
            winner = scores.maxByOrNull { it.value }?.key ?: session.localId
            setupUI()
        } else {
            questionTimer = maxQuestionTime
        }
    }

    private fun broadcastState() {
        if (!session.isHost) return
        val scoresCsv = session.players.joinToString(",") { "${it.id}:${scores[it.id] ?: 0}" }
        val msg = "s|$qIdx|$round|$revealed|$winner|$scoresCsv|$status"
        session.broadcast(msg)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return

        if (parts[0] == "s" && !session.isHost && parts.size >= 7) {
            qIdx = parts[1].toIntOrNull() ?: qIdx
            round = parts[2].toIntOrNull() ?: round
            revealed = parts[3].toBoolean()
            winner = parts[4].toIntOrNull() ?: -1
            val scoresCsv = parts[5]
            for (entry in scoresCsv.split(",")) {
                val kv = entry.split(":")
                if (kv.size == 2) {
                    val pid = kv[0].toIntOrNull() ?: continue
                    val sc = kv[1].toIntOrNull() ?: continue
                    scores[pid] = sc
                }
            }
            status = parts[6]
            setupUI()
        } else if (parts[0] == "a" && session.isHost) {
            if (parts.size >= 3 && parts[1] == "ans") {
                val ansIdx = parts[2].toIntOrNull() ?: return
                roundAnswers[from] = ansIdx
                if (roundAnswers.size >= session.players.size && !revealed) {
                    revealAndAdvance()
                }
            } else if (parts.size >= 2 && parts[1] == "restart") {
                resetMatch()
                broadcastState()
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN && status == "playing" && !revealed) {
            val currentQ = activeQuestions.getOrNull(qIdx) ?: return true
            for (i in 0..3) {
                if (optRects[i].contains(e.x, e.y)) {
                    if (session.isOnline) {
                        if (session.isHost) {
                            roundAnswers[session.localId] = i
                            localSelectedAns = i
                            if (roundAnswers.size >= session.players.size) {
                                revealAndAdvance()
                            }
                        } else {
                            localSelectedAns = i
                            session.sendToHost("a|ans|$i")
                        }
                    } else {
                        localSelectedAns = i
                        revealed = true
                        if (i == currentQ.ans) {
                            scores[session.localId] = (scores[session.localId] ?: 0) + 100
                        }
                        questionTimer = 2.0f
                    }
                    return true
                }
            }
        }
        return true
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        Ui.textCenter(c, "Quiz Clash", width / 2f, Ui.dp(30f), Ui.dp(20f), Ui.TEXT, true)
        if (status == "playing") {
            Ui.textCenter(c, "Round $round/$totalRounds", width / 2f, Ui.dp(55f), Ui.dp(14f), Ui.MUTED, false)
        }

        buttons.draw(c)

        if (status == "playing") {
            val currentQ = activeQuestions.getOrNull(qIdx)
            if (currentQ != null) {
                val margin = Ui.dp(16f)
                val topBarH = Ui.dp(75f)
                cardRect.set(margin, topBarH + Ui.dp(10f), width - margin, topBarH + Ui.dp(150f))

                Ui.roundRect(c, cardRect, Ui.dp(12f), Ui.CARD.toInt())
                c.drawRect(cardRect, cardStroke)

                Ui.textLeft(c, "📁 ${currentQ.cat}", cardRect.left + Ui.dp(16f), cardRect.top + Ui.dp(25f), Ui.dp(12f), Ui.ACCENT2, true)
                Ui.textWrapped(c, currentQ.q, cardRect.left + Ui.dp(16f), cardRect.top + Ui.dp(45f), cardRect.width() - Ui.dp(32f), Ui.dp(15f), Ui.TEXT)

                val timerW = (cardRect.width() - Ui.dp(32f)) * (maxOf(0f, questionTimer) / maxQuestionTime)
                val timerRect = RectF(cardRect.left + Ui.dp(16f), cardRect.bottom - Ui.dp(16f), cardRect.left + Ui.dp(16f) + timerW, cardRect.bottom - Ui.dp(10f))
                Ui.roundRect(c, RectF(cardRect.left + Ui.dp(16f), cardRect.bottom - Ui.dp(16f), cardRect.right - Ui.dp(16f), cardRect.bottom - Ui.dp(10f)), Ui.dp(3f), Ui.CARD2.toInt())
                if (timerW > 0f) {
                    Ui.roundRect(c, timerRect, Ui.dp(3f), Ui.ACCENT.toInt())
                }

                val optStartY = cardRect.bottom + Ui.dp(16f)
                val optH = Ui.dp(52f)
                val optGap = Ui.dp(10f)

                for (i in 0..3) {
                    val oy = optStartY + i * (optH + optGap)
                    optRects[i].set(margin, oy, width - margin, oy + optH)

                    val paint = if (revealed) {
                        if (i == currentQ.ans) optCorrectPaint
                        else if (i == localSelectedAns) optWrongPaint
                        else optNormalPaint
                    } else {
                        if (i == localSelectedAns) optCorrectPaint else optNormalPaint
                    }

                    Ui.roundRect(c, optRects[i], Ui.dp(10f), paint.color)
                    Ui.textLeft(c, "${('A' + i)}. ${currentQ.opts[i]}", optRects[i].left + Ui.dp(16f), optRects[i].centerY() + Ui.dp(5f), Ui.dp(15f), Ui.TEXT, true)
                }

                val lbTop = optStartY + 4 * (optH + optGap) + Ui.dp(10f)
                if (lbTop < height - Ui.dp(20f)) {
                    val sortedPlayers = scores.entries.sortedByDescending { it.value }
                    var lbX = margin
                    val lbY = lbTop + Ui.dp(15f)
                    Ui.textLeft(c, "Scores:", lbX, lbY, Ui.dp(13f), Ui.MUTED, true)
                    lbX += Ui.dp(60f)
                    for (entry in sortedPlayers) {
                        val name = session.nameOf(entry.key)
                        val scStr = "$name: ${entry.value}"
                        Ui.textLeft(c, scStr, lbX, lbY, Ui.dp(13f), Ui.TEXT, true)
                        lbX += Ui.dp(110f)
                    }
                }
            }
        } else if (status == "gameover") {
            val cy = height * 0.35f
            Ui.textCenter(c, "Quiz Clash Complete!", width / 2f, cy - Ui.dp(40f), Ui.dp(24f), Ui.TEXT, true)

            val myScore = scores[session.localId] ?: 0
            val isWinner = winner == session.localId
            val title = if (isWinner) "🏆 Victory! You Won!" else "🎉 Good Game!"
            Ui.textCenter(c, title, width / 2f, cy, Ui.dp(18f), Ui.ACCENT2, true)
            Ui.textCenter(c, "Your Score: $myScore  |  Best: $bestScore", width / 2f, cy + Ui.dp(35f), Ui.dp(15f), Ui.TEXT, false)

            val sortedPlayers = scores.entries.sortedByDescending { it.value }
            var ly = cy + Ui.dp(80f)
            Ui.textCenter(c, "Final Leaderboard", width / 2f, ly, Ui.dp(16f), Ui.MUTED, true)
            ly += Ui.dp(25f)
            for ((idx, entry) in sortedPlayers.withIndex()) {
                val name = session.nameOf(entry.key)
                Ui.textCenter(c, "${idx + 1}. $name — ${entry.value} pts", width / 2f, ly, Ui.dp(15f), Ui.TEXT, true)
                ly += Ui.dp(22f)
            }
        }
    }
}
