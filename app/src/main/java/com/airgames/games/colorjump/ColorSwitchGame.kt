// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.colorjump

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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class ColorSwitchGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "colorjump",
            name = "Color Switch",
            tagline = "Pass through matching arcs",
            color = 0xFF8338EC.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Viral"
        ) { app, session -> ColorSwitchGame(app, session) }

        // 4 Vibrant colors: Cyan, Pink, Amber, Violet
        val COLORS = intArrayOf(
            0xFF00F5D4.toInt(), // Cyan
            0xFFFF007F.toInt(), // Pink
            0xFFFFB703.toInt(), // Amber
            0xFF8338EC.toInt()  // Violet
        )
    }

    private enum class State { MENU, PLAYING, GAMEOVER }
    private var gameState = State.MENU

    private var score = 0
    private var bestScore = 0

    // Ball physics & properties
    private var ballX = 0f
    private var ballY = 0f
    private var ballVy = 0f
    private var ballColorIdx = 0
    private val ballRadius = 16f

    // Camera
    private var cameraY = 0f // tracks vertical scroll

    // Obstacles list
    private val obstacles = ArrayList<Obstacle>()
    private val stars = ArrayList<Star>()
    private val colorSwitchers = ArrayList<ColorSwitcher>()
    private val particles = ArrayList<Particle>()

    // Buttons
    private val buttonSet = ButtonSet()
    private val backBtn = Button("‹", 0x33FFFFFF, null) {
        app.back()
    }
    private val playBtn = Button("TAP TO PLAY", 0xFF8338EC.toInt(), null) {
        startGame()
    }
    private val restartBtn = Button("PLAY AGAIN", 0xFF00F5D4.toInt(), null) {
        startGame()
    }

    // Preallocated paints for draw
    private val paintCircle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 24f }
    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val starPath = android.graphics.Path()

    // Rects for garbage-free calculations
    private val rectFPool = RectF()

    init {
        val prefs = app.context.getSharedPreferences("airgames_scores", 0)
        bestScore = prefs.getInt("colorjump_best", 0)
    }

    override fun layout(w: Int, h: Int) {
        super.layout(w, h)
        if (w == 0 || h == 0) return

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(12f) + Ui.dp(42f), Ui.dp(12f) + Ui.dp(42f))

        val btnW = w * 0.6f
        val btnH = Ui.dp(56f)
        playBtn.rect.set((w - btnW) / 2f, h * 0.65f, (w + btnW) / 2f, h * 0.65f + btnH)
        restartBtn.rect.set((w - btnW) / 2f, h * 0.65f, (w + btnW) / 2f, h * 0.65f + btnH)

        if (gameState == State.MENU) {
            ballX = w / 2f
            ballY = h * 0.4f
            cameraY = 0f
        }
    }

    private fun startGame() {
        score = 0
        gameState = State.PLAYING
        ballX = width / 2f
        ballY = height * 0.75f
        ballVy = 0f
        ballColorIdx = Random.nextInt(4)
        cameraY = 0f

        obstacles.clear()
        stars.clear()
        colorSwitchers.clear()
        particles.clear()

        // Generate initial obstacles upward
        var spawnY = -200f
        for (i in 0..5) {
            spawnObstacle(spawnY)
            spawnY -= 450f
        }

        startLoop()
    }

    private fun spawnObstacle(y: Float) {
        val type = Random.nextInt(3) // 0: Ring, 1: Cross, 2: Dual Ring
        val cx = if (width > 0) width / 2f else 540f
        obstacles.add(Obstacle(type, cx, y, if (Random.nextBoolean()) 2f else -2f))
        stars.add(Star(cx, y))
        colorSwitchers.add(ColorSwitcher(cx, y + 225f))
    }

    override fun update(dt: Float) {
        if (gameState != State.PLAYING) return

        // Gravity & Physics
        ballVy += 900f * dt
        ballY += ballVy * dt

        // Smooth camera follow ball upwards
        val targetCameraY = ballY - height * 0.5f
        cameraY += (targetCameraY - cameraY) * 10f * dt

        // Check bounds / bottom death
        if (ballY > cameraY + height + 50f) {
            gameOver()
            return
        }

        // Generate new obstacles ahead as camera scrolls up
        val highestObstacleY = if (obstacles.isNotEmpty()) obstacles.last().y else 0f
        if (highestObstacleY > cameraY - height * 1.5f) {
            spawnObstacle(highestObstacleY - 450f)
        }

        // Clean up old obstacles far below camera
        val iterator = obstacles.iterator()
        while (iterator.hasNext()) {
            val obs = iterator.next()
            if (obs.y > cameraY + height + 300f) {
                iterator.remove()
            }
        }
        val starIter = stars.iterator()
        while (starIter.hasNext()) {
            val s = starIter.next()
            if (s.y > cameraY + height + 300f) starIter.remove()
        }
        val csIter = colorSwitchers.iterator()
        while (csIter.hasNext()) {
            val cs = csIter.next()
            if (cs.y > cameraY + height + 300f) csIter.remove()
        }

        // Update obstacle rotations
        for (obs in obstacles) {
            obs.angle += obs.rotSpeed * dt
        }

        // Update color switchers rotation
        for (cs in colorSwitchers) {
            cs.angle += 90f * dt
        }

        // Update particles
        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.life -= dt * 2f
            if (p.life <= 0f) pIter.remove()
        }

        // Check Star collisions
        for (s in stars) {
            if (!s.collected && abs(ballX - s.x) < 35f && abs(ballY - s.y) < 35f) {
                s.collected = true
                score++
                spawnParticles(s.x, s.y, 0xFFFFFF00.toInt(), 15)
            }
        }

        // Check ColorSwitcher collisions
        for (cs in colorSwitchers) {
            if (!cs.used && abs(ballX - cs.x) < 35f && abs(ballY - cs.y) < 35f) {
                cs.used = true
                var newColor = Random.nextInt(4)
                while (newColor == ballColorIdx) {
                    newColor = Random.nextInt(4)
                }
                ballColorIdx = newColor
                spawnParticles(cs.x, cs.y, COLORS[ballColorIdx], 20)
            }
        }

        // Check Obstacle collisions
        for (obs in obstacles) {
            if (checkObstacleCollision(obs)) {
                gameOver()
                return
            }
        }

        invalidate()
    }

    private fun abs(v: Float) = if (v < 0f) -v else v

    private fun checkObstacleCollision(obs: Obstacle): Boolean {
        val dx = ballX - obs.x
        val dy = ballY - obs.y
        val dist = sqrt(dx * dx + dy * dy)

        if (obs.type == 0 || obs.type == 2) {
            // Ring obstacle (radius ~ 110)
            val ringRadius = 110f
            val ringThickness = 24f
            if (dist >= ringRadius - ringThickness / 2f - ballRadius &&
                dist <= ringRadius + ringThickness / 2f + ballRadius) {
                // Ball is intersecting the circle ring! Check arc color match.
                var angleDeg = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat() - obs.angle
                angleDeg = (angleDeg % 360f + 360f) % 360f
                val arcIndex = ((angleDeg / 90f).toInt()) % 4
                if (arcIndex != ballColorIdx) {
                    return true
                }
            }
        } else if (obs.type == 1) {
            // Cross / 4 bar spinner
            val barLength = 120f
            val barThickness = 22f
            for (i in 0..3) {
                val barAngle = Math.toRadians((obs.angle + i * 90f).toDouble())
                val bx = obs.x + (barLength / 2f) * cos(barAngle).toFloat()
                val by = obs.y + (barLength / 2f) * sin(barAngle).toFloat()
                // Approximate bar check
                if (kotlin.math.abs(ballX - bx) < barLength / 2f + ballRadius && kotlin.math.abs(ballY - by) < barThickness / 2f + ballRadius) {
                    if (i != ballColorIdx) return true
                }
            }
        }
        return false
    }

    private fun spawnParticles(x: Float, y: Float, color: Int, count: Int) {
        for (i in 0 until count) {
            val angle = Random.nextFloat() * 2f * Math.PI.toFloat()
            val speed = Random.f(50f, 200f)
            particles.add(Particle(x, y, cos(angle) * speed, sin(angle) * speed, color, Random.f(0.5f, 1f)))
        }
    }

    private fun Random.f(min: Float, max: Float) = min + nextFloat() * (max - min)

    private fun gameOver() {
        gameState = State.GAMEOVER
        stopLoop()
        spawnParticles(ballX, ballY, COLORS[ballColorIdx], 30)

        if (score > bestScore) {
            bestScore = score
            val prefs = app.context.getSharedPreferences("airgames_scores", 0)
            prefs.edit().putInt("colorjump_best", bestScore).apply()
        }
        invalidate()
    }

    private val touchSet = ButtonSet()

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        if (gameState == State.MENU) touchSet.items.add(playBtn)
        else if (gameState == State.GAMEOVER) touchSet.items.add(restartBtn)
        if (touchSet.onTouch(e, app)) return true

        if (gameState == State.MENU) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                startGame()
                return true
            }
        } else if (gameState == State.PLAYING) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                ballVy = -480f // Impulse upward bounce
                return true
            }
        } else if (gameState == State.GAMEOVER) {
            if (e.action == MotionEvent.ACTION_DOWN) {
                startGame()
                return true
            }
        }
        return super.onTouch(e)
    }

    override fun draw(c: Canvas) {
        c.drawColor(0xFF0F0E17.toInt())

        val w = width.toFloat()
        val h = height.toFloat()

        if (w == 0f || h == 0f) return

        c.save()
        c.translate(0f, -cameraY)

        // Draw Stars
        for (s in stars) {
            if (!s.collected) {
                paintFill.color = 0xFFFFEE56.toInt()
                drawStar(c, s.x, s.y, 16f, paintFill)
            }
        }

        // Draw Color Switchers
        for (cs in colorSwitchers) {
            if (!cs.used) {
                val radius = 22f
                for (i in 0..3) {
                    paintFill.color = COLORS[i]
                    val a = Math.toRadians((cs.angle + i * 90f).toDouble())
                    c.drawCircle(cs.x + cos(a).toFloat() * 10f, cs.y + sin(a).toFloat() * 10f, radius * 0.45f, paintFill)
                }
            }
        }

        // Draw Obstacles
        for (obs in obstacles) {
            drawObstacle(c, obs)
        }

        // Draw Ball
        if (gameState == State.PLAYING || gameState == State.GAMEOVER) {
            paintFill.color = COLORS[ballColorIdx]
            c.drawCircle(ballX, ballY, ballRadius, paintFill)
        }

        // Draw Particles
        for (p in particles) {
            paintFill.color = p.color
            paintFill.alpha = (p.life * 255f).toInt().coerceIn(0, 255)
            c.drawCircle(p.x, p.y, 6f * p.life, paintFill)
        }
        paintFill.alpha = 255

        c.restore()

        // UI / HUD Overlay
        backBtn.draw(c)

        if (gameState == State.MENU) {
            Ui.textCenter(c, "COLOR SWITCH", w / 2f, h * 0.25f, 36f, 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, "Tap to bounce through matching colors", w / 2f, h * 0.32f, 16f, 0xFFA7A9BE.toInt(), false)
            playBtn.draw(c)
        } else if (gameState == State.PLAYING) {
            Ui.textCenter(c, "$score", w / 2f, Ui.dp(40f), 48f, 0xFFFFFFFF.toInt(), true)
        } else if (gameState == State.GAMEOVER) {
            rectFPool.set(w * 0.15f, h * 0.25f, w * 0.85f, h * 0.65f)
            Ui.roundRect(c, rectFPool, 24f, 0xFF1E1B2E.toInt())

            Ui.textCenter(c, "GAME OVER", w / 2f, h * 0.33f, 32f, 0xFFFF007F.toInt(), true)
            Ui.textCenter(c, "Score: $score", w / 2f, h * 0.43f, 22f, 0xFFFFFFFF.toInt(), true)
            Ui.textCenter(c, "Best: $bestScore", w / 2f, h * 0.50f, 18f, 0xFF00F5D4.toInt(), false)

            restartBtn.draw(c)
        }
    }

    private fun drawObstacle(c: Canvas, obs: Obstacle) {
        val radius = 110f
        paintCircle.strokeWidth = 24f

        if (obs.type == 0 || obs.type == 2) {
            // 4-arc spinning ring
            rectFPool.set(obs.x - radius, obs.y - radius, obs.x + radius, obs.y + radius)
            for (i in 0..3) {
                paintCircle.color = COLORS[i]
                c.drawArc(rectFPool, obs.angle + i * 90f, 90f, false, paintCircle)
            }
            if (obs.type == 2) {
                // Inner concentric ring spinning opposite
                val innerR = 75f
                rectFPool.set(obs.x - innerR, obs.y - innerR, obs.x + innerR, obs.y + innerR)
                for (i in 0..3) {
                    paintCircle.color = COLORS[(i + 2) % 4]
                    c.drawArc(rectFPool, -obs.angle * 1.5f + i * 90f, 90f, false, paintCircle)
                }
            }
        } else if (obs.type == 1) {
            // Cross Spinner
            val barLength = 120f
            val barThickness = 22f
            c.save()
            c.rotate(obs.angle, obs.x, obs.y)
            for (i in 0..3) {
                paintFill.color = COLORS[i]
                val angleRad = Math.toRadians((i * 90f).toDouble())
                val bx = obs.x + (barLength / 2f) * cos(angleRad).toFloat()
                val by = obs.y + (barLength / 2f) * sin(angleRad).toFloat()
                rectFPool.set(bx - barLength / 2f, by - barThickness / 2f, bx + barLength / 2f, by + barThickness / 2f)
                c.drawRect(rectFPool, paintFill)
            }
            c.restore()
        }
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint) {
        starPath.reset()
        for (i in 0 until 5) {
            val angleOuter = Math.toRadians((i * 72f - 18f).toDouble())
            val angleInner = Math.toRadians((i * 72f + 18f).toDouble())
            val ox = cx + radius * cos(angleOuter).toFloat()
            val oy = cy + radius * sin(angleOuter).toFloat()
            val ix = cx + (radius * 0.45f) * cos(angleInner).toFloat()
            val iy = cy + (radius * 0.45f) * sin(angleInner).toFloat()
            if (i == 0) starPath.moveTo(ox, oy) else starPath.lineTo(ox, oy)
            starPath.lineTo(ix, iy)
        }
        starPath.close()
        c.drawPath(starPath, paint)
    }

    private class Obstacle(val type: Int, val x: Float, val y: Float, var rotSpeed: Float) {
        var angle: Float = Random.nextFloat() * 360f
    }

    private class Star(val x: Float, val y: Float) {
        var collected = false
    }

    private class ColorSwitcher(val x: Float, val y: Float) {
        var used = false
        var angle = 0f
    }

    private class Particle(
        var x: Float, var y: Float,
        val vx: Float, val vy: Float,
        val color: Int,
        var life: Float
    )
}
