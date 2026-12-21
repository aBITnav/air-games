// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.core

import android.content.Context

data class GameRecord(
    val gameId: String,
    val playCount: Int,
    val bestByDiff: IntArray,
    val currentStreak: Int,
    val bestStreak: Int,
    val totalPlaySeconds: Long,
    val bestMedal: Int,
    val lastPlayedAt: Long
) {
    val bestScore: Int get() = bestByDiff.maxOrNull() ?: 0
    fun bestFor(diff: Int): Int = bestByDiff[diff.coerceIn(0, 3)]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GameRecord) return false
        return gameId == other.gameId &&
            playCount == other.playCount &&
            bestByDiff.contentEquals(other.bestByDiff) &&
            currentStreak == other.currentStreak &&
            bestStreak == other.bestStreak &&
            totalPlaySeconds == other.totalPlaySeconds &&
            bestMedal == other.bestMedal &&
            lastPlayedAt == other.lastPlayedAt
    }

    override fun hashCode(): Int {
        var result = gameId.hashCode()
        result = 31 * result + playCount
        result = 31 * result + bestByDiff.contentHashCode()
        result = 31 * result + currentStreak
        result = 31 * result + bestStreak
        result = 31 * result + totalPlaySeconds.hashCode()
        result = 31 * result + bestMedal
        result = 31 * result + lastPlayedAt.hashCode()
        return result
    }
}

data class ResultDelta(
    val gameId: String,
    val isNewBest: Boolean,
    val previousBest: Int,
    val newBest: Int,
    val medalEarned: Int,
    val isNewBestMedal: Boolean,
    val streak: Int,
    val completedMissionIds: List<String> = emptyList()
)

data class FlightMission(
    val id: String,
    val title: String,
    val target: Int,
    val progress: Int,
    val rewardCoins: Int,
    val completed: Boolean,
    val claimed: Boolean
)

/**
 * Pure-Kotlin stats & rotating Flight Missions store.
 * Decoupled from Android Context so JVM unit tests run directly with zero mocking.
 */
