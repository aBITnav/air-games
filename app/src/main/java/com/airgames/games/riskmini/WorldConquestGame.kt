// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.riskmini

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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class WorldConquestGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "riskmini",
            name = "World Conquest",
            tagline = "Command armies & conquer all",
            color = 0xFF2A9D8F.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Board"
        ) { app, session -> WorldConquestGame(app, session) }

        const val PHASE_REINFORCE = 0
        const val PHASE_ATTACK = 1
        const val PHASE_FORTIFY = 2

        val PLAYER_COLORS = intArrayOf(
            0xFFE63946.toInt(), // Red
            0xFF457B9D.toInt(), // Blue
            0xFF2A9D8F.toInt(), // Teal
            0xFFE9C46A.toInt()  // Yellow
        )
        val PLAYER_NAMES = arrayOf("Red", "Blue", "Teal", "Yellow")
    }

    // 12 regions: NA, SA, EU, AF, AS, AU, AR, ME, IN, JP, AN, GL
    class Region(
        val id: Int,
        val code: String,
        val name: String,
        val x: Float, // relative coords 0..1000
        val y: Float,
        val neighbors: IntArray
    )

    private val regions = arrayOf(
        Region(0, "NA", "North America", 180f, 280f, intArrayOf(1, 11)), // SA, GL
        Region(1, "SA", "South America", 260f, 620f, intArrayOf(0, 3)), // NA, AF
        Region(2, "EU", "Europe", 500f, 260f, intArrayOf(3, 4, 7)), // AF, AS, ME
        Region(3, "AF", "Africa", 520f, 520f, intArrayOf(1, 2, 7, 10)), // SA, EU, ME, AN
        Region(4, "AS", "Asia", 720f, 240f, intArrayOf(2, 5, 8, 9)), // EU, AU, IN, JP
        Region(5, "AU", "Australia", 860f, 640f, intArrayOf(4, 8)), // AS, IN
        Region(6, "AR", "Arctic", 500f, 100f, intArrayOf(2, 4, 11)), // EU, AS, GL
        Region(7, "ME", "Middle East", 620f, 360f, intArrayOf(2, 3, 4, 8)), // EU, AF, AS, IN
        Region(8, "IN", "India", 760f, 440f, intArrayOf(4, 5, 7)), // AS, AU, ME
        Region(9, "JP", "Japan", 880f, 280f, intArrayOf(4)), // AS
        Region(10, "AN", "Antarctica", 520f, 850f, intArrayOf(1, 3, 5)), // SA, AF, AU
        Region(11, "GL", "Greenland", 360f, 160f, intArrayOf(0, 6)) // NA, AR
    )

    // Game state
    private val owner = IntArray(12) { -1 }
    private val troops = IntArray(12) { 1 }

    private var phase = PHASE_REINFORCE
    private var currentPlayer = 0
    private var numPlayers = 2
    private var selectedRegion = -1
    private var targetRegion = -1
    private var reinforcePool = 0
    private var winner = -1 // -1 active, 0..3 winner, 4 draw

    // Battle animation / status
    private var battleMessage = ""
    private var battleTimer = 0f

    // UI & Touch
    private val buttons = ButtonSet()
    private val regionRects = Array(12) { RectF() }
    private val boardRect = RectF()

    // Paints
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val boardBgPaint = Paint().apply { color = 0xFF1E293B.toInt(); style = Paint.Style.FILL }
    private val routePaint = Paint().apply {
        color = 0x55FFFFFF.toInt()
        strokeWidth = Ui.dp(2f)
        style = Paint.Style.STROKE
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(Ui.dp(6f), Ui.dp(4f)), 0f)
        isAntiAlias = true
    }
    private val regionFill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val regionStroke = Paint().apply { strokeWidth = Ui.dp(2.5f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val textPaint = Paint().apply { color = Ui.TEXT; isAntiAlias = true }

    init {
        numPlayers = if (session.isOnline) max(2, session.players.size) else 3
        resetGame()
        setupUI()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })
    }

    private fun resetGame() {
        winner = -1
        currentPlayer = 0
        phase = PHASE_REINFORCE
        selectedRegion = -1
        targetRegion = -1
        battleMessage = "Game started! Reinforce your territories."

        // Distribute 12 regions evenly among players
        val shuffled = (0..11).toMutableList().shuffled(Random(System.currentTimeMillis()))
        for (i in 0..11) {
            val p = i % numPlayers
            val reg = shuffled[i]
            owner[reg] = p
            troops[reg] = 2 // 2 starting troops per region
        }
        computeReinforcements()
    }

    private fun computeReinforcements() {
        var count = 0
        for (i in 0..11) {
            if (owner[i] == currentPlayer) count++
        }
        reinforcePool = max(3, count / 2)
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        boardRect.set(Ui.dp(12f), Ui.dp(70f), w - Ui.dp(12f), h - Ui.dp(110f))
    }

    override fun update(dt: Float) {
        if (battleTimer > 0f) {
            battleTimer -= dt
        }

        // Handle AI turns in single player mode
        if (!session.isOnline && winner == -1 && currentPlayer != 0) {
            executeAITurn()
        }
    }

    private fun executeAITurn() {
        // AI reinforces
        while (reinforcePool > 0) {
            val myRegions = (0..11).filter { owner[it] == currentPlayer }
            if (myRegions.isEmpty()) break
            val target = myRegions.random()
            troops[target]++
            reinforcePool--
        }

        // AI attacks if possible
        val myRegions = (0..11).filter { owner[it] == currentPlayer && troops[it] > 2 }
        if (myRegions.isNotEmpty()) {
            val attacker = myRegions.random()
            val enemyNeighbors = regions[attacker].neighbors.filter { owner[it] != currentPlayer }
            if (enemyNeighbors.isNotEmpty()) {
                val defender = enemyNeighbors.random()
                resolveBattle(attacker, defender)
            }
        }

        // End AI turn
        advanceTurn()
    }

    private fun advanceTurn() {
        selectedRegion = -1
        targetRegion = -1
        currentPlayer = (currentPlayer + 1) % numPlayers

        var hasRegions = false
        for (i in 0..11) {
            if (owner[i] == currentPlayer) hasRegions = true
        }

        if (!hasRegions) {
            currentPlayer = (currentPlayer + 1) % numPlayers
        }

        phase = PHASE_REINFORCE
        computeReinforcements()
        checkWinCondition()
    }

    private fun checkWinCondition() {
        val firstOwner = owner[0]
        var allSame = true
        for (i in 1..11) {
            if (owner[i] != firstOwner) {
                allSame = false
                break
            }
        }
        if (allSame) {
            winner = firstOwner
            battleMessage = "${PLAYER_NAMES[winner]} conquered the world!"
        }
    }

    override fun draw(c: Canvas) {
        c.drawPaint(bgPaint)

        // Draw Map Board background
        Ui.roundRect(c, boardRect, Ui.dp(16f), 0xFF1E293B.toInt())

        // Draw routes (connections)
        val w = boardRect.width()
        val h = boardRect.height()
        val bx = boardRect.left
        val by = boardRect.top

        for (r in regions) {
            val x1 = bx + r.x * w / 1000f
            val y1 = by + r.y * h / 1000f
            for (nId in r.neighbors) {
                if (nId > r.id) {
                    val n = regions[nId]
                    val x2 = bx + n.x * w / 1000f
                    val y2 = by + n.y * h / 1000f
                    c.drawLine(x1, y1, x2, y2, routePaint)
                }
            }
        }

        // Draw regions
        val nodeRadius = Ui.dp(24f)
        for (i in 0..11) {
            val r = regions[i]
            val cx = bx + r.x * w / 1000f
            val cy = by + r.y * h / 1000f
            regionRects[i].set(cx - nodeRadius, cy - nodeRadius, cx + nodeRadius, cy + nodeRadius)

            val pOwner = owner[i]
            val color = if (pOwner >= 0) PLAYER_COLORS[pOwner] else 0xFF555555.toInt()
            regionFill.color = color
            regionStroke.color = if (selectedRegion == i) 0xFFFFEE56.toInt() else if (targetRegion == i) 0xFF4ADE80.toInt() else 0xFFFFFFFF.toInt()

            c.drawCircle(cx, cy, nodeRadius, regionFill)
            c.drawCircle(cx, cy, nodeRadius, regionStroke)

            Ui.textCenter(c, r.code, cx, cy - Ui.dp(4f), 12f, 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, "${troops[i]}", cx, cy + Ui.dp(10f), 11f, 0xFFFFFFFF.toInt(), true)
        }

        // Draw Top HUD bar
        val hudTop = Ui.dp(12f)
        val pColor = PLAYER_COLORS[currentPlayer]
        Ui.textLeft(c, "Turn: ${PLAYER_NAMES[currentPlayer]} (${if (phase == PHASE_REINFORCE) "Reinforce: $reinforcePool" else "Attack"})", Ui.dp(70f), hudTop + Ui.dp(20f), 14f, pColor, true)

        // Draw Bottom Status / Controls bar
        val bottomY = boardRect.bottom + Ui.dp(16f)
        Ui.textWrapped(c, battleMessage, Ui.dp(16f), bottomY, width - Ui.dp(32f), 13f, Ui.TEXT)

        // Action buttons at bottom
        val btnY = height - Ui.dp(56f)
        val btnW = (width - Ui.dp(48f)) / 2f

        if (winner == -1 && (currentPlayer == 0 || session.isOnline)) {
            val actionLabel = if (phase == PHASE_REINFORCE) "End Reinforce ➔ Attack" else "End Turn"
            c.drawRect(Ui.dp(16f), btnY, Ui.dp(16f) + btnW, btnY + Ui.dp(44f), regionFill.apply { color = 0xFF2A9D8F.toInt() })
            Ui.textCenter(c, actionLabel, Ui.dp(16f) + btnW / 2f, btnY + Ui.dp(22f), 13f, 0xFFFFFFFF.toInt(), true)

            if (phase == PHASE_ATTACK) {
                c.drawRect(Ui.dp(24f) + btnW, btnY, width - Ui.dp(16f), btnY + Ui.dp(44f), regionFill.apply { color = 0xFFE74C3C.toInt() })
                Ui.textCenter(c, "Pass Turn", Ui.dp(24f) + btnW + btnW / 2f, btnY + Ui.dp(22f), 13f, 0xFFFFFFFF.toInt(), true)
            }
        } else if (winner != -1) {
            c.drawRect(Ui.dp(16f), btnY, width - Ui.dp(16f), btnY + Ui.dp(44f), regionFill.apply { color = 0xFF2A9D8F.toInt() })
            Ui.textCenter(c, "Play Again", width / 2f, btnY + Ui.dp(22f), 15f, 0xFFFFFFFF.toInt(), true)
        }

        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            val btnY = height - Ui.dp(56f)
            val btnW = (width - Ui.dp(48f)) / 2f

            if (y >= btnY && y <= btnY + Ui.dp(44f)) {
                if (winner != -1) {
                    resetGame()
                    broadcastAction("restart")
                    return true
                }
                if (currentPlayer == 0 || session.isOnline) {
                    if (x >= Ui.dp(16f) && x <= Ui.dp(16f) + btnW) {
                        if (phase == PHASE_REINFORCE && reinforcePool == 0) {
                            phase = PHASE_ATTACK
                            battleMessage = "Select your territory, then tap enemy neighbor to attack!"
                            broadcastAction("phase")
                        } else if (phase == PHASE_ATTACK) {
                            advanceTurn()
                            broadcastAction("end")
                        }
                    } else if (phase == PHASE_ATTACK && x >= Ui.dp(24f) + btnW && x <= width - Ui.dp(16f)) {
                        advanceTurn()
                        broadcastAction("end")
                    }
                }
                return true
            }

            if (winner == -1 && (currentPlayer == 0 || session.isOnline)) {
                for (i in 0..11) {
                    val rRect = regionRects[i]
                    val cx = rRect.centerX()
                    val cy = rRect.centerY()
                    val dx = x - cx
                    val dy = y - cy
                    if (dx * dx + dy * dy <= Ui.dp(28f) * Ui.dp(28f)) {
                        handleRegionTap(i)
                        broadcastAction("tap|$i")
                        return true
                    }
                }
            }
        }
        return true
    }

    private fun handleRegionTap(r: Int) {
        if (phase == PHASE_REINFORCE) {
            if (owner[r] == currentPlayer && reinforcePool > 0) {
                troops[r]++
                reinforcePool--
                battleMessage = "Reinforced ${regions[r].name}. Pool left: $reinforcePool"
            }
        } else if (phase == PHASE_ATTACK) {
            if (selectedRegion == -1) {
                if (owner[r] == currentPlayer && troops[r] > 1) {
                    selectedRegion = r
                    battleMessage = "Selected ${regions[r].name}. Choose adjacent enemy to attack."
                } else {
                    battleMessage = "Must select your own region with > 1 troop!"
                }
            } else {
                if (r == selectedRegion) {
                    selectedRegion = -1
                    battleMessage = "Deselected region."
                } else if (owner[r] == currentPlayer) {
                    selectedRegion = r
                    battleMessage = "Switched selection to ${regions[r].name}."
                } else {
                    val isNeighbor = regions[selectedRegion].neighbors.contains(r)
                    if (isNeighbor) {
                        resolveBattle(selectedRegion, r)
                        selectedRegion = -1
                    } else {
                        battleMessage = "Not connected to selected region!"
                    }
                }
            }
        }
    }

    private fun resolveBattle(attacker: Int, defender: Int) {
        val atkTroops = troops[attacker]
        val defTroops = troops[defender]
        val atkRoll = Random.nextInt(1, 7) + min(3, atkTroops - 1)
        val defRoll = Random.nextInt(1, 7) + defTroops

        if (atkRoll > defRoll) {
            owner[defender] = owner[attacker]
            troops[defender] = atkTroops - 1
            troops[attacker] = 1
            battleMessage = "Victory! Captured ${regions[defender].name} (Roll: $atkRoll vs $defRoll)"
            checkWinCondition()
        } else {
            troops[attacker] = max(1, atkTroops - 1)
            battleMessage = "Attack repelled at ${regions[defender].name}! (Roll: $atkRoll vs $defRoll)"
        }
    }

    private fun broadcastAction(action: String) {
        if (session.isOnline) {
            session.broadcast("a|$action")
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.size >= 2 && parts[0] == "a") {
            val cmd = parts[1]
            if (cmd == "tap" && parts.size >= 3) {
                val r = parts[2].toIntOrNull() ?: return
                handleRegionTap(r)
            } else if (cmd == "phase") {
                if (phase == PHASE_REINFORCE) phase = PHASE_ATTACK
            } else if (cmd == "end") {
                advanceTurn()
            } else if (cmd == "restart") {
                resetGame()
            }
        }
    }
}
