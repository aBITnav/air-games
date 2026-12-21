// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.min

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder supporting Versions 1–10 (ECC Level M, Byte mode `0100`, up to 213 bytes).
 * Matrix encoding is pure Kotlin stdlib (zero Android dependencies) so JVM unit tests run directly.
 */
object QrCode {

    const val MAX_BYTES_V10_M = 213
    const val QUIET_ZONE_MODULES = 4

    class QrMatrix(val version: Int, val size: Int, val modules: BooleanArray, val mask: Int = 0) {
        operator fun get(x: Int, y: Int): Boolean {
            if (x !in 0 until size || y !in 0 until size) return false
            return modules[y * size + x]
        }

        fun toAscii(): String = buildString {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    append(if (get(x, y)) "##" else "  ")
                }
                append('\n')
            }
        }
    }

    private data class VersionSpec(
        val version: Int,
        val maxBytes: Int,
        val totalDataCodewords: Int,
        val ecPerBlock: Int,
        val g1Blocks: Int,
        val g1Data: Int,
        val g2Blocks: Int,
        val g2Data: Int,
        val remainderBits: Int,
        val alignCoords: IntArray
    )

    // ISO/IEC 18004 Versions 1–10, Error Correction Level M, Byte Mode (0100)
    private val VERSIONS = arrayOf(
        VersionSpec(1, 14, 16, 10, 1, 16, 0, 0, 0, intArrayOf()),
        VersionSpec(2, 26, 28, 16, 1, 28, 0, 0, 7, intArrayOf(6, 18)),
        VersionSpec(3, 42, 44, 26, 1, 44, 0, 0, 7, intArrayOf(6, 22)),
        VersionSpec(4, 62, 64, 18, 2, 32, 0, 0, 7, intArrayOf(6, 26)),
        VersionSpec(5, 84, 86, 24, 2, 43, 0, 0, 7, intArrayOf(6, 30)),
        VersionSpec(6, 106, 108, 16, 4, 27, 0, 0, 7, intArrayOf(6, 34)),
        VersionSpec(7, 122, 124, 18, 4, 31, 0, 0, 0, intArrayOf(6, 22, 38)),
        VersionSpec(8, 152, 154, 22, 2, 38, 2, 39, 0, intArrayOf(6, 24, 42)),
        VersionSpec(9, 180, 182, 22, 3, 36, 2, 37, 0, intArrayOf(6, 26, 46)),
        VersionSpec(10, 213, 216, 26, 4, 43, 1, 44, 0, intArrayOf(6, 28, 50))
    )

    // GF(256) with primitive polynomial 0x11D (x^8 + x^4 + x^3 + x^2 + 1)
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            gfExp[i] = v
            gfExp[i + 255] = v
            gfLog[v] = i
            v = v shl 1
            if ((v and 0x100) != 0) v = v xor 0x11D
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return gfExp[gfLog[a] + gfLog[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = gfExp[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsRemainder(data: IntArray, ecCount: Int): IntArray {
        val gen = rsGeneratorPoly(ecCount)
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecCount - 1)
            rem[ecCount - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecCount) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return rem
    }

    /** Escapes `\`, `;`, `,`, `:`, `"` per Wi-Fi QR specification and builds `WIFI:T:WPA;S:...;P:...;;`. */
    fun escapeWifiField(value: String): String = buildString(value.length + 4) {
        for (ch in value) {
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') {
                append('\\')
            }
            append(ch)
        }
    }

    /** Builds a QR Wi-Fi onboarding payload (`WIFI:T:WPA;S:<ssid>;P:<pass>;;` or `T:nopass` if empty password). */
    fun wifiPayload(ssid: String, pass: String): String {
        val escSsid = escapeWifiField(ssid)
        if (pass.isEmpty()) return "WIFI:T:nopass;S:$escSsid;;"
        val escPass = escapeWifiField(pass)
        return "WIFI:T:WPA;S:$escSsid;P:$escPass;;"
    }

    /** Encodes a UTF-8 string into a Version 1–10 ECC-M QR matrix. */
    fun encode(text: String): QrMatrix = encodeBytes(text.toByteArray(Charsets.UTF_8))

    /** Encodes raw bytes (up to 213 bytes) into a Version 1–10 ECC-M QR matrix. */
    fun encodeBytes(bytes: ByteArray): QrMatrix {
        val spec = VERSIONS.firstOrNull { bytes.size <= it.maxBytes }
            ?: throw IllegalArgumentException("Payload too large (${bytes.size} bytes > max $MAX_BYTES_V10_M for QR V10-M)")

        val totalBits = spec.totalDataCodewords * 8
        val bits = BooleanArray(totalBits)
        var bitPos = 0

        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits[bitPos++] = ((value ushr i) and 1) != 0
            }
        }

        // Byte mode indicator = 0100
        pushBits(0b0100, 4)
        // Character count indicator: 8 bits for V1-V9, 16 bits for V10-V26
        val countBits = if (spec.version <= 9) 8 else 16
        pushBits(bytes.size, countBits)

        for (b in bytes) {
            pushBits(b.toInt() and 0xFF, 8)
        }

        // Terminator (up to 4 zero bits)
        val termBits = min(4, totalBits - bitPos)
        bitPos += termBits

        // Byte alignment padding
        val mod8 = bitPos % 8
        if (mod8 != 0) bitPos += (8 - mod8)

        // Pad codewords 0xEC, 0x11
        val dataCodewords = IntArray(spec.totalDataCodewords)
        val byteLen = bitPos / 8
        for (i in 0 until byteLen) {
            var v = 0
            for (b in 0 until 8) {
                if (bits[i * 8 + b]) v = v or (1 shl (7 - b))
            }
            dataCodewords[i] = v
        }
        var padToggle = true
        for (i in byteLen until spec.totalDataCodewords) {
            dataCodewords[i] = if (padToggle) 0xEC else 0x11
            padToggle = !padToggle
        }

        // Split into RS blocks & compute EC codewords
        val totalBlocks = spec.g1Blocks + spec.g2Blocks
        val blockData = Array(totalBlocks) { IntArray(0) }
        val blockEc = Array(totalBlocks) { IntArray(0) }
        var offset = 0
        for (b in 0 until totalBlocks) {
            val len = if (b < spec.g1Blocks) spec.g1Data else spec.g2Data
            val slice = dataCodewords.copyOfRange(offset, offset + len)
            offset += len
            blockData[b] = slice
            blockEc[b] = rsRemainder(slice, spec.ecPerBlock)
        }

        // Interleave data and EC codewords
        val maxBlockData = if (spec.g2Blocks > 0) spec.g2Data else spec.g1Data
        val allCodewords = IntArray(spec.totalDataCodewords + totalBlocks * spec.ecPerBlock)
        var outIdx = 0
        for (i in 0 until maxBlockData) {
            for (b in 0 until totalBlocks) {
                if (i < blockData[b].size) allCodewords[outIdx++] = blockData[b][i]
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (b in 0 until totalBlocks) {
                allCodewords[outIdx++] = blockEc[b][i]
            }
        }

        val streamBits = BooleanArray(allCodewords.size * 8 + spec.remainderBits)
        for (i in allCodewords.indices) {
            val cw = allCodewords[i]
            for (b in 0 until 8) {
                streamBits[i * 8 + b] = ((cw ushr (7 - b)) and 1) != 0
            }
        }

        val size = 17 + 4 * spec.version
        val base = BooleanArray(size * size)
        val isFunc = BooleanArray(size * size)

        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                base[y * size + x] = dark
                isFunc[y * size + x] = true
            }
        }

        fun drawFinder(fx: Int, fy: Int) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val xx = fx + dx
                    val yy = fy + dy
                    if (xx !in 0 until size || yy !in 0 until size) continue
                    val dist = maxOf(abs(dx - 3), abs(dy - 3))
                    val dark = (dx in 0..6 && dy in 0..6) && (dist == 0 || dist == 1 || dist == 3)
                    setFunc(xx, yy, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(size - 7, 0)
        drawFinder(0, size - 7)

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i and 1) == 0
            setFunc(i, 6, dark)
            setFunc(6, i, dark)
        }

        // Alignment patterns
        val coords = spec.alignCoords
        for (cy in coords) {
            for (cx in coords) {
                if ((cx == 6 && cy == 6) ||
                    (cx == 6 && cy == size - 7) ||
                    (cx == size - 7 && cy == 6)
                ) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val d = maxOf(abs(dx), abs(dy))
                        setFunc(cx + dx, cy + dy, d == 0 || d == 2)
                    }
                }
            }
        }

        // Dark module
        setFunc(8, 4 * spec.version + 9, true)

        // Reserve format info modules
        for (i in 0..8) {
            if (i != 6) {
                if (!isFunc[8 * size + i]) setFunc(i, 8, false)
                if (!isFunc[i * size + 8]) setFunc(8, i, false)
            }
        }
        for (i in size - 8 until size) {
            if (!isFunc[8 * size + i]) setFunc(i, 8, false)
        }
        for (i in size - 7 until size) {
            if (!isFunc[i * size + 8]) setFunc(8, i, false)
        }

        // Version info for V7+
        if (spec.version >= 7) {
            var rem = spec.version shl 12
            for (i in 17 downTo 12) {
                if (((rem ushr i) and 1) != 0) rem = rem xor (0x1F25 shl (i - 12))
            }
            val vBits = (spec.version shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((vBits ushr i) and 1) != 0
                val a = i / 3
                val b = size - 11 + (i % 3)
                setFunc(b, a, dark)
                setFunc(a, b, dark)
            }
        }

        // Place data + EC bits in zigzag columns
        var sIdx = 0
        var up = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                val y = if (up) size - 1 - vert else vert
                for (dx in 0..1) {
                    val x = right - dx
                    if (!isFunc[y * size + x]) {
                        base[y * size + x] = if (sIdx < streamBits.size) streamBits[sIdx++] else false
                    }
                }
            }
            up = !up
            right -= 2
        }

        // Try all 8 masks and pick the lowest penalty
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = base

        for (mask in 0 until 8) {
            val cand = base.clone()
            applyMask(cand, isFunc, size, mask)
            applyFormatBits(cand, size, mask)
            val p = computePenalty(cand, size)
            if (p < bestPenalty) {
                bestPenalty = p
                bestMask = mask
                bestModules = cand
            }
        }

        return QrMatrix(spec.version, size, bestModules, bestMask)
    }

    private fun applyMask(m: BooleanArray, isFunc: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunc[idx]) continue
                val flip = when (mask) {
                    0 -> ((y + x) and 1) == 0
                    1 -> (y and 1) == 0
                    2 -> (x % 3) == 0
                    3 -> ((y + x) % 3) == 0
                    4 -> (((y ushr 1) + (x / 3)) and 1) == 0
                    5 -> ((y * x) and 1) + ((y * x) % 3) == 0
                    6 -> ((((y * x) and 1) + ((y * x) % 3)) and 1) == 0
                    7 -> ((((y + x) and 1) + ((y * x) % 3)) and 1) == 0
                    else -> false
                }
                if (flip) m[idx] = !m[idx]
            }
        }
    }

    private fun applyFormatBits(m: BooleanArray, size: Int, mask: Int) {
        // ECC Level M = 0b00
        val data = mask and 0x7
        var rem = data shl 10
        for (i in 14 downTo 10) {
            if (((rem ushr i) and 1) != 0) rem = rem xor (0x537 shl (i - 10))
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        // Copy 1: top-left (bit 14 at (0,8) .. bit 0 at (8,0))
        for (i in 0..5) m[8 * size + i] = ((bits ushr (14 - i)) and 1) != 0
        m[8 * size + 7] = ((bits ushr 8) and 1) != 0
        m[8 * size + 8] = ((bits ushr 7) and 1) != 0
        m[7 * size + 8] = ((bits ushr 6) and 1) != 0
        for (i in 0..5) m[i * size + 8] = ((bits ushr i) and 1) != 0

        // Copy 2: bottom-left (bits 14..8) & top-right (bits 7..0)
        for (i in 0..6) m[(size - 1 - i) * size + 8] = ((bits ushr (14 - i)) and 1) != 0
        for (i in 0..7) m[8 * size + (size - 8 + i)] = ((bits ushr (7 - i)) and 1) != 0
    }

    private fun computePenalty(m: BooleanArray, size: Int): Int {
        var penalty = 0

        // N1: 5+ adjacent same-color modules in rows and columns
        for (y in 0 until size) {
            var runColor = m[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = m[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = m[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = m[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // N2: 2x2 same-color blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = m[y * size + x]
                if (m[y * size + x + 1] == c &&
                    m[(y + 1) * size + x] == c &&
                    m[(y + 1) * size + x + 1] == c
                ) {
                    penalty += 3
                }
            }
        }

        // N3: 1:1:3:1:1 finder-like patterns with 4 light modules on either side
        for (y in 0 until size) {
            for (x in 0..size - 11) {
                if (matchesPatternRow(m, size, x, y, true) || matchesPatternRow(m, size, x, y, false)) {
                    penalty += 40
                }
            }
        }
        for (x in 0 until size) {
            for (y in 0..size - 11) {
                if (matchesPatternCol(m, size, x, y, true) || matchesPatternCol(m, size, x, y, false)) {
                    penalty += 40
                }
            }
        }

        // N4: dark module balance around 50%
        var dark = 0
        for (b in m) if (b) dark++
        val pct = (dark * 100) / m.size
        penalty += (abs(pct - 50) / 5) * 10

        return penalty
    }

    private fun matchesPatternRow(m: BooleanArray, size: Int, x: Int, y: Int, lightLeft: Boolean): Boolean {
        val base = y * size + x
        return if (lightLeft) {
            !m[base] && !m[base + 1] && !m[base + 2] && !m[base + 3] &&
                m[base + 4] && !m[base + 5] && m[base + 6] && m[base + 7] && m[base + 8] && !m[base + 9] && m[base + 10]
        } else {
            m[base] && !m[base + 1] && m[base + 2] && m[base + 3] && m[base + 4] && !m[base + 5] && m[base + 6] &&
                !m[base + 7] && !m[base + 8] && !m[base + 9] && !m[base + 10]
        }
    }

    private fun matchesPatternCol(m: BooleanArray, size: Int, x: Int, y: Int, lightTop: Boolean): Boolean {
        return if (lightTop) {
            !m[y * size + x] && !m[(y + 1) * size + x] && !m[(y + 2) * size + x] && !m[(y + 3) * size + x] &&
                m[(y + 4) * size + x] && !m[(y + 5) * size + x] && m[(y + 6) * size + x] &&
                m[(y + 7) * size + x] && m[(y + 8) * size + x] && !m[(y + 9) * size + x] && m[(y + 10) * size + x]
        } else {
            m[y * size + x] && !m[(y + 1) * size + x] && m[(y + 2) * size + x] && m[(y + 3) * size + x] &&
                m[(y + 4) * size + x] && !m[(y + 5) * size + x] && m[(y + 6) * size + x] &&
                !m[(y + 7) * size + x] && !m[(y + 8) * size + x] && !m[(y + 9) * size + x] && !m[(y + 10) * size + x]
        }
    }

    private object Renderer {
        val paint = Paint().apply {
            style = Paint.Style.FILL
            isAntiAlias = false
        }
    }

    /**
     * Draws [matrix] onto [canvas] inside [rect] with a guaranteed 4-module light quiet zone around all 4 edges.
     */
    fun draw(
        canvas: Canvas,
        matrix: QrMatrix,
        rect: RectF,
        fg: Int = 0xFF0B0F1A.toInt(),
        bg: Int = 0xFFFFFFFF.toInt()
    ) {
        val totalModules = matrix.size + QUIET_ZONE_MODULES * 2
        val side = min(rect.width(), rect.height())
        if (side <= 0f) return
        val mod = side / totalModules
        val originX = rect.left + (rect.width() - side) * 0.5f
        val originY = rect.top + (rect.height() - side) * 0.5f

        val paint = Renderer.paint
        paint.color = bg
        canvas.drawRect(originX, originY, originX + side, originY + side, paint)

        paint.color = fg
        val qOff = QUIET_ZONE_MODULES * mod
        for (y in 0 until matrix.size) {
            val top = originY + qOff + y * mod
            val bottom = originY + qOff + (y + 1) * mod
            var x = 0
            while (x < matrix.size) {
                if (matrix[x, y]) {
                    val startX = x
                    while (x + 1 < matrix.size && matrix[x + 1, y]) x++
                    val left = originX + qOff + startX * mod
                    val right = originX + qOff + (x + 1) * mod
                    canvas.drawRect(left, top, right, bottom, paint)
                }
                x++
            }
        }
    }
}
