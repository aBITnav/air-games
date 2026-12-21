// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.monopoly

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.CameraRig
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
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
    private val seatPlayerIds = IntArray(4) { idx ->
        if (session.isOnline) session.players.getOrNull(idx)?.id ?: idx else idx
    }
    private val isBot = BooleanArray(4) { idx ->
        if (session.isOnline) idx >= session.players.size else idx > 0
    }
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
    private val popupRect = RectF()
    private val centerRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val floatingText = FloatingTextPool(24)
    private val cameraRig = CameraRig(baseFov = 60f, maxOffset = 18f, maxRotDeg = 0f)
    private val hitStop = HitStop()
    private val diceSpring = SpringValue(1f, stiffness = 320f, damping = 15f)
    private val tokenHopSpring = SpringValue(0f, stiffness = 340f, damping = 16f)
    private var runStartMs = System.currentTimeMillis()
    private var resultRecorded = false

    init {
        SoundEngine.setMood(SoundEngine.Mood.CHILL)
        SoundEngine.setIntensity(0.40f)
        startLoop()
    }

    override fun onDestroy() {
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        super.onDestroy()
    }

    private fun spawnTilePopup(tileIdx: Int, text: String, color: Int, scale: Float = 1.15f) {
        val wSize = boardRect.width()
        if (wSize <= 0f) return
        getTileRect(tileIdx, boardRect.left, boardRect.top, wSize, wSize / 6f, popupRect)
        floatingText.spawn(popupRect.centerX(), popupRect.centerY() - Ui.dp(8f), text, color, scale, 0.95f)
    }

    private fun shouldBotBuy(botId: Int, tileIdx: Int): Boolean {
        val price = TILE_PRICES[tileIdx]
        if (price <= 0 || cash[botId] < price || propertyOwner[tileIdx] != -1) return false
        val iq = Progression.botIQ
        val reserve = ((1f - iq) * 260f + 40f).toInt()
        if (cash[botId] < price + reserve) return false
        if (iq < 0.5f && Random.nextFloat() > 0.65f) return false
        var sameColor = false
        val targetCol = TILE_COLORS[tileIdx]
        for (k in 0 until 20) {
            if (k != tileIdx && propertyOwner[k] == botId && TILE_COLORS[k] == targetCol) {
                sameColor = true
                break
            }
        }
        return sameColor || iq >= 0.6f || TILE_RENTS[tileIdx] >= 25 || cash[botId] >= price + reserve + 80
    }

    private var pillW = Ui.dp(80f)
    private var pillH = Ui.dp(28f)
    private var pillGap = Ui.dp(8f)
    private var pillStartX = Ui.dp(62f)
    private var pillY = Ui.dp(14f)

    private fun seatForPlayerId(playerId: Int): Int {
        if (!session.isOnline) return 0
        for (i in 0 until numPlayers) {
            if (seatPlayerIds[i] == playerId) return i
        }
        return playerId
    }

    private fun localSeat(): Int = if (session.isOnline) seatForPlayerId(session.localId) else 0

    private fun isLocalTurn(): Boolean = if (session.isOnline) turn == localSeat() else turn == 0

    override fun onPlayerLeft(id: Int) {
        val seat = seatForPlayerId(id)
        if (seat in 0 until numPlayers) {
            isBot[seat] = true
            if (session.isHost && winner == -1) {
                statusMsg = "${PLAYER_NAMES[seat]} left (Bot takes over)"
                broadcastState()
            }
            invalidate()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        val leftMin = backBtn.rect.right + Ui.dp(8f)
        val availPillW = (w - leftMin - Ui.dp(10f)).coerceAtLeast(Ui.dp(120f))
        pillGap = Ui.dp(5f)
        pillW = minOf(Ui.dp(84f), (availPillW - pillGap * (numPlayers - 1)) / numPlayers.toFloat())
        pillH = Ui.dp(28f)
        val totalPillsW = numPlayers * pillW + (numPlayers - 1) * pillGap
        pillStartX = maxOf(leftMin, (w - totalPillsW) / 2f)
        pillY = Ui.dp(18f)

        val margin = Ui.dp(12f)
        val topArea = maxOf(backBtn.rect.bottom, pillY + pillH) + Ui.dp(8f)
        val bottomArea = if (w > h) Ui.dp(10f) else Ui.dp(24f)
        val boardSize = min(w - margin * 2f, h - topArea - bottomArea).coerceAtLeast(Ui.dp(180f))
        val left = (w - boardSize) / 2f
        val top = topArea + ((h - topArea - bottomArea - boardSize) / 2f).coerceAtLeast(0f)
        boardRect.set(left, top, left + boardSize, top + boardSize)
        centerRect.set(
            boardRect.left + boardSize * 0.22f,
            boardRect.top + boardSize * 0.22f,
            boardRect.right - boardSize * 0.22f,
            boardRect.bottom - boardSize * 0.22f
        )

        val cw = centerRect.width()
        val ch = centerRect.height()
        val pad = cw * 0.08f
        val btnGap = Ui.dp(6f)
        val btnH = minOf(Ui.dp(42f), ch * 0.28f).coerceAtLeast(Ui.dp(28f))
        val singleBtnW = minOf(cw - pad * 2f, Ui.dp(136f))
        val pairBtnW = ((cw - pad * 2f - btnGap) * 0.5f).coerceAtMost(Ui.dp(110f))
        val cx = centerRect.centerX()
        val btnBottom = centerRect.bottom - pad
        val btnTop = maxOf(centerRect.centerY() + Ui.dp(2f), btnBottom - btnH)

        buyBtn.label = if (pairBtnW < Ui.dp(92f)) "BUY" else "BUY PROPERTY"
        val singleTs = minOf(Ui.dp(15f), btnH * 0.42f)
        val pairTs = minOf(Ui.dp(14f), btnH * 0.40f, pairBtnW * 0.22f)
        rollBtn.textSize = singleTs
        restartBtn.textSize = singleTs
        buyBtn.textSize = pairTs
        passBtn.textSize = pairTs

        rollBtn.rect.set(cx - singleBtnW / 2f, btnTop, cx + singleBtnW / 2f, btnTop + btnH)
        buyBtn.rect.set(cx - btnGap * 0.5f - pairBtnW, btnTop, cx - btnGap * 0.5f, btnTop + btnH)
        passBtn.rect.set(cx + btnGap * 0.5f, btnTop, cx + btnGap * 0.5f + pairBtnW, btnTop + btnH)
        restartBtn.rect.set(cx - singleBtnW / 2f, btnTop, cx + singleBtnW / 2f, btnTop + btnH)
    }

    override fun update(dt: Float) {
        cameraRig.update(dt)
        floatingText.update(dt)
        diceSpring.update(dt)
        tokenHopSpring.update(dt)
        if (hitStop.update(dt)) return

        if (winner != -1) {
            if (!resultRecorded) recordMatchEnd()
            return
        }

        var activeCount = 0
        var lastActive = 0
        for (i in 0 until numPlayers) {
            if (!eliminated[i]) {
                activeCount++
                lastActive = i
            }
        }
        val tension = ((numPlayers - activeCount).toFloat() / (numPlayers - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
        SoundEngine.setIntensity(0.40f + tension * 0.50f)

        if (activeCount <= 1) {
            winner = lastActive
            statusMsg = "${PLAYER_NAMES[winner]} Wins!"
            recordMatchEnd()
            if (session.isOnline && session.isHost) {
                broadcastState()
            }
            return
        }

        if (eliminated[turn]) {
            nextTurn()
            return
        }

        val isHostOrSp = !session.isOnline || session.isHost
        val thinkDelay = (0.85f - Progression.botIQ * 0.35f).coerceIn(0.35f, 0.90f)
        if (isHostOrSp && isBot[turn] && !rolled && !pendingAction) {
            botTimer += dt
            if (botTimer > thinkDelay) {
                botTimer = 0f
                onRoll()
            }
        } else if (isHostOrSp && isBot[turn] && pendingAction) {
            botTimer += dt
            if (botTimer > thinkDelay) {
                botTimer = 0f
                if (shouldBotBuy(turn, pos[turn])) {
                    onBuy()
                } else {
                    onPass()
                }
            }
        }
    }

    private fun recordMatchEnd() {
        if (resultRecorded || winner == -1) return
        resultRecorded = true
        val localId = localSeat()
        val won = winner == localId
        var owned = 0
        for (p in 0 until 20) if (propertyOwner[p] == localId) owned++
        val finalScore = cash[localId].coerceAtLeast(0) + owned * 100 + if (won) 500 else 0
        val durationSec = ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L)
        GameStats.recordResult(INFO.id, finalScore, won, durationSec, Progression.difficulty, category = INFO.category)
        Progression.awardGame(finalScore, bonusCoins = if (won) 20 else 4)
        if (won) {
            SoundEngine.win()
            SoundEngine.cheer()
            cameraRig.addTrauma(0.55f)
        } else {
            SoundEngine.lose()
        }
        SoundEngine.haptic(app, heavy = won)
        if (centerRect.width() > 0f) {
            floatingText.spawn(
                centerRect.centerX(),
                centerRect.centerY() - Ui.dp(16f),
                if (won) "VICTORY!" else "${PLAYER_NAMES[winner]} WINS!",
                PLAYER_COLORS[winner],
                1.45f,
                1.3f
            )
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
        if (session.isOnline && !session.isHost) {
            if (turn == localSeat()) session.sendToHost("a|roll")
            return
        }
        if (session.isOnline && isBot[turn] && turn == localSeat()) return

        dice1 = Random.nextInt(1, 7)
        dice2 = Random.nextInt(1, 7)
        val rollSum = dice1 + dice2
        rolled = true
        diceSpring.value = 1.45f
        diceSpring.target = 1f
        tokenHopSpring.value = 1f
        tokenHopSpring.target = 0f
        SoundEngine.diceClack()
        SoundEngine.haptic(app, heavy = false)

        if (inJail[turn]) {
            if (dice1 == dice2) {
                inJail[turn] = false
                statusMsg = "${PLAYER_NAMES[turn]} rolled doubles & escaped Jail!"
                SoundEngine.perfect(2)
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
            SoundEngine.clink()
            SoundEngine.cheer()
            spawnTilePopup(0, "GO +\$200", 0xFF2EB872.toInt(), 1.25f)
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
            SoundEngine.hit()
            cameraRig.addTrauma(0.32f)
            spawnTilePopup(p, "-\$100 TAX", 0xFFFF595E.toInt(), 1.15f)
            checkBankruptcy()
            statusMsg = "${PLAYER_NAMES[turn]} paid $100 Income Tax."
            finishActionOrNext()
        } else if (p == 18) {
            cash[turn] -= 150
            SoundEngine.hit()
            cameraRig.addTrauma(0.38f)
            spawnTilePopup(p, "-\$150 TAX", 0xFFFF595E.toInt(), 1.2f)
            checkBankruptcy()
            statusMsg = "${PLAYER_NAMES[turn]} paid $150 Luxury Tax."
            finishActionOrNext()
        } else if (p == 2 || p == 16) {
            val bonus = Random.nextBoolean()
            SoundEngine.cardSnap()
            if (bonus) {
                cash[turn] += 100
                SoundEngine.clink()
                spawnTilePopup(p, "+\$100", 0xFF2EB872.toInt(), 1.2f)
                statusMsg = "${PLAYER_NAMES[turn]} drew Chance: Won $100!"
            } else {
                cash[turn] -= 80
                SoundEngine.hit()
                cameraRig.addTrauma(0.28f)
                spawnTilePopup(p, "-\$80", 0xFFFF595E.toInt(), 1.15f)
                statusMsg = "${PLAYER_NAMES[turn]} drew Chance: Fined $80."
                checkBankruptcy()
            }
            finishActionOrNext()
        } else if (p == 7) {
            cash[turn] += 150
            SoundEngine.cardSnap()
            SoundEngine.clink()
            spawnTilePopup(p, "+\$150", 0xFF2EB872.toInt(), 1.25f)
            statusMsg = "${PLAYER_NAMES[turn]} drew Chest: Tax Refund $150!"
            finishActionOrNext()
        } else if (p == 13) {
            statusMsg = "${PLAYER_NAMES[turn]} is resting at Free Parking."
            finishActionOrNext()
        } else if (price > 0) {
            if (owner == -1) {
                if (cash[turn] >= price) {
                    if (!isBot[turn]) {
                        pendingAction = true
                        SoundEngine.cardSnap()
                        statusMsg = "Buy ${TILE_NAMES[p]} for \$$price?"
                    } else {
                        if (shouldBotBuy(turn, p)) {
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
                SoundEngine.clink()
                cameraRig.addTrauma(0.45f)
                hitStop.trigger(0.045f)
                SoundEngine.haptic(app, heavy = rent >= 30)
                spawnTilePopup(p, "RENT \$$rent", 0xFFFFBE0B.toInt(), 1.25f)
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
        SoundEngine.cardSnap()
        SoundEngine.clink()
        hitStop.trigger(0.035f)
        SoundEngine.haptic(app, heavy = false)
        spawnTilePopup(p, "BOUGHT!", PLAYER_COLORS[player], 1.25f)
        statusMsg = "${PLAYER_NAMES[player]} bought ${TILE_NAMES[p]}!"
        finishActionOrNext()
    }

    private fun onBuy() {
        if (!pendingAction) return
        if (session.isOnline && !session.isHost) {
            if (turn == localSeat()) session.sendToHost("a|buy")
            return
        }
        buyProperty(turn, pos[turn])
        pendingAction = false
    }

    private fun onPass() {
        if (!pendingAction) return
        if (session.isOnline && !session.isHost) {
            if (turn == localSeat()) session.sendToHost("a|pass")
            return
        }
        SoundEngine.cardSnap()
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
                SoundEngine.explode()
                cameraRig.addTrauma(0.85f)
                hitStop.trigger(0.08f)
                SoundEngine.haptic(app, heavy = true)
                spawnTilePopup(pos[i], "BANKRUPT!", 0xFFFF006E.toInt(), 1.4f)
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
        resultRecorded = false
        runStartMs = System.currentTimeMillis()
        floatingText.clear()
        cameraRig.reset()
        hitStop.reset()
        diceSpring.snap(1f)
        tokenHopSpring.snap(0f)
        SoundEngine.setIntensity(0.40f)
        statusMsg = "New Game! Roll the dice."
        if (session.isOnline && session.isHost) {
            broadcastState()
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        c.save()
        c.translate(cameraRig.offsetX, cameraRig.offsetY)

        val l = boardRect.left
        val t = boardRect.top
        val wSize = boardRect.width()
        val cellSize = wSize / 6f

        paint.style = Paint.Style.FILL
        paint.color = Ui.CARD
        Ui.roundRect(c, centerRect, Ui.dp(12f), Ui.CARD)

        val cw = centerRect.width()
        val ch = centerRect.height()
        Ui.textCenter(c, "AIR PROPERTY", centerRect.centerX(), centerRect.top + minOf(Ui.dp(22f), ch * 0.16f), minOf(Ui.dp(16f), cw * 0.09f), Ui.TEXT, true)
        Ui.textCenter(c, statusMsg, centerRect.centerX(), centerRect.top + minOf(Ui.dp(46f), ch * 0.34f), minOf(Ui.dp(13f), cw * 0.068f), Ui.ACCENT, false)

        if (winner == -1) {
            if (pendingAction && isLocalTurn()) {
                btnSet.clear()
                btnSet.add(buyBtn)
                btnSet.add(passBtn)
                btnSet.draw(c)
            } else if (!rolled && isLocalTurn()) {
                btnSet.clear()
                btnSet.add(rollBtn)
                btnSet.draw(c)
            } else {
                Ui.textCenter(c, "🎲 $dice1 - $dice2", centerRect.centerX(), centerRect.centerY() + Ui.dp(24f), minOf(Ui.dp(22f), ch * 0.16f) * diceSpring.value.coerceIn(0.8f, 1.5f), Ui.TEXT, true)
            }
        } else if (!session.isOnline || session.isHost) {
            btnSet.clear()
            btnSet.add(restartBtn)
            btnSet.draw(c)
        } else {
            Ui.textCenter(c, "Wait for Host...", centerRect.centerX(), centerRect.centerY() + Ui.dp(24f), minOf(Ui.dp(14f), cw * 0.08f), Ui.MUTED, false)
        }

        val pillTs = minOf(Ui.dp(10f), pillW * 0.145f)
        for (i in 0 until numPlayers) {
            val px = pillStartX + i * (pillW + pillGap)
            tileRect.set(px, pillY, px + pillW, pillY + pillH)
            Ui.roundRect(c, tileRect, Ui.dp(6f), if (turn == i && winner == -1) PLAYER_COLORS[i] else Ui.CARD2)
            val nameStr = if (eliminated[i]) "${PLAYER_NAMES[i]} (X)" else "${PLAYER_NAMES[i]}: \$${cash[i]}"
            Ui.textCenter(c, nameStr, tileRect.centerX(), tileRect.centerY(), pillTs, Ui.TEXT, turn == i)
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
            val hopY = if (i == turn && winner == -1) -tokenHopSpring.value * Ui.dp(12f) else 0f
            val tkX = tileRect.centerX() + offset
            val tkY = tileRect.centerY() + Ui.dp(12f) + hopY
            paint.style = Paint.Style.FILL
            paint.color = PLAYER_COLORS[i]
            c.drawCircle(tkX, tkY, Ui.dp(7f), paint)
            paint.style = Paint.Style.STROKE
            paint.color = 0xFFFFFFFF.toInt()
            paint.strokeWidth = 2f
            c.drawCircle(tkX, tkY, Ui.dp(7f), paint)
        }

        floatingText.draw(c, Ui.dp(16f))
        c.restore()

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
            if (!session.isOnline || session.isHost) touchSet.items.add(restartBtn)
            touchSet.onTouch(e, app)
            return true
        }
        if (touchSet.onTouch(e, app)) return true
        if (session.isOnline && turn != localSeat()) return true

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
                if (seatForPlayerId(from) == turn) {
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
        sb.append(if (pendingAction) 1 else 0)
        session.broadcast(sb.toString())
    }

    private fun parseState(data: String) {
        val parts = data.split(",")
        if (parts.size < 38) return
        val prevWinner = winner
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
        pendingAction = if (idx < parts.size && parts[idx].isNotEmpty()) {
            parts[idx] == "1"
        } else {
            rolled && winner == -1 && statusMsg.startsWith("Buy ")
        }
        if (prevWinner != -1 && winner == -1) {
            resultRecorded = false
            runStartMs = System.currentTimeMillis()
            floatingText.clear()
        }
    }
}
