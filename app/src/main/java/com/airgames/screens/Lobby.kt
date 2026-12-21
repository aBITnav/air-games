// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.screens

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Screen
import com.airgames.core.Ui
import com.airgames.games.GameInfo
import com.airgames.games.GameRegistry
import com.airgames.net.ClientSession
import com.airgames.net.Device
import com.airgames.net.Discovery
import com.airgames.net.HostInfo
import com.airgames.net.HostSession
import com.airgames.net.Hotspot
import com.airgames.net.Net

class HostLobbyScreen(app: AppView, private val info: GameInfo) : Screen(app) {
    private val header = Header(app, "Hosting ${info.name}")
    private val session = HostSession(Device.name(app.context), info.name)
    private val buttons = ButtonSet()
    private var hotspotLine = "Not created. Mobile Hotspot or shared Wi-Fi also works."
    private var handedOff = false
    private var error: String? = null
    private val card = RectF()

    private val hotspotBtn = buttons.add(Button("Create Hotspot", Ui.CARD2) { toggleHotspot() })
    private val startBtn = buttons.add(Button("Start Game", Ui.GOOD) { startGame() })

    init {
        buttons.add(header.back)
        session.onPlayersChanged = { invalidate() }
        session.onClosed = { msg -> error = msg; invalidate() }
        session.start()
    }

    private fun toggleHotspot() {
        val hs = session.hotspot
        if (hs != null && hs.active) { hs.stop(); session.hotspot = null; hotspotBtn.label = "Create Hotspot"; hotspotLine = "Stopped"; invalidate(); return }
        app.activity.requestWifiPermission { ok ->
            if (!ok) { hotspotLine = "Permission denied. Use Mobile Hotspot from Quick Settings."; invalidate(); return@requestWifiPermission }
            val h = Hotspot(app.context)
            hotspotLine = "Starting…"; invalidate()
            h.start({ ssid, pass ->
                session.hotspot = h
                hotspotBtn.label = "Stop Hotspot"
                hotspotLine = "Wi-Fi: $ssid   Password: $pass"
                invalidate()
            }, { err -> hotspotLine = err; invalidate() })
        }
    }

    private fun startGame() {
        handedOff = true
        session.onPlayersChanged = null
        session.startGame(info.id)
        app.replaceTop(info.create(app, session))
    }

    override fun layout(w: Int, h: Int) {
        header.layout()
        val pad = Ui.dp(20f); val bw = minOf(w - pad * 2, Ui.dp(520f)); val cx = w / 2f
        card.set(cx - bw / 2, header.bottom, cx + bw / 2, h - Ui.dp(200f))
        hotspotBtn.rect.set(cx - bw / 2, h - Ui.dp(180f), cx + bw / 2, h - Ui.dp(116f))
        startBtn.rect.set(cx - bw / 2, h - Ui.dp(100f), cx + bw / 2, h - Ui.dp(28f))
    }

    override fun draw(c: Canvas) {
        header.draw(c, width)
        Ui.roundRect(c, card, Ui.dp(14f), Ui.CARD)
        val x = card.left + Ui.dp(16f); val mw = card.width() - Ui.dp(32f)
        var y = card.top + Ui.dp(14f)
        Ui.textLeft(c, "Your address: " + Net.localIps().joinToString("  "), x, y + Ui.dp(8f), Ui.dp(14f), Ui.MUTED); y += Ui.dp(26f)
        y += Ui.textWrapped(c, "Hotspot: $hotspotLine", x, y, mw, Ui.dp(14f), Ui.TEXT) + Ui.dp(10f)
        error?.let { y += Ui.textWrapped(c, it, x, y, mw, Ui.dp(14f), Ui.ACCENT2) + Ui.dp(6f) }
        Ui.textLeft(c, "Players (${session.players.size}/${info.maxPlayers})", x, y + Ui.dp(10f), Ui.dp(17f), Ui.TEXT, bold = true); y += Ui.dp(34f)
        for (p in session.players) {
            Ui.fill.color = if (p.id == 0) Ui.ACCENT2 else Ui.ACCENT
            c.drawCircle(x + Ui.dp(8f), y + Ui.dp(4f), Ui.dp(6f), Ui.fill)
            Ui.textLeft(c, p.name + if (p.id == 0) "  (you, host)" else "", x + Ui.dp(24f), y + Ui.dp(4f), Ui.dp(16f)); y += Ui.dp(30f)
        }
        if (session.players.size == 1) Ui.textWrapped(c, "Waiting for friends to tap Join… You can also start now and play against bots.", x, y, mw, Ui.dp(13f))
        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent) = buttons.onTouch(e, app)
    override fun onDestroy() { if (!handedOff) session.close() }
}

