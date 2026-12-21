// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.core

import android.graphics.Canvas
import android.view.MotionEvent

/** Base for every screen and game. Only the top screen of the stack is drawn. */
abstract class Screen(val app: AppView) {
    var width = 0; private set
    var height = 0; private set

    fun doLayout(w: Int, h: Int) { width = w; height = h; layout(w, h) }

    /** Called whenever the screen becomes visible or the window size changes (fold/unfold, rotate). */
    open fun layout(w: Int, h: Int) {}
    abstract fun draw(c: Canvas)
    open fun onTouch(e: MotionEvent): Boolean = false
    /** Return true if the back press was consumed. */
    open fun onBack(): Boolean = false
    /** Called once when removed from the stack. Release sockets, timers, etc. */
    open fun onDestroy() {}

    fun invalidate() = app.invalidate()
    fun post(ms: Long, r: Runnable) = app.postDelayed(r, ms)
}
