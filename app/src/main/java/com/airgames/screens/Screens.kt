package com.airgames.screens

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Screen
import com.airgames.core.Ui

class HomeScreen(app: AppView) : Screen(app) {
    private val buttons = ButtonSet()
    private val showcase3d = buttons.add(Button("3D Showcase", 0xFFFF7A00.toInt(), "6 hardware-accelerated OpenGL 3D games") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE, initialCategory = "3D"))
    })
    private val single = buttons.add(Button("Single Player", Ui.ACCENT, "62 offline games · runners, viral & puzzles") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE))
    })
    private val multi = buttons.add(Button("Multiplayer", Ui.ACCENT2, "23 hotspot games · no internet needed") {
        app.push(MultiplayerScreen(app))
    })

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val starX = FloatArray(42)
    private val starY = FloatArray(42)
    private val starR = FloatArray(42)
    private val tmpRect = RectF()
    private var lastBgH = 0

    init {
        val rng = kotlin.random.Random(42)
        for (i in starX.indices) {
            starX[i] = rng.nextFloat()
            starY[i] = rng.nextFloat()
            starR[i] = 1f + rng.nextFloat() * 2.2f
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(24f)
        val bw = minOf(w - pad * 2, Ui.dp(460f))
        val bh = Ui.dp(82f)
        val gap = Ui.dp(14f)
        val cx = w / 2f
        val top = h * 0.43f
        showcase3d.rect.set(cx - bw / 2, top, cx + bw / 2, top + bh)
        single.rect.set(cx - bw / 2, top + bh + gap, cx + bw / 2, top + bh * 2 + gap)
        multi.rect.set(cx - bw / 2, top + (bh + gap) * 2, cx + bw / 2, top + bh * 3 + gap * 2)
        if (h != lastBgH) {
            lastBgH = h
            bgPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(0xFF0A0D1E.toInt(), 0xFF141B3E.toInt(), 0xFF0B0E21.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun draw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Subtle starfield
        Ui.fill.color = 0x55FFFFFF
        for (i in starX.indices) {
            c.drawCircle(starX[i] * width, starY[i] * height, Ui.dp(starR[i] * 0.65f), Ui.fill)
        }

        // Ambient glow halo behind logo
        val cx = width / 2f
        val logoY = height * 0.18f
        Ui.fill.color = 0x1A4F8CFF
        c.drawCircle(cx, logoY, Ui.dp(84f), Ui.fill)
        Ui.fill.color = 0x18FF5C8A
        c.drawCircle(cx + Ui.dp(18f), logoY + Ui.dp(12f), Ui.dp(56f), Ui.fill)

        drawPlane(c, cx, logoY, Ui.dp(44f))
        Ui.textCenter(c, "AIR GAMES", cx, height * 0.30f, Ui.dp(42f))
        Ui.textCenter(c, "3D & OFFLINE ARCADE · ZERO INTERNET", cx, height * 0.30f + Ui.dp(34f), Ui.dp(12f), 0xFFB8C4F0.toInt(), bold = true)

        // Draw buttons with glossy top sheen
        for (b in buttons.items) {
            b.draw(c)
            tmpRect.set(b.rect.left + Ui.dp(3f), b.rect.top + Ui.dp(3f), b.rect.right - Ui.dp(3f), b.rect.top + b.rect.height() * 0.46f)
            sheenPaint.color = 0x26FFFFFF
            c.drawRoundRect(tmpRect, Ui.dp(12f), Ui.dp(12f), sheenPaint)
        }
        Ui.textCenter(c, "v1.0.0 · 62 games (6 OpenGL 3D · 23 MP)", cx, height - Ui.dp(24f), Ui.dp(12f), Ui.MUTED, bold = false)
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
}

/** Shared header with a back button. */
class Header(private val app: AppView, val title: String) {
    val back = Button("‹", Ui.CARD2) { app.back() }
    fun layout() {
        val s = Ui.dp(44f); val m = Ui.dp(14f)
        back.rect.set(m, m, m + s, m + s)
        back.textSize = Ui.dp(28f)
    }
    val bottom get() = Ui.dp(72f)
    fun draw(c: Canvas, w: Int) {
        back.draw(c)
        Ui.textCenter(c, title, w / 2f, Ui.dp(36f), Ui.dp(20f))
    }
}

/** Scrollable grid of games with category filter pills & crisp 3D / MP badges. */
class GameListScreen(app: AppView, private val mode: Mode, initialCategory: String = "All") : Screen(app) {
    enum class Mode { SINGLE, HOST }

    private val header = Header(app, if (mode == Mode.SINGLE) "Games Library" else "Host: pick a game")
    private val allGames = com.airgames.games.GameRegistry.games.filter { if (mode == Mode.SINGLE) it.singlePlayer else it.multiPlayer }
    private val categories: List<String> = run {
        val raw = allGames.map { it.category }.distinct().sorted()
        val ordered = ArrayList<String>()
        ordered.add("All")
        if ("3D" in raw) ordered.add("3D")
        if ("Viral" in raw) ordered.add("Viral")
        for (c in raw) if (c != "3D" && c != "Viral") ordered.add(c)
        ordered
    }
    private var selectedCat = if (initialCategory in categories) initialCategory else "All"
    private var games = allGames
    private val catButtons = ButtonSet()
    private val buttons = ButtonSet()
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

    init {
        rebuildCategories()
        rebuildGames()
    }

    private fun rebuildCategories() {
        catButtons.clear()
        for (cat in categories) {
            val col = when {
                cat == selectedCat && cat == "3D" -> 0xFFFF7A00.toInt()
                cat == selectedCat -> Ui.ACCENT
                else -> Ui.CARD
            }
            catButtons.add(Button(cat, col) {
                if (selectedCat != cat) {
                    selectedCat = cat
                    scroll = 0f
                    rebuildCategories()
                    rebuildGames()
                    layout(width, height)
                    invalidate()
                }
            })
        }
    }

    private fun rebuildGames() {
        games = if (selectedCat == "All") allGames else allGames.filter { it.category == selectedCat }
        buttons.clear()
        buttons.add(header.back)
        for (g in games) {
            buttons.add(Button(g.name, g.color, g.tagline) {
                if (mode == Mode.SINGLE) app.push(g.create(app, com.airgames.net.OfflineSession()))
                else app.push(HostLobbyScreen(app, g))
            })
        }
    }

    private val catBarTop get() = header.bottom
    private val catBarBottom get() = if (categories.size > 2) header.bottom + Ui.dp(46f) else header.bottom

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        header.layout()
        val pad = Ui.dp(14f)

        // Horizontal category pills
        var cx = pad
        val pillH = Ui.dp(34f)
        val pillY = catBarTop + Ui.dp(2f)
        for (b in catButtons.items) {
            Ui.text.textSize = Ui.dp(13f)
            val pw = Ui.text.measureText(b.label) + Ui.dp(28f)
            b.rect.set(cx, pillY, cx + pw, pillY + pillH)
            b.textSize = Ui.dp(13f)
            cx += pw + Ui.dp(8f)
        }
        maxCatScroll = maxOf(0f, cx + pad - Ui.dp(8f) - w)
        catScroll = catScroll.coerceIn(0f, maxCatScroll)

        // Game card grid
        val cols = maxOf(2, (w / Ui.dp(190f)).toInt())
        val cw = (w - pad * (cols + 1)) / cols
        val ch = Ui.dp(116f)
        val top = catBarBottom + Ui.dp(8f)
        for ((i, b) in buttons.items.drop(1).withIndex()) {
            val col = i % cols; val row = i / cols
            val x = pad + col * (cw + pad); val y = top + row * (ch + pad)
            b.rect.set(x, y, x + cw, y + ch)
            b.textSize = Ui.dp(17f)
        }
        val rows = (games.size + cols - 1) / cols
        maxScroll = maxOf(0f, top + rows * (ch + pad) - h + pad)
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    override fun draw(c: Canvas) {
        c.save()
        c.translate(0f, -scroll)
        for ((idx, b) in buttons.items.withIndex()) {
            if (b === header.back) continue
            if (b.rect.bottom < scroll || b.rect.top > scroll + height) continue
            b.draw(c)
            // Glossy top sheen
            sheenRect.set(b.rect.left + Ui.dp(3f), b.rect.top + Ui.dp(3f), b.rect.right - Ui.dp(3f), b.rect.top + b.rect.height() * 0.38f)
            Ui.roundRect(c, sheenRect, Ui.dp(11f), 0x22FFFFFF)

            val g = games.getOrNull(idx - 1) ?: continue
            // 3D or MP corner badge
            if (g.category == "3D") {
                badgeRect.set(b.rect.right - Ui.dp(38f), b.rect.top + Ui.dp(8f), b.rect.right - Ui.dp(8f), b.rect.top + Ui.dp(26f))
                Ui.roundRect(c, badgeRect, Ui.dp(7f), 0xDD101325.toInt())
                Ui.textCenter(c, "3D", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(10f), 0xFFFFD166.toInt())
            } else if (g.multiPlayer) {
                badgeRect.set(b.rect.right - Ui.dp(40f), b.rect.top + Ui.dp(8f), b.rect.right - Ui.dp(8f), b.rect.top + Ui.dp(26f))
                Ui.roundRect(c, badgeRect, Ui.dp(7f), 0xAA0F1226.toInt())
                Ui.textCenter(c, "MP", badgeRect.centerX(), badgeRect.centerY(), Ui.dp(10f), 0xFF7AF2CB.toInt())
            }
        }
        c.restore()

        Ui.fill.color = Ui.BG
        c.drawRect(0f, 0f, width.toFloat(), catBarBottom + Ui.dp(2f), Ui.fill)
        header.draw(c, width)

        if (categories.size > 2) {
            c.save()
            c.translate(-catScroll, 0f)
            catButtons.draw(c)
            c.restore()
        }

        if (games.isEmpty()) Ui.textCenter(c, "No games yet", width / 2f, height / 2f, Ui.dp(16f), Ui.MUTED)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (header.back.rect.contains(e.x, e.y) || header.back.pressed) {
            val bs = ButtonSet(); bs.items.add(header.back); return bs.onTouch(e, app)
        }
        if (categories.size > 2 && ((e.y in catBarTop..catBarBottom) || draggingCat)) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; lastX = e.x; draggingCat = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!draggingCat && kotlin.math.abs(e.x - downX) > Ui.dp(10f)) { draggingCat = true; catButtons.cancel() }
                    if (draggingCat) { catScroll = (catScroll - (e.x - lastX)).coerceIn(0f, maxCatScroll); lastX = e.x; invalidate(); return true }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (draggingCat) { draggingCat = false; return true }
                }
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
                if (!dragging && kotlin.math.abs(e.y - downY) > Ui.dp(10f)) { dragging = true; buttons.cancel() }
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

    init { buttons.add(header.back) }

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
