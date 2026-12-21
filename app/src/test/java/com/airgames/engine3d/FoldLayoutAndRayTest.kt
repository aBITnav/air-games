// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.engine3d

import com.airgames.juice.SurfaceTextures
import com.airgames.juice.generateTexturePixels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

class FoldLayoutAndRayTest {

    @Test
    fun rayUnprojectionRecoversWorldPlaneYAcrossGalaxyFoldAspectRatios() {
        val viewports = listOf(
            904 to 2316,  // Fold cover portrait (~21:9)
            1812 to 2176, // Fold unfolded portrait (~5:6)
            2176 to 1812, // Fold unfolded landscape (~6:5)
            2316 to 904   // Fold cover landscape
        )
        val testPoints = listOf(
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(-3.5f, 0f, -4.2f),
            floatArrayOf(4.1f, 0f, 3.8f),
            floatArrayOf(2.0f, 0f, -5.0f)
        )

        for ((w, h) in viewports) {
            val proj = perspectiveM(62f, w.toFloat() / h.toFloat(), 0.25f, 190f)
            val view = lookAtM(0f, 14f, 12f, 0f, 0f, 0f, 0f, 1f, 0f)
            val vp = mulMM(proj, view)
            val invVp = invertM(vp)!!

            for (wp in testPoints) {
                val clip = mulMV(vp, floatArrayOf(wp[0], wp[1], wp[2], 1f))
                val sx = (clip[0] / clip[3] + 1f) * 0.5f * w
                val sy = (1f - clip[1] / clip[3]) * 0.5f * h

                val ndcX = (2f * sx / w.toFloat()) - 1f
                val ndcY = 1f - (2f * sy / h.toFloat())
                val nearW = mulMV(invVp, floatArrayOf(ndcX, ndcY, -1f, 1f))
                val farW = mulMV(invVp, floatArrayOf(ndcX, ndcY, 1f, 1f))
                val ox = nearW[0] / nearW[3]; val oy = nearW[1] / nearW[3]; val oz = nearW[2] / nearW[3]
                val fx = farW[0] / farW[3]; val fy = farW[1] / farW[3]; val fz = farW[2] / farW[3]
                val rx = fx - ox; val ry = fy - oy; val rz = fz - oz
                val len = sqrt(rx * rx + ry * ry + rz * rz)
                val t = (0f - oy) / (ry / len)
                assertTrue("Ray intersection t >= 0 for ${w}x${h}", t >= 0f)
                val hx = ox + (rx / len) * t
                val hz = oz + (rz / len) * t
                assertTrue("X error at ${w}x${h}: |${hx - wp[0]}|", abs(hx - wp[0]) < 1e-3f)
                assertTrue("Z error at ${w}x${h}: |${hz - wp[2]}|", abs(hz - wp[2]) < 1e-3f)
            }
        }
    }

    @Test
    fun surfaceTexturesGenerateDeterministicNonTrivialPixelsForAllKinds() {
        for (kind in 0 until SurfaceTextures.TEX_COUNT) {
            val a = generateTexturePixels(kind, 64)
            val b = generateTexturePixels(kind, 64)
            assertEquals(64 * 64, a.size)
            assertTrue("Texture kind $kind must be deterministic", a.contentEquals(b))
            if (kind != SurfaceTextures.TEX_NONE) {
                assertTrue("Texture kind $kind must have variation", a.toSet().size > 4)
            }
        }
    }

    private fun perspectiveM(fovDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(Math.toRadians(fovDeg * 0.5).toFloat())
        val m = FloatArray(16)
        m[0] = f / aspect
        m[5] = f
        m[10] = (far + near) / (near - far)
        m[11] = -1f
        m[14] = (2f * far * near) / (near - far)
        return m
    }

    private fun lookAtM(
        ex: Float, ey: Float, ez: Float,
        cx: Float, cy: Float, cz: Float,
        ux: Float, uy: Float, uz: Float
    ): FloatArray {
        var fx = cx - ex; var fy = cy - ey; var fz = cz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz); fx /= fl; fy /= fl; fz /= fl
        var sx = fy * uz - fz * uy; var sy = fz * ux - fx * uz; var sz = fx * uy - fy * ux
        val sl = sqrt(sx * sx + sy * sy + sz * sz); sx /= sl; sy /= sl; sz /= sl
        val upx = sy * fz - sz * fy; val upy = sz * fx - sx * fz; val upz = sx * fy - sy * fx
        val m = FloatArray(16)
        m[0] = sx; m[4] = sy; m[8] = sz
        m[1] = upx; m[5] = upy; m[9] = upz
        m[2] = -fx; m[6] = -fy; m[10] = -fz
        m[15] = 1f
        val trans = FloatArray(16)
        trans[0] = 1f; trans[5] = 1f; trans[10] = 1f; trans[15] = 1f
        trans[12] = -ex; trans[13] = -ey; trans[14] = -ez
        return mulMM(m, trans)
    }

    private fun mulMM(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (c in 0..3) for (r in 0..3) {
            out[c * 4 + r] =
                a[0 * 4 + r] * b[c * 4 + 0] +
                a[1 * 4 + r] * b[c * 4 + 1] +
                a[2 * 4 + r] * b[c * 4 + 2] +
                a[3 * 4 + r] * b[c * 4 + 3]
        }
        return out
    }

    private fun mulMV(m: FloatArray, v: FloatArray): FloatArray {
        val out = FloatArray(4)
        for (r in 0..3) {
            out[r] = m[0 * 4 + r] * v[0] + m[1 * 4 + r] * v[1] + m[2 * 4 + r] * v[2] + m[3 * 4 + r] * v[3]
        }
        return out
    }

    private fun invertM(m: FloatArray): FloatArray? {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        val det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-12f) return null
        val invDet = 1f / det
        for (i in 0..15) inv[i] *= invDet
        return inv
    }
}
