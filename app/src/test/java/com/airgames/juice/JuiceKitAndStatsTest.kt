// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.juice

import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.StatsStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs

class JuiceKitAndStatsTest {

    @Before
    fun resetSingletons() {
        Progression.resetForTest(initialCoins = 100, initialXp = 0, initialDifficulty = 1, powerSaver = false)
        GameStats.resetForTest()
    }

    @Test
    fun springValueConvergesAndClampsLargeDeltaTime() {
        val spring = SpringValue(initial = 0f, stiffness = 260f, damping = 18f)
        spring.target = 100f
        spring.impulse(50f)
        repeat(120) {
            spring.update(1f / 60f)
        }
        assertEquals(100f, spring.value, 0.25f)
        assertEquals(0f, spring.velocity, 1.0f)

        // Large dt spike must be clamped to <= 0.05s so spring stays stable
        val spikeA = SpringValue(initial = 0f).apply { target = 10f; update(10.0f) }
        val spikeB = SpringValue(initial = 0f).apply { target = 10f; update(0.05f) }
        assertEquals(spikeB.value, spikeA.value, 1e-5f)

        spring.snap(42f)
        assertEquals(42f, spring.value, 1e-5f)
        assertEquals(42f, spring.target, 1e-5f)
        assertEquals(0f, spring.velocity, 1e-5f)
    }

    @Test
    fun hitStopFreezesAndCapsAt120ms() {
        val hs = HitStop()
        assertFalse(hs.active)
        assertFalse(hs.update(0.016f))

        hs.trigger(0.50f) // should cap at 0.12f
        assertEquals(0.12f, hs.remaining, 1e-5f)
        assertTrue(hs.active)

        assertTrue(hs.update(0.06f))
        assertTrue(hs.active)
        assertTrue(hs.update(0.07f))
        assertFalse(hs.active)
        assertFalse(hs.update(0.016f))
    }

    @Test
    fun cameraRigUsesQuadraticTraumaDecayAndClampedZoomPunch() {
        val rig = CameraRig(baseFov = 62f, maxOffset = 1.0f, maxRotDeg = 4.0f)
        rig.addTrauma(0.6f)
        rig.addTrauma(0.8f)
        assertEquals(1.0f, rig.trauma, 1e-5f)

        rig.update(0.10f) // clamped to 0.05f -> trauma = 1 - 0.05 * 1.8 = 0.91
        assertEquals(0.91f, rig.trauma, 1e-4f)
        assertTrue(abs(rig.offsetX) <= 1.0f)
        assertTrue(abs(rig.rotDeg) <= 4.0f)

        // Linear decay clears trauma after ~0.6s
        repeat(20) { rig.update(0.05f) }
        assertEquals(0f, rig.trauma, 1e-5f)

        rig.zoomPunch(-40f) // clamped at 30f min
        assertEquals(30f, rig.fov, 1e-5f)
        repeat(40) { rig.update(0.05f) }
        assertEquals(62f, rig.fov, 0.2f)
    }

    @Test
    fun inputBufferAndCoyoteTimerRespectWindowsAndSingleConsume() {
        val buf = InputBuffer(windowSec = 0.10f)
        assertFalse(buf.isBuffered)
        buf.trigger()
        assertTrue(buf.isBuffered)
        buf.update(0.05f)
        assertTrue(buf.consume())
        assertFalse("Second consume must fail", buf.consume())

        buf.trigger()
        buf.update(0.11f)
        assertFalse(buf.isBuffered)
        assertFalse(buf.consume())

        val coyote = CoyoteTimer(windowSec = 0.08f)
        coyote.refresh()
        assertTrue(coyote.canJump)
        coyote.update(0.04f)
        assertTrue(coyote.consume())
        assertFalse(coyote.canJump)
        coyote.trigger()
        coyote.update(0.09f)
        assertFalse(coyote.consume())
    }

