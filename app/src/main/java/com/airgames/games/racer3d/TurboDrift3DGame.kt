// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.racer3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.engine3d.Mesh3D
import com.airgames.engine3d.MeshBuilder
import com.airgames.engine3d.Shader3D
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.SurfaceTextures
import com.airgames.net.Session
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Nitro Highway 3D — Traffic Rider / Asphalt inspired high-speed 3D highway racer!
 * Features textured TEX_ASPHALT sunset highway, contact shadows, oncoming 2x lanes,
 * Nitro Warp FOV surge + smash-through, near-miss spark combos, Police Chase mode,
 * and persistent Coin Garage upgrades.
 */
class TurboDrift3DGame(app: AppView, session: Session) : Game3D(app, session) {
    companion object {
        val INFO = GameInfo(
            id = "racer3d",
            name = "Nitro Highway 3D",
            tagline = "Asphalt nitro warp, oncoming & police chase",
            color = 0xFFE63946.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> TurboDrift3DGame(app, session) }

        private const val LANES = 4
        private const val LANE_W = 2.45f
        private const val ROAD_SEGS = 12
        private const val ROAD_SEG_LEN = 14f
        private const val TRAFFIC = 16
        private const val COPS = 2
        private const val LAMPS = 10
        private const val PILLARS = 24
        private const val MAX_GARAGE_LEVEL = 5

        private const val KEY_ENGINE = "nitro_engine"
        private const val KEY_TANK = "nitro_tank"
        private const val KEY_HANDLING = "nitro_handling"

        // Traffic kinds
        private const val KIND_SEDAN = 0
        private const val KIND_MUSCLE = 1
        private const val KIND_TRUCK = 2
        private const val KIND_ROADBLOCK = 3
        private const val KIND_COP_PARKED = 4

        private val COMBO_LABELS = Array(11) { c ->
            if (c <= 1) "NEAR MISS!" else "NEAR MISS x$c!"
        }
        private val ONCOMING_COMBO_LABELS = Array(11) { c ->
            "2x ONCOMING x${c.coerceIn(1, 10) * 2}!"
        }
        private val DIFF_BADGES = arrayOf("EASY", "NORMAL", "HARD", "INSANE")

        /**
         * Pure-Kotlin combo & oncoming multiplier helper (1..10x normal, doubled in oncoming lanes).
         */
        @JvmStatic
        fun nearMissMultiplier(combo: Int, oncoming: Boolean): Int {
            val base = combo.coerceIn(1, 10)
            return if (oncoming) base * 2 else base
        }

        /**
         * Pure-Kotlin garage engine speed bonus (+6% top speed/acceleration per level, levels 0..5).
         */
        @JvmStatic
        fun garageSpeedBonus(level: Int): Float {
            return level.coerceIn(0, MAX_GARAGE_LEVEL) * 0.06f
        }

        @JvmStatic
        fun upgradeCost(currentLevel: Int): Int {
            return 25 * (currentLevel.coerceIn(0, MAX_GARAGE_LEVEL - 1) + 1)
        }
    }

    // Sunset synthwave-asphalt atmosphere
    override val skyR = 0.21f
    override val skyG = 0.07f
    override val skyB = 0.19f
    override val fogDensity = 0.0105f
    override val musicMood: SoundEngine.Mood = SoundEngine.Mood.ACTION

    private var playerCarMesh: Mesh3D? = null
    private var trafficCarMesh: Mesh3D? = null
    private var boxMesh: Mesh3D? = null
    private var sunMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = maxOf(
        prefs.getInt("racer3d_best", 0),
        GameStats.get(INFO.id).bestScore
    )
    @Volatile private var state = 0 // 0=menu, 1=playing, 2=gameover
    @Volatile private var score = 0f
    @Volatile private var speed = 30f
    @Volatile private var nearMissBanner = 0f
    @Volatile private var lastNearMissMult = 1
    @Volatile private var combo = 0
    @Volatile private var bestRunCombo = 0
    @Volatile private var comboTimer = 0f
    @Volatile private var nitroCharge = 35f
    @Volatile private var nitroTimer = 0f
    @Volatile private var nitroDurationTotal = 3.2f
    @Volatile private var nitroActive = false
    @Volatile private var inOncomingLane = false
    @Volatile private var policeChaseEnabled = false
    @Volatile private var smashes = 0
    @Volatile private var nearMisses = 0
    @Volatile private var bonusCoinsEarned = 0
    @Volatile private var distanceMeters = 0f
    @Volatile private var lastResultNewBest = false

    private var carX = 1.225f
    private var targetX = 1.225f
    private var tilt = 0f
    private var roadZ = 0f
    private var roadTileZ = 0f
    private var lastTouchX = 0f
    private var steerPointerId = -1
    private var dragging = false
    private var lastHud = 0L
    private var runStartMs = 0L
    private var runsStarted = 0

    // Garage levels cached for zero-alloc frame loop
    private var engineLvl = 0
    private var tankLvl = 0
    private var handlingLvl = 0

    // Traffic pool
    private val trActive = BooleanArray(TRAFFIC)
    private val trX = FloatArray(TRAFFIC)
    private val trZ = FloatArray(TRAFFIC)
    private val trSpeed = FloatArray(TRAFFIC)
    private val trCol = IntArray(TRAFFIC)
    private val trLane = IntArray(TRAFFIC)
    private val trKind = IntArray(TRAFFIC)
    private val trPassed = BooleanArray(TRAFFIC)
    private var spawnTimer = 0f
    private var roadblockTimer = 14f

    // Police pursuit cruisers
    private val copActive = BooleanArray(COPS)
    private val copX = FloatArray(COPS)
    private val copTargetX = FloatArray(COPS)
    private val copZ = FloatArray(COPS)
    private val copSpeed = FloatArray(COPS)
    private val copPassed = BooleanArray(COPS)
    private val copPhase = FloatArray(COPS)
    private var copSpawnTimer = 5f
    private var sirenPhase = 0f

    // Sunset skyline pillars
    private val pilX = FloatArray(PILLARS)
    private val pilZ = FloatArray(PILLARS)
    private val pilH = FloatArray(PILLARS)
    private val pilW = FloatArray(PILLARS)
    private val pilCol = IntArray(PILLARS)
    private val pilGlow = IntArray(PILLARS)

    // Pre-allocated lane occupancy scratchpad (zero allocation during spawn)
    private val laneBlocked = BooleanArray(LANES)

    private val palette = intArrayOf(
        0xFF00B4D8.toInt(),
        0xFFFFBE0B.toInt(),
        0xFF8338EC.toInt(),
        0xFF2EB872.toInt(),
        0xFFF77F00.toInt(),
        0xFFFB5607.toInt()
    )
    private val pillarBodyPalette = intArrayOf(
        0xFF1B1233.toInt(),
        0xFF24143E.toInt(),
        0xFF2A1845.toInt(),
        0xFF171838.toInt()
    )
    private val pillarGlowPalette = intArrayOf(
        0xFFFF9F1C.toInt(),
        0xFFFF4D6D.toInt(),
        0xFFFF006E.toInt(),
        0xFF00F5D4.toInt()
    )

