// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {

    @Test
    fun wifiPayloadEscapesSpecialCharactersAndHandlesOpenNetworks() {
        assertEquals(
            """WIFI:T:WPA;S:Air\;Games\,Hub\:1;P:pass\"\\with\;specials\:;;""",
            QrCode.wifiPayload("""Air;Games,Hub:1""", """pass"\with;specials:""")
        )
        assertEquals(
            """WIFI:T:nopass;S:Cabin\:Guest;;""",
            QrCode.wifiPayload("Cabin:Guest", "")
        )
    }

    @Test
    fun encodesVersions1Through10WithExpectedSquareDimensions() {
        // ECC Level M byte-mode capacities for Versions 1..10
        val expectedVersions = listOf(
            1 to 14,
            2 to 26,
            3 to 42,
            4 to 62,
            5 to 84,
            6 to 106,
            7 to 122,
            8 to 152,
            9 to 180,
            10 to 213
        )

        // Short URL -> Version 1
        val shortUrl = QrCode.encode("http://192.168.49.1:8080".take(14))
        assertEquals(1, shortUrl.version)
        assertEquals(21, shortUrl.size)

        for ((ver, maxLen) in expectedVersions) {
            val payload = "A".repeat(maxLen)
            val matrix = QrCode.encode(payload)
            assertEquals("Payload length $maxLen should map to version $ver", ver, matrix.version)
            val expectedSize = 17 + 4 * ver
            assertEquals(expectedSize, matrix.size)
            assertEquals(expectedSize * expectedSize, matrix.modules.size)
            assertFinderAndTimingPatterns(matrix)
        }

        // Long 180+ byte Samsung hotspot WPA2 payload -> Version 10
        val longWifi = QrCode.wifiPayload(
            "DIRECT-xy-Galaxy-Z-Fold-AirGames-Cabin-Mesh-Host-SSID-Long-Name-9876543210-Fold5",
            "Passphrase-With-Specials;:\\\",And-Plenty-Of-Entropy-1234567890-ABCDEFGH-IJKLMNOP-QRSTUV-XYZ"
        )
        assertTrue(
            "Long WPA2 payload (${longWifi.toByteArray().size} bytes) should be in 181..213",
            longWifi.toByteArray().size in 181..213
        )
        val v10 = QrCode.encode(longWifi)
        assertEquals(10, v10.version)
        assertEquals(57, v10.size)
        assertFinderAndTimingPatterns(v10)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPayloadOverV10Capacity() {
        QrCode.encode("X".repeat(214))
    }

    @Test
    fun encodingIsDeterministicAcrossCalls() {
        val payload = QrCode.wifiPayload("AirGames_AP", "cabin2026!@#")
        val a = QrCode.encode(payload)
        val b = QrCode.encode(payload)
        assertEquals(a.version, b.version)
        assertEquals(a.size, b.size)
        assertEquals(a.mask, b.mask)
        assertArrayEquals(a.modules, b.modules)
    }

    private fun assertFinderAndTimingPatterns(m: QrCode.QrMatrix) {
        val s = m.size
        // Verify all 3 finder patterns: top-left (0,0), top-right (s-7,0), bottom-left (0,s-7)
        val corners = listOf(0 to 0, (s - 7) to 0, 0 to (s - 7))
        for ((fx, fy) in corners) {
            for (dy in 0..6) {
                for (dx in 0..6) {
                    val dist = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                    val expectedDark = dist == 0 || dist == 1 || dist == 3
                    assertEquals(
                        "Finder module mismatch at ($fx+$dx, $fy+$dy) for V${m.version}",
                        expectedDark,
                        m[fx + dx, fy + dy]
                    )
                }
            }
        }

        // Verify 1-module white separator bordering top-left finder
        for (i in 0..7) {
            assertFalse("Separator right of top-left finder", m[7, i])
            assertFalse("Separator below top-left finder", m[i, 7])
        }

        // Verify alternating timing patterns along row 6 and column 6
        for (i in 8 until s - 8) {
            val expected = (i and 1) == 0
            assertEquals("Horizontal timing at x=$i", expected, m[i, 6])
            assertEquals("Vertical timing at y=$i", expected, m[6, i])
        }

        // Verify fixed dark module at (8, 4 * version + 9)
        assertTrue("Dark module missing at V${m.version}", m[8, 4 * m.version + 9])

        // For V2+, check bottom-right alignment pattern center (size - 7, size - 7)
        if (m.version >= 2) {
            val ac = s - 7
            assertTrue("Alignment center should be dark at V${m.version}", m[ac, ac])
            assertFalse("Alignment inner ring should be light at V${m.version}", m[ac + 1, ac])
            assertTrue("Alignment outer ring should be dark at V${m.version}", m[ac + 2, ac + 2])
        }
    }
}