    @Test
    fun proceduralTexturesAreDeterministicAndDistinctAcrossKinds0To6() {
        val hashes = HashSet<Int>()
        for (kind in 0..6) {
            val a = generateTexturePixels(kind, size = 64)
            val b = generateTexturePixels(kind, size = 64)
            assertEquals(64 * 64, a.size)
            assertArrayEquals("Texture kind $kind must be deterministic", a, b)
            hashes.add(a.contentHashCode())
        }
        assertEquals("All 7 texture kinds (0..6) must produce distinct images", 7, hashes.size)
    }

    @Test
    fun progressionOfflineFallbackSupportsSpendCoinsUpgradesAndPowerSaver() {
        assertEquals(100, Progression.coins)
        assertFalse(Progression.spendCoins(-5))
        assertFalse(Progression.spendCoins(101))
        assertTrue(Progression.spendCoins(40))
        assertEquals(60, Progression.coins)

        assertEquals(0, Progression.getUpgradeLevel("nitro"))
        assertTrue(Progression.upgradeItem("nitro", maxLevel = 2, cost = 25))
        assertEquals(1, Progression.getUpgradeLevel("nitro"))
        assertEquals(35, Progression.coins)

        // Insufficient funds for level 2 (costs 40 > 35)
        assertFalse(Progression.upgradeItem("nitro", maxLevel = 2, cost = 40))
        assertTrue(Progression.upgradeItem("nitro", maxLevel = 2, cost = 20))
        assertEquals(2, Progression.getUpgradeLevel("nitro"))
        assertEquals(15, Progression.coins)

        // Already at maxLevel = 2
        assertFalse(Progression.upgradeItem("nitro", maxLevel = 2, cost = 5))

        Progression.powerSaver60Hz = true
        assertTrue(Progression.powerSaver60Hz)
        assertEquals(2, Progression.cycleDifficulty()) // NORMAL(1) -> HARD(2)
        assertEquals("HARD", Progression.diffName)
    }

    @Test
    fun statsStoreTracksRecordsMedalsStreaksMissionsAndRoundTripsSerialization() {
        var now = 10_000L
        var rewardedCoins = 0
        val store = StatsStore(
            clockMs = { now },
            onReward = { coins, _ -> rewardedCoins += coins }
        )

        // 3 active rotating FlightMissions exist from start
        val initialMissions = store.activeMissions()
        assertEquals(3, initialMissions.size)

        // Record play start + result on NORMAL (diff=1)
        store.recordPlayStart("flight3d")
        now += 45_000L
        val r1 = store.recordResult(
            gameId = "flight3d",
            score = 900,
            won = true,
            durationSec = 45,
            difficulty = 1,
            category = "3D"
        )
        assertTrue(r1.isNewBest)
        assertEquals(900, r1.newBest)
        assertEquals(StatsStore.MEDAL_GOLD, r1.medalEarned)
        assertEquals(1, r1.streak)

        // Another game on HARD (diff=2) and check per-diff highScore + streak reset on loss
        now += 30_000L
        store.recordResult("flight3d", score = 1600, won = true, durationSec = 30, difficulty = 2, category = "3D")
        now += 10_000L
        store.recordResult("flight3d", score = 200, won = false, durationSec = 10, difficulty = 2, category = "3D")

        val flightRec = store.get("flight3d")
        assertEquals(3, flightRec.playCount)
        assertEquals(900, flightRec.bestFor(1))
        assertEquals(1600, flightRec.bestFor(2))
        assertEquals(0, flightRec.currentStreak)
        assertEquals(2, flightRec.bestStreak)
        assertEquals(StatsStore.MEDAL_PLATINUM, flightRec.bestMedal)
        assertEquals(85L, flightRec.totalPlaySeconds)

        // Second game for recentlyPlayed order
        now += 5_000L
        store.recordResult("racer3d", score = 400, won = null, durationSec = 20, difficulty = 1, category = "3D")
        val recent = store.recentlyPlayed(limit = 6)
        assertEquals(listOf("racer3d", "flight3d"), recent.map { it.gameId })
        assertEquals(105L, store.totalFlightSeconds())

        // Claim any completed mission and verify slot rotates to a fresh mission
        val completed = store.activeMissions().firstOrNull { it.completed }
        assertNotNull("Expected at least one completed mission after 4 plays/wins/900+ score", completed)
        val claimed = store.claimMission(completed!!.id)
        assertNotNull(claimed)
        assertTrue(claimed!!.claimed)
        assertEquals(claimed.rewardCoins, rewardedCoins)
        assertNull("Double claim must return null", store.claimMission(completed.id))

        val afterClaim = store.activeMissions()
        assertEquals(3, afterClaim.size)
        assertFalse("Claimed mission should rotate to a fresh mission id", afterClaim.any { it.id == completed.id })

        // Serialization round-trip
        val serialized = store.serialize()
        val restored = StatsStore(clockMs = { now })
        restored.loadSerialized(serialized)
        assertEquals(flightRec, restored.get("flight3d"))
        assertEquals(store.get("racer3d"), restored.get("racer3d"))
        assertEquals(afterClaim, restored.activeMissions())
        assertEquals(105L, restored.totalFlightSeconds())
    }

