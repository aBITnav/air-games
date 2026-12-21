// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.opengl;

import java.nio.Buffer;
import java.util.concurrent.atomic.AtomicInteger;

public class GLES20 {
    public static final int GL_DEPTH_BUFFER_BIT = 0x00000100;
    public static final int GL_COLOR_BUFFER_BIT = 0x00004000;
    public static final int GL_TRIANGLES = 0x0004;
    public static final int GL_SRC_ALPHA = 0x0302;
    public static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;
    public static final int GL_LEQUAL = 0x0203;
    public static final int GL_BLEND = 0x0BE2;
    public static final int GL_DEPTH_TEST = 0x0B71;
    public static final int GL_TEXTURE_2D = 0x0DE1;
    public static final int GL_UNSIGNED_BYTE = 0x1401;
    public static final int GL_FLOAT = 0x1406;
    public static final int GL_RGBA = 0x1908;
    public static final int GL_LINEAR = 0x2601;
    public static final int GL_LINEAR_MIPMAP_LINEAR = 0x2703;
    public static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    public static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    public static final int GL_TEXTURE_WRAP_S = 0x2802;
    public static final int GL_TEXTURE_WRAP_T = 0x2803;
    public static final int GL_REPEAT = 0x2901;
    public static final int GL_TEXTURE0 = 0x84C0;
    public static final int GL_FRAGMENT_SHADER = 0x8B30;
    public static final int GL_VERTEX_SHADER = 0x8B31;
    public static final int GL_COMPILE_STATUS = 0x8B81;
    public static final int GL_LINK_STATUS = 0x8B82;

    private static final AtomicInteger nextHandle = new AtomicInteger(1);
    private static final AtomicInteger nextLocation = new AtomicInteger(0);
    private static final AtomicInteger drawCalls = new AtomicInteger(0);

    public static void resetGlTelemetry() { drawCalls.set(0); }
    public static int getGlDrawCalls() { return drawCalls.get(); }

    public static void glEnable(int cap) {}
    public static void glDisable(int cap) {}
    public static void glDepthFunc(int func) {}
    public static void glDepthMask(boolean flag) {}
    public static void glBlendFunc(int sfactor, int dfactor) {}
    public static void glClearColor(float red, float green, float blue, float alpha) {}
    public static void glClear(int mask) {}
    public static void glViewport(int x, int y, int width, int height) {}

    public static int glCreateShader(int type) { return nextHandle.getAndIncrement(); }
    public static void glShaderSource(int shader, String string) {}
    public static void glCompileShader(int shader) {}
    public static void glGetShaderiv(int shader, int pname, int[] params, int offset) {
        if (params != null && offset < params.length) params[offset] = 1;
    }
    public static String glGetShaderInfoLog(int shader) { return ""; }
    public static void glDeleteShader(int shader) {}

    public static int glCreateProgram() { return nextHandle.getAndIncrement(); }
    public static void glAttachShader(int program, int shader) {}
    public static void glLinkProgram(int program) {}
    public static void glGetProgramiv(int program, int pname, int[] params, int offset) {
        if (params != null && offset < params.length) params[offset] = 1;
    }
    public static String glGetProgramInfoLog(int program) { return ""; }
    public static void glDeleteProgram(int program) {}
    public static void glUseProgram(int program) {}

    public static int glGetAttribLocation(int program, String name) { return nextLocation.getAndIncrement() % 16; }
    public static int glGetUniformLocation(int program, String name) { return nextLocation.getAndIncrement() % 64; }

    public static void glUniform1f(int location, float x) {}
    public static void glUniform1i(int location, int x) {}
    public static void glUniform3f(int location, float x, float y, float z) {}
    public static void glUniformMatrix4fv(int location, int count, boolean transpose, float[] value, int offset) {}

    public static void glEnableVertexAttribArray(int index) {}
    public static void glDisableVertexAttribArray(int index) {}
    public static void glVertexAttribPointer(int indx, int size, int type, boolean normalized, int stride, Buffer ptr) {}
    public static void glDrawArrays(int mode, int first, int count) { drawCalls.incrementAndGet(); }

    public static void glGenTextures(int n, int[] textures, int offset) {
        if (textures != null) {
            for (int i = 0; i < n && offset + i < textures.length; i++) {
                textures[offset + i] = nextHandle.getAndIncrement();
            }
        }
    }
    public static void glDeleteTextures(int n, int[] textures, int offset) {}
    public static void glActiveTexture(int texture) {}
    public static void glBindTexture(int target, int texture) {}
    public static void glTexParameteri(int target, int pname, int param) {}
    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, Buffer pixels) {}
    public static void glGenerateMipmap(int target) {}
}