    // Pre-allocated JuiceKit floating text pool + thread-safe lock
    private val floatingText = FloatingTextPool(24)
    private val fxLock = Any()

    // Cached HUD strings & rects (zero allocations in draw())
    private val hudBarBg = RectF()
    private val hudBarFill = RectF()
    private val oncomingPill = RectF()
    private val chaseBadgeRect = RectF()
    private val cardRect = RectF()

    private var cachedScoreVal = -1
    private var cachedScoreStr = "0"
    private var cachedKmhVal = -1
    private var cachedKmhStr = "0 km/h"
    private var cachedComboVal = -1
    private var cachedComboMult = -1
    private var cachedComboStr = ""
    private var cachedNitroVal = -1
    private var cachedNitroActive = false
    private var cachedNitroStr = "NITRO 35%"
    private var cachedBestVal = -1
    private var cachedBestStr = "BEST 0"
    private var cachedCoinsVal = -1
    private var cachedCoinsStr = "🪙 100"
    private var cachedDiffVal = -1
    private var cachedDiffStr = "DIFF: NORMAL"
    @Volatile private var cachedEndScore = -1
    @Volatile private var cachedEndScoreStr = "SCORE: 0"
    @Volatile private var cachedEndStatsHash = -1
    @Volatile private var cachedEndStatsStr = ""
    @Volatile private var cachedEndBestVal = -1
    @Volatile private var cachedEndBestIsNew = false
    @Volatile private var cachedEndBestStr = "BEST: 0"

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("NITRO DRIVE", 0xFFE63946.toInt(), "Drag to steer · oncoming 2×") { startGame() }
    private val policeBtn = Button("POLICE CHASE: OFF", Ui.CARD2, "Sirens, roadblocks & +25% coins") {
        togglePoliceChase()
    }
    private val diffBtn = Button("NORMAL", Progression.diffColor, "Difficulty") {
        Progression.cycleDifficulty()
        syncMenuButtons()
        app.invalidate()
    }
    private val engBtn = Button("ENGINE", 0xFF3A5A98.toInt(), "LV 0/5 · 25🪙") {
        buyUpgrade(KEY_ENGINE)
    }
    private val tankBtn = Button("NITRO TANK", 0xFF0077B6.toInt(), "LV 0/5 · 25🪙") {
        buyUpgrade(KEY_TANK)
    }
    private val handBtn = Button("HANDLING", 0xFF6A4C93.toInt(), "LV 0/5 · 25🪙") {
        buyUpgrade(KEY_HANDLING)
    }
    private val nitroBtn = Button("NITRO", 0xFF00B4D8.toInt(), "WARP") {
        activateNitro()
    }
    private val retryBtn = Button("RACE AGAIN", 0xFFE63946.toInt()) { startGame() }
    private val touchSet = ButtonSet()

    init {
        initScenery()
        refreshGarageLevels()
        syncMenuButtons()
    }

    private fun initScenery() {
        for (i in 0 until PILLARS) {
            val side = if (i % 2 == 0) -1f else 1f
            pilX[i] = side * (9.2f + Random.nextFloat() * 11f)
            pilZ[i] = -i * 6.5f
            pilH[i] = 10f + Random.nextFloat() * 26f
            pilW[i] = 2.6f + Random.nextFloat() * 3.2f
            pilCol[i] = pillarBodyPalette[Random.nextInt(pillarBodyPalette.size)]
            pilGlow[i] = pillarGlowPalette[Random.nextInt(pillarGlowPalette.size)]
        }
    }

    private fun refreshGarageLevels() {
        engineLvl = Progression.getUpgradeLevel(KEY_ENGINE).coerceIn(0, MAX_GARAGE_LEVEL)
        tankLvl = Progression.getUpgradeLevel(KEY_TANK).coerceIn(0, MAX_GARAGE_LEVEL)
        handlingLvl = Progression.getUpgradeLevel(KEY_HANDLING).coerceIn(0, MAX_GARAGE_LEVEL)
    }

    private fun buyUpgrade(key: String) {
        val cur = Progression.getUpgradeLevel(key).coerceIn(0, MAX_GARAGE_LEVEL)
        if (cur >= MAX_GARAGE_LEVEL) {
            SoundEngine.tap()
            return
        }
        val cost = upgradeCost(cur)
        if (Progression.upgradeItem(key, MAX_GARAGE_LEVEL, cost)) {
            refreshGarageLevels()
            SoundEngine.clink()
            SoundEngine.coin(cur + 1)
            SoundEngine.haptic(app, heavy = false)
            syncMenuButtons()
            app.invalidate()
        } else {
            SoundEngine.hit()
            SoundEngine.haptic(app, heavy = false)
        }
    }

    private fun togglePoliceChase() {
        policeChaseEnabled = !policeChaseEnabled
        SoundEngine.click()
        SoundEngine.haptic(app, heavy = false)
        syncMenuButtons()
        app.invalidate()
    }

    private fun syncMenuButtons() {
        refreshGarageLevels()
        policeBtn.label = if (policeChaseEnabled) "POLICE CHASE: ON" else "POLICE CHASE: OFF"
        policeBtn.color = if (policeChaseEnabled) 0xFFD90429.toInt() else Ui.CARD2
        policeBtn.sub = if (policeChaseEnabled) "Sirens & roadblocks (+25%🪙)" else "Tap for pursuit & roadblocks"

        diffBtn.label = Progression.diffName
        diffBtn.color = Progression.diffColor
        diffBtn.sub = "Difficulty"

        syncUpgradeButton(engBtn, "ENGINE", engineLvl, 0xFF3A5A98.toInt())
        syncUpgradeButton(tankBtn, "NITRO", tankLvl, 0xFF0077B6.toInt())
        syncUpgradeButton(handBtn, "GRIP", handlingLvl, 0xFF6A4C93.toInt())
    }

    private fun syncUpgradeButton(btn: Button, title: String, lvl: Int, activeCol: Int) {
        if (lvl >= MAX_GARAGE_LEVEL) {
            btn.label = "$title MAX"
            btn.sub = "LV 5/5"
            btn.color = Ui.GOOD
            btn.enabled = false
        } else {
            val cost = upgradeCost(lvl)
            val affordable = Progression.coins >= cost
            btn.label = "$title +${lvl + 1}"
            btn.sub = "LV $lvl/5 · $cost🪙"
            btn.color = activeCol
            btn.enabled = affordable
        }
    }

    override fun onGlInit() {
        playerCarMesh = MeshBuilder().car(1f, 0.22f, 0.34f).build()
        trafficCarMesh = MeshBuilder().car(1f, 1f, 1f).build()
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
        sunMesh = MeshBuilder().sphere(1f, 16, 22, 1f, 1f, 1f).build()
    }

