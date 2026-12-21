// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.screens

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import com.airgames.airmesh.AirMeshService
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameRecord
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Screen
import com.airgames.core.Ui
import com.airgames.games.GameInfo
import com.airgames.games.GameRegistry
import com.airgames.games.packs.PackCatalog
import com.airgames.net.OfflineSession
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Living Launcher v4:
 * - Vertically scrollable & Fold-responsive across cover (~21:9), unfolded (~5:4), and landscape
 * - Dynamic registry counts (zero hardcoded game totals)
 * - AirMesh Host CTA, Continue Playing shelf (`GameStats.recentlyPlayed`), Flight Missions card,
 *   and 60Hz Battery Saver toggle (`Progression.powerSaver60Hz`).
 */
class HomeScreen(app: AppView) : Screen(app) {
    private val fixedButtons = ButtonSet()
    private val scrollButtons = ButtonSet()
    private val recentButtons = ButtonSet()

    private val soundBtn = fixedButtons.add(Button(if (SoundEngine.musicEnabled) "♫" else "✕", Ui.CARD2) {
        val on = SoundEngine.toggleMusic()
        updateSoundBtn(on)
    })
    private val diffBtn = fixedButtons.add(Button(Progression.diffName, Progression.diffColor) {
        Progression.cycleDifficulty()
        syncDiffBtn()
        SoundEngine.perfect(Progression.difficulty + 1)
    })

