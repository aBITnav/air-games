// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.engine3d

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.games.Game
import com.airgames.net.Session
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.random.Random

/**
 * Base class for true hardware-accelerated OpenGL ES 2.0 3D games.
 * Includes built-in screen shake, dynamic FOV surge, particle pool & procedural music mood!
 */
abstract class Game3D(app: AppView, session: Session) : Game(app, session), GLSurfaceView.Renderer {
    @Volatile private var lastNs = 0L
    @Volatile var glView: GLSurfaceView? = null
    protected val mat = Mat3D()
    protected var shader: Shader3D? = null
    protected var glWidth = 1
    protected var glHeight = 1
    protected val particles = Particles3D(96)
    protected var fxCube: Mesh3D? = null
    protected var elapsedTime = 0f

    // Juice: screen shake + dynamic FOV
    @Volatile private var shakeAmt = 0f
    protected var targetFov = 62f
    private var curFov = 62f

    open val skyR = 0.06f
    open val skyG = 0.07f
    open val skyB = 0.16f
    open val fogDensity = 0.015f
    open val musicMood: SoundEngine.Mood = SoundEngine.Mood.ACTION

    protected fun shake(amount: Float = 0.45f) {
        shakeAmt = maxOf(shakeAmt, amount)
    }

    protected fun shakeOffsetX(): Float = if (shakeAmt > 0.01f) (Random.nextFloat() - 0.5f) * shakeAmt else 0f
    protected fun shakeOffsetY(): Float = if (shakeAmt > 0.01f) (Random.nextFloat() - 0.5f) * shakeAmt else 0f

    abstract fun onGlInit()
    abstract fun onGlFrame(dt: Float, shader: Shader3D)

    fun createGlView(): GLSurfaceView {
        val v = GLSurfaceView(app.context)
        v.setEGLContextClientVersion(2)
        v.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        v.setRenderer(this)
        v.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        glView = v
        SoundEngine.setMood(musicMood)
        return v
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glClearColor(skyR, skyG, skyB, 1f)
        shader = Shader3D()
        fxCube = MeshBuilder().box(1f, 1f, 1f).build()
        lastNs = System.nanoTime()
        onGlInit()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glWidth = width.coerceAtLeast(1)
        glHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, glWidth, glHeight)
        mat.setPerspective(curFov, glWidth, glHeight, 0.25f, 190f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = shader ?: return
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastNs = now
        elapsedTime += dt
        if (shakeAmt > 0f) shakeAmt = (shakeAmt - dt * 2.4f).coerceAtLeast(0f)

        // Smooth dynamic FOV surge
        if (kotlin.math.abs(targetFov - curFov) > 0.1f) {
            curFov += (targetFov - curFov) * (dt * 6f).coerceAtMost(1f)
            mat.setPerspective(curFov, glWidth, glHeight, 0.25f, 190f)
        }

        GLES20.glClearColor(skyR, skyG, skyB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        s.use()
        s.setFog(skyR, skyG, skyB, fogDensity)
        s.setTime(elapsedTime)
        onGlFrame(dt, s)
        fxCube?.let { particles.updateAndDraw(dt, s, mat, it) }
    }

    override fun onDestroy() {
        val v = glView
        glView = null
        v?.onPause()
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        super.onDestroy()
    }
}
