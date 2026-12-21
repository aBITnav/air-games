package com.airgames.engine3d

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.airgames.core.AppView
import com.airgames.games.Game
import com.airgames.net.Session
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Base class for true hardware-accelerated OpenGL ES 2.0 3D games.
 * The GLSurfaceView renders behind the transparent AppView HUD overlay at 60/120 fps.
 */
abstract class Game3D(app: AppView, session: Session) : Game(app, session), GLSurfaceView.Renderer {
    @Volatile private var lastNs = 0L
    @Volatile var glView: GLSurfaceView? = null
    protected val mat = Mat3D()
    protected var shader: Shader3D? = null
    protected var glWidth = 1
    protected var glHeight = 1

    /** Background clear & atmospheric fog RGB (0..1). */
    open val skyR = 0.06f
    open val skyG = 0.07f
    open val skyB = 0.16f
    open val fogDensity = 0.015f

    /** Override to create procedural 3D meshes on the GL thread. */
    abstract fun onGlInit()

    /** Override to update simulation & draw all 3D meshes each frame. */
    abstract fun onGlFrame(dt: Float, shader: Shader3D)

    fun createGlView(): GLSurfaceView {
        val v = GLSurfaceView(app.context)
        v.setEGLContextClientVersion(2)
        v.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        v.setRenderer(this)
        v.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        glView = v
        return v
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glClearColor(skyR, skyG, skyB, 1f)
        shader = Shader3D()
        lastNs = System.nanoTime()
        onGlInit()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glWidth = width.coerceAtLeast(1)
        glHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, glWidth, glHeight)
        mat.setPerspective(60f, glWidth, glHeight, 0.25f, 180f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = shader ?: return
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastNs = now

        GLES20.glClearColor(skyR, skyG, skyB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        s.use()
        s.setFog(skyR, skyG, skyB, fogDensity)
        onGlFrame(dt, s)
    }

    override fun onDestroy() {
        val v = glView
        glView = null
        v?.onPause()
        super.onDestroy()
    }
}