    private val airMeshBtn = Button("AIRMESH HOST", 0xFF00B4D8.toInt(), "Zero-Internet Wi-Fi · QR + Browser Play") {
        app.push(AirMeshHostScreen(app))
    }
    private val missionsBtn = Button("FLIGHT MISSIONS", 0xFF2B9348.toInt(), "3 Active Goals") {
        app.push(MissionsScreen(app))
    }
    private val demoTourBtn = Button("DEMO TOUR", 0xFF7B2CBF.toInt(), "Auto Showcase") {
        SoundEngine.boost()
        app.startAutoTour()
    }
    private val saverBtn = Button("60Hz SAVER: OFF", Ui.CARD2, "Battery Mode") {
        Progression.powerSaver60Hz = !Progression.powerSaver60Hz
        SoundEngine.click()
        syncSaverBtn()
        invalidate()
    }
    private val autoPlayBtn = Button("AUTO-PLAY: OFF", Ui.CARD2, "Self-Play Demo") {
        Progression.autoPlayDemo = !Progression.autoPlayDemo
        SoundEngine.click()
        app.syncAutoPlay()
        syncAutoPlayBtn()
        invalidate()
    }
    private val showcase3d = Button("3D ARCADE", 0xFFFF6B35.toInt(), "") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE, initialCategory = "3D"))
    }
    private val single = Button("SINGLE PLAYER", Ui.ACCENT, "") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE))
    }
    private val boardBtn = Button("BOARD GAMES", 0xFF2B9348.toInt(), "") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE, initialCategory = "Board"))
    }
    private val multi = Button("MULTIPLAYER", Ui.ACCENT2, "") {
        app.push(MultiplayerScreen(app))
    }

    private var recentEntries: List<Pair<GameInfo, GameRecord?>> = emptyList()
    private var recentHeaderLabel = "CONTINUE PLAYING"
    private var totalFlagships = 0
    private var count3d = 0
    private var countBoard = 0
    private var countMp = 0
    private var airMeshSummary = ""
    private var claimableMissions = 0
    private var topRankLabel = ""
    private var topCoinLabel = ""
    private var topCoinX = 0f
    private val appVersion: String = try {
        @Suppress("DEPRECATION")
        app.context.packageManager.getPackageInfo(app.context.packageName, 0)
            ?.versionName?.takeIf { it.isNotBlank() } ?: "4.2.0"
    } catch (_: Exception) {
        "4.2.0"
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val tmpRect = RectF()
    private val shelfCardRect = RectF()
    private val topBarRect = RectF()

    private val starX = FloatArray(60)
    private val starY = FloatArray(60)
    private val starS = FloatArray(60)
    private val trailX = FloatArray(16)
    private val trailY = FloatArray(16)
    private var trailPtr = 0
    private var animTime = 0f
    private var lastFrameNs = 0L
    private var lastBgH = 0
    private var active = true

    private var scroll = 0f
    private var maxScroll = 0f
    private var shelfScroll = 0f
    private var maxShelfScroll = 0f
    private var shelfTopY = 0f
    private var shelfBottomY = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var draggingShelf = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!active || app.top !== this@HomeScreen) return
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceAtMost(0.05f)
            lastFrameNs = now
            animTime += dt
            for (i in starX.indices) {
                starY[i] += starS[i] * 0.03f * dt
                if (starY[i] > 1.02f) { starY[i] = -0.02f; starX[i] = Random.nextFloat() }
            }
            val jx = width * 0.5f + sin(animTime * 0.9f) * (width * 0.30f)
            val jy = Ui.dp(110f) + sin(animTime * 1.8f) * Ui.dp(14f) - scroll
            trailX[trailPtr % trailX.size] = jx
            trailY[trailPtr % trailY.size] = jy
            trailPtr++
            invalidate()
            app.postOnAnimation(this)
        }
    }

    init {
        val rng = Random(42)
        for (i in starX.indices) {
            starX[i] = rng.nextFloat()
            starY[i] = rng.nextFloat()
            starS[i] = 0.8f + rng.nextFloat() * 2.8f
        }
        scrollButtons.add(airMeshBtn)
        scrollButtons.add(missionsBtn)
        scrollButtons.add(demoTourBtn)
        scrollButtons.add(saverBtn)
        scrollButtons.add(autoPlayBtn)
        scrollButtons.add(showcase3d)
        scrollButtons.add(single)
        scrollButtons.add(boardBtn)
        scrollButtons.add(multi)
        refreshDynamicData()
        app.postOnAnimation(ticker)
    }

    private fun refreshDynamicData() {
        val all = GameRegistry.games
        totalFlagships = all.size
        count3d = all.count { it.category == "3D" }
        countBoard = all.count { it.category == "Board" }
        countMp = all.count { it.multiPlayer }

        showcase3d.sub = "$count3d True OpenGL 3D Games · Shake & FX"
        single.sub = "$totalFlagships Flagships + 8,000 Challenges"
        boardBtn.sub = "$countBoard Classics · Ludo, Chess, Carrom, UNO"
        multi.sub = "$countMp Hotspot & AirMesh Games · Zero Internet"

        val snap = AirMeshService.snapshot()
        airMeshBtn.color = if (snap.running) Ui.GOOD else 0xFF0096C7.toInt()
        airMeshBtn.sub = if (snap.running) {
            "LIVE :${snap.httpPort} · ${snap.connectedPeers} Peers · ${snap.activeRooms} Rooms"
        } else {
            "Host Wi-Fi Portal + QR + Browser Play"
        }
        airMeshSummary = if (snap.running) "LIVE" else "OFFLINE"

        val missions = GameStats.activeMissions()
        claimableMissions = missions.count { it.completed && !it.claimed }
        val firstMission = missions.firstOrNull()
        if (claimableMissions > 0) {
            missionsBtn.label = "MISSIONS ($claimableMissions READY)"
            missionsBtn.color = Ui.GOOD
            missionsBtn.sub = "Tap to Claim Coins & XP!"
        } else {
            missionsBtn.label = "FLIGHT MISSIONS"
            missionsBtn.color = 0xFF3A5A98.toInt()
            missionsBtn.sub = if (firstMission != null) {
                "${firstMission.title} (${firstMission.progress}/${firstMission.target})"
            } else {
                "View Flight Goals"
            }
        }

        syncSaverBtn()
        syncAutoPlayBtn()

        val recents = GameStats.recentlyPlayed(6)
        val built = ArrayList<Pair<GameInfo, GameRecord?>>()
        if (recents.isNotEmpty()) {
            recentHeaderLabel = "CONTINUE PLAYING"
            for (rec in recents) {
                val info = GameRegistry.find(rec.gameId)
                if (info != null) built.add(info to rec)
            }
        }
        if (built.isEmpty()) {
            recentHeaderLabel = "QUICK LAUNCH"
            val picks = listOf("flight3d", "racer3d", "ludo3d", "runner3d", "g2048", "chess8")
            for (id in picks) {
                val info = GameRegistry.find(id)
                if (info != null) built.add(info to null)
            }
            if (built.isEmpty()) {
                for (info in all.take(4)) built.add(info to null)
            }
        }
        recentEntries = built
        recentButtons.clear()
        for ((info, rec) in recentEntries) {
            val sub = if (rec != null && rec.bestScore > 0) {
                "▶ ${rec.playCount}× · 🏆 ${rec.bestScore}"
            } else {
                info.category
            }
            recentButtons.add(Button(info.name, info.color, sub) {
                GameStats.recordPlayStart(info.id, info.category)
                app.push(info.create(app, OfflineSession()))
            })
        }
    }

    private fun updateSoundBtn(on: Boolean) {
        soundBtn.label = if (on) "♫" else "✕"
        soundBtn.color = if (on) Ui.GOOD else Ui.CARD
    }

    private fun syncDiffBtn() {
        diffBtn.label = Progression.diffName
        diffBtn.color = Progression.diffColor
    }

    private fun syncSaverBtn() {
        val on = Progression.powerSaver60Hz
        saverBtn.label = if (on) "60Hz: ON" else "60Hz: OFF"
        saverBtn.color = if (on) 0xFF2B9348.toInt() else Ui.CARD2
        saverBtn.sub = if (on) "Battery Saver" else "Max Hz"
    }

    private fun syncAutoPlayBtn() {
        val on = Progression.autoPlayDemo
        autoPlayBtn.label = if (on) "AUTO-PLAY: ON" else "AUTO-PLAY: OFF"
        autoPlayBtn.color = if (on) 0xFF00A896.toInt() else Ui.CARD2
        autoPlayBtn.sub = if (on) "Bot Plays Games" else "Self-Play Demo"
    }

    private fun fitButtonTextSize(b: Button, preferred: Float) {
        var ts = preferred
        Ui.text.textSize = ts
        val maxW = (b.rect.width() - Ui.dp(12f)).coerceAtLeast(Ui.dp(32f))
        val w = Ui.text.measureText(b.label)
        if (w > maxW && w > 0f) {
            ts = (ts * (maxW / w)).coerceAtLeast(Ui.dp(9f))
        }
        b.textSize = ts
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        active = true
        refreshDynamicData()
        updateSoundBtn(SoundEngine.musicEnabled)
        syncDiffBtn()

        val m = Ui.dp(12f)
        val btnS = Ui.dp(42f)
        soundBtn.rect.set(w - m - btnS, m, w - m, m + btnS)
        soundBtn.textSize = Ui.dp(20f)
        val diffW = Ui.dp(74f)
        diffBtn.rect.set(soundBtn.rect.left - Ui.dp(8f) - diffW, m, soundBtn.rect.left - Ui.dp(8f), m + btnS)
        diffBtn.textSize = Ui.dp(11.5f)
        topBarRect.set(m, m, maxOf(m + Ui.dp(120f), diffBtn.rect.left - Ui.dp(8f)), m + btnS)

        val topTs = Ui.dp(11.5f)
        Ui.text.textSize = topTs
        topCoinLabel = "🪙 ${Progression.coins}"
        val coinW = Ui.text.measureText(topCoinLabel)
        topCoinX = topBarRect.right - Ui.dp(10f) - coinW
        val rankMaxW = (topCoinX - (topBarRect.left + Ui.dp(10f)) - Ui.dp(6f)).coerceAtLeast(Ui.dp(36f))
        val fullRank = "LV.${Progression.level} ${Progression.rankTitle}"
        topRankLabel = if (Ui.text.measureText(fullRank) <= rankMaxW) {
            fullRank
        } else {
            val shortRank = "LV.${Progression.level}"
            if (Ui.text.measureText(shortRank) <= rankMaxW) shortRank else ellipsize(shortRank, rankMaxW)
        }

        val pad = Ui.dp(16f)
        val bw = minOf(w - pad * 2, Ui.dp(620f))
        val left = (w - bw) * 0.5f
        val right = left + bw
        val wide = bw >= Ui.dp(480f)
        val compactH = h < Ui.dp(560f)

        var y = if (compactH) Ui.dp(146f) else Ui.dp(178f)

        // Primary CTA: AIRMESH HOST
        val meshH = Ui.dp(64f)
        airMeshBtn.rect.set(left, y, right, y + meshH)
        airMeshBtn.textSize = Ui.dp(17f)
        y += meshH + Ui.dp(10f)

        // Utility row 1: Flight Missions + Demo Tour
        val utilH = Ui.dp(56f)
        val tourW = minOf(Ui.dp(140f), bw * 0.36f)
        missionsBtn.rect.set(left, y, right - tourW - Ui.dp(8f), y + utilH)
        fitButtonTextSize(missionsBtn, Ui.dp(13f))
        demoTourBtn.rect.set(right - tourW, y, right, y + utilH)
        fitButtonTextSize(demoTourBtn, Ui.dp(12f))
        y += utilH + Ui.dp(8f)

        // Utility row 2 (2-up toggle row): 60Hz Battery Saver + Auto-Play Demo
        val toggleH = Ui.dp(52f)
        val halfW = (bw - Ui.dp(8f)) * 0.5f
        saverBtn.rect.set(left, y, left + halfW, y + toggleH)
        fitButtonTextSize(saverBtn, Ui.dp(12f))
        autoPlayBtn.rect.set(left + halfW + Ui.dp(8f), y, right, y + toggleH)
        fitButtonTextSize(autoPlayBtn, Ui.dp(12f))
        y += toggleH + Ui.dp(14f)

        // Continue Playing / Quick Launch horizontal shelf
        shelfTopY = y
        y += Ui.dp(22f)
        val chipW = Ui.dp(136f)
        val chipH = Ui.dp(64f)
        val chipGap = Ui.dp(8f)
        var sx = left
        for (b in recentButtons.items) {
            b.rect.set(sx, y, sx + chipW, y + chipH)
            b.textSize = Ui.dp(12.5f)
            sx += chipW + chipGap
        }
        maxShelfScroll = maxOf(0f, sx - chipGap - right)
        shelfScroll = shelfScroll.coerceIn(0f, maxShelfScroll)
        y += chipH
        shelfBottomY = y + Ui.dp(8f)
        y = shelfBottomY + Ui.dp(8f)

        // Game Mode Cards (2x2 grid on wide screens, stacked on narrow Fold cover)
        val bh = Ui.dp(68f)
        val gap = Ui.dp(10f)
        if (wide) {
            val colW = (bw - gap) * 0.5f
            showcase3d.rect.set(left, y, left + colW, y + bh)
            single.rect.set(left + colW + gap, y, right, y + bh)
            y += bh + gap
            boardBtn.rect.set(left, y, left + colW, y + bh)
            multi.rect.set(left + colW + gap, y, right, y + bh)
            y += bh + Ui.dp(16f)
        } else {
            showcase3d.rect.set(left, y, right, y + bh); y += bh + gap
            single.rect.set(left, y, right, y + bh); y += bh + gap
            boardBtn.rect.set(left, y, right, y + bh); y += bh + gap
            multi.rect.set(left, y, right, y + bh); y += bh + Ui.dp(16f)
        }
        showcase3d.textSize = Ui.dp(16f)
        single.textSize = Ui.dp(16f)
        boardBtn.textSize = Ui.dp(16f)
        multi.textSize = Ui.dp(16f)

        val footerSpace = Ui.dp(46f)
        maxScroll = maxOf(0f, y + footerSpace - h)
        scroll = scroll.coerceIn(0f, maxScroll)

        if (h != lastBgH) {
            lastBgH = h
            bgPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(0xFF070A1A.toInt(), 0xFF141842.toInt(), 0xFF0D0A28.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        lastFrameNs = 0L
        app.removeCallbacks(ticker)
        app.postOnAnimation(ticker)
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Drifting parallax starfield
        for (i in starX.indices) {
            val alpha = (90 + (sin(animTime * 2f + i) * 70)).toInt().coerceIn(40, 220)
            Ui.fill.color = (alpha shl 24) or 0xFFFFFF
            c.drawCircle(starX[i] * width, starY[i] * height, Ui.dp(starS[i] * 0.65f), Ui.fill)
        }

        val cx = width * 0.5f
        val pulse = 1f + sin(animTime * 1.6f) * 0.08f
        glowPaint.color = 0x224F8CFF
        c.drawCircle(cx - Ui.dp(80f), Ui.dp(110f), Ui.dp(90f) * pulse, glowPaint)
        glowPaint.color = 0x22FF5C8A
        c.drawCircle(cx + Ui.dp(90f), Ui.dp(128f), Ui.dp(80f) * (2f - pulse), glowPaint)

        // Scrollable Launcher Body
        c.save()
        c.translate(0f, -scroll)

        // Live flying jet + glowing ribbon trail
        for (k in trailX.indices) {
            val idx = (trailPtr - trailX.size + k + 1000 * trailX.size) % trailX.size
            val tx = trailX[idx]; val ty = trailY[idx] + scroll
            if (tx == 0f) continue
            val t = k.toFloat() / trailX.size
            Ui.fill.color = (((t * 130).toInt()) shl 24) or 0x4CC9F0
            c.drawCircle(tx, ty, Ui.dp(2f + t * 4.5f), Ui.fill)
        }
        val jx = width * 0.5f + sin(animTime * 0.9f) * (width * 0.30f)
        val jy = Ui.dp(90f) + sin(animTime * 1.8f) * Ui.dp(12f)
        val bank = cos(animTime * 0.9f) * 20f
        c.save()
        c.translate(jx, jy)
        c.rotate(bank)
        drawPlane(c, 0f, 0f, Ui.dp(24f))
        c.restore()

        val titleSize = if (width < Ui.dp(360f)) Ui.dp(30f) else Ui.dp(38f)
        val titleY = if (height < Ui.dp(560f)) Ui.dp(102f) else Ui.dp(126f)
        Ui.textCenter(c, "AIR GAMES", cx, titleY, titleSize)
        Ui.textCenter(
            c,
            "$totalFlagships FLAGSHIPS · $count3d 3D · $countMp MULTIPLAYER",
            cx,
            titleY + Ui.dp(24f),
            Ui.dp(10.5f),
            0xFF9BE7FF.toInt(),
            true
        )

        // AirMesh Host glow + primary buttons
        val glowAlpha = if (AirMeshService.isRunning) 0x552EB872 else 0x4400B4D8
        tmpRect.set(
            airMeshBtn.rect.left - Ui.dp(3f),
            airMeshBtn.rect.top - Ui.dp(3f),
            airMeshBtn.rect.right + Ui.dp(3f),
            airMeshBtn.rect.bottom + Ui.dp(3f)
        )
        Ui.roundRect(c, tmpRect, Ui.dp(16f), glowAlpha)

        for (b in scrollButtons.items) {
            if (b === showcase3d) {
                val lift = sin(animTime * 3.2f) * Ui.dp(2f)
                c.save()
                c.translate(0f, lift)
                tmpRect.set(b.rect.left - Ui.dp(2.5f), b.rect.top - Ui.dp(2.5f), b.rect.right + Ui.dp(2.5f), b.rect.bottom + Ui.dp(2.5f))
                Ui.roundRect(c, tmpRect, Ui.dp(16f), 0x44FFBE0B)
                b.draw(c)
                drawSheen(c, b.rect)
                c.restore()
            } else {
                b.draw(c)
                drawSheen(c, b.rect)
            }
        }

        // Continue Playing / Quick Launch Shelf
        if (recentButtons.items.isNotEmpty()) {
            val shelfLeft = airMeshBtn.rect.left
            val shelfRight = airMeshBtn.rect.right
            Ui.textLeft(c, recentHeaderLabel, shelfLeft, shelfTopY + Ui.dp(10f), Ui.dp(11.5f), 0xFFFFD166.toInt(), bold = true)
            c.save()
            c.clipRect(shelfLeft, shelfTopY + Ui.dp(16f), shelfRight, shelfBottomY)
            c.translate(-shelfScroll, 0f)
            for (b in recentButtons.items) {
                b.draw(c)
                shelfCardRect.set(b.rect.left + Ui.dp(2f), b.rect.top + Ui.dp(2f), b.rect.right - Ui.dp(2f), b.rect.top + b.rect.height() * 0.36f)
                sheenPaint.color = 0x22FFFFFF
                c.drawRoundRect(shelfCardRect, Ui.dp(10f), Ui.dp(10f), sheenPaint)
            }
            c.restore()
        }

        // Footer version & dynamic stats summary
        val footerY = multi.rect.bottom + Ui.dp(26f)
        val dtToast = System.currentTimeMillis() - Progression.lastToastTime
        if (Progression.lastToast.isNotEmpty() && dtToast < 3200) {
            Ui.textCenter(c, Progression.lastToast, cx, footerY - Ui.dp(16f), Ui.dp(12f), 0xFF00F5D4.toInt())
        }
        val footerText = if (width < Ui.dp(360f)) {
            "v$appVersion AirMesh · $totalFlagships Games ($count3d 3D) · ${Progression.gamesPlayed} Flights"
        } else {
            "v$appVersion AirMesh · $totalFlagships Flagships ($count3d 3D · $countMp MP) · ${Progression.gamesPlayed} Flights"
        }
        Ui.textCenter(
            c,
            footerText,
            cx,
            footerY + Ui.dp(2f),
            if (width < Ui.dp(360f)) Ui.dp(9.5f) else Ui.dp(10.5f),
            Ui.MUTED,
            false
        )

        c.restore()

        // Fixed Top Bar (XP / Coins + Difficulty + Music)
        Ui.roundRect(c, topBarRect, Ui.dp(12f), 0xDD141938.toInt())
        Ui.textLeft(
            c,
            topRankLabel,
            topBarRect.left + Ui.dp(10f),
            topBarRect.top + Ui.dp(14f),
            Ui.dp(11.5f),
            0xFFFFD166.toInt(),
            true
        )
        Ui.textLeft(
            c,
            topCoinLabel,
            topCoinX,
            topBarRect.top + Ui.dp(14f),
            Ui.dp(11.5f),
            Ui.TEXT,
            true
        )
        val barL = topBarRect.left + Ui.dp(10f)
        val barR = topBarRect.right - Ui.dp(10f)
        val barY = topBarRect.bottom - Ui.dp(9f)
        Ui.fill.color = 0xFF28305E.toInt()
        c.drawRoundRect(barL, barY - Ui.dp(3.5f), barR, barY + Ui.dp(2f), Ui.dp(3f), Ui.dp(3f), Ui.fill)
        Ui.fill.color = 0xFF00F5D4.toInt()
        val fillR = barL + (barR - barL) * Progression.levelProgress.coerceIn(0.05f, 1f)
        c.drawRoundRect(barL, barY - Ui.dp(3.5f), fillR, barY + Ui.dp(2f), Ui.dp(3f), Ui.dp(3f), Ui.fill)

        diffBtn.draw(c)
        soundBtn.draw(c)
    }

    private fun ellipsize(s: String, maxW: Float): String {
        if (Ui.text.measureText(s) <= maxW) return s
        var end = s.length
        while (end > 1 && Ui.text.measureText(s.substring(0, end) + "…") > maxW) end--
        return s.substring(0, end) + "…"
    }

    private fun drawSheen(c: Canvas, rect: RectF) {
        tmpRect.set(rect.left + Ui.dp(3f), rect.top + Ui.dp(3f), rect.right - Ui.dp(3f), rect.top + rect.height() * 0.40f)
        sheenPaint.color = 0x26FFFFFF
        c.drawRoundRect(tmpRect, Ui.dp(12f), Ui.dp(12f), sheenPaint)
    }

    private fun drawPlane(c: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx - s, cy + s * 0.2f); path.lineTo(cx + s, cy - s * 0.5f); path.lineTo(cx - s * 0.3f, cy + s * 0.6f)
        path.lineTo(cx - s * 0.35f, cy + s * 0.15f); path.close()
        Ui.fill.color = Ui.ACCENT; c.drawPath(path, Ui.fill)
        path.reset()
        path.moveTo(cx - s * 0.35f, cy + s * 0.15f); path.lineTo(cx + s, cy - s * 0.5f); path.lineTo(cx - s * 0.15f, cy + s * 0.75f); path.close()
        Ui.fill.color = Ui.ACCENT2; c.drawPath(path, Ui.fill)
        path.reset()
        path.moveTo(cx - s * 0.35f, cy + s * 0.15f); path.lineTo(cx + s, cy - s * 0.5f); path.lineTo(cx - s * 0.22f, cy + s * 0.38f); path.close()
        Ui.fill.color = 0x55FFFFFF; c.drawPath(path, Ui.fill)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (soundBtn.rect.contains(e.x, e.y) || soundBtn.pressed ||
            diffBtn.rect.contains(e.x, e.y) || diffBtn.pressed
        ) {
            return fixedButtons.onTouch(e, app)
        }

        val contentY = e.y + scroll
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                dragging = false
                draggingShelf = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(e.x - downX)
                val dy = abs(e.y - downY)
                if (!dragging && !draggingShelf) {
                    if (contentY in shelfTopY..shelfBottomY && recentButtons.items.isNotEmpty() && dx > Ui.dp(10f) && dx > dy) {
                        draggingShelf = true
                        recentButtons.cancel()
                        scrollButtons.cancel()
                    } else if (dy > Ui.dp(10f)) {
                        dragging = true
                        scrollButtons.cancel()
                        recentButtons.cancel()
                    }
                }
                if (draggingShelf) {
                    shelfScroll = (shelfScroll - (e.x - lastX)).coerceIn(0f, maxShelfScroll)
                    lastX = e.x
                    invalidate()
                    return true
                }
                if (dragging) {
                    scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll)
                    lastY = e.y
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingShelf) {
                    draggingShelf = false
                    return true
                }
                if (dragging) {
                    dragging = false
                    return true
                }
            }
        }

        if ((contentY in shelfTopY..shelfBottomY && e.x in airMeshBtn.rect.left..airMeshBtn.rect.right) ||
            recentButtons.items.any { it.pressed }
        ) {
            e.offsetLocation(shelfScroll, scroll)
            val handled = recentButtons.onTouch(e, app)
            e.offsetLocation(-shelfScroll, -scroll)
            if (handled) return true
        }

        return scrollButtons.onTouch(e, app, scroll)
    }

    override fun onDestroy() {
        active = false
        app.removeCallbacks(ticker)
    }
}

