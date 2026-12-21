// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.juice

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin deterministic procedural pixel generator for Air Games 3D surfaces.
 * Returns ARGB (0xAARRGGBB) pixels of [size] x [size], seamlessly tileable and testable on JVM.
 */
fun generateTexturePixels(kind: Int, size: Int = 256): IntArray {
    val w = size.coerceAtLeast(1)
    val out = IntArray(w * w)
    if (kind == SurfaceTextures.TEX_NONE) {
        out.fill(0xFFFFFFFF.toInt())
        return out
    }
    val inv = 1f / w.toFloat()

    for (py in 0 until w) {
        val v = py * inv
        val rowOff = py * w
        for (px in 0 until w) {
            val u = px * inv
            out[rowOff + px] = when (kind) {
                SurfaceTextures.TEX_ASPHALT -> sampleAsphalt(px, py, u, v, w)
                SurfaceTextures.TEX_WOOD -> sampleWood(u, v)
                SurfaceTextures.TEX_MARBLE -> sampleMarble(u, v)
                SurfaceTextures.TEX_METAL -> sampleMetal(px, py, u, v, w)
                SurfaceTextures.TEX_GRASS -> sampleGrass(px, py, u, v, w)
                SurfaceTextures.TEX_NEON_GRID -> sampleNeonGrid(u, v)
                else -> 0xFFFFFFFF.toInt()
            }
        }
    }
    return out
}

private fun hash2(x: Int, y: Int, seed: Int): Float {
    var n = x * 374761393 + y * 668265263 + seed * 1442695041
    n = (n xor (n ushr 13)) * 1274126177
    n = n xor (n ushr 16)
    return (n and 0x7FFFFFFF).toFloat() / 2147483647f
}

private fun tileNoise(u: Float, v: Float, period: Int, seed: Int): Float {
    val fx = u * period
    val fy = v * period
    val x0 = floor(fx).toInt()
    val y0 = floor(fy).toInt()
    val tx = fx - x0
    val ty = fy - y0
    val sx = tx * tx * (3f - 2f * tx)
    val sy = ty * ty * (3f - 2f * ty)

    val ix0 = ((x0 % period) + period) % period
    val iy0 = ((y0 % period) + period) % period
    val ix1 = (ix0 + 1) % period
    val iy1 = (iy0 + 1) % period

    val n00 = hash2(ix0, iy0, seed)
    val n10 = hash2(ix1, iy0, seed)
    val n01 = hash2(ix0, iy1, seed)
    val n11 = hash2(ix1, iy1, seed)

    val nx0 = n00 + (n10 - n00) * sx
    val nx1 = n01 + (n11 - n01) * sx
    return nx0 + (nx1 - nx0) * sy
}

private fun fbmTile(u: Float, v: Float, basePeriod: Int, seed: Int): Float {
    var sum = 0f
    var amp = 0.55f
    var freq = basePeriod
    var norm = 0f
    for (o in 0 until 3) {
        sum += tileNoise(u, v, freq, seed + o * 97) * amp
        norm += amp
        amp *= 0.5f
        freq *= 2
    }
    return sum / norm
}

