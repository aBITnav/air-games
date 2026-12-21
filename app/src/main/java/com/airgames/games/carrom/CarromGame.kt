// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.carrom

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
import kotlin.math.*
import kotlin.random.Random

class CarromGame(app: AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "carrom",
            name = "Carrom Board",
            tagline = "Flick striker, pot all coins",
            color = 0xFFD4A373.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> CarromGame(app, session) }
    }

    class Disc(var x: Float, var y: Float, var vx: Float, var vy: Float, val radius: Float, val type: Int) {
        var active = true
    }

    // types: 0 = striker, 1 = white, 2 = black, 3 = queen
    private val discs = ArrayList<Disc>()
    private var boardSize = 0f
    private var boardX = 0f
    private var boardY = 0f
    private var cornerPocketRadius = 0f

    private var turnPlayer = 0 // 0 = local / player 1, 1 = player 2 / AI
    private var scores = IntArray(2)
    private var gameState = 0 // 0 = aiming, 1 = shooting/moving, 2 = game over
    private var winner = -1

    // Aiming & dragging
    private var strikerBaseX = 0f
    private var strikerBaseY = 0f
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragCurX = 0f
    private var dragCurY = 0f
    private var isDragging = false

    private val buttons = ButtonSet()
    private val backBtn = Button("‹", 0xFF333333.toInt()) { app.back() }

    // Preallocated paints & rects to avoid allocations in draw
    private val pWoodBorder = Paint().apply { color = 0xFF8C5830.toInt(); style = Paint.Style.FILL }
    private val pWoodBorderStroke = Paint().apply { color = 0xFF4A2E14.toInt(); style = Paint.Style.STROKE; strokeWidth = 6f }
    private val pBoardBg = Paint().apply { color = 0xFFFDF0D5.toInt(); style = Paint.Style.FILL }
    private val pPocket = Paint().apply { color = 0xFF1C140D.toInt(); style = Paint.Style.FILL }
    private val pCenterRing = Paint().apply { color = 0xFFD90429.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val pBaseline = Paint().apply { color = 0xFFD90429.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f }
    private val pWhiteCoin = Paint().apply { color = 0xFFFFFDF9.toInt(); style = Paint.Style.FILL }
    private val pWhiteCoinStroke = Paint().apply { color = 0xFFCCCCCC.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f }
    private val pBlackCoin = Paint().apply { color = 0xFF2B2D42.toInt(); style = Paint.Style.FILL }
    private val pQueen = Paint().apply { color = 0xFFD90429.toInt(); style = Paint.Style.FILL }
    private val pStriker = Paint().apply { color = 0xFF4361EE.toInt(); style = Paint.Style.FILL }
    private val pStrikerStroke = Paint().apply { color = 0xFF3A0CA3.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val pAimLine = Paint().apply { color = 0xFFFFB703.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(15f, 15f), 0f) }
    private val pText = Paint().apply { color = 0xFFFFFFFF.toInt(); textSize = 40f; isAntiAlias = true; textAlign = Paint.Align.CENTER }
    private val rectF = RectF()

    init {
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        buttons.add(backBtn)
    }

    override fun layout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        super.layout(w, h)
        
        boardSize = min(w.toFloat() * 0.9f, h.toFloat() * 0.72f)
        boardX = (w - boardSize) / 2f
        boardY = h * 0.22f
        cornerPocketRadius = boardSize * 0.07f

        resetBoard()
    }

    private fun resetBoard() {
        discs.clear()
        scores[0] = 0
        scores[1] = 0
        turnPlayer = 0
        gameState = 0
        winner = -1

        val cx = boardX + boardSize / 2f
        val cy = boardY + boardSize / 2f
        val rCoin = boardSize * 0.028f

        // Center Queen
        discs.add(Disc(cx, cy, 0f, 0f, rCoin, 3))

        // Inner circle of 6 coins
        val angleStep = Math.PI / 3.0
        var typeToggle = 1
        for (i in 0 until 6) {
            val a = i * angleStep
            val dist = rCoin * 2.2f
            val type = if (typeToggle > 0) 1 else 2
            discs.add(Disc(cx + (cos(a) * dist).toFloat(), cy + (sin(a) * dist).toFloat(), 0f, 0f, rCoin, type))
            typeToggle = -typeToggle
        }

        // Outer circle of 12 coins
        for (i in 0 until 12) {
            val a = i * (Math.PI / 6.0)
            val dist = rCoin * 4.4f
            val type = if (i % 2 == 0) 1 else 2
            discs.add(Disc(cx + (cos(a) * dist).toFloat(), cy + (sin(a) * dist).toFloat(), 0f, 0f, rCoin, type))
        }

        setupStriker()
        stopLoop()
        invalidate()
    }

    private fun setupStriker() {
        val rStriker = boardSize * 0.04f
        val cx = boardX + boardSize / 2f
        strikerBaseX = cx
        strikerBaseY = if (turnPlayer == 0) boardY + boardSize * 0.85f else boardY + boardSize * 0.15f

        // Check if striker disc exists, update or add
        var striker = discs.find { it.type == 0 }
        if (striker == null) {
            striker = Disc(strikerBaseX, strikerBaseY, 0f, 0f, rStriker, 0)
            discs.add(0, striker)
        } else {
            striker.active = true
            striker.x = strikerBaseX
            striker.y = strikerBaseY
            striker.vx = 0f
            striker.vy = 0f
        }
    }

    override fun update(dt: Float) {
        if (gameState != 1) return

        var moving = false
        val subSteps = 8
        val sdt = dt / subSteps

        for (step in 0 until subSteps) {
            for (d in discs) {
                if (!d.active) continue
                d.x += d.vx * sdt
                d.y += d.vy * sdt

                // Friction
                d.vx *= 0.985f
                d.vy *= 0.985f

                if (abs(d.vx) < 0.05f) d.vx = 0f
                if (abs(d.vy) < 0.05f) d.vy = 0f

                if (d.vx != 0f || d.vy != 0f) moving = true

                // Pocket check (4 corners)
                val pRadius = cornerPocketRadius
                val margin = boardSize * 0.08f
                val pockets = arrayOf(
                    floatArrayOf(boardX + margin, boardY + margin),
                    floatArrayOf(boardX + boardSize - margin, boardY + margin),
                    floatArrayOf(boardX + margin, boardY + boardSize - margin),
                    floatArrayOf(boardX + boardSize - margin, boardY + boardSize - margin)
                )

                for (pocket in pockets) {
                    val dx = d.x - pocket[0]
                    val dy = d.y - pocket[1]
                    if (sqrt(dx * dx + dy * dy) < pRadius) {
                        d.active = false
                        d.vx = 0f
                        d.vy = 0f
                        if (d.type == 0) {
                            // Striker potted! Penalty
                            scores[turnPlayer] = max(0, scores[turnPlayer] - 1)
                        } else if (d.type == 1 || d.type == 2) {
                            scores[turnPlayer] += 1
                        } else if (d.type == 3) {
                            scores[turnPlayer] += 3
                        }
                    }
                }

                // Board boundaries (inside wooden frame)
                val border = boardSize * 0.08f
                val minX = boardX + border + d.radius
                val maxX = boardX + boardSize - border - d.radius
                val minY = boardY + border + d.radius
                val maxY = boardY + boardSize - border - d.radius

                if (d.x < minX) { d.x = minX; d.vx = -d.vx * 0.8f }
                if (d.x > maxX) { d.x = maxX; d.vx = -d.vx * 0.8f }
                if (d.y < minY) { d.y = minY; d.vy = -d.vy * 0.8f }
                if (d.y > maxY) { d.y = maxY; d.vy = -d.vy * 0.8f }
            }

            // Disc-disc collisions
            for (i in 0 until discs.size) {
                for (j in i + 1 until discs.size) {
                    val d1 = discs[i]
                    val d2 = discs[j]
                    if (!d1.active || !d2.active) continue

                    val dx = d2.x - d1.x
                    val dy = d2.y - d1.y
                    val dist = sqrt(dx * dx + dy * dy)
                    val minDist = d1.radius + d2.radius

                    if (dist < minDist && dist > 0f) {
                        moving = true
                        val nx = dx / dist
                        val ny = dy / dist
                        val kx = d1.vx - d2.vx
                        val ky = d1.vy - d2.vy
                        val p = 2.0f * (nx * kx + ny * ky) / 2.0f

                        d1.vx -= p * nx * 0.95f
                        d1.vy -= p * ny * 0.95f
                        d2.vx += p * nx * 0.95f
                        d2.vy += p * ny * 0.95f

                        // Separate discs to prevent sticking
                        val overlap = (minDist - dist) / 2f
                        d1.x -= nx * overlap
                        d1.y -= ny * overlap
                        d2.x += nx * overlap
                        d2.y += ny * overlap
                    }
                }
            }
        }

        if (!moving) {
            // Check if game over (all coins potted except striker)
            val remainingCoins = discs.count { it.active && it.type > 0 }
            if (remainingCoins == 0) {
                gameState = 2
                winner = if (scores[0] >= scores[1]) 0 else 1
                stopLoop()
            } else {
                gameState = 0
                turnPlayer = 1 - turnPlayer
                setupStriker()
                stopLoop()

                // AI turn if single player
                if (!session.isOnline && turnPlayer == 1 && gameState == 0) {
                    post(600) { makeAiShot() }
                }
            }
        }
        invalidate()
    }

    private fun makeAiShot() {
        if (gameState != 0 || turnPlayer != 1) return
        val striker = discs.find { it.type == 0 } ?: return
        val target = discs.filter { it.active && it.type > 0 }.randomOrNull() ?: return

        // Aim towards target with slight randomness
        val dx = target.x - striker.x
        val dy = target.y - striker.y
        val dist = sqrt(dx * dx + dy * dy)
        if (dist > 0f) {
            val speed = 800f + Random.nextFloat() * 400f
            striker.vx = (dx / dist) * speed
            striker.vy = (dy / dist) * speed
            gameState = 1
            startLoop()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (gameState == 2) {
            if (e.action == MotionEvent.ACTION_UP) {
                if (session.isOnline && !session.isHost) {
                    session.sendToHost("a|restart")
                } else {
                    resetBoard()
                    if (session.isOnline) session.broadcast("a|restart")
                }
            }
            return true
        }

        if (gameState != 0) return false

        // Only local player can play
        if (session.isOnline && turnPlayer != session.localId) return false
        if (!session.isOnline && turnPlayer == 1) return false

        val x = e.x
        val y = e.y
        val striker = discs.find { it.type == 0 } ?: return false

        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                val dx = x - striker.x
                val dy = y - striker.y
                if (sqrt(dx * dx + dy * dy) < striker.radius * 2.5f) {
                    isDragging = true
                    dragStartX = striker.x
                    dragStartY = striker.y
                    dragCurX = x
                    dragCurY = y
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    dragCurX = x
                    dragCurY = y
                    // Restrict striker position along baseline
                    val border = boardSize * 0.12f
                    val minX = boardX + border
                    val maxX = boardX + boardSize - border
                    val clampedX = x.coerceIn(minX, maxX)
                    striker.x = clampedX
                    strikerBaseX = clampedX
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    isDragging = false
                    val pullX = dragCurX - dragStartX
                    val pullY = dragCurY - dragStartY
                    val power = sqrt(pullX * pullX + pullY * pullY).coerceAtMost(boardSize * 0.4f)
                    if (power > 20f) {
                        val angle = atan2(pullY, pullX)
                        // Shoot in opposite direction of pull
                        val speed = power * 4.5f
                        striker.vx = -cos(angle) * speed
                        striker.vy = -sin(angle) * speed

                        gameState = 1
                        startLoop()

                        if (session.isOnline) {
                            session.broadcast("a|shot|${striker.x}|${striker.vx}|${striker.vy}")
                        }
                    } else {
                        striker.x = strikerBaseX
                        striker.y = strikerBaseY
                    }
                    invalidate()
                    return true
                }
            }
        }
        return false
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.size >= 2 && parts[0] == "a") {
            when (parts[1]) {
                "shot" -> {
                    if (parts.size >= 5) {
                        val sx = parts[2].toFloat()
                        val svx = parts[3].toFloat()
                        val svy = parts[4].toFloat()
                        val striker = discs.find { it.type == 0 }
                        if (striker != null) {
                            striker.x = sx
                            striker.vx = svx
                            striker.vy = svy
                            gameState = 1
                            startLoop()
                            invalidate()
                        }
                    }
                }
                "restart" -> {
                    resetBoard()
                }
            }
        }
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw Wooden Outer Border
        rectF.set(boardX - 20f, boardY - 20f, boardX + boardSize + 20f, boardY + boardSize + 20f)
        Ui.roundRect(c, rectF, 24f, 0xFF8C5830.toInt())
        c.drawRect(boardX - 20f, boardY - 20f, boardX + boardSize + 20f, boardY + boardSize + 20f, pWoodBorderStroke)

        // Draw Board Play Area Background
        rectF.set(boardX, boardY, boardX + boardSize, boardY + boardSize)
        Ui.roundRect(c, rectF, 12f, 0xFFFDF0D5.toInt())

        // Draw Pockets (4 corners)
        val margin = boardSize * 0.08f
        val pRadius = cornerPocketRadius
        c.drawCircle(boardX + margin, boardY + margin, pRadius, pPocket)
        c.drawCircle(boardX + boardSize - margin, boardY + margin, pRadius, pPocket)
        c.drawCircle(boardX + margin, boardY + boardSize - margin, pRadius, pPocket)
        c.drawCircle(boardX + boardSize - margin, boardY + boardSize - margin, pRadius, pPocket)

        // Draw Center Mandala / Rings
        val cx = boardX + boardSize / 2f
        val cy = boardY + boardSize / 2f
        c.drawCircle(cx, cy, boardSize * 0.12f, pCenterRing)
        c.drawCircle(cx, cy, boardSize * 0.03f, pCenterRing)

        // Draw Baselines
        val bOffset = boardSize * 0.15f
        c.drawLine(boardX + bOffset, boardY + boardSize * 0.85f, boardX + boardSize - bOffset, boardY + boardSize * 0.85f, pBaseline)
        c.drawLine(boardX + bOffset, boardY + boardSize * 0.15f, boardX + boardSize - bOffset, boardY + boardSize * 0.15f, pBaseline)

        // Draw Discs / Coins
        for (d in discs) {
            if (!d.active) continue
            val paint = when (d.type) {
                0 -> pStriker
                1 -> pWhiteCoin
                2 -> pBlackCoin
                3 -> pQueen
                else -> pWhiteCoin
            }
            c.drawCircle(d.x, d.y, d.radius, paint)
            if (d.type == 0) {
                c.drawCircle(d.x, d.y, d.radius, pStrikerStroke)
                c.drawCircle(d.x, d.y, d.radius * 0.5f, pStrikerStroke)
            } else if (d.type == 1) {
                c.drawCircle(d.x, d.y, d.radius, pWhiteCoinStroke)
            }
        }

        // Draw Aiming Sight Line when dragging
        if (isDragging) {
            val striker = discs.find { it.type == 0 }
            if (striker != null) {
                val pullX = dragCurX - dragStartX
                val pullY = dragCurY - dragStartY
                val angle = atan2(pullY, pullX)
                val targetX = striker.x + cos(angle) * boardSize * 0.5f
                val targetY = striker.y + sin(angle) * boardSize * 0.5f
                c.drawLine(striker.x, striker.y, targetX, targetY, pAimLine)
            }
        }

        // HUD / Scores
        val w = width.toFloat()
        val h = height.toFloat()
        pText.textSize = 42f
        Ui.textCenter(c, "Carrom Board", w / 2f, Ui.dp(36f), 48f, Ui.TEXT, true)

        val p1Name = if (session.isOnline) session.nameOf(0) else "Player 1"
        val p2Name = if (session.isOnline) session.nameOf(1) else "AI Bot"

        Ui.textLeft(c, "$p1Name: ${scores[0]}", Ui.dp(16f), Ui.dp(90f), 36f, if (turnPlayer == 0) Ui.ACCENT else Ui.TEXT, turnPlayer == 0)
        Ui.textLeft(c, "$p2Name: ${scores[1]}", Ui.dp(16f), Ui.dp(130f), 36f, if (turnPlayer == 1) Ui.ACCENT else Ui.TEXT, turnPlayer == 1)

        // Game Over Overlay
        if (gameState == 2) {
            rectF.set(w * 0.15f, h * 0.35f, w * 0.85f, h * 0.65f)
            Ui.roundRect(c, rectF, 24f, Ui.CARD)
            val winName = if (winner == 0) p1Name else p2Name
            Ui.textCenter(c, "$winName Wins!", w / 2f, h * 0.45f, 56f, Ui.ACCENT, true)
            Ui.textCenter(c, "Tap anywhere to play again", w / 2f, h * 0.55f, 32f, Ui.MUTED, false)
        }

        buttons.draw(c)
    }
}