/** Shared header with a back button and live sound toggle. */
class Header(private val app: AppView, val title: String) {
    val back = Button("‹", Ui.CARD2) { app.back() }
    val music = Button(if (SoundEngine.musicEnabled) "♫" else "✕", if (SoundEngine.musicEnabled) Ui.GOOD else Ui.CARD) {
        val on = SoundEngine.toggleMusic()
        syncMusic(on)
    }
    private fun syncMusic(on: Boolean) {
        music.label = if (on) "♫" else "✕"
        music.color = if (on) Ui.GOOD else Ui.CARD
    }
    fun layout() {
        val s = Ui.dp(44f); val m = Ui.dp(14f)
        back.rect.set(m, m, m + s, m + s)
        back.textSize = Ui.dp(28f)
        syncMusic(SoundEngine.musicEnabled)
        music.rect.set(app.width - m - s, m, app.width - m, m + s)
        music.textSize = Ui.dp(20f)
    }
    val bottom get() = Ui.dp(72f)
    fun draw(c: Canvas, w: Int) {
        back.draw(c)
        music.draw(c)
        Ui.textCenter(c, title, w / 2f, Ui.dp(36f), Ui.dp(20f))
    }
}

/** Scrollable grid of flagship games (with per-game GameStats badges) + separated Endless Challenges tab! */
class GameListScreen(app: AppView, private val mode: Mode, initialCategory: String = "All") : Screen(app) {
    enum class Mode { SINGLE, HOST }

