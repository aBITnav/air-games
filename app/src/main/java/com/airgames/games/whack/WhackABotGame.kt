// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.whack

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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class WhackABotGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "whack",
            name = "Whack-a-Bot",
            tagline = "Tap fast, dodge the bombs",
            color = 0xFFFFBE0B.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Arcade"
        ) { app, session -> WhackABotGame(app, session) }
    }

    private enum class State { MENU, PLAYING, GAMEOVER }
    private var state = State.MENU

    // Game variables
    private var score = 0
    private var bestScore = 0
    private var combo = 0
    private var maxCombo = 0
    private var timeLeft = 45f
    private val totalTime = 45f

    // Pods (3x3 grid)
    private class Pod {
        var x = 0f
        var y = 0f
        var radius = 0f
        var botType = 0 // 0: none, 1: standard, 2: golden, 3: bomb
        var popTimer = 0f
        var maxPopTime = 1.2f
        var hitState = 0 // 0: normal, 1: hit (+), 2: bomb (-)
        var hitAnim = 0f
    }
    private val pods = Array(9) { Pod() }

    // Floating text popups
    private class PopText {
        var text = ""
        var x = 0f
        var y = 0f
        var alpha = 1f
        var color = 0xFFFFFFFF.toInt()
        var active = false
    }
    private val popTexts = Array(6) { PopText() }
    private var nextPopIdx = 0

    // Spawn timer
    private var spawnTimer = 0f
    private var spawnInterval = 0.8f

    // UI & Layout
    private val backButton = Button("‹", Ui.CARD2, null) {
        app.back()
    }
    private val menuButtons = ButtonSet()
    private val gameOverButtons = ButtonSet()

    // Reusable paints & rects to avoid allocation in draw()
    private val rectF = RectF()
    private val bgPaint = Paint().apply { color = Ui.BG; style = Paint.Style.FILL }
    private val cardPaint = Paint().apply { color = Ui.CARD; style = Paint.Style.FILL }
    private val card2Paint = Paint().apply { color = Ui.CARD2; style = Paint.Style.FILL }
    private val podBasePaint = Paint().apply { color = 0xFF2A2D3A.toInt(); style = Paint.Style.FILL }
    private val podRimPaint = Paint().apply { color = 0xFF3E4356.toInt(); style = Paint.Style.STROKE; strokeWidth = 6f }
    private val stdBotPaint = Paint().apply { color = 0xFF00F0FF.toInt(); style = Paint.Style.FILL }
    private val goldBotPaint = Paint().apply { color = 0xFFFFD700.toInt(); style = Paint.Style.FILL }
    private val bombPaint = Paint().apply { color = 0xFFFF3366.toInt(); style = Paint.Style.FILL }
    private val textPaint = Paint().apply { color = Ui.TEXT; isAntiAlias = true }
    private val paintPop = Paint().apply { isAntiAlias = true; strokeWidth = 4f }

    init {
        loadBestScore()

        menuButtons.add(Button("PLAY GAME", Ui.ACCENT, "Tap bots, avoid bombs") {
            startGame()
        })

        gameOverButtons.add(Button("PLAY AGAIN", Ui.ACCENT, null) {
            startGame()
        })
        gameOverButtons.add(Button("MAIN MENU", Ui.CARD2, null) {
            state = State.MENU
            stopLoop()
            invalidate()
        })
    }

    private fun loadBestScore() {
        val prefs = app.context.getSharedPreferences("airgames_scores", 0)
        bestScore = prefs.getInt("whack_best", 0)
    }

    private fun saveBestScore() {
        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", 0)
            prefs.edit().putInt("whack_best", bestScore).apply()
        }
    }

    private fun startGame() {
        score = 0
        combo = 0
        maxCombo = 0
        timeLeft = totalTime
        spawnTimer = 0f
        spawnInterval = 0.8f
        state = State.PLAYING
        for (p in pods) {
            p.botType = 0
            p.popTimer = 0f
            p.hitState = 0
        }
        for (pt in popTexts) {
            pt.active = false
        }
        startLoop()
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        backButton.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))

        val btnW = min(Ui.dp(280f), w.toFloat() - Ui.dp(48f))
        val btnH = Ui.dp(56f)

        menuButtons.clear()
        menuButtons.add(Button("PLAY GAME", Ui.ACCENT, "Fast reflex challenge") {
            startGame()
        })
        val mX = (w - btnW) / 2f
        val mY = h * 0.65f
        menuButtons.items[0].rect.set(mX, mY, mX + btnW, mY + btnH)

        gameOverButtons.clear()
        gameOverButtons.add(Button("PLAY AGAIN", Ui.ACCENT, null) {
            startGame()
        })
        gameOverButtons.add(Button("MAIN MENU", Ui.CARD2, null) {
            state = State.MENU
            stopLoop()
            invalidate()
        })
        val goY = h * 0.62f
        gameOverButtons.items[0].rect.set(mX, goY, mX + btnW, goY + btnH)
        gameOverButtons.items[1].rect.set(mX, goY + btnH + Ui.dp(12f), mX + btnW, goY + btnH * 2 + Ui.dp(12f))

        // Layout 3x3 Pod grid
        val gridWidth = min(w.toFloat() - Ui.dp(32f), Ui.dp(400f))
        val startX = (w - gridWidth) / 2f
        val startY = h * 0.32f
        val cellSize = gridWidth / 3f

        for (i in 0 until 9) {
            val row = i / 3
            val col = i % 3
            pods[i].x = startX + col * cellSize + cellSize / 2f
            pods[i].y = startY + row * cellSize + cellSize / 2f
            pods[i].radius = cellSize * 0.38f
        }
    }

    override fun update(dt: Float) {
        if (state != State.PLAYING) return

        timeLeft -= dt
        if (timeLeft <= 0f) {
            timeLeft = 0f
            state = State.GAMEOVER
            saveBestScore()
            stopLoop()
            invalidate()
            return
        }

        // Speed up spawn interval as time decreases
        spawnInterval = max(0.35f, 0.8f - (totalTime - timeLeft) * 0.01f)

        spawnTimer += dt
        if (spawnTimer >= spawnInterval) {
            spawnTimer = 0f
            spawnRandomBot()
        }

        // Update pods
        for (p in pods) {
            if (p.botType > 0) {
                p.popTimer -= dt
                if (p.popTimer <= 0f) {
                    p.botType = 0 // bot hides back
                    if (p.hitState == 0) {
                        // Missed bot! Break combo
                        combo = 0
                    }
                }
            }
            if (p.hitAnim > 0f) {
                p.hitAnim -= dt * 3f
                if (p.hitAnim < 0f) p.hitAnim = 0f
            }
        }

        // Update floating pop texts
        for (pt in popTexts) {
            if (pt.active) {
                pt.y -= dt * Ui.dp(40f)
                pt.alpha -= dt * 1.5f
                if (pt.alpha <= 0f) {
                    pt.active = false
                }
            }
        }

        invalidate()
    }

    private fun spawnRandomBot() {
        // Find empty pods
        val emptyPods = ArrayList<Int>()
        for (i in 0 until 9) {
            if (pods[i].botType == 0) emptyPods.add(i)
        }
        if (emptyPods.isEmpty()) return

        val idx = emptyPods[Random.nextInt(emptyPods.size)]
        val p = pods[idx]

        val roll = Random.nextFloat()
        p.botType = when {
            roll < 0.15f -> 3 // Bomb (15%)
            roll < 0.35f -> 2 // Golden (20%)
            else -> 1         // Standard (65%)
        }

        p.maxPopTime = when (p.botType) {
            2 -> 0.9f // Golden disappears faster
            3 -> 1.1f
            else -> 1.3f
        }
        p.popTimer = p.maxPopTime
        p.hitState = 0
    }

    private fun addPopText(txt: String, x: Float, y: Float, color: Int) {
        val pt = popTexts[nextPopIdx]
        nextPopIdx = (nextPopIdx + 1) % popTexts.size
        pt.text = txt
        pt.x = x
        pt.y = y
        pt.alpha = 1f
        pt.color = color
        pt.active = true
    }

    private val backSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        backSet.items.clear(); backSet.items.add(backButton)
        if (backSet.onTouch(e, app)) return true
        if (state == State.MENU) {
            if (menuButtons.onTouch(e, app)) return true
        } else if (state == State.GAMEOVER) {
            if (gameOverButtons.onTouch(e, app)) return true
        }
        if (e.action == MotionEvent.ACTION_DOWN) {
            val x = e.x
            val y = e.y

            if (state == State.PLAYING) {

                // Check pod taps
                for (p in pods) {
                    val dx = x - p.x
                    val dy = y - p.y
                    if (dx * dx + dy * dy <= p.radius * p.radius) {
                        if (p.botType > 0 && p.hitState == 0) {
                            // Hit!
                            p.hitAnim = 1f
                            if (p.botType == 3) {
                                // Bomb!
                                p.hitState = 2
                                p.botType = 0
                                combo = 0
                                score = max(0, score - 20)
                                addPopText("-20 BOMB!", p.x, p.y, 0xFFFF3366.toInt())
                            } else if (p.botType == 2) {
                                // Golden Bot!
                                p.hitState = 1
                                p.botType = 0
                                combo++
                                if (combo > maxCombo) maxCombo = combo
                                val pts = 30 + combo * 2
                                score += pts
                                addPopText("+$pts GOLD!", p.x, p.y, 0xFFFFD700.toInt())
                            } else {
                                // Standard Bot!
                                p.hitState = 1
                                p.botType = 0
                                combo++
                                if (combo > maxCombo) maxCombo = combo
                                val pts = 10 + combo
                                score += pts
                                addPopText("+$pts", p.x, p.y, 0xFF00F0FF.toInt())
                            }
                            invalidate()
                            return true
                        }
                    }
                }
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        when (state) {
            State.MENU -> drawMenu(c)
            State.PLAYING -> drawGame(c)
            State.GAMEOVER -> drawGameOver(c)
        }

        backButton.draw(c)
    }

    private fun drawMenu(c: Canvas) {
        val cx = width / 2f
        Ui.textCenter(c, "WHACK-A-BOT", cx, height * 0.2f, Ui.dp(36f), 0xFFFFBE0B.toInt(), true)
        Ui.textCenter(c, "Tap glowing bots, dodge red spike bombs!", cx, height * 0.27f, Ui.dp(15f), Ui.MUTED, false)

        // Best Score Card
        val cardW = min(Ui.dp(300f), width.toFloat() - Ui.dp(48f))
        val cardH = Ui.dp(100f)
        val cardX = (width - cardW) / 2f
        val cardY = height * 0.40f

        rectF.set(cardX, cardY, cardX + cardW, cardY + cardH)
        Ui.roundRect(c, rectF, Ui.dp(16f), Ui.CARD)

        Ui.textCenter(c, "BEST SCORE", cx, cardY + Ui.dp(32f), Ui.dp(13f), Ui.MUTED, true)
        Ui.textCenter(c, bestScore.toString(), cx, cardY + Ui.dp(70f), Ui.dp(36f), Ui.ACCENT, true)

        menuButtons.draw(c)
    }

    private fun drawGame(c: Canvas) {
        val cx = width / 2f

        // HUD Header
        Ui.textLeft(c, "SCORE: $score", Ui.dp(16f), Ui.dp(36f), Ui.dp(20f), Ui.TEXT, true)
        if (combo > 1) {
            Ui.textLeft(c, "COMBO x$combo", Ui.dp(16f), Ui.dp(64f), Ui.dp(14f), 0xFFFFD700.toInt(), true)
        }

        // Timer Bar
        val barW = width.toFloat() - Ui.dp(120f)
        val barH = Ui.dp(12f)
        val barX = Ui.dp(60f)
        val barY = Ui.dp(28f)

        rectF.set(barX, barY, barX + barW, barY + barH)
        Ui.roundRect(c, rectF, barH / 2f, Ui.CARD2)

        val progressW = barW * (timeLeft / totalTime)
        if (progressW > 0f) {
            rectF.set(barX, barY, barX + progressW, barY + barH)
            Ui.roundRect(c, rectF, barH / 2f, if (timeLeft < 10f) 0xFFFF3366.toInt() else Ui.ACCENT)
        }

        // Draw Pods
        for (p in pods) {
            // Draw Pod base (hole)
            c.drawCircle(p.x, p.y + p.radius * 0.2f, p.radius, podBasePaint)
            c.drawCircle(p.x, p.y + p.radius * 0.2f, p.radius, podRimPaint)

            // Draw Bot if active
            if (p.botType > 0) {
                val popRatio = min(1f, p.popTimer / 0.2f) // pop up animation
                val botOffsetY = p.radius * 0.4f * (1f - popRatio)
                val botY = p.y - botOffsetY
                val botR = p.radius * 0.75f

                val paint = when (p.botType) {
                    2 -> goldBotPaint
                    3 -> bombPaint
                    else -> stdBotPaint
                }

                // Bot body
                rectF.set(p.x - botR, botY - botR, p.x + botR, botY + botR)
                Ui.roundRect(c, rectF, botR * 0.4f, paint.color)

                // Eyes / details
                if (p.botType == 3) {
                    // Bomb fuse/spike
                    Ui.textCenter(c, "💣", p.x, botY + botR * 0.35f, botR * 0.9f, Ui.TEXT, true)
                } else if (p.botType == 2) {
                    Ui.textCenter(c, "⭐", p.x, botY + botR * 0.35f, botR * 0.9f, Ui.TEXT, true)
                } else {
                    Ui.textCenter(c, "🤖", p.x, botY + botR * 0.35f, botR * 0.9f, 0xFF1A1C23.toInt(), true)
                }
            }
        }

        // Draw Floating Pop Texts
        for (pt in popTexts) {
            if (pt.active) {
                paintPop.color = pt.color
                paintPop.alpha = (pt.alpha * 255).toInt().coerceIn(0, 255)
                Ui.textCenter(c, pt.text, pt.x, pt.y, Ui.dp(22f), pt.color, true)
            }
        }
    }

    private fun drawGameOver(c: Canvas) {
        val cx = width / 2f
        Ui.textCenter(c, "TIME'S UP!", cx, height * 0.18f, Ui.dp(34f), 0xFFFF3366.toInt(), true)
        Ui.textCenter(c, "Great reflexes!", cx, height * 0.24f, Ui.dp(16f), Ui.MUTED, false)

        // Score Card
        val cardW = min(Ui.dp(300f), width.toFloat() - Ui.dp(48f))
        val cardH = Ui.dp(180f)
        val cardX = (width - cardW) / 2f
        val cardY = height * 0.30f

        rectF.set(cardX, cardY, cardX + cardW, cardY + cardH)
        Ui.roundRect(c, rectF, Ui.dp(16f), Ui.CARD)

        Ui.textCenter(c, "FINAL SCORE", cx, cardY + Ui.dp(32f), Ui.dp(13f), Ui.MUTED, true)
        Ui.textCenter(c, score.toString(), cx, cardY + Ui.dp(78f), Ui.dp(44f), Ui.ACCENT, true)

        Ui.textCenter(c, "BEST: $bestScore   |   MAX COMBO: x$maxCombo", cx, cardY + Ui.dp(134f), Ui.dp(13f), Ui.TEXT, false)

        gameOverButtons.draw(c)
    }
}
