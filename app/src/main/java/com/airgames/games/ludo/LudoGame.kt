// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.ludo

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.Button
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.Session
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class LudoGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "ludo",
            name = "Ludo",
            tagline = "Classic 4-player board race",
            color = 0xFFE84855.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> LudoGame(app, session) }

        // Colors for the 4 players/quadrants: 0=Red, 1=Green, 2=Yellow, 3=Blue
        val PLAYER_COLORS = intArrayOf(
            0xFFE84855.toInt(), // Red
            0xFF2EB872.toInt(), // Green
            0xFFF6D142.toInt(), // Yellow
            0xFF4F8CFF.toInt()  // Blue
        )
        val PLAYER_NAMES = arrayOf("Red", "Green", "Yellow", "Blue")

        // Main track coordinates (15x15 grid indices 0..14 for x and y)
        // Each of the 52 shared track squares mapped to (gx, gy)
        val TRACK = arrayOf(
            intArrayOf(6, 13), intArrayOf(6, 12), intArrayOf(6, 11), intArrayOf(6, 10), intArrayOf(6, 9),
            intArrayOf(5, 9), intArrayOf(4, 9), intArrayOf(3, 9), intArrayOf(2, 9), intArrayOf(1, 9), intArrayOf(0, 9),
            intArrayOf(0, 8), intArrayOf(0, 7),
            intArrayOf(0, 6), intArrayOf(1, 6), intArrayOf(2, 6), intArrayOf(3, 6), intArrayOf(4, 6), intArrayOf(5, 6),
            intArrayOf(6, 5), intArrayOf(6, 4), intArrayOf(6, 3), intArrayOf(6, 2), intArrayOf(6, 1), intArrayOf(6, 0),
            intArrayOf(7, 0), intArrayOf(8, 0),
            intArrayOf(8, 1), intArrayOf(8, 2), intArrayOf(8, 3), intArrayOf(8, 4), intArrayOf(8, 5),
            intArrayOf(9, 6), intArrayOf(10, 6), intArrayOf(11, 6), intArrayOf(12, 6), intArrayOf(13, 6), intArrayOf(14, 6),
            intArrayOf(14, 7), intArrayOf(14, 8),
            intArrayOf(13, 8), intArrayOf(12, 8), intArrayOf(11, 8), intArrayOf(10, 8), intArrayOf(9, 8),
            intArrayOf(8, 9), intArrayOf(8, 10), intArrayOf(8, 11), intArrayOf(8, 12), intArrayOf(8, 13), intArrayOf(8, 14),
            intArrayOf(7, 14), intArrayOf(6, 14)
        )

        // Home columns (5 steps each for players 0..3 before center)
        val HOME_COLUMNS = arrayOf(
            arrayOf(intArrayOf(7, 13), intArrayOf(7, 12), intArrayOf(7, 11), intArrayOf(7, 10), intArrayOf(7, 9)), // Red
            arrayOf(intArrayOf(1, 7), intArrayOf(2, 7), intArrayOf(3, 7), intArrayOf(4, 7), intArrayOf(5, 7)),   // Green
            arrayOf(intArrayOf(7, 1), intArrayOf(7, 2), intArrayOf(7, 3), intArrayOf(7, 4), intArrayOf(7, 5)),   // Yellow
            arrayOf(intArrayOf(13, 7), intArrayOf(12, 7), intArrayOf(11, 7), intArrayOf(10, 7), intArrayOf(9, 7))  // Blue
        )

        // Base token starting slot relative coordinates inside each 6x6 base quadrant
        val BASE_SLOTS = arrayOf(
            intArrayOf(1, 1), intArrayOf(4, 1), intArrayOf(1, 4), intArrayOf(4, 4)
        )

        // Safe star indices on the 52 shared track (0-indexed)
        val SAFE_INDICES = intArrayOf(0, 8, 13, 21, 26, 34, 39, 47)
    }

    // Game state (Host authoritative in online, or single player)
    private var turn = 0 // 0..3
    private var dice = 1
    private var rolled = false
    private var sixCount = 0
    private var winner = -1
    private var statusText = "Red's Turn to Roll"

    // 16 token positions: 4 players * 4 tokens.
    // -1 = in base, 0..51 = shared track index, 52..56 = home column (52=step 1, 56=finished center)
    private val tokens = IntArray(16) { -1 }

    // AI / Animation timers
    private var botTimer = 0f
    private var animDiceTime = 0f

    // Layout bounds for board rendering
    private val boardRect = RectF()
    private var cellSize = 0f
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val diceBtn = Button("ROLL DICE", Ui.ACCENT) { onRollPressed() }

    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF14182E.toInt() }

    init {
        resetGame()
        startLoop()
    }

    private fun resetGame() {
        turn = 0
        dice = 1
        rolled = false
        sixCount = 0
        winner = -1
        for (i in tokens.indices) tokens[i] = -1
        statusText = "${PLAYER_NAMES[0]}'s Turn"
        botTimer = 0f
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(16f)
        backBtn.rect.set(pad, pad, pad + Ui.dp(44f), pad + Ui.dp(44f))

        // Compute square board fitting available vertical/horizontal space
        val topArea = pad + Ui.dp(50f)
        val bottomArea = Ui.dp(80f)
        val availH = h - topArea - bottomArea - pad * 2f
        val availW = w - pad * 2f
        val boardSz = min(availH, availW)

        val left = (w - boardSz) / 2f
        val top = topArea + (availH - boardSz) / 2f
        boardRect.set(left, top, left + boardSz, top + boardSz)
        cellSize = boardSz / 15f

        diceBtn.rect.set(w / 2f - Ui.dp(90f), h - bottomArea - Ui.dp(10f), w / 2f + Ui.dp(90f), h - bottomArea + Ui.dp(46f))
    }

    override fun update(dt: Float) {
        if (destroyed) return

        if (animDiceTime > 0f) {
            animDiceTime -= dt
            dice = Random.nextInt(1, 7)
            invalidate()
            if (animDiceTime <= 0f) {
                finishRollAction()
            }
            return
        }

        // Handle Bot AI turn if single player or bot seat
        if (winner == -1 && isBotTurn()) {
            botTimer += dt
            if (botTimer >= 0.6f) {
                botTimer = 0f
                if (!rolled) {
                    rollDice()
                } else {
                    executeBotMove()
                }
            }
        }
    }

    private fun isBotTurn(): Boolean {
        if (winner != -1) return false
        if (session.isOnline) {
            // In online, seats without a human player are bots on host
            if (!session.isHost) return false
            val p = session.players.getOrNull(turn)
            return p == null || p.name.contains("Bot")
        } else {
            // In single player, seats 1, 2, 3 are bots (seat 0 is human)
            return turn > 0
        }
    }

    private fun onRollPressed() {
        if (winner != -1) {
            if (session.isHost || !session.isOnline) {
                resetGame()
                broadcastState()
            }
            return
        }
        if (rolled) return

        // If online and not host, send intent
        if (session.isOnline && !session.isHost) {
            if (turn == session.localId) {
                session.sendToHost("a|roll")
            }
            return
        }

        // Check if local human's turn
        if (!session.isOnline || (session.isHost && turn == session.localId)) {
            startDiceRollAnimation()
        }
    }

    private fun startDiceRollAnimation() {
        if (rolled || winner != -1) return
        animDiceTime = 0.4f
        statusText = "Rolling..."
        invalidate()
    }

    private fun finishRollAction() {
        rolled = true
        val valid = getValidMoves(turn, dice)
        if (valid.isEmpty()) {
            statusText = "${PLAYER_NAMES[turn]} rolled $dice - No moves!"
            post(900) { nextTurn(false) }
        } else if (valid.size == 1 && isBotTurn()) {
            // Auto move single valid bot move
            moveToken(turn, valid[0])
        } else {
            statusText = "${PLAYER_NAMES[turn]} rolled $dice - Tap token"
        }
        broadcastState()
        invalidate()
    }

    private fun rollDice() {
        if (rolled || winner != -1) return
        dice = Random.nextInt(1, 7)
        finishRollAction()
    }

    private fun getValidMoves(p: Int, d: Int): List<Int> {
        val list = ArrayList<Int>()
        for (i in 0..3) {
            val idx = p * 4 + i
            val pos = tokens[idx]
            if (pos == 56) continue // already finished
            if (pos == -1) {
                if (d == 6) list.add(i) // can enter from base on 6
            } else {
                val newPos = pos + d
                if (newPos <= 56) {
                    list.add(i)
                }
            }
        }
        return list
    }

    private fun executeBotMove() {
        val valid = getValidMoves(turn, dice)
        if (valid.isEmpty()) {
            nextTurn(false)
            return
        }
        // AI heuristic: prefer capturing, then moving out of base, then advancing furthest token
        var best = valid[0]
        for (v in valid) {
            val pos = tokens[turn * 4 + v]
            if (pos == -1 && dice == 6) {
                best = v
                break
            }
            val targetPos = pos + dice
            // Check capture
            if (pos >= 0 && targetPos <= 50) {
                val absT = absoluteTrackIndex(turn, targetPos)
                if (!SAFE_INDICES.contains(absT)) {
                    // Check if any opponent is there
                    var captures = false
                    for (op in 0..3) {
                        if (op == turn) continue
                        for (tok in 0..3) {
                            if (tokens[op * 4 + tok] >= 0 && tokens[op * 4 + tok] <= 50) {
                                if (absoluteTrackIndex(op, tokens[op * 4 + tok]) == absT) {
                                    captures = true
                                }
                            }
                        }
                    }
                    if (captures) {
                        best = v
                        break
                    }
                }
            }
        }
        moveToken(turn, best)
    }

    private fun moveToken(p: Int, tokenIdx: Int) {
        val idx = p * 4 + tokenIdx
        val pos = tokens[idx]
        var extraTurn = false

        if (pos == -1) {
            if (dice == 6) {
                tokens[idx] = 0 // enter start square (track index 0 relative)
                sixCount++
                if (sixCount < 3) extraTurn = true else { sixCount = 0; extraTurn = false }
            }
        } else {
            val newPos = pos + dice
            if (newPos <= 56) {
                tokens[idx] = newPos
                // Check capture if on shared track (0..50)
                if (newPos <= 50) {
                    val absMy = absoluteTrackIndex(p, newPos)
                    if (!SAFE_INDICES.contains(absMy)) {
                        // Check collisions
                        for (op in 0..3) {
                            if (op == p) continue
                            for (tok in 0..3) {
                                val opIdx = op * 4 + tok
                                val opPos = tokens[opIdx]
                                if (opPos in 0..50) {
                                    if (absoluteTrackIndex(op, opPos) == absMy) {
                                        // Capture! Send opponent back to base
                                        tokens[opIdx] = -1
                                        extraTurn = true
                                    }
                                }
                            }
                        }
                    }
                }
                if (newPos == 56) {
                    // Reached center finish!
                    extraTurn = true
                }
                if (dice == 6) {
                    sixCount++
                    if (sixCount < 3) {
                        extraTurn = true
                    } else {
                        // 3 consecutive 6s forfeits turn and sends active token back or resets
                        sixCount = 0
                        extraTurn = false
                        tokens[idx] = pos // revert move
                        statusText = "${PLAYER_NAMES[p]} rolled three 6s!"
                        post(900) { nextTurn(false) }
                        broadcastState()
                        invalidate()
                        return
                    }
                } else {
                    sixCount = 0
                }
            }
        }

        // Check win condition (all 4 tokens at 56)
        var won = true
        for (i in 0..3) {
            if (tokens[p * 4 + i] != 56) {
                won = false
                break
            }
        }
        if (won) {
            winner = p
            statusText = "${PLAYER_NAMES[p]} WINS THE GAME!"
            stopLoop()
            broadcastState()
            invalidate()
            return
        }

        nextTurn(extraTurn)
        broadcastState()
        invalidate()
    }

    private fun nextTurn(extra: Boolean) {
        if (!extra) {
            turn = (turn + 1) % 4
            sixCount = 0
        }
        rolled = false
        statusText = "${PLAYER_NAMES[turn]}'s Turn"
        botTimer = 0f
    }

    private fun absoluteTrackIndex(p: Int, relPos: Int): Int {
        // Each player enters shared track at an offset: Red=0, Green=13, Yellow=26, Blue=39
        val offsets = intArrayOf(0, 13, 26, 39)
        return (offsets[p] + relPos) % 52
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            if (backBtn.rect.contains(e.x, e.y)) {
                app.back()
                return true
            }
            if (diceBtn.rect.contains(e.x, e.y)) {
                onRollPressed()
                return true
            }

            // Check if tapped any of our valid tokens
            if (winner == -1 && rolled && !isBotTurn()) {
                val valid = getValidMoves(turn, dice)
                for (v in valid) {
                    val tokenRect = getTokenScreenRect(turn, v)
                    if (tokenRect.contains(e.x, e.y)) {
                        if (session.isOnline && !session.isHost) {
                            session.sendToHost("a|move|$v")
                        } else {
                            moveToken(turn, v)
                        }
                        return true
                    }
                }
            }
        }
        return super.onTouch(e)
    }

    private fun getTokenScreenRect(p: Int, tokenIdx: Int): RectF {
        val idx = p * 4 + tokenIdx
        val pos = tokens[idx]
        val r = RectF()
        val cx: Float
        val cy: Float

        if (pos == -1) {
            // Base slot
            val baseBox = getCorrectBaseBox(p)
            val slot = BASE_SLOTS[tokenIdx]
            cx = baseBox.left + (slot[0] + 0.5f) * (baseBox.width() / 6f)
            cy = baseBox.top + (slot[1] + 0.5f) * (baseBox.height() / 6f)
        } else if (pos <= 50) {
            // Shared track
            val absT = absoluteTrackIndex(p, pos)
            val gridCoord = TRACK[absT]
            cx = boardRect.left + (gridCoord[0] + 0.5f) * cellSize
            cy = boardRect.top + (gridCoord[1] + 0.5f) * cellSize
        } else if (pos < 56) {
            // Home column (pos 51..55 -> steps 0..4)
            val step = (pos - 51).coerceIn(0, 4)
            val colCoord = HOME_COLUMNS[p][step]
            cx = boardRect.left + (colCoord[0] + 0.5f) * cellSize
            cy = boardRect.top + (colCoord[1] + 0.5f) * cellSize
        } else {
            // Center finish zone
            cx = boardRect.centerX()
            cy = boardRect.centerY()
        }

        val tokenR = cellSize * 0.38f
        r.set(cx - tokenR, cy - tokenR, cx + tokenR, cy + tokenR)
        return r
    }

    private fun getCorrectBaseBox(p: Int): RectF {
        val b = boardRect
        val sz = cellSize * 6f
        return when (p) {
            0 -> RectF(b.left, b.top + cellSize * 9f, b.left + sz, b.bottom)          // Red: bottom-left
            1 -> RectF(b.left, b.top, b.left + sz, b.top + sz)                        // Green: top-left
            2 -> RectF(b.left + cellSize * 9f, b.top, b.right, b.top + sz)            // Yellow: top-right
            3 -> RectF(b.left + cellSize * 9f, b.top + cellSize * 9f, b.right, b.bottom) // Blue: bottom-right
            else -> b
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        if (!session.isHost) {
            // Guest receives state string
            if (msg.startsWith("s|")) {
                val parts = msg.split('|')
                if (parts.size >= 8) {
                    turn = parts[1].toInt()
                    dice = parts[2].toInt()
                    rolled = parts[3] == "1"
                    sixCount = parts[4].toInt()
                    winner = parts[5].toInt()
                    statusText = parts[6]
                    val tokStrs = parts[7].split(',')
                    for (i in tokens.indices) {
                        if (i < tokStrs.size) tokens[i] = tokStrs[i].toInt()
                    }
                    invalidate()
                }
            }
            return
        }

        // Host receives guest intent
        if (msg.startsWith("a|")) {
            val parts = msg.split('|')
            val action = parts.getOrNull(1) ?: return
            if (turn == from) {
                if (action == "roll") {
                    if (!rolled) {
                        rollDice()
                    }
                } else if (action == "move") {
                    val tokIdx = parts.getOrNull(2)?.toIntOrNull() ?: return
                    val valid = getValidMoves(turn, dice)
                    if (valid.contains(tokIdx)) {
                        moveToken(turn, tokIdx)
                    }
                }
            }
        }
    }

    override fun onPlayerLeft(id: Int) {
        if (session.isHost) {
            broadcastState()
        }
    }

    private fun broadcastState() {
        if (!session.isOnline || !session.isHost) return
        val sb = StringBuilder("s|")
            .append(turn).append("|")
            .append(dice).append("|")
            .append(if (rolled) 1 else 0).append("|")
            .append(sixCount).append("|")
            .append(winner).append("|")
            .append(statusText).append("|")
        for (i in tokens.indices) {
            sb.append(tokens[i])
            if (i < tokens.size - 1) sb.append(",")
        }
        session.broadcast(sb.toString())
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw header info
        Ui.textCenter(c, "LUDO", width / 2f, Ui.dp(24f), Ui.dp(20f), Ui.TEXT, bold = true)
        Ui.textCenter(c, statusText, width / 2f, Ui.dp(50f), Ui.dp(14f), PLAYER_COLORS[turn.coerceIn(0, 3)], bold = true)

        backBtn.draw(c)

        // Draw Board Background
        paintFill.color = boardBgPaint.color
        Ui.roundRect(c, boardRect, Ui.dp(12f), boardBgPaint.color)

        // Draw 4 Base Quadrants
        for (p in 0..3) {
            val box = getCorrectBaseBox(p)
            paintFill.color = PLAYER_COLORS[p]
            paintFill.alpha = 40
            c.drawRect(box, paintFill)

            // Inner white box for base
            val inner = RectF(box.left + cellSize, box.top + cellSize, box.right - cellSize, box.bottom - cellSize)
            paintFill.color = Ui.CARD
            c.drawRect(inner, paintFill)

            // 4 Base token circles
            for (i in 0..3) {
                val slot = BASE_SLOTS[i]
                val cx = box.left + (slot[0] + 0.5f) * (box.width() / 6f)
                val cy = box.top + (slot[1] + 0.5f) * (box.height() / 6f)
                paintFill.color = PLAYER_COLORS[p]
                c.drawCircle(cx, cy, cellSize * 0.4f, paintFill)
            }
        }

        // Draw 52 Shared Track Squares & Home Columns
        for (i in 0..51) {
            val coord = TRACK[i]
            val rx = boardRect.left + coord[0] * cellSize
            val ry = boardRect.top + coord[1] * cellSize
            paintFill.color = Ui.CARD2
            paintStroke.color = Ui.BG
            paintStroke.strokeWidth = 2f
            c.drawRect(rx, ry, rx + cellSize, ry + cellSize, paintFill)
            c.drawRect(rx, ry, rx + cellSize, ry + cellSize, paintStroke)

            // Highlight start/safe squares
            if (SAFE_INDICES.contains(i)) {
                paintFill.color = 0x33FFFFFF
                c.drawRect(rx, ry, rx + cellSize, ry + cellSize, paintFill)
            }
        }

        // Draw Home Columns (5 steps for each player)
        for (p in 0..3) {
            val cols = HOME_COLUMNS[p]
            for (step in cols) {
                val rx = boardRect.left + step[0] * cellSize
                val ry = boardRect.top + step[1] * cellSize
                paintFill.color = PLAYER_COLORS[p]
                paintFill.alpha = 180
                c.drawRect(rx, ry, rx + cellSize, ry + cellSize, paintFill)
                paintStroke.color = Ui.BG
                c.drawRect(rx, ry, rx + cellSize, ry + cellSize, paintStroke)
            }
        }

        // Draw Center Finish Triangle Zone
        val cx = boardRect.centerX()
        val cy = boardRect.centerY()
        val halfSz = cellSize * 1.5f
        paintFill.color = Ui.CARD
        c.drawRect(cx - halfSz, cy - halfSz, cx + halfSz, cy + halfSz, paintFill)

        // Draw Tokens
        val posMap = HashMap<String, ArrayList<Int>>()
        for (i in tokens.indices) {
            val pos = tokens[i]
            val key = if (pos == -1) "b${i / 4}" else if (pos <= 50) "t${absoluteTrackIndex(i / 4, pos)}" else if (pos < 56) "h${i / 4}_$pos" else "center"
            var list = posMap[key]
            if (list == null) {
                list = ArrayList()
                posMap[key] = list
            }
            list.add(i)
        }

        for (entry in posMap.entries) {
            val list = entry.value
            val total = list.size
            for (idxInStack in list.indices) {
                val tokIdx = list[idxInStack]
                val p = tokIdx / 4
                val rect = getTokenScreenRect(p, tokIdx % 4)

                if (total > 1) {
                    val angle = (idxInStack.toFloat() / total) * 2f * Math.PI.toFloat()
                    val offset = cellSize * 0.15f
                    rect.offset(cos(angle) * offset, sin(angle) * offset)
                }

                paintFill.color = PLAYER_COLORS[p]
                c.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.42f, paintFill)
                paintStroke.color = Ui.TEXT
                paintStroke.strokeWidth = 2f
                c.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.42f, paintStroke)

                if (winner == -1 && turn == p && rolled && !isBotTurn()) {
                    val valid = getValidMoves(turn, dice)
                    if (valid.contains(tokIdx % 4)) {
                        paintStroke.color = Ui.GOOD
                        paintStroke.strokeWidth = 4f
                        c.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.52f, paintStroke)
                    }
                }
            }
        }

        // Draw Dice button / face
        diceBtn.label = if (winner != -1) "PLAY AGAIN" else "ROLL ($dice)"
        diceBtn.color = if (winner != -1) Ui.GOOD else Ui.ACCENT
        diceBtn.draw(c)

        // Win Overlay
        if (winner != -1) {
            paintFill.color = 0xAA000000.toInt()
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintFill)
            Ui.textCenter(c, "${PLAYER_NAMES[winner]} WINS!", width / 2f, height / 2f - Ui.dp(30f), Ui.dp(32f), PLAYER_COLORS[winner], bold = true)
            Ui.textCenter(c, "Tap Play Again to restart", width / 2f, height / 2f + Ui.dp(20f), Ui.dp(16f), Ui.TEXT, bold = false)
        }
    }
}