    private val header = Header(app, if (mode == Mode.SINGLE) "Games Library" else "Host: pick a game")
    private val allGames = GameRegistry.games.filter { if (mode == Mode.SINGLE) it.singlePlayer else it.multiPlayer }
    private val categories: List<String> = run {
        val raw = allGames.map { it.category }.distinct().sorted()
        val ordered = ArrayList<String>()
        ordered.add("All")
        if ("3D" in raw) ordered.add("3D")
        if ("Board" in raw) ordered.add("Board")
        if ("Viral" in raw) ordered.add("Viral")
        for (c in raw) if (c != "3D" && c != "Board" && c != "Viral") ordered.add(c)
        ordered
    }
    private var selectedCat = if (initialCategory in categories) initialCategory else "All"
    private var showPack = false
    private var page = 0
    private val pageSize = 20
    private var games: List<GameInfo> = allGames
    private val cachedStats = HashMap<String, GameRecord>()

    private val catButtons = ButtonSet()
    private val subButtons = ButtonSet()
    private val buttons = ButtonSet()
    private val pagerButtons = ButtonSet()

    private val badgeRect = RectF()
    private val medalRect = RectF()
    private val sheenRect = RectF()
    private var catScroll = 0f
    private var maxCatScroll = 0f
    private var scroll = 0f
    private var maxScroll = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var draggingCat = false

