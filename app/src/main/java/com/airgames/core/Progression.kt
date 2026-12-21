// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.core

import android.content.Context

/**
 * Flight-long progression system: XP, Pilot Level, Coins, Play Streak & Unlocks.
 * Persisted locally in SharedPreferences so every session on a 20-hour flight feels rewarding!
 */
object Progression {
    private var prefs: android.content.SharedPreferences? = null
    private val upgradeLevels = HashMap<String, Int>()

    var xp = 0; private set
    var coins = 100; private set
    var gamesPlayed = 0; private set
    var bestCombo = 0; private set
    var difficulty = 1; private set // 0=EASY, 1=NORMAL, 2=HARD, 3=INSANE
    var lastToast = ""; private set
    var lastToastTime = 0L; private set
    var powerSaver60Hz: Boolean = false
        set(value) {
            field = value
            prefs?.edit()?.putBoolean("power_saver_60hz", value)?.apply()
        }
    var autoPlayDemo: Boolean = false
        set(value) {
            field = value
            prefs?.edit()?.putBoolean("auto_play_demo", value)?.apply()
        }

    fun init(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences("airgames_progress", Context.MODE_PRIVATE)
        prefs = p
        xp = p.getInt("xp", 0)
        coins = p.getInt("coins", 100)
        gamesPlayed = p.getInt("played", 0)
        bestCombo = p.getInt("best_combo", 0)
        difficulty = p.getInt("difficulty", 1).coerceIn(0, 3)
        powerSaver60Hz = p.getBoolean("power_saver_60hz", false)
        autoPlayDemo = p.getBoolean("auto_play_demo", false)
        upgradeLevels.clear()
        for ((k, v) in p.all) {
            if (k.startsWith("upg_") && v is Int) {
                upgradeLevels[k.removePrefix("upg_")] = v
            }
        }
    }

    /** Resets in-memory state (used by JVM unit tests when running without Android Context). */
    fun resetForTest(
        initialCoins: Int = 100,
        initialXp: Int = 0,
        initialDifficulty: Int = 1,
        powerSaver: Boolean = false,
        autoPlay: Boolean = false,
        detachPrefs: Boolean = true
    ) {
        if (detachPrefs) prefs = null
        xp = initialXp
        coins = initialCoins
        gamesPlayed = 0
        bestCombo = 0
        difficulty = initialDifficulty.coerceIn(0, 3)
        lastToast = ""
        lastToastTime = 0L
        powerSaver60Hz = powerSaver
        autoPlayDemo = autoPlay
        upgradeLevels.clear()
    }

    val diffName: String get() = when (difficulty) { 0 -> "EASY"; 2 -> "HARD"; 3 -> "INSANE"; else -> "NORMAL" }
    val diffColor: Int get() = when (difficulty) {
        0 -> 0xFF2EB872.toInt()
        2 -> 0xFFFF9F1C.toInt()
        3 -> 0xFFFF006E.toInt()
        else -> 0xFF4F8CFF.toInt()
    }
    val speedMult: Float get() = when (difficulty) { 0 -> 0.72f; 2 -> 1.35f; 3 -> 1.72f; else -> 1.0f }
    val xpMult: Float get() = when (difficulty) { 0 -> 0.8f; 2 -> 1.5f; 3 -> 2.2f; else -> 1.0f }
    val botIQ: Float get() = when (difficulty) { 0 -> 0.35f; 2 -> 0.88f; 3 -> 1.0f; else -> 0.65f }

    fun cycleDifficulty(): Int {
        difficulty = (difficulty + 1) % 4
        prefs?.edit()?.putInt("difficulty", difficulty)?.apply()
        return difficulty
    }

    val level: Int get() = 1 + (xp / 250)
    val levelProgress: Float get() = (xp % 250) / 250f
    val rankTitle: String get() = when {
        level >= 30 -> "Flight Legend"
        level >= 20 -> "Ace Captain"
        level >= 12 -> "Sky Commander"
        level >= 7 -> "Cloud Pilot"
        level >= 3 -> "Aviator"
        else -> "Cadet"
    }

    fun awardGame(score: Int, bonusCoins: Int = 0) {
        val prevLevel = level
        val earnedXp = ((20 + score / 5) * xpMult).toInt().coerceIn(15, 650)
        val earnedCoins = ((5 + bonusCoins + score / 15) * xpMult).toInt().coerceIn(5, 400)
        xp += earnedXp
        coins += earnedCoins
        gamesPlayed++
        prefs?.edit()
            ?.putInt("xp", xp)
            ?.putInt("coins", coins)
            ?.putInt("played", gamesPlayed)
            ?.apply()
        lastToast = if (level > prevLevel) "LEVEL UP → LV.$level ($rankTitle)!" else "+$earnedXp XP · +$earnedCoins 🪙"
        lastToastTime = System.currentTimeMillis()
        GameStats.recordActiveResultIfPending(score)
    }

    fun recordCombo(c: Int) {
        if (c > bestCombo) {
            bestCombo = c
            prefs?.edit()?.putInt("best_combo", bestCombo)?.apply()
        }
    }

    fun spendCoins(amount: Int): Boolean {
        if (amount < 0 || coins < amount) return false
        if (amount == 0) return true
        coins -= amount
        prefs?.edit()?.putInt("coins", coins)?.apply()
        return true
    }

    fun getUpgradeLevel(key: String): Int {
        val p = prefs
        if (p != null) {
            val v = p.getInt("upg_$key", upgradeLevels[key] ?: 0)
            upgradeLevels[key] = v
            return v
        }
        return upgradeLevels[key] ?: 0
    }

    fun upgradeItem(key: String, maxLevel: Int, cost: Int): Boolean {
        if (key.isBlank() || maxLevel <= 0) return false
        val cur = getUpgradeLevel(key)
        if (cur >= maxLevel) return false
        if (!spendCoins(cost)) return false
        val next = cur + 1
        upgradeLevels[key] = next
        prefs?.edit()?.putInt("upg_$key", next)?.apply()
        return true
    }

    fun awardMissionReward(rewardCoins: Int, rewardXp: Int = rewardCoins * 2) {
        val prevLevel = level
        val c = rewardCoins.coerceAtLeast(0)
        val x = rewardXp.coerceAtLeast(0)
        coins += c
        xp += x
        prefs?.edit()
            ?.putInt("xp", xp)
            ?.putInt("coins", coins)
            ?.apply()
        lastToast = if (level > prevLevel) {
            "MISSION CLEAR · LV.$level ($rankTitle)!"
        } else {
            "MISSION CLEAR · +$x XP · +$c 🪙"
        }
        lastToastTime = System.currentTimeMillis()
    }
}
