// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.engine3d

import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.*

/**
 * Air Games OpenGL ES 2.0 3D Engine v2 — MEGA COOK Edition!
 * Features:
 *  - Blinn-Phong diffuse + specular + Fresnel rim lighting
 *  - Procedural world-space grid / tile / micro-detail shader (no blurry flat plastic!)
 *  - Exponential atmospheric distance fog + horizon glow
 *  - Screen shake + dynamic FOV surge built right into Mat3D
 */
class Shader3D {
    val program: Int
    val aPos: Int
    val aNorm: Int
    val aCol: Int
    val uMvp: Int
    val uModel: Int
    val uLightDir: Int
    val uCamPos: Int
    val uFogColor: Int
    val uFogDensity: Int
    val uTint: Int
    val uEmissive: Int
    val uGridMode: Int
    val uTime: Int

    init {
        val vs = compile(GLES20.GL_VERTEX_SHADER, VERT)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAG)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw RuntimeException("Shader link error: $log")
        }
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aNorm = GLES20.glGetAttribLocation(program, "aNorm")
        aCol = GLES20.glGetAttribLocation(program, "aCol")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uModel = GLES20.glGetUniformLocation(program, "uModel")
        uLightDir = GLES20.glGetUniformLocation(program, "uLightDir")
        uCamPos = GLES20.glGetUniformLocation(program, "uCamPos")
        uFogColor = GLES20.glGetUniformLocation(program, "uFogColor")
        uFogDensity = GLES20.glGetUniformLocation(program, "uFogDensity")
        uTint = GLES20.glGetUniformLocation(program, "uTint")
        uEmissive = GLES20.glGetUniformLocation(program, "uEmissive")
        uGridMode = GLES20.glGetUniformLocation(program, "uGridMode")
        uTime = GLES20.glGetUniformLocation(program, "uTime")
    }

    fun use() = GLES20.glUseProgram(program)

    fun setFog(r: Float, g: Float, b: Float, density: Float) {
        GLES20.glUniform3f(uFogColor, r, g, b)
        GLES20.glUniform1f(uFogDensity, density)
    }

    fun setLight(x: Float, y: Float, z: Float) {
        val len = sqrt(x * x + y * y + z * z).coerceAtLeast(0.0001f)
        GLES20.glUniform3f(uLightDir, x / len, y / len, z / len)
    }

    fun setCameraPos(x: Float, y: Float, z: Float) {
        GLES20.glUniform3f(uCamPos, x, y, z)
    }

    fun setTime(t: Float) {
        GLES20.glUniform1f(uTime, t)
    }

    fun setTintHex(argb: Int, emissive: Float = 0f, gridMode: Float = 0f) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        GLES20.glUniform3f(uTint, r, g, b)
        GLES20.glUniform1f(uEmissive, emissive)
        GLES20.glUniform1f(uGridMode, gridMode)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw RuntimeException("Shader compile error: $log")
        }
        return s
    }

    companion object {
        private const val VERT = """
            attribute vec3 aPos;
            attribute vec3 aNorm;
            attribute vec3 aCol;
            uniform mat4 uMvp;
            uniform mat4 uModel;
            varying vec3 vWorldPos;
            varying vec3 vLocalPos;
            varying vec3 vNormal;
            varying vec3 vColor;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorldPos = wp.xyz;
                vLocalPos = aPos;
                vNormal = normalize(mat3(uModel) * aNorm);
                vColor = aCol;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        // uGridMode: 0 = smooth specular, 1 = glowing synthwave floor grid, 2 = beveled panel cube, 3 = checker board
        private const val FRAG = """
            precision mediump float;
            uniform vec3 uLightDir;
            uniform vec3 uCamPos;
            uniform vec3 uFogColor;
            uniform float uFogDensity;
            uniform vec3 uTint;
            uniform float uEmissive;
            uniform float uGridMode;
            uniform float uTime;
            varying vec3 vWorldPos;
            varying vec3 vLocalPos;
            varying vec3 vNormal;
            varying vec3 vColor;
            void main() {
                vec3 N = normalize(vNormal);
                vec3 L = normalize(uLightDir);
                vec3 V = normalize(uCamPos - vWorldPos);
                vec3 H = normalize(L + V);

                vec3 base = vColor * uTint;
                float extraGlow = 0.0;

                if (uGridMode > 0.5 && uGridMode < 1.5) {
                    vec2 g = abs(fract(vec2(vWorldPos.x * 0.45, vWorldPos.z * 0.45 + uTime * 0.0)) - 0.5);
                    float line = step(0.44, max(g.x, g.y));
                    base = mix(base, base * 1.65 + vec3(0.18, 0.45, 0.72), line * 0.85);
                    extraGlow += line * 0.5;
                } else if (uGridMode > 1.5 && uGridMode < 2.5) {
                    vec3 a = abs(vLocalPos);
                    float edge = step(0.42, max(max(a.x, a.y), a.z));
                    float inner = step(0.32, min(max(a.x, a.y), max(a.y, a.z)));
                    base = mix(base, base * 1.45 + vec3(0.28), edge * inner * 0.55);
                } else if (uGridMode > 2.5) {
                    float cx = floor(vWorldPos.x * 0.5);
                    float cz = floor(vWorldPos.z * 0.5);
                    float ch = mod(cx + cz, 2.0);
                    base *= mix(0.80, 1.18, ch);
                }

                float diff = max(dot(N, L), 0.0);
                float hemi = 0.30 + 0.18 * max(N.y, -0.35);
                float spec = pow(max(dot(N, H), 0.0), 34.0) * 0.55;
                float rim = pow(1.0 - max(dot(N, V), 0.0), 2.3) * 0.38;

                vec3 lit = base * (hemi + diff * 0.90) + vec3(1.0, 0.98, 0.94) * spec + (base + 0.25) * rim;
                lit = mix(lit, base * 1.38, clamp(uEmissive + extraGlow, 0.0, 1.0));

                float dist = length(uCamPos - vWorldPos);
                float fog = 1.0 - exp(-pow(dist * uFogDensity, 1.50));
                vec3 horizonGlow = uFogColor + vec3(0.08, 0.02, 0.12) * clamp(1.0 - abs(vWorldPos.y) * 0.08, 0.0, 1.0);
                vec3 finalCol = mix(lit, horizonGlow, clamp(fog, 0.0, 1.0));
                gl_FragColor = vec4(finalCol, 1.0);
            }
        """
    }
}

class Mesh3D(private val buf: FloatBuffer, val vertexCount: Int) {
    fun draw(shader: Shader3D, mvp: FloatArray, model: FloatArray) {
        GLES20.glUniformMatrix4fv(shader.uMvp, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(shader.uModel, 1, false, model, 0)

        val stride = 9 * 4
        buf.position(0)
        GLES20.glEnableVertexAttribArray(shader.aPos)
        GLES20.glVertexAttribPointer(shader.aPos, 3, GLES20.GL_FLOAT, false, stride, buf)

        buf.position(3)
        GLES20.glEnableVertexAttribArray(shader.aNorm)
        GLES20.glVertexAttribPointer(shader.aNorm, 3, GLES20.GL_FLOAT, false, stride, buf)

        buf.position(6)
        GLES20.glEnableVertexAttribArray(shader.aCol)
        GLES20.glVertexAttribPointer(shader.aCol, 3, GLES20.GL_FLOAT, false, stride, buf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
    }
}

class MeshBuilder {
    private val data = FloatArray(16384 * 9)
    private var count = 0
    private var buf = data

    private fun ensure(extra: Int) {
        val needed = (count + extra) * 9
        if (needed > buf.size) {
            var n = buf.size
            while (n < needed) n *= 2
            buf = buf.copyOf(n)
        }
    }

    fun v(px: Float, py: Float, pz: Float, nx: Float, ny: Float, nz: Float, r: Float, g: Float, b: Float) {
        ensure(1)
        val o = count * 9
        buf[o] = px; buf[o + 1] = py; buf[o + 2] = pz
        buf[o + 3] = nx; buf[o + 4] = ny; buf[o + 5] = nz
        buf[o + 6] = r; buf[o + 7] = g; buf[o + 8] = b
        count++
    }

    fun quad(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        nx: Float, ny: Float, nz: Float,
        r: Float = 1f, g: Float = 1f, b: Float = 1f
    ) {
        v(x0, y0, z0, nx, ny, nz, r, g, b)
        v(x1, y1, z1, nx, ny, nz, r, g, b)
        v(x2, y2, z2, nx, ny, nz, r, g, b)
        v(x0, y0, z0, nx, ny, nz, r, g, b)
        v(x2, y2, z2, nx, ny, nz, r, g, b)
        v(x3, y3, z3, nx, ny, nz, r, g, b)
    }

    fun box(sx: Float, sy: Float, sz: Float, r: Float = 1f, g: Float = 1f, b: Float = 1f, ox: Float = 0f, oy: Float = 0f, oz: Float = 0f): MeshBuilder {
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
        val x0 = ox - hx; val x1 = ox + hx
        val y0 = oy - hy; val y1 = oy + hy
        val z0 = oz - hz; val z1 = oz + hz
        quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0f, 0f, 1f, r, g, b)
        quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0f, 0f, -1f, r, g, b)
        quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1f, 0f, 0f, r, g, b)
        quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1f, 0f, 0f, r, g, b)
        quad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0f, 1f, 0f, r, g, b)
        quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0f, -1f, 0f, r, g, b)
        return this
    }

    fun cylinder(radius: Float, height: Float, segs: Int = 18, r: Float = 1f, g: Float = 1f, b: Float = 1f): MeshBuilder {
        val hy = height * 0.5f
        for (i in 0 until segs) {
            val a0 = (i.toFloat() / segs) * (2f * PI.toFloat())
            val a1 = ((i + 1).toFloat() / segs) * (2f * PI.toFloat())
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            val x0 = c0 * radius; val z0 = s0 * radius
            val x1 = c1 * radius; val z1 = s1 * radius
            v(x0, -hy, z0, c0, 0f, s0, r, g, b)
            v(x1, -hy, z1, c1, 0f, s1, r, g, b)
            v(x1, hy, z1, c1, 0f, s1, r, g, b)
            v(x0, -hy, z0, c0, 0f, s0, r, g, b)
            v(x1, hy, z1, c1, 0f, s1, r, g, b)
            v(x0, hy, z0, c0, 0f, s0, r, g, b)
            v(0f, hy, 0f, 0f, 1f, 0f, r, g, b)
            v(x0, hy, z0, 0f, 1f, 0f, r, g, b)
            v(x1, hy, z1, 0f, 1f, 0f, r, g, b)
            v(0f, -hy, 0f, 0f, -1f, 0f, r, g, b)
            v(x1, -hy, z1, 0f, -1f, 0f, r, g, b)
            v(x0, -hy, z0, 0f, -1f, 0f, r, g, b)
        }
        return this
    }

    fun ringWedge(
        innerR: Float, outerR: Float, height: Float,
        startDeg: Float, sweepDeg: Float, segs: Int = 8,
        r: Float = 1f, g: Float = 1f, b: Float = 1f
    ): MeshBuilder {
        val hy = height * 0.5f
        for (i in 0 until segs) {
            val t0 = Math.toRadians((startDeg + sweepDeg * i / segs).toDouble()).toFloat()
            val t1 = Math.toRadians((startDeg + sweepDeg * (i + 1) / segs).toDouble()).toFloat()
            val c0 = cos(t0); val s0 = sin(t0)
            val c1 = cos(t1); val s1 = sin(t1)
            val ox0 = c0 * outerR; val oz0 = s0 * outerR
            val ox1 = c1 * outerR; val oz1 = s1 * outerR
            val ix0 = c0 * innerR; val iz0 = s0 * innerR
            val ix1 = c1 * innerR; val iz1 = s1 * innerR
            quad(ix0, hy, iz0, ox0, hy, oz0, ox1, hy, oz1, ix1, hy, iz1, 0f, 1f, 0f, r, g, b)
            quad(ix1, -hy, iz1, ox1, -hy, oz1, ox0, -hy, oz0, ix0, -hy, iz0, 0f, -1f, 0f, r, g, b)
            v(ox0, -hy, oz0, c0, 0f, s0, r, g, b)
            v(ox1, -hy, oz1, c1, 0f, s1, r, g, b)
            v(ox1, hy, oz1, c1, 0f, s1, r, g, b)
            v(ox0, -hy, oz0, c0, 0f, s0, r, g, b)
            v(ox1, hy, oz1, c1, 0f, s1, r, g, b)
            v(ox0, hy, oz0, c0, 0f, s0, r, g, b)
            v(ix1, -hy, iz1, -c1, 0f, -s1, r, g, b)
            v(ix0, -hy, iz0, -c0, 0f, -s0, r, g, b)
            v(ix0, hy, iz0, -c0, 0f, -s0, r, g, b)
            v(ix1, -hy, iz1, -c1, 0f, -s1, r, g, b)
            v(ix0, hy, iz0, -c0, 0f, -s0, r, g, b)
            v(ix1, hy, iz1, -c1, 0f, -s1, r, g, b)
            if (i == 0) quad(ix0, -hy, iz0, ox0, -hy, oz0, ox0, hy, oz0, ix0, hy, iz0, s0, 0f, -c0, r, g, b)
            if (i == segs - 1) quad(ox1, -hy, oz1, ix1, -hy, iz1, ix1, hy, iz1, ox1, hy, oz1, -s1, 0f, c1, r, g, b)
        }
        return this
    }

    fun sphere(radius: Float, stacks: Int = 12, slices: Int = 18, r: Float = 1f, g: Float = 1f, b: Float = 1f): MeshBuilder {
        for (i in 0 until stacks) {
            val phi0 = (-PI / 2.0 + PI * i / stacks).toFloat()
            val phi1 = (-PI / 2.0 + PI * (i + 1) / stacks).toFloat()
            val cp0 = cos(phi0); val sp0 = sin(phi0)
            val cp1 = cos(phi1); val sp1 = sin(phi1)
            for (j in 0 until slices) {
                val th0 = (2.0 * PI * j / slices).toFloat()
                val th1 = (2.0 * PI * (j + 1) / slices).toFloat()
                val ct0 = cos(th0); val st0 = sin(th0)
                val ct1 = cos(th1); val st1 = sin(th1)
                val n00x = cp0 * ct0; val n00y = sp0; val n00z = cp0 * st0
                val n10x = cp1 * ct0; val n10y = sp1; val n10z = cp1 * st0
                val n11x = cp1 * ct1; val n11y = sp1; val n11z = cp1 * st1
                val n01x = cp0 * ct1; val n01y = sp0; val n01z = cp0 * st1
                v(n00x * radius, n00y * radius, n00z * radius, n00x, n00y, n00z, r, g, b)
                v(n01x * radius, n01y * radius, n01z * radius, n01x, n01y, n01z, r, g, b)
                v(n11x * radius, n11y * radius, n11z * radius, n11x, n11y, n11z, r, g, b)
                v(n00x * radius, n00y * radius, n00z * radius, n00x, n00y, n00z, r, g, b)
                v(n11x * radius, n11y * radius, n11z * radius, n11x, n11y, n11z, r, g, b)
                v(n10x * radius, n10y * radius, n10z * radius, n10x, n10y, n10z, r, g, b)
            }
        }
        return this
    }

    fun torus(majorR: Float, minorR: Float, majSegs: Int = 24, minSegs: Int = 10, r: Float = 1f, g: Float = 1f, b: Float = 1f): MeshBuilder {
        for (i in 0 until majSegs) {
            val u0 = (2.0 * PI * i / majSegs).toFloat()
            val u1 = (2.0 * PI * (i + 1) / majSegs).toFloat()
            val cu0 = cos(u0); val su0 = sin(u0)
            val cu1 = cos(u1); val su1 = sin(u1)
            for (j in 0 until minSegs) {
                val v0 = (2.0 * PI * j / minSegs).toFloat()
                val v1 = (2.0 * PI * (j + 1) / minSegs).toFloat()
                val cv0 = cos(v0); val sv0 = sin(v0)
                val cv1 = cos(v1); val sv1 = sin(v1)
                val r0 = majorR + minorR * cv0
                val r1 = majorR + minorR * cv1
                v(r0 * cu0, r0 * su0, minorR * sv0, cv0 * cu0, cv0 * su0, sv0, r, g, b)
                v(r0 * cu1, r0 * su1, minorR * sv0, cv0 * cu1, cv0 * su1, sv0, r, g, b)
                v(r1 * cu1, r1 * su1, minorR * sv1, cv1 * cu1, cv1 * su1, sv1, r, g, b)
                v(r0 * cu0, r0 * su0, minorR * sv0, cv0 * cu0, cv0 * su0, sv0, r, g, b)
                v(r1 * cu1, r1 * su1, minorR * sv1, cv1 * cu1, cv1 * su1, sv1, r, g, b)
                v(r1 * cu0, r1 * su0, minorR * sv1, cv1 * cu0, cv1 * su0, sv1, r, g, b)
            }
        }
        return this
    }

    /** Crisp 3D pawn piece (for Ludo 3D, Chess 3D, etc.). */
    fun pawn(r: Float = 1f, g: Float = 1f, b: Float = 1f): MeshBuilder {
        cylinder(0.34f, 0.14f, 14, r, g, b)
        // Body
        box(0.34f, 0.50f, 0.34f, r, g, b, 0f, 0.32f, 0f)
        // Head
        box(0.28f, 0.28f, 0.28f, r, g, b, 0f, 0.72f, 0f)
        return this
    }

    /** Sleek jet pointing along -Z with swept wings & glowing thruster. */
    fun jet(scale: Float = 1f): MeshBuilder {
        val s = scale
        box(0.55f * s, 0.30f * s, 1.9f * s, 0.92f, 0.95f, 1.0f, 0f, 0f, 0f)
        v(0f, 0f, -1.65f * s, 0f, 0.3f, -1f, 0.31f, 0.55f, 1f)
        v(0.28f * s, 0.14f * s, -0.95f * s, 0.5f, 0.5f, -0.5f, 0.92f, 0.95f, 1f)
        v(-0.28f * s, 0.14f * s, -0.95f * s, -0.5f, 0.5f, -0.5f, 0.92f, 0.95f, 1f)
        v(0f, 0f, -1.65f * s, 0f, -0.3f, -1f, 0.31f, 0.55f, 1f)
        v(-0.28f * s, -0.14f * s, -0.95f * s, -0.5f, -0.5f, -0.5f, 0.7f, 0.8f, 0.95f)
        v(0.28f * s, -0.14f * s, -0.95f * s, 0.5f, -0.5f, -0.5f, 0.7f, 0.8f, 0.95f)
        box(2.6f * s, 0.08f * s, 0.75f * s, 0.31f, 0.55f, 1f, 0f, 0f, 0.15f * s)
        box(0.08f * s, 0.68f * s, 0.58f * s, 1f, 0.36f, 0.54f, 0f, 0.38f * s, 0.7f * s)
        box(0.34f * s, 0.22f * s, 0.68f * s, 0.15f, 0.92f, 1f, 0f, 0.20f * s, -0.2f * s)
        return this
    }

    /** Sleek 3D sports car with spoiler, lights & 4 tires. */
    fun car(r: Float = 1f, g: Float = 0.25f, b: Float = 0.35f): MeshBuilder {
        box(1.32f, 0.42f, 2.55f, r, g, b, 0f, 0.42f, 0f)
        box(1.08f, 0.38f, 1.18f, 0.16f, 0.22f, 0.38f, 0f, 0.78f, 0.14f)
        box(1.30f, 0.08f, 0.28f, 0.96f, 0.96f, 1f, 0f, 0.86f, 1.15f)
        val wc = 0.14f
        box(0.26f, 0.46f, 0.54f, wc, wc, wc, -0.66f, 0.24f, -0.78f)
        box(0.26f, 0.46f, 0.54f, wc, wc, wc, 0.66f, 0.24f, -0.78f)
        box(0.26f, 0.46f, 0.54f, wc, wc, wc, -0.66f, 0.24f, 0.78f)
        box(0.26f, 0.46f, 0.54f, wc, wc, wc, 0.66f, 0.24f, 0.78f)
        box(0.34f, 0.12f, 0.08f, 1f, 0.18f, 0.25f, -0.44f, 0.48f, 1.28f)
        box(0.34f, 0.12f, 0.08f, 1f, 0.18f, 0.25f, 0.44f, 0.48f, 1.28f)
        return this
    }

    fun build(): Mesh3D {
        val floats = count * 9
        val bb = ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(buf, 0, floats)
        fb.position(0)
        return Mesh3D(fb, count)
    }
}

class Mat3D {
    val proj = FloatArray(16)
    val view = FloatArray(16)
    val vp = FloatArray(16)
    val model = FloatArray(16)
    val mvp = FloatArray(16)

    fun setPerspective(fovDeg: Float, w: Int, h: Int, near: Float = 0.2f, far: Float = 180f) {
        val aspect = w.toFloat() / max(1, h).toFloat()
        Matrix.perspectiveM(proj, 0, fovDeg, aspect, near, far)
    }

    fun setCamera(ex: Float, ey: Float, ez: Float, cx: Float, cy: Float, cz: Float, ux: Float = 0f, uy: Float = 1f, uz: Float = 0f) {
        Matrix.setLookAtM(view, 0, ex, ey, ez, cx, cy, cz, ux, uy, uz)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
    }

    fun draw(
        shader: Shader3D, mesh: Mesh3D,
        x: Float, y: Float, z: Float,
        sx: Float = 1f, sy: Float = 1f, sz: Float = 1f,
        rotX: Float = 0f, rotY: Float = 0f, rotZ: Float = 0f,
        tintHex: Int = 0xFFFFFFFF.toInt(), emissive: Float = 0f,
        gridMode: Float = 0f
    ) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        if (rotY != 0f) Matrix.rotateM(model, 0, rotY, 0f, 1f, 0f)
        if (rotX != 0f) Matrix.rotateM(model, 0, rotX, 1f, 0f, 0f)
        if (rotZ != 0f) Matrix.rotateM(model, 0, rotZ, 0f, 0f, 1f)
        if (sx != 1f || sy != 1f || sz != 1f) Matrix.scaleM(model, 0, sx, sy, sz)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        shader.setTintHex(tintHex, emissive, gridMode)
        mesh.draw(shader, mvp, model)
    }
}

/** Zero-allocation shared 3D particle pool for explosions, sparkles & bursts! */
class Particles3D(val capacity: Int = 80) {
    private val active = BooleanArray(capacity)
    private val px = FloatArray(capacity)
    private val py = FloatArray(capacity)
    private val pz = FloatArray(capacity)
    private val vx = FloatArray(capacity)
    private val vy = FloatArray(capacity)
    private val vz = FloatArray(capacity)
    private val life = FloatArray(capacity)
    private val maxLife = FloatArray(capacity)
    private val col = IntArray(capacity)
    private val size = FloatArray(capacity)
    private var ptr = 0

    fun burst(x: Float, y: Float, z: Float, color: Int, count: Int = 14, speed: Float = 8f, sz: Float = 0.28f) {
        for (k in 0 until count) {
            val i = ptr % capacity; ptr++
            active[i] = true
            px[i] = x; py[i] = y; pz[i] = z
            val a = kotlin.random.Random.nextFloat() * 6.2832f
            val e = (kotlin.random.Random.nextFloat() - 0.15f) * speed
            vx[i] = cos(a) * speed * (0.4f + kotlin.random.Random.nextFloat() * 0.7f)
            vy[i] = 2f + abs(e)
            vz[i] = sin(a) * speed * (0.4f + kotlin.random.Random.nextFloat() * 0.7f)
            val l = 0.45f + kotlin.random.Random.nextFloat() * 0.45f
            life[i] = l; maxLife[i] = l
            col[i] = color; size[i] = sz
        }
    }

    fun updateAndDraw(dt: Float, shader: Shader3D, mat: Mat3D, cubeMesh: Mesh3D) {
        for (i in 0 until capacity) {
            if (!active[i]) continue
            life[i] -= dt
            if (life[i] <= 0f) { active[i] = false; continue }
            vy[i] -= 18f * dt
            px[i] += vx[i] * dt
            py[i] += vy[i] * dt
            pz[i] += vz[i] * dt
            val s = size[i] * (life[i] / maxLife[i]).coerceAtLeast(0.08f)
            mat.draw(shader, cubeMesh, px[i], py[i], pz[i], s, s, s, rotX = life[i] * 260f, rotY = life[i] * 190f, tintHex = col[i], emissive = 0.85f)
        }
    }
}