class StatsStore(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onPersist: ((String) -> Unit)? = null,
    private val onReward: ((coins: Int, xp: Int) -> Unit)? = null
) {
    companion object {
        val DEFAULT_MEDALS = intArrayOf(100, 350, 800, 1500)
        const val MEDAL_NONE = 0
        const val MEDAL_BRONZE = 1
        const val MEDAL_SILVER = 2
        const val MEDAL_GOLD = 3
        const val MEDAL_PLATINUM = 4

        fun medalLabel(medal: Int): String = when (medal) {
            MEDAL_BRONZE -> "Bronze"
            MEDAL_SILVER -> "Silver"
            MEDAL_GOLD -> "Gold"
            MEDAL_PLATINUM -> "Platinum"
            else -> ""
        }
    }

    private data class MutableRecord(
        val gameId: String,
        var playCount: Int = 0,
        val bestByDiff: IntArray = IntArray(4),
        var currentStreak: Int = 0,
        var bestStreak: Int = 0,
        var totalPlaySeconds: Long = 0L,
        var bestMedal: Int = 0,
        var lastPlayedAt: Long = 0L
    ) {
        fun toImmutable() = GameRecord(
            gameId = gameId,
            playCount = playCount,
            bestByDiff = bestByDiff.copyOf(),
            currentStreak = currentStreak,
            bestStreak = bestStreak,
            totalPlaySeconds = totalPlaySeconds,
            bestMedal = bestMedal,
            lastPlayedAt = lastPlayedAt
        )
    }

    private data class MissionSlot(
        var id: String,
        var kind: Int,
        var title: String,
        var target: Int,
        var progress: Int,
        var rewardCoins: Int,
        var completed: Boolean,
        var claimed: Boolean,
        var extra: String = ""
    ) {
        fun toImmutable() = FlightMission(
            id = id,
            title = title,
            target = target,
            progress = progress.coerceIn(0, target),
            rewardCoins = rewardCoins,
            completed = completed,
            claimed = claimed
        )
    }

    private val records = LinkedHashMap<String, MutableRecord>()
    private val startedGames = HashSet<String>()
    private val slots = ArrayList<MissionSlot>(3)
    private var nextMissionSeq = 1
    private var activeGameId: String? = null
    private var activeCategory: String = ""
    private var activeStartMs: Long = 0L
    private var resultRecordedForActiveRun: Boolean = false

    init {
        ensureThreeMissions()
    }

    @Synchronized
    fun reset() {
        records.clear()
        startedGames.clear()
        slots.clear()
        nextMissionSeq = 1
        activeGameId = null
        activeCategory = ""
        activeStartMs = 0L
        resultRecordedForActiveRun = false
        ensureThreeMissions()
        persist()
    }

    @JvmOverloads
    @Synchronized
    fun recordPlayStart(gameId: String, category: String = "") {
        if (gameId.isBlank()) return
        val r = records.getOrPut(gameId) { MutableRecord(gameId) }
        r.playCount++
        val now = clockMs()
        r.lastPlayedAt = now
        startedGames.add(gameId)
        activeGameId = gameId
        activeCategory = category
        activeStartMs = now
        resultRecordedForActiveRun = false
        persist()
    }

    @Synchronized
    fun recordActiveResultIfPending(
        score: Int,
        won: Boolean? = if (score > 0) true else null,
        difficulty: Int = 1
    ): ResultDelta? {
        val gid = activeGameId ?: return null
        if (resultRecordedForActiveRun) return null
        val elapsedSec = ((clockMs() - activeStartMs) / 1000L).coerceAtLeast(1L)
        resultRecordedForActiveRun = true
        return recordResult(gid, score, won, elapsedSec, difficulty, DEFAULT_MEDALS, activeCategory)
    }

    @Synchronized
    fun recordResult(
        gameId: String,
        score: Int,
        won: Boolean?,
        durationSec: Long,
        difficulty: Int = 1,
        medalThresholds: IntArray = DEFAULT_MEDALS,
        category: String = ""
    ): ResultDelta {
        val r = records.getOrPut(gameId) { MutableRecord(gameId) }
        if (!startedGames.remove(gameId)) {
            r.playCount++
        }
        r.lastPlayedAt = clockMs()
        r.totalPlaySeconds += durationSec.coerceAtLeast(0L)

        val d = difficulty.coerceIn(0, 3)
        val prevBest = r.bestByDiff[d]
        val cleanScore = score.coerceAtLeast(0)
        val isNewBest = cleanScore > prevBest
        if (isNewBest) {
            r.bestByDiff[d] = cleanScore
        }

        val medalThresholdCount = minOf(4, medalThresholds.size)
        var medal = MEDAL_NONE
        for (i in 0 until medalThresholdCount) {
            if (cleanScore >= medalThresholds[i]) medal = i + 1
        }
        val isNewBestMedal = medal > r.bestMedal
        if (isNewBestMedal) r.bestMedal = medal

        when (won) {
            true -> {
                r.currentStreak++
                if (r.currentStreak > r.bestStreak) r.bestStreak = r.currentStreak
            }
            false -> r.currentStreak = 0
            null -> {
                val minScoreForStreak = medalThresholds.firstOrNull() ?: 1
                if (cleanScore >= minScoreForStreak) {
                    r.currentStreak++
                    if (r.currentStreak > r.bestStreak) r.bestStreak = r.currentStreak
                } else {
                    r.currentStreak = 0
                }
            }
        }

        if (gameId == activeGameId) {
            resultRecordedForActiveRun = true
        }
        val resolvedCategory = if (category.isNotBlank()) category else if (gameId == activeGameId) activeCategory else ""
        val completedIds = advanceMissionsLocked(gameId, resolvedCategory, cleanScore, won, d)
        persist()
        return ResultDelta(
            gameId = gameId,
            isNewBest = isNewBest,
            previousBest = prevBest,
            newBest = r.bestByDiff[d],
            medalEarned = medal,
            isNewBestMedal = isNewBestMedal,
            streak = r.currentStreak,
            completedMissionIds = completedIds
        )
    }

    @Synchronized
    fun onGameFinished(
        gameId: String,
        category: String,
        score: Int,
        won: Boolean?,
        difficulty: Int = 1
    ): List<String> {
        val completed = advanceMissionsLocked(gameId, category, score.coerceAtLeast(0), won, difficulty.coerceIn(0, 3))
        if (completed.isNotEmpty() || slots.any { !it.completed }) {
            persist()
        }
        return completed
    }

    @Synchronized
    fun get(gameId: String): GameRecord {
        return records[gameId]?.toImmutable() ?: GameRecord(
            gameId = gameId,
            playCount = 0,
            bestByDiff = IntArray(4),
            currentStreak = 0,
            bestStreak = 0,
            totalPlaySeconds = 0L,
            bestMedal = MEDAL_NONE,
            lastPlayedAt = 0L
        )
    }

    @Synchronized
    fun recentlyPlayed(limit: Int = 6): List<GameRecord> {
        if (limit <= 0) return emptyList()
        return records.values
            .asSequence()
            .filter { it.lastPlayedAt > 0L }
            .sortedByDescending { it.lastPlayedAt }
            .take(limit)
            .map { it.toImmutable() }
            .toList()
    }

    @Synchronized
    fun totalFlightSeconds(): Long {
        var total = 0L
        for (r in records.values) total += r.totalPlaySeconds
        return total
    }

    @Synchronized
    fun activeMissions(): List<FlightMission> {
        ensureThreeMissions()
        return slots.map { it.toImmutable() }
    }

    @Synchronized
    fun claimMission(id: String): FlightMission? {
        val idx = slots.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val s = slots[idx]
        if (!s.completed || s.claimed) return null

        s.claimed = true
        val claimedCopy = s.toImmutable()
        onReward?.invoke(s.rewardCoins, s.rewardCoins * 2)

        // Rotate completed slot into a fresh mission for endless flight variety
        slots[idx] = nextMissionLocked(excludeKinds = slots.mapIndexedNotNull { i, slot -> if (i != idx) slot.kind else null }.toSet())
        persist()
        return claimedCopy
    }

    private fun ensureThreeMissions() {
        while (slots.size < 3) {
            val activeKinds = slots.map { it.kind }.toSet()
            slots.add(nextMissionLocked(activeKinds))
        }
    }

    private fun nextMissionLocked(excludeKinds: Set<Int>): MissionSlot {
        val seq = nextMissionSeq++
        val totalTemplates = 8
        var kind = (seq - 1) % totalTemplates
        var tries = 0
        while (kind in excludeKinds && tries < totalTemplates) {
            kind = (kind + 1) % totalTemplates
            tries++
        }
        val tier = (seq - 1) / totalTemplates
        return when (kind) {
            0 -> {
                val target = (2 + (tier % 3)).coerceAtMost(5)
                MissionSlot("m_${seq}_play", kind, "Play $target Games", target, 0, 25 + target * 10, false, false)
            }
            1 -> {
                val target = (1 + (tier % 3)).coerceAtMost(3)
                MissionSlot("m_${seq}_win", kind, "Win $target Match${if (target > 1) "es" else ""}", target, 0, 35 + target * 20, false, false)
            }
            2 -> {
                val target = 200 + (tier % 4) * 150
                MissionSlot("m_${seq}_score_run", kind, "Score $target+ in One Run", target, 0, 40 + (tier % 4) * 15, false, false)
            }
            3 -> {
                val target = 1 + (tier % 2)
                MissionSlot("m_${seq}_3d", kind, "Play $target 3D Game${if (target > 1) "s" else ""}", target, 0, 45 + target * 15, false, false)
            }
            4 -> {
                val target = 1 + (tier % 2)
                MissionSlot("m_${seq}_board", kind, "Finish $target Board Game${if (target > 1) "s" else ""}", target, 0, 40 + target * 15, false, false)
            }
            5 -> {
                val target = 1 + (tier % 2)
                MissionSlot("m_${seq}_hard", kind, "Play $target on HARD+", target, 0, 55 + target * 20, false, false)
            }
            6 -> {
                val target = 500 + (tier % 4) * 250
                MissionSlot("m_${seq}_total_pts", kind, "Earn $target Total Score", target, 0, 45 + (tier % 4) * 15, false, false)
            }
            else -> {
                val target = 2 + (tier % 2)
                MissionSlot("m_${seq}_variety", kind, "Play $target Different Games", target, 0, 50 + target * 15, false, false)
            }
        }
    }

    private fun advanceMissionsLocked(
        gameId: String,
        category: String,
        score: Int,
        won: Boolean?,
        difficulty: Int
    ): List<String> {
        ensureThreeMissions()
        val newlyCompleted = ArrayList<String>()
        val catLower = category.lowercase()
        val idLower = gameId.lowercase()
        val is3D = catLower == "3d" || idLower.endsWith("3d")
        val isBoard = catLower == "board" || idLower in BOARD_HINT_IDS

        for (s in slots) {
            if (s.completed) continue
            val prev = s.progress
            when (s.kind) {
                0 -> s.progress = (s.progress + 1).coerceAtMost(s.target)
                1 -> if (won == true) s.progress = (s.progress + 1).coerceAtMost(s.target)
                2 -> s.progress = maxOf(s.progress, score).coerceAtMost(s.target)
                3 -> if (is3D) s.progress = (s.progress + 1).coerceAtMost(s.target)
                4 -> if (isBoard) s.progress = (s.progress + 1).coerceAtMost(s.target)
                5 -> if (difficulty >= 2) s.progress = (s.progress + 1).coerceAtMost(s.target)
                6 -> s.progress = (s.progress + score).coerceAtMost(s.target)
                7 -> {
                    val seen = if (s.extra.isEmpty()) emptySet() else s.extra.split(',').toSet()
                    if (gameId !in seen) {
                        s.extra = if (s.extra.isEmpty()) gameId else "${s.extra},$gameId"
                        s.progress = (s.progress + 1).coerceAtMost(s.target)
                    }
                }
            }
            if (s.progress >= s.target && s.progress >= prev) {
                s.completed = true
                newlyCompleted.add(s.id)
            }
        }
        return newlyCompleted
    }

    fun serialize(): String {
        val sb = StringBuilder()
        sb.append("V1|").append(nextMissionSeq).append('\n')
        for (r in records.values) {
            sb.append("R|")
                .append(esc(r.gameId)).append('|')
                .append(r.playCount).append('|')
                .append(r.bestByDiff[0]).append(',').append(r.bestByDiff[1]).append(',').append(r.bestByDiff[2]).append(',').append(r.bestByDiff[3]).append('|')
                .append(r.currentStreak).append('|')
                .append(r.bestStreak).append('|')
                .append(r.totalPlaySeconds).append('|')
                .append(r.bestMedal).append('|')
                .append(r.lastPlayedAt).append('\n')
        }
        for (s in slots) {
            sb.append("M|")
                .append(esc(s.id)).append('|')
                .append(s.kind).append('|')
                .append(esc(s.title)).append('|')
                .append(s.target).append('|')
                .append(s.progress).append('|')
                .append(s.rewardCoins).append('|')
                .append(if (s.completed) 1 else 0).append('|')
                .append(if (s.claimed) 1 else 0).append('|')
                .append(esc(s.extra)).append('\n')
        }
        return sb.toString()
    }

    @Synchronized
    fun loadSerialized(raw: String?) {
        if (raw.isNullOrBlank()) return
        records.clear()
        slots.clear()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            when (parts[0]) {
                "V1" -> nextMissionSeq = parts.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                "R" -> if (parts.size >= 9) {
                    val gid = unesc(parts[1])
                    val diffs = parts[3].split(',')
                    val best = IntArray(4) { idx -> diffs.getOrNull(idx)?.toIntOrNull() ?: 0 }
                    records[gid] = MutableRecord(
                        gameId = gid,
                        playCount = parts[2].toIntOrNull() ?: 0,
                        bestByDiff = best,
                        currentStreak = parts[4].toIntOrNull() ?: 0,
                        bestStreak = parts[5].toIntOrNull() ?: 0,
                        totalPlaySeconds = parts[6].toLongOrNull() ?: 0L,
                        bestMedal = parts[7].toIntOrNull() ?: 0,
                        lastPlayedAt = parts[8].toLongOrNull() ?: 0L
                    )
                }
                "M" -> if (parts.size >= 10) {
                    slots.add(
                        MissionSlot(
                            id = unesc(parts[1]),
                            kind = parts[2].toIntOrNull() ?: 0,
                            title = unesc(parts[3]),
                            target = (parts[4].toIntOrNull() ?: 1).coerceAtLeast(1),
                            progress = parts[5].toIntOrNull() ?: 0,
                            rewardCoins = parts[6].toIntOrNull() ?: 25,
                            completed = parts[7] == "1",
                            claimed = parts[8] == "1",
                            extra = unesc(parts[9])
                        )
                    )
                }
            }
        }
        ensureThreeMissions()
    }

    private fun persist() {
        onPersist?.invoke(serialize())
    }

    private fun esc(s: String): String =
        s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A").replace("\r", "")

    private fun unesc(s: String): String =
        s.replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")
}

