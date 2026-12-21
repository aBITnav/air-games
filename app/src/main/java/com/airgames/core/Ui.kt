// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.core

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/** Shared colours, paints and drawing helpers. Paints are reused to avoid allocations in draw(). */
object Ui {
    var density = 1f
    fun dp(v: Float) = v * density
    fun dp(v: Int) = v * density

    const val BG = 0xFF0F1226.toInt()
    const val CARD = 0xFF1C2246.toInt()
    const val CARD2 = 0xFF262D5A.toInt()
    const val ACCENT = 0xFF4F8CFF.toInt()
    const val ACCENT2 = 0xFFFF5C8A.toInt()
    const val GOOD = 0xFF2EB872.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val MUTED = 0xFF9AA3C7.toInt()

    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val textRegular = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT }

    fun textCenter(c: Canvas, s: String, cx: Float, cy: Float, size: Float, color: Int = TEXT, bold: Boolean = true) {
        val p = if (bold) text else textRegular
        p.textSize = size; p.color = color; p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, p)
    }

    fun textLeft(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int = TEXT, bold: Boolean = false) {
        val p = if (bold) text else textRegular
        p.textSize = size; p.color = color; p.textAlign = Paint.Align.LEFT
        val fm = p.fontMetrics
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2f, p)
    }

    /** Draws text wrapped to [maxW]; returns the total height used. */
    fun textWrapped(c: Canvas, s: String, x: Float, top: Float, maxW: Float, size: Float, color: Int = MUTED): Float {
        val p = textRegular
        p.textSize = size; p.color = color; p.textAlign = Paint.Align.LEFT
        val lineH = size * 1.35f
        var y = top + size
        var line = StringBuilder()
        var used = 0f
        for (word in s.split(' ')) {
            val trial = if (line.isEmpty()) word else "$line $word"
            if (p.measureText(trial) > maxW && line.isNotEmpty()) {
                c.drawText(line.toString(), x, y, p); y += lineH; used += lineH
                line = StringBuilder(word)
            } else {
                line = StringBuilder(trial)
            }
        }
        if (line.isNotEmpty()) { c.drawText(line.toString(), x, y, p); used += lineH }
        return used
    }

    fun roundRect(c: Canvas, r: RectF, radius: Float, color: Int) {
        fill.color = color
        c.drawRoundRect(r, radius, radius, fill)
    }
}

class Button(
    var label: String,
    var color: Int = Ui.ACCENT,
    var sub: String? = null,
    val onClick: () -> Unit
) {
    val rect = RectF()
    var pressed = false
    var enabled = true
    var visible = true
    var textSize = 0f

    fun draw(c: Canvas) {
        if (!visible) return
        val r = Ui.dp(14f)
        val col = if (!enabled) Ui.CARD else color
        Ui.roundRect(c, rect, r, col)
        if (pressed) Ui.roundRect(c, rect, r, 0x33FFFFFF)
        val ts = if (textSize > 0f) textSize else minOf(Ui.dp(20f), rect.height() * 0.32f)
        val tc = if (enabled) Ui.TEXT else Ui.MUTED
        val s = sub
        if (s == null) {
            Ui.textCenter(c, label, rect.centerX(), rect.centerY(), ts, tc)
        } else {
            Ui.textCenter(c, label, rect.centerX(), rect.centerY() - ts * 0.45f, ts, tc)
            Ui.textCenter(c, s, rect.centerX(), rect.centerY() + ts * 0.75f, ts * 0.62f, 0xCCFFFFFF.toInt(), bold = false)
        }
    }
}

/** Minimal touch handling for a group of buttons. */
class ButtonSet {
    val items = ArrayList<Button>()
    fun add(b: Button): Button { items.add(b); return b }
    fun clear() = items.clear()
    fun draw(c: Canvas) { for (b in items) b.draw(c) }

    fun onTouch(e: MotionEvent, v: View, dy: Float = 0f): Boolean {
        val x = e.x; val y = e.y + dy
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var hit = false
                for (b in items) { b.pressed = b.visible && b.enabled && b.rect.contains(x, y); hit = hit || b.pressed }
                v.invalidate(); return hit
            }
            MotionEvent.ACTION_MOVE -> {
                for (b in items) if (b.pressed && !b.rect.contains(x, y)) { b.pressed = false; v.invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                var target: Button? = null
                for (b in items) { if (b.pressed && b.rect.contains(x, y)) target = b; b.pressed = false }
                v.invalidate()
                if (target != null) {
                    com.airgames.audio.SoundEngine.tap()
                    com.airgames.audio.SoundEngine.haptic(v, heavy = false)
                    target.onClick()
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> { for (b in items) b.pressed = false; v.invalidate() }
        }
        return false
    }

    fun cancel() { for (b in items) b.pressed = false }
}
