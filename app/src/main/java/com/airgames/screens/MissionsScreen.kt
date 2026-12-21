// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.screens

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.FlightMission
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Screen
import com.airgames.core.Ui
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.SpringValue
import kotlin.math.abs

/**
 * Displays total flight time, pilot rank/coins, and 3 active rotating Flight Missions
 * with 1-tap CLAIM rewards, haptic feedback, coin SFX, and SpringValue pop animations.
 */
class MissionsScreen(app: AppView) : Screen(app) {
    private val header = Header(app, "Flight Missions")
    private val fixedButtons = ButtonSet()
    private val scrollButtons = ButtonSet()
    private var missions: List<FlightMission> = emptyList()
    private val claimButtons = ArrayList<Button>(3)

    private val summaryCard = RectF()
    private val missionCards = Array(3) { RectF() }
    private val barRect = RectF()
    private val badgeRect = RectF()

    private val cardSprings = Array(3) { SpringValue(1f, stiffness = 320f, damping = 16f) }
    private val coinSpring = SpringValue(1f, stiffness = 320f, damping = 15f)
    private val floatingText = FloatingTextPool(16)

    private var scroll = 0f
    private var maxScroll = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var lastFrameNs = 0L
    private var active = true

    private val ticker = object : Runnable {
        override fun run() {
            if (!active || app.top !== this@MissionsScreen) return
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNs = now

            var needsRedraw = floatingText.activeCount > 0
            coinSpring.update(dt)
            if (abs(coinSpring.value - 1f) > 0.002f || abs(coinSpring.velocity) > 0.01f) needsRedraw = true
            for (sp in cardSprings) {
                sp.update(dt)
                if (abs(sp.value - 1f) > 0.002f || abs(sp.velocity) > 0.01f) needsRedraw = true
            }
            floatingText.update(dt)

            if (needsRedraw) invalidate()
            app.postOnAnimation(this)
        }
    }

    init {
        fixedButtons.add(header.back)
        fixedButtons.add(header.music)
        refreshMissions()
        app.postOnAnimation(ticker)
    }