    private val packActiveCategory get() = if (selectedCat == "All") "3D" else selectedCat
    private val totalPages get() = PackCatalog.PER_CATEGORY / pageSize

    init {
        rebuildCategories()
        rebuildSubBar()
        rebuildGames()
    }

    private fun refreshCachedStats() {
        cachedStats.clear()
        for (g in games) {
            cachedStats[g.id] = GameStats.get(g.id)
        }
    }

    private fun rebuildCategories() {
        catButtons.clear()
        for (cat in categories) {
            val col = when {
                cat == selectedCat && cat == "3D" -> 0xFFFF6B35.toInt()
                cat == selectedCat && cat == "Board" -> 0xFF2B9348.toInt()
                cat == selectedCat -> Ui.ACCENT
                else -> Ui.CARD
            }
            catButtons.add(Button(cat, col) {
                if (selectedCat != cat) {
                    selectedCat = cat; page = 0; scroll = 0f
                    rebuildCategories(); rebuildSubBar(); rebuildGames()
                    layout(width, height); invalidate()
                }
            })
        }
    }

    private fun rebuildSubBar() {
        subButtons.clear()
        if (mode == Mode.HOST) return
        subButtons.add(Button("★ Flagships", if (!showPack) Ui.GOOD else Ui.CARD) {
            if (showPack) { showPack = false; page = 0; scroll = 0f; rebuildSubBar(); rebuildGames(); layout(width, height); invalidate() }
        })
        subButtons.add(Button("∞ Endless", if (showPack) 0xFFFF6B35.toInt() else Ui.CARD) {
            if (!showPack) { showPack = true; page = 0; scroll = 0f; rebuildSubBar(); rebuildGames(); layout(width, height); invalidate() }
        })
        subButtons.add(Button("🎲 Surprise", Ui.CARD2) {
            val pool = if (!showPack && allGames.isNotEmpty()) allGames.random()
            else PackCatalog.build(if (selectedCat == "All") PackCatalog.CATEGORIES.random() else selectedCat, Random.nextInt(PackCatalog.PER_CATEGORY))
            GameStats.recordPlayStart(pool.id, pool.category)
            app.push(pool.create(app, OfflineSession()))
        })
    }

