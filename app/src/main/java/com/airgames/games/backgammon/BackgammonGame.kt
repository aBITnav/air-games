// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.backgammon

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
import kotlin.math.min
import kotlin.random.Random

class BackgammonGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "backgammon",
            name = "Backgammon",
            tagline = "Classic 24-point dice race",
            color = 0xFF8D5524.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> BackgammonGame(app, session) }
    }

    private val pointOwner = IntArray(24) { -1 }
    private val pointCount = IntArray(24) { 0 }
    private val barCount = IntArray(2) { 0 }
    private val borneOff = IntArray(2) { 0 }

    private val dice = IntArray(4) { 0 }
    private var diceCount = 0
    private val diceUsed = BooleanArray(4) { false }
    private var rolledThisTurn = false

    private var turn = 0
    private var winner = -1

    private var selectedPoint = -1
    private val legalDestinations = BooleanArray(26)

    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val pointPaths = Array(24) { Path() }
    private val pointRects = Array(24) { RectF() }

    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val boardBg = Paint().apply { color = 0xFF5C3A21.toInt(); style = Paint.Style.FILL }
    private val boardBorder = Paint().apply { color = 0xFF3D2314.toInt(); strokeWidth = Ui.dp(4f); style = Paint.Style.STROKE }
    private val barPaint = Paint().apply { color = 0xFF4A2E18.toInt(); style = Paint.Style.FILL }
    
    private val triangleLight = Paint().apply { color = 0xFFEEDAA2.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val triangleDark = Paint().apply { color = 0xFF8B4513.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    
    private val whiteChecker = Paint().apply { color = 0xFFF5DEB3.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val whiteCheckerInner = Paint().apply { color = 0xFFDEB887.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val blackChecker = Paint().apply { color = 0xFF2C2C2C.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val blackCheckerInner = Paint().apply { color = 0xFF1A1A1A.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    
    private val highlightPaint = Paint().apply { color = 0xAA2ECC71.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val selectPaint = Paint().apply { color = 0xAA3498DB.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val diceDot = Paint().apply { color = 0xFF222222.toInt(); style = Paint.Style.FILL; isAntiAlias = true }

    private val rollButton = Button("Roll Dice", 0xFF27AE60.toInt(), null) {}
    private val restartButton = Button("Play Again", 0xFF2980B9.toInt(), null) {}

    init {
        setupUI()
        resetGame()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        buttons.add(Button("‹", 0xFF333344.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        })
        buttons.add(rollButton)
        buttons.add(restartButton)
    }

    private fun resetGame() {
        for (i in 0..23) {
            pointOwner[i] = -1
            pointCount[i] = 0
        }
        barCount[0] = 0
        barCount[1] = 0
        borneOff[0] = 0
        borneOff[1] = 0

        setPoint(23, 0, 2)
        setPoint(12, 0, 5)
        setPoint(7, 0, 3)
        setPoint(5, 0, 5)

        setPoint(0, 1, 2)
        setPoint(11, 1, 5)
        setPoint(16, 1, 3)
        setPoint(18, 1, 5)

        turn = 0
        winner = -1
        rolledThisTurn = false
        diceCount = 0
        selectedPoint = -1
        clearLegalDestinations()
    }

    private fun setPoint(pt: Int, owner: Int, count: Int) {
        pointOwner[pt] = owner
        pointCount[pt] = count
    }

    private fun clearLegalDestinations() {
        for (i in 0..25) legalDestinations[i] = false
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        boardRect.set(Ui.dp(16f), Ui.dp(70f), w - Ui.dp(16f), h - Ui.dp(110f))
        
        val bw = Ui.dp(120f)
        val bh = Ui.dp(44f)
        rollButton.rect.set(w / 2f - bw / 2f, h - Ui.dp(90f), w / 2f + bw / 2f, h - Ui.dp(90f) + bh)
        restartButton.rect.set(w / 2f - bw / 2f, h - Ui.dp(90f), w / 2f + bw / 2f, h - Ui.dp(90f) + bh)
    }

    override fun update(dt: Float) {
        if (winner == -1 && singlePlayer() && turn == 1 && !destroyed) {
            if (!rolledThisTurn) {
                post(400) { rollDice() }
            } else {
                post(600) { makeAiMove() }
            }
        }
    }

    private fun singlePlayer(): Boolean {
        return !session.isOnline && session.players.size <= 1
    }

    private fun rollDice() {
        if (rolledThisTurn || winner != -1) return
        val d1 = Random.nextInt(1, 7)
        val d2 = Random.nextInt(1, 7)
        if (d1 == d2) {
            dice[0] = d1; dice[1] = d1; dice[2] = d1; dice[3] = d1
            diceCount = 4
        } else {
            dice[0] = d1; dice[1] = d2; dice[2] = 0; dice[3] = 0
            diceCount = 2
        }
        for (i in 0..3) diceUsed[i] = false
        rolledThisTurn = true

        if (session.isOnline) {
            session.broadcast("a|roll|$d1|$d2")
        }

        if (!hasAnyValidMove(turn)) {
            post(1000) {
                switchTurn()
            }
        }
    }

    private fun hasAnyValidMove(p: Int): Boolean {
        if (barCount[p] > 0) {
            for (i in 0..3) {
                if (diceCount > 0 && !diceUsed[i] && dice[i] > 0) {
                    val target = if (p == 0) 23 - (dice[i] - 1) else (dice[i] - 1)
                    if (isValidDestination(p, -1, target, dice[i])) return true
                }
            }
            return false
        }

        for (pt in 0..23) {
            if (pointOwner[pt] == p && pointCount[pt] > 0) {
                for (i in 0..3) {
                    if (diceCount > 0 && !diceUsed[i] && dice[i] > 0) {
                        val target = if (p == 0) pt - dice[i] else pt + dice[i]
                        if (isValidDestination(p, pt, target, dice[i])) return true
                    }
                }
            }
        }
        return false
    }

    private fun isValidDestination(p: Int, fromPt: Int, target: Int, dieVal: Int): Boolean {
        if (target < 0 || target > 23) {
            if (!canBearOff(p)) return false
            if (p == 0) {
                if (fromPt == dieVal - 1) return true
                var further = false
                for (i in 5 downTo fromPt + 1) {
                    if (pointOwner[i] == 0 && pointCount[i] > 0) { further = true; break }
                }
                return !further && target == -1
            } else {
                if (fromPt == 23 - (dieVal - 1)) return true
                var further = false
                for (i in 18..fromPt - 1) {
                    if (pointOwner[i] == 1 && pointCount[i] > 0) { further = true; break }
                }
                return !further && target == 24
            }
        }

        if (pointOwner[target] == -1 || pointCount[target] == 0) return true
        if (pointOwner[target] == p) return true
        if (pointCount[target] == 1) return true
        return false
    }

    private fun canBearOff(p: Int): Boolean {
        if (barCount[p] > 0) return false
        if (p == 0) {
            for (i in 6..23) {
                if (pointOwner[i] == 0 && pointCount[i] > 0) return false
            }
        } else {
            for (i in 0..17) {
                if (pointOwner[i] == 1 && pointCount[i] > 0) return false
            }
        }
        return true
    }

    private fun makeAiMove() {
        if (winner != -1 || turn != 1) return
        val validMoves = ArrayList<IntArray>()

        val p = 1
        if (barCount[p] > 0) {
            val from = 24
            for (i in 0..3) {
                if (!diceUsed[i] && dice[i] > 0) {
                    val target = dice[i] - 1
                    if (isValidDestination(p, from, target, dice[i])) {
                        validMoves.add(intArrayOf(24, target, i))
                    }
                }
            }
        } else {
            for (pt in 0..23) {
                if (pointOwner[pt] == p && pointCount[pt] > 0) {
                    for (i in 0..3) {
                        if (!diceUsed[i] && dice[i] > 0) {
                            val target = pt + dice[i]
                            if (isValidDestination(p, pt, target, dice[i])) {
                                validMoves.add(intArrayOf(pt, target, i))
                            }
                        }
                    }
                }
            }
        }

        if (validMoves.isNotEmpty()) {
            val m = validMoves[Random.nextInt(validMoves.size)]
            executeMove(p, m[0], m[1], m[2])
        } else {
            switchTurn()
        }
    }

    private fun executeMove(p: Int, from: Int, target: Int, dieIdx: Int) {
        diceUsed[dieIdx] = true

        if (from == 24 || from == 25) {
            barCount[p]--
        } else {
            pointCount[from]--
            if (pointCount[from] == 0) {
                pointOwner[from] = -1
            }
        }

        if (target < 0 || target > 23) {
            borneOff[p]++
            checkWin()
        } else {
            if (pointOwner[target] != -1 && pointOwner[target] != p && pointCount[target] == 1) {
                val hitOpponent = pointOwner[target]
                barCount[hitOpponent]++
                pointOwner[target] = p
                pointCount[target] = 1
            } else {
                pointOwner[target] = p
                pointCount[target]++
            }
        }

        selectedPoint = -1
        clearLegalDestinations()

        if (allDiceUsed() || !hasAnyValidMove(turn)) {
            switchTurn()
        }
    }

    private fun allDiceUsed(): Boolean {
        for (i in 0..3) {
            if (dice[i] > 0 && !diceUsed[i]) return false
        }
        return true
    }

    private fun switchTurn() {
        turn = 1 - turn
        rolledThisTurn = false
        for (i in 0..3) {
            dice[i] = 0
            diceUsed[i] = false
        }
        diceCount = 0
        selectedPoint = -1
        clearLegalDestinations()
    }

    private fun checkWin() {
        if (borneOff[0] >= 15) winner = 0
        else if (borneOff[1] >= 15) winner = 1
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (e.action != MotionEvent.ACTION_DOWN) return true

        if (winner != -1) return true

        if (session.isOnline && turn != session.localId) return true
        if (singlePlayer() && turn == 1) return true

        val x = e.x
        val y = e.y

        if (!rolledThisTurn && rollButton.rect.contains(x, y)) {
            rollDice()
            return true
        }

        if (!rolledThisTurn) return true

        val p = turn
        val barX = boardRect.centerX() - Ui.dp(20f)
        val barW = Ui.dp(40f)
        val whiteBarRect = RectF(barX, boardRect.centerY(), barX + barW, boardRect.bottom - Ui.dp(10f))
        val blackBarRect = RectF(barX, boardRect.top + Ui.dp(10f), barX + barW, boardRect.centerY())

        if (barCount[p] > 0) {
            val myBarRect = if (p == 0) whiteBarRect else blackBarRect
            if (myBarRect.contains(x, y)) {
                selectedPoint = if (p == 0) 24 else 25
                clearLegalDestinations()
                highlightLegalMovesFor(selectedPoint)
                return true
            }
        }

        for (pt in 0..23) {
            val r = pointRects[pt]
            if (r.contains(x, y)) {
                if (selectedPoint == -1) {
                    if (pointOwner[pt] == p && pointCount[pt] > 0) {
                        selectedPoint = pt
                        clearLegalDestinations()
                        highlightLegalMovesFor(pt)
                    }
                } else {
                    if (legalDestinations[pt]) {
                        val dieVal = abs(pt - (if (selectedPoint == 24 || selectedPoint == 25) (if (p == 0) 24 else -1) else selectedPoint))
                        val dieIdx = findAvailableDie(dieVal)
                        if (dieIdx != -1) {
                            val from = selectedPoint
                            executeMove(p, from, pt, dieIdx)
                            if (session.isOnline) {
                                session.sendToHost("a|move|$from|$pt|$dieIdx")
                            }
                        }
                    } else if (pointOwner[pt] == p && pointCount[pt] > 0) {
                        selectedPoint = pt
                        clearLegalDestinations()
                        highlightLegalMovesFor(pt)
                    } else {
                        selectedPoint = -1
                        clearLegalDestinations()
                    }
                }
                return true
            }
        }

        val bearOffRect = if (p == 0) RectF(boardRect.right - Ui.dp(50f), boardRect.centerY(), boardRect.right - Ui.dp(5f), boardRect.bottom - Ui.dp(10f))
        else RectF(boardRect.right - Ui.dp(50f), boardRect.top + Ui.dp(10f), boardRect.right - Ui.dp(5f), boardRect.centerY())

        if (bearOffRect.contains(x, y) && selectedPoint != -1) {
            if (canBearOff(p)) {
                for (i in 0..3) {
                    if (diceCount > 0 && !diceUsed[i] && dice[i] > 0) {
                        val dieVal = dice[i]
                        val validOff = if (p == 0) selectedPoint == dieVal - 1 else selectedPoint == 23 - (dieVal - 1)
                        if (validOff || isValidDestination(p, selectedPoint, if (p == 0) -1 else 24, dieVal)) {
                            val from = selectedPoint
                            val target = if (p == 0) -1 else 24
                            executeMove(p, from, target, i)
                            if (session.isOnline) {
                                session.sendToHost("a|move|$from|$target|$i")
                            }
                            return true
                        }
                    }
                }
            }
        }

        return true
    }

    private fun highlightLegalMovesFor(pt: Int) {
        val p = turn
        for (i in 0..3) {
            if (!diceUsed[i] && dice[i] > 0) {
                val dieVal = dice[i]
                if (pt == 24 || pt == 25) {
                    val target = if (p == 0) 23 - (dieVal - 1) else (dieVal - 1)
                    if (isValidDestination(p, pt, target, dieVal)) {
                        if (target in 0..23) legalDestinations[target] = true
                    }
                } else {
                    val target = if (p == 0) pt - dieVal else pt + dieVal
                    if (isValidDestination(p, pt, target, dieVal)) {
                        if (target in 0..23) legalDestinations[target] = true
                    }
                }
            }
        }
    }

    private fun findAvailableDie(valNeeded: Int): Int {
        for (i in 0..3) {
            if (!diceUsed[i] && dice[i] == valNeeded) return i
        }
        for (i in 0..3) {
            if (!diceUsed[i] && dice[i] > valNeeded && canBearOff(turn)) return i
        }
        return -1
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split("|")
        if (parts.size >= 3 && parts[0] == "a") {
            if (parts[1] == "roll") {
                val d1 = parts[2].toInt()
                val d2 = parts[3].toInt()
                if (d1 == d2) {
                    dice[0] = d1; dice[1] = d1; dice[2] = d1; dice[3] = d1
                    diceCount = 4
                } else {
                    dice[0] = d1; dice[1] = d2; dice[2] = 0; dice[3] = 0
                    diceCount = 2
                }
                for (i in 0..3) diceUsed[i] = false
                rolledThisTurn = true
            } else if (parts[1] == "move" && parts.size >= 5) {
                val fromPt = parts[2].toInt()
                val targetPt = parts[3].toInt()
                val dieIdx = parts[4].toInt()
                executeMove(turn, fromPt, targetPt, dieIdx)
            }
        }
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        c.drawRect(boardRect, boardBg)
        c.drawRect(boardRect, boardBorder)

        val barX = boardRect.centerX() - Ui.dp(20f)
        val barW = Ui.dp(40f)
        val barRect = RectF(barX, boardRect.top, barX + barW, boardRect.bottom)
        c.drawRect(barRect, barPaint)

        val innerW = boardRect.width() - barW
        val halfW = innerW / 2f
        val pointW = halfW / 6f
        val topH = boardRect.height() * 0.44f

        for (i in 0..23) {
            val isTop = i < 12
            val xStart: Float
            if (i >= 18) {
                xStart = boardRect.left + (23 - i) * pointW
            } else if (i >= 12) {
                xStart = boardRect.left + barW + halfW + (17 - i) * pointW
            } else if (i >= 6) {
                xStart = boardRect.left + (i - 6) * pointW
            } else {
                xStart = boardRect.left + barW + halfW + i * pointW
            }

            pointRects[i].set(xStart, if (isTop) boardRect.top else boardRect.bottom - topH, xStart + pointW, if (isTop) boardRect.top + topH else boardRect.bottom)

            val pPaint = if (i % 2 == 0) triangleLight else triangleDark
            val path = pointPaths[i]
            path.reset()
            if (isTop) {
                path.moveTo(xStart, boardRect.top)
                path.lineTo(xStart + pointW / 2f, boardRect.top + topH)
                path.lineTo(xStart + pointW, boardRect.top)
            } else {
                path.moveTo(xStart, boardRect.bottom)
                path.lineTo(xStart + pointW / 2f, boardRect.bottom - topH)
                path.lineTo(xStart + pointW, boardRect.bottom)
            }
            path.close()
            c.drawPath(path, pPaint)

            if (legalDestinations[i]) {
                c.drawPath(path, highlightPaint)
            }
            if (selectedPoint == i) {
                c.drawPath(path, selectPaint)
            }
        }

        val checkerR = pointW * 0.42f
        for (i in 0..23) {
            val owner = pointOwner[i]
            val count = pointCount[i]
            if (owner != -1 && count > 0) {
                val r = pointRects[i]
                val isTop = i < 12
                val cx = r.centerX()
                for (k in 0 until min(count, 5)) {
                    val cy = if (isTop) r.top + checkerR + k * (checkerR * 1.8f) else r.bottom - checkerR - k * (checkerR * 1.8f)
                    val cPaint = if (owner == 0) whiteChecker else blackChecker
                    val iPaint = if (owner == 0) whiteCheckerInner else blackCheckerInner
                    c.drawCircle(cx, cy, checkerR, cPaint)
                    c.drawCircle(cx, cy, checkerR * 0.7f, iPaint)
                }
                if (count > 5) {
                    val cy = if (isTop) r.top + checkerR + 2 * checkerR else r.bottom - checkerR - 2 * checkerR
                    Ui.textCenter(c, "+${count - 5}", cx, cy, Ui.dp(12f), if (owner == 0) 0xFF222222.toInt() else 0xFFFFFFFF.toInt(), true)
                }
            }
        }

        if (barCount[0] > 0) {
            val cx = boardRect.centerX()
            val cy = boardRect.bottom - Ui.dp(30f)
            c.drawCircle(cx, cy, checkerR, whiteChecker)
            c.drawCircle(cx, cy, checkerR * 0.7f, whiteCheckerInner)
            if (barCount[0] > 1) Ui.textCenter(c, "${barCount[0]}", cx, cy, Ui.dp(12f), 0xFF222222.toInt(), true)
        }
        if (barCount[1] > 0) {
            val cx = boardRect.centerX()
            val cy = boardRect.top + Ui.dp(30f)
            c.drawCircle(cx, cy, checkerR, blackChecker)
            c.drawCircle(cx, cy, checkerR * 0.7f, blackCheckerInner)
            if (barCount[1] > 1) Ui.textCenter(c, "${barCount[1]}", cx, cy, Ui.dp(12f), 0xFFFFFFFF.toInt(), true)
        }

        Ui.textLeft(c, "Off: ${borneOff[0]}", boardRect.right - Ui.dp(70f), boardRect.bottom - Ui.dp(20f), Ui.dp(12f), Ui.TEXT, true)
        Ui.textLeft(c, "Off: ${borneOff[1]}", boardRect.right - Ui.dp(70f), boardRect.top + Ui.dp(25f), Ui.dp(12f), Ui.TEXT, true)

        val turnName = if (turn == 0) "White" else "Black"
        Ui.textCenter(c, if (winner == -1) "$turnName's Turn" else if (winner == 0) "White Wins! 🎉" else "Black Wins! 🎉", width / 2f, Ui.dp(40f), Ui.dp(16f), Ui.TEXT, true)

        if (rolledThisTurn && winner == -1) {
            val diceStartX = width / 2f - Ui.dp(60f)
            val diceY = Ui.dp(75f)
            val dSize = Ui.dp(32f)
            for (i in 0..3) {
                if (dice[i] > 0 && !diceUsed[i]) {
                    val dx = diceStartX + i * Ui.dp(36f)
                    val dRect = RectF(dx, diceY, dx + dSize, diceY + dSize)
                    Ui.roundRect(c, dRect, Ui.dp(6f), 0xFFFFFFFF.toInt())
                    drawDiceDots(c, dRect, dice[i])
                }
            }
        }

        if (winner != -1) {
            rollButton.rect.set(0f, 0f, 0f, 0f)
            restartButton.rect.set(width / 2f - Ui.dp(60f), height - Ui.dp(90f), width / 2f + Ui.dp(60f), height - Ui.dp(46f))
            buttons.draw(c)
        } else if (!rolledThisTurn) {
            rollButton.rect.set(width / 2f - Ui.dp(60f), height - Ui.dp(90f), width / 2f + Ui.dp(60f), height - Ui.dp(46f))
            buttons.draw(c)
        } else {
            rollButton.rect.set(0f, 0f, 0f, 0f)
            buttons.draw(c)
        }
    }

    private fun drawDiceDots(c: Canvas, r: RectF, v: Int) {
        val cx = r.centerX()
        val cy = r.centerY()
        val d = Ui.dp(4f)
        val off = Ui.dp(8f)
        when (v) {
            1 -> c.drawCircle(cx, cy, d, diceDot)
            2 -> {
                c.drawCircle(r.left + off, r.top + off, d, diceDot)
                c.drawCircle(r.right - off, r.bottom - off, d, diceDot)
            }
            3 -> {
                c.drawCircle(r.left + off, r.top + off, d, diceDot)
                c.drawCircle(cx, cy, d, diceDot)
                c.drawCircle(r.right - off, r.bottom - off, d, diceDot)
            }
            4 -> {
                c.drawCircle(r.left + off, r.top + off, d, diceDot)
                c.drawCircle(r.right - off, r.top + off, d, diceDot)
                c.drawCircle(r.left + off, r.bottom - off, d, diceDot)
                c.drawCircle(r.right - off, r.bottom - off, d, diceDot)
            }
            5 -> {
                c.drawCircle(r.left + off, r.top + off, d, diceDot)
                c.drawCircle(r.right - off, r.top + off, d, diceDot)
                c.drawCircle(cx, cy, d, diceDot)
                c.drawCircle(r.left + off, r.bottom - off, d, diceDot)
                c.drawCircle(r.right - off, r.bottom - off, d, diceDot)
            }
            6 -> {
                c.drawCircle(r.left + off, r.top + off, d, diceDot)
                c.drawCircle(r.right - off, r.top + off, d, diceDot)
                c.drawCircle(r.left + off, cy, d, diceDot)
                c.drawCircle(r.right - off, cy, d, diceDot)
                c.drawCircle(r.left + off, r.bottom - off, d, diceDot)
                c.drawCircle(r.right - off, r.bottom - off, d, diceDot)
            }
        }
    }
}
