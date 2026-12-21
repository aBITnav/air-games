// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.screens

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.airmesh.AirMeshService
import com.airgames.airmesh.QrCode
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.Screen
import com.airgames.core.Ui
import kotlin.math.abs

/**
 * Living AirMesh Host Dashboard:
 * - 1-tap Foreground Service start/stop + LocalOnlyHotspot control (persists across navigation & lock)
 * - Relay-Only mode toggle (Host-in-Pocket)
 * - Dual QR onboarding: QR 1 (Wi-Fi Auto-Join) + QR 2 (Portal URL with IP interface cycler)
 * - Live connected peers, active rooms, and P2P swarm telemetry.
 */
class AirMeshHostScreen(app: AppView) : Screen(app) {
    private val header = Header(app, "AirMesh Host")
    private val fixedButtons = ButtonSet()
    private val scrollButtons = ButtonSet()

    private var snap: AirMeshService.ServiceSnapshot = AirMeshService.snapshot()
    private var statusHint: String = ""
    @Volatile private var active = true

    private val serverBtn = Button("START AIRMESH", Ui.GOOD, "HTTP :8080 · WS :8081 · P2P :8082") {
        toggleServer()
    }
    private val hotspotBtn = Button("START HOTSPOT", Ui.ACCENT, "Zero-Internet Wi-Fi") {
        toggleHotspot()
    }
    private val relayBtn = Button("RELAY: OFF", Ui.CARD2, "Host plays too") {
        val next = !snap.relayOnly
        AirMeshService.setRelayOnly(next)
        snap = AirMeshService.snapshot()
        syncButtonLabels()
        invalidate()
    }
    private val cycleIpBtn = Button("SWITCH IP", Ui.CARD2) {
        AirMeshService.selectNextIp()
        snap = AirMeshService.snapshot()
        syncButtonLabels()
        layout(width, height)
        invalidate()
    }

    private val statusCard = RectF()
    private val qr1Card = RectF()
    private val qr1Rect = RectF()
    private val qr2Card = RectF()
    private val qr2Rect = RectF()
    private val telemetryCard = RectF()
    private val roomsCard = RectF()
    private val pillRect = RectF()

    private var cachedWifiPayload = ""
    private var cachedWifiQr: QrCode.QrMatrix? = null
    private var cachedUrlPayload = ""
    private var cachedUrlQr: QrCode.QrMatrix? = null

    private var scroll = 0f
    private var maxScroll = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false

    private var statusHintTopOffset = 0f

    private val listener: (AirMeshService.ServiceSnapshot) -> Unit = { nextSnap ->
        app.post {
            if (!active) return@post
            val layoutChanged = nextSnap.hotspotActive != snap.hotspotActive ||
                nextSnap.running != snap.running ||
                nextSnap.rooms.size != snap.rooms.size ||
                nextSnap.ips.size != snap.ips.size ||
                nextSnap.hotspotError != snap.hotspotError ||
                nextSnap.relayOnly != snap.relayOnly ||
                nextSnap.currentIp != snap.currentIp
            snap = nextSnap
            syncButtonLabels()
            if (layoutChanged) layout(width, height)
            invalidate()
        }
    }

    init {
        fixedButtons.add(header.back)
        fixedButtons.add(header.music)
        scrollButtons.add(serverBtn)
        scrollButtons.add(hotspotBtn)
        scrollButtons.add(relayBtn)
        scrollButtons.add(cycleIpBtn)
        AirMeshService.registerListener(listener)
        syncButtonLabels()
    }

    private fun toggleServer() {
        if (snap.running) {
            statusHint = "Stopping AirMesh server…"
            AirMeshService.stop(app.context)
            invalidate()
            return
        }
        statusHint = "Starting AirMesh server…"
        invalidate()
        app.activity.requestNotificationPermission { _ ->
            // Foreground service still runs on Android 13+ even if notification is dismissed,
            // and now user had a chance to approve POST_NOTIFICATIONS.
            AirMeshService.start(app.context, startHotspot = false, relayOnly = snap.relayOnly)
            statusHint = ""
            snap = AirMeshService.snapshot()
            syncButtonLabels()
            invalidate()
        }
    }