    private fun startGame() {
        refreshGarageLevels()
        if (runsStarted > 0 || GameStats.get(INFO.id).playCount == 0) {
            GameStats.recordPlayStart(INFO.id, INFO.category)
        }
        runsStarted++
        runStartMs = System.currentTimeMillis()

        score = 0f
        distanceMeters = 0f
        val speedBonus = 1f + garageSpeedBonus(engineLvl)
        speed = 30f * Progression.speedMult * speedBonus
        carX = 0.5f * LANE_W
        targetX = carX
        tilt = 0f
        nearMissBanner = 0f
        lastNearMissMult = 1
        combo = 0
        bestRunCombo = 0
        comboTimer = 0f
        nitroCharge = (35f + tankLvl * 10f).coerceAtMost(100f)
        nitroTimer = 0f
        nitroDurationTotal = 3.2f + tankLvl * 0.55f
        nitroActive = false
        inOncomingLane = false
        smashes = 0
        nearMisses = 0
        bonusCoinsEarned = 0
        lastResultNewBest = false
        spawnTimer = 0f
        roadblockTimer = (14f - Progression.difficulty * 1.6f).coerceAtLeast(8f)
        copSpawnTimer = (6.5f - Progression.difficulty * 0.9f).coerceAtLeast(3.5f)
        steerPointerId = -1
        dragging = false

        hitStop.reset()
        cameraRig.reset()
        synchronized(fxLock) { floatingText.clear() }

        for (i in 0 until TRAFFIC) trActive[i] = false
        for (i in 0 until COPS) copActive[i] = false
        for (k in 0 until 6) spawnTrafficWave(-40f - k * 21f)

        state = 1
        SoundEngine.setMood(if (policeChaseEnabled) SoundEngine.Mood.TENSE else SoundEngine.Mood.ACTION)
        SoundEngine.setIntensity(if (policeChaseEnabled) 0.72f else 0.55f)
        SoundEngine.boost()
        app.postInvalidate()
    }

    private fun activateNitro() {
        if (state != 1 || nitroActive || nitroCharge < 100f) return
        nitroActive = true
        nitroDurationTotal = 3.2f + tankLvl * 0.55f
        nitroTimer = nitroDurationTotal
        cameraRig.zoomPunch(-10f)
        shake(0.65f)
        SoundEngine.boost()
        SoundEngine.haptic(app, heavy = true)
        spawnPopup(carX, "NITRO WARP!", 0xFF00E5FF.toInt(), 1.35f, 0.95f)
        app.postInvalidate()
    }

