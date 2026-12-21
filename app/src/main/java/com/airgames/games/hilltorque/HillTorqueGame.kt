// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.hilltorque

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.juice.CameraRig
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.HitStop
import com.airgames.juice.SpringValue
import com.airgames.net.Session
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Hill Torque — 2D spring-suspension physics hill crawler with air-flip combos,
 * fuel management, 4 selectable stages, and a persistent Coin Garage with
 * 5 upgradeable parts & 4 unlockable vehicles.
 */
class HillTorqueGame(app: AppView, session: Session) : Game(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "hilltorque",
            name = "Hill Torque",
            tagline = "Spring-suspension climb & coin garage",
            color = 0xFF2EB872.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "Action"
        ) { a, s -> HillTorqueGame(a, s) }

        // Stages
        const val STAGE_COUNTRY = 0
        const val STAGE_DESERT = 1
        const val STAGE_MOON = 2
        const val STAGE_BRIDGE = 3
        const val STAGE_COUNT = 4

        // Vehicles
        const val VEHICLE_BUGGY = 0
        const val VEHICLE_MONSTER = 1
        const val VEHICLE_MOON_ROVER = 2
        const val VEHICLE_TURBO_RALLY = 3
        const val VEHICLE_COUNT = 4

        // Persistent Garage Keys (Progression.upgradeItem)
        const val MAX_UPGRADE_LEVEL = 5
        const val UPG_ENGINE = "ht_engine"
        const val UPG_SUSPENSION = "ht_suspension"
        const val UPG_TIRES = "ht_tires"
        const val UPG_AWD = "ht_awd"
        const val UPG_BOOST = "ht_boost"

        val PART_KEYS = arrayOf(UPG_ENGINE, UPG_SUSPENSION, UPG_TIRES, UPG_AWD, UPG_BOOST)
        val PART_LABELS = arrayOf("Engine", "Susp.", "Tires", "AWD", "Boost")

        private const val STATE_MENU = 0
        private const val STATE_PLAYING = 1
        private const val STATE_CRASHING = 2
        private const val STATE_GAMEOVER = 3

        private const val ITEM_POOL_SIZE = 48
        private const val PARTICLE_POOL_SIZE = 72

        private const val ITEM_NONE = 0
        private const val ITEM_COIN_5 = 1
        private const val ITEM_COIN_25 = 2
        private const val ITEM_COIN_100 = 3
        private const val ITEM_FUEL = 4

        private const val PARTICLE_DUST = 0
        private const val PARTICLE_SPARK = 1
        private const val PARTICLE_FLAME = 2
        private const val PARTICLE_SMOKE = 3

        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val RAD_TO_DEG = (180.0 / PI).toFloat()

        private val MEDAL_THRESHOLDS = intArrayOf(150, 450, 950, 1800)

        /** Gravity acceleration in m/s^2 for each selectable stage. */
        fun stageGravity(stage: Int): Float = when (stage) {
            STAGE_MOON -> 2.75f
            STAGE_DESERT -> 9.45f
            STAGE_BRIDGE -> 10.10f
            else -> 9.81f
        }

        fun stageName(stage: Int): String = when (stage) {
            STAGE_DESERT -> "Desert"
            STAGE_MOON -> "Moon"
            STAGE_BRIDGE -> "Bridges"
            else -> "Country"
        }

        fun vehicleName(vehicle: Int): String = when (vehicle) {
            VEHICLE_MONSTER -> "Monster 4x4"
            VEHICLE_MOON_ROVER -> "Moon Rover"
            VEHICLE_TURBO_RALLY -> "Turbo Rally"
            else -> "Buggy"
        }

        /** Coin cost to upgrade a part from [level] to [level + 1]. */
        fun upgradeCost(level: Int): Int {
            val l = level.coerceAtLeast(0)
            return 45 + l * 50 + l * l * 25
        }

        fun vehicleCost(vehicle: Int): Int = when (vehicle) {
            VEHICLE_MONSTER -> 250
            VEHICLE_MOON_ROVER -> 450
            VEHICLE_TURBO_RALLY -> 750
            else -> 0
        }

        private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        /** Returns true when [x] lies on a bridge span in [STAGE_BRIDGE]. */
        fun isBridgeSpan(stage: Int, x: Float): Boolean {
            if (stage != STAGE_BRIDGE || x < 12f) return false
            val segLen = 34f
            val local = ((x - 2f) % segLen + segLen) % segLen
            return local in 10f..26f
        }

        /**
         * Continuous procedural terrain elevation (meters, +Y is up) at world coordinate [x].
         * Pure Kotlin & deterministic for JVM testing.
         */
        fun terrainHeightAt(stage: Int, x: Float): Float {
            if (!x.isFinite()) return 0f
            if (x < -8f) {
                val back = -8f - x
                return back * 0.65f
            }
            if (x <= 2f) return 0f

            val intro = smoothstep(2f, 15f, x)
            val dist = x - 2f
            val prog = 1f + min(dist / 680f, 1.35f)

            val h = when (stage) {
                STAGE_DESERT -> {
                    // Sweeping dunes with smooth rounded crests and long valleys
                    val wave1 = sin(dist * 0.095f) * 1.85f
                    val s2 = sin(dist * 0.19f + 0.6f)
                    val crest = sqrt(s2 * s2 + 0.06f) * 1.55f - 0.38f
                    val macro = sin(dist * 0.036f) * 2.5f
                    val climb = dist * 0.015f
                    (wave1 + crest + macro) * prog + climb
                }
                STAGE_MOON -> {
                    // Crater bowls with raised rims & dramatic low-G ramps
                    val macro = sin(dist * 0.052f) * 2.6f
                    val craterPeriod = 22f
                    val phase = ((dist % craterPeriod) / craterPeriod) * 2f - 1f
                    val craterDip = -2.35f * exp(-phase * phase * 6.5f)
                    val craterRim = 0.85f * exp(-(abs(phase) - 0.72f).let { it * it } * 18f)
                    val ripple = sin(dist * 0.27f) * 0.45f
                    (macro + craterDip + craterRim + ripple) * prog + dist * 0.012f
                }
                STAGE_BRIDGE -> {
                    // Piecewise steep approach ramps + arched suspension bridge decks + canyon drops
                    val segLen = 34f
                    val idx = floor((x - 2f) / segLen).toInt().coerceAtLeast(0)
                    val local = (x - 2f) - idx * segLen
                    val baseElevation = idx * 1.35f + sin(idx * 1.3f) * 1.8f
                    val nextElevation = (idx + 1) * 1.35f + sin((idx + 1) * 1.3f) * 1.8f

                    val segH = when {
                        local < 10f -> {
                            // Steep earth ramp up to bridge pier (bump tapers cleanly to 0 at local = 0 and 10)
                            val t = smoothstep(0f, 10f, local)
                            val rampPeak = baseElevation + 2.4f + (idx % 3) * 0.85f
                            baseElevation + (rampPeak - baseElevation) * t + sin(local * PI.toFloat() * 0.1f) * 0.10f
                        }
                        local < 26f -> {
                            // Arched suspension bridge span
                            val t = (local - 10f) / 16f
                            val startY = baseElevation + 2.4f + (idx % 3) * 0.85f
                            val endY = nextElevation + 1.1f
                            val arch = sin(t * PI.toFloat()) * 0.85f
                            startY + (endY - startY) * t + arch
                        }
                        else -> {
                            // Exit descent to next canyon floor
                            val t = smoothstep(26f, 34f, local)
                            val fromY = nextElevation + 1.1f
                            fromY + (nextElevation - fromY) * t
                        }
                    }
                    segH
                }
                else -> {
                    // Countryside rolling hills with progressive climb
                    val rolling = sin(dist * 0.125f) * 1.45f +
                        sin(dist * 0.27f + 0.8f) * 0.62f +
                        sin(dist * 0.048f) * 2.25f
                    val climb = dist * 0.018f
                    rolling * prog + climb
                }
            }
            return h * intro
        }

        /** Central-difference terrain slope dy/dx at world [x]. */
        fun terrainSlopeAt(stage: Int, x: Float): Float {
            if (!x.isFinite()) return 0f
            val eps = 0.08f
            val slope = (terrainHeightAt(stage, x + eps) - terrainHeightAt(stage, x - eps)) / (2f * eps)
            return if (slope.isFinite()) slope else 0f
        }
    }

    private data class VehicleSpec(
        val name: String,
        val mass: Float,
        val wheelBaseHalf: Float,
        val wheelR: Float,
        val restLen: Float,
        val maxTravel: Float,
        val baseTorque: Float,
        val baseSpringK: Float,
        val baseDamp: Float,
        val baseGrip: Float,
        val airTorque: Float,
        val maxSpeed: Float,
        val headY: Float,
        val bodyColor: Int,
        val accentColor: Int
    )

    private val vehicleSpecs = arrayOf(
        VehicleSpec(
            name = "Buggy",
            mass = 1.00f,
            wheelBaseHalf = 1.18f,
            wheelR = 0.40f,
            restLen = 0.56f,
            maxTravel = 0.38f,
            baseTorque = 19.5f,
            baseSpringK = 54f,
            baseDamp = 7.4f,
            baseGrip = 1.05f,
            airTorque = 7.4f,
            maxSpeed = 24f,
            headY = 1.02f,
            bodyColor = 0xFF2EB872.toInt(),
            accentColor = 0xFFFFD166.toInt()
        ),
        VehicleSpec(
            name = "Monster 4x4",
            mass = 1.32f,
            wheelBaseHalf = 1.34f,
            wheelR = 0.56f,
            restLen = 0.72f,
            maxTravel = 0.52f,
            baseTorque = 26.0f,
            baseSpringK = 72f,
            baseDamp = 9.2f,
            baseGrip = 1.32f,
            airTorque = 6.3f,
            maxSpeed = 23f,
            headY = 1.24f,
            bodyColor = 0xFFFF5C8A.toInt(),
            accentColor = 0xFF00F5D4.toInt()
        ),
        VehicleSpec(
            name = "Moon Rover",
            mass = 0.86f,
            wheelBaseHalf = 1.28f,
            wheelR = 0.44f,
            restLen = 0.62f,
            maxTravel = 0.46f,
            baseTorque = 20.5f,
            baseSpringK = 48f,
            baseDamp = 6.6f,
            baseGrip = 1.26f,
            airTorque = 8.6f,
            maxSpeed = 25f,
            headY = 1.06f,
            bodyColor = 0xFF4F8CFF.toInt(),
            accentColor = 0xFFFFD166.toInt()
        ),
        VehicleSpec(
            name = "Turbo Rally",
            mass = 1.04f,
            wheelBaseHalf = 1.30f,
            wheelR = 0.39f,
            restLen = 0.50f,
            maxTravel = 0.35f,
            baseTorque = 29.0f,
            baseSpringK = 64f,
            baseDamp = 8.6f,
            baseGrip = 1.36f,
            airTorque = 7.9f,
            maxSpeed = 30f,
            headY = 0.96f,
            bodyColor = 0xFFFF9F1C.toInt(),
            accentColor = 0xFFFFFFFF.toInt()
        )
    )

    // --- Game & Selection State ---
    private var state = STATE_MENU
    private var selectedStage = STAGE_COUNTRY
    private var selectedVehicle = VEHICLE_BUGGY
    private val bestMetersByStage = IntArray(STAGE_COUNT)

    // --- Vehicle Physics State (world meters, +Y up) ---
    private var carX = 0f
    private var carY = 0.9f
    private var carVx = 0f
    private var carVy = 0f
    private var carAngle = 0f
    private var carOmega = 0f

    private val wheelComp = FloatArray(2)
    private val wheelGrounded = BooleanArray(2)
    private val wheelWorldX = FloatArray(2)
    private val wheelWorldY = FloatArray(2)
    private val wheelRot = FloatArray(2)

    // --- Gameplay Metrics & Combos ---
    private var fuel = 100f
    private var maxDistance = 0f
    private var runCoins = 0
    private var trickBonus = 0
    private var flipCombo = 0
    private var airTime = 0f
    private var airRotAccum = 0f
    private var wasAirborne = false
    private var runTimeSec = 0f
    private var stallTimer = 0f
    private var crashTimer = 0f
    private var crashReason = ""
    private var enginePulseTimer = 0f
    private var dustTimer = 0f
    private var lastMilestone = 0
    private var nextSpawnX = 16f
    private var nextFuelX = 95f
    private var lastRunScore = 0
    private var lastRunNewBest = false
    private var hasPlayedOnce = false

    // --- Input State ---
    private var gasPressed = false
    private var brakePressed = false

    // --- Camera & Juice ---
    private val cameraRig = CameraRig(baseFov = 60f, maxOffset = 0.9f, maxRotDeg = 3.6f)
    private val hitStop = HitStop()
    private val floatingText = FloatingTextPool(32)
    private val rpmGauge = SpringValue(0f, stiffness = 190f, damping = 16f)
    private val fuelGauge = SpringValue(1f, stiffness = 140f, damping = 15f)
    private val gasPedalSpring = SpringValue(0f, stiffness = 340f, damping = 22f)
    private val brakePedalSpring = SpringValue(0f, stiffness = 340f, damping = 22f)
    private val coinPopSpring = SpringValue(1f, stiffness = 280f, damping = 16f)

    private var camWorldX = 2f
    private var camWorldY = 1.5f
    private var pixelsPerMeter = 28f
    private var previewTime = 0f

    // --- Pre-allocated Object Pools (Collectibles & Particles) ---
    private val itemActive = BooleanArray(ITEM_POOL_SIZE)
    private val itemType = IntArray(ITEM_POOL_SIZE)
    private val itemX = FloatArray(ITEM_POOL_SIZE)
    private val itemY = FloatArray(ITEM_POOL_SIZE)
    private val itemBob = FloatArray(ITEM_POOL_SIZE)

    private val partActive = BooleanArray(PARTICLE_POOL_SIZE)
    private val partType = IntArray(PARTICLE_POOL_SIZE)
    private val partX = FloatArray(PARTICLE_POOL_SIZE)
    private val partY = FloatArray(PARTICLE_POOL_SIZE)
    private val partVx = FloatArray(PARTICLE_POOL_SIZE)
    private val partVy = FloatArray(PARTICLE_POOL_SIZE)
    private val partSize = FloatArray(PARTICLE_POOL_SIZE)
    private val partLife = FloatArray(PARTICLE_POOL_SIZE)
    private val partMaxLife = FloatArray(PARTICLE_POOL_SIZE)
    private val partColor = IntArray(PARTICLE_POOL_SIZE)
    private var partPtr = 0

    // --- UI & Buttons (Zero allocation in draw) ---
    private val menuButtons = ButtonSet()
    private val gameOverButtons = ButtonSet()

    private val btnBack = Button("‹", Ui.CARD2) { handleBackAction() }
    private val btnDiff = Button("NORMAL", Ui.ACCENT) {
        Progression.cycleDifficulty()
        syncDiffButton()
        app.invalidate()
    }
    private val btnDrive = Button("DRIVE!", Ui.GOOD) { startRun() }
    private val btnRetry = Button("DRIVE AGAIN", Ui.GOOD) { startRun() }
    private val btnGarage = Button("GARAGE", Ui.ACCENT) {
        state = STATE_MENU
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        app.invalidate()
    }

    private val stageRects = Array(STAGE_COUNT) { RectF() }
    private val vehicleRects = Array(VEHICLE_COUNT) { RectF() }
    private val partRects = Array(PART_KEYS.size) { RectF() }

    private val pedalLeftRect = RectF()
    private val pedalRightRect = RectF()
    private val hudBackRect = RectF()
    private val fuelBarRect = RectF()
    private val cardRect = RectF()
    private val tmpRect = RectF()
    private val tmpRect2 = RectF()

    // --- Pre-allocated Paints, Paths & Cached Shaders ---
    private val pSky = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pHill1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pHill2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pGroundFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pGroundCrust = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val pBridge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pBridgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val pBody = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pBodyStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pTire = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pSpring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pItem = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pParticle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pGaugeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    private val pathTerrain = Path()
    private val pathCrust = Path()
    private val pathHill1 = Path()
    private val pathHill2 = Path()
    private val pathSpring = Path()
    private val pathChassis = Path()

    private val skyShaders = arrayOfNulls<Shader>(STAGE_COUNT)
    private val groundShaders = arrayOfNulls<Shader>(STAGE_COUNT)
    private var shaderH = 0

    // Cached HUD strings to eliminate per-frame string allocations in draw()
    private var cachedDistInt = -1
    private var cachedDistStr = "0m"
    private var cachedRunCoinsInt = -1
    private var cachedRunCoinsStr = "0"
    private var cachedTotalCoinsInt = -1
    private var cachedTotalCoinsStr = "100"
    private var cachedBestInt = -1
    private var cachedBestStage = -1
    private var cachedBestStr = "BEST 0m"
    private var cachedSpeedInt = -1
    private var cachedSpeedStr = "0"
    private val milestoneLabels = Array(100) { "${(it + 1) * 50}m" }
    private var isCompactLayout = false
    private var isWideLayout = false

    init {
        loadLocalState()
        syncDiffButton()

        menuButtons.add(btnBack)
        menuButtons.add(btnDiff)
        menuButtons.add(btnDrive)

        gameOverButtons.add(btnRetry)
        gameOverButtons.add(btnGarage)
        gameOverButtons.add(btnBack)

        SoundEngine.setMood(SoundEngine.Mood.MENU)
    }

    private fun loadLocalState() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_hilltorque", Context.MODE_PRIVATE)
            selectedStage = prefs.getInt("stage", STAGE_COUNTRY).coerceIn(0, STAGE_COUNT - 1)
            selectedVehicle = prefs.getInt("vehicle", VEHICLE_BUGGY).coerceIn(0, VEHICLE_COUNT - 1)
            if (!isVehicleUnlocked(selectedVehicle)) selectedVehicle = VEHICLE_BUGGY
            for (s in 0 until STAGE_COUNT) {
                bestMetersByStage[s] = prefs.getInt("best_stage_$s", 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun saveSelection() {
        try {
            val prefs = app.context.getSharedPreferences("airgames_hilltorque", Context.MODE_PRIVATE)
            prefs.edit()
                .putInt("stage", selectedStage)
                .putInt("vehicle", selectedVehicle)
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun saveStageBest(stage: Int, meters: Int) {
        if (meters > bestMetersByStage[stage]) {
            bestMetersByStage[stage] = meters
            try {
                val prefs = app.context.getSharedPreferences("airgames_hilltorque", Context.MODE_PRIVATE)
                prefs.edit().putInt("best_stage_$stage", meters).apply()
            } catch (_: Exception) {
            }
        }
    }

    private fun isVehicleUnlocked(idx: Int): Boolean {
        if (idx == VEHICLE_BUGGY) return true
        return Progression.getUpgradeLevel("ht_veh_$idx") >= 1
    }

    private fun unlockVehicle(idx: Int): Boolean {
        if (isVehicleUnlocked(idx)) return true
        val cost = vehicleCost(idx)
        return Progression.upgradeItem("ht_veh_$idx", 1, cost)
    }

    private fun partLevel(key: String): Int = Progression.getUpgradeLevel(key).coerceIn(0, MAX_UPGRADE_LEVEL)

    private fun syncDiffButton() {
        btnDiff.label = Progression.diffName
        btnDiff.color = Progression.diffColor
    }

    private fun rebuildShaders(h: Float) {
        if (h <= 0f) return
        shaderH = h.toInt()
        // Country
        skyShaders[STAGE_COUNTRY] = LinearGradient(0f, 0f, 0f, h * 0.78f, 0xFF0E2A47.toInt(), 0xFF28587B.toInt(), Shader.TileMode.CLAMP)
        groundShaders[STAGE_COUNTRY] = LinearGradient(0f, h * 0.35f, 0f, h, 0xFF4A3525.toInt(), 0xFF231710.toInt(), Shader.TileMode.CLAMP)
        // Desert
        skyShaders[STAGE_DESERT] = LinearGradient(0f, 0f, 0f, h * 0.78f, 0xFF461F2D.toInt(), 0xFFD4743B.toInt(), Shader.TileMode.CLAMP)
        groundShaders[STAGE_DESERT] = LinearGradient(0f, h * 0.35f, 0f, h, 0xFFB87638.toInt(), 0xFF5D3418.toInt(), Shader.TileMode.CLAMP)
        // Moon
        skyShaders[STAGE_MOON] = LinearGradient(0f, 0f, 0f, h * 0.78f, 0xFF050714.toInt(), 0xFF141B38.toInt(), Shader.TileMode.CLAMP)
        groundShaders[STAGE_MOON] = LinearGradient(0f, h * 0.35f, 0f, h, 0xFF565E73.toInt(), 0xFF262B3A.toInt(), Shader.TileMode.CLAMP)
        // Bridges
        skyShaders[STAGE_BRIDGE] = LinearGradient(0f, 0f, 0f, h * 0.78f, 0xFF101936.toInt(), 0xFF29436E.toInt(), Shader.TileMode.CLAMP)
        groundShaders[STAGE_BRIDGE] = LinearGradient(0f, h * 0.35f, 0f, h, 0xFF3E4A59.toInt(), 0xFF19202B.toInt(), Shader.TileMode.CLAMP)
    }

    override fun layout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()
        isCompactLayout = wf < Ui.dp(420f) || hf < Ui.dp(520f)

        if (shaderH != h) rebuildShaders(hf)

        // Base world scale adapts to fold/unfold/portrait/landscape
        pixelsPerMeter = min(wf / 15.5f, hf / 11.2f).coerceIn(Ui.dp(20f), Ui.dp(46f))

        val pad = Ui.dp(12f)
        val topBtnH = Ui.dp(40f)
        btnBack.rect.set(pad, pad, pad + Ui.dp(42f), pad + topBtnH)
        btnBack.textSize = Ui.dp(24f)

        hudBackRect.set(pad, pad, pad + Ui.dp(42f), pad + topBtnH)

        val diffW = Ui.dp(92f)
        btnDiff.rect.set(wf - pad - diffW, pad, wf - pad, pad + topBtnH)
        btnDiff.textSize = Ui.dp(12f)

        // Menu Garage & Stage layout (responsive portrait vs wide/unfolded vs short landscape)
        val wide = wf > hf * 1.15f && wf >= Ui.dp(520f)
        isWideLayout = wide
        val driveH = min(Ui.dp(52f), (hf * 0.14f).coerceAtLeast(Ui.dp(36f)))
        val driveW = min(wf - pad * 2f, if (wide) Ui.dp(320f) else Ui.dp(360f))
        btnDrive.rect.set(wf / 2f - driveW / 2f, hf - pad - driveH, wf / 2f + driveW / 2f, hf - pad)
        btnDrive.textSize = min(Ui.dp(20f), driveH * 0.44f)

        val contentTop = pad + topBtnH + Ui.dp(8f)
        val contentBottom = (btnDrive.rect.top - Ui.dp(8f)).coerceAtLeast(contentTop + Ui.dp(1f))
        val availH = contentBottom - contentTop

        if (wide) {
            // Left column: Stage selector + Live Vehicle Preview
            val leftW = wf * 0.44f - pad * 1.5f
            val stageH = min(Ui.dp(42f), availH * 0.20f)
            val stageGap = Ui.dp(6f)
            val stageTileW = (leftW - stageGap * (STAGE_COUNT - 1)) / STAGE_COUNT
            for (i in 0 until STAGE_COUNT) {
                val sx = pad + i * (stageTileW + stageGap)
                stageRects[i].set(sx, contentTop, sx + stageTileW, contentTop + stageH)
            }

            // Right column: Vehicles (2x2) & 5 Upgrade parts — budgeted to never exceed contentBottom
            val rightX = pad + leftW + pad
            val rightW = wf - rightX - pad
            val vehGap = min(Ui.dp(8f), availH * 0.035f)
            val partGapTop = min(Ui.dp(10f), availH * 0.045f)
            val vehBudget = availH * 0.54f
            val vehH = ((vehBudget - vehGap * 2f) / 2f).coerceIn(Ui.dp(28f), Ui.dp(64f))
            val vehW = (rightW - vehGap) / 2f
            for (i in 0 until VEHICLE_COUNT) {
                val col = i % 2
                val row = i / 2
                val vx = rightX + col * (vehW + vehGap)
                val vy = contentTop + row * (vehH + vehGap)
                vehicleRects[i].set(vx, vy, vx + vehW, vy + vehH)
            }

            val partsTop = contentTop + (vehH + vehGap) * 2f + partGapTop
            val partsAvailH = (contentBottom - partsTop).coerceAtLeast(0f)
            val partW = (rightW - vehGap * 4f) / 5f
            val partH = min(partsAvailH, Ui.dp(92f))
            for (i in PART_KEYS.indices) {
                val px = rightX + i * (partW + vehGap)
                partRects[i].set(px, partsTop, px + partW, partsTop + partH)
            }
        } else {
            // Portrait / Narrow Fold Cover Screen / Compact short screen
            val gap = min(Ui.dp(8f), availH * 0.025f)
            val stageGap = Ui.dp(6f)
            val stageTileW = (wf - pad * 2f - stageGap * (STAGE_COUNT - 1)) / STAGE_COUNT
            var stageH = min(Ui.dp(40f), availH * 0.13f)
            var vehH = min(Ui.dp(56f), availH * 0.15f)
            var partH = min(Ui.dp(86f), availH * 0.22f)
            val minPreviewH = Ui.dp(44f)
            val fixedNeeded = stageH + vehH * 2f + partH + gap * 4f
            if (fixedNeeded + minPreviewH > availH) {
                val scaleDown = ((availH - minPreviewH) / fixedNeeded).coerceIn(0.45f, 1f)
                stageH *= scaleDown
                vehH *= scaleDown
                partH *= scaleDown
            }
            val previewH = (availH - (stageH + vehH * 2f + partH + gap * 4f)).coerceAtLeast(Ui.dp(32f))

            for (i in 0 until STAGE_COUNT) {
                val sx = pad + i * (stageTileW + stageGap)
                stageRects[i].set(sx, contentTop, sx + stageTileW, contentTop + stageH)
            }

            val vehTop = contentTop + stageH + gap + previewH + gap
            val vehGap = min(Ui.dp(6f), gap)
            val vehW = (wf - pad * 2f - vehGap) / 2f
            for (i in 0 until VEHICLE_COUNT) {
                val col = i % 2
                val row = i / 2
                val vx = pad + col * (vehW + vehGap)
                val vy = vehTop + row * (vehH + vehGap)
                vehicleRects[i].set(vx, vy, vx + vehW, vy + vehH)
            }

            val partsTop = vehTop + (vehH + vehGap) * 2f + gap
            val partsAvailH = (contentBottom - partsTop).coerceAtLeast(0f)
            val clampedPartH = min(partH, partsAvailH)
            val partGap = Ui.dp(5f)
            val partW = (wf - pad * 2f - partGap * 4f) / 5f
            for (i in PART_KEYS.indices) {
                val px = pad + i * (partW + partGap)
                partRects[i].set(px, partsTop, px + partW, partsTop + clampedPartH)
            }
        }

        // Playing Pedals (bottom left & right)
        val pedalW = min(wf * 0.27f, Ui.dp(146f))
        val pedalH = min(hf * 0.18f, Ui.dp(96f))
        val pedalBottom = hf - Ui.dp(14f)
        pedalLeftRect.set(Ui.dp(14f), pedalBottom - pedalH, Ui.dp(14f) + pedalW, pedalBottom)
        pedalRightRect.set(wf - Ui.dp(14f) - pedalW, pedalBottom - pedalH, wf - Ui.dp(14f), pedalBottom)

        // Game Over buttons
        val cardW = min(wf * 0.88f, Ui.dp(360f))
        val cardH = min(hf * 0.72f, Ui.dp(350f))
        cardRect.set(wf / 2f - cardW / 2f, hf / 2f - cardH / 2f, wf / 2f + cardW / 2f, hf / 2f + cardH / 2f)
        val goBtnH = Ui.dp(48f)
        val goBtnGap = Ui.dp(10f)
        val goHalfW = (cardW - Ui.dp(44f) - goBtnGap) / 2f
        btnRetry.rect.set(cardRect.left + Ui.dp(22f), cardRect.bottom - Ui.dp(20f) - goBtnH, cardRect.left + Ui.dp(22f) + goHalfW, cardRect.bottom - Ui.dp(20f))
        btnGarage.rect.set(btnRetry.rect.right + goBtnGap, btnRetry.rect.top, cardRect.right - Ui.dp(22f), btnRetry.rect.bottom)
        btnRetry.textSize = Ui.dp(15f)
        btnGarage.textSize = Ui.dp(15f)

        startLoop()
    }

    private fun startRun() {
        val spec = vehicleSpecs[selectedVehicle]
        state = STATE_PLAYING
        carX = 0f
        carY = terrainHeightAt(selectedStage, 0f) + spec.restLen + spec.wheelR + 0.08f
        carVx = 0f
        carVy = 0f
        carAngle = 0f
        carOmega = 0f
        wheelComp[0] = 0f; wheelComp[1] = 0f
        wheelGrounded[0] = false; wheelGrounded[1] = false
        wheelRot[0] = 0f; wheelRot[1] = 0f

        fuel = 100f
        maxDistance = 0f
        runCoins = 0
        trickBonus = 0
        flipCombo = 0
        airTime = 0f
        airRotAccum = 0f
        wasAirborne = false
        runTimeSec = 0f
        stallTimer = 0f
        crashTimer = 0f
        crashReason = ""
        enginePulseTimer = 0f
        dustTimer = 0f
        lastMilestone = 0
        nextSpawnX = 16f
        nextFuelX = 95f
        lastRunScore = 0
        lastRunNewBest = false

        gasPressed = false
        brakePressed = false

        camWorldX = carX + 2.8f
        camWorldY = carY + 0.4f

        cameraRig.reset()
        hitStop.reset()
        floatingText.clear()
        rpmGauge.snap(0f)
        fuelGauge.snap(1f)
        gasPedalSpring.snap(0f)
        brakePedalSpring.snap(0f)
        coinPopSpring.snap(1f)

        for (i in 0 until ITEM_POOL_SIZE) itemActive[i] = false
        for (i in 0 until PARTICLE_POOL_SIZE) partActive[i] = false

        spawnCollectiblesAhead()
        if (hasPlayedOnce) {
            GameStats.recordPlayStart(INFO.id, INFO.category)
        }
        hasPlayedOnce = true
        SoundEngine.setMood(SoundEngine.Mood.ACTION)
        SoundEngine.setIntensity(0.45f)
        app.invalidate()
    }

    private fun handleBackAction() {
        when (state) {
            STATE_PLAYING, STATE_CRASHING -> {
                val distMeters = maxDistance.toInt()
                if (distMeters >= 5 || runCoins > 0) {
                    finalizeRun(won = false, silentExit = true)
                }
                state = STATE_MENU
                gasPressed = false
                brakePressed = false
                SoundEngine.setMood(SoundEngine.Mood.MENU)
                app.invalidate()
            }
            STATE_GAMEOVER -> {
                state = STATE_MENU
                SoundEngine.setMood(SoundEngine.Mood.MENU)
                app.invalidate()
            }
            else -> app.back()
        }
    }

    override fun onBack(): Boolean {
        if (state != STATE_MENU) {
            handleBackAction()
            return true
        }
        return false
    }

    override fun update(dt: Float) {
        val cdt = dt.coerceIn(0f, 0.05f)
        previewTime += cdt

        cameraRig.update(cdt)
        floatingText.update(cdt)
        rpmGauge.update(cdt)
        fuelGauge.update(cdt)
        gasPedalSpring.update(cdt)
        brakePedalSpring.update(cdt)
        coinPopSpring.update(cdt)
        updateParticles(cdt)

        if (state == STATE_MENU) {
            // Subtle idle preview suspension bob
            wheelComp[0] = 0.08f + sin(previewTime * 3.1f) * 0.03f
            wheelComp[1] = 0.08f + sin(previewTime * 3.1f + 0.6f) * 0.03f
            wheelRot[0] += cdt * 1.4f
            wheelRot[1] += cdt * 1.4f
            return
        }

        if (state == STATE_CRASHING) {
            if (hitStop.update(cdt)) return
            crashTimer -= cdt
            if (crashTimer <= 0f) {
                finalizeRun(won = false, silentExit = false)
            }
            return
        }

        if (state != STATE_PLAYING) return

        // Hit-stop pauses world physics briefly for heavy impacts
        if (hitStop.update(cdt)) return

        runTimeSec += cdt

        val spec = vehicleSpecs[selectedVehicle]
        val engLv = partLevel(UPG_ENGINE)
        val suspLv = partLevel(UPG_SUSPENSION)
        val tireLv = partLevel(UPG_TIRES)
        val awdLv = partLevel(UPG_AWD)
        val boostLv = partLevel(UPG_BOOST)

        val engineTorque = spec.baseTorque * (1f + engLv * 0.14f)
        val maxSpeed = spec.maxSpeed * (1f + engLv * 0.09f)
        val springK = spec.baseSpringK * (1f + suspLv * 0.12f)
        val damp = spec.baseDamp * (1f + suspLv * 0.11f)
        val tireGrip = spec.baseGrip * (1f + tireLv * 0.12f)
        val awdRatio = 0.25f + awdLv * 0.15f // 0.25 -> 1.00 (50/50 full AWD)
        val boostMult = if (gasPressed && fuel > 0f && boostLv > 0 && abs(carVx) > 4.5f) {
            1f + boostLv * 0.065f
        } else 1f

        val gravity = stageGravity(selectedStage)
        val invMass = 1f / spec.mass
        // Moment of inertia of rectangular chassis
        val invInertia = 1f / (spec.mass * 0.65f)

        val diffFuelScale = when (Progression.difficulty) {
            0 -> 0.80f
            2 -> 1.22f
            3 -> 1.40f
            else -> 1.0f
        }
        val fuelBurnRate = (1.65f + (if (gasPressed) 2.25f else if (brakePressed) 0.75f else 0f)) *
            diffFuelScale * (1f - boostLv * 0.04f)
        fuel = (fuel - fuelBurnRate * cdt).coerceIn(0f, 100f)
        fuelGauge.target = fuel / 100f

        gasPedalSpring.target = if (gasPressed) 1f else 0f
        brakePedalSpring.target = if (brakePressed) 1f else 0f

        val subSteps = 6
        val subDt = cdt / subSteps
        var maxImpactSpeed = 0f

        for (step in 0 until subSteps) {
            var fxTotal = 0f
            var fyTotal = -spec.mass * gravity
            var torqueTotal = 0f

            val cosA = cos(carAngle)
            val sinA = sin(carAngle)
            // Chassis axes: right = (cosA, sinA), up = (-sinA, cosA)
            val upX = -sinA
            val upY = cosA
            // Suspension extension direction = -up
            val suspX = -upX
            val suspY = -upY

            var groundedCount = 0

            for (i in 0..1) {
                val localX = if (i == 0) -spec.wheelBaseHalf else spec.wheelBaseHalf
                val localY = -0.14f

                val relX = cosA * localX + upX * localY
                val relY = sinA * localX + upY * localY
                val mx = carX + relX
                val my = carY + relY

                // Velocity at mount point: v + omega x r
                val mvx = carVx - carOmega * relY
                val mvy = carVy + carOmega * relX

                // Wheel center at full suspension extension
                val wxFull = mx + suspX * spec.restLen
                val wyFull = my + suspY * spec.restLen

                val gh = terrainHeightAt(selectedStage, wxFull)
                val slope = terrainSlopeAt(selectedStage, wxFull)
                val invLen = 1f / sqrt(1f + slope * slope)
                val nx = -slope * invLen
                val ny = invLen
                val tx = ny
                val ty = -nx

                // Signed clearance along terrain normal
                val clearance = (wyFull - gh) * ny - spec.wheelR

                if (clearance < 0f && cosA > -0.35f) {
                    groundedCount++
                    wheelGrounded[i] = true
                    val penetration = -clearance
                    val comp = penetration.coerceIn(0f, spec.maxTravel)
                    wheelComp[i] = comp

                    // Normal velocity of wheel mount
                    val vn = mvx * nx + mvy * ny
                    if (-vn > maxImpactSpeed) maxImpactSpeed = -vn

                    var fNormal = (springK * comp - damp * vn).coerceAtLeast(0f)
                    if (penetration > spec.maxTravel) {
                        val extra = penetration - spec.maxTravel
                        val bumpStop = (springK * 3.8f * extra - damp * 1.9f * vn).coerceAtLeast(0f)
                        fNormal += bumpStop
                    }

                    val fnx = fNormal * nx
                    val fny = fNormal * ny
                    fxTotal += fnx
                    fyTotal += fny
                    torqueTotal += relX * fny - relY * fnx

                    // Tangential drive / brake force
                    val vt = mvx * tx + mvy * ty
                    val driveShare = if (i == 0) 1f else awdRatio
                    val speedFactor = (1f - (abs(vt) / maxSpeed).coerceIn(0f, 0.92f))

                    var fDrive = -vt * 0.65f
                    if (gasPressed && fuel > 0f) {
                        fDrive += engineTorque * driveShare * boostMult * (0.45f + 0.55f * speedFactor)
                    } else if (brakePressed && fuel > 0f) {
                        fDrive += if (vt > 0.7f) {
                            -engineTorque * 1.45f
                        } else {
                            -engineTorque * 0.62f * driveShare
                        }
                    } else if (brakePressed) {
                        fDrive += -vt.coerceIn(-1f, 1f) * engineTorque * 0.9f
                    }

                    val maxFriction = fNormal * tireGrip * 1.25f + 2.2f * tireGrip
                    val fTan = fDrive.coerceIn(-maxFriction, maxFriction)

                    val ftx = fTan * tx
                    val fty = fTan * ty
                    fxTotal += ftx
                    fyTotal += fty
                    torqueTotal += relX * fty - relY * ftx

                    // Position wheel hub visually at compressed height
                    val wDist = spec.restLen - comp
                    wheelWorldX[i] = mx + suspX * wDist
                    wheelWorldY[i] = my + suspY * wDist

                    val spinBonus = if (gasPressed && fuel > 0f) 4.5f else if (brakePressed) -3.5f else 0f
                    wheelRot[i] += ((vt / spec.wheelR) + spinBonus) * subDt
                } else {
                    wheelGrounded[i] = false
                    wheelComp[i] = (wheelComp[i] - 3.2f * subDt).coerceAtLeast(0f)
                    val wDist = spec.restLen - wheelComp[i]
                    wheelWorldX[i] = mx + suspX * wDist
                    wheelWorldY[i] = my + suspY * wDist
                    if (gasPressed && fuel > 0f) wheelRot[i] += 14f * subDt
                    else if (brakePressed) wheelRot[i] -= 10f * subDt
                }
            }

            // Air & partial-contact pitch torque
            val pitchControl = when (groundedCount) {
                0 -> spec.airTorque
                1 -> spec.airTorque * 0.42f
                else -> spec.airTorque * 0.14f
            }
            if (gasPressed) torqueTotal += pitchControl
            if (brakePressed) torqueTotal -= pitchControl

            // Integrate linear & angular velocity
            carVx += fxTotal * invMass * subDt
            carVy += fyTotal * invMass * subDt
            carOmega += torqueTotal * invInertia * subDt

            // Aerodynamic / angular damping
            val angDamp = if (groundedCount > 0) 2.4f else 0.72f
            carOmega *= (1f - angDamp * subDt).coerceIn(0f, 1f)
            carVx *= (1f - 0.045f * subDt).coerceIn(0f, 1f)

            carX += carVx * subDt
            carY += carVy * subDt

            // Prevent sinking chassis belly below terrain
            val groundCenter = terrainHeightAt(selectedStage, carX)
            val minBellyY = groundCenter + spec.wheelR * 0.55f
            if (carY < minBellyY) {
                carY = minBellyY
                if (carVy < 0f) carVy = -carVy * 0.15f
            }

            // Keep angle normalized gently only while grounded
            if (groundedCount == 2) {
                while (carAngle > PI) carAngle -= TWO_PI
                while (carAngle < -PI) carAngle += TWO_PI
            }

            // Driver neck-safety crash check
            val headLocalX = -0.15f
            val headLocalY = spec.headY
            val hx = carX + cos(carAngle) * headLocalX - sin(carAngle) * headLocalY
            val hy = carY + sin(carAngle) * headLocalX + cos(carAngle) * headLocalY
            val hGround = terrainHeightAt(selectedStage, hx)
            if (hy - 0.22f <= hGround) {
                triggerCrash("NECK CRASH!")
                return
            }
        }

        // Track airtime, flips, and landing juice
        val anyGrounded = wheelGrounded[0] || wheelGrounded[1]
        if (!anyGrounded) {
            wasAirborne = true
            airTime += cdt
            airRotAccum += carOmega * cdt

            val fullTurns = (abs(airRotAccum) / (TWO_PI * 0.86f)).toInt()
            if (fullTurns >= 1) {
                val isBackflip = airRotAccum > 0f
                airRotAccum -= if (isBackflip) TWO_PI * 0.86f else -TWO_PI * 0.86f
                flipCombo++
                val bonus = 150 + (flipCombo - 1) * 50
                trickBonus += bonus
                runCoins += 25
                coinPopSpring.impulse(3.5f)
                Progression.recordCombo(flipCombo)
                SoundEngine.perfect(flipCombo)
                SoundEngine.haptic(app, heavy = false)
                val label = if (isBackflip) "BACKFLIP! +$bonus" else "FRONTFLIP! +$bonus"
                spawnWorldFloatingText(carX, carY + 1.8f, label, 0xFF00F5D4.toInt(), 1.15f)
            }
        } else {
            if (wasAirborne) {
                if (airTime >= 0.85f) {
                    val airBonus = (airTime * 90f).toInt().coerceAtLeast(80)
                    trickBonus += airBonus
                    runCoins += 15
                    SoundEngine.perfect(1)
                    spawnWorldFloatingText(carX, carY + 1.7f, "BIG AIR! +$airBonus", 0xFFFFD166.toInt(), 1.08f)
                }
                if (maxImpactSpeed > 5.2f) {
                    val slam = ((maxImpactSpeed - 5.2f) / 8f).coerceIn(0.2f, 0.85f)
                    cameraRig.addTrauma(slam)
                    cameraRig.kick(0f, slam * 0.5f)
                    if (slam > 0.45f) hitStop.trigger(0.045f)
                    SoundEngine.hit()
                    SoundEngine.haptic(app, heavy = slam > 0.55f)
                    spawnDustBurst(wheelWorldX[0], wheelWorldY[0] - spec.wheelR, 6)
                    spawnDustBurst(wheelWorldX[1], wheelWorldY[1] - spec.wheelR, 6)
                }
                wasAirborne = false
                airTime = 0f
                airRotAccum = 0f
                flipCombo = 0
            }
        }

        // Distance & milestone popups
        if (carX > maxDistance) {
            maxDistance = carX
            val m = maxDistance.toInt()
            if (m / 100 > lastMilestone) {
                lastMilestone = m / 100
                val milestoneCoins = 20 + lastMilestone * 5
                runCoins += milestoneCoins
                SoundEngine.win()
                spawnWorldFloatingText(carX, carY + 2.1f, "${lastMilestone * 100}m! +$milestoneCoins", 0xFF2EB872.toInt(), 1.15f)
            }
        }

        // Engine RPM spring + procedural enginePulse audio + exhaust/dust particles
        val revTarget = if (fuel <= 0f) 0f else if (gasPressed) {
            (0.42f + (abs(carVx) / maxSpeed) * 0.58f).coerceIn(0f, 1f)
        } else if (brakePressed) {
            0.35f
        } else {
            (0.12f + (abs(carVx) / maxSpeed) * 0.35f).coerceIn(0f, 1f)
        }
        rpmGauge.target = revTarget
        SoundEngine.setIntensity((0.35f + revTarget * 0.55f).coerceIn(0.3f, 0.95f))

        enginePulseTimer -= cdt
        if (enginePulseTimer <= 0f && fuel > 0f && (gasPressed || brakePressed || abs(carVx) > 2f)) {
            SoundEngine.enginePulse(revTarget)
            enginePulseTimer = (0.14f - revTarget * 0.065f).coerceIn(0.065f, 0.16f)
        }

        dustTimer -= cdt
        if (dustTimer <= 0f) {
            dustTimer = 0.055f
            if (anyGrounded && abs(carVx) > 2.2f) {
                val wx = if (wheelGrounded[0]) wheelWorldX[0] else wheelWorldX[1]
                val wy = (if (wheelGrounded[0]) wheelWorldY[0] else wheelWorldY[1]) - spec.wheelR
                spawnDustBurst(wx, wy, 1)
            }
            if (gasPressed && fuel > 0f) {
                val ex = carX - cos(carAngle) * (spec.wheelBaseHalf * 0.95f)
                val ey = carY - sin(carAngle) * (spec.wheelBaseHalf * 0.95f) + 0.18f
                val isBoost = boostLv > 0 && abs(carVx) > 4.5f
                spawnParticle(
                    if (isBoost) PARTICLE_FLAME else PARTICLE_SMOKE,
                    ex, ey,
                    -cos(carAngle) * (if (isBoost) 4.5f else 2.0f) + (Random.nextFloat() - 0.5f),
                    -sin(carAngle) * 1.5f + 0.6f,
                    if (isBoost) 0.14f else 0.16f,
                    if (isBoost) 0.22f else 0.42f,
                    if (isBoost) 0xFFFF9F1C.toInt() else 0x88CCCCCC.toInt()
                )
            }
        }

        // Spawn & check collectibles ahead
        spawnCollectiblesAhead()
        checkCollectibles(spec)

        // Out of fuel stall check
        if (fuel <= 0f && abs(carVx) < 0.45f && anyGrounded) {
            stallTimer += cdt
            if (stallTimer >= 1.35f) {
                crashReason = "OUT OF FUEL!"
                SoundEngine.lose()
                finalizeRun(won = false, silentExit = false)
                return
            }
        } else {
            stallTimer = 0f
        }

        // Smooth camera tracking + speed look-ahead + FOV zoom
        val lookAheadX = (carVx * 0.26f).coerceIn(-1.2f, 4.6f) + 2.2f
        val targetCamX = carX + lookAheadX
        val targetCamY = max(carY + 0.55f, terrainHeightAt(selectedStage, carX + 2.5f) + 1.15f)
        camWorldX += (targetCamX - camWorldX) * min(1f, cdt * 7.5f)
        camWorldY += (targetCamY - camWorldY) * min(1f, cdt * 5.5f)

        val speedRatio = (abs(carVx) / maxSpeed).coerceIn(0f, 1f)
        val airZoom = if (!anyGrounded) min(airTime * 4f, 6f) else 0f
        cameraRig.targetFov = 60f + speedRatio * 10f + airZoom
    }

    private fun triggerCrash(reason: String) {
        state = STATE_CRASHING
        crashReason = reason
        crashTimer = 0.85f
        gasPressed = false
        brakePressed = false
        hitStop.trigger(0.085f)
        cameraRig.addTrauma(0.95f)
        cameraRig.zoomPunch(-7f)
        SoundEngine.explode()
        SoundEngine.haptic(app, heavy = true)
        spawnDustBurst(carX, carY, 18, spark = true)
        spawnWorldFloatingText(carX, carY + 1.6f, reason, 0xFFFF5C8A.toInt(), 1.3f)
    }

    private fun finalizeRun(won: Boolean, silentExit: Boolean) {
        val distMeters = maxDistance.toInt().coerceAtLeast(0)
        val score = distMeters * 4 + trickBonus + runCoins * 2
        val prevStageBest = bestMetersByStage[selectedStage]
        lastRunNewBest = distMeters > prevStageBest && distMeters > 0
        saveStageBest(selectedStage, distMeters)

        lastRunScore = score
        if (distMeters >= 5 || runCoins > 0) {
            GameStats.recordResult(
                gameId = INFO.id,
                score = score,
                won = won || distMeters >= 180,
                durationSec = runTimeSec.toLong().coerceAtLeast(1L),
                difficulty = Progression.difficulty,
                medalThresholds = MEDAL_THRESHOLDS,
                category = INFO.category
            )
            Progression.awardGame(score, bonusCoins = runCoins)
        }

        if (!silentExit) {
            state = STATE_GAMEOVER
            SoundEngine.setMood(SoundEngine.Mood.MENU)
            if (lastRunNewBest) SoundEngine.win()
        }
        app.invalidate()
    }

    private fun spawnCollectiblesAhead() {
        while (nextSpawnX < carX + 44f) {
            if (nextSpawnX >= nextFuelX) {
                val fy = terrainHeightAt(selectedStage, nextFuelX) + 0.65f
                spawnItem(ITEM_FUEL, nextFuelX, fy)
                nextFuelX += 105f + Random.nextFloat() * 20f
                nextSpawnX += 14f
            } else {
                val arcCount = 3 + (Random.nextInt(4))
                val valType = when {
                    nextSpawnX > 400f && Random.nextFloat() < 0.22f -> ITEM_COIN_100
                    nextSpawnX > 140f && Random.nextFloat() < 0.40f -> ITEM_COIN_25
                    else -> ITEM_COIN_5
                }
                val airArc = Random.nextFloat() < 0.28f
                val arcLift = if (airArc) 1.35f + Random.nextFloat() * 1.1f else 0f
                for (k in 0 until arcCount) {
                    val cx = nextSpawnX + k * 1.85f
                    val arch = if (airArc) sin((k.toFloat() / max(1, arcCount - 1)) * PI.toFloat()) * arcLift else 0f
                    val cy = terrainHeightAt(selectedStage, cx) + 0.68f + arch
                    spawnItem(valType, cx, cy)
                }
                nextSpawnX += arcCount * 1.85f + 7.5f + Random.nextFloat() * 7.5f
            }
        }

        // Deactivate passed items far behind
        for (i in 0 until ITEM_POOL_SIZE) {
            if (itemActive[i] && itemX[i] < carX - 18f) {
                itemActive[i] = false
            }
        }
    }

    private fun spawnItem(type: Int, x: Float, y: Float) {
        for (i in 0 until ITEM_POOL_SIZE) {
            if (!itemActive[i]) {
                itemActive[i] = true
                itemType[i] = type
                itemX[i] = x
                itemY[i] = y
                itemBob[i] = x * 0.7f
                return
            }
        }
    }

    private fun checkCollectibles(spec: VehicleSpec) {
        val pickupR = spec.wheelBaseHalf + 0.65f
        val pickupRSq = pickupR * pickupR
        for (i in 0 until ITEM_POOL_SIZE) {
            if (!itemActive[i]) continue
            val dx = itemX[i] - carX
            val dy = itemY[i] - carY
            if (dx * dx + dy * dy <= pickupRSq) {
                val t = itemType[i]
                itemActive[i] = false
                when (t) {
                    ITEM_COIN_5 -> {
                        runCoins += 5
                        coinPopSpring.impulse(2.4f)
                        SoundEngine.coin(0)
                        spawnWorldFloatingText(itemX[i], itemY[i] + 0.6f, "+5", 0xFFFFD166.toInt(), 0.9f)
                    }
                    ITEM_COIN_25 -> {
                        runCoins += 25
                        coinPopSpring.impulse(3.0f)
                        SoundEngine.coin(3)
                        spawnWorldFloatingText(itemX[i], itemY[i] + 0.6f, "+25", 0xFFFFD166.toInt(), 1.0f)
                    }
                    ITEM_COIN_100 -> {
                        runCoins += 100
                        coinPopSpring.impulse(4.0f)
                        SoundEngine.coin(7)
                        spawnWorldFloatingText(itemX[i], itemY[i] + 0.6f, "+100!", 0xFF00F5D4.toInt(), 1.15f)
                    }
                    ITEM_FUEL -> {
                        fuel = 100f
                        fuelGauge.target = 1f
                        fuelGauge.impulse(0.6f)
                        SoundEngine.perfect(2)
                        SoundEngine.haptic(app, heavy = false)
                        spawnWorldFloatingText(itemX[i], itemY[i] + 0.8f, "FUEL FULL!", 0xFF2EB872.toInt(), 1.15f)
                    }
                }
            }
        }
    }

    private fun spawnParticle(type: Int, x: Float, y: Float, vx: Float, vy: Float, size: Float, life: Float, color: Int) {
        val idx = partPtr % PARTICLE_POOL_SIZE
        partPtr++
        partActive[idx] = true
        partType[idx] = type
        partX[idx] = x
        partY[idx] = y
        partVx[idx] = vx
        partVy[idx] = vy
        partSize[idx] = size
        partLife[idx] = life
        partMaxLife[idx] = life
        partColor[idx] = color
    }

    private fun spawnDustBurst(wx: Float, wy: Float, count: Int, spark: Boolean = false) {
        val dustCol = when (selectedStage) {
            STAGE_DESERT -> 0xFFD99B52.toInt()
            STAGE_MOON -> 0xFF9AA3C7.toInt()
            STAGE_BRIDGE -> 0xFF7B8794.toInt()
            else -> 0xFF8B6242.toInt()
        }
        for (i in 0 until count) {
            val col = if (spark && i % 2 == 0) 0xFFFF9F1C.toInt() else dustCol
            spawnParticle(
                if (spark) PARTICLE_SPARK else PARTICLE_DUST,
                wx + (Random.nextFloat() - 0.5f) * 0.4f,
                wy + Random.nextFloat() * 0.25f,
                (Random.nextFloat() - 0.5f) * (if (spark) 7f else 3.2f),
                Random.nextFloat() * (if (spark) 6f else 2.4f) + 0.6f,
                if (spark) 0.11f else 0.15f,
                if (spark) 0.55f else 0.42f,
                col
            )
        }
    }

    private fun updateParticles(dt: Float) {
        val g = stageGravity(selectedStage) * 0.45f
        for (i in 0 until PARTICLE_POOL_SIZE) {
            if (!partActive[i]) continue
            partLife[i] -= dt
            if (partLife[i] <= 0f) {
                partActive[i] = false
                continue
            }
            partX[i] += partVx[i] * dt
            partY[i] += partVy[i] * dt
            if (partType[i] == PARTICLE_DUST || partType[i] == PARTICLE_SPARK) {
                partVy[i] -= g * dt
            }
        }
    }

    private fun worldToScreenX(wx: Float, scale: Float): Float {
        return width * 0.42f + (wx - camWorldX) * scale
    }

    private fun worldToScreenY(wy: Float, scale: Float): Float {
        return height * 0.62f - (wy - camWorldY) * scale
    }

    private fun spawnWorldFloatingText(wx: Float, wy: Float, text: String, color: Int, scale: Float) {
        val zoom = 60f / cameraRig.fov.coerceIn(40f, 95f)
        val sc = pixelsPerMeter * zoom
        val sx = worldToScreenX(wx, sc).coerceIn(Ui.dp(60f), max(Ui.dp(61f), width - Ui.dp(60f)))
        val sy = worldToScreenY(wy, sc).coerceIn(Ui.dp(70f), max(Ui.dp(71f), height - Ui.dp(100f)))
        floatingText.spawn(sx, sy, text, color, scale, 0.9f)
    }

    // --- Touch Handling ---
    override fun onTouch(e: MotionEvent): Boolean {
        when (state) {
            STATE_MENU -> {
                if (menuButtons.onTouch(e, app)) return true
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    val x = e.x
                    val y = e.y
                    for (i in 0 until STAGE_COUNT) {
                        if (stageRects[i].contains(x, y)) {
                            selectedStage = i
                            saveSelection()
                            SoundEngine.click()
                            SoundEngine.haptic(app, heavy = false)
                            app.invalidate()
                            return true
                        }
                    }
                    for (i in 0 until VEHICLE_COUNT) {
                        if (vehicleRects[i].contains(x, y)) {
                            if (isVehicleUnlocked(i)) {
                                selectedVehicle = i
                                saveSelection()
                                SoundEngine.click()
                            } else if (unlockVehicle(i)) {
                                selectedVehicle = i
                                saveSelection()
                                SoundEngine.win()
                                SoundEngine.haptic(app, heavy = true)
                                floatingText.spawn(vehicleRects[i].centerX(), vehicleRects[i].top, "UNLOCKED!", 0xFF2EB872.toInt(), 1.0f)
                            } else {
                                SoundEngine.hit()
                                floatingText.spawn(vehicleRects[i].centerX(), vehicleRects[i].top, "NEED ${vehicleCost(i)}!", 0xFFFF5C8A.toInt(), 0.9f)
                            }
                            app.invalidate()
                            return true
                        }
                    }
                    for (i in PART_KEYS.indices) {
                        if (partRects[i].contains(x, y)) {
                            val key = PART_KEYS[i]
                            val lv = partLevel(key)
                            if (lv < MAX_UPGRADE_LEVEL) {
                                val cost = upgradeCost(lv)
                                if (Progression.upgradeItem(key, MAX_UPGRADE_LEVEL, cost)) {
                                    SoundEngine.perfect(lv + 1)
                                    SoundEngine.haptic(app, heavy = false)
                                    floatingText.spawn(partRects[i].centerX(), partRects[i].top, "${PART_LABELS[i]} LV.${lv + 1}!", 0xFFFFD166.toInt(), 0.95f)
                                } else {
                                    SoundEngine.hit()
                                    floatingText.spawn(partRects[i].centerX(), partRects[i].top, "NEED $cost", 0xFFFF5C8A.toInt(), 0.85f)
                                }
                            } else {
                                SoundEngine.tap()
                            }
                            app.invalidate()
                            return true
                        }
                    }
                }
                return true
            }
            STATE_GAMEOVER -> {
                return gameOverButtons.onTouch(e, app)
            }
            STATE_PLAYING -> {
                val action = e.actionMasked
                if (action == MotionEvent.ACTION_DOWN && hudBackRect.contains(e.x, e.y)) {
                    SoundEngine.tap()
                    handleBackAction()
                    return true
                }
                var gas = false
                var brake = false
                val count = e.pointerCount
                for (p in 0 until count) {
                    if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) && p == e.actionIndex) {
                        continue
                    }
                    val px = e.getX(p)
                    val py = e.getY(p)
                    if (hudBackRect.contains(px, py)) continue
                    if (pedalRightRect.contains(px, py) || px >= width * 0.5f) {
                        gas = true
                    } else if (pedalLeftRect.contains(px, py) || px < width * 0.5f) {
                        brake = true
                    }
                }
                if (action == MotionEvent.ACTION_CANCEL) {
                    gas = false
                    brake = false
                }
                gasPressed = gas
                brakePressed = brake
                return true
            }
        }
        return super.onTouch(e)
    }

    // --- Rendering (Zero allocations in draw()) ---
    override fun draw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (state == STATE_MENU) {
            drawMenuAndGarage(c, w, h)
            floatingText.draw(c, Ui.dp(17f))
            return
        }

        drawWorldScene(c, w, h)
        drawHud(c, w, h)
        floatingText.draw(c, Ui.dp(20f))

        if (state == STATE_GAMEOVER) {
            drawGameOverOverlay(c, w, h)
        }
    }

    private fun drawWorldScene(c: Canvas, w: Float, h: Float) {
        if (shaderH != height) rebuildShaders(h)
        pSky.shader = skyShaders[selectedStage]
        c.drawRect(0f, 0f, w, h, pSky)

        // Celestial body (Sun / Moon)
        if (selectedStage == STAGE_MOON) {
            pItem.color = 0xFF4F8CFF.toInt()
            c.drawCircle(w * 0.82f, h * 0.19f, Ui.dp(30f), pItem) // distant Earth
            pItem.color = 0x662EB872.toInt()
            c.drawCircle(w * 0.80f, h * 0.18f, Ui.dp(14f), pItem)
        } else {
            pItem.color = if (selectedStage == STAGE_DESERT) 0x55FFD166.toInt() else 0x33FFD166.toInt()
            c.drawCircle(w * 0.82f, h * 0.18f, Ui.dp(38f), pItem)
            pItem.color = 0xFFFFD166.toInt()
            c.drawCircle(w * 0.82f, h * 0.18f, Ui.dp(20f), pItem)
        }

        val zoom = 60f / cameraRig.fov.coerceIn(40f, 95f)
        val scale = pixelsPerMeter * zoom

        // Apply CameraRig trauma shake & tilt
        c.save()
        c.translate(cameraRig.offsetX * scale * 0.45f, cameraRig.offsetY * scale * 0.45f)
        c.rotate(cameraRig.rotDeg, w * 0.5f, h * 0.5f)

        // Parallax background mountain ridges (zero alloc Path reuse)
        drawParallaxHills(c, w, h, scale)

        // Foreground terrain
        val leftWorldX = camWorldX - (w * 0.52f) / scale - 2f
        val rightWorldX = camWorldX + (w * 0.68f) / scale + 2f
        val stepM = ((rightWorldX - leftWorldX) / 56f).coerceAtLeast(0.45f)

        pathTerrain.reset()
        pathCrust.reset()
        var first = true
        var wx = leftWorldX
        while (wx <= rightWorldX + stepM) {
            val wy = terrainHeightAt(selectedStage, wx)
            val sx = worldToScreenX(wx, scale)
            val sy = worldToScreenY(wy, scale)
            if (first) {
                pathTerrain.moveTo(sx, sy)
                pathCrust.moveTo(sx, sy)
                first = false
            } else {
                pathTerrain.lineTo(sx, sy)
                pathCrust.lineTo(sx, sy)
            }
            wx += stepM
        }
        pathTerrain.lineTo(worldToScreenX(rightWorldX + stepM, scale), h + Ui.dp(40f))
        pathTerrain.lineTo(worldToScreenX(leftWorldX, scale), h + Ui.dp(40f))
        pathTerrain.close()

        // Bridge pylons & cables under bridge spans
        if (selectedStage == STAGE_BRIDGE) {
            drawBridgeStructures(c, leftWorldX, rightWorldX, scale, h)
        }

        pGroundFill.shader = groundShaders[selectedStage]
        c.drawPath(pathTerrain, pGroundFill)

        pGroundCrust.strokeWidth = Ui.dp(6f)
        pGroundCrust.color = when (selectedStage) {
            STAGE_DESERT -> 0xFFFFB74D.toInt()
            STAGE_MOON -> 0xFF8E9AAF.toInt()
            STAGE_BRIDGE -> 0xFF64DFDF.toInt()
            else -> 0xFF3CD070.toInt()
        }
        c.drawPath(pathCrust, pGroundCrust)

        // Distance markers every 50m
        val firstMarker = max(50, ((leftWorldX / 50f).toInt()) * 50)
        var mx = firstMarker.toFloat()
        while (mx <= rightWorldX) {
            val my = terrainHeightAt(selectedStage, mx)
            val sx = worldToScreenX(mx, scale)
            val sy = worldToScreenY(my, scale)
            pBody.color = 0xFF262D5A.toInt()
            c.drawRect(sx - Ui.dp(2f), sy - Ui.dp(28f), sx + Ui.dp(2f), sy, pBody)
            tmpRect.set(sx - Ui.dp(20f), sy - Ui.dp(44f), sx + Ui.dp(20f), sy - Ui.dp(26f))
            Ui.roundRect(c, tmpRect, Ui.dp(4f), 0xFF2EB872.toInt())
            val labelIdx = (mx.toInt() / 50) - 1
            if (labelIdx in milestoneLabels.indices) {
                Ui.textCenter(c, milestoneLabels[labelIdx], sx, sy - Ui.dp(35f), Ui.dp(10f), Ui.TEXT, bold = true)
            }
            mx += 50f
        }

        // Collectibles
        drawCollectibles(c, scale)

        // Particles
        drawParticles(c, scale)

        // Vehicle & Suspension
        val spec = vehicleSpecs[selectedVehicle]
        drawVehicle(
            c,
            spec,
            selectedVehicle,
            worldToScreenX(carX, scale),
            worldToScreenY(carY, scale),
            carAngle,
            worldToScreenX(wheelWorldX[0], scale),
            worldToScreenY(wheelWorldY[0], scale),
            worldToScreenX(wheelWorldX[1], scale),
            worldToScreenY(wheelWorldY[1], scale),
            scale
        )

        c.restore()
    }

    private fun drawParallaxHills(c: Canvas, w: Float, h: Float, scale: Float) {
        val base1 = h * 0.64f
        val base2 = h * 0.74f
        val px1 = camWorldX * 4.5f
        val px2 = camWorldX * 9.5f

        pathHill1.reset()
        pathHill2.reset()
        val steps = 20
        val dx = w / steps
        for (i in 0..steps) {
            val sx = i * dx
            val t1 = (sx + px1) * 0.008f
            val y1 = base1 - (sin(t1) * 34f + cos(t1 * 2.1f) * 16f) * Ui.density * 0.7f
            val t2 = (sx + px2) * 0.011f
            val y2 = base2 - (sin(t2 + 1.2f) * 26f + cos(t2 * 1.7f) * 12f) * Ui.density * 0.7f
            if (i == 0) {
                pathHill1.moveTo(sx, y1)
                pathHill2.moveTo(sx, y2)
            } else {
                pathHill1.lineTo(sx, y1)
                pathHill2.lineTo(sx, y2)
            }
        }
        pathHill1.lineTo(w, h); pathHill1.lineTo(0f, h); pathHill1.close()
        pathHill2.lineTo(w, h); pathHill2.lineTo(0f, h); pathHill2.close()

        pHill1.color = when (selectedStage) {
            STAGE_DESERT -> 0x448C3B2B
            STAGE_MOON -> 0x551D2545
            STAGE_BRIDGE -> 0x441B294A
            else -> 0x44163A4A
        }
        pHill2.color = when (selectedStage) {
            STAGE_DESERT -> 0x666E2D1E
            STAGE_MOON -> 0x77293252
            STAGE_BRIDGE -> 0x6616223D
            else -> 0x661B4A40
        }
        c.drawPath(pathHill1, pHill1)
        c.drawPath(pathHill2, pHill2)
    }

    private fun drawBridgeStructures(c: Canvas, leftX: Float, rightX: Float, scale: Float, h: Float) {
        val segLen = 34f
        val startIdx = floor((leftX - 2f) / segLen).toInt().coerceAtLeast(0)
        val endIdx = floor((rightX - 2f) / segLen).toInt().coerceAtLeast(0)
        for (idx in startIdx..endIdx) {
            val bStart = 2f + idx * segLen + 10f
            val bEnd = bStart + 16f
            val sx1 = worldToScreenX(bStart, scale)
            val sy1 = worldToScreenY(terrainHeightAt(STAGE_BRIDGE, bStart), scale)
            val sx2 = worldToScreenX(bEnd, scale)
            val sy2 = worldToScreenY(terrainHeightAt(STAGE_BRIDGE, bEnd), scale)
            val midX = (sx1 + sx2) * 0.5f
            val towerTop = min(sy1, sy2) - scale * 2.4f

            // Towers & support pillars
            pBridge.color = 0xFF394B68.toInt()
            c.drawRect(sx1 - Ui.dp(4f), sy1, sx1 + Ui.dp(4f), h, pBridge)
            c.drawRect(sx2 - Ui.dp(4f), sy2, sx2 + Ui.dp(4f), h, pBridge)
            c.drawRect(midX - Ui.dp(3f), towerTop, midX + Ui.dp(3f), min(sy1, sy2) + Ui.dp(40f), pBridge)

            // Suspension cables
            pBridgeStroke.color = 0x8864DFDF.toInt()
            pBridgeStroke.strokeWidth = Ui.dp(2f)
            c.drawLine(sx1, sy1, midX, towerTop, pBridgeStroke)
            c.drawLine(midX, towerTop, sx2, sy2, pBridgeStroke)
        }
    }

    private fun drawCollectibles(c: Canvas, scale: Float) {
        for (i in 0 until ITEM_POOL_SIZE) {
            if (!itemActive[i]) continue
            val wx = itemX[i]
            val wy = itemY[i] + sin(previewTime * 4.2f + itemBob[i]) * 0.08f
            val sx = worldToScreenX(wx, scale)
            val sy = worldToScreenY(wy, scale)
            if (sx < -Ui.dp(40f) || sx > width + Ui.dp(40f)) continue

            when (itemType[i]) {
                ITEM_COIN_5, ITEM_COIN_25, ITEM_COIN_100 -> {
                    val r = scale * (if (itemType[i] == ITEM_COIN_100) 0.34f else if (itemType[i] == ITEM_COIN_25) 0.30f else 0.26f)
                    val col = if (itemType[i] == ITEM_COIN_100) 0xFF00F5D4.toInt() else if (itemType[i] == ITEM_COIN_25) 0xFFFF9F1C.toInt() else 0xFFFFD166.toInt()
                    pItem.color = col
                    c.drawCircle(sx, sy, r, pItem)
                    pItem.color = 0x55FFFFFF
                    c.drawCircle(sx - r * 0.2f, sy - r * 0.2f, r * 0.55f, pItem)
                    val lbl = if (itemType[i] == ITEM_COIN_100) "100" else if (itemType[i] == ITEM_COIN_25) "25" else "5"
                    Ui.textCenter(c, lbl, sx, sy, r * 0.95f, 0xFF2B1C00.toInt(), bold = true)
                }
                ITEM_FUEL -> {
                    val bw = scale * 0.30f
                    val bh = scale * 0.36f
                    tmpRect.set(sx - bw, sy - bh, sx + bw, sy + bh)
                    Ui.roundRect(c, tmpRect, Ui.dp(5f), 0xFFFF3B5C.toInt())
                    tmpRect2.set(sx - bw * 0.6f, sy - bh * 1.2f, sx + bw * 0.1f, sy - bh * 0.92f)
                    Ui.roundRect(c, tmpRect2, Ui.dp(2f), 0xFFFFD166.toInt())
                    Ui.textCenter(c, "FUEL", sx, sy + bh * 0.1f, bw * 0.72f, Ui.TEXT, bold = true)
                }
            }
        }
    }

    private fun drawParticles(c: Canvas, scale: Float) {
        for (i in 0 until PARTICLE_POOL_SIZE) {
            if (!partActive[i]) continue
            val sx = worldToScreenX(partX[i], scale)
            val sy = worldToScreenY(partY[i], scale)
            val t = (partLife[i] / partMaxLife[i]).coerceIn(0f, 1f)
            val r = partSize[i] * scale * (0.4f + 0.6f * t)
            pParticle.color = partColor[i]
            pParticle.alpha = (t * 220f).toInt().coerceIn(0, 255)
            c.drawCircle(sx, sy, r, pParticle)
        }
    }

    private fun drawVehicle(
        c: Canvas,
        spec: VehicleSpec,
        vehIdx: Int,
        cx: Float,
        cy: Float,
        angleRad: Float,
        w0x: Float,
        w0y: Float,
        w1x: Float,
        w1y: Float,
        scale: Float
    ) {
        val cosA = cos(angleRad)
        val sinA = sin(angleRad)
        // Chassis mount points in screen space (+Y is down!)
        // In world: relX = cosA*localX - sinA*localY; relY = sinA*localX + cosA*localY
        // Screen offset from (cx, cy): (+relX * scale, -relY * scale)
        for (i in 0..1) {
            val lx = if (i == 0) -spec.wheelBaseHalf else spec.wheelBaseHalf
            val ly = -0.14f
            val rx = (cosA * lx - sinA * ly) * scale
            val ry = -(sinA * lx + cosA * ly) * scale
            val mx = cx + rx
            val my = cy + ry
            val wx = if (i == 0) w0x else w1x
            val wy = if (i == 0) w0y else w1y
            drawSpringStrut(c, mx, my, wx, wy, scale)
        }

        // Draw chassis & driver rotated around (cx, cy)
        c.save()
        c.translate(cx, cy)
        c.rotate(-angleRad * RAD_TO_DEG)

        val bodyHalfW = spec.wheelBaseHalf * 1.15f * scale
        val bodyH = 0.56f * scale

        // Driver torso + helmet
        val driverX = -0.15f * scale
        val helmetY = -spec.headY * scale * 0.72f
        pBody.color = 0xFF262D5A.toInt()
        c.drawCircle(driverX, helmetY + 0.24f * scale, 0.22f * scale, pBody)
        pBody.color = 0xFFFFFFFF.toInt()
        c.drawCircle(driverX, helmetY, 0.21f * scale, pBody)
        pBody.color = 0xFF1A1F3C.toInt()
        tmpRect.set(driverX + 0.03f * scale, helmetY - 0.10f * scale, driverX + 0.20f * scale, helmetY + 0.05f * scale)
        c.drawRoundRect(tmpRect, Ui.dp(3f), Ui.dp(3f), pBody)

        // Rollcage / Roof bar
        pBodyStroke.color = spec.accentColor
        pBodyStroke.strokeWidth = max(2f, 0.07f * scale)
        pathChassis.reset()
        pathChassis.moveTo(-bodyHalfW * 0.55f, -bodyH * 0.45f)
        pathChassis.lineTo(-bodyHalfW * 0.22f, -bodyH * 1.38f)
        pathChassis.lineTo(bodyHalfW * 0.28f, -bodyH * 1.32f)
        pathChassis.lineTo(bodyHalfW * 0.55f, -bodyH * 0.45f)
        c.drawPath(pathChassis, pBodyStroke)

        // Vehicle-specific body shell
        pBody.color = spec.bodyColor
        when (vehIdx) {
            VEHICLE_MONSTER -> {
                tmpRect.set(-bodyHalfW * 0.96f, -bodyH * 0.75f, bodyHalfW * 0.96f, bodyH * 0.48f)
                c.drawRoundRect(tmpRect, Ui.dp(7f), Ui.dp(7f), pBody)
                pBody.color = spec.accentColor
                c.drawRect(-bodyHalfW * 0.85f, -bodyH * 0.22f, bodyHalfW * 0.85f, bodyH * 0.08f, pBody)
            }
            VEHICLE_MOON_ROVER -> {
                tmpRect.set(-bodyHalfW, -bodyH * 0.45f, bodyHalfW, bodyH * 0.42f)
                c.drawRoundRect(tmpRect, Ui.dp(6f), Ui.dp(6f), pBody)
                // Solar dish on rear
                pBody.color = spec.accentColor
                c.drawCircle(-bodyHalfW * 0.65f, -bodyH * 1.05f, 0.20f * scale, pBody)
            }
            VEHICLE_TURBO_RALLY -> {
                tmpRect.set(-bodyHalfW * 1.04f, -bodyH * 0.52f, bodyHalfW * 1.06f, bodyH * 0.36f)
                c.drawRoundRect(tmpRect, Ui.dp(8f), Ui.dp(8f), pBody)
                // Rear wing
                pBody.color = spec.accentColor
                c.drawRect(-bodyHalfW * 1.08f, -bodyH * 1.12f, -bodyHalfW * 0.66f, -bodyH * 0.90f, pBody)
            }
            else -> {
                tmpRect.set(-bodyHalfW * 0.95f, -bodyH * 0.55f, bodyHalfW * 0.98f, bodyH * 0.42f)
                c.drawRoundRect(tmpRect, Ui.dp(9f), Ui.dp(9f), pBody)
            }
        }

        // Headlight glow
        pBody.color = 0xFFFFF3B0.toInt()
        c.drawCircle(bodyHalfW * 0.92f, -bodyH * 0.15f, 0.12f * scale, pBody)

        c.restore()

        // Draw wheels at actual spring-suspended world positions
        val wheelPxR = spec.wheelR * scale
        drawWheel(c, w0x, w0y, wheelPxR, wheelRot[0], spec.accentColor)
        drawWheel(c, w1x, w1y, wheelPxR, wheelRot[1], spec.accentColor)
    }

    private fun drawSpringStrut(c: Canvas, mx: Float, my: Float, wx: Float, wy: Float, scale: Float) {
        val dx = wx - mx
        val dy = wy - my
        val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val nx = -dy / len
        val ny = dx / len
        val amp = 0.11f * scale
        val coils = 5

        pathSpring.reset()
        pathSpring.moveTo(mx, my)
        for (k in 1..coils) {
            val t = k.toFloat() / (coils + 1)
            val side = if (k % 2 == 0) amp else -amp
            pathSpring.lineTo(mx + dx * t + nx * side, my + dy * t + ny * side)
        }
        pathSpring.lineTo(wx, wy)

        pSpring.color = 0xFFFFD166.toInt()
        pSpring.strokeWidth = max(2f, 0.055f * scale)
        c.drawPath(pathSpring, pSpring)
    }

    private fun drawWheel(c: Canvas, wx: Float, wy: Float, r: Float, rotRad: Float, rimCol: Int) {
        pTire.color = 0xFF141824.toInt()
        c.drawCircle(wx, wy, r, pTire)
        pTire.color = 0xFF2B3248.toInt()
        c.drawCircle(wx, wy, r * 0.68f, pTire)
        pTire.color = rimCol
        c.drawCircle(wx, wy, r * 0.44f, pTire)

        // Spokes showing spin
        pBodyStroke.color = 0xFF141824.toInt()
        pBodyStroke.strokeWidth = max(2f, r * 0.14f)
        for (k in 0..2) {
            val a = rotRad + k * (PI.toFloat() / 3f)
            val dx = cos(a) * r * 0.62f
            val dy = sin(a) * r * 0.62f
            c.drawLine(wx - dx, wy - dy, wx + dx, wy + dy, pBodyStroke)
        }
    }

    private fun drawHud(c: Canvas, w: Float, h: Float) {
        // Back button
        Ui.roundRect(c, hudBackRect, Ui.dp(12f), 0xBB1C2246.toInt())
        Ui.textCenter(c, "‹", hudBackRect.centerX(), hudBackRect.centerY(), Ui.dp(24f), Ui.TEXT, bold = true)

        // Fuel Bar (top center-left)
        val fuelLeft = hudBackRect.right + Ui.dp(10f)
        val fuelW = min(w * 0.34f, Ui.dp(168f))
        fuelBarRect.set(fuelLeft, Ui.dp(12f), fuelLeft + fuelW, Ui.dp(34f))
        Ui.roundRect(c, fuelBarRect, Ui.dp(9f), 0xBB1C2246.toInt())
        val fuelRatio = fuelGauge.value.coerceIn(0f, 1f)
        val fuelCol = when {
            fuel < 22f -> if ((previewTime * 6f).toInt() % 2 == 0) 0xFFFF3B5C.toInt() else 0xFFFF9F1C.toInt()
            fuel < 45f -> 0xFFFF9F1C.toInt()
            else -> 0xFF2EB872.toInt()
        }
        tmpRect.set(fuelBarRect.left + Ui.dp(3f), fuelBarRect.top + Ui.dp(3f), fuelBarRect.left + Ui.dp(3f) + (fuelW - Ui.dp(6f)) * fuelRatio, fuelBarRect.bottom - Ui.dp(3f))
        if (tmpRect.width() > Ui.dp(4f)) Ui.roundRect(c, tmpRect, Ui.dp(6f), fuelCol)
        Ui.textCenter(c, "FUEL", fuelBarRect.centerX(), fuelBarRect.centerY(), Ui.dp(10f), Ui.TEXT, bold = true)

        // Update cached HUD strings only when integers change
        val dInt = maxDistance.toInt()
        if (dInt != cachedDistInt) {
            cachedDistInt = dInt
            cachedDistStr = "${dInt}m"
        }
        if (runCoins != cachedRunCoinsInt) {
            cachedRunCoinsInt = runCoins
            cachedRunCoinsStr = "+$runCoins"
        }
        val bInt = bestMetersByStage[selectedStage]
        if (bInt != cachedBestInt || selectedStage != cachedBestStage) {
            cachedBestInt = bInt
            cachedBestStage = selectedStage
            cachedBestStr = "BEST ${bInt}m"
        }

        // Top-right Distance & Coins Pill
        val pillW = min(w * 0.34f, Ui.dp(160f))
        tmpRect.set(w - Ui.dp(12f) - pillW, Ui.dp(12f), w - Ui.dp(12f), Ui.dp(64f))
        Ui.roundRect(c, tmpRect, Ui.dp(12f), 0xBB1C2246.toInt())
        Ui.textLeft(c, cachedDistStr, tmpRect.left + Ui.dp(10f), tmpRect.top + Ui.dp(18f), Ui.dp(16f), Ui.TEXT, bold = true)
        Ui.textLeft(c, cachedBestStr, tmpRect.left + Ui.dp(10f), tmpRect.top + Ui.dp(37f), Ui.dp(11f), Ui.MUTED, bold = false)

        val popScale = 1f + (coinPopSpring.value - 1f).coerceIn(-0.15f, 0.35f)
        Ui.textCenter(c, cachedRunCoinsStr, tmpRect.right - Ui.dp(34f), tmpRect.centerY(), Ui.dp(15f) * popScale, 0xFFFFD166.toInt(), bold = true)

        // Analog SpringValue Speed / RPM Dial (bottom center)
        val dialR = if (isCompactLayout) Ui.dp(28f) else Ui.dp(34f)
        val dialCx = w * 0.5f
        val dialCy = h - Ui.dp(20f) - dialR
        pBody.color = 0xBB1C2246.toInt()
        c.drawCircle(dialCx, dialCy, dialR, pBody)
        pGaugeStroke.color = 0xFF39447A.toInt()
        pGaugeStroke.strokeWidth = Ui.dp(4f)
        tmpRect.set(dialCx - dialR * 0.78f, dialCy - dialR * 0.78f, dialCx + dialR * 0.78f, dialCy + dialR * 0.78f)
        c.drawArc(tmpRect, 140f, 260f, false, pGaugeStroke)

        val rpm = rpmGauge.value.coerceIn(0f, 1.05f)
        pGaugeStroke.color = if (rpm > 0.82f) 0xFFFF5C8A.toInt() else 0xFF2EB872.toInt()
        c.drawArc(tmpRect, 140f, 260f * rpm, false, pGaugeStroke)

        val needleDeg = (140f + 260f * rpm) * (PI.toFloat() / 180f)
        pBodyStroke.color = 0xFFFFD166.toInt()
        pBodyStroke.strokeWidth = Ui.dp(2.5f)
        c.drawLine(dialCx, dialCy, dialCx + cos(needleDeg) * dialR * 0.68f, dialCy + sin(needleDeg) * dialR * 0.68f, pBodyStroke)

        val spd = abs(carVx * 3.6f).toInt()
        if (spd != cachedSpeedInt) {
            cachedSpeedInt = spd
            cachedSpeedStr = "$spd"
        }
        Ui.textCenter(c, cachedSpeedStr, dialCx, dialCy + dialR * 0.42f, Ui.dp(11f), Ui.TEXT, bold = true)

        // Tactile Gas & Brake Pedals
        drawPedal(c, pedalLeftRect, "BRAKE", brakePedalSpring.value, 0xFFFF5C8A.toInt(), brakePressed)
        drawPedal(c, pedalRightRect, "GAS", gasPedalSpring.value, 0xFF2EB872.toInt(), gasPressed)
    }

    private fun drawPedal(c: Canvas, rect: RectF, label: String, pressAnim: Float, accent: Int, active: Boolean) {
        val shrink = pressAnim.coerceIn(0f, 1.2f) * Ui.dp(4f)
        tmpRect.set(rect.left + shrink, rect.top + shrink, rect.right - shrink, rect.bottom - shrink)
        Ui.roundRect(c, tmpRect, Ui.dp(16f), if (active) accent else 0xCC1C2246.toInt())
        pBodyStroke.color = accent
        pBodyStroke.strokeWidth = Ui.dp(2.5f)
        c.drawRoundRect(tmpRect, Ui.dp(16f), Ui.dp(16f), pBodyStroke)
        Ui.textCenter(c, label, tmpRect.centerX(), tmpRect.centerY(), Ui.dp(16f), Ui.TEXT, bold = true)
    }

    private fun drawMenuAndGarage(c: Canvas, w: Float, h: Float) {
        c.drawColor(Ui.BG)
        menuButtons.draw(c)

        // Header title & Coins
        Ui.textCenter(c, "HILL TORQUE", w * 0.5f, Ui.dp(32f), Ui.dp(20f), Ui.TEXT, bold = true)
        if (Progression.coins != cachedTotalCoinsInt) {
            cachedTotalCoinsInt = Progression.coins
            cachedTotalCoinsStr = "🪙 ${Progression.coins}"
        }
        Ui.textCenter(c, cachedTotalCoinsStr, w * 0.5f, Ui.dp(52f), Ui.dp(13f), 0xFFFFD166.toInt(), bold = true)

        // Stage selector pills
        for (i in 0 until STAGE_COUNT) {
            val r = stageRects[i]
            val sel = i == selectedStage
            Ui.roundRect(c, r, Ui.dp(10f), if (sel) Ui.ACCENT else Ui.CARD)
            Ui.textCenter(c, stageName(i), r.centerX(), r.centerY() - Ui.dp(6f), Ui.dp(11f), Ui.TEXT, bold = true)
            Ui.textCenter(c, "${bestMetersByStage[i]}m", r.centerX(), r.centerY() + Ui.dp(9f), Ui.dp(10f), if (sel) 0xFFFFD166.toInt() else Ui.MUTED, bold = false)
        }

        // Live Vehicle Preview Canvas area
        val wide = isWideLayout
        val previewLeft = Ui.dp(12f)
        val previewRight = if (wide) stageRects[STAGE_COUNT - 1].right else w - Ui.dp(12f)
        val previewTop = stageRects[0].bottom + Ui.dp(8f)
        val previewBottom = if (wide) btnDrive.rect.top - Ui.dp(8f) else vehicleRects[0].top - Ui.dp(8f)

        tmpRect.set(previewLeft, previewTop, previewRight, previewBottom)
        Ui.roundRect(c, tmpRect, Ui.dp(16f), 0xFF151A36.toInt())

        val previewSpec = vehicleSpecs[selectedVehicle]
        val prevScale = min(tmpRect.width() / 5.4f, tmpRect.height() / 3.4f).coerceIn(Ui.dp(16f), Ui.dp(34f))
        val pcx = tmpRect.centerX()
        val pcy = tmpRect.centerY() + prevScale * 0.1f
        val groundY = pcy + (previewSpec.restLen + previewSpec.wheelR - 0.14f) * prevScale
        pGroundCrust.color = when (selectedStage) {
            STAGE_DESERT -> 0xFFFFB74D.toInt()
            STAGE_MOON -> 0xFF8E9AAF.toInt()
            STAGE_BRIDGE -> 0xFF64DFDF.toInt()
            else -> 0xFF3CD070.toInt()
        }
        pGroundCrust.strokeWidth = Ui.dp(3f)
        c.drawLine(tmpRect.left + Ui.dp(16f), groundY, tmpRect.right - Ui.dp(16f), groundY, pGroundCrust)

        val w0x = pcx - previewSpec.wheelBaseHalf * prevScale
        val w1x = pcx + previewSpec.wheelBaseHalf * prevScale
        val w0y = groundY - previewSpec.wheelR * prevScale
        val w1y = groundY - previewSpec.wheelR * prevScale
        val bobY = sin(previewTime * 3.1f) * Ui.dp(2.5f)
        drawVehicle(c, previewSpec, selectedVehicle, pcx, pcy + bobY, sin(previewTime * 1.7f) * 0.03f, w0x, w0y, w1x, w1y, prevScale)

        // Vehicle Cards (4 unlockable vehicles)
        for (i in 0 until VEHICLE_COUNT) {
            val r = vehicleRects[i]
            val unlocked = isVehicleUnlocked(i)
            val sel = i == selectedVehicle
            val bgCol = when {
                sel -> vehicleSpecs[i].bodyColor
                unlocked -> Ui.CARD2
                else -> Ui.CARD
            }
            Ui.roundRect(c, r, Ui.dp(12f), bgCol)
            Ui.textCenter(c, vehicleSpecs[i].name, r.centerX(), r.centerY() - Ui.dp(9f), Ui.dp(13f), Ui.TEXT, bold = true)
            val sub = when {
                sel -> "EQUIPPED"
                unlocked -> "SELECT"
                else -> "UNLOCK 🪙${vehicleCost(i)}"
            }
            Ui.textCenter(c, sub, r.centerX(), r.centerY() + Ui.dp(10f), Ui.dp(10f), if (unlocked) 0xDDFFFFFF.toInt() else 0xFFFFD166.toInt(), bold = !unlocked)
        }

        // 5 Persistent Upgrade Parts
        for (i in PART_KEYS.indices) {
            val r = partRects[i]
            val rh = r.height()
            val lv = partLevel(PART_KEYS[i])
            val maxed = lv >= MAX_UPGRADE_LEVEL
            val cost = upgradeCost(lv)
            Ui.roundRect(c, r, Ui.dp(10f), Ui.CARD)
            val lblSize = min(Ui.dp(11f), rh * 0.20f)
            Ui.textCenter(c, PART_LABELS[i], r.centerX(), r.top + rh * 0.19f, lblSize, Ui.TEXT, bold = true)
            Ui.textCenter(c, "Lv$lv/$MAX_UPGRADE_LEVEL", r.centerX(), r.top + rh * 0.43f, lblSize, 0xFF00F5D4.toInt(), bold = true)

            // Progress pips
            val pipW = (r.width() - Ui.dp(14f)) / MAX_UPGRADE_LEVEL
            for (p in 0 until MAX_UPGRADE_LEVEL) {
                val px = r.left + Ui.dp(7f) + p * pipW
                tmpRect2.set(px + Ui.dp(1f), r.top + rh * 0.59f, px + pipW - Ui.dp(1f), r.top + rh * 0.67f)
                Ui.roundRect(c, tmpRect2, Ui.dp(2f), if (p < lv) 0xFF2EB872.toInt() else 0xFF2B325A.toInt())
            }
            val costLbl = if (maxed) "MAX" else "🪙$cost"
            val costCol = if (maxed) 0xFF2EB872.toInt() else if (Progression.coins >= cost) 0xFFFFD166.toInt() else Ui.MUTED
            Ui.textCenter(c, costLbl, r.centerX(), r.top + rh * 0.84f, min(Ui.dp(10f), rh * 0.18f), costCol, bold = true)
        }
    }

    private fun drawGameOverOverlay(c: Canvas, w: Float, h: Float) {
        pBody.color = 0xBB090C1C.toInt()
        c.drawRect(0f, 0f, w, h, pBody)
        Ui.roundRect(c, cardRect, Ui.dp(20f), Ui.CARD)

        val cx = cardRect.centerX()
        Ui.textCenter(c, crashReason.ifEmpty { "RUN COMPLETE" }, cx, cardRect.top + Ui.dp(36f), Ui.dp(24f), Ui.ACCENT2, bold = true)
        if (lastRunNewBest) {
            Ui.textCenter(c, "NEW STAGE RECORD!", cx, cardRect.top + Ui.dp(64f), Ui.dp(13f), 0xFF2EB872.toInt(), bold = true)
        } else {
            Ui.textCenter(c, "${stageName(selectedStage)} · ${vehicleName(selectedVehicle)}", cx, cardRect.top + Ui.dp(64f), Ui.dp(12f), Ui.MUTED, bold = false)
        }

        Ui.textCenter(c, "Distance: ${maxDistance.toInt()}m", cx, cardRect.top + Ui.dp(108f), Ui.dp(17f), Ui.TEXT, bold = true)
        Ui.textCenter(c, "Stunt Bonus: +$trickBonus", cx, cardRect.top + Ui.dp(140f), Ui.dp(15f), 0xFF00F5D4.toInt(), bold = true)
        Ui.textCenter(c, "Run Coins: +$runCoins 🪙", cx, cardRect.top + Ui.dp(172f), Ui.dp(16f), 0xFFFFD166.toInt(), bold = true)
        Ui.textCenter(c, "Total Score: $lastRunScore", cx, cardRect.top + Ui.dp(206f), Ui.dp(14f), Ui.MUTED, bold = false)

        gameOverButtons.draw(c)
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