    private fun toggleHotspot() {
        if (snap.hotspotActive) {
            AirMeshService.stopHotspot()
            snap = AirMeshService.snapshot()
            syncButtonLabels()
            invalidate()
            return
        }
        app.activity.requestWifiPermission { wifiOk ->
            if (!wifiOk) {
                statusHint = "Wi-Fi permission denied. You can also turn on Mobile Hotspot in Quick Settings."
                layout(width, height)
                invalidate()
                return@requestWifiPermission
            }
            statusHint = "Starting Local Wi-Fi Hotspot…"
            layout(width, height)
            invalidate()
            if (!snap.running) {
                app.activity.requestNotificationPermission { _ ->
                    AirMeshService.start(app.context, startHotspot = true, relayOnly = snap.relayOnly)
                }
            } else {
                AirMeshService.startHotspot()
            }
        }
    }

    private fun syncButtonLabels() {
        if (snap.running) {
            serverBtn.label = "STOP AIRMESH"
            serverBtn.color = 0xFFE63946.toInt()
            serverBtn.sub = "Running :${snap.httpPort} · :${snap.wsPort} · :${snap.peerChunkPort}"
        } else {
            serverBtn.label = "START AIRMESH"
            serverBtn.color = Ui.GOOD
            serverBtn.sub = "Launch HTTP + WS + Swarm"
        }

        if (snap.hotspotActive) {
            hotspotBtn.label = "STOP HOTSPOT"
            hotspotBtn.color = 0xFFFF9F1C.toInt()
            hotspotBtn.sub = snap.ssid
        } else {
            hotspotBtn.label = "START HOTSPOT"
            hotspotBtn.color = Ui.ACCENT
            hotspotBtn.sub = "Offline Local Wi-Fi"
        }

        if (snap.relayOnly) {
            relayBtn.label = "RELAY-ONLY: ON"
            relayBtn.color = 0xFF7B2CBF.toInt()
            relayBtn.sub = "Host-in-Pocket Server"
        } else {
            relayBtn.label = "RELAY-ONLY: OFF"
            relayBtn.color = Ui.CARD2
            relayBtn.sub = "Standard Host"
        }

        val ipCount = snap.ips.size.coerceAtLeast(1)
        cycleIpBtn.label = "SWITCH IP (${snap.selectedIpIndex + 1}/$ipCount)"
        cycleIpBtn.visible = true
        cycleIpBtn.enabled = ipCount > 1 || snap.running
        cycleIpBtn.color = if (ipCount > 1) Ui.ACCENT else Ui.CARD2

        refreshQrCache()
    }