    private fun spawnPopup(worldX: Float, label: String, color: Int, scale: Float = 1f, duration: Float = 0.85f) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val sx = (w * 0.5f + worldX * (w * 0.055f)).coerceIn(w * 0.16f, w * 0.84f)
        val sy = h * 0.42f
        synchronized(fxLock) {
            floatingText.spawn(sx, sy, label, color, scale, duration)
        }
    }

    private fun spawnTrafficWave(zPos: Float) {
        for (l in 0 until LANES) laneBlocked[l] = false
        var blockedCount = 0
        for (j in 0 until TRAFFIC) {
            if (trActive[j] && abs(trZ[j] - zPos) < 13f) {
                val l = trLane[j]
                if (l in 0 until LANES && !laneBlocked[l]) {
                    laneBlocked[l] = true
                    blockedCount++
                }
            }
        }
        if (blockedCount >= LANES - 1) return

        val i = trActive.indexOfFirst { !it }
        if (i < 0) return

        val oncomingBias = 0.42f + Progression.difficulty * 0.06f
        val wantOncoming = Random.nextFloat() < oncomingBias
        var lane = if (wantOncoming) Random.nextInt(0, 2) else Random.nextInt(2, LANES)
        if (laneBlocked[lane]) {
            var found = -1
            for (offset in 1 until LANES) {
                val cand = (lane + offset) % LANES
                if (!laneBlocked[cand]) { found = cand; break }
            }
            if (found < 0) return
            lane = found
        }

        trActive[i] = true
        trLane[i] = lane
        trX[i] = (lane - 1.5f) * LANE_W
        trZ[i] = zPos
        val r = Random.nextFloat()
        trKind[i] = when {
            r < 0.55f -> KIND_SEDAN
            r < 0.84f -> KIND_MUSCLE
            else -> KIND_TRUCK
        }
        val diffBoost = Progression.difficulty * 2.5f
        trSpeed[i] = if (lane < 2) {
            // Oncoming traffic rushes toward the player
            14f + Random.nextFloat() * 10f + diffBoost
        } else {
            10f + Random.nextFloat() * 9f + diffBoost * 0.4f
        }
        trCol[i] = palette[Random.nextInt(palette.size)]
        trPassed[i] = false
    }

    private fun spawnRoadblock() {
        // Defer if regular traffic is already in the far spawn band so we never create an unfair 4-lane wall
        for (j in 0 until TRAFFIC) {
            if (trActive[j] && trZ[j] < -94f) {
                roadblockTimer = 0.4f
                return
            }
        }

        // Leave 2 open lanes so roadblocks are always fair and thrilling to thread!
        val openA = Random.nextInt(LANES)
        var openB = Random.nextInt(LANES)
        if (openB == openA) openB = (openA + 1) % LANES

        var placedCop = false
        for (lane in 0 until LANES) {
            if (lane == openA || lane == openB) continue
            val i = trActive.indexOfFirst { !it }
            if (i < 0) break
            trActive[i] = true
            trLane[i] = lane
            trX[i] = (lane - 1.5f) * LANE_W
            trZ[i] = -116f
            trSpeed[i] = 0f // stationary police roadblock
            if (!placedCop) {
                trKind[i] = KIND_COP_PARKED
                trCol[i] = 0xFF1B263B.toInt()
                placedCop = true
            } else {
                trKind[i] = KIND_ROADBLOCK
                trCol[i] = 0xFFFF3D00.toInt()
            }
            trPassed[i] = false
        }
        spawnTimer = maxOf(spawnTimer, 0.9f)
        SoundEngine.hit()
        spawnPopup(0f, "ROADBLOCK AHEAD!", 0xFFFF4D6D.toInt(), 1.15f, 0.95f)
    }

    private fun spawnPursuitCop() {
        val i = copActive.indexOfFirst { !it }
        if (i < 0) return
        copActive[i] = true
        // Enter from behind in a safe adjacent lane so it never blind-sides unfairly
        val safeLane = if (carX < 0f) Random.nextInt(2, LANES) else Random.nextInt(0, 2)
        val startX = (safeLane - 1.5f) * LANE_W
        copX[i] = startX
        copTargetX[i] = startX
        copZ[i] = 11.5f
        copSpeed[i] = speed + 16f
        copPassed[i] = false
        copPhase[i] = Random.nextFloat() * 6.28f
        SoundEngine.laser()
        spawnPopup(startX, "POLICE PURSUIT!", 0xFFFF2A5F.toInt(), 1.15f, 0.9f)
    }

    private fun smashObstacle(worldX: Float, worldZ: Float) {
        smashes++
        val mult = nearMissMultiplier(combo.coerceAtLeast(1), worldX < -0.15f)
        score += 75f * mult
        bonusCoinsEarned += 2
        hitStop.trigger(0.055f)
        shake(0.58f)
        particles.burst(worldX, 0.9f, worldZ, 0xFF00E5FF.toInt(), 24, 11f, 0.30f)
        SoundEngine.explode()
        SoundEngine.clink()
        SoundEngine.haptic(app, heavy = true)
        spawnPopup(worldX, "SMASH!", 0xFF00E5FF.toInt(), 1.28f, 0.85f)
    }

    private fun triggerNearMiss(worldX: Float, oncoming: Boolean) {
        nearMisses++
        combo = (combo + 1).coerceAtMost(10)
        if (combo > bestRunCombo) bestRunCombo = combo
        comboTimer = 3.2f
        Progression.recordCombo(combo)

        val mult = nearMissMultiplier(combo, oncoming)
        score += 25f * mult
        lastNearMissMult = mult
        nearMissBanner = 0.85f

        if (!nitroActive) {
            val fill = 32f + tankLvl * 4f + if (oncoming) 8f else 0f
            nitroCharge = (nitroCharge + fill).coerceAtMost(100f)
        }

        val sparkX = (carX + worldX) * 0.5f
        particles.burst(sparkX, 0.65f, 0.65f, 0xFFFFD166.toInt(), 14, 7.5f, 0.20f)
        hitStop.trigger(0.036f)
        SoundEngine.clink()
        if (combo >= 3 || nitroCharge >= 100f) {
            SoundEngine.boost()
        } else {
            SoundEngine.coin(combo)
        }
        SoundEngine.haptic(app, heavy = false)

        val label = if (oncoming) ONCOMING_COMBO_LABELS[combo] else COMBO_LABELS[combo]
        val col = if (oncoming) 0xFFFF9F1C.toInt() else 0xFFFFD166.toInt()
        spawnPopup(carX, label, col, 1.0f + combo * 0.04f, 0.80f)
    }

    private fun endGame() {
        nitroActive = false
        steerPointerId = -1
        dragging = false
        shake(1.2f)
        hitStop.trigger(0.085f)
        particles.burst(carX, 0.85f, 0f, 0xFFFF4D6D.toInt(), 32, 11.5f, 0.34f)
        SoundEngine.explode()
        SoundEngine.lose()
        SoundEngine.setMood(SoundEngine.Mood.ACTION)
        SoundEngine.setIntensity(0.45f)
        SoundEngine.haptic(app, heavy = true)

        val s = score.toInt()
        val chaseBonus = if (policeChaseEnabled) (s / 35).coerceAtMost(25) + 5 else 0
        val totalBonusCoins = bonusCoinsEarned + chaseBonus
        val durationSec = ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L)

        val delta = GameStats.recordResult(
            gameId = INFO.id,
            score = s,
            won = s >= 350,
            durationSec = durationSec,
            difficulty = Progression.difficulty,
            category = INFO.category
        )
        Progression.awardGame(s, bonusCoins = totalBonusCoins)

        lastResultNewBest = delta.isNewBest || s > bestScore
        if (s > bestScore) {
            bestScore = s
            prefs.edit().putInt("racer3d_best", bestScore).apply()
        }

        // Pre-populate STATE_OVER HUD strings before volatile publish of state = 2
        cachedEndScore = s
        cachedEndScoreStr = "SCORE: $s"
        cachedEndStatsHash = nearMisses * 10000 + smashes * 100 + bestRunCombo
        cachedEndStatsStr = "Near-Miss $nearMisses · Smash $smashes · Max x$bestRunCombo"
        cachedEndBestVal = bestScore
        cachedEndBestIsNew = lastResultNewBest
        cachedEndBestStr = if (lastResultNewBest) "NEW BEST: $bestScore!" else "BEST: $bestScore"

        state = 2
        post(0L) {
            if (!destroyed) {
                syncMenuButtons()
                app.invalidate()
            }
        }
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val pCar = playerCarMesh ?: return
        val tCar = trafficCarMesh ?: return
        val box = boxMesh ?: return
        val sun = sunMesh ?: return

        if (dt > 0f) {
            sirenPhase += dt * 16f
            if (nearMissBanner > 0f) nearMissBanner = (nearMissBanner - dt).coerceAtLeast(0f)
            synchronized(fxLock) { floatingText.update(dt) }

            if (state == 1) {
                val dm = Progression.speedMult
                val speedBonus = 1f + garageSpeedBonus(engineLvl)
                val baseCap = 74f * speedBonus * (0.85f + 0.15f * dm)
                val baseSpeed = ((30f + score * 0.014f) * dm * speedBonus).coerceAtMost(baseCap)

                if (nitroActive) {
                    nitroTimer -= dt
                    nitroCharge = ((nitroTimer / nitroDurationTotal) * 100f).coerceIn(0f, 100f)
                    if (nitroTimer <= 0f) {
                        nitroActive = false
                        nitroCharge = 0f
                    }
                    speed = baseSpeed * 1.48f
                    targetFov = 78f + ((speed - 40f) * 0.18f).coerceIn(0f, 12f)
                    // Blue flame exhaust burst
                    particles.burst(carX - 0.36f, 0.32f, 1.38f, 0xFF00E5FF.toInt(), 2, 4.5f, 0.22f)
                    particles.burst(carX + 0.36f, 0.32f, 1.38f, 0xFF4F8CFF.toInt(), 2, 4.5f, 0.22f)
                } else {
                    speed = baseSpeed
                    targetFov = 62f + ((speed - 28f) * 0.38f).coerceIn(0f, 16f)
                }

                if (combo > 0) {
                    comboTimer -= dt
                    if (comboTimer <= 0f) combo = 0
                }

                val dz = speed * dt
                distanceMeters += dz
                inOncomingLane = carX < -0.15f
                val distMult = if (inOncomingLane) 2f else 1f
                score += dz * 0.45f * distMult

                // Passive oncoming thrill charge
                if (inOncomingLane && !nitroActive && nitroCharge < 100f) {
                    nitroCharge = (nitroCharge + dt * (5.5f + tankLvl * 1.2f)).coerceAtMost(100f)
                }

                roadZ = (roadZ + dz) % 8f
                roadTileZ = (roadTileZ + dz) % ROAD_SEG_LEN

                val prevX = carX
                val steerRate = 12f + handlingLvl * 2.2f
                carX += (targetX - carX) * (dt * steerRate).coerceAtMost(1f)
                tilt = ((carX - prevX) / dt) * -1.4f

                SoundEngine.setIntensity((0.45f + (speed - 28f) / 70f + if (nitroActive) 0.25f else 0f).coerceIn(0.35f, 1f))

                // Spawn regular traffic
                spawnTimer -= dt
                if (spawnTimer <= 0f) {
                    spawnTrafficWave(-115f)
                    val diffFactor = Progression.difficulty * 0.06f
                    spawnTimer = (0.92f - speed * 0.0068f - diffFactor).coerceAtLeast(0.28f)
                }

                // Police Chase mode: roadblocks & pursuit cruisers
                if (policeChaseEnabled) {
                    roadblockTimer -= dt
                    if (roadblockTimer <= 0f) {
                        spawnRoadblock()
                        roadblockTimer = (16f - Progression.difficulty * 1.8f).coerceAtLeast(9.5f)
                    }
                    copSpawnTimer -= dt
                    if (copSpawnTimer <= 0f) {
                        spawnPursuitCop()
                        copSpawnTimer = (9.5f - Progression.difficulty * 1.2f).coerceAtLeast(5.0f)
                    }
                }

                // Update traffic & roadblocks
                val nearWindow = 2.28f + handlingLvl * 0.12f
                for (i in 0 until TRAFFIC) {
                    if (!trActive[i]) continue
                    val kind = trKind[i]
                    val relDz = when {
                        kind == KIND_ROADBLOCK || kind == KIND_COP_PARKED -> speed * dt
                        trLane[i] < 2 -> (speed + trSpeed[i]) * dt
                        else -> (speed - trSpeed[i]) * dt
                    }
                    trZ[i] += relDz
                    if (trZ[i] > 15f) {
                        trActive[i] = false
                        continue
                    }

                    val dx = abs(carX - trX[i])
                    val dzAbs = abs(trZ[i])
                    val halfW = if (kind == KIND_TRUCK) 1.28f else 1.20f
                    val halfZ = when (kind) {
                        KIND_TRUCK -> 2.75f
                        KIND_ROADBLOCK -> 1.05f
                        else -> 2.25f
                    }

                    if (dx < halfW && dzAbs < halfZ) {
                        if (nitroActive) {
                            trActive[i] = false
                            smashObstacle(trX[i], trZ[i])
                        } else {
                            endGame()
                            break
                        }
                    } else if (!trPassed[i] && trZ[i] > 2.25f && dx < nearWindow && kind != KIND_ROADBLOCK) {
                        trPassed[i] = true
                        triggerNearMiss(trX[i], trLane[i] < 2 || inOncomingLane)
                    }
                }

                // Update police pursuit cruisers
                if (state == 1) {
                    for (i in 0 until COPS) {
                        if (!copActive[i]) continue
                        copPhase[i] += dt * 2.2f
                        // Pull ahead from behind, hold menacingly in front while weaving, then drop back
                        if (copZ[i] > -13f && copSpeed[i] > speed) {
                            copZ[i] += (speed - copSpeed[i]) * dt
                            if (copZ[i] <= -13f) copSpeed[i] = speed - 4f
                        } else {
                            copTargetX[i] = carX.coerceIn(-3.65f, 3.65f)
                            copX[i] += (copTargetX[i] - copX[i]) * (dt * (1.8f + Progression.difficulty * 0.45f)).coerceAtMost(1f)
                            copZ[i] += (speed - copSpeed[i]) * dt
                        }
                        if (copZ[i] > 16f || copZ[i] < -130f) {
                            copActive[i] = false
                            continue
                        }

                        val dx = abs(carX - copX[i])
                        val dzAbs = abs(copZ[i])
                        if (dx < 1.24f && dzAbs < 2.28f) {
                            if (nitroActive) {
                                copActive[i] = false
                                smashObstacle(copX[i], copZ[i])
                            } else {
                                endGame()
                                break
                            }
                        } else if (!copPassed[i] && copSpeed[i] <= speed && copZ[i] > 2.25f && dx < nearWindow) {
                            copPassed[i] = true
                            triggerNearMiss(copX[i], inOncomingLane)
                        }
                    }
                }
            } else {
                // Attract / wreck idle scroll
                val idleSpeed = if (state == 0) 16f else 6f
                roadZ = (roadZ + idleSpeed * dt) % 8f
                roadTileZ = (roadTileZ + idleSpeed * dt) % ROAD_SEG_LEN
                tilt = if (state == 0) sin(elapsedTime * 1.4f) * 3.2f else 0f
                targetFov = 62f
            }

            // Scroll sunset skyline pillars
            val scDz = (if (state == 1) speed else if (state == 0) 16f else 4f) * dt
            for (i in 0 until PILLARS) {
                pilZ[i] += scDz
                if (pilZ[i] > 16f) pilZ[i] -= PILLARS * 6.5f
            }
        }

        // Camera & lighting
        val camX = carX * 0.55f + shakeOffsetX()
        val camY = 4.35f + shakeOffsetY()
        val camZ = 8.2f
        mat.setCamera(camX, camY, camZ, carX * 0.40f, 0.85f, -22f)
        shader.setCameraPos(camX, camY, camZ)
        shader.setLight(-0.25f, 0.72f, -0.65f)

        // Glowing synthwave sunset orb & scanline bands on the horizon
        mat.draw(shader, sun, 0f, 16f, -155f, 26f, 26f, 4f, tintHex = 0xFFFF9F1C.toInt(), emissive = 1.0f)
        mat.draw(shader, box, 0f, 10f, -150f, 44f, 1.3f, 1f, tintHex = 0xFF351133.toInt(), emissive = 0.2f)
        mat.draw(shader, box, 0f, 14f, -150f, 48f, 1.0f, 1f, tintHex = 0xFF351133.toInt(), emissive = 0.2f)

        // Textured TEX_ASPHALT scrolling highway segments
        val roadW = LANES * LANE_W + 2.2f
        val asphaltTex = textureId(SurfaceTextures.TEX_ASPHALT)
        for (s in 0 until ROAD_SEGS) {
            val z = 14f - s * ROAD_SEG_LEN + roadTileZ
            mat.draw(
                shader, box, 0f, -0.5f, z, roadW, 1f, ROAD_SEG_LEN + 0.08f,
                tintHex = 0xFFE6E4F2.toInt(), texId = asphaltTex, uvScale = 2.0f
            )
        }

        // Highway shoulders & glowing sunset guardrails
        val railX = LANES * LANE_W * 0.5f + 0.85f
        mat.draw(shader, box, -railX - 1.2f, -0.45f, -55f, 2.2f, 0.9f, 160f, tintHex = 0xFF1D132B.toInt())
        mat.draw(shader, box, railX + 1.2f, -0.45f, -55f, 2.2f, 0.9f, 160f, tintHex = 0xFF1D132B.toInt())
        mat.draw(shader, box, -railX, 0.45f, -55f, 0.36f, 0.72f, 160f, tintHex = 0xFFFF2A5F.toInt(), emissive = 0.65f)
        mat.draw(shader, box, railX, 0.45f, -55f, 0.36f, 0.72f, 160f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.65f)

        // Center double amber divider separating oncoming lanes (left 2) from normal lanes (right 2)
        mat.draw(shader, box, -0.13f, 0.015f, -55f, 0.11f, 0.04f, 160f, tintHex = 0xFFFFB703.toInt(), emissive = 0.72f)
        mat.draw(shader, box, 0.13f, 0.015f, -55f, 0.11f, 0.04f, 160f, tintHex = 0xFFFFB703.toInt(), emissive = 0.72f)

        // Outer lane dashed markings
        for (s in 0 until 20) {
            val z = 12f - s * 8f + roadZ
            mat.draw(shader, box, -LANE_W, 0.012f, z, 0.14f, 0.03f, 3.6f, tintHex = 0xFFFFD166.toInt(), emissive = 0.45f)
            mat.draw(shader, box, LANE_W, 0.012f, z, 0.14f, 0.03f, 3.6f, tintHex = 0xFFE9ECEF.toInt(), emissive = 0.38f)
        }

        // Sunset skyline pillars with glowing tops & accent strips
        for (i in 0 until PILLARS) {
            val px = pilX[i]
            val pz = pilZ[i]
            val ph = pilH[i]
            val pw = pilW[i]
            mat.draw(shader, box, px, ph * 0.5f - 0.5f, pz, pw, ph, pw, tintHex = pilCol[i])
            mat.draw(shader, box, px, ph - 0.25f, pz, pw + 0.18f, 0.35f, pw + 0.18f, tintHex = pilGlow[i], emissive = 0.88f)
        }

        // Highway overhead neon gantries
        for (l in 0 until LAMPS) {
            val z = 10f - l * 16f + (roadZ * 2f) % 16f
            mat.draw(shader, box, -railX - 0.6f, 2.9f, z, 0.24f, 5.8f, 0.24f, tintHex = 0xFF392B58.toInt())
            mat.draw(shader, box, railX + 0.6f, 2.9f, z, 0.24f, 5.8f, 0.24f, tintHex = 0xFF392B58.toInt())
            val archCol = if (l % 2 == 0) 0xFFFF9F1C.toInt() else 0xFFFF2A5F.toInt()
            mat.draw(shader, box, 0f, 5.8f, z, railX * 2f + 1.5f, 0.16f, 0.22f, tintHex = archCol, emissive = 0.85f)
        }

        // Contact shadows (shadowMesh) beneath traffic, police, and player car
        val sh = shadowMesh
        if (sh != null) {
            for (i in 0 until TRAFFIC) {
                if (!trActive[i]) continue
                if (trKind[i] == KIND_ROADBLOCK) continue
                val rad = if (trKind[i] == KIND_TRUCK) 1.95f else 1.55f
                mat.drawContactShadow(shader, sh, trX[i], 0f, trZ[i], radius = rad, alpha = 0.54f)
            }
            for (i in 0 until COPS) {
                if (!copActive[i]) continue
                mat.drawContactShadow(shader, sh, copX[i], 0f, copZ[i], radius = 1.65f, alpha = 0.58f)
            }
            mat.drawContactShadow(shader, sh, carX, 0f, 0f, radius = 1.68f, alpha = 0.62f)
        }

        // Flashing siren polarity
        val sirenRedBright = sin(sirenPhase) >= 0f
        val redEmissive = if (sirenRedBright) 1.0f else 0.18f
        val blueEmissive = if (sirenRedBright) 0.18f else 1.0f

        // Traffic cars & roadblocks
        for (i in 0 until TRAFFIC) {
            if (!trActive[i]) continue
            val tx = trX[i]
            val tz = trZ[i]
            when (trKind[i]) {
                KIND_ROADBLOCK -> {
                    mat.draw(shader, box, tx, 0.58f, tz, 2.0f, 0.52f, 0.45f, tintHex = 0xFFFF3D00.toInt(), emissive = 0.72f)
                    mat.draw(shader, box, tx - 0.78f, 0.45f, tz, 0.20f, 0.90f, 0.48f, tintHex = 0xFFFFFFFF.toInt(), emissive = 0.35f)
                    mat.draw(shader, box, tx + 0.78f, 0.45f, tz, 0.20f, 0.90f, 0.48f, tintHex = 0xFFFFFFFF.toInt(), emissive = 0.35f)
                }
                KIND_COP_PARKED -> {
                    mat.draw(shader, tCar, tx, 0f, tz, 1.06f, 1.06f, 1.06f, rotY = 75f, tintHex = 0xFF1D2D44.toInt())
                    mat.draw(shader, box, tx - 0.24f, 1.08f, tz, 0.34f, 0.14f, 0.22f, rotY = 75f, tintHex = 0xFFFF1744.toInt(), emissive = redEmissive)
                    mat.draw(shader, box, tx + 0.24f, 1.08f, tz, 0.34f, 0.14f, 0.22f, rotY = 75f, tintHex = 0xFF00B0FF.toInt(), emissive = blueEmissive)
                }
                KIND_TRUCK -> {
                    val rot = if (trLane[i] < 2) 180f else 0f
                    mat.draw(shader, tCar, tx, 0f, tz, 1.15f, 1.55f, 1.55f, rotY = rot, tintHex = trCol[i])
                    if (rot == 180f) {
                        mat.draw(shader, box, tx - 0.48f, 0.52f, tz + 1.98f, 0.28f, 0.16f, 0.08f, tintHex = 0xFFFFF3B0.toInt(), emissive = 0.95f)
                        mat.draw(shader, box, tx + 0.48f, 0.52f, tz + 1.98f, 0.28f, 0.16f, 0.08f, tintHex = 0xFFFFF3B0.toInt(), emissive = 0.95f)
                    }
                }
                else -> {
                    val isMuscle = trKind[i] == KIND_MUSCLE
                    val sx = if (isMuscle) 1.08f else 1.0f
                    val sy = if (isMuscle) 1.14f else 1.0f
                    val sz = if (isMuscle) 1.08f else 1.0f
                    val rot = if (trLane[i] < 2) 180f else 0f
                    mat.draw(shader, tCar, tx, 0f, tz, sx, sy, sz, rotY = rot, tintHex = trCol[i])
                    if (rot == 180f) {
                        // Bright oncoming headlights facing player
                        mat.draw(shader, box, tx - 0.42f, 0.46f, tz + 1.32f * sz, 0.26f, 0.14f, 0.08f, tintHex = 0xFFFFF3B0.toInt(), emissive = 0.95f)
                        mat.draw(shader, box, tx + 0.42f, 0.46f, tz + 1.32f * sz, 0.26f, 0.14f, 0.08f, tintHex = 0xFFFFF3B0.toInt(), emissive = 0.95f)
                    }
                }
            }
        }

        // Pursuit Police Cruisers
        for (i in 0 until COPS) {
            if (!copActive[i]) continue
            val cx = copX[i]
            val cz = copZ[i]
            mat.draw(shader, tCar, cx, 0f, cz, 1.05f, 1.05f, 1.05f, tintHex = 0xFF1B263B.toInt())
            // White police doors stripe + rooftop red/blue siren lightbar
            mat.draw(shader, box, cx, 0.56f, cz, 1.40f, 0.16f, 0.85f, tintHex = 0xFFFFFFFF.toInt(), emissive = 0.2f)
            mat.draw(shader, box, cx - 0.26f, 1.08f, cz + 0.1f, 0.36f, 0.16f, 0.24f, tintHex = 0xFFFF1744.toInt(), emissive = redEmissive)
            mat.draw(shader, box, cx + 0.26f, 1.08f, cz + 0.1f, 0.36f, 0.16f, 0.24f, tintHex = 0xFF00B0FF.toInt(), emissive = blueEmissive)
        }

        // Player car + Nitro blue flame exhaust
        val playerTint = if (nitroActive) 0xFFB8F8FF.toInt() else 0xFFFFFFFF.toInt()
        val playerEmissive = if (nitroActive) 0.30f else 0f
        mat.draw(shader, pCar, carX, 0f, 0f, 1f, 1f, 1f, rotY = tilt * 1.4f, rotZ = tilt, tintHex = playerTint, emissive = playerEmissive)
        if (nitroActive) {
            val pulse = 0.75f + 0.45f * abs(sin(elapsedTime * 38f))
            mat.draw(shader, box, carX - 0.36f, 0.34f, 1.42f + pulse * 0.25f, 0.22f, 0.20f, 0.85f * pulse, rotZ = tilt, tintHex = 0xFF00E5FF.toInt(), emissive = 1.0f)
            mat.draw(shader, box, carX + 0.36f, 0.34f, 1.42f + pulse * 0.25f, 0.22f, 0.20f, 0.85f * pulse, rotZ = tilt, tintHex = 0xFF4F8CFF.toInt(), emissive = 1.0f)
        }

        val now = System.currentTimeMillis()
        if (now - lastHud > 50) {
            lastHud = now
            app.postInvalidate()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val pad = minOf(Ui.dp(12f), minOf(w, h) * 0.03f)
        val backSize = minOf(Ui.dp(44f), h * 0.11f)
        backBtn.rect.set(pad, pad, pad + backSize, pad + backSize)
        backBtn.textSize = backSize * 0.62f

        val isLandscape = w > h
        val panelW = minOf(w - pad * 2f, if (isLandscape) Ui.dp(500f) else Ui.dp(400f))
        val panelLeft = (w - panelW) * 0.5f
        val gap = minOf(Ui.dp(8f), h * 0.02f)

        // Menu layout (Fold portrait/cover/unfolded/landscape safe)
        val row1H = minOf(Ui.dp(48f), h * 0.11f)
        val row2H = minOf(Ui.dp(56f), h * 0.13f)
        val playH = minOf(Ui.dp(60f), h * 0.14f)
        val totalMenuH = row1H + row2H + playH + gap * 2f
        val desiredTop = if (isLandscape) h * 0.35f else h * 0.48f
        val menuTop = desiredTop.coerceIn(
            backBtn.rect.bottom + gap,
            (h - totalMenuH - pad).coerceAtLeast(pad)
        )

        val diffW = panelW * 0.30f
        val policeW = panelW - diffW - gap
        policeBtn.rect.set(panelLeft, menuTop, panelLeft + policeW, menuTop + row1H)
        policeBtn.textSize = minOf(Ui.dp(15f), policeW * 0.082f, row1H * 0.31f)
        diffBtn.rect.set(panelLeft + policeW + gap, menuTop, panelLeft + panelW, menuTop + row1H)
        diffBtn.textSize = minOf(Ui.dp(15f), diffW * 0.16f, row1H * 0.31f)

        val garTop = policeBtn.rect.bottom + gap
        val colW = (panelW - gap * 2f) / 3f
        val garTs = minOf(Ui.dp(15f), colW * 0.155f, row2H * 0.28f)
        engBtn.rect.set(panelLeft, garTop, panelLeft + colW, garTop + row2H)
        engBtn.textSize = garTs
        tankBtn.rect.set(panelLeft + colW + gap, garTop, panelLeft + colW * 2f + gap, garTop + row2H)
        tankBtn.textSize = garTs
        handBtn.rect.set(panelLeft + (colW + gap) * 2f, garTop, panelLeft + panelW, garTop + row2H)
        handBtn.textSize = garTs

        val playTop = engBtn.rect.bottom + gap
        playBtn.rect.set(panelLeft, playTop, panelLeft + panelW, playTop + playH)
        playBtn.textSize = minOf(Ui.dp(20f), playH * 0.34f)

        // Play HUD: Nitro button + bar bottom-right, Oncoming & Chase badges top-right
        val nw = minOf(Ui.dp(132f), w * 0.34f)
        val nh = minOf(Ui.dp(56f), h * 0.14f)
        nitroBtn.rect.set(w - pad - nw, h - pad - nh, w - pad, h - pad)
        val barH = minOf(Ui.dp(10f), h * 0.025f)
        hudBarBg.set(nitroBtn.rect.left, nitroBtn.rect.top - barH - Ui.dp(6f), nitroBtn.rect.right, nitroBtn.rect.top - Ui.dp(6f))
        hudBarFill.set(hudBarBg)

        val badgeW = minOf(Ui.dp(122f), w * 0.32f)
        val badgeH = minOf(Ui.dp(26f), h * 0.06f)
        oncomingPill.set(w - pad - badgeW, pad, w - pad, pad + badgeH)
        chaseBadgeRect.set(w - pad - badgeW, oncomingPill.bottom + Ui.dp(5f), w - pad, oncomingPill.bottom + Ui.dp(5f) + badgeH)

        // Game Over card centered cleanly within screen bounds
        val cardW = minOf(w - pad * 2f, Ui.dp(380f))
        val cardH = minOf(h - backBtn.rect.bottom - pad * 2f, Ui.dp(310f))
        val cardLeft = (w - cardW) * 0.5f
        val cardTop = ((h - cardH) * 0.5f).coerceAtLeast(backBtn.rect.bottom + gap)
        cardRect.set(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)
        val retryH = minOf(Ui.dp(54f), cardH * 0.24f)
        retryBtn.rect.set(cardLeft + pad, cardRect.bottom - pad - retryH, cardRect.right - pad, cardRect.bottom - pad)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)

        if (state == 1) {
            // Top score & speed (cached strings — zero allocations)
            val sVal = score.toInt()
            if (sVal != cachedScoreVal) {
                cachedScoreVal = sVal
                cachedScoreStr = sVal.toString()
            }
            Ui.textCenter(c, cachedScoreStr, width * 0.5f, Ui.dp(32f), minOf(Ui.dp(30f), height * 0.08f))

            val kmh = (speed * 3.8f).toInt()
            if (kmh != cachedKmhVal) {
                cachedKmhVal = kmh
                cachedKmhStr = "$kmh km/h"
            }
            Ui.textCenter(c, cachedKmhStr, width * 0.5f, Ui.dp(60f), minOf(Ui.dp(14f), height * 0.04f), 0xFF00F5D4.toInt())

            if (combo > 0) {
                val mult = nearMissMultiplier(combo, inOncomingLane)
                if (combo != cachedComboVal || mult != cachedComboMult) {
                    cachedComboVal = combo
                    cachedComboMult = mult
                    cachedComboStr = "COMBO x$combo · ${mult}× PTS"
                }
                Ui.textCenter(c, cachedComboStr, width * 0.5f, Ui.dp(84f), minOf(Ui.dp(14f), height * 0.04f), 0xFFFFD166.toInt())
            } else if (nearMissBanner > 0f) {
                Ui.textCenter(c, "NEAR MISS!", width * 0.5f, Ui.dp(84f), minOf(Ui.dp(16f), height * 0.045f), 0xFFFFD166.toInt())
            }

            // Oncoming 2x & Police Chase badges
            if (inOncomingLane) {
                Ui.roundRect(c, oncomingPill, Ui.dp(10f), 0xCCFF9F1C.toInt())
                Ui.textCenter(c, "ONCOMING 2×", oncomingPill.centerX(), oncomingPill.centerY(), oncomingPill.height() * 0.50f, 0xFF10142C.toInt())
            } else {
                Ui.roundRect(c, oncomingPill, Ui.dp(10f), 0x6612162E.toInt())
                Ui.textCenter(c, "LEFT = 2×", oncomingPill.centerX(), oncomingPill.centerY(), oncomingPill.height() * 0.46f, 0xCCFFD166.toInt(), bold = false)
            }
            if (policeChaseEnabled) {
                Ui.roundRect(c, chaseBadgeRect, Ui.dp(10f), 0xCCD90429.toInt())
                Ui.textCenter(c, "SIREN HEAT", chaseBadgeRect.centerX(), chaseBadgeRect.centerY(), chaseBadgeRect.height() * 0.48f)
            }

            // Nitro Warp bar & button
            val nPct = nitroCharge.toInt().coerceIn(0, 100)
            if (nPct != cachedNitroVal || nitroActive != cachedNitroActive) {
                cachedNitroVal = nPct
                cachedNitroActive = nitroActive
                cachedNitroStr = when {
                    nitroActive -> "WARP!"
                    nPct >= 100 -> "NITRO READY!"
                    else -> "NITRO $nPct%"
                }
            }
            nitroBtn.label = cachedNitroStr
            nitroBtn.enabled = nitroActive || nPct >= 100
            nitroBtn.color = when {
                nitroActive -> 0xFF00E5FF.toInt()
                nPct >= 100 -> 0xFF00B4D8.toInt()
                else -> Ui.CARD
            }
            Ui.roundRect(c, hudBarBg, Ui.dp(5f), 0x9910142C.toInt())
            val fillFrac = (nitroCharge / 100f).coerceIn(0f, 1f)
            if (fillFrac > 0.01f) {
                hudBarFill.set(
                    hudBarBg.left,
                    hudBarBg.top,
                    hudBarBg.left + hudBarBg.width() * fillFrac,
                    hudBarBg.bottom
                )
                val barCol = if (nitroActive || nPct >= 100) 0xFF00E5FF.toInt() else 0xFFFF9F1C.toInt()
                Ui.roundRect(c, hudBarFill, Ui.dp(5f), barCol)
            }
            nitroBtn.draw(c)

            // Floating near-miss / smash popups (zero alloc)
            synchronized(fxLock) {
                floatingText.draw(c, minOf(Ui.dp(22f), height * 0.055f))
            }
        } else if (state == 0) {
            val isLandscape = width > height
            val titleY = if (isLandscape) height * 0.13f else height * 0.18f
            val subY = titleY + minOf(Ui.dp(32f), height * 0.075f)
            val infoY = subY + minOf(Ui.dp(22f), height * 0.055f)

            Ui.textCenter(c, "NITRO HIGHWAY 3D", width * 0.5f, titleY, minOf(Ui.dp(32f), width * 0.075f))

            if (bestScore != cachedBestVal) {
                cachedBestVal = bestScore
                cachedBestStr = "BEST $bestScore"
            }
            if (Progression.coins != cachedCoinsVal) {
                cachedCoinsVal = Progression.coins
                cachedCoinsStr = "🪙 ${Progression.coins}"
            }
            if (Progression.difficulty != cachedDiffVal) {
                cachedDiffVal = Progression.difficulty
                cachedDiffStr = "DIFF: ${DIFF_BADGES[Progression.difficulty.coerceIn(0, 3)]}"
            }

            Ui.textCenter(c, cachedBestStr, width * 0.5f, subY, minOf(Ui.dp(15f), height * 0.042f), 0xFFFFD166.toInt())
            Ui.textCenter(c, cachedCoinsStr, width * 0.34f, infoY, minOf(Ui.dp(14f), height * 0.04f), 0xFF00F5D4.toInt())
            Ui.textCenter(c, cachedDiffStr, width * 0.66f, infoY, minOf(Ui.dp(14f), height * 0.04f), Progression.diffColor)

            policeBtn.draw(c)
            diffBtn.draw(c)
            engBtn.draw(c)
            tankBtn.draw(c)
            handBtn.draw(c)
            playBtn.draw(c)
        } else {
            Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
            val s = score.toInt()
            if (s != cachedEndScore) {
                cachedEndScore = s
                cachedEndScoreStr = "SCORE: $s"
            }
            val statsHash = nearMisses * 10000 + smashes * 100 + bestRunCombo
            if (statsHash != cachedEndStatsHash) {
                cachedEndStatsHash = statsHash
                cachedEndStatsStr = "Near-Miss $nearMisses · Smash $smashes · Max x$bestRunCombo"
            }
            if (bestScore != cachedEndBestVal || lastResultNewBest != cachedEndBestIsNew) {
                cachedEndBestVal = bestScore
                cachedEndBestIsNew = lastResultNewBest
                cachedEndBestStr = if (lastResultNewBest) "NEW BEST: $bestScore!" else "BEST: $bestScore"
            }

            val ch = cardRect.height()
            Ui.textCenter(c, "WRECKED!", cardRect.centerX(), cardRect.top + ch * 0.16f, minOf(Ui.dp(26f), ch * 0.12f), 0xFFFF4D6D.toInt())
            Ui.textCenter(c, cachedEndScoreStr, cardRect.centerX(), cardRect.top + ch * 0.35f, minOf(Ui.dp(22f), ch * 0.10f))
            Ui.textCenter(c, cachedEndStatsStr, cardRect.centerX(), cardRect.top + ch * 0.50f, minOf(Ui.dp(13f), ch * 0.065f), Ui.MUTED, bold = false)
            Ui.textCenter(c, cachedEndBestStr, cardRect.centerX(), cardRect.top + ch * 0.64f, minOf(Ui.dp(16f), ch * 0.08f), 0xFFFFD166.toInt())
            retryBtn.draw(c)
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        // Multi-touch support: allow tapping Nitro with second thumb while steering
        if (state == 1 && e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val idx = e.actionIndex
            val px = e.getX(idx)
            val py = e.getY(idx)
            if (nitroBtn.visible && nitroBtn.enabled && nitroBtn.rect.contains(px, py)) {
                activateNitro()
                return true
            }
        }

        touchSet.items.clear()
        touchSet.items.add(backBtn)
        when (state) {
            0 -> {
                touchSet.items.add(policeBtn)
                touchSet.items.add(diffBtn)
                touchSet.items.add(engBtn)
                touchSet.items.add(tankBtn)
                touchSet.items.add(handBtn)
                touchSet.items.add(playBtn)
            }
            1 -> touchSet.items.add(nitroBtn)
            else -> touchSet.items.add(retryBtn)
        }
        if (touchSet.onTouch(e, app)) return true

        if (state == 1) {
            val steerScale = (1f + handlingLvl * 0.08f) * (12.5f / minOf(width, height).coerceAtLeast(320).toFloat())
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    steerPointerId = e.getPointerId(0)
                    lastTouchX = e.x
                    dragging = true
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    val idx = if (steerPointerId >= 0) e.findPointerIndex(steerPointerId) else 0
                    if (idx >= 0) {
                        val x = e.getX(idx)
                        val dx = x - lastTouchX
                        lastTouchX = x
                        targetX = (targetX + dx * steerScale).coerceIn(-3.95f, 3.95f)
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val idx = e.actionIndex
                    if (e.getPointerId(idx) == steerPointerId) {
                        dragging = false
                        steerPointerId = -1
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    steerPointerId = -1
                }
            }
        }
        return true
    }
}
