// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.opengl;

import android.content.Context;
import android.view.View;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class GLSurfaceView extends View {
    public static final int RENDERMODE_WHEN_DIRTY = 0;
    public static final int RENDERMODE_CONTINUOUSLY = 1;

    public interface Renderer {
        void onSurfaceCreated(GL10 gl, EGLConfig config);
        void onSurfaceChanged(GL10 gl, int width, int height);
        void onDrawFrame(GL10 gl);
    }

    private Renderer renderer;
    private int renderMode = RENDERMODE_CONTINUOUSLY;

    public GLSurfaceView(Context context) { super(context); }
    public void setEGLContextClientVersion(int version) {}
    public void setEGLConfigChooser(int r, int g, int b, int a, int depth, int stencil) {}
    public void setRenderer(Renderer renderer) { this.renderer = renderer; }
    public Renderer getRenderer() { return renderer; }
    public void setRenderMode(int renderMode) { this.renderMode = renderMode; }
    public int getRenderMode() { return renderMode; }
    public void queueEvent(Runnable r) {}
    public void onPause() {}
    public void onResume() {}
}
