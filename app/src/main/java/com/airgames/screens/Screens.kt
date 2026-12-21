// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.screens

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Progression
import com.airgames.core.Screen
import com.airgames.core.Ui
import com.airgames.games.GameInfo
import com.airgames.games.GameRegistry
import com.airgames.games.packs.PackCatalog
import kotlin.math.*
import kotlin.random.Random

/** Living, animated Home Screen with drifting nebula, flying jet ribbon, XP bar & Music toggle! */
class HomeScreen(app: AppView) : Screen(app) {
    private val buttons = ButtonSet()
    private val soundBtn = buttons.add(Button(if (SoundEngine.musicEnabled) "♫" else "✕", Ui.CARD2) {
        val on = SoundEngine.toggleMusic()
        updateSoundBtn(on)
    })
    private val diffBtn = buttons.add(Button(Progression.diffName, Progression.diffColor) {
        Progression.cycleDifficulty()
        syncDiffBtn()
        SoundEngine.perfect(Progression.difficulty + 1)
    })
    private val showcase3d = buttons.add(Button("3D ARCADE", 0xFFFF6B35.toInt(), "8 True OpenGL 3D Games · Shake, Music & FX") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE, initialCategory = "3D"))
    })
    private val single = buttons.add(Button("SINGLE PLAYER", Ui.ACCENT, "76 Flagships + 8,000 Pack Games") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE))
    })
    private val boardBtn = buttons.add(Button("BOARD GAMES", 0xFF2B9348.toInt(), "3D Ludo, Chess, Carrom, Monopoly, UNO") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE, initialCategory = "Board"))
    })
    private val multi = buttons.add(Button("MULTIPLAYER", Ui.ACCENT2, "35 Hotspot Games · Zero Internet Needed") {
        app.push(MultiplayerScreen(app))
    })

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val tmpRect = RectF()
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
            val jy = height * 0.16f + sin(animTime * 1.8f) * Ui.dp(18f)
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
        app.postOnAnimation(ticker)
    }

    private fun updateSoundBtn(on: Boolean) {
        soundBtn.label = if (on) "♫" else "✕"
        soundBtn.color = if (on) Ui.GOOD else Ui.CARD
    }

    private fun syncDiffBtn() {
        diffBtn.label = Progression.diffName
        diffBtn.color = Progression.diffColor
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        active = true
        updateSoundBtn(SoundEngine.musicEnabled)
        syncDiffBtn()
        soundBtn.rect.set(w - Ui.dp(58f), Ui.dp(14f), w - Ui.dp(14f), Ui.dp(58f))
        soundBtn.textSize = Ui.dp(22f)
        diffBtn.rect.set(w - Ui.dp(146f), Ui.dp(14f), w - Ui.dp(66f), Ui.dp(58f))
        diffBtn.textSize = Ui.dp(12f)

        val pad = Ui.dp(22f)
        val bw = minOf(w - pad * 2, Ui.dp(460f))
        val bh = Ui.dp(74f)
        val gap = Ui.dp(13f)
        val cx = w / 2f
        val top = h * 0.39f
        showcase3d.rect.set(cx - bw / 2, top, cx + bw / 2, top + bh)
        single.rect.set(cx - bw / 2, top + (bh + gap), cx + bw / 2, top + (bh + gap) + bh)
        boardBtn.rect.set(cx - bw / 2, top + (bh + gap) * 2, cx + bw / 2, top + (bh + gap) * 2 + bh)
        multi.rect.set(cx - bw / 2, top + (bh + gap) * 3, cx + bw / 2, top + (bh + gap) * 3 + bh)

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

        // Animated breathing nebula orbs
        val cx = width / 2f
        val pulse = 1f + sin(animTime * 1.6f) * 0.08f
        glowPaint.color = 0x224F8CFF
        c.drawCircle(cx - Ui.dp(80f), height * 0.17f, Ui.dp(96f) * pulse, glowPaint)
        glowPaint.color = 0x22FF5C8A
        c.drawCircle(cx + Ui.dp(90f), height * 0.21f, Ui.dp(86f) * (2f - pulse), glowPaint)
        glowPaint.color = 0x16FF9F1C
        c.drawCircle(cx, height * 0.45f, Ui.dp(150f) * pulse, glowPaint)

        // Top-left Pilot Level XP Bar + Coin counter
        tmpRect.set(Ui.dp(14f), Ui.dp(14f), maxOf(Ui.dp(170f), width - Ui.dp(156f)), Ui.dp(58f))
        Ui.roundRect(c, tmpRect, Ui.dp(14f), 0xBB161B3B.toInt())
        Ui.textLeft(c, "LV.${Progression.level} ${Progression.rankTitle}", tmpRect.left + Ui.dp(12f), tmpRect.top + Ui.dp(16f), Ui.dp(12f), 0xFFFFD166.toInt(), true)
        Ui.textLeft(c, "🪙 ${Progression.coins}", tmpRect.right - Ui.dp(62f), tmpRect.top + Ui.dp(16f), Ui.dp(12f), Ui.TEXT, true)
        // XP progress fill
        val barL = tmpRect.left + Ui.dp(12f)
        val barR = tmpRect.right - Ui.dp(12f)
        val barY = tmpRect.bottom - Ui.dp(12f)
        Ui.fill.color = 0xFF28305E.toInt()
        c.drawRoundRect(barL, barY - Ui.dp(4f), barR, barY + Ui.dp(2f), Ui.dp(3f), Ui.dp(3f), Ui.fill)
        Ui.fill.color = 0xFF00F5D4.toInt()
        val fillR = barL + (barR - barL) * Progression.levelProgress.coerceIn(0.05f, 1f)
        c.drawRoundRect(barL, barY - Ui.dp(4f), fillR, barY + Ui.dp(2f), Ui.dp(3f), Ui.dp(3f), Ui.fill)

        // Live flying jet + glowing ribbon trail
        for (k in 0 until trailX.size) {
            val idx = (trailPtr - trailX.size + k + 1000 * trailX.size) % trailX.size
            val tx = trailX[idx]; val ty = trailY[idx]
            if (tx == 0f) continue
            val t = k.toFloat() / trailX.size
            Ui.fill.color = (((t * 140).toInt()) shl 24) or 0x4CC9F0
            c.drawCircle(tx, ty, Ui.dp(2f + t * 5f), Ui.fill)
        }
        val jx = width * 0.5f + sin(animTime * 0.9f) * (width * 0.30f)
        val jy = height * 0.16f + sin(animTime * 1.8f) * Ui.dp(18f)
        val bank = cos(animTime * 0.9f) * 20f
        c.save()
        c.translate(jx, jy)
        c.rotate(bank)
        drawPlane(c, 0f, 0f, Ui.dp(28f))
        c.restore()

        Ui.textCenter(c, "AIR GAMES", cx, height * 0.27f, Ui.dp(42f))
        Ui.textCenter(c, "MEGA 3D ARCADE · SYNTH MUSIC · OFFLINE", cx, height * 0.27f + Ui.dp(30f), Ui.dp(11f), 0xFF9BE7FF.toInt(), true)

        // Animated glossy hero buttons (breathing glow on 3D Arcade!)
        soundBtn.draw(c)
        diffBtn.draw(c)
        for ((i, b) in buttons.items.withIndex()) {
            if (b === soundBtn || b === diffBtn) continue
            val lift = if (i == 2) sin(animTime * 3.2f) * Ui.dp(2.5f) else 0f
            c.save()
            c.translate(0f, lift)
            if (i == 2) {
                tmpRect.set(b.rect.left - Ui.dp(3f), b.rect.top - Ui.dp(3f), b.rect.right + Ui.dp(3f), b.rect.bottom + Ui.dp(3f))
                Ui.roundRect(c, tmpRect, Ui.dp(16f), 0x44FFBE0B)
            }
            b.draw(c)
            tmpRect.set(b.rect.left + Ui.dp(3f), b.rect.top + Ui.dp(3f), b.rect.right - Ui.dp(3f), b.rect.top + b.rect.height() * 0.42f)
            sheenPaint.color = 0x28FFFFFF
            c.drawRoundRect(tmpRect, Ui.dp(12f), Ui.dp(12f), sheenPaint)
            c.restore()
        }

        // Level-up / XP toast
        val dtToast = System.currentTimeMillis() - Progression.lastToastTime
        if (Progression.lastToast.isNotEmpty() && dtToast < 3200) {
            Ui.textCenter(c, Progression.lastToast, cx, height - Ui.dp(46f), Ui.dp(13f), 0xFF00F5D4.toInt())
        }
        Ui.textCenter(c, "v3.0 Mega Cook · 76 Flagships (8 3D) · ${Progression.gamesPlayed} Flights Played", cx, height - Ui.dp(20f), Ui.dp(11f), Ui.MUTED, false)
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

    override fun onTouch(e: MotionEvent) = buttons.onTouch(e, app)
    override fun onDestroy() { active = false; app.removeCallbacks(ticker) }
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

/** Scrollable grid of flagship games + lazy-paginated 1,000-per-category pack browser! */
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

    private val catButtons = ButtonSet()
    private val subButtons = ButtonSet()
    private val buttons = ButtonSet()
    private val pagerButtons = ButtonSet()

    private val badgeRect = RectF()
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
        val catLabel = if (selectedCat == "All") "8,000" else "1,000"
        subButtons.add(Button("★ Featured", if (!showPack) Ui.GOOD else Ui.CARD) {
            if (showPack) { showPack = false; page = 0; scroll = 0f; rebuildSubBar(); rebuildGames(); layout(width, height); invalidate() }
        })
        subButtons.add(Button("+$catLabel Pack", if (showPack) 0xFFFF6B35.toInt() else Ui.CARD) {
            if (!showPack) { showPack = true; page = 0; scroll = 0f; rebuildSubBar(); rebuildGames(); layout(width, height); invalidate() }
        })
        subButtons.add(Button("🎲 Surprise", Ui.CARD2) {
            val pool = if (!showPack && allGames.isNotEmpty()) allGames.random()
            else PackCatalog.build(if (selectedCat == "All") PackCatalog.CATEGORIES.random() else selectedCat, Random.nextInt(PackCatalog.PER_CATEGORY))
            app.push(pool.create(app, com.airgames.net.OfflineSession()))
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
        buttons.clear()
        buttons.add(header.back)
        buttons.add(header.music)
        for (g in games) {
            buttons.add(Button(g.name, g.color, g.tagline) {
                if (mode == Mode.SINGLE) app.push(g.create(app, com.airgames.net.OfflineSession()))
                else app.push(HostLobbyScreen(app, g))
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
            for ((i, b) in subButtons.items.withIndex()) {
                val x = pad + i * (sw + Ui.dp(8f))
                b.rect.set(x, subBarTop, x + sw, subBarTop + Ui.dp(34f))
                b.textSize = Ui.dp(12f)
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
        val ch = Ui.dp(112f)
        val top = subBarBottom + Ui.dp(10f)
        for ((i, b) in buttons.items.drop(2).withIndex()) {
            val col = i % cols; val row = i / cols
            val x = pad + col * (cw + pad); val y = top + row * (ch + pad)
            b.rect.set(x, y, x + cw, y + ch)
            b.textSize = Ui.dp(16f)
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
            b.draw(c)
            sheenRect.set(b.rect.left + Ui.dp(3f), b.rect.top + Ui.dp(3f), b.rect.right - Ui.dp(3f), b.rect.top + b.rect.height() * 0.36f)
            Ui.roundRect(c, sheenRect, Ui.dp(11f), 0x24FFFFFF)

            val g = games.getOrNull(idx - 2) ?: continue
            if (g.category == "3D") {
                badgeRect.set(b.rect.right - Ui.dp(38f), b.rect.top + Ui.dp(8f), b.rect.right - Ui.dp(8f), b.rect.top + Ui.dp(26f))
                Ui.roundRect(c, badgeRect, Ui.dp(7f), 0xEE101325.toInt())
                Ui.textCenter(c, "3D", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(10f), 0xFFFFD166.toInt())
            } else if (g.multiPlayer) {
                badgeRect.set(b.rect.right - Ui.dp(40f), b.rect.top + Ui.dp(8f), b.rect.right - Ui.dp(8f), b.rect.top + Ui.dp(26f))
                Ui.roundRect(c, badgeRect, Ui.dp(7f), 0xCC0F1226.toInt())
                Ui.textCenter(c, "MP", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(10f), 0xFF7AF2CB.toInt())
            }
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
    private val buttons = ButtonSet()
    private val host = buttons.add(Button("Host a game", Ui.ACCENT2, "Your phone runs the game") {
        app.push(GameListScreen(app, GameListScreen.Mode.HOST))
    })
    private val join = buttons.add(Button("Join a game", Ui.ACCENT, "Finds nearby hosts automatically") {
        app.push(JoinScreen(app))
    })
    private val card = RectF()

    init { buttons.add(header.back); buttons.add(header.music) }

    override fun layout(w: Int, h: Int) {
        header.layout()
        val pad = Ui.dp(20f)
        val bw = minOf(w - pad * 2, Ui.dp(460f)); val cx = w / 2f
        val bh = Ui.dp(92f)
        var y = header.bottom + Ui.dp(12f)
        host.rect.set(cx - bw / 2, y, cx + bw / 2, y + bh); y += bh + Ui.dp(16f)
        join.rect.set(cx - bw / 2, y, cx + bw / 2, y + bh); y += bh + Ui.dp(24f)
        card.set(cx - bw / 2, y, cx + bw / 2, y + Ui.dp(220f))
    }

    override fun draw(c: Canvas) {
        header.draw(c, width)
        buttons.draw(c)
        Ui.roundRect(c, card, Ui.dp(14f), Ui.CARD)
        val x = card.left + Ui.dp(16f); val mw = card.width() - Ui.dp(32f)
        var y = card.top + Ui.dp(12f)
        Ui.textLeft(c, "How it works (no internet)", x, y + Ui.dp(10f), Ui.dp(16f), Ui.TEXT, bold = true); y += Ui.dp(28f)
        y += Ui.textWrapped(c, "1. Host turns on Mobile Hotspot (works in flight mode with Wi-Fi on), or taps Create Hotspot in the lobby.", x, y, mw, Ui.dp(14f))
        y += Ui.textWrapped(c, "2. Friends connect to that Wi-Fi using its password.", x, y, mw, Ui.dp(14f))
        y += Ui.textWrapped(c, "3. Friends tap Join. The game appears automatically.", x, y, mw, Ui.dp(14f))
        Ui.textWrapped(c, "Already on the same Wi-Fi (e.g. in-flight Wi-Fi)? That works too.", x, y, mw, Ui.dp(14f))
    }

    override fun onTouch(e: MotionEvent) = buttons.onTouch(e, app)
}