    private fun rebuildPager() {
        pagerButtons.clear()
        if (!showPack || mode == Mode.HOST) return
        pagerButtons.add(Button("‹ Prev", if (page > 0) Ui.CARD2 else Ui.CARD) {
            if (page > 0) { page--; scroll = 0f; rebuildGames(); layout(width, height); invalidate() }
        })
        pagerButtons.add(Button("Page ${page + 1}/$totalPages", Ui.CARD) {
            page = (page + 5) % totalPages; scroll = 0f; rebuildGames(); layout(width, height); invalidate()
        })
        pagerButtons.add(Button("Next ›", if (page < totalPages - 1) Ui.ACCENT else Ui.CARD) {
            if (page < totalPages - 1) { page++; scroll = 0f; rebuildGames(); layout(width, height); invalidate() }
        })
    }

    private fun rebuildGames() {
        games = if (showPack && mode == Mode.SINGLE) {
            val cat = packActiveCategory
            val start = page * pageSize
            (start until (start + pageSize).coerceAtMost(PackCatalog.PER_CATEGORY)).map { PackCatalog.build(cat, it) }
        } else {
            if (selectedCat == "All") allGames else allGames.filter { it.category == selectedCat }
        }
        refreshCachedStats()
        buttons.clear()
        buttons.add(header.back)
        buttons.add(header.music)
        for (g in games) {
            buttons.add(Button(g.name, g.color, g.tagline) {
                if (mode == Mode.SINGLE) {
                    GameStats.recordPlayStart(g.id, g.category)
                    app.push(g.create(app, OfflineSession()))
                } else {
                    app.push(HostLobbyScreen(app, g))
                }
            })
        }
        rebuildPager()
    }

    private val catBarTop get() = header.bottom
    private val catBarBottom get() = header.bottom + Ui.dp(42f)
    private val subBarTop get() = catBarBottom + Ui.dp(4f)
    private val subBarBottom get() = if (mode == Mode.SINGLE) subBarTop + Ui.dp(40f) else catBarBottom
    private val pagerH get() = if (showPack && mode == Mode.SINGLE) Ui.dp(56f) else 0f

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        header.layout()
        refreshCachedStats()
        val pad = Ui.dp(14f)