    @Test
    fun floatingTextPoolSupportsSpawnUpdateActiveCountClearAndCapacityWrap() {
        val pool = FloatingTextPool(capacity = 3)
        assertEquals(0, pool.activeCount)

        // Wrap around ring buffer capacity (5 spawns into capacity 3) without throwing
        for (i in 1..5) {
            pool.spawn(x = i * 10f, y = 100f, text = "+$i", duration = 0.50f)
        }
        assertEquals(3, pool.activeCount)

        // Partial update keeps active popups alive
        pool.update(0.05f)
        assertEquals(3, pool.activeCount)

        // Advance beyond 0.50s duration (dt clamped to 0.05f per step)
        repeat(15) { pool.update(0.05f) }
        assertEquals(0, pool.activeCount)

        pool.spawn(x = 50f, y = 50f, text = "BOOM", duration = 0.80f)
        pool.spawn(x = 60f, y = 60f, text = "COMBO", duration = 0.80f)
        assertEquals(2, pool.activeCount)
        pool.clear()
        assertEquals(0, pool.activeCount)
    }

    @Test
    fun activeRunTrackingBridgesProgressionAwardGameWithoutDoubleCounting() {
        // 1. Implicit completion via Progression.awardGame(score) after recordPlayStart(id, category)
        GameStats.recordPlayStart("flight3d", "3D")
        Progression.awardGame(900)

        val flightRec = GameStats.get("flight3d")
        assertEquals(1, flightRec.playCount)
        assertEquals(900, flightRec.bestScore)
        assertEquals(StatsStore.MEDAL_GOLD, flightRec.bestMedal)
        assertTrue(flightRec.totalPlaySeconds >= 1L)

        // Matching FlightMissions should have advanced from the pending run
        val missions = GameStats.activeMissions()
        assertEquals(1, missions[0].progress) // Play N Games
        assertTrue(missions[1].completed)     // Win 1 Match (won defaults true when score > 0)
        assertTrue(missions[2].completed)     // Score 200+ in One Run

        // Second call for the same active run must be a no-op
        assertNull(GameStats.recordActiveResultIfPending(2000))
        assertEquals(900, GameStats.get("flight3d").bestScore)

        // 2. Explicit GameStats.recordResult followed by Progression.awardGame must NOT double-count
        GameStats.recordPlayStart("racer3d", "3D")
        GameStats.recordResult(
            gameId = "racer3d",
            score = 450,
            won = true,
            durationSec = 25,
            category = "3D"
        )
        Progression.awardGame(9999)

        val racerRec = GameStats.get("racer3d")
        assertEquals(1, racerRec.playCount)
        assertEquals(450, racerRec.bestScore)
        assertEquals(StatsStore.MEDAL_SILVER, racerRec.bestMedal)
        assertEquals(25L, racerRec.totalPlaySeconds)
    }
}