    private fun refreshMissions() {
        missions = GameStats.activeMissions()
        scrollButtons.clear()
        claimButtons.clear()
        for (i in missions.indices) {
            val m = missions[i]
            val ready = m.completed && !m.claimed
            val label = if (ready) "CLAIM" else "${m.progress}/${m.target}"
            val col = if (ready) Ui.GOOD else Ui.CARD2
            val btn = Button(label, col) {
                val claimed = GameStats.claimMission(m.id)
                if (claimed != null) {
                    SoundEngine.coin(1)
                    SoundEngine.haptic(app, heavy = true)
                    if (i < cardSprings.size) {
                        cardSprings[i].snap(1.12f)
                        cardSprings[i].target = 1f
                    }
                    coinSpring.snap(1.26f)
                    coinSpring.target = 1f
                    val bx = claimButtons.getOrNull(i)?.rect?.centerX() ?: (width * 0.5f)
                    val by = (claimButtons.getOrNull(i)?.rect?.top ?: (height * 0.4f)) - scroll
                    floatingText.spawn(
                        bx,
                        by,
                        "+${claimed.rewardCoins} 🪙  +${claimed.rewardCoins * 2} XP",
                        0xFF00F5D4.toInt(),
                        1.05f,
                        1.05f
                    )
                    refreshMissions()
                    layout(width, height)
                    invalidate()
                }
            }
            btn.enabled = ready
            claimButtons.add(btn)
            scrollButtons.add(btn)
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        active = true
        header.layout()
        refreshMissions()

        val pad = Ui.dp(16f)
        val bw = minOf(w - pad * 2, Ui.dp(560f))
        val left = (w - bw) * 0.5f
        val right = left + bw

        var y = header.bottom + Ui.dp(8f)
        val sumH = Ui.dp(116f)
        summaryCard.set(left, y, right, y + sumH)
        y += sumH + Ui.dp(14f)

        val mH = Ui.dp(102f)
        val gap = Ui.dp(12f)
        for (i in 0 until 3) {
            missionCards[i].set(left, y, right, y + mH)
            if (i < claimButtons.size) {
                val btnW = minOf(Ui.dp(98f), bw * 0.30f)
                val btnH = Ui.dp(42f)
                val bx = right - Ui.dp(12f) - btnW
                val by = y + (mH - btnH) * 0.5f
                claimButtons[i].rect.set(bx, by, bx + btnW, by + btnH)
                claimButtons[i].textSize = Ui.dp(13f)
            }
            y += mH + gap
        }

        maxScroll = maxOf(0f, y + Ui.dp(12f) - h)
        scroll = scroll.coerceIn(0f, maxScroll)

        lastFrameNs = 0L
        app.removeCallbacks(ticker)
        app.postOnAnimation(ticker)
    }

    override fun draw(c: Canvas) {
        c.save()
        c.translate(0f, -scroll)

        // Pilot & Flight Summary Card
        Ui.roundRect(c, summaryCard, Ui.dp(16f), Ui.CARD)
        val sx = summaryCard.left + Ui.dp(16f)
        val sr = summaryCard.right - Ui.dp(16f)
        var sy = summaryCard.top + Ui.dp(24f)

        Ui.textLeft(
            c,
            "LV.${Progression.level} · ${Progression.rankTitle}",
            sx,
            sy,
            Ui.dp(16f),
            0xFFFFD166.toInt(),
            bold = true
        )
        c.save()
        val coinCx = sr - Ui.dp(44f)
        c.scale(coinSpring.value, coinSpring.value, coinCx, sy)
        Ui.textLeft(c, "🪙 ${Progression.coins}", sr - Ui.dp(88f), sy, Ui.dp(15f), Ui.TEXT, bold = true)
        c.restore()

        sy += Ui.dp(24f)
        val flightStr = formatFlightSeconds(GameStats.totalFlightSeconds())
        Ui.textLeft(
            c,
            "Flight Time: $flightStr · Flights: ${Progression.gamesPlayed}",
            sx,
            sy,
            Ui.dp(12.5f),
            0xFF9BE7FF.toInt(),
            bold = false
        )

        // XP Progress bar
        val barTop = summaryCard.bottom - Ui.dp(26f)
        val barBot = barTop + Ui.dp(8f)
        barRect.set(sx, barTop, sr, barBot)
        Ui.roundRect(c, barRect, Ui.dp(4f), 0xFF28305E.toInt())
        val xpFill = barRect.left + barRect.width() * Progression.levelProgress.coerceIn(0.05f, 1f)
        barRect.right = xpFill
        Ui.roundRect(c, barRect, Ui.dp(4f), 0xFF00F5D4.toInt())
        Ui.textLeft(
            c,
            "${Progression.xp} XP · Next level ${(Progression.levelProgress * 100).toInt()}%",
            sx,
            summaryCard.bottom - Ui.dp(10f),
            Ui.dp(10.5f),
            Ui.MUTED,
            bold = false
        )

        // Active Rotating Flight Missions
        for (i in missions.indices) {
            if (i >= missionCards.size) break
            val m = missions[i]
            val card = missionCards[i]
            val sp = cardSprings[i].value
            val ready = m.completed && !m.claimed

            c.save()
            c.scale(sp, sp, card.centerX(), card.centerY())

            if (ready) {
                badgeRect.set(card.left - Ui.dp(2f), card.top - Ui.dp(2f), card.right + Ui.dp(2f), card.bottom + Ui.dp(2f))
                Ui.roundRect(c, badgeRect, Ui.dp(17f), 0x552EB872)
            }
            Ui.roundRect(c, card, Ui.dp(15f), Ui.CARD)

            val tx = card.left + Ui.dp(14f)
            val btnLeft = claimButtons.getOrNull(i)?.rect?.left ?: (card.right - Ui.dp(100f))
            val textMaxRight = btnLeft - Ui.dp(10f)

            Ui.textLeft(
                c,
                m.title,
                tx,
                card.top + Ui.dp(24f),
                Ui.dp(15f),
                if (ready) 0xFF7AF2CB.toInt() else Ui.TEXT,
                bold = true
            )
            Ui.textLeft(
                c,
                "Reward: +${m.rewardCoins} 🪙 · +${m.rewardCoins * 2} XP",
                tx,
                card.top + Ui.dp(48f),
                Ui.dp(12f),
                0xFFFFD166.toInt(),
                bold = false
            )

            // Mission progress bar
            val pBarTop = card.bottom - Ui.dp(24f)
            val pBarBot = pBarTop + Ui.dp(8f)
            barRect.set(tx, pBarTop, textMaxRight, pBarBot)
            Ui.roundRect(c, barRect, Ui.dp(4f), 0xFF10142C.toInt())
            val ratio = if (m.target > 0) (m.progress.toFloat() / m.target.toFloat()).coerceIn(0f, 1f) else 0f
            if (ratio > 0f) {
                barRect.right = barRect.left + maxOf(Ui.dp(8f), barRect.width() * ratio)
                Ui.roundRect(c, barRect, Ui.dp(4f), if (ready) Ui.GOOD else Ui.ACCENT)
            }

            claimButtons.getOrNull(i)?.draw(c)
            c.restore()
        }

        c.restore()

        // Fixed header backdrop
        Ui.fill.color = Ui.BG
        c.drawRect(0f, 0f, width.toFloat(), header.bottom, Ui.fill)
        header.draw(c, width)

        floatingText.draw(c, Ui.dp(18f))
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (header.back.rect.contains(e.x, e.y) || header.back.pressed ||
            header.music.rect.contains(e.x, e.y) || header.music.pressed
        ) {
            return fixedButtons.onTouch(e, app)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; lastY = e.y; dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - downY) > Ui.dp(10f)) {
                    dragging = true
                    scrollButtons.cancel()
                }
                if (dragging) {
                    scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll)
                    lastY = e.y
                    invalidate()
                    return true
                }
            }
        }
        if (dragging && e.actionMasked == MotionEvent.ACTION_UP) {
            dragging = false
            return true
        }
        return scrollButtons.onTouch(e, app, scroll)
    }

    override fun onDestroy() {
        active = false
        app.removeCallbacks(ticker)
    }

    companion object {
        fun formatFlightSeconds(totalSec: Long): String {
            val s = totalSec.coerceAtLeast(0L)
            val h = s / 3600L
            val m = (s % 3600L) / 60L
            val rem = s % 60L
            return when {
                h > 0L -> "${h}h ${m}m ${rem}s"
                m > 0L -> "${m}m ${rem}s"
                else -> "${rem}s"
            }
        }
    }
}