private val BOARD_HINT_IDS = setOf(
    "chess8", "chess3d", "monopoly", "uno", "carrom", "carrom3d",
    "ludo", "ludo3d", "snakes", "snakes3d", "chinese", "dominoes",
    "yahtzee", "backgammon", "gomoku", "sorrychase", "mystery",
    "riskmini", "chess", "checkers", "reversi", "mancala", "battleship", "connectfour"
)

/**
 * Global Air Games per-game stats & rotating Flight Missions manager.
 * Falls back cleanly to in-memory storage when [init] has not been called (e.g. JVM tests).
 */
object GameStats {
    private var prefs: android.content.SharedPreferences? = null

    private val store = StatsStore(
        onPersist = { serialized ->
            prefs?.edit()?.putString("stats_v1", serialized)?.apply()
        },
        onReward = { coins, xp ->
            Progression.awardMissionReward(coins, xp)
        }
    )

    fun init(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences("airgames_stats", Context.MODE_PRIVATE)
        prefs = p
        store.loadSerialized(p.getString("stats_v1", null))
    }

    fun resetForTest(detachPrefs: Boolean = true) {
        if (detachPrefs) prefs = null
        store.reset()
    }

    @JvmOverloads
    fun recordPlayStart(gameId: String, category: String = "") = store.recordPlayStart(gameId, category)

