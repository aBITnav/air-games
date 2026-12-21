// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.juice

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.cos
import kotlin.math.sin

/**
 * Damped harmonic spring oscillator for bouncy UI, scale pops, and smooth camera targets.
 * Pure Kotlin — safe to instantiate and test on JVM without Android Context.
 */
class SpringValue(
    initial: Float = 0f,
    var stiffness: Float = 260f,
    var damping: Float = 18f
) {
    var value: Float = initial
    var target: Float = initial
    var velocity: Float = 0f

    fun impulse(dv: Float) {
        velocity += dv
    }

    fun snap(v: Float) {
        value = v
        target = v
        velocity = 0f
    }

    fun update(dt: Float): Float {
        val cdt = dt.coerceIn(0f, 0.05f)
        if (cdt <= 0f) return value
        val force = (target - value) * stiffness - velocity * damping
        velocity += force * cdt
        value += velocity * cdt
        return value
    }
}

/**
 * Crisp 30-120ms freeze-frame hit-stop controller for visceral impacts, smashes, and captures.
 * Pure Kotlin — safe to instantiate and test on JVM.
 */
class HitStop {
    private var timer = 0f

    val active: Boolean get() = timer > 0f
    val remaining: Float get() = timer

    fun trigger(durationSec: Float = 0.045f) {
        timer = maxOf(timer, durationSec.coerceIn(0f, 0.12f))
    }

    /** Returns true while frozen (caller pauses world physics while keeping shake/particles/render alive). */
    fun update(dt: Float): Boolean {
        if (timer <= 0f) return false
        timer = (timer - dt.coerceAtLeast(0f)).coerceAtLeast(0f)
        return true
    }

    fun reset() {
        timer = 0f
    }
}

/**
 * Quadratic trauma camera shake, directional kick, and dynamic FOV zoom punch.
 * Pure Kotlin — safe to instantiate and test on JVM.
 */
class CameraRig(
    var baseFov: Float = 62f,
    var maxOffset: Float = 0.85f,
    var maxRotDeg: Float = 4.5f
) {
    var trauma: Float = 0f
    var fov: Float = baseFov
    var targetFov: Float = baseFov

    var offsetX: Float = 0f; private set
    var offsetY: Float = 0f; private set
    var rotDeg: Float = 0f; private set

    private var kickX = 0f
    private var kickY = 0f
    private var time = 0f

    fun addTrauma(amount: Float) {
        trauma = (trauma + amount.coerceAtLeast(0f)).coerceIn(0f, 1f)
    }

    fun kick(kx: Float, ky: Float) {
        kickX += kx
        kickY += ky
    }

    fun zoomPunch(deltaFov: Float = -6f) {
        fov = (fov + deltaFov).coerceIn(30f, 115f)
    }

    fun update(dt: Float) {
        val cdt = dt.coerceIn(0f, 0.05f)
        time += cdt
        trauma = (trauma - cdt * 1.8f).coerceAtLeast(0f)

        val shake = trauma * trauma
        offsetX = shake * maxOffset * (sin(time * 43.7f) * 0.65f + cos(time * 71.3f) * 0.35f) + kickX
        offsetY = shake * maxOffset * (cos(time * 51.1f) * 0.65f + sin(time * 83.9f) * 0.35f) + kickY
        rotDeg = shake * maxRotDeg * sin(time * 37.9f)

        val kickDecay = (1f - cdt * 14f).coerceIn(0f, 1f)
        kickX *= kickDecay
        kickY *= kickDecay

        fov += (targetFov - fov) * (cdt * 7f).coerceAtMost(1f)
    }

    fun reset() {
        trauma = 0f
        kickX = 0f
        kickY = 0f
        offsetX = 0f
        offsetY = 0f
        rotDeg = 0f
        fov = baseFov
        targetFov = baseFov
    }
}

/**
 * Input buffer for forgiving tap/jump queuing right before landing or cooldown end.
 * Pure Kotlin — safe to instantiate and test on JVM.
 */
class InputBuffer(val windowSec: Float = 0.10f) {
    private var timer = 0f

    val isBuffered: Boolean get() = timer > 0f

    fun trigger() {
        timer = windowSec
    }

    fun consume(): Boolean {
        if (timer <= 0f) return false
        timer = 0f
        return true
    }

    fun update(dt: Float) {
        if (timer > 0f) timer = (timer - dt.coerceAtLeast(0f)).coerceAtLeast(0f)
    }

    fun reset() {
        timer = 0f
    }
}

/**
 * Coyote-time grace window after leaving a ledge/platform.
 * Pure Kotlin — safe to instantiate and test on JVM.
 */
class CoyoteTimer(val windowSec: Float = 0.08f) {
    private var timer = 0f

    val canJump: Boolean get() = timer > 0f

    fun refresh() {
        timer = windowSec
    }

    fun trigger() {
        timer = windowSec
    }

    fun consume(): Boolean {
        if (timer <= 0f) return false
        timer = 0f
        return true
    }

    fun update(dt: Float) {
        if (timer > 0f) timer = (timer - dt.coerceAtLeast(0f)).coerceAtLeast(0f)
    }

    fun reset() {
        timer = 0f
    }
}

/**
 * Pre-allocated ring buffer of floating score/combo popups with zero allocations in [draw].
 */
class FloatingTextPool(val capacity: Int = 32) {
    private class Slot {
        var active = false
        var x = 0f
        var y = 0f
        var vy = -90f
        var text = ""
        var color = 0xFFFFD166.toInt()
        var life = 0f
        var maxLife = 0.85f
        var scale = 1f
    }

    private val slots = Array(capacity.coerceAtLeast(1)) { Slot() }
    private var ptr = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    val activeCount: Int
        get() {
            var n = 0
            for (s in slots) if (s.active) n++
            return n
        }

    fun spawn(
        x: Float,
        y: Float,
        text: String,
        color: Int = 0xFFFFD166.toInt(),
        scale: Float = 1f,
        duration: Float = 0.85f
    ) {
        val s = slots[ptr % slots.size]
        ptr++
        s.active = true
        s.x = x
        s.y = y
        s.vy = -110f * scale.coerceAtLeast(0.6f)
        s.text = text
        s.color = color
        s.life = duration.coerceAtLeast(0.05f)
        s.maxLife = s.life
        s.scale = scale
    }

    fun update(dt: Float) {
        val cdt = dt.coerceIn(0f, 0.05f)
        for (s in slots) {
            if (!s.active) continue
            s.life -= cdt
            if (s.life <= 0f) {
                s.active = false
                continue
            }
            s.y += s.vy * cdt
            s.vy *= (1f - cdt * 1.8f).coerceAtLeast(0.5f)
        }
    }

    @JvmOverloads
    fun draw(c: Canvas, baseSizePx: Float = 38f) {
        for (s in slots) {
            if (!s.active) continue
            val t = (s.life / s.maxLife).coerceIn(0f, 1f)
            val pop = if (t > 0.82f) 1f + (1f - t) * 1.4f else 1f
            val alpha = if (t < 0.35f) (t / 0.35f * 255f).toInt().coerceIn(0, 255) else 255
            paint.color = s.color
            paint.alpha = alpha
            paint.textSize = baseSizePx * s.scale * pop
            c.drawText(s.text, s.x, s.y, paint)
        }
    }

    fun clear() {
        for (s in slots) s.active = false
    }
}
