// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.minesweeper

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

class MinesweeperGame(app: com.airgames.core.AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "minesweeper",
            name = "Minesweeper",
            tagline = "Clear tiles, flag the mines",
            color = 0xFF457B9D.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> MinesweeperGame(app, session) }
    }

    private enum class Mode { DIG, FLAG }
    private enum class Difficulty(val cols: Int, val rows: Int, val mines: Int, val label: String) {
        EASY(8, 10, 12, "Easy"),
        MEDIUM(10, 14, 24, "Medium")
    }

    private var diff = Difficulty.EASY
    private var mode = Mode.DIG

    private var cols = diff.cols
    private var rows = diff.rows
    private var totalMines = diff.mines

    // Board state
    // -1 = mine, 0-8 = adjacent mines count
    private var board = Array(14) { IntArray(14) }
    private var revealed = Array(14) { BooleanArray(14) }
    private var flagged = Array(14) { BooleanArray(14) }

    private var firstTap = true
    private var gameOver = false
    private var won = false

    private var timerSeconds = 0f
    private var bestTimeEasy = 9999f
    private var bestTimeMedium = 9999f

    private val buttons = ButtonSet()
    private val boardRect = RectF()
    private val topRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        loadBestTimes()
        resetGame(Difficulty.EASY)
        startLoop()
    }

    private fun loadBestTimes() {
        val prefs = app.context.getSharedPreferences("airgames_scores", 0)
        bestTimeEasy = prefs.getFloat("minesweeper_best_easy", 9999f)
        bestTimeMedium = prefs.getFloat("minesweeper_best_med", 9999f)
    }

    private fun saveBestTime() {
        val prefs = app.context.getSharedPreferences("airgames_scores", 0)
        val editor = prefs.edit()
        if (diff == Difficulty.EASY) {
            if (timerSeconds < bestTimeEasy) {
                bestTimeEasy = timerSeconds
                editor.putFloat("minesweeper_best_easy", bestTimeEasy)
            }
        } else {
            if (timerSeconds < bestTimeMedium) {
                bestTimeMedium = timerSeconds
                editor.putFloat("minesweeper_best_med", bestTimeMedium)
            }
        }
        editor.apply()
    }

    private fun resetGame(newDiff: Difficulty) {
        diff = newDiff
        cols = diff.cols
        rows = diff.rows
        totalMines = diff.mines
        board = Array(14) { IntArray(14) }
        revealed = Array(14) { BooleanArray(14) }
        flagged = Array(14) { BooleanArray(14) }
        firstTap = true
        gameOver = false
        won = false
        timerSeconds = 0f
        setupButtons()
    }

    private fun setupButtons() {
        buttons.clear()
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        val topMargin = Ui.dp(130f)
        val bottomMargin = Ui.dp(110f)
        val availW = (w - Ui.dp(32f)).toFloat()
        val availH = (h - topMargin - bottomMargin).coerceAtLeast(Ui.dp(200f))

        val cellW = availW / cols
        val cellH = availH / rows
        val cellSize = min(cellW, cellH).coerceAtMost(Ui.dp(44f))

        val boardW = cellSize * cols
        val boardH = cellSize * rows
        val boardX = (w - boardW) / 2f
        val boardY = topMargin + (availH - boardH) / 2f

        boardRect.set(boardX, boardY, boardX + boardW, boardY + boardH)
    }

    private fun placeMines(safeC: Int, safeR: Int) {
        var placed = 0
        val rnd = Random(System.currentTimeMillis())
        while (placed < totalMines) {
            val c = rnd.nextInt(cols)
            val r = rnd.nextInt(rows)
            if (kotlin.math.abs(c - safeC) <= 1 && kotlin.math.abs(r - safeR) <= 1) continue
            if (board[c][r] != -1) {
                board[c][r] = -1
                placed++
            }
        }

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (board[c][r] == -1) continue
                var count = 0
                for (dr in -1..1) {
                    for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nc = c + dc
                        val nr = r + dr
                        if (nc in 0 until cols && nr in 0 until rows && board[nc][nr] == -1) {
                            count++
                        }
                    }
                }
                board[c][r] = count
            }
        }
    }

    private fun floodFill(startC: Int, startR: Int) {
        val queue = ArrayList<Pair<Int, Int>>()
        queue.add(Pair(startC, startR))
        revealed[startC][startR] = true

        var head = 0
        while (head < queue.size) {
            val (c, r) = queue[head++]
            if (board[c][r] == 0) {
                for (dr in -1..1) {
                    for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nc = c + dc
                        val nr = r + dr
                        if (nc in 0 until cols && nr in 0 until rows && !revealed[nc][nr] && !flagged[nc][nr]) {
                            revealed[nc][nr] = true
                            if (board[nc][nr] == 0) {
                                queue.add(Pair(nc, nr))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun checkWinCondition() {
        if (gameOver) return
        var allRevealedOrFlagged = true
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (board[c][r] != -1 && !revealed[c][r]) {
                    allRevealedOrFlagged = false
                    break
                }
            }
        }
        if (allRevealedOrFlagged) {
            gameOver = true
            won = true
            saveBestTime()
        }
    }

    override fun update(dt: Float) {
        if (!gameOver && !firstTap) {
            timerSeconds += dt
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (x < Ui.dp(60f) && y < Ui.dp(60f)) {
                return super.onTouch(e)
            }

            val chipY = Ui.dp(65f)
            val chipH = Ui.dp(32f)
            val chipW = Ui.dp(90f)
            val easyX = width / 2f - Ui.dp(95f)
            val medX = width / 2f + Ui.dp(5f)

            if (y >= chipY && y <= chipY + chipH) {
                if (x >= easyX && x <= easyX + chipW) {
                    resetGame(Difficulty.EASY)
                    invalidate()
                    return true
                } else if (x >= medX && x <= medX + chipW) {
                    resetGame(Difficulty.MEDIUM)
                    invalidate()
                    return true
                }
            }

            val btnY = height - Ui.dp(70f)
            val btnW = Ui.dp(140f)
            val btnH = Ui.dp(44f)
            val modeX = (width - btnW) / 2f
            if (y >= btnY && y <= btnY + btnH && x >= modeX && x <= modeX + btnW) {
                mode = if (mode == Mode.DIG) Mode.FLAG else Mode.DIG
                invalidate()
                return true
            }

            if (gameOver) {
                val bannerY = boardRect.centerY() - Ui.dp(40f)
                val btnW2 = Ui.dp(160f)
                val btnH2 = Ui.dp(46f)
                val btnX2 = (width - btnW2) / 2f
                val btnY2 = bannerY + Ui.dp(60f)
                if (x >= btnX2 && x <= btnX2 + btnW2 && y >= btnY2 && y <= btnY2 + btnH2) {
                    resetGame(diff)
                    invalidate()
                    return true
                }
            }

            if (boardRect.contains(x, y) && !gameOver) {
                val cellW = boardRect.width() / cols
                val cellH = boardRect.height() / rows
                val c = ((x - boardRect.left) / cellW).toInt().coerceIn(0, cols - 1)
                val r = ((y - boardRect.top) / cellH).toInt().coerceIn(0, rows - 1)

                if (mode == Mode.FLAG) {
                    if (!revealed[c][r]) {
                        flagged[c][r] = !flagged[c][r]
                    }
                } else {
                    if (flagged[c][r]) return true

                    if (firstTap) {
                        placeMines(c, r)
                        firstTap = false
                    }

                    if (board[c][r] == -1) {
                        revealed[c][r] = true
                        gameOver = true
                        won = false
                        for (rr in 0 until rows) {
                            for (cc in 0 until cols) {
                                if (board[cc][rr] == -1) {
                                    revealed[cc][rr] = true
                                }
                            }
                        }
                    } else {
                        floodFill(c, r)
                        checkWinCondition()
                    }
                }
                invalidate()
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        paint.color = 0xFF1D3557.toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        paint.color = 0xFFF1FAEE.toInt()
        Ui.textCenter(c, "‹", Ui.dp(32f), Ui.dp(32f), Ui.dp(28f), 0xFFF1FAEE.toInt(), true)
        Ui.textCenter(c, "MINESWEEPER", width / 2f, Ui.dp(32f), Ui.dp(20f), 0xFFF1FAEE.toInt(), true)

        val chipY = Ui.dp(65f)
        val chipH = Ui.dp(32f)
        val chipW = Ui.dp(90f)
        val easyX = width / 2f - Ui.dp(95f)
        val medX = width / 2f + Ui.dp(5f)

        Ui.roundRect(c, RectF(easyX, chipY, easyX + chipW, chipY + chipH), Ui.dp(16f),
            if (diff == Difficulty.EASY) 0xFFE63946.toInt() else 0xFF457B9D.toInt())
        Ui.textCenter(c, "Easy", easyX + chipW / 2f, chipY + chipH / 2f, Ui.dp(14f), 0xFFF1FAEE.toInt(), diff == Difficulty.EASY)

        Ui.roundRect(c, RectF(medX, chipY, medX + chipW, chipY + chipH), Ui.dp(16f),
            if (diff == Difficulty.MEDIUM) 0xFFE63946.toInt() else 0xFF457B9D.toInt())
        Ui.textCenter(c, "Medium", medX + chipW / 2f, chipY + chipH / 2f, Ui.dp(14f), 0xFFF1FAEE.toInt(), diff == Difficulty.MEDIUM)

        val infoY = Ui.dp(105f)
        var flagsCount = 0
        for (r in 0 until rows) {
            for (colIdx in 0 until cols) {
                if (flagged[colIdx][r]) flagsCount++
            }
        }
        val remainingMines = totalMines - flagsCount
        val best = if (diff == Difficulty.EASY) bestTimeEasy else bestTimeMedium
        val bestStr = if (best > 990f) "--" else "${best.toInt()}s"

        Ui.textLeft(c, "💣 $remainingMines", Ui.dp(24f), infoY, Ui.dp(14f), 0xFFF1FAEE.toInt(), true)
        Ui.textCenter(c, "⏱️ ${timerSeconds.toInt()}s", width / 2f, infoY, Ui.dp(14f), 0xFFF1FAEE.toInt(), true)
        val bestText = "🏆 $bestStr"
        val bestW = paint.measureText(bestText)
        Ui.textLeft(c, bestText, width.toFloat() - Ui.dp(24f) - bestW, infoY, Ui.dp(14f), 0xFFF1FAEE.toInt(), true)

        val cellW = boardRect.width() / cols
        val cellH = boardRect.height() / rows

        for (r in 0 until rows) {
            for (colIdx in 0 until cols) {
                val cx = boardRect.left + colIdx * cellW
                val cy = boardRect.top + r * cellH
                val cellRect = RectF(cx + Ui.dp(1.5f), cy + Ui.dp(1.5f), cx + cellW - Ui.dp(1.5f), cy + cellH - Ui.dp(1.5f))

                if (revealed[colIdx][r]) {
                    if (board[colIdx][r] == -1) {
                        Ui.roundRect(c, cellRect, Ui.dp(4f), 0xFFE63946.toInt())
                        Ui.textCenter(c, "💣", cellRect.centerX(), cellRect.centerY(), cellW * 0.5f, 0xFFF1FAEE.toInt(), true)
                    } else {
                        Ui.roundRect(c, cellRect, Ui.dp(4f), 0xFFA8DADC.toInt())
                        val count = board[colIdx][r]
                        if (count > 0) {
                            val color = when (count) {
                                1 -> 0xFF1D3557.toInt()
                                2 -> 0xFF2A9D8F.toInt()
                                3 -> 0xFFE76F51.toInt()
                                4 -> 0xFF457B9D.toInt()
                                else -> 0xFFD90429.toInt()
                            }
                            Ui.textCenter(c, count.toString(), cellRect.centerX(), cellRect.centerY(), cellW * 0.55f, color, true)
                        }
                    }
                } else {
                    Ui.roundRect(c, cellRect, Ui.dp(4f), 0xFF457B9D.toInt())
                    if (flagged[colIdx][r]) {
                        Ui.textCenter(c, "🚩", cellRect.centerX(), cellRect.centerY(), cellW * 0.5f, 0xFFF1FAEE.toInt(), true)
                    }
                }
            }
        }

        val btnY = height - Ui.dp(70f)
        val btnW = Ui.dp(150f)
        val btnH = Ui.dp(44f)
        val modeX = (width - btnW) / 2f
        val modeRect = RectF(modeX, btnY, modeX + btnW, btnY + btnH)
        Ui.roundRect(c, modeRect, Ui.dp(22f), if (mode == Mode.DIG) 0xFF2A9D8F.toInt() else 0xFFE76F51.toInt())
        val modeLabel = if (mode == Mode.DIG) "⛏️ Mode: DIG" else "🚩 Mode: FLAG"
        Ui.textCenter(c, modeLabel, modeRect.centerX(), modeRect.centerY(), Ui.dp(15f), 0xFFF1FAEE.toInt(), true)

        if (gameOver) {
            val bannerW = Ui.dp(280f)
            val bannerH = Ui.dp(140f)
            val bannerX = (width - bannerW) / 2f
            val bannerY = boardRect.centerY() - bannerH / 2f
            val bannerRect = RectF(bannerX, bannerY, bannerX + bannerW, bannerY + bannerH)

            Ui.roundRect(c, bannerRect, Ui.dp(16f), 0xEE1D3557.toInt())
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = Ui.dp(3f)
            paint.color = if (won) 0xFF2A9D8F.toInt() else 0xFFE63946.toInt()
            c.drawRoundRect(bannerRect, Ui.dp(16f), Ui.dp(16f), paint)
            paint.style = Paint.Style.FILL

            val msg = if (won) "🎉 YOU WIN! 🎉" else "💥 GAME OVER 💥"
            Ui.textCenter(c, msg, bannerRect.centerX(), bannerY + Ui.dp(35f), Ui.dp(20f), 0xFFF1FAEE.toInt(), true)

            val subMsg = if (won) "Time: ${timerSeconds.toInt()}s" else "Better luck next time!"
            Ui.textCenter(c, subMsg, bannerRect.centerX(), bannerY + Ui.dp(68f), Ui.dp(14f), 0xFFA8DADC.toInt(), false)

            val btnW2 = Ui.dp(160f)
            val btnH2 = Ui.dp(40f)
            val btnX2 = bannerRect.centerX() - btnW2 / 2f
            val btnY2 = bannerY + Ui.dp(88f)
            Ui.roundRect(c, RectF(btnX2, btnY2, btnX2 + btnW2, btnY2 + btnH2), Ui.dp(20f), 0xFF457B9D.toInt())
            Ui.textCenter(c, "Play Again", bannerRect.centerX(), btnY2 + btnH2 / 2f, Ui.dp(14f), 0xFFF1FAEE.toInt(), true)
        }
    }
}
