// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.engine3d

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Progression
import com.airgames.games.Game
import com.airgames.juice.CameraRig
import com.airgames.juice.HitStop
import com.airgames.juice.SurfaceTextures
import com.airgames.net.Session
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

/**
 * Base class for true hardware-accelerated OpenGL ES 2.0 3D games (Engine3D v3).
 * Includes CameraRig trauma shake & FOV surge, HitStop freeze-frames, per-instance SurfaceTextures,
 * contact shadow mesh, 3D ray picking, 60Hz battery-saver pacing, particle pool & music mood!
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
    protected var shadowMesh: Mesh3D? = null
    protected var elapsedTime = 0f

    // JuiceKit + per-instance procedural SurfaceTextures
    protected val cameraRig = CameraRig(baseFov = 62f, maxOffset = 0.7f, maxRotDeg = 4f)
    protected val hitStop = HitStop()
    protected var surfaceTextures: SurfaceTextures? = null

    protected var targetFov = 62f
    private var curFov = 62f

    open val skyR = 0.06f
    open val skyG = 0.07f
    open val skyB = 0.16f
    open val fogDensity = 0.015f
    open val musicMood: SoundEngine.Mood = SoundEngine.Mood.ACTION

    protected fun shake(amount: Float = 0.45f) {
        cameraRig.addTrauma(amount.coerceIn(0f, 1f))
    }

    protected fun shakeOffsetX(): Float = cameraRig.offsetX
    protected fun shakeOffsetY(): Float = cameraRig.offsetY
    protected fun textureId(kind: Int): Int = surfaceTextures?.textureId(kind) ?: 0

    /** Screen-to-world ray [ox, oy, oz, dx, dy, dz], or null if viewport/matrix is invalid. */
    fun unprojectRay(screenX: Float, screenY: Float): FloatArray? =
        mat.unprojectRay(screenX, screenY, glWidth, glHeight)

    /** Intersects touch ray with horizontal plane `y = planeY`, returning [x, planeY, z] or null. */
    @JvmOverloads
    fun rayIntersectPlaneY(screenX: Float, screenY: Float, planeY: Float = 0f): FloatArray? =
        mat.rayIntersectPlaneY(screenX, screenY, glWidth, glHeight, planeY)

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
        shadowMesh = MeshBuilder().shadowBlob(1f, 18).build()
        surfaceTextures?.release()
        surfaceTextures = SurfaceTextures().apply { createTextures() }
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

        // Optional 60 Hz battery-saver frame pacing on high-refresh (120 Hz Fold) displays
        if (Progression.powerSaver60Hz && lastNs != 0L) {
            val targetNs = 16_666_667L
            val elapsedNs = System.nanoTime() - lastNs
            if (elapsedNs < targetNs) {
                val sleepMs = (targetNs - elapsedNs) / 1_000_000L
                if (sleepMs in 1L..16L) {
                    try { Thread.sleep(sleepMs) } catch (_: InterruptedException) {}
                }
            }
        }

        val now = System.nanoTime()
        val rawDt = ((now - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastNs = now

        cameraRig.targetFov = targetFov
        cameraRig.update(rawDt)

        if (abs(cameraRig.fov - curFov) > 0.05f) {
            curFov = cameraRig.fov
            mat.setPerspective(curFov, glWidth, glHeight, 0.25f, 190f)
        }

        val frozen = hitStop.update(rawDt)
        val simDt = if (frozen) 0f else rawDt
        if (!frozen) elapsedTime += rawDt

        GLES20.glClearColor(skyR, skyG, skyB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        s.use()
        s.setFog(skyR, skyG, skyB, fogDensity)
        s.setTime(elapsedTime)

        // CRITICAL: Always render the scene even during HitStop (dt = 0f) so screen never flashes sky!
        onGlFrame(simDt, s)
        fxCube?.let { particles.updateAndDraw(rawDt, s, mat, it) }
    }

    override fun onDestroy() {
        val v = glView
        val st = surfaceTextures
        surfaceTextures = null
        glView = null
        if (v != null && st != null) {
            v.queueEvent { st.release() }
        }
        v?.onPause()
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        super.onDestroy()
    }
}
