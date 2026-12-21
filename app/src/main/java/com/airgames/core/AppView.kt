// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.core

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import com.airgames.MainActivity
import com.airgames.engine3d.Game3D

/** The single View of the app. Holds a stack of [Screen]s and dispatches draw/touch to the top one. */
@SuppressLint("ViewConstructor")
class AppView(val activity: MainActivity) : View(activity) {
    private val stack = ArrayList<Screen>()
    val top: Screen? get() = stack.lastOrNull()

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

    fun destroyAll() {
        while (stack.isNotEmpty()) stack.removeAt(stack.size - 1).onDestroy()
        activity.syncGlSurface(null)
        activity.syncPlatformViews(null)
    }

    private fun show(s: Screen) {
        activity.syncGlSurface(s)
        activity.syncPlatformViews(s)
        if (width > 0 && height > 0) s.doLayout(width, height)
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
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        top?.onTouch(event)
        return true
    }
}
