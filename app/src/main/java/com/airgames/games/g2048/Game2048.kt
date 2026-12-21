// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.g2048

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
import com.airgames.net.Session
import kotlin.math.abs
import kotlin.random.Random

class Game2048(app: com.airgames.core.AppView, session: Session) : Game(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "g2048",
            name = "2048",
            tagline = "Slide and merge to 2048",
            color = 0xFFF4A261.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Puzzle"
        ) { app, session -> Game2048(app, session) }
    }

    private val board = Array(4) { IntArray(4) }
    private val prevBoard = Array(4) { IntArray(4) }
    private var score = 0
    private var prevScore = 0
    private var bestScore = 0
    private var hasMoved = false
    private var hasWon = false
    private var keepPlaying = false
    private var gameOver = false

    private val boardRect = RectF()
    private val cellRects = Array(4) { Array(4) { RectF() } }
    private val scoreRect = RectF()
    private val bestRect = RectF()
    private val buttons = ButtonSet()
    private val backBtn = Button("‹", Ui.CARD2) { app.back() }
    private val newGameBtn = Button("New Game", 0xFFE76F51.toInt()) { startNewGame() }
    private val undoBtn = Button("Undo", 0xFF2A9D8F.toInt()) { undoMove() }
    private val keepPlayingBtn = Button("Keep Playing", 0xFF2A9D8F.toInt()) { onKeepPlaying() }.apply { visible = false }

    private fun onKeepPlaying() {
        keepPlaying = true
        keepPlayingBtn.visible = false
        invalidate()
    }

    // JuiceKit & Stats
    private val floatingTexts = FloatingTextPool(24)
    private val hitStop = HitStop()
    private val tileSprings = Array(4) { Array(4) { SpringValue(1f, stiffness = 360f, damping = 17f) } }
    private val scoreSpring = SpringValue(1f, stiffness = 320f, damping = 16f)
    private var roundStartMs = System.currentTimeMillis()
    private var resultRecorded = false

    private var touchStartX = 0f
    private var touchStartY = 0f
    private val minSwipeDist = 40f

    init {
        loadBestScore()
        startNewGame()
        startLoop()
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
        bestScore = prefs.getInt("g2048_best", 0)
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
            prefs.edit().putInt("g2048_best", bestScore).apply()
        }
    }

    private fun startNewGame() {
        for (r in 0..3) {
            for (c in 0..3) {
                board[r][c] = 0
                prevBoard[r][c] = 0
                tileSprings[r][c].snap(1f)
            }
        }
        score = 0
        prevScore = 0
        hasMoved = false
        hasWon = false
        keepPlaying = false
        keepPlayingBtn.visible = false
        gameOver = false
        hitStop.reset()
        floatingTexts.clear()
        scoreSpring.snap(1f)
        roundStartMs = System.currentTimeMillis()
        resultRecorded = false
        SoundEngine.setIntensity(0.25f)
        spawnTile()
        spawnTile()
        startLoop()
        invalidate()
    }

    private fun saveState() {
        for (r in 0..3) {
            for (c in 0..3) {
                prevBoard[r][c] = board[r][c]
            }
        }
        prevScore = score
        hasMoved = true
    }

    private fun undoMove() {
        if (!hasMoved) return
        for (r in 0..3) {
            for (c in 0..3) {
                board[r][c] = prevBoard[r][c]
            }
        }
        score = prevScore
        hasMoved = false
        gameOver = false
        invalidate()
    }

    private fun spawnTile() {
        val empty = ArrayList<Pair<Int, Int>>()
        for (r in 0..3) {
            for (c in 0..3) {
                if (board[r][c] == 0) empty.add(Pair(r, c))
            }
        }
        if (empty.isNotEmpty()) {
            val (r, c) = empty[Random.nextInt(empty.size)]
            val twoProb = when (Progression.difficulty) {
                0 -> 0.95f
                2 -> 0.80f
                3 -> 0.70f
                else -> 0.90f
            }
            board[r][c] = if (Random.nextFloat() < twoProb) 2 else 4
            tileSprings[r][c].value = 0.25f
            tileSprings[r][c].target = 1f
            tileSprings[r][c].impulse(3.5f)
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val isShortLandscape = w > h * 1.15f && h < Ui.dp(520f)
        val pad = Ui.dp(if (isShortLandscape) 12f else 16f)
        backBtn.rect.set(pad, pad, pad + Ui.dp(42f), pad + Ui.dp(42f))

        val topBarH = Ui.dp(if (isShortLandscape) 56f else 70f)
        val sideBtnW = Ui.dp(136f)
        val boardSize: Float
        val boardLeft: Float
        val boardTop: Float

        if (isShortLandscape) {
            val availH = (h - topBarH - pad * 2).coerceAtLeast(Ui.dp(80f))
            val availW = (w - sideBtnW - pad * 3).coerceAtLeast(Ui.dp(80f))
            boardSize = minOf(availW, availH)
            boardLeft = (w - boardSize - sideBtnW - pad) / 2f
            boardTop = topBarH + (h - topBarH - boardSize) / 2f
        } else {
            val btnBarH = Ui.dp(66f)
            val availH = (h - topBarH - btnBarH - pad * 2).coerceAtLeast(Ui.dp(80f))
            val availW = (w - pad * 2).coerceAtLeast(Ui.dp(80f))
            boardSize = minOf(availW, availH)
            boardLeft = (w - boardSize) / 2f
            boardTop = topBarH + pad + maxOf(0f, (availH - boardSize) / 2f)
        }
        boardRect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)

        val cellPad = maxOf(Ui.dp(4f), boardSize * 0.025f)
        val cellSize = (boardSize - cellPad * 5) / 4f
        for (r in 0..3) {
            for (c in 0..3) {
                val l = boardRect.left + cellPad + c * (cellSize + cellPad)
                val t = boardRect.top + cellPad + r * (cellSize + cellPad)
                cellRects[r][c].set(l, t, l + cellSize, t + cellSize)
            }
        }

        buttons.clear()
        buttons.add(backBtn)
        buttons.add(newGameBtn)
        buttons.add(undoBtn)
        buttons.add(keepPlayingBtn)

        val btnH = Ui.dp(44f)
        if (isShortLandscape) {
            val bx = boardRect.right + pad
            val cy = boardRect.centerY()
            newGameBtn.rect.set(bx, cy - btnH - Ui.dp(6f), bx + sideBtnW, cy - Ui.dp(6f))
            undoBtn.rect.set(bx, cy + Ui.dp(6f), bx + sideBtnW, cy + Ui.dp(6f) + btnH)
        } else {
            val btnY = minOf(boardRect.bottom + Ui.dp(14f), h - btnH - Ui.dp(10f))
            val btnW = (boardSize - Ui.dp(12f)) / 2f
            newGameBtn.rect.set(boardRect.left, btnY, boardRect.left + btnW, btnY + btnH)
            undoBtn.rect.set(boardRect.left + btnW + Ui.dp(12f), btnY, boardRect.right, btnY + btnH)
        }
        keepPlayingBtn.rect.set(
            boardRect.left + Ui.dp(12f),
            boardRect.top + boardSize * 0.56f,
            boardRect.right - Ui.dp(12f),
            boardRect.top + boardSize * 0.56f + Ui.dp(46f)
        )
    }

    override fun update(dt: Float) {
        floatingTexts.update(dt)
        scoreSpring.update(dt)
        for (r in 0..3) {
            for (c in 0..3) {
                tileSprings[r][c].update(dt)
            }
        }
        hitStop.update(dt)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (buttons.onTouch(e, app)) return true
        if (gameOver || (hasWon && !keepPlaying)) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                startNewGame()
                return true
            }
            return true
        }

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = e.x
                touchStartY = e.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - touchStartX
                val dy = e.y - touchStartY
                if (abs(dx) > minSwipeDist || abs(dy) > minSwipeDist) {
                    if (abs(dx) > abs(dy)) {
                        if (dx > 0) slide(Direction.RIGHT) else slide(Direction.LEFT)
                    } else {
                        if (dy > 0) slide(Direction.DOWN) else slide(Direction.UP)
                    }
                }
                return true
            }
        }
        return false
    }

    private enum class Direction { UP, DOWN, LEFT, RIGHT }

    private fun recordRunResult(won: Boolean) {
        if (resultRecorded) return
        resultRecorded = true
        val durationSec = ((System.currentTimeMillis() - roundStartMs) / 1000L).coerceAtLeast(1L)
        GameStats.recordResult(
            gameId = INFO.id,
            score = score,
            won = won,
            durationSec = durationSec,
            difficulty = Progression.difficulty,
            category = INFO.category
        )
        Progression.awardGame(score, bonusCoins = if (won) 25 else 0)
    }

    private fun slide(dir: Direction) {
        var moved = false
        var mergeCount = 0
        var maxMerged = 0
        var newlyWon = false
        saveState()

        fun mergeLine(line: IntArray, onMergeAtIdx: (Int, Int) -> Unit): IntArray {
            val filtered = line.filter { it != 0 }.toMutableList()
            val merged = mutableListOf<Int>()
            var i = 0
            while (i < filtered.size) {
                if (i + 1 < filtered.size && filtered[i] == filtered[i + 1]) {
                    val valMerged = filtered[i] * 2
                    val destIdx = merged.size
                    merged.add(valMerged)
                    score += valMerged
                    mergeCount++
                    if (valMerged > maxMerged) maxMerged = valMerged
                    onMergeAtIdx(destIdx, valMerged)
                    if (valMerged == 2048 && !hasWon) {
                        hasWon = true
                        newlyWon = true
                    }
                    i += 2
                } else {
                    merged.add(filtered[i])
                    i++
                }
            }
            while (merged.size < 4) merged.add(0)
            return merged.toIntArray()
        }

        fun emitMergeJuice(r: Int, c: Int, valMerged: Int) {
            tileSprings[r][c].value = 1.34f
            tileSprings[r][c].target = 1f
            tileSprings[r][c].impulse(2.8f)
            val popupColor = when {
                valMerged >= 512 -> 0xFFFFD166.toInt()
                valMerged >= 128 -> 0xFF4CC9F0.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            val popupScale = when {
                valMerged >= 512 -> 1.4f
                valMerged >= 128 -> 1.2f
                else -> 0.95f
            }
            floatingTexts.spawn(
                cellRects[r][c].centerX(),
                cellRects[r][c].centerY(),
                "+$valMerged",
                popupColor,
                popupScale,
                0.75f
            )
        }

        when (dir) {
            Direction.LEFT -> {
                for (r in 0..3) {
                    val original = board[r].clone()
                    val merged = mergeLine(board[r]) { idx, v -> emitMergeJuice(r, idx, v) }
                    board[r] = merged
                    if (!original.contentEquals(merged)) moved = true
                }
            }
            Direction.RIGHT -> {
                for (r in 0..3) {
                    val original = board[r].clone()
                    val rev = board[r].reversed().toIntArray()
                    val merged = mergeLine(rev) { idx, v -> emitMergeJuice(r, 3 - idx, v) }.reversed().toIntArray()
                    board[r] = merged
                    if (!original.contentEquals(merged)) moved = true
                }
            }
            Direction.UP -> {
                for (c in 0..3) {
                    val original = IntArray(4) { board[it][c] }
                    val merged = mergeLine(original) { idx, v -> emitMergeJuice(idx, c, v) }
                    for (r in 0..3) board[r][c] = merged[r]
                    if (!original.contentEquals(merged)) moved = true
                }
            }
            Direction.DOWN -> {
                for (c in 0..3) {
                    val original = IntArray(4) { board[it][c] }
                    val rev = original.reversed().toIntArray()
                    val merged = mergeLine(rev) { idx, v -> emitMergeJuice(3 - idx, c, v) }.reversed().toIntArray()
                    for (r in 0..3) board[r][c] = merged[r]
                    if (!original.contentEquals(merged)) moved = true
                }
            }
        }

        if (moved) {
            spawnTile()
            saveBestScore()

            var maxTile = 2
            for (r in 0..3) for (c in 0..3) if (board[r][c] > maxTile) maxTile = board[r][c]
            val inten = when {
                maxTile >= 1024 -> 0.95f
                maxTile >= 512 -> 0.80f
                maxTile >= 128 -> 0.60f
                maxTile >= 32 -> 0.42f
                else -> 0.25f
            }
            SoundEngine.setIntensity(inten)

            if (mergeCount > 0) {
                scoreSpring.value = 1.24f
                var tier = 0
                var v = maxMerged
                while (v > 2) {
                    v /= 2
                    tier++
                }
                SoundEngine.merge(tier.coerceIn(1, 12))
                if (maxMerged >= 128) {
                    SoundEngine.perfect(tier.coerceIn(1, 12))
                    hitStop.trigger(if (maxMerged >= 1024) 0.095f else 0.055f)
                } else {
                    SoundEngine.clink()
                }
                SoundEngine.haptic(app, heavy = maxMerged >= 128)
            } else {
                SoundEngine.cardSnap()
            }

            if (newlyWon) {
                keepPlayingBtn.visible = true
                recordRunResult(won = true)
                hitStop.trigger(0.10f)
                SoundEngine.win()
                SoundEngine.cheer()
                SoundEngine.haptic(app, heavy = true)
                floatingTexts.spawn(boardRect.centerX(), boardRect.centerY(), "2048! VICTORY!", 0xFFFFD166.toInt(), 1.5f, 1.3f)
            } else if (!canMove()) {
                gameOver = true
                recordRunResult(won = hasWon)
                SoundEngine.lose()
                SoundEngine.hit()
                SoundEngine.haptic(app, heavy = true)
                floatingTexts.spawn(boardRect.centerX(), boardRect.centerY(), "NO MOVES!", 0xFFFF5C8A.toInt(), 1.3f, 1.1f)
            }
            invalidate()
        } else {
            hasMoved = false
        }
    }

    private fun canMove(): Boolean {
        for (r in 0..3) {
            for (c in 0..3) {
                if (board[r][c] == 0) return true
                if (c < 3 && board[r][c] == board[r][c + 1]) return true
                if (r < 3 && board[r][c] == board[r + 1][c]) return true
            }
        }
        return false
    }

    private fun getTileColor(v: Int): Int = when (v) {
        2 -> 0xFFEEE4DA.toInt()
        4 -> 0xFFEDE0C8.toInt()
        8 -> 0xFFF2B179.toInt()
        16 -> 0xFFF59563.toInt()
        32 -> 0xFFF67C5F.toInt()
        64 -> 0xFFF65E3B.toInt()
        128 -> 0xFFEDCF72.toInt()
        256 -> 0xFFEDCC61.toInt()
        512 -> 0xFFEDC850.toInt()
        1024 -> 0xFFEDC53F.toInt()
        2048 -> 0xFFEDC22E.toInt()
        else -> 0xFF3C3A32.toInt()
    }

    private fun getTileTextColor(v: Int): Int = if (v <= 4) 0xFF776E65.toInt() else 0xFFFFFFFF.toInt()

    override fun draw(c: Canvas) {
        c.drawColor(Ui.BG)

        // Header scores
        val pad = Ui.dp(16f)
        val titleSize = Ui.dp(26f)
        Ui.textLeft(c, "2048", pad + Ui.dp(50f), pad + Ui.dp(21f), titleSize, 0xFFF4A261.toInt(), true)

        val scoreBoxW = Ui.dp(80f)
        val scoreBoxH = Ui.dp(48f)
        val bestX = width - pad - scoreBoxW
        val scoreX = bestX - pad / 2 - scoreBoxW

        scoreRect.set(scoreX, pad, scoreX + scoreBoxW, pad + scoreBoxH)
        bestRect.set(bestX, pad, bestX + scoreBoxW, pad + scoreBoxH)

        val sPop = scoreSpring.value.coerceIn(0.9f, 1.3f)
        c.save()
        c.scale(sPop, sPop, scoreRect.centerX(), scoreRect.centerY())
        Ui.roundRect(c, scoreRect, Ui.dp(8f), Ui.CARD)
        Ui.textCenter(c, "SCORE", scoreRect.centerX(), scoreRect.top + Ui.dp(12f), Ui.dp(10f), Ui.MUTED, true)
        Ui.textCenter(c, score.toString(), scoreRect.centerX(), scoreRect.bottom - Ui.dp(16f), Ui.dp(16f), Ui.TEXT, true)
        c.restore()

        Ui.roundRect(c, bestRect, Ui.dp(8f), Ui.CARD)
        Ui.textCenter(c, "BEST", bestRect.centerX(), bestRect.top + Ui.dp(12f), Ui.dp(10f), Ui.MUTED, true)
        Ui.textCenter(c, bestScore.toString(), bestRect.centerX(), bestRect.bottom - Ui.dp(16f), Ui.dp(16f), Ui.TEXT, true)

        backBtn.draw(c)

        // Board background
        Ui.roundRect(c, boardRect, Ui.dp(12f), Ui.CARD2)

        // Tiles
        for (r in 0..3) {
            for (col in 0..3) {
                val rect = cellRects[r][col]
                val v = board[r][col]
                Ui.roundRect(c, rect, Ui.dp(6f), Ui.CARD)
                if (v > 0) {
                    val ts = tileSprings[r][col].value.coerceIn(0.15f, 1.45f)
                    c.save()
                    c.scale(ts, ts, rect.centerX(), rect.centerY())
                    Ui.roundRect(c, rect, Ui.dp(6f), getTileColor(v))
                    val fontSize = when {
                        v < 100 -> rect.height() * 0.45f
                        v < 1000 -> rect.height() * 0.38f
                        else -> rect.height() * 0.30f
                    }
                    Ui.textCenter(c, v.toString(), rect.centerX(), rect.centerY(), fontSize, getTileTextColor(v), true)
                    c.restore()
                }
            }
        }

        undoBtn.enabled = hasMoved
        buttons.draw(c)
        floatingTexts.draw(c, Ui.dp(18f))

        // Win Overlay
        if (hasWon && !keepPlaying) {
            Ui.fill.color = 0xCC0F1226.toInt()
            c.drawRect(boardRect, Ui.fill)
            Ui.textCenter(c, "You Win!", boardRect.centerX(), boardRect.centerY() - Ui.dp(40f), Ui.dp(36f), 0xFFE9C46A.toInt(), true)
            keepPlayingBtn.visible = true
            keepPlayingBtn.draw(c)
        } else {
            keepPlayingBtn.visible = false
        }

        // Game Over Overlay
        if (gameOver) {
            Ui.fill.color = 0xDD0F1226.toInt()
            c.drawRect(boardRect, Ui.fill)
            Ui.textCenter(c, "Game Over", boardRect.centerX(), boardRect.centerY() - Ui.dp(20f), Ui.dp(36f), 0xFFE76F51.toInt(), true)
            Ui.textCenter(c, "Tap anywhere to restart", boardRect.centerX(), boardRect.centerY() + Ui.dp(25f), Ui.dp(14f), Ui.MUTED, false)
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }
}
