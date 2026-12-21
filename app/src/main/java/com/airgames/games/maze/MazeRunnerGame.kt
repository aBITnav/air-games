// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.maze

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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class MazeRunnerGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "maze",
            name = "Maze Runner",
            tagline = "Escape generated neon mazes",
            color = 0xFF38B000.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> MazeRunnerGame(app, session) }

        const val STATE_PLAYING = 0
        const val STATE_WON = 1
    }

    private var level = 1
    private var mazeSize = 11 // 11x11, 13x13, 15x15, 17x17...
    private var grid = Array(1) { IntArray(1) } // 1 = wall, 0 = path
    private var playerX = 1
    private var playerY = 1
    private var goalX = 9
    private var goalY = 9
    private val breadcrumbs = ArrayList<Pair<Int, Int>>()

    private var gameState = STATE_PLAYING // 0: playing, 1: won
    private var elapsedTime = 0f
    private var levelWonTimer = 0f

    private val buttons = ButtonSet()
    private val backBtn = Button("‹", 0xFF222222.toInt()) {
        app.back()
    }
    private val newGameBtn = Button("New Maze", 0xFF38B000.toInt()) {
        initMaze()
    }

    private var boardLeft = 0f
    private var boardTop = 0f
    private var cellSize = 0f

    // Touch gesture tracking
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var isDragging = false

    // Pre-allocated paints & rects for zero allocations in draw()
    private val wallPaint = Paint().apply {
        color = 0xFF1C221C.toInt()
        style = Paint.Style.FILL
    }
    private val pathPaint = Paint().apply {
        color = 0xFF0D120D.toInt()
        style = Paint.Style.FILL
    }
    private val goalPaint = Paint().apply {
        color = 0xFF00F5D4.toInt()
        style = Paint.Style.FILL
    }
    private val playerPaint = Paint().apply {
        color = 0xFF38B000.toInt()
        style = Paint.Style.FILL
    }
    private val breadcrumbPaint = Paint().apply {
        color = 0x6638B000.toInt()
        style = Paint.Style.FILL
    }
    private val cellRect = RectF()

    init {
        initMaze()
        startLoop()
    }

    private fun initMaze() {
        mazeSize = 11 + (level - 1) * 2
        if (mazeSize > 25) mazeSize = 25 // cap at 25x25
        grid = Array(mazeSize) { IntArray(mazeSize) { 1 } }

        // Recursive backtracker
        val visited = Array(mazeSize) { BooleanArray(mazeSize) }
        fun carve(x: Int, y: Int) {
            visited[y][x] = true
            grid[y][x] = 0

            val dirs = listOf(
                Pair(0, -2), Pair(0, 2), Pair(-2, 0), Pair(2, 0)
            ).shuffled(Random(Random.nextLong()))

            for (d in dirs) {
                val nx = x + d.first
                val ny = y + d.second
                if (nx in 1 until mazeSize - 1 && ny in 1 until mazeSize - 1 && !visited[ny][nx]) {
                    grid[y + d.second / 2][x + d.first / 2] = 0
                    carve(nx, ny)
                }
            }
        }

        carve(1, 1)

        playerX = 1
        playerY = 1
        goalX = mazeSize - 2
        goalY = mazeSize - 2
        grid[goalY][goalX] = 0
        // Ensure starting & goal surroundings are open
        grid[1][1] = 0
        grid[goalY][goalX] = 0

        breadcrumbs.clear()
        breadcrumbs.add(Pair(playerX, playerY))

        gameState = STATE_PLAYING
        elapsedTime = 0f
        levelWonTimer = 0f
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return

        val sidePad = Ui.dp(16f)
        val topArea = Ui.dp(120f)
        val bottomArea = Ui.dp(90f)

        val availW = w - sidePad * 2
        val availH = h - topArea - bottomArea

        val boardDim = min(availW, availH)
        boardLeft = (w - boardDim) / 2f
        boardTop = topArea + (availH - boardDim) / 2f
        cellSize = boardDim / mazeSize

        buttons.clear()
        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))
        buttons.add(backBtn)

        val btnW = Ui.dp(130f)
        val btnH = Ui.dp(48f)
        val btnX = (w - btnW) / 2f
        val btnY = h - Ui.dp(70f)
        newGameBtn.rect.set(btnX, btnY, btnX + btnW, btnY + btnH)
        buttons.add(newGameBtn)
    }

    override fun update(dt: Float) {
        if (gameState == STATE_PLAYING) {
            elapsedTime += dt
        } else if (gameState == STATE_WON) {
            levelWonTimer += dt
            if (levelWonTimer > 1.2f) {
                level++
                initMaze()
            }
        }
        invalidate()
    }

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Draw header
        Ui.textCenter(c, "MAZE RUNNER", width / 2f, Ui.dp(32f), Ui.dp(22f), Ui.TEXT, true)
        Ui.textCenter(c, "Level $level  •  Time: ${elapsedTime.toInt()}s", width / 2f, Ui.dp(64f), Ui.dp(14f), Ui.MUTED, false)

        // Draw board background
        val boardDim = cellSize * mazeSize
        cellRect.set(boardLeft, boardTop, boardLeft + boardDim, boardTop + boardDim)
        Ui.roundRect(c, cellRect, Ui.dp(8f), Ui.CARD)

        // Draw maze cells
        for (y in 0 until mazeSize) {
            for (x in 0 until mazeSize) {
                val left = boardLeft + x * cellSize
                val top = boardTop + y * cellSize
                cellRect.set(left + 1f, top + 1f, left + cellSize - 1f, top + cellSize - 1f)
                if (grid[y][x] == 1) {
                    c.drawRect(cellRect, wallPaint)
                } else {
                    c.drawRect(cellRect, pathPaint)
                }
            }
        }

        // Draw breadcrumbs
        for (bc in breadcrumbs) {
            val cx = boardLeft + (bc.first + 0.5f) * cellSize
            val cy = boardTop + (bc.second + 0.5f) * cellSize
            c.drawCircle(cx, cy, cellSize * 0.2f, breadcrumbPaint)
        }

        // Draw goal
        val gx = boardLeft + (goalX + 0.5f) * cellSize
        val gy = boardTop + (goalY + 0.5f) * cellSize
        c.drawCircle(gx, gy, cellSize * 0.38f, goalPaint)

        // Draw player
        val px = boardLeft + (playerX + 0.5f) * cellSize
        val py = boardTop + (playerY + 0.5f) * cellSize
        c.drawCircle(px, py, cellSize * 0.4f, playerPaint)

        // If won overlay
        if (gameState == STATE_WON) {
            cellRect.set(boardLeft, boardTop, boardLeft + boardDim, boardTop + boardDim)
            Ui.roundRect(c, cellRect, Ui.dp(8f), 0xAA0D120D.toInt())
            Ui.textCenter(c, "LEVEL CLEARED!", width / 2f, boardTop + boardDim / 2f - Ui.dp(12f), Ui.dp(24f), 0xFF00F5D4.toInt(), true)
            Ui.textCenter(c, "Advancing to next level...", width / 2f, boardTop + boardDim / 2f + Ui.dp(16f), Ui.dp(14f), Ui.TEXT, false)
        }

        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (gameState != STATE_PLAYING) return true

        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = e.x
                touchStartY = e.y
                isDragging = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return true
                val dx = e.x - touchStartX
                val dy = e.y - touchStartY
                val threshold = Ui.dp(24f)

                if (abs(dx) > threshold || abs(dy) > threshold) {
                    if (abs(dx) > abs(dy)) {
                        if (dx > 0) movePlayer(1, 0) else movePlayer(-1, 0)
                    } else {
                        if (dy > 0) movePlayer(0, 1) else movePlayer(0, -1)
                    }
                    touchStartX = e.x
                    touchStartY = e.y
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                return true
            }
        }
        return false
    }

    private fun movePlayer(dx: Int, dy: Int) {
        val nx = playerX + dx
        val ny = playerY + dy
        if (nx in 0 until mazeSize && ny in 0 until mazeSize && grid[ny][nx] == 0) {
            playerX = nx
            playerY = ny
            val pos = Pair(playerX, playerY)
            if (!breadcrumbs.contains(pos)) {
                breadcrumbs.add(pos)
                if (breadcrumbs.size > 50) breadcrumbs.removeAt(0)
            }

            if (playerX == goalX && playerY == goalY) {
                gameState = STATE_WON
                levelWonTimer = 0f
                stopLoop()
            }
            invalidate()
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