class JoinScreen(app: AppView) : Screen(app) {
    private val header = Header(app, "Join a game")
    private val hosts = ArrayList<HostInfo>()
    private val buttons = ButtonSet()
    private val discovery = Discovery(app.context) { onHost(it) }
    private var client: ClientSession? = null
    private var connecting = false
    private var handedOff = false
    private var status = "Searching for nearby games…"
    private var autoScheduled = false
    private val card = RectF()

    init { discovery.start(); rebuild() }

    private fun onHost(h: HostInfo) {
        val i = hosts.indexOfFirst { it.address == h.address }
        if (i >= 0) { if (h.game.isNotEmpty()) hosts[i] = h } else { hosts.add(h); rebuild() }
        if (!autoScheduled) {
            autoScheduled = true
            post(1500, Runnable { if (hosts.size == 1 && client == null && !connecting && !handedOff) connect(hosts[0]) })
        }
        invalidate()
    }

    private fun rebuild() {
        buttons.clear(); buttons.add(header.back)
        if (client == null) for (h in hosts) buttons.add(Button(h.name, Ui.ACCENT, if (h.game.isEmpty()) h.address else "${h.game} · ${h.players} player(s)") { connect(h) })
        layout(width, height)
    }

    private fun connect(h: HostInfo) {
        if (connecting || client != null) return
        connecting = true
        status = "Joining ${h.name}…"
        val c = ClientSession(Device.name(app.context))
        c.onPlayersChanged = { invalidate() }
        c.onStart = { gameId ->
            val info = GameRegistry.find(gameId)
            if (info == null) { status = "Host started '$gameId'. Update Air Games to play it." ; invalidate() }
            else { handedOff = true; c.onPlayersChanged = null; c.onStart = null; app.replaceTop(info.create(app, c)) }
        }
        c.onClosed = { msg -> status = msg; client = null; connecting = false; c.close(); rebuild(); invalidate() }
        c.connect(h.address, h.port) { ok, err ->
            connecting = false
            if (ok) { client = c; status = "Connected to ${h.name}. Waiting for host to start…" }
            else status = "Couldn't join: $err"
            rebuild(); invalidate()
        }
        invalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0) return
        header.layout()
        val pad = Ui.dp(20f); val bw = minOf(w - pad * 2, Ui.dp(520f)); val cx = w / 2f
        card.set(cx - bw / 2, header.bottom, cx + bw / 2, header.bottom + Ui.dp(120f))
        var y = card.bottom + Ui.dp(16f)
        for (b in buttons.items) if (b !== header.back) { b.rect.set(cx - bw / 2, y, cx + bw / 2, y + Ui.dp(76f)); y += Ui.dp(88f) }
    }

    override fun draw(c: Canvas) {
        header.draw(c, width)
        Ui.roundRect(c, card, Ui.dp(14f), Ui.CARD)
        val x = card.left + Ui.dp(16f); val mw = card.width() - Ui.dp(32f)
        var y = card.top + Ui.dp(12f)
        y += Ui.textWrapped(c, status, x, y, mw, Ui.dp(15f), Ui.TEXT)
        val cl = client
        if (cl != null) {
            Ui.textWrapped(c, "Players: " + cl.players.joinToString(", ") { it.name }, x, y + Ui.dp(6f), mw, Ui.dp(14f))
        } else if (hosts.isEmpty()) {
            Ui.textWrapped(c, "Connect to the host's hotspot or the same Wi-Fi, then keep this screen open.", x, y + Ui.dp(6f), mw, Ui.dp(13f))
        }
        buttons.draw(c)
    }

    override fun onTouch(e: MotionEvent) = buttons.onTouch(e, app)
    override fun onDestroy() { discovery.stop(); if (!handedOff) client?.close() }
}