        var cx = pad
        val pillH = Ui.dp(34f)
        val pillY = catBarTop + Ui.dp(2f)
        for (b in catButtons.items) {
            Ui.text.textSize = Ui.dp(13f)
            val pw = Ui.text.measureText(b.label) + Ui.dp(26f)
            b.rect.set(cx, pillY, cx + pw, pillY + pillH)
            b.textSize = Ui.dp(13f)
            cx += pw + Ui.dp(8f)
        }
        maxCatScroll = maxOf(0f, cx + pad - Ui.dp(8f) - w)
        catScroll = catScroll.coerceIn(0f, maxCatScroll)

        if (mode == Mode.SINGLE && subButtons.items.size == 3) {
            val sw = (w - pad * 2 - Ui.dp(16f)) / 3f
            val compactSub = sw < Ui.dp(136f)
            subButtons.items[0].label = if (compactSub) "★ Flagships" else "★ Flagships (${allGames.size})"
            subButtons.items[1].label = if (compactSub) "∞ Endless" else "∞ Endless Challenges"
            for ((i, b) in subButtons.items.withIndex()) {
                val x = pad + i * (sw + Ui.dp(8f))
                b.rect.set(x, subBarTop, x + sw, subBarTop + Ui.dp(34f))
                var ts = Ui.dp(11.5f)
                Ui.text.textSize = ts
                val maxLabelW = (sw - Ui.dp(10f)).coerceAtLeast(Ui.dp(32f))
                val measured = Ui.text.measureText(b.label)
                if (measured > maxLabelW && measured > 0f) {
                    ts = (ts * (maxLabelW / measured)).coerceAtLeast(Ui.dp(8.5f))
                }
                b.textSize = ts
            }
        }

        if (showPack && mode == Mode.SINGLE && pagerButtons.items.size == 3) {
            val py = h - Ui.dp(48f)
            val pw = (w - pad * 2 - Ui.dp(16f)) / 3f
            for ((i, b) in pagerButtons.items.withIndex()) {
                val x = pad + i * (pw + Ui.dp(8f))
                b.rect.set(x, py, x + pw, py + Ui.dp(38f))
                b.textSize = Ui.dp(12f)
            }
        }

        val cols = maxOf(2, (w / Ui.dp(190f)).toInt())
        val cw = (w - pad * (cols + 1)) / cols
        val ch = Ui.dp(124f)
        val top = subBarBottom + Ui.dp(10f)
        val cardTextSize = if (cw < Ui.dp(160f)) Ui.dp(13.5f) else Ui.dp(15.5f)
        for ((i, b) in buttons.items.drop(2).withIndex()) {
            val col = i % cols; val row = i / cols
            val x = pad + col * (cw + pad); val y = top + row * (ch + pad)
            b.rect.set(x, y, x + cw, y + ch)
            b.textSize = cardTextSize
        }
        val rows = (games.size + cols - 1) / cols
        maxScroll = maxOf(0f, top + rows * (ch + pad) - (h - pagerH) + pad)
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    override fun draw(c: Canvas) {
        c.save()
        c.translate(0f, -scroll)
        for ((idx, b) in buttons.items.withIndex()) {
            if (b === header.back || b === header.music) continue
            if (b.rect.bottom < scroll || b.rect.top > scroll + height) continue
            c.save()
            c.clipRect(b.rect)
            b.draw(c)
            sheenRect.set(b.rect.left + Ui.dp(3f), b.rect.top + Ui.dp(3f), b.rect.right - Ui.dp(3f), b.rect.top + b.rect.height() * 0.34f)
            Ui.roundRect(c, sheenRect, Ui.dp(11f), 0x24FFFFFF)

            val g = games.getOrNull(idx - 2)
            if (g != null) {
                if (g.category == "3D") {
                    badgeRect.set(b.rect.right - Ui.dp(38f), b.rect.top + Ui.dp(8f), b.rect.right - Ui.dp(8f), b.rect.top + Ui.dp(26f))
                    Ui.roundRect(c, badgeRect, Ui.dp(7f), 0xEE101325.toInt())
                    Ui.textCenter(c, "3D", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(10f), 0xFFFFD166.toInt())
                } else if (g.multiPlayer) {
                    badgeRect.set(b.rect.right - Ui.dp(40f), b.rect.top + Ui.dp(8f), b.rect.right - Ui.dp(8f), b.rect.top + Ui.dp(26f))
                    Ui.roundRect(c, badgeRect, Ui.dp(7f), 0xCC0F1226.toInt())
                    Ui.textCenter(c, "MP", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(10f), 0xFF7AF2CB.toInt())
                }

                if (!showPack) {
                    val rec = cachedStats[g.id]
                    if (rec != null) {
                        val medalGlyph = when (rec.bestMedal) {
                            1 -> "🥉"
                            2 -> "🥈"
                            3 -> "🥇"
                            4 -> "💎"
                            else -> ""
                        }
                        if (medalGlyph.isNotEmpty()) {
                            medalRect.set(b.rect.left + Ui.dp(8f), b.rect.top + Ui.dp(8f), b.rect.left + Ui.dp(30f), b.rect.top + Ui.dp(26f))
                            Ui.roundRect(c, medalRect, Ui.dp(7f), 0xBB101325.toInt())
                            Ui.textCenter(c, medalGlyph, medalRect.centerX(), medalRect.centerY(), Ui.dp(11f), Ui.TEXT)
                        }
                        val statsTs = if (b.rect.width() < Ui.dp(160f)) Ui.dp(9f) else Ui.dp(10f)
                        Ui.textCenter(
                            c,
                            "▶ ${rec.playCount}× · 🔥 ${rec.currentStreak} · 🏆 ${rec.bestScore}",
                            b.rect.centerX(),
                            b.rect.bottom - Ui.dp(11f),
                            statsTs,
                            0xEEFFFFFF.toInt(),
                            bold = true
                        )
                    }
                }
            }
            c.restore()
        }
        c.restore()

        Ui.fill.color = Ui.BG
        c.drawRect(0f, 0f, width.toFloat(), subBarBottom + Ui.dp(4f), Ui.fill)
        header.draw(c, width)

        c.save()
        c.translate(-catScroll, 0f)
        catButtons.draw(c)
        c.restore()
        if (mode == Mode.SINGLE) subButtons.draw(c)

        if (showPack && mode == Mode.SINGLE) {
            Ui.fill.color = 0xF00F1226.toInt()
            c.drawRect(0f, height - pagerH, width.toFloat(), height.toFloat(), Ui.fill)
            pagerButtons.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (header.back.rect.contains(e.x, e.y) || header.back.pressed || header.music.rect.contains(e.x, e.y) || header.music.pressed) {
            val bs = ButtonSet(); bs.items.add(header.back); bs.items.add(header.music); return bs.onTouch(e, app)
        }
        if (showPack && mode == Mode.SINGLE && e.y >= height - pagerH) return pagerButtons.onTouch(e, app)
        if (mode == Mode.SINGLE && e.y in subBarTop..subBarBottom) return subButtons.onTouch(e, app)
        if ((e.y in catBarTop..catBarBottom) || draggingCat) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; lastX = e.x; draggingCat = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!draggingCat && abs(e.x - downX) > Ui.dp(10f)) { draggingCat = true; catButtons.cancel() }
                    if (draggingCat) { catScroll = (catScroll - (e.x - lastX)).coerceIn(0f, maxCatScroll); lastX = e.x; invalidate(); return true }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (draggingCat) { draggingCat = false; return true }
            }
            val origX = e.x
            e.offsetLocation(catScroll, 0f)
            val handled = catButtons.onTouch(e, app)
            e.offsetLocation(-catScroll, 0f)
            if (handled || origX >= 0f) return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = e.y; lastY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - downY) > Ui.dp(10f)) { dragging = true; buttons.cancel() }
                if (dragging) { scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll); lastY = e.y; invalidate(); return true }
            }
        }
        if (dragging && e.actionMasked == MotionEvent.ACTION_UP) { dragging = false; return true }
        return buttons.onTouch(e, app, scroll)
    }
}

