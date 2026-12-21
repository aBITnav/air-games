// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.monopoly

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

class AirPropertyGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "monopoly",
            name = "Air Property",
            tagline = "Buy cities, collect rent, win",
            color = 0xFF2B9348.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> AirPropertyGame(app, session) }

        val PLAYER_COLORS = intArrayOf(
            0xFFE84855.toInt(), // Red
            0xFF2B9348.toInt(), // Green
            0xFF3A86FF.toInt(), // Blue
            0xFFFFB703.toInt()  // Yellow
        )
        val PLAYER_NAMES = arrayOf("Red", "Green", "Blue", "Yellow")

        // 20 tiles perimeter (0 to 19):
        val TILE_NAMES = arrayOf(
            "GO", "Madrid", "Chance", "Paris", "Tax",
            "Airport N", "Cairo", "Chest", "Athens", "Jail",
            "Tokyo", "Electric", "Seoul", "Free Park",
            "Sydney", "Airport S", "Chance", "London", "Tax", "New York"
        )

        val TILE_PRICES = intArrayOf(
            0, 60, 0, 80, 0,
            200, 100, 0, 120, 0,
            140, 150, 160, 0,
            180, 200, 0, 200, 0, 220
        )

        val TILE_RENTS = intArrayOf(
            0, 10, 0, 15, 0,
            25, 18, 0, 22, 0,
            28, 30, 32, 0,
            35, 25, 0, 40, 0, 45
        )

        val TILE_COLORS = intArrayOf(
            0xFFCCCCCC.toInt(), 0xFFE84855.toInt(), 0xFF9B5DE5.toInt(), 0xFFE84855.toInt(), 0xFF666666.toInt(),
            0xFF333333.toInt(), 0xFF2B9348.toInt(), 0xFF9B5DE5.toInt(), 0xFF2B9348.toInt(), 0xFF666666.toInt(),
            0xFF3A86FF.toInt(), 0xFF333333.toInt(), 0xFF3A86FF.toInt(), 0xFF666666.toInt(),
            0xFFFFB703.toInt(), 0xFF333333.toInt(), 0xFF9B5DE5.toInt(), 0xFFFFB703.toInt(), 0xFF666666.toInt(), 0xFF8338EC.toInt()
        )
    }

    private val numPlayers = if (session.isOnline) session.players.size.coerceIn(2, 4) else 4
    private var turn = 0
    private var dice1 = 1
    private var dice2 = 1
    private var rolled = false
    private var winner = -1
    private var statusMsg = "Roll the dice!"

    // Player state
    private val cash = IntArray(4) { 1500 }
    private val pos = IntArray(4) { 0 }
    private val inJail = BooleanArray(4) { false }
    private val eliminated = BooleanArray(4) { false }

    // Property ownership: -1 = unowned, 0..3 = owner id
    private val propertyOwner = IntArray(20) { -1 }
    private val propertyHouses = IntArray(20) { 0 }

    // Action buttons
    private val btnSet = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val rollBtn = Button("ROLL", Ui.ACCENT) { onRoll() }
    private val buyBtn = Button("BUY PROPERTY", Ui.GOOD) { onBuy() }
    private val passBtn = Button("PASS", Ui.CARD2) { onPass() }
    private val restartBtn = Button("RESTART", Ui.ACCENT) { onRestart() }

    private var botTimer = 0f
    private var pendingAction = false

    private val boardRect = RectF()
    private val tileRect = RectF()
    private val centerRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        startLoop()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(16f)
        val topArea = Ui.dp(70f)
        val bottomArea = Ui.dp(80f)
        val boardSize = min(w - margin * 2, h - topArea - bottomArea - margin)
        val left = (w - boardSize) / 2f
        val top = topArea + (h - topArea - bottomArea - boardSize) / 2f
        boardRect.set(left, top, left + boardSize, top + boardSize)
        centerRect.set(
            boardRect.left + boardSize * 0.22f,
            boardRect.top + boardSize * 0.22f,
            boardRect.right - boardSize * 0.22f,
            boardRect.bottom - boardSize * 0.22f
        )

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        
        val btnW = Ui.dp(110f)
        val btnH = Ui.dp(44f)
        val cx = centerRect.centerX()
        val cy = centerRect.centerY()
        rollBtn.rect.set(cx - btnW / 2f, cy + Ui.dp(20f), cx + btnW / 2f, cy + Ui.dp(20f) + btnH)
        buyBtn.rect.set(cx - btnW - Ui.dp(6f), cy + Ui.dp(20f), cx - Ui.dp(6f), cy + Ui.dp(20f) + btnH)
        passBtn.rect.set(cx + Ui.dp(6f), cy + Ui.dp(20f), cx + btnW + Ui.dp(6f), cy + Ui.dp(20f) + btnH)
        restartBtn.rect.set(cx - btnW / 2f, cy + Ui.dp(20f), cx + btnW / 2f, cy + Ui.dp(20f) + btnH)
    }

    override fun update(dt: Float) {
        if (winner != -1) return

        var activeCount = 0
        var lastActive = 0
        for (i in 0 until numPlayers) {
            if (!eliminated[i]) {
                activeCount++
                lastActive = i
            }
        }
        if (activeCount <= 1) {
            winner = lastActive
            statusMsg = "${PLAYER_NAMES[winner]} Wins!"
            return
        }

        if (eliminated[turn]) {
            nextTurn()
            return
        }

        val isHostOrSp = !session.isOnline || session.isHost
        if (isHostOrSp && turn > 0 && !rolled && !pendingAction) {
            botTimer += dt
            if (botTimer > 0.8f) {
                botTimer = 0f
                onRoll()
            }
        } else if (isHostOrSp && turn > 0 && pendingAction) {
            botTimer += dt
            if (botTimer > 0.8f) {
                botTimer = 0f
                val p = pos[turn]
                val price = TILE_PRICES[p]
                if (cash[turn] >= price + 100 && propertyOwner[p] == -1) {
                    onBuy()
                } else {
                    onPass()
                }
            }
        }
    }

    private fun nextTurn() {
        do {
            turn = (turn + 1) % numPlayers
        } while (eliminated[turn])
        rolled = false
        pendingAction = false
        statusMsg = "${PLAYER_NAMES[turn]}'s Turn"
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun onRoll() {
        if (rolled || winner != -1) return
        if (session.isOnline && !session.isHost && turn != session.localId) return

        dice1 = Random.nextInt(1, 7)
        dice2 = Random.nextInt(1, 7)
        val rollSum = dice1 + dice2
        rolled = true

        if (inJail[turn]) {
            if (dice1 == dice2) {
                inJail[turn] = false
                statusMsg = "${PLAYER_NAMES[turn]} rolled doubles & escaped Jail!"
                movePlayer(rollSum)
            } else {
                statusMsg = "${PLAYER_NAMES[turn]} failed to roll doubles in Jail."
                nextTurn()
            }
            return
        }

        movePlayer(rollSum)
    }

    private fun movePlayer(steps: Int) {
        val oldPos = pos[turn]
        pos[turn] = (pos[turn] + steps) % 20
        if (pos[turn] < oldPos) {
            cash[turn] += 200
            statusMsg = "${PLAYER_NAMES[turn]} passed GO (+ $200)!"
        }

        landOnTile()
    }

    private fun landOnTile() {
        val p = pos[turn]
        val owner = propertyOwner[p]
        val price = TILE_PRICES[p]

        if (p == 0) {
            statusMsg = "${PLAYER_NAMES[turn]} landed on GO."
            finishActionOrNext()
        } else if (p == 9) {
            statusMsg = "${PLAYER_NAMES[turn]} is visiting Jail."
            finishActionOrNext()
        } else if (p == 4) {
            cash[turn] -= 100
            checkBankruptcy()
            statusMsg = "${PLAYER_NAMES[turn]} paid $100 Income Tax."
            finishActionOrNext()
        } else if (p == 18) {
            cash[turn] -= 150
            checkBankruptcy()
            statusMsg = "${PLAYER_NAMES[turn]} paid $150 Luxury Tax."
            finishActionOrNext()
        } else if (p == 2 || p == 16) {
            val bonus = Random.nextBoolean()
            if (bonus) {
                cash[turn] += 100
                statusMsg = "${PLAYER_NAMES[turn]} drew Chance: Won $100!"
            } else {
                cash[turn] -= 80
                statusMsg = "${PLAYER_NAMES[turn]} drew Chance: Fined $80."
                checkBankruptcy()
            }
            finishActionOrNext()
        } else if (p == 7) {
            cash[turn] += 150
            statusMsg = "${PLAYER_NAMES[turn]} drew Chest: Tax Refund $150!"
            finishActionOrNext()
        } else if (p == 13) {
            statusMsg = "${PLAYER_NAMES[turn]} is resting at Free Parking."
            finishActionOrNext()
        } else if (price > 0) {
            if (owner == -1) {
                if (cash[turn] >= price) {
                    if (turn == 0 || (!session.isOnline && turn == 0) || (session.isOnline && turn == session.localId)) {
                        pendingAction = true
                        statusMsg = "Buy ${TILE_NAMES[p]} for \$$price?"
                    } else {
                        if (cash[turn] >= price + 150) {
                            buyProperty(turn, p)
                        } else {
                            statusMsg = "${PLAYER_NAMES[turn]} passed on ${TILE_NAMES[p]}."
                            finishActionOrNext()
                        }
                    }
                } else {
                    statusMsg = "${PLAYER_NAMES[turn]} cannot afford ${TILE_NAMES[p]}."
                    finishActionOrNext()
                }
            } else if (owner == turn) {
                statusMsg = "${PLAYER_NAMES[turn]} landed on their own property."
                finishActionOrNext()
            } else {
                val rent = TILE_RENTS[p] + (propertyHouses[p] * 25)
                cash[turn] -= rent
                cash[owner] += rent
                statusMsg = "${PLAYER_NAMES[turn]} paid \$$rent rent to ${PLAYER_NAMES[owner]}."
                checkBankruptcy()
                finishActionOrNext()
            }
        } else {
            finishActionOrNext()
        }

        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    private fun buyProperty(player: Int, p: Int) {
        cash[player] -= TILE_PRICES[p]
        propertyOwner[p] = player
        statusMsg = "${PLAYER_NAMES[player]} bought ${TILE_NAMES[p]}!"
        finishActionOrNext()
    }

    private fun onBuy() {
        if (!pendingAction) return
        if (session.isOnline && !session.isHost && turn != session.localId) {
            session.sendToHost("a|buy")
            return
        }
        buyProperty(turn, pos[turn])
        pendingAction = false
    }

    private fun onPass() {
        if (!pendingAction) return
        if (session.isOnline && !session.isHost && turn != session.localId) {
            session.sendToHost("a|pass")
            return
        }
        statusMsg = "${PLAYER_NAMES[turn]} passed on property."
        pendingAction = false
        finishActionOrNext()
    }

    private fun finishActionOrNext() {
        pendingAction = false
        nextTurn()
    }

    private fun checkBankruptcy() {
        for (i in 0 until numPlayers) {
            if (!eliminated[i] && cash[i] < 0) {
                eliminated[i] = true
                statusMsg = "${PLAYER_NAMES[i]} went bankrupt!"
                for (p in 0 until 20) {
                    if (propertyOwner[p] == i) {
                        propertyOwner[p] = -1
                        propertyHouses[p] = 0
                    }
                }
            }
        }
    }

    private fun onRestart() {
        for (i in 0 until 4) {
            cash[i] = 1500
            pos[i] = 0
            inJail[i] = false
            eliminated[i] = false
        }
        for (p in 0 until 20) {
            propertyOwner[p] = -1
            propertyHouses[p] = 0
        }
        turn = 0
        dice1 = 1
        dice2 = 1
        rolled = false
        winner = -1
        pendingAction = false
        statusMsg = "New Game! Roll the dice."
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        val l = boardRect.left
        val t = boardRect.top
        val r = boardRect.right
        val b = boardRect.bottom
        val wSize = boardRect.width()
        val cellSize = wSize / 6f

        paint.style = Paint.Style.FILL
        paint.color = Ui.CARD
        Ui.roundRect(c, centerRect, Ui.dp(12f), Ui.CARD)

        Ui.textCenter(c, "AIR PROPERTY", centerRect.centerX(), centerRect.top + Ui.dp(24f), Ui.dp(16f), Ui.TEXT, true)
        Ui.textCenter(c, statusMsg, centerRect.centerX(), centerRect.top + Ui.dp(50f), Ui.dp(13f), Ui.ACCENT, false)

        if (winner == -1) {
            if (pendingAction && (turn == 0 || (!session.isOnline && turn == 0) || (session.isOnline && turn == session.localId))) {
                btnSet.clear()
                btnSet.add(buyBtn)
                btnSet.add(passBtn)
                btnSet.draw(c)
            } else if (!rolled && (turn == 0 || (!session.isOnline && turn == 0) || (session.isOnline && turn == session.localId))) {
                btnSet.clear()
                btnSet.add(rollBtn)
                btnSet.draw(c)
            } else {
                Ui.textCenter(c, "🎲 $dice1 - $dice2", centerRect.centerX(), centerRect.centerY() + Ui.dp(30f), Ui.dp(22f), Ui.TEXT, true)
            }
        } else {
            btnSet.clear()
            btnSet.add(restartBtn)
            btnSet.draw(c)
        }

        val pillW = Ui.dp(80f)
        val pillH = Ui.dp(28f)
        val startX = (width - numPlayers * (pillW + Ui.dp(8f))) / 2f
        for (i in 0 until numPlayers) {
            val px = startX + i * (pillW + Ui.dp(8f))
            val py = Ui.dp(16f)
            tileRect.set(px, py, px + pillW, py + pillH)
            Ui.roundRect(c, tileRect, Ui.dp(6f), if (turn == i && winner == -1) PLAYER_COLORS[i] else Ui.CARD2)
            val nameStr = if (eliminated[i]) "${PLAYER_NAMES[i]} (X)" else "${PLAYER_NAMES[i]}: \$${cash[i]}"
            Ui.textCenter(c, nameStr, tileRect.centerX(), tileRect.centerY(), Ui.dp(10f), Ui.TEXT, turn == i)
        }

        for (i in 0 until 20) {
            getTileRect(i, l, t, wSize, cellSize, tileRect)
            val owner = propertyOwner[i]
            val bgCol = if (owner != -1) PLAYER_COLORS[owner] else Ui.CARD
            Ui.roundRect(c, tileRect, Ui.dp(4f), bgCol)
            
            paint.style = Paint.Style.STROKE
            paint.color = TILE_COLORS[i]
            paint.strokeWidth = 3f
            c.drawRect(tileRect, paint)

            Ui.textCenter(c, TILE_NAMES[i], tileRect.centerX(), tileRect.centerY() - Ui.dp(6f), Ui.dp(9f), Ui.TEXT, true)
            val priceStr = if (TILE_PRICES[i] > 0) "\$${TILE_PRICES[i]}" else ""
            if (priceStr.isNotEmpty()) {
                Ui.textCenter(c, priceStr, tileRect.centerX(), tileRect.centerY() + Ui.dp(8f), Ui.dp(8f), Ui.MUTED, false)
            }
        }

        for (i in 0 until numPlayers) {
            if (eliminated[i]) continue
            val tp = pos[i]
            getTileRect(tp, l, t, wSize, cellSize, tileRect)
            val offset = (i - 1.5f) * Ui.dp(6f)
            val tkX = tileRect.centerX() + offset
            val tkY = tileRect.centerY() + Ui.dp(12f)
            paint.style = Paint.Style.FILL
            paint.color = PLAYER_COLORS[i]
            c.drawCircle(tkX, tkY, Ui.dp(7f), paint)
            paint.style = Paint.Style.STROKE
            paint.color = 0xFFFFFFFF.toInt()
            paint.strokeWidth = 2f
            c.drawCircle(tkX, tkY, Ui.dp(7f), paint)
        }

        backBtn.draw(c)
    }

    private fun getTileRect(index: Int, l: Float, t: Float, wSize: Float, cellSize: Float, out: RectF) {
        when {
            index in 0..5 -> {
                out.set(l + index * cellSize, t, l + (index + 1) * cellSize, t + cellSize)
            }
            index in 5..10 -> {
                val idx = index - 5
                out.set(l + 5 * cellSize, t + idx * cellSize, l + 6 * cellSize, t + (idx + 1) * cellSize)
            }
            index in 10..15 -> {
                val idx = index - 10
                out.set(l + (5 - idx) * cellSize, t + 5 * cellSize, l + (6 - idx) * cellSize, t + 6 * cellSize)
            }
            else -> {
                val idx = index - 15
                out.set(l, t + (5 - idx) * cellSize, l + cellSize, t + (6 - idx) * cellSize)
            }
        }
        out.inset(Ui.dp(2f), Ui.dp(2f))
    }

    private val touchSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (winner != -1) {
            touchSet.items.add(restartBtn)
            touchSet.onTouch(e, app)
            return true
        }
        if (touchSet.onTouch(e, app)) return true
        if (turn != 0 && session.isOnline) return true

        if (pendingAction) {
            if (btnSet.onTouch(e, app)) return true
        } else if (!rolled) {
            if (btnSet.onTouch(e, app)) return true
        }
        return true
    }

    override fun onNetMessage(from: Int, msg: String) {
        if (!session.isHost) {
            if (msg.startsWith("s|")) {
                parseState(msg.substring(2))
                invalidate()
            }
        } else {
            if (msg.startsWith("a|")) {
                val action = msg.substring(2)
                if (from == turn) {
                    if (action == "roll" && !rolled) {
                        onRoll()
                    } else if (action == "buy" && pendingAction) {
                        onBuy()
                    } else if (action == "pass" && pendingAction) {
                        onPass()
                    }
                }
            }
        }
    }

    private fun broadcastState() {
        val sb = StringBuilder("s|")
        sb.append(turn).append(",")
        sb.append(dice1).append(",")
        sb.append(dice2).append(",")
        sb.append(rolled).append(",")
        sb.append(winner).append(",")
        sb.append(statusMsg).append(",")
        for (i in 0 until 4) sb.append(cash[i]).append(",")
        for (i in 0 until 4) sb.append(pos[i]).append(",")
        for (i in 0 until 20) sb.append(propertyOwner[i]).append(",")
        for (i in 0 until 4) sb.append(if (eliminated[i]) 1 else 0).append(",")
        session.broadcast(sb.toString())
    }

    private fun parseState(data: String) {
        val parts = data.split(",")
        if (parts.size < 54) return
        turn = parts[0].toInt()
        dice1 = parts[1].toInt()
        dice2 = parts[2].toInt()
        rolled = parts[3].toBoolean()
        winner = parts[4].toInt()
        statusMsg = parts[5]
        var idx = 6
        for (i in 0 until 4) cash[i] = parts[idx++].toInt()
        for (i in 0 until 4) pos[i] = parts[idx++].toInt()
        for (i in 0 until 20) propertyOwner[i] = parts[idx++].toInt()
        for (i in 0 until 4) eliminated[i] = parts[idx++].toInt() == 1
    }
}