private fun packArgb(r: Int, g: Int, b: Int): Int {
    val cr = r.coerceIn(0, 255)
    val cg = g.coerceIn(0, 255)
    val cb = b.coerceIn(0, 255)
    return (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
}

private fun sampleAsphalt(px: Int, py: Int, u: Float, v: Float, size: Int): Int {
    val coarse = fbmTile(u, v, 8, 11)
    val grit = hash2(px and (size - 1), py and (size - 1), 37)
    val streak = tileNoise(u * 2f, v * 0.25f, 8, 53)
    var lum = 34f + coarse * 20f + (grit - 0.5f) * 26f + (streak - 0.5f) * 10f
    // Subtle center dashed lane sheen
    val centerDist = abs(u - 0.5f)
    if (centerDist < 0.022f && (v < 0.36f || (v > 0.5f && v < 0.86f))) {
        lum += 48f
    }
    // Slight wear sheen along tire tracks
    if (abs(u - 0.28f) < 0.06f || abs(u - 0.72f) < 0.06f) {
        lum -= 4f
    }
    val i = lum.toInt()
    return packArgb(i, i + 2, i + 6)
}

private fun sampleWood(u: Float, v: Float): Int {
    val warp = fbmTile(u, v, 4, 101) * 0.16f
    val ringArg = (u * 11f + warp * 8f + sin(v * 2f * PI.toFloat()) * 0.22f) * 2f * PI.toFloat()
    val grain = 0.5f + 0.5f * sin(ringArg)
    val fine = tileNoise(u * 2f, v, 16, 131)
    val t = (grain * 0.72f + fine * 0.28f).coerceIn(0f, 1f)

    // Plank seam every 0.5 in V and staggered vertical joint
    var seam = 1f
    val dv = abs(((v * 2f) % 1f) - 0.5f)
    if (dv > 0.482f) seam = 0.58f
    val plankRow = if (v < 0.5f) 0 else 1
    val uSeamPos = if (plankRow == 0) 0.5f else 0.0f
    val du = minOf(abs(u - uSeamPos), 1f - abs(u - uSeamPos))
    if (du < 0.012f) seam = 0.62f

    val r = ((108f + t * 66f) * seam).toInt()
    val g = ((64f + t * 44f) * seam).toInt()
    val b = ((34f + t * 26f) * seam).toInt()
    return packArgb(r, g, b)
}

private fun sampleMarble(u: Float, v: Float): Int {
    val turb = fbmTile(u, v, 4, 211)
    val veinWave = abs(sin((u * 3f + v * 2f + turb * 2.8f) * PI.toFloat()))
    val vein = (1f - veinWave).let { it * it * it }
    val base = 212f + turb * 28f
    val r = (base - vein * 88f).toInt()
    val g = (base - 2f - vein * 86f).toInt()
    val b = (base + 4f - vein * 72f).toInt()
    return packArgb(r, g, b)
}

private fun sampleMetal(px: Int, py: Int, u: Float, v: Float, size: Int): Int {
    val brushed = tileNoise(u * 0.5f, v * 4f, 16, 307) * 0.65f +
        hash2(px / 4, py and (size - 1), 313) * 0.35f
    var lum = 96f + brushed * 48f

    // 2x2 sci-fi hull panel seams
    val pu = (u * 2f) % 1f
    val pv = (v * 2f) % 1f
    val border = pu < 0.03f || pu > 0.97f || pv < 0.03f || pv > 0.97f
    val bevel = (pu in 0.03f..0.055f) || (pv in 0.03f..0.055f)
    if (border) lum *= 0.52f else if (bevel) lum *= 1.18f

    // Corner rivets in each panel
    val rx = minOf(abs(pu - 0.10f), abs(pu - 0.90f))
    val ry = minOf(abs(pv - 0.10f), abs(pv - 0.90f))
    if (sqrt(rx * rx + ry * ry) < 0.025f) lum += 34f

    val l = lum.toInt()
    return packArgb((l * 0.88f).toInt(), (l * 0.95f).toInt(), (l * 1.08f).toInt())
}

private fun sampleGrass(px: Int, py: Int, u: Float, v: Float, size: Int): Int {
    val patch = fbmTile(u, v, 6, 401)
    val blade = hash2((px + py / 2) and (size - 1), (py / 2) and (size - 1), 419)
    val t = (patch * 0.65f + blade * 0.35f).coerceIn(0f, 1f)
    val r = (38f + t * 52f).toInt()
    val g = (118f + t * 84f).toInt()
    val b = (42f + t * 38f).toInt()
    return packArgb(r, g, b)
}

private fun sampleNeonGrid(u: Float, v: Float): Int {
    val edgeU = minOf(u, 1f - u)
    val edgeV = minOf(v, 1f - v)
    val subU = minOf((u * 4f) % 1f, 1f - ((u * 4f) % 1f))
    val subV = minOf((v * 4f) % 1f, 1f - ((v * 4f) % 1f))

    if (edgeU < 0.028f || edgeV < 0.028f) {
        return packArgb(0, 245, 212) // bright cyan outer grid
    }
    if (edgeU < 0.052f || edgeV < 0.052f) {
        return packArgb(18, 128, 156) // soft bloom halo
    }
    if (subU < 0.03f || subV < 0.03f) {
        return packArgb(44, 68, 134) // crisp inner sub-grid
    }
    val pulse = 0.5f + 0.5f * sin((u + v) * 2f * PI.toFloat())
    return packArgb(14 + (pulse * 8f).toInt(), 18 + (pulse * 12f).toInt(), 42 + (pulse * 18f).toInt())
}

/**
 * Instance-scoped OpenGL ES 2D procedural texture bank.
 * NEVER store GL texture IDs in a global singleton — always scope per [com.airgames.engine3d.Game3D]
 * instance, create inside `onSurfaceCreated()`, and release on destroy.
 */
class SurfaceTextures(val size: Int = 256) {
    companion object {
        const val TEX_NONE = 0
        const val TEX_ASPHALT = 1
        const val TEX_WOOD = 2
        const val TEX_MARBLE = 3
        const val TEX_METAL = 4
        const val TEX_GRASS = 5
        const val TEX_NEON_GRID = 6
        const val TEX_COUNT = 7

        fun generateTexturePixels(kind: Int, size: Int = 256): IntArray =
            com.airgames.juice.generateTexturePixels(kind, size)
    }

    private val texIds = IntArray(TEX_COUNT)

    /** Must be called on the GLThread inside `onSurfaceCreated()`. */
    fun createTextures() {
        release()
        val genCount = TEX_COUNT - 1
        val generated = IntArray(genCount)
        GLES20.glGenTextures(genCount, generated, 0)

        val byteBuf = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())

        for (i in 0 until genCount) {
            val kind = i + 1
            val id = generated[i]
            texIds[kind] = id
            if (id == 0) continue

            val pixels = generateTexturePixels(kind, size)
            byteBuf.clear()
            for (p in pixels) {
                byteBuf.put(((p shr 16) and 0xFF).toByte()) // R
                byteBuf.put(((p shr 8) and 0xFF).toByte())  // G
                byteBuf.put((p and 0xFF).toByte())          // B
                byteBuf.put(((p ushr 24) and 0xFF).toByte()) // A
            }
            byteBuf.position(0)

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR_MIPMAP_LINEAR
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                size,
                size,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                byteBuf
            )
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun textureId(kind: Int): Int = if (kind in 1 until TEX_COUNT) texIds[kind] else 0

    fun release() {
        var count = 0
        for (i in 1 until TEX_COUNT) if (texIds[i] != 0) count++
        if (count > 0) {
            val del = IntArray(count)
            var idx = 0
            for (i in 1 until TEX_COUNT) {
                if (texIds[i] != 0) {
                    del[idx++] = texIds[i]
                    texIds[i] = 0
                }
            }
            GLES20.glDeleteTextures(count, del, 0)
        }
    }
}