    private fun refreshQrCache() {
        val wifiPayload = if (snap.hotspotActive && snap.ssid.isNotEmpty()) {
            QrCode.wifiPayload(snap.ssid, snap.passphrase)
        } else ""
        if (wifiPayload != cachedWifiPayload) {
            cachedWifiPayload = wifiPayload
            cachedWifiQr = if (wifiPayload.isEmpty()) null else try {
                QrCode.encode(wifiPayload)
            } catch (_: Exception) {
                null
            }
        }

        val urlPayload = "http://${snap.currentIp}:${snap.httpPort}"
        if (urlPayload != cachedUrlPayload) {
            cachedUrlPayload = urlPayload
            cachedUrlQr = try {
                QrCode.encode(urlPayload)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun statusHeadline(): String = if (snap.running) {
        "Portal http://${snap.currentIp}:${snap.httpPort}"
    } else {
        "Tap START AIRMESH for zero-internet party play"
    }

    private fun statusErrOrHint(): String = snap.hotspotError ?: statusHint.ifEmpty {
        if (snap.relayOnly) "Relay-Only mode: guests host & play even with host phone locked"
        else "HTTP :${snap.httpPort} · WS :${snap.wsPort} · Swarm :${snap.peerChunkPort}"
    }

    private fun roomRowLabel(r: AirMeshService.RoomSummary): String {
        val title = r.title.ifEmpty { r.gameId }
        return "$title (${r.gameId}) · ${r.playerCount}/${r.maxPlayers} · ${r.status.uppercase()}"
    }

    private fun measureWrappedHeight(s: String, maxW: Float, size: Float): Float {
        val p = Ui.textRegular
        p.textSize = size
        val lineH = size * 1.35f
        var line = StringBuilder()
        var used = 0f
        for (word in s.split(' ')) {
            val trial = if (line.isEmpty()) word else "$line $word"
            if (p.measureText(trial) > maxW && line.isNotEmpty()) {
                used += lineH
                line = StringBuilder(word)
            } else {
                line = StringBuilder(trial)
            }
        }
        if (line.isNotEmpty()) used += lineH
        return used
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        header.layout()
        snap = AirMeshService.snapshot()
        syncButtonLabels()

        val pad = Ui.dp(14f)
        val bw = minOf(w - pad * 2, Ui.dp(680f))
        val left = (w - bw) * 0.5f
        val right = left + bw
        val wide = bw >= Ui.dp(500f)

        var y = header.bottom + Ui.dp(6f)

        // Status + Primary Server CTA (dynamically sized for wrapped text on narrow Fold cover)
        val pillW = Ui.dp(62f)
        val stX = left + Ui.dp(12f) + pillW + Ui.dp(10f)
        val headlineMaxW = (right - Ui.dp(12f) - stX).coerceAtLeast(Ui.dp(80f))
        val headlineH = measureWrappedHeight(statusHeadline(), headlineMaxW, Ui.dp(13f))
        statusHintTopOffset = maxOf(Ui.dp(44f), Ui.dp(12f) + headlineH + Ui.dp(6f))
        val hintMaxW = (bw - Ui.dp(24f)).coerceAtLeast(Ui.dp(100f))
        val hintH = measureWrappedHeight(statusErrOrHint(), hintMaxW, Ui.dp(11f))
        val statusH = maxOf(Ui.dp(66f), statusHintTopOffset + hintH + Ui.dp(10f))
        statusCard.set(left, y, right, y + statusH)
        y += statusH + Ui.dp(10f)

        val btnH = Ui.dp(58f)
        if (wide) {
            val third = (bw - Ui.dp(16f)) / 3f
            serverBtn.rect.set(left, y, left + third, y + btnH)
            hotspotBtn.rect.set(left + third + Ui.dp(8f), y, left + third * 2f + Ui.dp(8f), y + btnH)
            relayBtn.rect.set(left + third * 2f + Ui.dp(16f), y, right, y + btnH)
            y += btnH + Ui.dp(12f)
        } else {
            serverBtn.rect.set(left, y, right, y + btnH)
            y += btnH + Ui.dp(10f)
            val half = (bw - Ui.dp(8f)) * 0.5f
            hotspotBtn.rect.set(left, y, left + half, y + btnH)
            relayBtn.rect.set(left + half + Ui.dp(8f), y, right, y + btnH)
            y += btnH + Ui.dp(12f)
        }
        serverBtn.textSize = Ui.dp(14f)
        hotspotBtn.textSize = Ui.dp(13f)
        relayBtn.textSize = Ui.dp(13f)

        // Dual QR Cards (side-by-side on wide Fold unfolded / landscape, stacked on narrow Fold cover)
        if (wide) {
            val colW = (bw - Ui.dp(12f)) * 0.5f
            val qrSide = minOf(colW - Ui.dp(32f), Ui.dp(196f))
            val cardH = qrSide + Ui.dp(116f)
            qr1Card.set(left, y, left + colW, y + cardH)
            qr2Card.set(left + colW + Ui.dp(12f), y, right, y + cardH)

            qr1Rect.set(
                qr1Card.centerX() - qrSide * 0.5f,
                qr1Card.top + Ui.dp(36f),
                qr1Card.centerX() + qrSide * 0.5f,
                qr1Card.top + Ui.dp(36f) + qrSide
            )
            qr2Rect.set(
                qr2Card.centerX() - qrSide * 0.5f,
                qr2Card.top + Ui.dp(36f),
                qr2Card.centerX() + qrSide * 0.5f,
                qr2Card.top + Ui.dp(36f) + qrSide
            )
            val ipBtnW = minOf(colW - Ui.dp(24f), Ui.dp(180f))
            cycleIpBtn.rect.set(
                qr2Card.centerX() - ipBtnW * 0.5f,
                qr2Card.bottom - Ui.dp(42f),
                qr2Card.centerX() + ipBtnW * 0.5f,
                qr2Card.bottom - Ui.dp(10f)
            )
            cycleIpBtn.textSize = Ui.dp(11.5f)
            y += cardH + Ui.dp(12f)
        } else {
            val qrSide = minOf(bw - Ui.dp(40f), Ui.dp(190f))
            val qr1H = if (snap.hotspotActive) qrSide + Ui.dp(92f) else Ui.dp(112f)
            qr1Card.set(left, y, right, y + qr1H)
            qr1Rect.set(
                qr1Card.centerX() - qrSide * 0.5f,
                qr1Card.top + Ui.dp(34f),
                qr1Card.centerX() + qrSide * 0.5f,
                qr1Card.top + Ui.dp(34f) + qrSide
            )
            y += qr1H + Ui.dp(10f)

            val qr2H = qrSide + Ui.dp(114f)
            qr2Card.set(left, y, right, y + qr2H)
            qr2Rect.set(
                qr2Card.centerX() - qrSide * 0.5f,
                qr2Card.top + Ui.dp(34f),
                qr2Card.centerX() + qrSide * 0.5f,
                qr2Card.top + Ui.dp(34f) + qrSide
            )
            val ipBtnW = minOf(bw - Ui.dp(28f), Ui.dp(210f))
            cycleIpBtn.rect.set(
                qr2Card.centerX() - ipBtnW * 0.5f,
                qr2Card.bottom - Ui.dp(42f),
                qr2Card.centerX() + ipBtnW * 0.5f,
                qr2Card.bottom - Ui.dp(10f)
            )
            cycleIpBtn.textSize = Ui.dp(11.5f)
            y += qr2H + Ui.dp(12f)
        }

        // Live Swarm & Peer Telemetry Card
        val teleH = Ui.dp(108f)
        telemetryCard.set(left, y, right, y + teleH)
        y += teleH + Ui.dp(12f)

        // Active Rooms Card (dynamically measured wrapped height)
        val roomsTextW = (bw - Ui.dp(28f)).coerceAtLeast(Ui.dp(100f))
        val roomsBodyH = if (snap.rooms.isEmpty()) {
            measureWrappedHeight(EMPTY_ROOMS_MSG, roomsTextW, Ui.dp(11.5f))
        } else {
            var sum = 0f
            val rowW = (bw - Ui.dp(44f)).coerceAtLeast(Ui.dp(90f))
            for (r in snap.rooms) {
                sum += measureWrappedHeight(roomRowLabel(r), rowW, Ui.dp(12f)) + Ui.dp(8f)
            }
            sum
        }
        val roomsH = Ui.dp(38f) + roomsBodyH + Ui.dp(14f)
        roomsCard.set(left, y, right, y + roomsH)
        y += roomsH + Ui.dp(18f)

        maxScroll = maxOf(0f, y - h)
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    override fun draw(c: Canvas) {
        c.save()
        c.translate(0f, -scroll)

        // Status Card
        Ui.roundRect(c, statusCard, Ui.dp(14f), Ui.CARD)
        val pillCol = when {
            snap.running && snap.ready -> Ui.GOOD
            snap.running -> 0xFFFF9F1C.toInt()
            else -> 0xFF444C74.toInt()
        }
        val pillLabel = when {
            snap.running && snap.ready -> "LIVE"
            snap.running -> "BOOT"
            else -> "OFFLINE"
        }
        pillRect.set(
            statusCard.left + Ui.dp(12f),
            statusCard.top + Ui.dp(14f),
            statusCard.left + Ui.dp(74f),
            statusCard.top + Ui.dp(38f)
        )
        Ui.roundRect(c, pillRect, Ui.dp(8f), pillCol)
        Ui.textCenter(c, pillLabel, pillRect.centerX(), pillRect.centerY(), Ui.dp(11f), Ui.TEXT, bold = true)

        val stX = pillRect.right + Ui.dp(10f)
        val headlineMaxW = (statusCard.right - Ui.dp(12f) - stX).coerceAtLeast(Ui.dp(80f))
        Ui.textWrapped(c, statusHeadline(), stX, statusCard.top + Ui.dp(11f), headlineMaxW, Ui.dp(13f), Ui.TEXT)

        val hintMaxW = (statusCard.width() - Ui.dp(24f)).coerceAtLeast(Ui.dp(100f))
        Ui.textWrapped(
            c,
            statusErrOrHint(),
            statusCard.left + Ui.dp(12f),
            statusCard.top + statusHintTopOffset,
            hintMaxW,
            Ui.dp(11f),
            if (snap.hotspotError != null) Ui.ACCENT2 else Ui.MUTED
        )

        // Control buttons
        serverBtn.draw(c)
        hotspotBtn.draw(c)
        relayBtn.draw(c)

        // QR 1 Card: Wi-Fi Onboarding
        Ui.roundRect(c, qr1Card, Ui.dp(15f), Ui.CARD)
        Ui.textCenter(c, "1. JOIN WI-FI", qr1Card.centerX(), qr1Card.top + Ui.dp(18f), Ui.dp(13f), 0xFF9BE7FF.toInt(), bold = true)
        val wifiQr = cachedWifiQr
        if (snap.hotspotActive && wifiQr != null) {
            QrCode.draw(c, wifiQr, qr1Rect)
            Ui.textCenter(
                c,
                "SSID: ${snap.ssid}",
                qr1Card.centerX(),
                qr1Rect.bottom + Ui.dp(16f),
                Ui.dp(11.5f),
                Ui.TEXT,
                bold = true
            )
            Ui.textCenter(
                c,
                "Pass: ${snap.passphrase}",
                qr1Card.centerX(),
                qr1Rect.bottom + Ui.dp(34f),
                Ui.dp(11.5f),
                0xFFFFD166.toInt(),
                bold = true
            )
        } else {
            val cy = qr1Card.centerY() + Ui.dp(6f)
            Ui.textCenter(c, "Hotspot Inactive", qr1Card.centerX(), cy - Ui.dp(14f), Ui.dp(14f), Ui.MUTED, bold = true)
            Ui.textCenter(
                c,
                "Tap START HOTSPOT above",
                qr1Card.centerX(),
                cy + Ui.dp(8f),
                Ui.dp(11.5f),
                Ui.MUTED,
                bold = false
            )
            Ui.textCenter(
                c,
                "or share phone Mobile Hotspot",
                qr1Card.centerX(),
                cy + Ui.dp(24f),
                Ui.dp(11.5f),
                Ui.MUTED,
                bold = false
            )
        }

        // QR 2 Card: Portal URL + IP cycler
        Ui.roundRect(c, qr2Card, Ui.dp(15f), Ui.CARD)
        Ui.textCenter(c, "2. SCAN TO PLAY", qr2Card.centerX(), qr2Card.top + Ui.dp(18f), Ui.dp(13f), 0xFF7AF2CB.toInt(), bold = true)
        val urlQr = cachedUrlQr
        if (urlQr != null) {
            QrCode.draw(c, urlQr, qr2Rect)
        }
        Ui.textCenter(
            c,
            "http://${snap.currentIp}:${snap.httpPort}",
            qr2Card.centerX(),
            qr2Rect.bottom + Ui.dp(16f),
            Ui.dp(11.5f),
            if (snap.running) Ui.TEXT else Ui.MUTED,
            bold = true
        )
        cycleIpBtn.draw(c)

        // Swarm & Peers Telemetry Card
        Ui.roundRect(c, telemetryCard, Ui.dp(15f), Ui.CARD)
        val tx = telemetryCard.left + Ui.dp(14f)
        val col2X = telemetryCard.centerX() + Ui.dp(6f)
        val narrowCard = telemetryCard.width() < Ui.dp(360f)
        val statValTs = if (narrowCard) Ui.dp(12.5f) else Ui.dp(14f)
        val statSubTs = if (narrowCard) Ui.dp(10.5f) else Ui.dp(12.5f)
        Ui.textLeft(c, "LIVE SWARM & PEERS", tx, telemetryCard.top + Ui.dp(20f), Ui.dp(12.5f), 0xFFFFD166.toInt(), bold = true)
        Ui.textLeft(c, "Peers: ${snap.connectedPeers}", tx, telemetryCard.top + Ui.dp(46f), statValTs, Ui.TEXT, bold = true)
        Ui.textLeft(c, "Rooms: ${snap.activeRooms}", col2X, telemetryCard.top + Ui.dp(46f), statValTs, Ui.TEXT, bold = true)
        Ui.textLeft(
            c,
            "Swarm Up: ${formatBytes(snap.bytesUploaded)}",
            tx,
            telemetryCard.top + Ui.dp(72f),
            statSubTs,
            0xFF9BE7FF.toInt(),
            bold = false
        )
        Ui.textLeft(
            c,
            "Chunks: ${snap.chunksServed}",
            col2X,
            telemetryCard.top + Ui.dp(72f),
            statSubTs,
            0xFF7AF2CB.toInt(),
            bold = false
        )
        Ui.textLeft(
            c,
            "APK: /download/AirGames.apk",
            tx,
            telemetryCard.bottom - Ui.dp(14f),
            Ui.dp(11f),
            Ui.MUTED,
            bold = false
        )

        // Active Rooms Card
        Ui.roundRect(c, roomsCard, Ui.dp(15f), Ui.CARD)
        Ui.textLeft(
            c,
            "ACTIVE ROOMS (${snap.rooms.size})",
            roomsCard.left + Ui.dp(14f),
            roomsCard.top + Ui.dp(22f),
            Ui.dp(12.5f),
            0xFF9BE7FF.toInt(),
            bold = true
        )
        if (snap.rooms.isEmpty()) {
            Ui.textWrapped(
                c,
                EMPTY_ROOMS_MSG,
                roomsCard.left + Ui.dp(14f),
                roomsCard.top + Ui.dp(36f),
                (roomsCard.width() - Ui.dp(28f)).coerceAtLeast(Ui.dp(100f)),
                Ui.dp(11.5f),
                Ui.MUTED
            )
        } else {
            var ry = roomsCard.top + Ui.dp(36f)
            val rowW = (roomsCard.width() - Ui.dp(44f)).coerceAtLeast(Ui.dp(90f))
            for (r in snap.rooms) {
                Ui.fill.color = if (r.status == "playing") Ui.GOOD else Ui.ACCENT
                c.drawCircle(roomsCard.left + Ui.dp(20f), ry + Ui.dp(9f), Ui.dp(4.5f), Ui.fill)
                val used = Ui.textWrapped(
                    c,
                    roomRowLabel(r),
                    roomsCard.left + Ui.dp(32f),
                    ry,
                    rowW,
                    Ui.dp(12f),
                    Ui.TEXT
                )
                ry += used + Ui.dp(8f)
            }
        }

        c.restore()

        // Fixed header backdrop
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
        AirMeshService.unregisterListener(listener)
    }

    companion object {
        private const val EMPTY_ROOMS_MSG =
            "No rooms yet — browser guests can create 1-tap rooms from the portal."

        fun formatBytes(bytes: Long): String {
            val b = bytes.coerceAtLeast(0L)
            return when {
                b >= 1024L * 1024L -> String.format("%.1f MB", b / (1024f * 1024f))
                b >= 1024L -> String.format("%.1f KB", b / 1024f)
                else -> "$b B"
            }
        }
    }
}
