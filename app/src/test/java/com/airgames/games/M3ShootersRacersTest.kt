// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games

import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.games.archer3d.VaultArcher3DGame
import com.airgames.games.brawl3d.BrawlPods3DGame
import com.airgames.games.driftedge3d.DriftEdge3DGame
import com.airgames.games.flight3d.AirCanyon3DGame
import com.airgames.games.hilltorque.HillTorqueGame
import com.airgames.games.horde3d.HordeZero3DGame
import com.airgames.games.kart3d.ApexKart3DGame
import com.airgames.games.racer3d.TurboDrift3DGame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class M3ShootersRacersTest {

    @Before
    fun resetProgression() {
        Progression.resetForTest(initialCoins = 600, initialXp = 0, initialDifficulty = 1, powerSaver = false)
        GameStats.resetForTest()
    }

    @Test
    fun hordeZeroDraftUpgradeAndBossScalingContracts() {
        assertEquals("horde3d", HordeZero3DGame.INFO.id)
        assertEquals("3D", HordeZero3DGame.INFO.category)

        val levels = IntArray(HordeZero3DGame.UPGRADE_COUNT)
        val draftA = HordeZero3DGame.rollDraftOptions(levels, seed = 42L)
        val draftB = HordeZero3DGame.rollDraftOptions(levels, seed = 42L)
        assertEquals(3, draftA.size)
        assertEquals(draftA, draftB)
        assertEquals(3, draftA.map { it.index }.toSet().size)

        // Advance a weapon up to MAX_WEAPON_LEVEL (5) then evolve to EVOLVED_LEVEL (6)
        repeat(5) {
            val lvl = HordeZero3DGame.applyUpgrade(levels, HordeZero3DGame.UP_BLADES)
            assertEquals(it + 1, lvl)
        }
        val evolvedLvl = HordeZero3DGame.applyUpgrade(levels, HordeZero3DGame.UP_BLADES)
        assertEquals(HordeZero3DGame.EVOLVED_LEVEL, evolvedLvl)
        // Capped at EVOLVED_LEVEL
        assertEquals(HordeZero3DGame.EVOLVED_LEVEL, HordeZero3DGame.applyUpgrade(levels, HordeZero3DGame.UP_BLADES))

        // Passive caps at MAX_WEAPON_LEVEL (5)
        repeat(7) { HordeZero3DGame.applyUpgrade(levels, HordeZero3DGame.UP_ARMOR) }
        assertEquals(HordeZero3DGame.MAX_WEAPON_LEVEL, levels[HordeZero3DGame.UP_ARMOR])

        // Verify evolution flag appears in draft when another weapon is at level 5
        val mapLevels = mutableMapOf("lightning" to HordeZero3DGame.MAX_WEAPON_LEVEL)
        var sawEvo = false
        for (s in 1L..20L) {
            val opts = HordeZero3DGame.rollDraftOptions(mapLevels, seed = s)
            if (opts.any { it.key == "lightning" && it.isEvolution && it.nextLevel == HordeZero3DGame.EVOLVED_LEVEL }) {
                sawEvo = true
                break
            }
        }
        assertTrue("Expected Lv.5 weapon to surface evolution draft option", sawEvo)

        // Boss HP scales strictly with wave and difficulty
        val hpW1N = HordeZero3DGame.computeBossHp(wave = 1, difficulty = 1)
        val hpW3N = HordeZero3DGame.computeBossHp(wave = 3, difficulty = 1)
        val hpW3E = HordeZero3DGame.computeBossHp(wave = 3, difficulty = 0)
        val hpW3I = HordeZero3DGame.computeBossHp(wave = 3, difficulty = 3)
        assertTrue(hpW3N > hpW1N)
        assertTrue(hpW3E < hpW3N && hpW3N < hpW3I)
    }

    @Test
    fun vaultArcherShotAnglesDraftAndGearCosts() {
        assertEquals("archer3d", VaultArcher3DGame.INFO.id)
        assertEquals("3D", VaultArcher3DGame.INFO.category)

        assertArrayEquals(floatArrayOf(0f), VaultArcher3DGame.computeShotAngles(0, 0), 1e-4f)
        assertArrayEquals(floatArrayOf(-5f, 5f), VaultArcher3DGame.computeShotAngles(1, 0), 1e-4f)
        assertArrayEquals(floatArrayOf(-35f, 0f, 35f), VaultArcher3DGame.computeShotAngles(0, 1), 1e-4f)

        val multi = VaultArcher3DGame.computeShotAngles(multishot = 2, diagonal = 2)
        assertEquals(7, multi.size)
        for (i in 0 until multi.size - 1) {
            assertTrue("Shot angles must be sorted", multi[i] <= multi[i + 1])
        }
        assertEquals(0f, multi[0] + multi[multi.size - 1], 1e-4f)

        val d1 = VaultArcher3DGame.rollDungeonDraft(seed = 999L)
        val d2 = VaultArcher3DGame.rollDungeonDraft(seed = 999L)
        assertEquals(3, d1.size)
        assertEquals(d1, d2)
        assertEquals(3, d1.toSet().size)

        assertTrue(VaultArcher3DGame.gearUpgradeCost(0) < VaultArcher3DGame.gearUpgradeCost(1))
        assertTrue(VaultArcher3DGame.gearUpgradeCost(1) < VaultArcher3DGame.gearUpgradeCost(4))
    }

    @Test
    fun brawlPodsHeroSpecsSuperChargeAndPowerScaling() {
        assertEquals("brawl3d", BrawlPods3DGame.INFO.id)
        assertTrue(BrawlPods3DGame.INFO.multiPlayer)
        assertEquals(6, BrawlPods3DGame.INFO.maxPlayers)

        val specs = (0 until BrawlPods3DGame.HERO_COUNT).map { BrawlPods3DGame.heroSpec(it) }
        assertEquals(4, specs.map { it.name }.toSet().size)
        assertEquals(4, specs.map { it.superLabel }.toSet().size)
        assertEquals(specs[0], BrawlPods3DGame.heroSpec(-5))
        assertEquals(specs[3], BrawlPods3DGame.heroSpec(99))

        val baseCharge = BrawlPods3DGame.computeSuperCharge(0f, specs[0].damage, BrawlPods3DGame.HERO_BLASTER)
        assertEquals(specs[0].superChargePerHit, baseCharge, 1e-3f)
        val superHitCharge = BrawlPods3DGame.computeSuperCharge(
            0f, specs[0].damage, BrawlPods3DGame.HERO_BLASTER, isSuperAttack = true
        )
        assertTrue("Super attack should charge less than basic attack", superHitCharge < baseCharge)
        assertEquals(baseCharge, BrawlPods3DGame.computeSuperCharge(baseCharge, 0, 0), 1e-4f)
        assertEquals(100f, BrawlPods3DGame.computeSuperCharge(98f, 5000, BrawlPods3DGame.HERO_SNIPER), 1e-4f)

        val dmg0 = BrawlPods3DGame.effectiveDamage(400, garagePowerLevel = 0, matchPowerCubes = 0)
        val dmgUp = BrawlPods3DGame.effectiveDamage(400, garagePowerLevel = 3, matchPowerCubes = 2)
        assertTrue(dmgUp > dmg0)

        val hp0 = BrawlPods3DGame.effectiveMaxHp(3000, garagePowerLevel = 0, matchPowerCubes = 0)
        val hpUp = BrawlPods3DGame.effectiveMaxHp(3000, garagePowerLevel = 4, matchPowerCubes = 3)
        assertTrue(hpUp > hp0)
    }

    @Test
    fun aceCanyonLockMultiplierDraftAndUpgradeCosts() {
        assertEquals("flight3d", AirCanyon3DGame.INFO.id)
        assertEquals("Ace Canyon 3D", AirCanyon3DGame.INFO.name)

        assertEquals(1f, AirCanyon3DGame.computeLockMultiplier(0, 0), 1e-4f)
        assertEquals(1f, AirCanyon3DGame.computeLockMultiplier(1, 0), 1e-4f)
        val m4 = AirCanyon3DGame.computeLockMultiplier(4, 0)
        val m4Up = AirCanyon3DGame.computeLockMultiplier(4, 3)
        assertEquals(2.05f, m4, 1e-3f)
        assertTrue(m4Up > m4)

        val d1 = AirCanyon3DGame.rollAceDraft(seed = 777L, wave = 2)
        val d2 = AirCanyon3DGame.rollAceDraft(seed = 777L, wave = 2)
        assertEquals(3, d1.size)
        assertEquals(d1, d2)
        assertEquals(3, d1.map { it.id }.toSet().size)

        assertEquals(40, AirCanyon3DGame.upgradeCost(0))
        assertEquals(215, AirCanyon3DGame.upgradeCost(5))
    }

    @Test
    fun apexKartClosedCircuitAndDriftTiers() {
        assertEquals("kart3d", ApexKart3DGame.INFO.id)
        assertTrue(ApexKart3DGame.INFO.multiPlayer)
        assertEquals(4, ApexKart3DGame.INFO.maxPlayers)

        val p0 = ApexKart3DGame.trackPointAt(0f)
        val p1 = ApexKart3DGame.trackPointAt(1f)
        val pNeg = ApexKart3DGame.trackPointAt(-0.25f)
        val pPos = ApexKart3DGame.trackPointAt(0.75f)
        assertEquals(p0.x, p1.x, 1e-3f)
        assertEquals(p0.y, p1.y, 1e-3f)
        assertEquals(p0.z, p1.z, 1e-3f)
        assertEquals(pPos.x, pNeg.x, 1e-3f)
        assertEquals(pPos.z, pNeg.z, 1e-3f)

        val tLen = sqrt(pPos.tx * pPos.tx + pPos.ty * pPos.ty + pPos.tz * pPos.tz)
        assertEquals(1f, tLen, 1e-3f)
        val horizDot = pPos.tx * pPos.rx + pPos.tz * pPos.rz
        assertEquals(0f, horizDot, 1e-3f)

        // Circuit has elevation hills
        val heights = (0 until 10).map { ApexKart3DGame.trackPointAt(it / 10f).y }
        assertTrue(heights.max() - heights.min() > 2.0f)

        assertEquals(ApexKart3DGame.DRIFT_TIER_NONE, ApexKart3DGame.driftTierForDuration(Float.NaN))
        assertEquals(ApexKart3DGame.DRIFT_TIER_NONE, ApexKart3DGame.driftTierForDuration(0.30f))
        assertEquals(ApexKart3DGame.DRIFT_TIER_BLUE, ApexKart3DGame.driftTierForDuration(0.60f))
        assertEquals(ApexKart3DGame.DRIFT_TIER_ORANGE, ApexKart3DGame.driftTierForDuration(1.30f))
        assertEquals(ApexKart3DGame.DRIFT_TIER_PURPLE, ApexKart3DGame.driftTierForDuration(2.25f))
    }

    @Test
    fun hillTorqueTerrainGravityAndGarageCosts() {
        assertEquals("hilltorque", HillTorqueGame.INFO.id)
        assertEquals("Action", HillTorqueGame.INFO.category)

        assertTrue(HillTorqueGame.stageGravity(HillTorqueGame.STAGE_MOON) < 3.0f)
        assertTrue(HillTorqueGame.stageGravity(HillTorqueGame.STAGE_MOON) < HillTorqueGame.stageGravity(HillTorqueGame.STAGE_COUNTRY))
        assertTrue(HillTorqueGame.stageGravity(HillTorqueGame.STAGE_BRIDGE) > HillTorqueGame.stageGravity(HillTorqueGame.STAGE_DESERT))

        assertEquals(0f, HillTorqueGame.terrainHeightAt(HillTorqueGame.STAGE_COUNTRY, 0f), 1e-4f)
        assertEquals(-0.65f, HillTorqueGame.terrainSlopeAt(HillTorqueGame.STAGE_COUNTRY, -12f), 1e-3f)

        // Distinct terrain profiles per stage
        val sampleX = 55f
        val heights = (0 until HillTorqueGame.STAGE_COUNT).map { HillTorqueGame.terrainHeightAt(it, sampleX) }
        assertEquals(HillTorqueGame.STAGE_COUNT, heights.toSet().size)

        assertEquals(45, HillTorqueGame.upgradeCost(0))
        assertTrue(HillTorqueGame.upgradeCost(2) > HillTorqueGame.upgradeCost(1))
        assertEquals(0, HillTorqueGame.vehicleCost(HillTorqueGame.VEHICLE_BUGGY))
        assertTrue(HillTorqueGame.vehicleCost(HillTorqueGame.VEHICLE_TURBO_RALLY) > HillTorqueGame.vehicleCost(HillTorqueGame.VEHICLE_MONSTER))
    }

    @Test
    fun driftEdgeTrackGenerationAndCarCosts() {
        assertEquals("driftedge3d", DriftEdge3DGame.INFO.id)
        assertEquals("3D", DriftEdge3DGame.INFO.category)

        val seg0 = DriftEdge3DGame.generateTrackSegment(0, seed = 2026L)
        val seg1 = DriftEdge3DGame.generateTrackSegment(1, seed = 2026L)
        assertFalse(seg0.dirX)
        assertTrue(seg1.dirX)

        for (i in 2..20) {
            val a = DriftEdge3DGame.generateTrackSegment(i, seed = 2026L)
            val b = DriftEdge3DGame.generateTrackSegment(i, seed = 2026L)
            assertEquals("Segment $i must be deterministic", a, b)
            assertEquals((i and 1) == 1, a.dirX)
            assertTrue(a.length in 4.8f..12.2f)
            assertTrue(a.width in 1.9f..3.65f)
        }

        assertEquals(0, DriftEdge3DGame.carUnlockCost(0))
        for (i in 1 until DriftEdge3DGame.CAR_COUNT) {
            assertTrue(DriftEdge3DGame.carUnlockCost(i) > DriftEdge3DGame.carUnlockCost(i - 1))
        }
    }

    @Test
    fun nitroHighwayNearMissAndGarageSpeedBonus() {
        assertEquals("racer3d", TurboDrift3DGame.INFO.id)
        assertEquals("Nitro Highway 3D", TurboDrift3DGame.INFO.name)

        assertEquals(1, TurboDrift3DGame.nearMissMultiplier(0, oncoming = false))
        assertEquals(5, TurboDrift3DGame.nearMissMultiplier(5, oncoming = false))
        assertEquals(10, TurboDrift3DGame.nearMissMultiplier(15, oncoming = false))
        assertEquals(20, TurboDrift3DGame.nearMissMultiplier(15, oncoming = true))

        assertEquals(0f, TurboDrift3DGame.garageSpeedBonus(-1), 1e-5f)
        assertEquals(0.18f, TurboDrift3DGame.garageSpeedBonus(3), 1e-5f)
        assertEquals(0.30f, TurboDrift3DGame.garageSpeedBonus(9), 1e-5f)
    }

    @Test
    fun gameRegistryHas89UniqueFlagshipsAndProgressionGarageWorksOffline() {
        val games = GameRegistry.games
        assertEquals(89, games.size)
        val ids = games.map { it.id }
        assertEquals("GameRegistry must contain zero duplicate game IDs", games.size, ids.toSet().size)

        val expectedM3Ids = listOf("horde3d", "archer3d", "brawl3d", "flight3d", "kart3d", "hilltorque", "driftedge3d", "racer3d")
        for (id in expectedM3Ids) {
            assertNotNull("Missing M3 game '$id' in GameRegistry", GameRegistry.find(id))
        }

        // Coin Garage Progression integration
        val htCost0 = HillTorqueGame.upgradeCost(0) // 45
        assertTrue(Progression.upgradeItem(HillTorqueGame.UPG_ENGINE, HillTorqueGame.MAX_UPGRADE_LEVEL, htCost0))
        assertEquals(1, Progression.getUpgradeLevel(HillTorqueGame.UPG_ENGINE))
        assertEquals(600 - htCost0, Progression.coins)

        val brawlCost0 = BrawlPods3DGame.upgradeCostForLevel(0) // 40
        assertTrue(Progression.upgradeItem(BrawlPods3DGame.UPGRADE_KEY, BrawlPods3DGame.MAX_POWER_LEVEL, brawlCost0))
        assertEquals(1, Progression.getUpgradeLevel(BrawlPods3DGame.UPGRADE_KEY))

        val car3Cost = DriftEdge3DGame.carUnlockCost(3) // 240
        assertTrue(Progression.spendCoins(car3Cost))
        assertEquals(600 - htCost0 - brawlCost0 - car3Cost, Progression.coins)
        assertFalse("Should reject car unlock when insufficient coins remain", Progression.spendCoins(400))

        // GameStats + Progression.awardGame non-double-counting check
        GameStats.recordPlayStart("horde3d", "3D")
        GameStats.recordResult("horde3d", 1200, true, 90, 2, category = "3D")
        Progression.awardGame(1200)
        val hordeRec = GameStats.get("horde3d")
        assertEquals(1, hordeRec.playCount)
        assertEquals(1200, hordeRec.bestFor(2))
        assertEquals(1, hordeRec.currentStreak)
    }
}
