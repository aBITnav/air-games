// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames.games

import com.airgames.games.archer3d.VaultArcher3DGame
import com.airgames.games.brawl3d.BrawlPods3DGame
import com.airgames.games.driftedge3d.DriftEdge3DGame
import com.airgames.games.flight3d.AirCanyon3DGame
import com.airgames.games.hilltorque.HillTorqueGame
import com.airgames.games.horde3d.HordeZero3DGame
import com.airgames.games.kart3d.ApexKart3DGame
import com.airgames.games.racer3d.TurboDrift3DGame
import com.airgames.juice.CameraRig
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class M3BoundaryStressTest {

    @Test
    fun hordeZeroAllWeaponsEvolvedAndExtremeSeedDraftIsDistinctAndValid() {
        // 5 weapons evolved (6), 2 passives maxed (5), only 1 passive remaining (UP_OVERDRIVE = 0)
        val onePassiveLeft = intArrayOf(6, 6, 6, 6, 6, 0, 5, 5)
        for (seed in longArrayOf(0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, 42L)) {
            val opts = HordeZero3DGame.rollDraftOptions(onePassiveLeft, seed = seed)
            assertEquals("Draft must always return 3 cards (seed=$seed)", 3, opts.size)
            assertEquals(
                "Draft cards must be 3 distinct upgrades even when all 5 weapons are evolved and <3 passives remain (seed=$seed, keys=${opts.map { it.key }})",
                3,
                opts.map { it.index }.toSet().size
            )
        }

        // All 8 maxed
        val allMaxed = intArrayOf(6, 6, 6, 6, 6, 5, 5, 5)
        val maxedOpts = HordeZero3DGame.rollDraftOptions(allMaxed, seed = -999L)
        assertEquals(3, maxedOpts.size)
        assertEquals(3, maxedOpts.map { it.index }.toSet().size)

        // Boss HP extreme inputs
        assertTrue(HordeZero3DGame.computeBossHp(wave = -10, difficulty = -5) >= 100)
        assertTrue(HordeZero3DGame.computeBossHp(wave = 500, difficulty = 99) > 0)
    }

    @Test
    fun vaultArcherExtremeMultishotAndDiagonalAnglesStayBoundedAndSymmetric() {
        val extreme = VaultArcher3DGame.computeShotAngles(multishot = 100, diagonal = 100)
        assertEquals(13, extreme.size)
        for (i in 0 until extreme.size - 1) {
            assertTrue(extreme[i].isFinite())
            assertTrue(extreme[i] <= extreme[i + 1])
        }
        assertTrue(extreme.last().isFinite())
        for (i in extreme.indices) {
            assertEquals(0f, extreme[i] + extreme[extreme.size - 1 - i], 1e-4f)
        }

        val neg = VaultArcher3DGame.computeShotAngles(multishot = -50, diagonal = -50)
        assertEquals(1, neg.size)
        assertEquals(0f, neg[0], 1e-5f)

        for (seed in longArrayOf(Long.MIN_VALUE, -1L, 0L, Long.MAX_VALUE)) {
            val draft = VaultArcher3DGame.rollDungeonDraft(seed)
            assertEquals(3, draft.size)
            assertEquals(3, draft.toSet().size)
        }
    }

    @Test
    fun brawlPodsSuperChargeAndDamageHandleNaNOverCapAndUnknownHero() {
        // NaN currentCharge must not poison super charge with NaN
        val nanCharge = BrawlPods3DGame.computeSuperCharge(
            currentCharge = Float.NaN,
            damageDealt = 500,
            heroId = BrawlPods3DGame.HERO_BLASTER
        )
        assertFalse("computeSuperCharge must not return NaN on Float.NaN input", nanCharge.isNaN())
        assertTrue(nanCharge in 0f..100f)

        // Over-cap damage & unknown hero IDs
        val overCap = BrawlPods3DGame.computeSuperCharge(
            currentCharge = 90f,
            damageDealt = Int.MAX_VALUE,
            heroId = 9999
        )
        assertEquals(100f, overCap, 1e-4f)

        val negHero = BrawlPods3DGame.computeSuperCharge(
            currentCharge = -20f,
            damageDealt = 1000,
            heroId = Int.MIN_VALUE
        )
        assertTrue(negHero in 0f..100f)

        assertEquals(BrawlPods3DGame.heroSpec(0), BrawlPods3DGame.heroSpec(Int.MIN_VALUE))
        assertEquals(BrawlPods3DGame.heroSpec(3), BrawlPods3DGame.heroSpec(Int.MAX_VALUE))

        assertTrue(BrawlPods3DGame.effectiveDamage(1000, 99, 50) > 1000)
        assertTrue(BrawlPods3DGame.effectiveMaxHp(3000, 99, 50) > 3000)
        assertEquals(1, BrawlPods3DGame.effectiveDamage(-100, -1, -1))
    }

    @Test
    fun aceCanyonLockMultiplierDraftAndHitStopZeroDt() {
        assertEquals(1f, AirCanyon3DGame.computeLockMultiplier(-5, -1), 1e-4f)
        assertEquals(1f, AirCanyon3DGame.computeLockMultiplier(0, 5), 1e-4f)
        val maxMult = AirCanyon3DGame.computeLockMultiplier(Int.MAX_VALUE, Int.MAX_VALUE)
        assertTrue(maxMult.isFinite() && maxMult > 1f)

        for (seed in longArrayOf(Long.MIN_VALUE, -1L, 0L, Long.MAX_VALUE)) {
            val opts = AirCanyon3DGame.rollAceDraft(seed, wave = -5)
            assertEquals(3, opts.size)
            assertEquals(3, opts.map { it.id }.toSet().size)
        }

        // HitStop + CameraRig + SpringValue at dt == 0f
        val hs = HitStop()
        hs.trigger(0.05f)
        assertTrue(hs.update(0f))
        assertEquals(0.05f, hs.remaining, 1e-5f)

        val rig = CameraRig()
        rig.addTrauma(0.5f)
        rig.update(0f)
        assertTrue(rig.offsetX.isFinite() && rig.offsetY.isFinite() && rig.fov.isFinite())

        val sp = SpringValue(1f)
        sp.target = 5f
        assertEquals(1f, sp.update(0f), 1e-5f)
    }

    @Test
    fun apexKartWrappingAndNaNBoundariesStayFinite() {
        val ref = ApexKart3DGame.trackPointAt(0.75f)
        val negWrap = ApexKart3DGame.trackPointAt(-100.25f)
        val posWrap = ApexKart3DGame.trackPointAt(100.75f)
        assertEquals(ref.x, negWrap.x, 1e-2f)
        assertEquals(ref.z, negWrap.z, 1e-2f)
        assertEquals(ref.x, posWrap.x, 1e-2f)
        assertEquals(ref.z, posWrap.z, 1e-2f)

        // Tiny negative s near 0
        val nearZeroNeg = ApexKart3DGame.trackPointAt(-1e-9f)
        assertTrue(nearZeroNeg.x.isFinite() && nearZeroNeg.y.isFinite() && nearZeroNeg.z.isFinite())
        val tLen = sqrt(nearZeroNeg.tx * nearZeroNeg.tx + nearZeroNeg.ty * nearZeroNeg.ty + nearZeroNeg.tz * nearZeroNeg.tz)
        assertEquals(1f, tLen, 1e-3f)

        // Non-finite s must not produce NaN track coordinates
        for (badS in floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val pt = ApexKart3DGame.trackPointAt(badS)
            assertFalse("trackPointAt($badS).x must be finite", pt.x.isNaN() || pt.x.isInfinite())
            assertFalse("trackPointAt($badS).y must be finite", pt.y.isNaN() || pt.y.isInfinite())
            assertFalse("trackPointAt($badS).z must be finite", pt.z.isNaN() || pt.z.isInfinite())
            assertFalse("trackPointAt($badS).tx must be finite", pt.tx.isNaN() || pt.tx.isInfinite())
        }

        // Drift tier extremes
        assertEquals(ApexKart3DGame.DRIFT_TIER_NONE, ApexKart3DGame.driftTierForDuration(Float.NaN))
        assertEquals(ApexKart3DGame.DRIFT_TIER_NONE, ApexKart3DGame.driftTierForDuration(Float.NEGATIVE_INFINITY))
        assertEquals(ApexKart3DGame.DRIFT_TIER_NONE, ApexKart3DGame.driftTierForDuration(-5f))
        assertEquals(ApexKart3DGame.DRIFT_TIER_PURPLE, ApexKart3DGame.driftTierForDuration(Float.POSITIVE_INFINITY))
    }

    @Test
    fun hillTorqueTerrainContinuityAcrossAllStagesAndBridgeJoints() {
        for (stage in 0 until HillTorqueGame.STAGE_COUNT) {
            var prevH = HillTorqueGame.terrainHeightAt(stage, -50f)
            assertTrue(prevH.isFinite())
            var x = -49.98f
            while (x <= 600f) {
                val h = HillTorqueGame.terrainHeightAt(stage, x)
                val slope = HillTorqueGame.terrainSlopeAt(stage, x)
                assertFalse("NaN height at stage=$stage x=$x", h.isNaN() || h.isInfinite())
                assertFalse("NaN/Inf slope at stage=$stage x=$x", slope.isNaN() || slope.isInfinite())
                val delta = abs(h - prevH)
                assertTrue(
                    "Terrain height jump ($delta m) at stage=$stage x=$x exceeds smooth step threshold 0.05m",
                    delta < 0.05f
                )
                prevH = h
                x += 0.02f
            }
        }

        // Bridge span alignment check
        assertFalse(HillTorqueGame.isBridgeSpan(HillTorqueGame.STAGE_BRIDGE, 5f))
        assertTrue(HillTorqueGame.isBridgeSpan(HillTorqueGame.STAGE_BRIDGE, 15f))
        assertFalse(HillTorqueGame.isBridgeSpan(HillTorqueGame.STAGE_BRIDGE, 32f))
    }

    @Test
    fun hillTorqueTerrainExtremeAndNonFiniteXZeroNaN() {
        for (stage in 0 until HillTorqueGame.STAGE_COUNT) {
            for (ex in floatArrayOf(-1e6f, 1e6f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
                val h = HillTorqueGame.terrainHeightAt(stage, ex)
                val s = HillTorqueGame.terrainSlopeAt(stage, ex)
                assertFalse("terrainHeightAt($stage, $ex) must not be NaN", h.isNaN())
                assertFalse("terrainSlopeAt($stage, $ex) must not be NaN", s.isNaN())
            }
        }
    }

    @Test
    fun driftEdgeLongTrackChainIsNonSelfIntersectingAndFinite() {
        for (seed in longArrayOf(0L, -1L, 2026L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            val count = 1500
            val minX = FloatArray(count)
            val maxX = FloatArray(count)
            val minZ = FloatArray(count)
            val maxZ = FloatArray(count)
            var tx = 0f
            var tz = -2.5f

            for (i in 0 until count) {
                val seg = DriftEdge3DGame.generateTrackSegment(i, seed = seed)
                assertTrue(seg.length.isFinite() && seg.length > 0f)
                assertTrue(seg.width.isFinite() && seg.width > 0f)
                val ex = if (seg.dirX) tx + seg.length else tx
                val ez = if (seg.dirX) tz else tz + seg.length
                val hw = seg.width * 0.5f
                if (seg.dirX) {
                    minX[i] = tx - hw
                    maxX[i] = ex + hw
                    minZ[i] = tz - hw
                    maxZ[i] = tz + hw
                } else {
                    minX[i] = tx - hw
                    maxX[i] = tx + hw
                    minZ[i] = tz - hw
                    maxZ[i] = ez + hw
                }
                tx = ex
                tz = ez
            }

            // No two non-adjacent segments (j >= i + 2) may overlap in 2D footprint
            for (i in 0 until count) {
                for (j in (i + 2) until minOf(count, i + 20)) {
                    val overlapX = minX[i] < maxX[j] - 1e-3f && maxX[i] > minX[j] + 1e-3f
                    val overlapZ = minZ[i] < maxZ[j] - 1e-3f && maxZ[i] > minZ[j] + 1e-3f
                    assertFalse(
                        "Segments $i and $j self-intersect for seed=$seed",
                        overlapX && overlapZ
                    )
                }
            }
        }
    }

    @Test
    fun nitroHighwayNearMissMultiplierAndBonusesExtremes() {
        assertEquals(1, TurboDrift3DGame.nearMissMultiplier(Int.MIN_VALUE, oncoming = false))
        assertEquals(2, TurboDrift3DGame.nearMissMultiplier(Int.MIN_VALUE, oncoming = true))
        assertEquals(1, TurboDrift3DGame.nearMissMultiplier(-5, oncoming = false))
        assertEquals(10, TurboDrift3DGame.nearMissMultiplier(Int.MAX_VALUE, oncoming = false))
        assertEquals(20, TurboDrift3DGame.nearMissMultiplier(Int.MAX_VALUE, oncoming = true))

        assertEquals(0f, TurboDrift3DGame.garageSpeedBonus(Int.MIN_VALUE), 1e-6f)
        assertEquals(0.30f, TurboDrift3DGame.garageSpeedBonus(Int.MAX_VALUE), 1e-6f)
        assertEquals(25, TurboDrift3DGame.upgradeCost(Int.MIN_VALUE))
        assertEquals(125, TurboDrift3DGame.upgradeCost(Int.MAX_VALUE))
    }
}
