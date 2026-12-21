// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.memory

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

class MemoryMatchGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "memory",
            name = "Memory Match",
            tagline = "Flip and match hidden pairs",
            color = 0xFF9B5DE5.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Puzzle"
        ) { app, session -> MemoryMatchGame(app, session) }

        const val SYMBOL_STAR = 0
        const val SYMBOL_HEART = 1
        const val SYMBOL_BOLT = 2
        const val SYMBOL_DIAMOND = 3
        const val SYMBOL_MOON = 4
        const val SYMBOL_SUN = 5
        const val SYMBOL_LEAF = 6
        const val SYMBOL_ANCHOR = 7
        const val SYMBOL_BELL = 8
        const val SYMBOL_CROWN = 9

        val SYMBOL_COLORS = intArrayOf(
            0xFFFFD166.toInt(), // Star: Yellow
            0xFFFF5C8A.toInt(), // Heart: Pink
            0xFF4F8CFF.toInt(), // Bolt: Blue
            0xFF06D6A0.toInt(), // Diamond: Teal
            0xFFB5179E.toInt(), // Moon: Purple
            0xFFFF9F1C.toInt(), // Sun: Orange
            0xFF2EB872.toInt(), // Leaf: Green
            0xFF7209B7.toInt(), // Anchor: Deep Purple
            0xFFF72585.toInt(), // Bell: Magenta
            0xFF4CC9F0.toInt()  // Crown: Cyan
        )
    }

    private val totalCards = 16
    private val pairCount = 8

    private val deck = IntArray(totalCards) { 0 }
    private val states = IntArray(totalCards) { 0 }

    private var moves = 0
    private var pairsFound = 0
    private var bestMoves = 0
    private var gameOver = false
    private var startTime = 0L
    private var elapsedTimeSec = 0f

    private var currentTurnPlayerId = 0
    private val scores = HashMap<Int, Int>()
    private var winnerId = 0

    private var mismatchTimer = 0f
    private val mismatchDelay = 0.85f
    private var firstFlippedIdx = -1
    private var secondFlippedIdx = -1

    private val cardRects = Array(totalCards) { RectF() }
    private val backButton = Button("‹", Ui.CARD2) { app.back() }
    private val restartButton = Button("Play Again", Ui.ACCENT) { requestRestart() }
    private val buttons = ButtonSet()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    init {
        buttons.add(backButton)
        buttons.add(restartButton)
        if (session.isOnline && session.isHost) {
            setupNewGameHost()
        } else if (!session.isOnline) {
            setupNewGameLocal()
        } else {
            loadBestMoves()
        }
        startLoop()
    }

    private fun loadBestMoves() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestMoves = prefs.getInt("memory_best_moves", 0)
    }

    private fun saveBestMoves(m: Int) {
        if (bestMoves == 0 || m < bestMoves) {
            bestMoves = m
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("memory_best_moves", bestMoves).apply()
        }
    }

    private fun setupNewGameLocal() {
        moves = 0
        pairsFound = 0
        gameOver = false
        startTime = System.currentTimeMillis()
        elapsedTimeSec = 0f
        mismatchTimer = 0f
        firstFlippedIdx = -1
        secondFlippedIdx = -1

        val availableSymbols = (0..9).toMutableList().shuffled(Random(System.currentTimeMillis()))
        val chosenSymbols = availableSymbols.take(pairCount)
        val cardSymbols = (chosenSymbols + chosenSymbols).shuffled(Random(System.currentTimeMillis()))
        for (i in 0 until totalCards) {
            deck[i] = cardSymbols[i]
            states[i] = 0
        }
        loadBestMoves()
    }

    private fun setupNewGameHost() {
        val availableSymbols = (0..9).toMutableList().shuffled(Random(System.currentTimeMillis()))
        val chosenSymbols = availableSymbols.take(pairCount)
        val cardSymbols = (chosenSymbols + chosenSymbols).shuffled(Random(System.currentTimeMillis()))
        for (i in 0 until totalCards) {
            deck[i] = cardSymbols[i]
            states[i] = 0
        }
        moves = 0
        pairsFound = 0
        gameOver = false
        mismatchTimer = 0f
        firstFlippedIdx = -1
        secondFlippedIdx = -1

        scores.clear()
        for (p in session.players) {
            scores[p.id] = 0
        }
        currentTurnPlayerId = session.players.firstOrNull()?.id ?: session.localId
        winnerId = 0
        broadcastState()
    }

    private fun requestRestart() {
        if (session.isOnline) {
            if (session.isHost) {
                setupNewGameHost()
            } else {
                session.sendToHost("a|restart")
            }
        } else {
            setupNewGameLocal()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backButton.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        val topArea = Ui.dp(80f)
        val bottomArea = Ui.dp(100f)
        val availW = w - Ui.dp(24f)
        val availH = h - topArea - bottomArea

        val cols = 4
        val rows = 4
        val spacing = Ui.dp(10f)

        val cardW = (availW - spacing * (cols - 1)) / cols
        val cardH = (availH - spacing * (rows - 1)) / rows
        val cardSize = min(cardW, cardH).coerceAtMost(Ui.dp(95f))

        val totalGridW = cols * cardSize + (cols - 1) * spacing
        val totalGridH = rows * cardSize + (rows - 1) * spacing
        val startX = (w - totalGridW) / 2f
        val startY = topArea + (availH - totalGridH) / 2f

        for (i in 0 until totalCards) {
            val r = i / cols
            val c = i % cols
            val x = startX + c * (cardSize + spacing)
            val y = startY + r * (cardSize + spacing)
            cardRects[i].set(x, y, x + cardSize, y + cardSize)
        }

        restartButton.rect.set(w / 2f - Ui.dp(90f), h - Ui.dp(70f), w / 2f + Ui.dp(90f), h - Ui.dp(20f))
    }

    override fun update(dt: Float) {
        if (!gameOver) {
            if (!session.isOnline) {
                elapsedTimeSec = (System.currentTimeMillis() - startTime) / 1000f
            }
        }

        if (mismatchTimer > 0f) {
            mismatchTimer -= dt
            if (mismatchTimer <= 0f) {
                if (firstFlippedIdx >= 0 && secondFlippedIdx >= 0) {
                    if (session.isOnline) {
                        if (session.isHost) {
                            states[firstFlippedIdx] = 0
                            states[secondFlippedIdx] = 0
                            firstFlippedIdx = -1
                            secondFlippedIdx = -1
                            advanceTurn()
                        }
                    } else {
                        states[firstFlippedIdx] = 0
                        states[secondFlippedIdx] = 0
                        firstFlippedIdx = -1
                        secondFlippedIdx = -1
                    }
                }
            }
        }
    }

    private fun advanceTurn() {
        val pIds = session.players.map { it.id }
        if (pIds.isNotEmpty()) {
            val idx = pIds.indexOf(currentTurnPlayerId)
            currentTurnPlayerId = pIds[(idx + 1) % pIds.size]
        }
        broadcastState()
    }

    private fun broadcastState() {
        if (!session.isHost) return
        val sb = StringBuilder("s|")
            .append(currentTurnPlayerId).append("|")
            .append(winnerId).append("|")
        val scoresCsv = session.players.joinToString(",") { "${it.id}:${scores[it.id] ?: 0}" }
        sb.append(scoresCsv).append("|")
        sb.append(deck.joinToString(",")).append("|")
        sb.append(states.joinToString(","))
        session.broadcast(sb.toString())
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        if (parts[0] == "s" && !session.isHost && parts.size >= 6) {
            currentTurnPlayerId = parts[1].toIntOrNull() ?: 0
            winnerId = parts[2].toIntOrNull() ?: 0
            scores.clear()
            if (parts[3].isNotEmpty()) {
                for (entry in parts[3].split(',')) {
                    val kv = entry.split(':')
                    if (kv.size == 2) {
                        scores[kv[0].toInt()] = kv[1].toInt()
                    }
                }
            }
            val dList = parts[4].split(',')
            for (i in 0 until min(totalCards, dList.size)) {
                deck[i] = dList[i].toIntOrNull() ?: 0
            }
            val sList = parts[5].split(',')
            for (i in 0 until min(totalCards, sList.size)) {
                states[i] = sList[i].toIntOrNull() ?: 0
            }
            gameOver = (winnerId != 0 || pairsFound >= pairCount)
            app.invalidate()
        } else if (parts[0] == "a" && session.isHost) {
            if (parts.size >= 2 && parts[1] == "restart") {
                setupNewGameHost()
            } else if (parts.size >= 3 && parts[1] == "flip") {
                val idx = parts[2].toIntOrNull() ?: -1
                handleFlipCardHost(from, idx)
            }
        }
    }

    private fun handleFlipCardHost(playerId: Int, idx: Int) {
        if (gameOver || mismatchTimer > 0f) return
        if (playerId != currentTurnPlayerId) return
        if (idx < 0 || idx >= totalCards) return
        if (states[idx] != 0) return

        if (firstFlippedIdx == -1) {
            firstFlippedIdx = idx
            states[idx] = 1
            broadcastState()
        } else if (secondFlippedIdx == -1 && idx != firstFlippedIdx) {
            secondFlippedIdx = idx
            states[idx] = 1

            if (deck[firstFlippedIdx] == deck[secondFlippedIdx]) {
                states[firstFlippedIdx] = 2
                states[secondFlippedIdx] = 2
                pairsFound++
                val curScore = scores[playerId] ?: 0
                scores[playerId] = curScore + 1
                firstFlippedIdx = -1
                secondFlippedIdx = -1

                if (pairsFound >= pairCount) {
                    gameOver = true
                    val maxScore = scores.values.maxOrNull() ?: 0
                    val topPlayers = scores.filter { it.value == maxScore }.keys
                    winnerId = if (topPlayers.size == 1) topPlayers.first() else -1
                }
                broadcastState()
            } else {
                mismatchTimer = mismatchDelay
                broadcastState()
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            if (!gameOver && mismatchTimer <= 0f) {
                val x = e.x
                val y = e.y
                for (i in 0 until totalCards) {
                    if (cardRects[i].contains(x, y)) {
                        onCardTapped(i)
                        break
                    }
                }
            }
        }
        return true
    }

    private fun onCardTapped(idx: Int) {
        if (states[idx] != 0) return

        if (session.isOnline) {
            if (session.isHost) {
                handleFlipCardHost(session.localId, idx)
            } else {
                if (currentTurnPlayerId == session.localId && (firstFlippedIdx == -1 || secondFlippedIdx == -1)) {
                    session.sendToHost("a|flip|$idx")
                }
            }
        } else {
            if (firstFlippedIdx == -1) {
                firstFlippedIdx = idx
                states[idx] = 1
                moves++
            } else if (secondFlippedIdx == -1 && idx != firstFlippedIdx) {
                secondFlippedIdx = idx
                states[idx] = 1
                moves++

                if (deck[firstFlippedIdx] == deck[secondFlippedIdx]) {
                    states[firstFlippedIdx] = 2
                    states[secondFlippedIdx] = 2
                    pairsFound++
                    firstFlippedIdx = -1
                    secondFlippedIdx = -1

                    if (pairsFound >= pairCount) {
                        gameOver = true
                        saveBestMoves(moves)
                    }
                } else {
                    mismatchTimer = mismatchDelay
                }
            }
        }
        app.invalidate()
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)
        backButton.draw(c)

        val w = c.width.toFloat()
        val h = c.height.toFloat()

        Ui.textCenter(c, "Memory Match", w / 2f, Ui.dp(32f), Ui.dp(22f), Ui.TEXT, bold = true)

        if (session.isOnline) {
            val turnName = session.nameOf(currentTurnPlayerId)
            val myTurn = currentTurnPlayerId == session.localId
            val subText = if (gameOver) {
                if (winnerId == -1) "Game Over - Tie!"
                else if (winnerId == session.localId) "You Won!" else "$turnName Won!"
            } else {
                if (myTurn) "Your Turn!" else "$turnName's Turn"
            }
            Ui.textCenter(c, subText, w / 2f, Ui.dp(58f), Ui.dp(14f), if (myTurn && !gameOver) Ui.ACCENT else Ui.MUTED, bold = true)
        } else {
            val timeStr = String.format("%.1fs", elapsedTimeSec)
            val infoStr = "Moves: $moves  |  Pairs: $pairsFound/$pairCount  |  Time: $timeStr"
            Ui.textCenter(c, infoStr, w / 2f, Ui.dp(58f), Ui.dp(13f), Ui.MUTED, bold = false)
        }

        for (i in 0 until totalCards) {
            val rect = cardRects[i]
            val state = states[i]
            val r = Ui.dp(10f)

            if (state == 0) {
                Ui.roundRect(c, rect, r, Ui.CARD)
                strokePaint.color = Ui.CARD2
                strokePaint.strokeWidth = Ui.dp(2f)
                c.drawRoundRect(rect, r, r, strokePaint)

                fillPaint.color = Ui.CARD2
                c.drawCircle(rect.centerX(), rect.centerY(), Ui.dp(6f), fillPaint)
            } else if (state == 1 || state == 2) {
                val cardBg = if (state == 2) 0xFF1B3A2B.toInt() else Ui.CARD2
                Ui.roundRect(c, rect, r, cardBg)

                strokePaint.color = if (state == 2) Ui.GOOD else Ui.ACCENT
                strokePaint.strokeWidth = Ui.dp(2f)
                c.drawRoundRect(rect, r, r, strokePaint)

                drawSymbol(c, rect, deck[i])
            }
        }

        if (gameOver) {
            val bannerRect = RectF(w / 2f - Ui.dp(160f), h - Ui.dp(135f), w / 2f + Ui.dp(160f), h - Ui.dp(80f))
            Ui.roundRect(c, bannerRect, Ui.dp(12f), 0xEE1C2246.toInt())
            strokePaint.color = Ui.ACCENT
            strokePaint.strokeWidth = Ui.dp(2f)
            c.drawRoundRect(bannerRect, Ui.dp(12f), Ui.dp(12f), strokePaint)

            if (session.isOnline) {
                val winText = if (winnerId == -1) "It's a Tie!" else "${session.nameOf(winnerId)} Wins!"
                Ui.textCenter(c, winText, bannerRect.centerX(), bannerRect.centerY(), Ui.dp(16f), Ui.TEXT, bold = true)
            } else {
                Ui.textCenter(c, "Cleared in $moves moves!", bannerRect.centerX(), bannerRect.centerY(), Ui.dp(15f), Ui.GOOD, bold = true)
            }
        } else if (!session.isOnline && bestMoves > 0) {
            Ui.textCenter(c, "Best: $bestMoves moves", w / 2f, h - Ui.dp(25f), Ui.dp(12f), Ui.MUTED, bold = false)
        }

        restartButton.draw(c)
        buttons.draw(c)
    }

    private fun drawSymbol(c: Canvas, r: RectF, symbol: Int) {
        val cx = r.centerX()
        val cy = r.centerY()
        val size = r.width() * 0.42f
        val color = SYMBOL_COLORS[symbol % SYMBOL_COLORS.size]
        fillPaint.color = color
        strokePaint.color = color
        strokePaint.strokeWidth = Ui.dp(3f)
        strokePaint.style = Paint.Style.STROKE

        when (symbol) {
            SYMBOL_STAR -> {
                path.reset()
                val points = 5
                val outerR = size
                val innerR = size * 0.4f
                for (i in 0 until (points * 2)) {
                    val angle = (i * Math.PI / points) - Math.PI / 2
                    val rad = if (i % 2 == 0) outerR else innerR
                    val x = cx + (rad * kotlin.math.cos(angle)).toFloat()
                    val y = cy + (rad * kotlin.math.sin(angle)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
            }
            SYMBOL_HEART -> {
                path.reset()
                path.moveTo(cx, cy + size * 0.8f)
                path.cubicTo(cx - size * 1.5f, cy, cx - size * 1.2f, cy - size * 1.2f, cx, cy - size * 0.3f)
                path.cubicTo(cx + size * 1.2f, cy - size * 1.2f, cx + size * 1.5f, cy, cx, cy + size * 0.8f)
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
            }
            SYMBOL_BOLT -> {
                path.reset()
                path.moveTo(cx + size * 0.1f, cy - size)
                path.lineTo(cx - size * 0.6f, cy + size * 0.1f)
                path.lineTo(cx, cy + size * 0.1f)
                path.lineTo(cx - size * 0.1f, cy + size)
                path.lineTo(cx + size * 0.6f, cy - size * 0.1f)
                path.lineTo(cx, cy - size * 0.1f)
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
            }
            SYMBOL_DIAMOND -> {
                path.reset()
                path.moveTo(cx, cy - size)
                path.lineTo(cx + size * 0.8f, cy)
                path.lineTo(cx, cy + size)
                path.lineTo(cx - size * 0.8f, cy)
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
            }
            SYMBOL_MOON -> {
                path.reset()
                path.addCircle(cx, cy, size * 0.8f, Path.Direction.CW)
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
                fillPaint.color = Ui.CARD2
                c.drawCircle(cx + size * 0.4f, cy - size * 0.2f, size * 0.65f, fillPaint)
            }
            SYMBOL_SUN -> {
                fillPaint.style = Paint.Style.FILL
                c.drawCircle(cx, cy, size * 0.5f, fillPaint)
                strokePaint.strokeWidth = Ui.dp(3.5f)
                strokePaint.style = Paint.Style.STROKE
                for (i in 0 until 8) {
                    val angle = i * Math.PI / 4.0
                    val x1 = cx + (size * 0.7f * kotlin.math.cos(angle)).toFloat()
                    val y1 = cy + (size * 0.7f * kotlin.math.sin(angle)).toFloat()
                    val x2 = cx + (size * 1.0f * kotlin.math.cos(angle)).toFloat()
                    val y2 = cy + (size * 1.0f * kotlin.math.sin(angle)).toFloat()
                    c.drawLine(x1, y1, x2, y2, strokePaint)
                }
            }
            SYMBOL_LEAF -> {
                path.reset()
                path.moveTo(cx, cy + size)
                path.quadTo(cx - size, cy, cx, cy - size)
                path.quadTo(cx + size, cy, cx, cy + size)
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
            }
            SYMBOL_ANCHOR -> {
                strokePaint.strokeWidth = Ui.dp(3.5f)
                strokePaint.style = Paint.Style.STROKE
                c.drawCircle(cx, cy - size * 0.4f, size * 0.3f, strokePaint)
                c.drawLine(cx, cy - size * 0.7f, cx, cy + size * 0.8f, strokePaint)
                c.drawLine(cx - size * 0.6f, cy + size * 0.2f, cx + size * 0.6f, cy + size * 0.2f, strokePaint)
                path.reset()
                path.moveTo(cx - size * 0.6f, cy + size * 0.6f)
                path.quadTo(cx, cy + size * 1.1f, cx + size * 0.6f, cy + size * 0.6f)
                c.drawPath(path, strokePaint)
            }
            SYMBOL_BELL -> {
                path.reset()
                path.moveTo(cx, cy - size)
                path.quadTo(cx + size * 0.8f, cy, cx + size * 0.8f, cy + size * 0.7f)
                path.lineTo(cx - size * 0.8f, cy + size * 0.7f)
                path.quadTo(cx - size * 0.8f, cy, cx, cy - size)
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
                c.drawCircle(cx, cy + size * 0.9f, size * 0.2f, fillPaint)
            }
            else -> {
                path.reset()
                path.moveTo(cx - size * 0.8f, cy + size * 0.6f)
                path.lineTo(cx - size * 0.9f, cy - size * 0.4f)
                path.lineTo(cx - size * 0.3f, cy)
                path.lineTo(cx, cy - size * 0.7f)
                path.lineTo(cx + size * 0.3f, cy)
                path.lineTo(cx + size * 0.9f, cy - size * 0.4f)
                path.lineTo(cx + size * 0.8f, cy + size * 0.6f)
                path.close()
                fillPaint.style = Paint.Style.FILL
                c.drawPath(path, fillPaint)
            }
        }
    }
}
