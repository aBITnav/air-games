// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.core

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.airgames.MainActivity
import com.airgames.engine3d.Game3D
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.games.GameRegistry
import com.airgames.net.OfflineSession

/** The single View of the app. Holds a stack of [Screen]s and dispatches draw/touch to the top one. */
@SuppressLint("ViewConstructor")
class AppView(val activity: MainActivity) : View(activity) {
    private val stack = ArrayList<Screen>()
    val top: Screen? get() = stack.lastOrNull()

    private val autoPlay = AutoPlayRunner(this)
    private val autoBadgeRect = RectF()
    private var tourActive = false
    private var tourGames: List<GameInfo> = emptyList()
    private var tourIndex = 0
    private val tourTask = object : Runnable {
        override fun run() {
            if (!tourActive || !Progression.autoPlayDemo || top !is Game || tourGames.isEmpty()) {
                stopAutoTour()
                return
            }
            tourIndex = (tourIndex + 1) % tourGames.size
            val next = tourGames[tourIndex]
            GameStats.recordPlayStart(next.id, next.category)
            replaceTop(next.create(this@AppView, OfflineSession()))
            postDelayed(this, TOUR_INTERVAL_MS)
        }
    }

    fun push(s: Screen) { stack.add(s); show(s) }

    fun replaceTop(s: Screen) {
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1).onDestroy()
        push(s)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.size - 1).onDestroy()
        show(stack.last())
        return true
    }

    fun home() {
        while (stack.size > 1) stack.removeAt(stack.size - 1).onDestroy()
        stack.lastOrNull()?.let { show(it) }
    }

    fun back(): Boolean {
        val t = top ?: return false
        if (t.onBack()) return true
        return pop()
    }

    fun pauseAutoPlay() {
        autoPlay.stop()
        removeCallbacks(tourTask)
    }

    fun syncAutoPlay() {
        if (!Progression.autoPlayDemo && tourActive) {
            stopAutoTour()
        } else if (tourActive && Progression.autoPlayDemo && top is Game) {
            removeCallbacks(tourTask)
            postDelayed(tourTask, TOUR_INTERVAL_MS)
        }
        autoPlay.sync()
        invalidate()
    }

    fun startAutoTour() {
        val preferred = listOf(
            "flight3d", "racer3d", "horde3d", "archer3d", "brawl3d",
            "kart3d", "driftedge3d", "hilltorque", "ludo3d", "runner3d",
            "helix3d", "doubleup3d", "g2048", "fruitninja", "blockdrop", "chess8"
        )
        val curated = preferred.mapNotNull { GameRegistry.find(it) }
        val pool = if (curated.isNotEmpty()) curated else GameRegistry.games.filter { it.singlePlayer }
        if (pool.isEmpty()) return

        tourGames = pool
        tourIndex = 0
        Progression.autoPlayDemo = true
        tourActive = true
        removeCallbacks(tourTask)

        val first = tourGames[0]
        GameStats.recordPlayStart(first.id, first.category)
        if (top is Game) {
            replaceTop(first.create(this, OfflineSession()))
        } else {
            push(first.create(this, OfflineSession()))
        }
        postDelayed(tourTask, TOUR_INTERVAL_MS)
    }

    fun stopAutoTour() {
        tourActive = false
        removeCallbacks(tourTask)
    }

    fun destroyAll() {
        stopAutoTour()
        autoPlay.stop()
        while (stack.isNotEmpty()) stack.removeAt(stack.size - 1).onDestroy()
        activity.syncGlSurface(null)
        activity.syncPlatformViews(null)
    }

    private fun show(s: Screen) {
        if (tourActive && s !is Game) {
            stopAutoTour()
        }
        activity.syncGlSurface(s)
        activity.syncPlatformViews(s)
        if (width > 0 && height > 0) s.doLayout(width, height)
        autoPlay.onTopScreenChanged(s)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val t = top
        t?.doLayout(w, h)
        if (t is PlatformViewScreen) {
            activity.onPlatformViewSizeChanged(t, w, h)
            t.onPlatformSizeChanged(w, h)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val t = top ?: run { canvas.drawColor(Ui.BG); return }
        if (t !is Game3D) {
            canvas.drawColor(Ui.BG)
        }
        if (t.width != width || t.height != height) t.doLayout(width, height)
        t.draw(canvas)

        if (t is Game && Progression.autoPlayDemo) {
            val badgeW = Ui.dp(if (tourActive) 136f else 104f)
            val badgeH = Ui.dp(24f)
            val cx = width * 0.5f
            val topY = Ui.dp(10f)
            autoBadgeRect.set(cx - badgeW * 0.5f, topY, cx + badgeW * 0.5f, topY + badgeH)
            Ui.roundRect(canvas, autoBadgeRect, Ui.dp(10f), 0xCC10142A.toInt())
            val label = if (tourActive) "AUTO-PLAY · TOUR" else "AUTO-PLAY"
            Ui.textCenter(
                canvas,
                label,
                autoBadgeRect.centerX(),
                autoBadgeRect.centerY(),
                Ui.dp(10.5f),
                0xFF00F5D4.toInt(),
                bold = true
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        top?.onTouch(event)
        return true
    }

    companion object {
        private const val TOUR_INTERVAL_MS = 8000L
    }
}
