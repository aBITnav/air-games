package com.airgames.screens

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Screen
import com.airgames.core.Ui

class HomeScreen(app: AppView) : Screen(app) {
    private val buttons = ButtonSet()
    private val single = buttons.add(Button("Single Player", Ui.ACCENT, "Runners, shooters, puzzles & more") {
        app.push(GameListScreen(app, GameListScreen.Mode.SINGLE))
    })
    private val multi = buttons.add(Button("Multiplayer", Ui.ACCENT2, "Same hotspot / Wi-Fi · no internet") {
        app.push(MultiplayerScreen(app))
    })

    override fun layout(w: Int, h: Int) {
        val pad = Ui.dp(24f)
        val bw = minOf(w - pad * 2, Ui.dp(460f))
        val bh = Ui.dp(96f)
        val cx = w / 2f
        val top = h * 0.45f
        single.rect.set(cx - bw / 2, top, cx + bw / 2, top + bh)
        multi.rect.set(cx - bw / 2, top + bh + Ui.dp(20f), cx + bw / 2, top + bh * 2 + Ui.dp(20f))
    }

    override fun draw(c: Canvas) {
        val cx = width / 2f
        drawPlane(c, cx, height * 0.2f, Ui.dp(40f))
        Ui.textCenter(c, "AIR GAMES", cx, height * 0.31f, Ui.dp(40f))
        Ui.textCenter(c, "Offline games for planes, trains & anywhere", cx, height * 0.31f + Ui.dp(36f), Ui.dp(15f), Ui.MUTED, bold = false)
        buttons.draw(c)
        Ui.textCenter(c, "v0.2 · 32 offline games · no internet required", cx, height - Ui.dp(24f), Ui.dp(12f), Ui.MUTED, bold = false)
    }

    private val path = android.graphics.Path()
    private fun drawPlane(c: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx - s, cy + s * 0.2f); path.lineTo(cx + s, cy - s * 0.5f); path.lineTo(cx - s * 0.3f, cy + s * 0.6f)
        path.lineTo(cx - s * 0.35f, cy + s * 0.15f); path.close()
        Ui.fill.color = Ui.ACCENT; c.drawPath(path, Ui.fill)
        path.reset()
        path.moveTo(cx - s * 0.35f, cy + s * 0.15f); path.lineTo(cx + s, cy - s * 0.5f); path.lineTo(cx - s * 0.15f, cy + s * 0.75f); path.close()
        Ui.fill.color = Ui.ACCENT2; c.drawPath(path, Ui.fill)
    }

    override fun onTouch(e: MotionEvent) = buttons.onTouch(e, app)
}

/** Shared header with a back button. */
class Header(private val app: AppView, val title: String) {
    val back = Button("‹", Ui.CARD) { app.back() }
    fun layout(w: Int) {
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

/** Scrollable grid of games with category filter pills. */
class GameListScreen(app: AppView, private val mode: Mode) : Screen(app) {
    enum class Mode { SINGLE, HOST }

    private val header = Header(app, if (mode == Mode.SINGLE) "Single Player" else "Host: pick a game")
    private val allGames = com.airgames.games.GameRegistry.games.filter { if (mode == Mode.SINGLE) it.singlePlayer else it.multiPlayer }
    private val categories: List<String> = listOf("All") + allGames.map { it.category }.distinct().sorted()
    private var selectedCat = "All"
    private var games = allGames
    private val catButtons = ButtonSet()
    private val buttons = ButtonSet()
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
            catButtons.add(Button(cat, if (cat == selectedCat) Ui.ACCENT else Ui.CARD) {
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
        header.layout(w)
        val pad = Ui.dp(16f)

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
        val cols = maxOf(2, (w / Ui.dp(200f)).toInt())
        val cw = (w - pad * (cols + 1)) / cols
        val ch = Ui.dp(110f)
        val top = catBarBottom + Ui.dp(8f)
        for ((i, b) in buttons.items.drop(1).withIndex()) {
            val col = i % cols; val row = i / cols
            val x = pad + col * (cw + pad); val y = top + row * (ch + pad)
            b.rect.set(x, y, x + cw, y + ch)
            b.textSize = Ui.dp(18f)
        }
        val rows = (games.size + cols - 1) / cols
        maxScroll = maxOf(0f, top + rows * (ch + pad) - h + pad)
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    override fun draw(c: Canvas) {
        c.save()
        c.translate(0f, -scroll)
        for (b in buttons.items) if (b !== header.back) b.draw(c)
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
        header.layout(w)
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
