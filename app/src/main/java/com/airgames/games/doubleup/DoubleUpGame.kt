// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.doubleup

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
import kotlin.math.*
import kotlin.random.Random

class DoubleUpGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "doubleup",
            name = "Double Up!",
            tagline = "Drop, merge & make themes",
            color = 0xFFFF9F1C.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "Viral"
        ) { app, session -> DoubleUpGame(app, session) }

        // Themes
        val THEME_NAMES = arrayOf(
            "Numbers", "Space", "Fruits", "Animals", "Gems",
            "Ocean", "Vehicles", "Weather", "Sports", "Food"
        )
        
        val THEME_ICONS = arrayOf(
            arrayOf("2", "4", "8", "16", "32", "64", "128", "256", "512", "1K", "2K"),
            arrayOf("Dust", "Rock", "Moon", "Mars", "Earth", "Neptune", "Saturn", "Jupiter", "Sun", "Nova", "Galaxy"),
            arrayOf("Seed", "Berry", "Plum", "Kiwi", "Lime", "Peach", "Apple", "Orange", "Melon", "Pine", "Crown"),
            arrayOf("Ant", "Bug", "Frog", "Mouse", "Chick", "Cat", "Dog", "Fox", "Bear", "Lion", "Dragon"),
            arrayOf("Flint", "Coal", "Quartz", "Jade", "Amber", "Opal", "Topaz", "Ruby", "Sapphire", "Diamond", "Star"),
            arrayOf("Drop", "Shell", "Crab", "Shrimp", "Clown", "Tuna", "Squid", "Ray", "Shark", "Orca", "Whale"),
            arrayOf("Skate", "Bike", "Kart", "Scooter", "Car", "Van", "Bus", "Train", "Jet", "Rocket", "UFO"),
            arrayOf("Mist", "Dew", "Rain", "Breeze", "Cloud", "Hail", "Frost", "Gale", "Bolt", "Storm", "Aurora"),
            arrayOf("Ping", "Golf", "Tennis", "Base", "Puck", "Volley", "Bowl", "Foot", "Basket", "Trophy", "Legend"),
            arrayOf("Crumb", "Fry", "Taco", "Donut", "Slice", "Burger", "Ramen", "Sushi", "Cake", "Feast", "Chef")
        )

        val TIER_COLORS = intArrayOf(
            0xFF3B4252.toInt(),
            0xFF5E81AC.toInt(),
            0xFF88C0D0.toInt(),
            0xFFA3BE8C.toInt(),
            0xFFEBCB8B.toInt(),
            0xFFD08770.toInt(),
            0xFFBF616A.toInt(),
            0xFFB48EAD.toInt(),
            0xFF5294E2.toInt(),
            0xFFFFD700.toInt(),
            0xFFFF4500.toInt()
        )
    }

    // States: 0 = Maker/Lobby, 1 = Playing, 2 = GameOver
    private var gameState = 0
    private var selectedThemeIdx = 0
    private var selectedSpeedIdx = 0 // 0 = Classic, 1 = Turbo
    private var gameSeed = 12345L
    private lateinit var rng: Random

    // Grid config: 5 cols, 7 rows
    private val COLS = 5
    private val ROWS = 7
    private val grid = Array(COLS) { IntArray(ROWS) { 0 } } // 0 = empty, 1..11 = tier
    private val animGrid = Array(COLS) { FloatArray(ROWS) { 1f } } // scale for pop anim

    private var currentTier = 1
    private var nextTier = 1
    private var currentColumn = 2
    private var dropY = 0f
    private var targetDropY = 0f
    private var isDropping = false
    private var dropSpeed = 25f

    private var score = 0
    private var maxTierFound = 1
    private var combo = 1
    private var isAlive = true

    // Board layout bounds on screen
    private var boardLeft = 0f
    private var boardTop = 0f
    private var cellSize = 0f
    private var boardWidth = 0f
    private var boardHeight = 0f

    // UI Buttons
    private val menuButtons = ButtonSet()
    private val gameOverButtons = ButtonSet()

    // Particles
    private class Particle {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var color = 0
        var alpha = 1f
        var size = 0f
        var life = 0f
        var active = false
    }
    private val particles = Array(40) { Particle() }

    // Opponent Leaderboard in Multiplayer
    private class PeerScore(val id: Int, val name: String, var score: Int, var maxTier: Int, var alive: Boolean)
    private val peerScores = ArrayList<PeerScore>()

    private val bgPaint = Paint().apply { color = 0xFF1E1E2E.toInt() }
    private val cellPaint = Paint().apply { style = Paint.Style.FILL }
    private val cellStroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = 0x44FFFFFF.toInt() }
    private val rectF = RectF()
    private val path = Path()

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        super.layout(w, h)

        // Compute board sizing
        val availW = w.toFloat() * 0.9f
        cellSize = min(availW / COLS, (h.toFloat() * 0.55f) / ROWS)
        boardWidth = cellSize * COLS
        boardHeight = cellSize * ROWS
        boardLeft = (w - boardWidth) / 2f
        boardTop = h * 0.28f

        setupButtons(w, h)
    }

    private fun setupButtons(w: Int, h: Int) {
        menuButtons.clear()
        gameOverButtons.clear()

        if (session.isOnline && !session.isHost) {
            menuButtons.add(Button("Ready / Wait for Host", Ui.ACCENT2, sub = "Host selects theme") {
                // Guests wait
            })
        } else {
            menuButtons.add(Button("Start Game", Ui.ACCENT, sub = "Tap to launch") {
                startGame()
            })
        }

        gameOverButtons.add(Button("Play Again", Ui.ACCENT, sub = "Try for higher score") {
            if (session.isOnline && !session.isHost) return@Button
            startGame()
        })
    }

    private fun startGame() {
        gameState = 1
        isAlive = true
        score = 0
        maxTierFound = 1
        combo = 1
        for (c in 0 until COLS) {
            for (r in 0 until ROWS) {
                grid[c][r] = 0
                animGrid[c][r] = 1f
            }
        }
        gameSeed = System.currentTimeMillis()
        rng = Random(gameSeed)
        currentTier = rng.nextInt(1, 3)
        nextTier = rng.nextInt(1, 3)
        currentColumn = COLS / 2
        dropY = boardTop - cellSize * 1.5f
        targetDropY = boardTop + 0 * cellSize

        if (session.isOnline && session.isHost) {
            session.broadcast("theme|$selectedThemeIdx|$selectedSpeedIdx|$gameSeed")
        }

        startLoop()
    }

    override fun update(dt: Float) {
        if (gameState != 1) return

        // Update particles
        for (p in particles) {
            if (!p.active) continue
            p.x += p.vx * dt * 60f
            p.y += p.vy * dt * 60f
            p.vy += 0.2f * dt * 60f
            p.life -= dt
            p.alpha = max(0f, p.life / 0.8f)
            if (p.life <= 0f) p.active = false
        }

        // Update grid animations
        for (c in 0 until COLS) {
            for (r in 0 until ROWS) {
                if (animGrid[c][r] > 1f) {
                    animGrid[c][r] -= dt * 4f
                    if (animGrid[c][r] < 1f) animGrid[c][r] = 1f
                }
            }
        }

        // Drop animation
        if (isDropping) {
            val speedFactor = if (selectedSpeedIdx == 1) 2.5f else 1.5f
            dropY += dropSpeed * speedFactor * dt * 60f * (cellSize / 10f)
            if (dropY >= targetDropY) {
                dropY = targetDropY
                isDropping = false
                placeBlock(currentColumn, targetRowForColumn(currentColumn))
            }
        }

        if (session.isOnline) {
            session.broadcast("score|$score|$maxTierFound|${if (isAlive) 1 else 0}")
        }
    }

    private fun targetRowForColumn(col: Int): Int {
        for (r in ROWS - 1 downTo 0) {
            if (grid[col][r] == 0) return r
        }
        return -1
    }

    private fun dropCurrentBlock() {
        if (isDropping || !isAlive) return
        val r = targetRowForColumn(currentColumn)
        if (r < 0) {
            triggerGameOver()
            return
        }
        targetDropY = boardTop + r * cellSize
        isDropping = true
    }

    private fun placeBlock(col: Int, row: Int) {
        if (row < 0) {
            triggerGameOver()
            return
        }
        grid[col][row] = currentTier
        animGrid[col][row] = 1.4f
        spawnParticles(boardLeft + col * cellSize + cellSize / 2f, boardTop + row * cellSize + cellSize / 2f, TIER_COLORS[(currentTier - 1).coerceIn(0, 10)])

        processMerges(col, row)

        currentTier = nextTier
        nextTier = if (::rng.isInitialized) rng.nextInt(1, 3) else Random.nextInt(1, 3)
        dropY = boardTop - cellSize * 1.5f
        isDropping = false
    }

    private fun processMerges(startCol: Int, startRow: Int) {
        val visited = Array(COLS) { BooleanArray(ROWS) }
        val queue = ArrayList<Pair<Int, Int>>()
        queue.add(Pair(startCol, startRow))
        visited[startCol][startRow] = true

        val tierToMatch = grid[startCol][startRow]
        val matchCluster = ArrayList<Pair<Int, Int>>()

        var head = 0
        while (head < queue.size) {
            val (c, r) = queue[head++]
            matchCluster.add(Pair(c, r))

            val neighbors = arrayOf(Pair(c - 1, r), Pair(c + 1, r), Pair(c, r - 1), Pair(c, r + 1))
            for (n in neighbors) {
                val nc = n.first
                val nr = n.second
                if (nc in 0 until COLS && nr in 0 until ROWS && !visited[nc][nr]) {
                    if (grid[nc][nr] == tierToMatch) {
                        visited[nc][nr] = true
                        queue.add(Pair(nc, nr))
                    }
                }
            }
        }

        if (matchCluster.size >= 2) {
            val newTier = tierToMatch + 1
            if (newTier > maxTierFound) maxTierFound = newTier
            score += tierToMatch * matchCluster.size * 10 * combo
            combo++

            for (i in 0 until matchCluster.size) {
                val (c, r) = matchCluster[i]
                grid[c][r] = 0
            }

            val target = matchCluster.last()
            grid[target.first][target.second] = newTier
            animGrid[target.first][target.second] = 1.6f
            spawnParticles(boardLeft + target.first * cellSize + cellSize / 2f, boardTop + target.second * cellSize + cellSize / 2f, TIER_COLORS[(newTier - 1).coerceIn(0, 10)])

            applyGravity()
            processMerges(target.first, target.second)
        } else {
            combo = 1
        }
    }

    private fun applyGravity() {
        for (c in 0 until COLS) {
            var writeRow = ROWS - 1
            for (r in ROWS - 1 downTo 0) {
                if (grid[c][r] != 0) {
                    val t = grid[c][r]
                    grid[c][r] = 0
                    grid[c][writeRow] = t
                    writeRow--
                }
            }
        }
    }

    private fun triggerGameOver() {
        isAlive = false
        gameState = 2
        stopLoop()
    }

    private fun spawnParticles(x: Float, y: Float, color: Int) {
        for (i in 0..12) {
            for (p in particles) {
                if (!p.active) {
                    p.active = true
                    p.x = x
                    p.y = y
                    val angle = Random.nextFloat() * 2f * PI.toFloat()
                    val speed = Random.nextFloat() * 4f + 2f
                    p.vx = cos(angle) * speed
                    p.vy = sin(angle) * speed
                    p.color = color
                    p.size = Ui.dp(Random.nextFloat() * 6f + 4f)
                    p.life = 0.8f
                    p.alpha = 1f
                    break
                }
            }
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF0F111A.toInt())

        // Top-left Back button
        Ui.roundRect(c, RectF(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f)), Ui.dp(12f), 0x22FFFFFF.toInt())
        Ui.textCenter(c, "‹", Ui.dp(33f), Ui.dp(33f), Ui.dp(28f), Ui.TEXT, true)

        if (gameState == 0) {
            drawMakerScreen(c)
        } else {
            drawGameScreen(c)
        }
    }

    private fun drawMakerScreen(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        Ui.textCenter(c, "DOUBLE UP!", w / 2f, Ui.dp(70f), Ui.dp(32f), Ui.ACCENT, true)
        Ui.textCenter(c, "Pick your theme & mode", w / 2f, Ui.dp(100f), Ui.dp(14f), Ui.MUTED, false)

        val boxY = Ui.dp(130f)
        Ui.textLeft(c, "THEME: ${THEME_NAMES[selectedThemeIdx]}", Ui.dp(24f), boxY, Ui.dp(15f), Ui.TEXT, true)

        val pillW = (w - Ui.dp(48f) - Ui.dp(12f)) / 2f
        val pillH = Ui.dp(36f)
        for (i in THEME_NAMES.indices) {
            val col = i % 2
            val row = i / 2
            val px = Ui.dp(24f) + col * (pillW + Ui.dp(12f))
            val py = boxY + Ui.dp(20f) + row * (pillH + Ui.dp(8f))

            val selected = (i == selectedThemeIdx)
            rectF.set(px, py, px + pillW, py + pillH)
            Ui.roundRect(c, rectF, Ui.dp(8f), if (selected) Ui.ACCENT else 0x22FFFFFF.toInt())
            Ui.textCenter(c, THEME_NAMES[i], px + pillW / 2f, py + pillH / 2f + Ui.dp(5f), Ui.dp(13f), if (selected) 0xFF0F111A.toInt() else Ui.TEXT, selected)
        }

        val speedY = boxY + Ui.dp(230f)
        Ui.textLeft(c, "SPEED MODE", Ui.dp(24f), speedY, Ui.dp(15f), Ui.TEXT, true)
        val modeW = (w - Ui.dp(48f) - Ui.dp(12f)) / 2f
        val modes = arrayOf("Classic", "Turbo")
        for (m in modes.indices) {
            val mx = Ui.dp(24f) + m * (modeW + Ui.dp(12f))
            val my = speedY + Ui.dp(20f)
            val selected = (m == selectedSpeedIdx)
            rectF.set(mx, my, mx + modeW, my + Ui.dp(38f))
            Ui.roundRect(c, rectF, Ui.dp(8f), if (selected) Ui.ACCENT2 else 0x22FFFFFF.toInt())
            Ui.textCenter(c, modes[m], mx + modeW / 2f, my + Ui.dp(24f), Ui.dp(14f), if (selected) 0xFF0F111A.toInt() else Ui.TEXT, selected)
        }

        val prevY = speedY + Ui.dp(75f)
        Ui.textLeft(c, "PREVIEW TIERS", Ui.dp(24f), prevY, Ui.dp(15f), Ui.TEXT, true)
        val tSize = Ui.dp(44f)
        val spacing = Ui.dp(8f)
        val startX = (w - (5 * tSize + 4 * spacing)) / 2f
        for (t in 0..4) {
            val tx = startX + t * (tSize + spacing)
            val ty = prevY + Ui.dp(20f)
            rectF.set(tx, ty, tx + tSize, ty + tSize)
            Ui.roundRect(c, rectF, Ui.dp(8f), TIER_COLORS[t])
            val label = THEME_ICONS[selectedThemeIdx][t]
            Ui.textCenter(c, label, tx + tSize / 2f, ty + tSize / 2f + Ui.dp(5f), Ui.dp(13f), 0xFFFFFFFF.toInt(), true)
        }

        menuButtons.draw(c)
        menuButtons.items.firstOrNull()?.let {
            it.rect.set(Ui.dp(24f), h - Ui.dp(75f), w - Ui.dp(24f), h - Ui.dp(25f))
        }
    }

    private fun drawGameScreen(c: Canvas) {
        val w = width.toFloat()

        Ui.textLeft(c, "Score: $score", Ui.dp(24f), Ui.dp(35f), Ui.dp(20f), Ui.TEXT, true)
        Ui.textLeft(c, "Max: ${THEME_ICONS[selectedThemeIdx][(maxTierFound - 1).coerceIn(0, 10)]}", Ui.dp(24f), Ui.dp(60f), Ui.dp(14f), Ui.ACCENT, true)

        if (session.isOnline && peerScores.size > 0) {
            var lx = w - Ui.dp(24f)
            val ly = Ui.dp(35f)
            for (p in peerScores) {
                val infoStr = "${p.name}: ${p.score}"
                Ui.textLeft(c, infoStr, lx - Ui.dp(100f), ly, Ui.dp(12f), if (p.alive) Ui.TEXT else Ui.MUTED, false)
                lx -= Ui.dp(110f)
            }
        }

        rectF.set(boardLeft - Ui.dp(6f), boardTop - Ui.dp(6f), boardLeft + boardWidth + Ui.dp(6f), boardTop + boardHeight + Ui.dp(6f))
        Ui.roundRect(c, rectF, Ui.dp(16f), 0x22FFFFFF.toInt())

        if (isAlive && gameState == 1) {
            val hoverX = boardLeft + currentColumn * cellSize
            val hoverY = dropY
            rectF.set(hoverX + Ui.dp(2f), hoverY + Ui.dp(2f), hoverX + cellSize - Ui.dp(2f), hoverY + cellSize - Ui.dp(2f))
            val tierColor = TIER_COLORS[(currentTier - 1).coerceIn(0, 10)]
            Ui.roundRect(c, rectF, Ui.dp(10f), tierColor)
            val label = THEME_ICONS[selectedThemeIdx][(currentTier - 1).coerceIn(0, 10)]
            Ui.textCenter(c, label, hoverX + cellSize / 2f, hoverY + cellSize / 2f + Ui.dp(6f), Ui.dp(16f), 0xFFFFFFFF.toInt(), true)

            Ui.textLeft(c, "NEXT:", boardLeft, boardTop - Ui.dp(15f), Ui.dp(12f), Ui.MUTED, true)
            val nextRect = RectF(boardLeft + Ui.dp(45f), boardTop - Ui.dp(32f), boardLeft + Ui.dp(75f), boardTop - Ui.dp(2f))
            Ui.roundRect(c, nextRect, Ui.dp(6f), TIER_COLORS[(nextTier - 1).coerceIn(0, 10)])
            Ui.textCenter(c, THEME_ICONS[selectedThemeIdx][(nextTier - 1).coerceIn(0, 10)], nextRect.centerX(), nextRect.centerY() + Ui.dp(4f), Ui.dp(11f), 0xFFFFFFFF.toInt(), true)
        }

        for (col in 0 until COLS) {
            for (row in 0 until ROWS) {
                val cx = boardLeft + col * cellSize
                val cy = boardTop + row * cellSize

                rectF.set(cx + Ui.dp(2f), cy + Ui.dp(2f), cx + cellSize - Ui.dp(2f), cy + cellSize - Ui.dp(2f))
                val tier = grid[col][row]
                if (tier > 0) {
                    val scale = animGrid[col][row]
                    if (scale > 1f) {
                        val sw = (cellSize - Ui.dp(4f)) * scale
                        val sh = (cellSize - Ui.dp(4f)) * scale
                        rectF.set(cx + cellSize/2f - sw/2f, cy + cellSize/2f - sh/2f, cx + cellSize/2f + sw/2f, cy + cellSize/2f + sh/2f)
                    }
                    val color = TIER_COLORS[(tier - 1).coerceIn(0, 10)]
                    Ui.roundRect(c, rectF, Ui.dp(10f), color)
                    val label = THEME_ICONS[selectedThemeIdx][(tier - 1).coerceIn(0, 10)]
                    Ui.textCenter(c, label, rectF.centerX(), rectF.centerY() + Ui.dp(6f), Ui.dp(16f), 0xFFFFFFFF.toInt(), true)
                } else {
                    Ui.roundRect(c, rectF, Ui.dp(8f), 0x11FFFFFF.toInt())
                }
            }
        }

        for (p in particles) {
            if (!p.active) continue
            cellPaint.color = p.color
            cellPaint.alpha = (p.alpha * 255).toInt().coerceIn(0, 255)
            c.drawCircle(p.x, p.y, p.size, cellPaint)
        }
        cellPaint.alpha = 255

        if (gameState == 2) {
            val w = width.toFloat()
            val h = height.toFloat()
            rectF.set(w * 0.1f, h * 0.3f, w * 0.9f, h * 0.7f)
            Ui.roundRect(c, rectF, Ui.dp(20f), 0xEE1E1E2E.toInt())
            Ui.textCenter(c, "GAME OVER", w / 2f, h * 0.38f, Ui.dp(28f), 0xFFFF5555.toInt(), true)
            Ui.textCenter(c, "Final Score: $score", w / 2f, h * 0.46f, Ui.dp(18f), Ui.TEXT, true)
            Ui.textCenter(c, "Max Tier: ${THEME_ICONS[selectedThemeIdx][(maxTierFound - 1).coerceIn(0, 10)]}", w / 2f, h * 0.52f, Ui.dp(14f), Ui.ACCENT, true)

            gameOverButtons.items.firstOrNull()?.let {
                it.rect.set(w * 0.2f, h * 0.58f, w * 0.8f, h * 0.66f)
            }
            gameOverButtons.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (x >= Ui.dp(12f) && x <= Ui.dp(54f) && y >= Ui.dp(12f) && y <= Ui.dp(54f)) {
                if (gameState > 0) {
                    gameState = 0
                    stopLoop()
                    return true
                } else {
                    app.back()
                    return true
                }
            }

            if (gameState == 0) {
                val w = width.toFloat()
                val boxY = Ui.dp(130f)
                val pillW = (w - Ui.dp(48f) - Ui.dp(12f)) / 2f
                val pillH = Ui.dp(36f)
                for (i in THEME_NAMES.indices) {
                    val col = i % 2
                    val row = i / 2
                    val px = Ui.dp(24f) + col * (pillW + Ui.dp(12f))
                    val py = boxY + Ui.dp(20f) + row * (pillH + Ui.dp(8f))
                    if (x >= px && x <= px + pillW && y >= py && y <= py + pillH) {
                        selectedThemeIdx = i
                        return true
                    }
                }

                val speedY = boxY + Ui.dp(230f)
                val modeW = (w - Ui.dp(48f) - Ui.dp(12f)) / 2f
                for (m in 0..1) {
                    val mx = Ui.dp(24f) + m * (modeW + Ui.dp(12f))
                    val my = speedY + Ui.dp(20f)
                    if (x >= mx && x <= mx + modeW && y >= my && y <= my + Ui.dp(38f)) {
                        selectedSpeedIdx = m
                        return true
                    }
                }

                if (menuButtons.onTouch(e, app)) return true
            } else if (gameState == 1) {
                if (isAlive && !isDropping) {
                    val tapCol = ((x - boardLeft) / cellSize).toInt().coerceIn(0, COLS - 1)
                    currentColumn = tapCol
                    dropCurrentBlock()
                    return true
                }
            } else if (gameState == 2) {
                if (gameOverButtons.onTouch(e, app)) return true
            }
        } else if (e.action == MotionEvent.ACTION_MOVE && gameState == 1 && isAlive && !isDropping) {
            val x = e.x
            val dragCol = ((x - boardLeft) / cellSize).toInt().coerceIn(0, COLS - 1)
            currentColumn = dragCol
            return true
        }
        return super.onTouch(e)
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.isEmpty()) return
        when (parts[0]) {
            "theme" -> {
                if (parts.size >= 4) {
                    selectedThemeIdx = parts[1].toIntOrNull() ?: 0
                    selectedSpeedIdx = parts[2].toIntOrNull() ?: 0
                    gameSeed = parts[3].toLongOrNull() ?: 12345L
                    if (!session.isHost && gameState == 0) {
                        startGame()
                    }
                }
            }
            "score" -> {
                if (parts.size >= 4) {
                    val pScore = parts[1].toIntOrNull() ?: 0
                    val pMax = parts[2].toIntOrNull() ?: 1
                    val pAlive = parts[3] == "1"
                    val pName = session.nameOf(from)

                    var found = false
                    for (ps in peerScores) {
                        if (ps.id == from) {
                            ps.score = pScore
                            ps.maxTier = pMax
                            ps.alive = pAlive
                            found = true
                            break
                        }
                    }
                    if (!found) {
                        peerScores.add(PeerScore(from, pName, pScore, pMax, pAlive))
                    }
                }
            }
        }
    }

    override fun onPlayerLeft(id: Int) {
        peerScores.removeAll { it.id == id }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