    @JvmOverloads
    fun recordActiveResultIfPending(
        score: Int,
        won: Boolean? = if (score > 0) true else null,
        difficulty: Int = Progression.difficulty
    ): ResultDelta? = store.recordActiveResultIfPending(score, won, difficulty)

    @JvmOverloads
    fun recordResult(
        gameId: String,
        score: Int,
        won: Boolean?,
        durationSec: Long,
        difficulty: Int = Progression.difficulty,
        medalThresholds: IntArray = StatsStore.DEFAULT_MEDALS,
        category: String = ""
    ): ResultDelta = store.recordResult(gameId, score, won, durationSec, difficulty, medalThresholds, category)

    fun onGameFinished(
        gameId: String,
        category: String,
        score: Int,
        won: Boolean?,
        difficulty: Int = Progression.difficulty
    ): List<String> = store.onGameFinished(gameId, category, score, won, difficulty)

    fun get(gameId: String): GameRecord = store.get(gameId)

    fun recentlyPlayed(limit: Int = 6): List<GameRecord> = store.recentlyPlayed(limit)

    fun totalFlightSeconds(): Long = store.totalFlightSeconds()

    fun activeMissions(): List<FlightMission> = store.activeMissions()

    fun claimMission(id: String): FlightMission? = store.claimMission(id)
}
