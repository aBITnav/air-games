// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.partyweb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.airgames.airmesh.AirMeshService
import com.airgames.airmesh.HttpServer
import com.airgames.airmesh.WsServer
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.PlatformViewScreen
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.net.ClientSession
import com.airgames.net.Device
import com.airgames.net.HostSession
import com.airgames.net.Session
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.sin

/**
 * Native hybrid container hosting an AirMesh HTML5 party cartridge inside a sandboxed offline [WebView].
 * Auto-starts [AirMeshService] if needed, awaits `:8080`/`:8081` readiness off the UI thread,
 * restricts requests strictly to localhost/LAN, and exposes `@JavascriptInterface AirGamesNative`.
 */
class PartyWebGame(
    app: AppView,
    session: Session,
    private val gameId: String,
    private val gameTitle: String,
    private val accentColor: Int = Ui.ACCENT
) : Game(app, session), PlatformViewScreen {

    companion object {
        val IMPOSTOR_INFO = GameInfo(
            id = "impostor",
            name = "Impostor Air",
            tagline = "Cabin tasks, vents & votes",
            color = 0xFFE63946.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 10,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "impostor", "Impostor Air", 0xFFE63946.toInt()) }

        val SKETCH_INFO = GameInfo(
            id = "sketch",
            name = "Sketch Rush",
            tagline = "Live draw & speed guess",
            color = 0xFF4361EE.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 10,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "sketch", "Sketch Rush", 0xFF4361EE.toInt()) }

        val TELEPHONE_INFO = GameInfo(
            id = "telephone",
            name = "Broken Phone",
            tagline = "Draw, guess & comic reveal",
            color = 0xFF9B5DE5.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 10,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "telephone", "Broken Phone", 0xFF9B5DE5.toInt()) }

        val SPYGRID_INFO = GameInfo(
            id = "spygrid",
            name = "Spy Grid",
            tagline = "5x5 clues & secret keycard",
            color = 0xFF00B4D8.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 10,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "spygrid", "Spy Grid", 0xFF00B4D8.toInt()) }

        val BOMBWORD_INFO = GameInfo(
            id = "bombword",
            name = "Bomb Word",
            tagline = "Syllable hot-potato fuse",
            color = 0xFFFF6B35.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 10,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "bombword", "Bomb Word", 0xFFFF6B35.toInt()) }

        val BLUFF_INFO = GameInfo(
            id = "bluff",
            name = "Bluff Clash",
            tagline = "Witty bluffs & crowd votes",
            color = 0xFFF72585.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 10,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "bluff", "Bluff Clash", 0xFFF72585.toInt()) }

        val MAFIA_INFO = GameInfo(
            id = "mafia",
            name = "Nightfall Mafia",
            tagline = "Secret roles & town votes",
            color = 0xFF3A0CA3.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 12,
            category = "Viral"
        ) { app, s -> PartyWebGame(app, s, "mafia", "Nightfall Mafia", 0xFF3A0CA3.toInt()) }

        private fun isAllowedLocalUri(uri: Uri?): Boolean {
            if (uri == null) return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "about" || scheme == "data" || scheme == "blob") return true
            if (scheme != "http" && scheme != "ws") return false
            val host = uri.host?.lowercase() ?: return false
            if (host == "127.0.0.1" || host == "localhost" || host == "::1") return true
            // Allow private LAN IPv4 addresses only
            val parts = host.split('.')
            if (parts.size == 4) {
                val a = parts[0].toIntOrNull() ?: return false
                val b = parts[1].toIntOrNull() ?: return false
                if (a == 10) return true
                if (a == 192 && b == 168) return true
                if (a == 172 && b in 16..31) return true
                if (a == 169 && b == 254) return true
            }
            return false
        }
    }

    private enum class BootState { LOADING, READY, FAILED }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val buttons = ButtonSet()
    private val retryBtn = buttons.add(Button("RETRY", Ui.GOOD) { bootServerAndLoad() })
    private val exitBtn = buttons.add(Button("BACK", Ui.CARD2) { app.pop() })
    private val cardRect = RectF()
    private val spinnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    @Volatile private var bootState = BootState.LOADING
    @Volatile private var errorMessage = ""
    @Volatile private var pageLoaded = false
    private var spinTime = 0f
    private var roundStartMs = System.currentTimeMillis()
    private var webView: WebView? = null
    private var urlLoaded = false

    inner class AirGamesNativeBridge {
        @JavascriptInterface
        fun exitGame() {
            mainHandler.post {
                if (!destroyed) app.pop()
            }
        }

        @JavascriptInterface
        fun playSfx(name: String?) {
            mainHandler.post {
                if (destroyed) return@post
                when (name?.trim()?.lowercase()) {
                    "click" -> SoundEngine.click()
                    "jump" -> SoundEngine.jump()
                    "flip" -> SoundEngine.flip()
                    "boost" -> SoundEngine.boost()
                    "coin" -> SoundEngine.coin()
                    "perfect" -> SoundEngine.perfect()
                    "merge" -> SoundEngine.merge()
                    "hit" -> SoundEngine.hit()
                    "explode", "boom" -> SoundEngine.explode()
                    "laser" -> SoundEngine.laser()
                    "card" -> SoundEngine.cardSnap()
                    "dice" -> SoundEngine.diceClack()
                    "win" -> SoundEngine.win()
                    "lose" -> SoundEngine.lose()
                    "cheer" -> SoundEngine.cheer()
                    "clink" -> SoundEngine.clink()
                    "kick" -> SoundEngine.kickHit()
                    "snare" -> SoundEngine.snareHit()
                    else -> SoundEngine.tap()
                }
            }
        }

        @JavascriptInterface
        fun haptic(heavy: Boolean) {
            mainHandler.post {
                if (!destroyed) SoundEngine.haptic(webView, heavy)
            }
        }

        @JavascriptInterface
        fun recordResult(score: Int, won: Boolean) {
            mainHandler.post {
                if (destroyed) return@post
                val cleanScore = score.coerceAtLeast(0)
                val now = System.currentTimeMillis()
                val durationSec = ((now - roundStartMs) / 1000L).coerceAtLeast(1L)
                roundStartMs = now
                GameStats.recordResult(
                    gameId = gameId,
                    score = cleanScore,
                    won = won,
                    durationSec = durationSec,
                    difficulty = Progression.difficulty,
                    category = "Viral"
                )
                Progression.awardGame(cleanScore, if (won) 15 else 0)
            }
        }
    }

    init {
        startLoop()
        bootServerAndLoad()
    }

    private fun bootServerAndLoad() {
        bootState = BootState.LOADING
        errorMessage = ""
        urlLoaded = false
        pageLoaded = false
        roundStartMs = System.currentTimeMillis()
        webView?.visibility = View.GONE
        invalidate()

        if (session is ClientSession) {
            bootState = BootState.READY
            loadTargetUrlIfReady()
            return
        }

        val ctx = app.context.applicationContext
        val hostHotspotActive = (session as? HostSession)?.hotspot?.active == true
        val shouldStartHotspot = session.isOnline && session.isHost && !hostHotspotActive
        if (!AirMeshService.isRunning) {
            try {
                AirMeshService.start(ctx, startHotspot = shouldStartHotspot, relayOnly = false)
            } catch (e: Exception) {
                bootState = BootState.FAILED
                errorMessage = e.message ?: "Unable to start AirMesh server"
                invalidate()
                return
            }
        }

        thread(name = "party-boot-$gameId", isDaemon = true) {
            val ready = AirMeshService.awaitReady(4000L)
            mainHandler.post {
                if (destroyed) return@post
                if (ready) {
                    bootState = BootState.READY
                    loadTargetUrlIfReady()
                } else {
                    bootState = BootState.FAILED
                    errorMessage = "AirMesh local server timed out. Tap Retry to boot again."
                    invalidate()
                }
            }
        }
    }

    private fun buildEntryUrl(): String {
        val rawName = session.players.firstOrNull { it.id == session.localId }?.name
            ?: Device.name(app.context)
        val encodedName = try {
            URLEncoder.encode(rawName, "UTF-8")
        } catch (_: Exception) {
            "Player"
        }
        val onlineFlag = if (session.isOnline) "1" else "0"
        if (session is ClientSession) {
            val host = session.serverHostIp.ifBlank { "127.0.0.1" }
            return "http://$host:${HttpServer.DEFAULT_PORT}/games/$gameId/index.html" +
                "?native=1&gameId=$gameId&name=$encodedName&wsPort=${WsServer.DEFAULT_PORT}&diff=${Progression.difficulty}&online=$onlineFlag"
        }
        val snap = AirMeshService.snapshot()
        return "http://127.0.0.1:${snap.httpPort}/games/$gameId/index.html" +
            "?native=1&gameId=$gameId&name=$encodedName&wsPort=${snap.wsPort}&diff=${Progression.difficulty}&online=$onlineFlag"
    }

    private fun loadTargetUrlIfReady() {
        val wv = webView ?: return
        if (bootState != BootState.READY || urlLoaded || destroyed) return
        urlLoaded = true
        wv.loadUrl(buildEntryUrl())
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun createPlatformView(ctx: Context): View {
        val wv = WebView(ctx).apply {
            setBackgroundColor(Ui.BG)
            visibility = if (bootState == BootState.READY && pageLoaded) View.VISIBLE else View.GONE
            isFocusable = true
            isFocusableInTouchMode = true

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_NO_CACHE
            }

            addJavascriptInterface(AirGamesNativeBridge(), "AirGamesNative")

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                private fun allowed(uri: Uri?): Boolean {
                    if (isAllowedLocalUri(uri)) return true
                    val scheme = uri?.scheme?.lowercase()
                    val targetHost = (session as? ClientSession)?.serverHostIp?.lowercase()
                    return (scheme == "http" || scheme == "ws") && !targetHost.isNullOrBlank() && uri.host?.lowercase() == targetHost
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    return !allowed(request?.url)
                }

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    if (!allowed(request?.url)) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (destroyed || url == "about:blank") return
                    pageLoaded = true
                    stopLoop()
                    view?.visibility = View.VISIBLE
                    view?.requestFocus()
                }
            }
        }
        webView = wv
        loadTargetUrlIfReady()
        return wv
    }

    override fun onPlatformResume() {
        webView?.onResume()
    }

    override fun onPlatformPause() {
        webView?.onPause()
    }

    override fun onPlatformDestroy() {
        urlLoaded = false
        pageLoaded = false
        val wv = webView ?: return
        webView = null
        try {
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.clearHistory()
            wv.removeJavascriptInterface("AirGamesNative")
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun update(dt: Float) {
        if (!pageLoaded) {
            spinTime += dt
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = Ui.dp(20f)
        val cw = minOf(w - pad * 2, Ui.dp(420f))
        val ch = Ui.dp(250f)
        val left = (w - cw) * 0.5f
        val top = (h - ch) * 0.5f
        cardRect.set(left, top, left + cw, top + ch)

        val btnH = Ui.dp(46f)
        val btnW = (cw - Ui.dp(44f)) * 0.5f
        val btnY = cardRect.bottom - Ui.dp(64f)
        retryBtn.rect.set(cardRect.left + Ui.dp(16f), btnY, cardRect.left + Ui.dp(16f) + btnW, btnY + btnH)
        exitBtn.rect.set(cardRect.right - Ui.dp(16f) - btnW, btnY, cardRect.right - Ui.dp(16f), btnY + btnH)
        retryBtn.textSize = Ui.dp(14f)
        exitBtn.textSize = Ui.dp(14f)
    }

    override fun draw(c: Canvas) {
        Ui.roundRect(c, cardRect, Ui.dp(18f), Ui.CARD)
        val cx = cardRect.centerX()
        Ui.textCenter(c, gameTitle, cx, cardRect.top + Ui.dp(34f), Ui.dp(20f), Ui.TEXT, bold = true)

        if (bootState == BootState.FAILED) {
            retryBtn.visible = true
            exitBtn.visible = true
            Ui.textCenter(c, "Server Unavailable", cx, cardRect.top + Ui.dp(74f), Ui.dp(14f), Ui.ACCENT2, bold = true)
            Ui.textWrapped(
                c,
                errorMessage.ifEmpty { "Could not connect to AirMesh local server." },
                cardRect.left + Ui.dp(18f),
                cardRect.top + Ui.dp(98f),
                cardRect.width() - Ui.dp(36f),
                Ui.dp(13f),
                Ui.MUTED
            )
            buttons.draw(c)
        } else {
            retryBtn.visible = false
            exitBtn.visible = true
            val r = Ui.dp(20f)
            val cy = cardRect.top + Ui.dp(94f)
            spinnerPaint.strokeWidth = Ui.dp(4f)
            spinnerPaint.color = 0x33FFFFFF
            c.drawCircle(cx, cy, r, spinnerPaint)
            spinnerPaint.color = accentColor
            val startDeg = (spinTime * 280f) % 360f
            c.drawArc(cx - r, cy - r, cx + r, cy + r, startDeg, 110f, false, spinnerPaint)

            val pulseAlpha = (160 + (sin(spinTime * 4f) * 60 + cos(spinTime * 2f) * 20)).toInt().coerceIn(90, 240)
            val msg = if (bootState == BootState.LOADING) "Starting AirMesh Party Engine…" else "Loading $gameTitle…"
            Ui.textCenter(c, msg, cx, cardRect.top + Ui.dp(144f), Ui.dp(13.5f), (pulseAlpha shl 24) or 0xF4F7FF, bold = false)
            exitBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        if (pageLoaded) return false
        return buttons.onTouch(e, app)
    }

    override fun onBack(): Boolean {
        return false
    }
}
