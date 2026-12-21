// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.battleship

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

class SeaBattleGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "battleship",
            name = "Sea Battle",
            tagline = "Sink the enemy fleet",
            color = 0xFF1D3557.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 2,
            category = "Board"
        ) { app, session -> SeaBattleGame(app, session) }

        private const val PHASE_SETUP = 0
        private const val PHASE_BATTLE = 1
    }

    private val GRID_SIZE = 8
    private val shipSizes = intArrayOf(4, 3, 3, 2, 2)

    private val p0Grid = Array(GRID_SIZE) { IntArray(GRID_SIZE) }
    private val p1Grid = Array(GRID_SIZE) { IntArray(GRID_SIZE) }

    private val p0Ships = ArrayList<Ship>()
    private val p1Ships = ArrayList<Ship>()

    private var turn = 0
    private var winner = -1
    private var phase = PHASE_SETUP

    private var p0Shots = 0
    private var p1Shots = 0

    private val botHitQueue = ArrayList<Int>()
    private var botLastHit: Int = -1

    private val buttons = ButtonSet()
    private val p0BoardRect = RectF()
    private val p1BoardRect = RectF()
    private val p0CellRects = Array(GRID_SIZE) { Array(GRID_SIZE) { RectF() } }
    private val p1CellRects = Array(GRID_SIZE) { Array(GRID_SIZE) { RectF() } }

    private val bgPaint = Paint().apply { color = 0xFF0B132B.toInt(); style = Paint.Style.FILL }
    private val gridBgPaint = Paint().apply { color = 0xFF1C2541.toInt(); style = Paint.Style.FILL }
    private val gridLinePaint = Paint().apply { color = 0xFF3A506B.toInt(); strokeWidth = Ui.dp(1.5f); style = Paint.Style.STROKE; isAntiAlias = true }
    private val shipPaint = Paint().apply { color = 0xFF457B9D.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val missPaint = Paint().apply { color = 0xFFA8DADC.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val hitPaint = Paint().apply { color = 0xFFE63946.toInt(); style = Paint.Style.FILL; isAntiAlias = true }
    private val sunkPaint = Paint().apply { color = 0xFF1D3557.toInt(); style = Paint.Style.FILL; isAntiAlias = true }

    data class Ship(val size: Int, val cells: ArrayList<Int>, var sunk: Boolean = false) {
        fun isDestroyed(grid: Array<IntArray>): Boolean {
            for (idx in cells) {
                val r = idx / 8
                val c = idx % 8
                if (grid[r][c] != 3 && grid[r][c] != 4) return false
            }
            return true
        }
    }

    init {
        resetGame()
        setupUI()
        startLoop()
    }

    private fun setupUI() {
        buttons.clear()
        buttons.add(Button("‹", 0xFF1D3557.toInt(), null) {
            app.back()
        }.apply {
            rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(52f), Ui.dp(52f))
        })

        if (phase == PHASE_SETUP) {
            buttons.add(Button("Reshuffle Fleet", 0xFF457B9D.toInt(), "Randomize positions") {
                placeFleet(p0Grid, p0Ships)
                if (!session.isOnline) {
                    placeFleet(p1Grid, p1Ships)
                }
                invalidate()
            }.apply {
                rect.set(Ui.dp(70f), Ui.dp(12f), Ui.dp(220f), Ui.dp(52f))
            })

            buttons.add(Button("Start Battle!", 0xFFE63946.toInt(), "Begin firing") {
                phase = PHASE_BATTLE
                setupUI()
                invalidate()
            }.apply {
                rect.set(width - Ui.dp(140f), Ui.dp(12f), width - Ui.dp(12f), Ui.dp(52f))
            })
        } else if (winner != -1) {
            buttons.add(Button("Play Again", 0xFFE63946.toInt(), "New battle") {
                resetGame()
                setupUI()
                invalidate()
            }.apply {
                rect.set(width / 2f - Ui.dp(90f), height - Ui.dp(70f), width / 2f + Ui.dp(90f), height - Ui.dp(20f))
            })
        }
    }

    private fun resetGame() {
        phase = PHASE_SETUP
        turn = 0
        winner = -1
        p0Shots = 0
        p1Shots = 0
        botHitQueue.clear()
        botLastHit = -1

        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                p0Grid[r][c] = 0
                p1Grid[r][c] = 0
            }
        }
        placeFleet(p0Grid, p0Ships)
        placeFleet(p1Grid, p1Ships)
        setupUI()
    }

    private fun placeFleet(grid: Array<IntArray>, ships: ArrayList<Ship>) {
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                grid[r][c] = 0
            }
        }
        ships.clear()

        for (size in shipSizes) {
            var placed = false
            var attempts = 0
            while (!placed && attempts < 200) {
                attempts++
                val horizontal = Random.nextBoolean()
                val r = Random.nextInt(GRID_SIZE)
                val c = Random.nextInt(GRID_SIZE)

                if (canPlaceShip(grid, r, c, size, horizontal)) {
                    val cells = ArrayList<Int>()
                    for (i in 0 until size) {
                        val nr = if (horizontal) r else r + i
                        val nc = if (horizontal) c + i else c
                        grid[nr][nc] = 1
                        cells.add(nr * GRID_SIZE + nc)
                    }
                    ships.add(Ship(size, cells))
                    placed = true
                }
            }
        }
    }

    private fun canPlaceShip(grid: Array<IntArray>, r: Int, c: Int, size: Int, horizontal: Boolean): Boolean {
        if (horizontal && c + size > GRID_SIZE) return false
        if (!horizontal && r + size > GRID_SIZE) return false

        for (i in 0 until size) {
            val nr = if (horizontal) r else r + i
            val nc = if (horizontal) c + i else c
            if (grid[nr][nc] != 0) return false

            for (dr in -1..1) {
                for (dc in -1..1) {
                    val tr = nr + dr
                    val tc = nc + dc
                    if (tr in 0 until GRID_SIZE && tc in 0 until GRID_SIZE) {
                        if (grid[tr][tc] == 1) return false
                    }
                }
            }
        }
        return true
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        val boardSize = min(w - Ui.dp(40f), (h - Ui.dp(160f)) / 2f)
        val left = (w - boardSize) / 2f

        p0BoardRect.set(left, Ui.dp(70f), left + boardSize, Ui.dp(70f) + boardSize)
        p1BoardRect.set(left, Ui.dp(90f) + boardSize, left + boardSize, Ui.dp(90f) + boardSize * 2f)

        val cell0W = boardSize / GRID_SIZE
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                p0CellRects[r][c].set(
                    p0BoardRect.left + c * cell0W,
                    p0BoardRect.top + r * cell0W,
                    p0BoardRect.left + (c + 1) * cell0W,
                    p0BoardRect.top + (r + 1) * cell0W
                )
                p1CellRects[r][c].set(
                    p1BoardRect.left + c * cell0W,
                    p1BoardRect.top + r * cell0W,
                    p1BoardRect.left + (c + 1) * cell0W,
                    p1BoardRect.top + (r + 1) * cell0W
                )
            }
        }
        setupUI()
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        Ui.textCenter(c, if (phase == PHASE_SETUP) "Arrange Your Fleet" else "Sea Battle", width / 2f, Ui.dp(32f), Ui.dp(20f), 0xFFF1FAEE.toInt(), true)

        c.drawRect(p0BoardRect, gridBgPaint)
        Ui.textLeft(c, "Your Fleet", p0BoardRect.left, p0BoardRect.top - Ui.dp(6f), Ui.dp(13f), 0xFFA8DADC.toInt(), true)
        drawGrid(c, p0Grid, p0CellRects, showShips = true)

        c.drawRect(p1BoardRect, gridBgPaint)
        val enemyTitle = if (session.isOnline) {
            if (session.localId == 0) "Enemy Radar (P1)" else "Enemy Radar (P0)"
        } else {
            "Enemy Radar (Target)"
        }
        Ui.textLeft(c, enemyTitle, p1BoardRect.left, p1BoardRect.top - Ui.dp(6f), Ui.dp(13f), 0xFFE63946.toInt(), true)
        drawGrid(c, p1Grid, p1CellRects, showShips = session.isOnline && winner != -1)

        if (phase == PHASE_BATTLE && winner == -1) {
            val myTurn = if (session.isOnline) {
                (session.localId == 0 && turn == 0) || (session.localId != 0 && turn == 1)
            } else {
                turn == 0
            }
            val statusText = if (myTurn) "Your Turn - Tap Enemy Grid to Fire!" else "Enemy's Turn..."
            Ui.textCenter(c, statusText, width / 2f, p0BoardRect.top - Ui.dp(24f), Ui.dp(14f), 0xFFFFD166.toInt(), true)
        } else if (winner != -1) {
            val winText = if (winner == 0) {
                if (session.isOnline && session.localId == 1) "Defeat!" else "Victory! Fleet Sunk!"
            } else {
                if (session.isOnline && session.localId == 0) "Defeat!" else "Enemy Sunk Your Fleet!"
            }
            Ui.textCenter(c, winText, width / 2f, p0BoardRect.top - Ui.dp(24f), Ui.dp(18f), 0xFFE63946.toInt(), true)
        }

        buttons.draw(c)
    }

    private fun drawGrid(canvas: Canvas, grid: Array<IntArray>, cellRects: Array<Array<RectF>>, showShips: Boolean) {
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                val rect = cellRects[r][c]
                val state = grid[r][c]

                canvas.drawRect(rect, gridLinePaint)

                if (state == 1 && showShips) {
                    canvas.drawRect(rect.left + Ui.dp(2f), rect.top + Ui.dp(2f), rect.right - Ui.dp(2f), rect.bottom - Ui.dp(2f), shipPaint)
                } else if (state == 2) {
                    canvas.drawCircle(rect.centerX(), rect.centerY(), rect.width() * 0.2f, missPaint)
                } else if (state == 3) {
                    canvas.drawRect(rect.left + Ui.dp(3f), rect.top + Ui.dp(3f), rect.right - Ui.dp(3f), rect.bottom - Ui.dp(3f), hitPaint)
                } else if (state == 4) {
                    canvas.drawRect(rect.left + Ui.dp(2f), rect.top + Ui.dp(2f), rect.right - Ui.dp(2f), rect.bottom - Ui.dp(2f), sunkPaint)
                }
            }
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true

        if (e.action == MotionEvent.ACTION_UP) {
            if (phase == PHASE_BATTLE && winner == -1) {
                val myTurn = if (session.isOnline) {
                    (session.localId == 0 && turn == 0) || (session.localId != 0 && turn == 1)
                } else {
                    turn == 0
                }

                if (myTurn) {
                    val x = e.x
                    val y = e.y
                    if (p1BoardRect.contains(x, y)) {
                        val cellW = p1BoardRect.width() / GRID_SIZE
                        val c = ((x - p1BoardRect.left) / cellW).toInt()
                        val r = ((y - p1BoardRect.top) / cellW).toInt()
                        if (r in 0 until GRID_SIZE && c in 0 until GRID_SIZE) {
                            fireAt(r, c)
                        }
                    }
                }
            }
        }
        return true
    }

    private fun fireAt(r: Int, c: Int) {
        val targetGrid = if (session.isOnline) {
            if (session.localId == 0) p1Grid else p0Grid
        } else {
            p1Grid
        }

        if (targetGrid[r][c] == 2 || targetGrid[r][c] == 3 || targetGrid[r][c] == 4) {
            return
        }

        if (session.isOnline) {
            val idx = r * GRID_SIZE + c
            session.sendToHost("a|fire|$idx")
            return
        }

        processShot(r, c, p1Grid, p1Ships)
        if (winner == -1) {
            turn = 1
            post(600) {
                botTurn()
            }
        }
        invalidate()
    }

    private fun processShot(r: Int, c: Int, grid: Array<IntArray>, ships: ArrayList<Ship>): Boolean {
        if (grid[r][c] == 1) {
            grid[r][c] = 3
            checkSunk(grid, ships)
            checkWinCondition()
            return true
        } else if (grid[r][c] == 0) {
            grid[r][c] = 2
            return false
        }
        return false
    }

    private fun checkSunk(grid: Array<IntArray>, ships: ArrayList<Ship>) {
        for (ship in ships) {
            if (!ship.sunk && ship.isDestroyed(grid)) {
                ship.sunk = true
                for (idx in ship.cells) {
                    grid[idx / GRID_SIZE][idx % GRID_SIZE] = 4
                }
            }
        }
    }

    private fun checkWinCondition() {
        var p0AllSunk = true
        for (ship in p0Ships) {
            if (!ship.sunk) p0AllSunk = false
        }
        var p1AllSunk = true
        for (ship in p1Ships) {
            if (!ship.sunk) p1AllSunk = false
        }

        if (p1AllSunk) {
            winner = 0
            setupUI()
        } else if (p0AllSunk) {
            winner = 1
            setupUI()
        }
    }

    private fun botTurn() {
        if (winner != -1 || phase != PHASE_BATTLE) return

        var r = -1
        var c = -1

        while (botHitQueue.isNotEmpty()) {
            val idx = botHitQueue.removeAt(0)
            val tr = idx / GRID_SIZE
            val tc = idx % GRID_SIZE
            if (p0Grid[tr][tc] == 0 || p0Grid[tr][tc] == 1) {
                r = tr
                c = tc
                break
            }
        }

        if (r == -1 || c == -1) {
            val available = ArrayList<Int>()
            for (tr in 0 until GRID_SIZE) {
                for (tc in 0 until GRID_SIZE) {
                    if (p0Grid[tr][tc] == 0 || p0Grid[tr][tc] == 1) {
                        available.add(tr * GRID_SIZE + tc)
                    }
                }
            }
            if (available.isNotEmpty()) {
                val chosen = available[Random.nextInt(available.size)]
                r = chosen / GRID_SIZE
                c = chosen % GRID_SIZE
            }
        }

        if (r != -1 && c != -1) {
            val hit = (p0Grid[r][c] == 1)
            processShot(r, c, p0Grid, p0Ships)
            if (hit) {
                botLastHit = r * GRID_SIZE + c
                val adj = intArrayOf(-1, 0, 1, 0, 0, -1, 0, 1)
                for (i in 0 until 4) {
                    val nr = r + adj[i * 2]
                    val nc = c + adj[i * 2 + 1]
                    if (nr in 0 until GRID_SIZE && nc in 0 until GRID_SIZE) {
                        if (p0Grid[nr][nc] == 0 || p0Grid[nr][nc] == 1) {
                            botHitQueue.add(nr * GRID_SIZE + nc)
                        }
                    }
                }
            }
            turn = 0
            invalidate()
        }
    }

    override fun onNetMessage(from: Int, msg: String) {
        if (msg.startsWith("a|")) {
            val parts = msg.split("|")
            val cmd = parts.getOrNull(1) ?: return

            if (cmd == "fire" && session.isHost) {
                val idx = parts.getOrNull(2)?.toIntOrNull() ?: return
                val r = idx / GRID_SIZE
                val c = idx % GRID_SIZE

                val targetGrid = if (from == 0) p1Grid else p0Grid
                val targetShips = if (from == 0) p1Ships else p0Ships

                processShot(r, c, targetGrid, targetShips)
                turn = if (turn == 0) 1 else 0
                broadcastState()
                invalidate()
            } else if (cmd == "restart" && session.isHost) {
                resetGame()
                broadcastState()
                invalidate()
            }
        } else if (msg.startsWith("s|")) {
            val parts = msg.split("|")
            if (parts.size >= 7) {
                p0Shots = parts[1].toInt()
                p1Shots = parts[2].toInt()
                turn = parts[5].toInt()
                winner = parts[6].toInt()
                setupUI()
                invalidate()
            }
        }
    }

    private fun broadcastState() {
        if (!session.isHost) return
        val msg = "s|$p0Shots|$p1Shots|0|0|$turn|$winner"
        session.broadcast(msg)
    }

    override fun update(dt: Float) {}

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