class MultiplayerScreen(app: AppView) : Screen(app) {
    private val header = Header(app, "Multiplayer")
    private val fixedButtons = ButtonSet()
    private val buttons = ButtonSet()
    private val airmesh = buttons.add(Button("AirMesh Browser Party", 0xFF0096C7.toInt(), "Any phone joins via QR & Safari/Chrome") {
        app.push(AirMeshHostScreen(app))
    })
    private val host = buttons.add(Button("Host a native game", Ui.ACCENT2, "Your phone runs the game") {
        app.push(GameListScreen(app, GameListScreen.Mode.HOST))
    })
    private val join = buttons.add(Button("Join a native game", Ui.ACCENT, "Finds nearby hosts automatically") {
        app.push(JoinScreen(app))
    })
    private val card = RectF()
    private var scroll = 0f
    private var maxScroll = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false

    init { fixedButtons.add(header.back); fixedButtons.add(header.music) }

    override fun layout(w: Int, h: Int) {
        header.layout()
        val pad = Ui.dp(20f)
        val bw = minOf(w - pad * 2, Ui.dp(480f)); val cx = w / 2f
        val bh = Ui.dp(74f)
        var y = header.bottom + Ui.dp(10f)
        airmesh.rect.set(cx - bw / 2, y, cx + bw / 2, y + bh); y += bh + Ui.dp(12f)
        host.rect.set(cx - bw / 2, y, cx + bw / 2, y + bh); y += bh + Ui.dp(12f)
        join.rect.set(cx - bw / 2, y, cx + bw / 2, y + bh); y += bh + Ui.dp(16f)
        val cardBot = maxOf(y + Ui.dp(170f), h - Ui.dp(16f))
        card.set(cx - bw / 2, y, cx + bw / 2, cardBot)
        maxScroll = maxOf(0f, y + Ui.dp(170f) + Ui.dp(16f) - h)
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    override fun draw(c: Canvas) {
        c.save()
        c.translate(0f, -scroll)
        buttons.draw(c)
        Ui.roundRect(c, card, Ui.dp(14f), Ui.CARD)
        val x = card.left + Ui.dp(16f); val mw = card.width() - Ui.dp(32f)
        var y = card.top + Ui.dp(12f)
        Ui.textLeft(c, "How it works (no internet)", x, y + Ui.dp(10f), Ui.dp(16f), Ui.TEXT, bold = true); y += Ui.dp(28f)
        y += Ui.textWrapped(c, "1. Tap AirMesh Browser Party to share Wi-Fi + QR so friends play in Safari/Chrome or download the APK offline.", x, y, mw, Ui.dp(13f))
        Ui.textWrapped(c, "2. Or host/join native LAN games over Mobile Hotspot or in-flight Wi-Fi.", x, y, mw, Ui.dp(13f))
        c.restore()

        Ui.fill.color = Ui.BG
        c.drawRect(0f, 0f, width.toFloat(), header.bottom, Ui.fill)
        header.draw(c, width)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (header.back.rect.contains(e.x, e.y) || header.back.pressed ||
            header.music.rect.contains(e.x, e.y) || header.music.pressed
        ) {
            return fixedButtons.onTouch(e, app)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = e.y; lastY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - downY) > Ui.dp(10f)) { dragging = true; buttons.cancel() }
                if (dragging) { scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll); lastY = e.y; invalidate(); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; return true }
        }
        return buttons.onTouch(e, app, scroll)
    }
}
