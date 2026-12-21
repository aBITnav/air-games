// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.driftedge3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Button
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.StatsStore
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.engine3d.Mesh3D
import com.airgames.engine3d.MeshBuilder
import com.airgames.engine3d.Shader3D
import com.airgames.games.GameInfo
import com.airgames.juice.FloatingTextPool
import com.airgames.juice.SpringValue
import com.airgames.juice.SurfaceTextures
import com.airgames.net.Session
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Drift Edge 3D: 1-thumb isometric 3D sky-track drifter with procedural neon/asphalt segments,
 * ramps, narrow bridges, razor-edge combos, 3D tire smoke, 8 unlockable 3D cars & garage boosters.
 */
class DriftEdge3DGame(app: AppView, session: Session) : Game3D(app, session) {

    data class TrackSegment(
        val index: Int,
        val dirX: Boolean,
        val length: Float,
        val width: Float,
        val rampDeltaY: Float,
        val isBridge: Boolean,
        val isRamp: Boolean,
        val hasCoin: Boolean,
        val isDoubleCoin: Boolean,
        val coinOffsetFrac: Float
    )

    companion object {
        val INFO = GameInfo(
            id = "driftedge3d",
            name = "Drift Edge 3D",
            tagline = "1-thumb isometric 3D sky-track drifter",
            color = 0xFFFFBE0B.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { a, s -> DriftEdge3DGame(a, s) }

        const val CAR_COUNT = 8
        const val BOOSTER_COUNT = 3
        const val BOOSTER_MAX_LEVEL = 5

        const val KEY_CAR_PREFIX = "de3d_car_"
        const val KEY_DOUBLE_COIN = "de3d_double_coin"
        const val KEY_EDGE_MAGNET = "de3d_edge_magnet"
        const val KEY_DRIFT_GRIP = "de3d_drift_grip"

        private const val TRACK_POOL = 28
        private const val PILLAR_POOL = 18
        private const val POPUP_QUEUE_CAP = 16

        private const val STATE_MENU = 0
        private const val STATE_PLAY = 1
        private const val STATE_OVER = 2
        private const val STATE_GARAGE = 3

        private val CAR_COSTS = intArrayOf(0, 60, 140, 240, 380, 550, 780, 1100)
        private val CAR_NAMES = arrayOf(
            "NEON DART",
            "APEX VIPER",
            "SOLAR GT",
            "CYBER WEDGE",
            "PHANTOM F1",
            "TITAN BUGGY",
            "VOLT HYPER",
            "ASTRAL CROWN"
        )
        private val CAR_COLORS = intArrayOf(
            0xFF00F5D4.toInt(),
            0xFFFF006E.toInt(),
            0xFFFFBE0B.toInt(),
            0xFF4F8CFF.toInt(),
            0xFFE63946.toInt(),
            0xFF2EB872.toInt(),
            0xFF9B5DE5.toInt(),
            0xFFFFD166.toInt()
        )
        private val CAR_ACCENTS = intArrayOf(
            0xFF4F8CFF.toInt(),
            0xFFFFBE0B.toInt(),
            0xFFFF5C8A.toInt(),
            0xFF00F5D4.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFFF9F1C.toInt(),
            0xFF00F5D4.toInt(),
            0xFFFF2A5F.toInt()
        )

        private val BOOSTER_KEYS = arrayOf(KEY_DOUBLE_COIN, KEY_EDGE_MAGNET, KEY_DRIFT_GRIP)
        private val BOOSTER_NAMES = arrayOf("DOUBLE COIN", "EDGE MAGNET", "DRIFT GRIP")
        private val BOOSTER_DESCS = arrayOf(
            "2x coin pickups & gold chance",
            "Pulls sky coins from afar",
            "Wider edge grip & snap turns"
        )
        private val BOOSTER_BASE_COSTS = intArrayOf(45, 40, 40)

        private val COMBO_LABELS = Array(11) { i ->
            if (i < 2) "" else "PERFECT DRIFT x$i"
        }
        private val RAZOR_LABELS = Array(11) { i ->
            if (i < 2) "RAZOR EDGE!" else "RAZOR EDGE x$i!"
        }

        private val TRACK_MEDALS = intArrayOf(150, 450, 1000, 2000)

        /** Pure-Kotlin deterministic car unlock cost helper (testable on JVM). */
        fun carUnlockCost(carIndex: Int): Int {
            if (carIndex <= 0) return 0
            return CAR_COSTS[carIndex.coerceAtMost(CAR_COUNT - 1)]
        }

        fun carName(carIndex: Int): String = CAR_NAMES[carIndex.coerceIn(0, CAR_COUNT - 1)]
        fun carColor(carIndex: Int): Int = CAR_COLORS[carIndex.coerceIn(0, CAR_COUNT - 1)]
        fun carAccent(carIndex: Int): Int = CAR_ACCENTS[carIndex.coerceIn(0, CAR_COUNT - 1)]

        fun boosterUpgradeCost(boosterIndex: Int, currentLevel: Int): Int {
            val base = BOOSTER_BASE_COSTS[boosterIndex.coerceIn(0, BOOSTER_COUNT - 1)]
            return base * (currentLevel.coerceAtLeast(0) + 1)
        }

        /**
         * Pure-Kotlin deterministic procedural track segment generator (testable on JVM).
         * Alternating segments form a non-self-intersecting isometric sky-track along +Z and +X.
         */
        fun generateTrackSegment(index: Int, seed: Int): TrackSegment =
            generateTrackSegment(index, seed.toLong())

        /**
         * Pure-Kotlin deterministic procedural track segment generator (testable on JVM).
         */
        fun generateTrackSegment(index: Int, seed: Long = 1337L): TrackSegment {
            val idx = index.coerceAtLeast(0)
            if (idx == 0) {
                return TrackSegment(
                    index = 0,
                    dirX = false,
                    length = 11.0f,
                    width = 3.8f,
                    rampDeltaY = 0f,
                    isBridge = false,
                    isRamp = false,
                    hasCoin = false,
                    isDoubleCoin = false,
                    coinOffsetFrac = 0.5f
                )
            }
            if (idx == 1) {
                return TrackSegment(
                    index = 1,
                    dirX = true,
                    length = 8.4f,
                    width = 3.6f,
                    rampDeltaY = 0f,
                    isBridge = false,
                    isRamp = false,
                    hasCoin = true,
                    isDoubleCoin = false,
                    coinOffsetFrac = 0.55f
                )
            }

            val h0 = mix64(seed xor (idx.toLong() * 0x9E3779B97F4A7C15UL.toLong()))
            val h1 = mix64(h0 xor 0xBF58476D1CE4E5B9UL.toLong())
            val h2 = mix64(h1 xor 0x94D049BB133111EBUL.toLong())

            val rLen = ((h0 and 0xFFFFL).toFloat() / 65535f)
            val rType = (((h0 ushr 16) and 0xFFFFL).toFloat() / 65535f)
            val rSlope = (((h1) and 0xFFFFL).toFloat() / 65535f)
            val rCoin = (((h1 ushr 16) and 0xFFFFL).toFloat() / 65535f)
            val rPos = ((h2 and 0xFFFFL).toFloat() / 65535f)

            val dirX = (idx and 1) == 1
            val tier = (idx / 12f).coerceIn(0f, 1f)

            val bridgeChance = 0.18f + tier * 0.16f
            val rampChance = 0.24f + tier * 0.08f
            val isBridge = idx >= 4 && rType < bridgeChance
            val isRamp = !isBridge && idx >= 3 && rType < (bridgeChance + rampChance)

            val baseLen = if (isBridge) {
                6.4f + rLen * 4.4f
            } else {
                (6.8f - tier * 1.4f) + rLen * (5.2f - tier * 1.2f)
            }
            val length = baseLen.coerceIn(4.8f, 12.2f)

            val width = if (isBridge) {
                (2.25f - tier * 0.25f).coerceIn(1.9f, 2.35f)
            } else {
                (3.55f - tier * 0.55f - (if (isRamp) 0.15f else 0f)).coerceIn(2.65f, 3.65f)
            }

            val rampDeltaY = if (isRamp) {
                if (rSlope < 0.58f) 1.25f else -1.15f
            } else {
                0f
            }

            val hasCoin = rCoin < (if (isBridge) 0.78f else 0.58f)
            val isDoubleCoin = hasCoin && (isBridge || rCoin < 0.18f)
            val coinOffsetFrac = 0.34f + rPos * 0.34f

            return TrackSegment(
                index = idx,
                dirX = dirX,
                length = length,
                width = width,
                rampDeltaY = rampDeltaY,
                isBridge = isBridge,
                isRamp = isRamp,
                hasCoin = hasCoin,
                isDoubleCoin = isDoubleCoin,
                coinOffsetFrac = coinOffsetFrac
            )
        }

        private fun mix64(x: Long): Long {
            var z = x + 0x9E3779B97F4A7C15UL.toLong()
            z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
            z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
            return z xor (z ushr 31)
        }
    }

    override var skyR = 0.05f
    override var skyG = 0.07f
    override var skyB = 0.18f
    override val fogDensity = 0.011f

    // 3D Meshes (created in onGlInit)
    private var boxMesh: Mesh3D? = null
    private var coinMesh: Mesh3D? = null
    private var turntableMesh: Mesh3D? = null
    private val carMeshes = arrayOfNulls<Mesh3D>(CAR_COUNT)

    // Persistence & State
    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("driftedge3d_best", 0)
    @Volatile private var selectedCar = prefs.getInt("driftedge3d_car", 0).coerceIn(0, CAR_COUNT - 1)
    @Volatile private var garageCarIndex = selectedCar

    @Volatile private var state = STATE_MENU
    @Volatile private var score = 0
    @Volatile private var runCoins = 0
    @Volatile private var combo = 1
    @Volatile private var bestRunCombo = 1
    @Volatile private var speed = 13.5f
    @Volatile private var holding = false
    @Volatile private var lastIsNewBest = false
    @Volatile private var lastMedal = StatsStore.MEDAL_NONE

    // Simulation state (GLThread)
    private var runSeed = 1337L
    private var runStartMs = 0L
    private var gameEnded = false
    @Volatile private var hasPlayedOnce = false
    @Volatile private var cachedDoubleCoinLv = 0
    @Volatile private var cachedMagnetLv = 0
    @Volatile private var cachedGripLv = 0
    private val carUnlockedFlags = BooleanArray(CAR_COUNT)
    private var carX = 0f
    private var carY = 0f
    private var carZ = 0f
    private var carVy = 0f
    private var carPitch = 0f
    private var carRoll = 0f
    private var headingDeg = 0f
    private var slipDeg = 0f
    private var falling = false
    private var fallTimer = 0f
    private var smokeCd = 0f
    private var coinSpin = 0f
    private var garageRot = 0f
    private var currentSegIndex = 0
    private var highestSegIndex = 0
    private var onGround = true
    private var currentSurfaceY = 0f
    private var attractHold = false

    // Pooled track segments
    private val segIndex = IntArray(TRACK_POOL)
    private val segDirX = BooleanArray(TRACK_POOL)
    private val segStartX = FloatArray(TRACK_POOL)
    private val segStartY = FloatArray(TRACK_POOL)
    private val segStartZ = FloatArray(TRACK_POOL)
    private val segEndX = FloatArray(TRACK_POOL)
    private val segEndY = FloatArray(TRACK_POOL)
    private val segEndZ = FloatArray(TRACK_POOL)
    private val segLen = FloatArray(TRACK_POOL)
    private val segWidth = FloatArray(TRACK_POOL)
    private val segBridge = BooleanArray(TRACK_POOL)
    private val segRamp = BooleanArray(TRACK_POOL)
    private val segCoinActive = BooleanArray(TRACK_POOL)
    private val segCoinDouble = BooleanArray(TRACK_POOL)
    private val segCoinX = FloatArray(TRACK_POOL)
    private val segCoinY = FloatArray(TRACK_POOL)
    private val segCoinZ = FloatArray(TRACK_POOL)
    private val segTex = IntArray(TRACK_POOL)
    private val segColor = IntArray(TRACK_POOL)
    private val segRailColor = IntArray(TRACK_POOL)
    private var nextGenIndex = 0
    private var tailX = 0f
    private var tailY = 0f
    private var tailZ = 0f

    // Floating background neon sky pillars
    private val pilX = FloatArray(PILLAR_POOL)
    private val pilY = FloatArray(PILLAR_POOL)
    private val pilZ = FloatArray(PILLAR_POOL)
    private val pilH = FloatArray(PILLAR_POOL)
    private val pilW = FloatArray(PILLAR_POOL)
    private val pilCol = IntArray(PILLAR_POOL)

    // Pre-allocated thread-safe popup bridge from GLThread -> UI Thread FloatingTextPool
    private val popLock = Any()
    private val popTexts = Array(POPUP_QUEUE_CAP) { "" }
    private val popColors = IntArray(POPUP_QUEUE_CAP)
    private val popScales = FloatArray(POPUP_QUEUE_CAP)
    private val popYBias = FloatArray(POPUP_QUEUE_CAP)
    private var popHead = 0
    private var popTail = 0

    // HUD & JuiceKit (UI Thread)
    private val floatingText = FloatingTextPool(24)
    private val scoreSpring = SpringValue(1f, stiffness = 320f, damping = 16f)
    private val comboSpring = SpringValue(1f, stiffness = 340f, damping = 15f)
    private var lastHudTick = 0L
    private var lastUiDrawNs = 0L

    // Cached HUD strings (updated only when underlying int changes -> zero alloc in draw())
    private var cachedScore = -1
    private var cachedScoreText = "0"
    private var cachedCoins = -1
    private var cachedCoinsText = "🪙 0"
    private var cachedBest = -1
    private var cachedBestText = "BEST 0"
    private var cachedWallet = -1
    private var cachedWalletText = "🪙 100"
    private var cachedCarIdx = -1
    private var cachedCarUnlocked = false
    private var cachedCarTitle = "NEON DART"
    private var cachedCarStatus = "EQUIPPED"
    private var cachedOverSummary = "Coins +0  ·  Max Combo x1"
    private var cachedOverBest = "BEST 0"
    private var cachedMedalText = ""
    private val cachedBoosterLabels = Array(BOOSTER_COUNT) { "" }
    private val cachedBoosterLv = IntArray(BOOSTER_COUNT) { -1 }

    // Pre-allocated UI geometry & paints
    private val backBtn = Button("‹", 0x9912162E.toInt()) { onBackPressedAction() }
    private val playBtn = Button("DRIFT NOW", 0xFFFFBE0B.toInt(), "Hold to drift +X · Release for +Z") { startGame() }
    private val garageBtn = Button("GARAGE", 0xFF4F8CFF.toInt(), "8 Cars · Boosters") { openGarage() }
    private val diffBtn = Button("NORMAL", Progression.diffColor) { cycleDiff() }
    private val retryBtn = Button("DRIFT AGAIN", 0xFFFFBE0B.toInt()) { startGame() }
    private val overGarageBtn = Button("GARAGE", 0xFF4F8CFF.toInt()) { openGarage() }

    private val prevCarBtn = Button("‹", 0xFF262D5A.toInt()) { stepGarageCar(-1) }
    private val nextCarBtn = Button("›", 0xFF262D5A.toInt()) { stepGarageCar(1) }
    private val carActionBtn = Button("EQUIPPED", 0xFF2EB872.toInt()) { onCarAction() }
    private val boosterBtns = Array(BOOSTER_COUNT) { i ->
        Button(BOOSTER_NAMES[i], 0xFF262D5A.toInt(), BOOSTER_DESCS[i]) { buyBooster(i) }
    }
    private val garagePlayBtn = Button("DRIVE", 0xFFFFBE0B.toInt()) { startGame() }

    private val touchSet = ButtonSet()
    private val topHudPill = RectF()
    private val walletPill = RectF()
    private val comboPill = RectF()
    private val cardRect = RectF()
    private val garagePanelRect = RectF()
    private val swatchRect = RectF()
    private val barBgRect = RectF()
    private val barFillRect = RectF()
    private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    init {
        cameraRig.baseFov = 54f
        cameraRig.fov = 54f
        targetFov = 54f
        refreshUpgradeCache()
        if (!isCarUnlocked(selectedCar)) {
            selectedCar = 0
            garageCarIndex = 0
        }
        refreshDiffButton()
        resetTrack(1337L)
        initPillars()
    }

    private fun refreshUpgradeCache() {
        cachedDoubleCoinLv = Progression.getUpgradeLevel(KEY_DOUBLE_COIN).coerceIn(0, BOOSTER_MAX_LEVEL)
        cachedMagnetLv = Progression.getUpgradeLevel(KEY_EDGE_MAGNET).coerceIn(0, BOOSTER_MAX_LEVEL)
        cachedGripLv = Progression.getUpgradeLevel(KEY_DRIFT_GRIP).coerceIn(0, BOOSTER_MAX_LEVEL)
        for (i in 0 until CAR_COUNT) {
            carUnlockedFlags[i] = i == 0 || Progression.getUpgradeLevel("$KEY_CAR_PREFIX$i") > 0
        }
    }

    private fun isCarUnlocked(idx: Int): Boolean =
        idx <= 0 || carUnlockedFlags[idx.coerceIn(0, CAR_COUNT - 1)]

    private fun doubleCoinLevel(): Int = cachedDoubleCoinLv
    private fun magnetLevel(): Int = cachedMagnetLv
    private fun gripLevel(): Int = cachedGripLv
    private fun boosterLevel(idx: Int): Int = when (idx) {
        0 -> cachedDoubleCoinLv
        1 -> cachedMagnetLv
        else -> cachedGripLv
    }

    private fun refreshDiffButton() {
        diffBtn.label = Progression.diffName
        diffBtn.color = Progression.diffColor
    }

    private fun cycleDiff() {
        Progression.cycleDifficulty()
        refreshDiffButton()
        app.invalidate()
    }

    private fun onBackPressedAction() {
        if (state == STATE_GARAGE) {
            state = STATE_MENU
            app.invalidate()
        } else {
            app.back()
        }
    }

    override fun onBack(): Boolean {
        if (state == STATE_GARAGE) {
            state = STATE_MENU
            app.invalidate()
            return true
        }
        return false
    }

    private fun openGarage() {
        refreshUpgradeCache()
        garageCarIndex = selectedCar
        cachedCarIdx = -1
        for (i in 0 until BOOSTER_COUNT) cachedBoosterLv[i] = -1
        state = STATE_GARAGE
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        app.invalidate()
    }

    private fun stepGarageCar(delta: Int) {
        garageCarIndex = (garageCarIndex + delta + CAR_COUNT) % CAR_COUNT
        cachedCarIdx = -1
        app.invalidate()
    }

    private fun onCarAction() {
        val idx = garageCarIndex
        if (isCarUnlocked(idx)) {
            selectedCar = idx
            prefs.edit().putInt("driftedge3d_car", selectedCar).apply()
            SoundEngine.perfect(3)
            queuePopup("EQUIPPED ${carName(idx)}", carColor(idx), 1.0f, 0.25f)
        } else {
            val cost = carUnlockCost(idx)
            if (Progression.upgradeItem("$KEY_CAR_PREFIX$idx", 1, cost)) {
                selectedCar = idx
                prefs.edit().putInt("driftedge3d_car", selectedCar).apply()
                SoundEngine.win()
                SoundEngine.haptic(app, heavy = true)
                queuePopup("UNLOCKED ${carName(idx)}!", 0xFFFFD166.toInt(), 1.15f, 0.25f)
            } else {
                SoundEngine.hit()
                queuePopup("NEED $cost 🪙", 0xFFFF5C8A.toInt(), 1.0f, 0.25f)
            }
        }
        refreshUpgradeCache()
        cachedCarIdx = -1
        cachedWallet = -1
        app.invalidate()
    }

    private fun buyBooster(i: Int) {
        val key = BOOSTER_KEYS[i]
        val lv = Progression.getUpgradeLevel(key)
        if (lv >= BOOSTER_MAX_LEVEL) {
            SoundEngine.click()
            return
        }
        val cost = boosterUpgradeCost(i, lv)
        if (Progression.upgradeItem(key, BOOSTER_MAX_LEVEL, cost)) {
            SoundEngine.merge(lv + 2)
            SoundEngine.haptic(app, heavy = true)
            queuePopup("${BOOSTER_NAMES[i]} LV.${lv + 1}!", 0xFF00F5D4.toInt(), 1.08f, 0.45f)
        } else {
            SoundEngine.hit()
            queuePopup("NEED $cost 🪙", 0xFFFF5C8A.toInt(), 1.0f, 0.45f)
        }
        refreshUpgradeCache()
        cachedBoosterLv[i] = -1
        cachedWallet = -1
        app.invalidate()
    }

    private fun initPillars() {
        for (i in 0 until PILLAR_POOL) {
            val k = i + 1
            val s = mix64(k.toLong() * 7919L)
            val off = (((s and 0xFFL).toFloat() / 255f) - 0.5f) * 28f
            val dist = k * 7.5f
            pilX[i] = dist + off
            pilZ[i] = dist - off
            pilH[i] = 10f + ((s ushr 8) and 0xFFL).toFloat() / 255f * 22f
            pilY[i] = -14f - ((s ushr 16) and 0xFFL).toFloat() / 255f * 8f
            pilW[i] = 1.8f + ((s ushr 24) and 0xFFL).toFloat() / 255f * 2.4f
            pilCol[i] = if (i % 3 == 0) 0xFF1F2752.toInt() else if (i % 3 == 1) 0xFF281E4D.toInt() else 0xFF173054.toInt()
        }
    }

    private fun resetTrack(seed: Long) {
        runSeed = seed
        nextGenIndex = 0
        tailX = 0f
        tailY = 0f
        tailZ = -2.5f
        for (slot in 0 until TRACK_POOL) {
            fillSegmentSlot(slot, nextGenIndex++)
        }
        carX = 0f
        carY = 0f
        carZ = 0f
        carVy = 0f
        carPitch = 0f
        carRoll = 0f
        headingDeg = 0f
        slipDeg = 0f
        falling = false
        fallTimer = 0f
        smokeCd = 0f
        currentSegIndex = 0
        highestSegIndex = 0
        onGround = true
        currentSurfaceY = 0f
        holding = false
        attractHold = false
    }

    private fun fillSegmentSlot(slot: Int, index: Int) {
        val seg = generateTrackSegment(index, runSeed)
        segIndex[slot] = seg.index
        segDirX[slot] = seg.dirX
        segStartX[slot] = tailX
        segStartY[slot] = tailY
        segStartZ[slot] = tailZ
        segLen[slot] = seg.length
        segWidth[slot] = seg.width
        segBridge[slot] = seg.isBridge
        segRamp[slot] = seg.isRamp

        val nextY = (tailY + seg.rampDeltaY).coerceIn(-4.5f, 6.5f)
        val ex = if (seg.dirX) tailX + seg.length else tailX
        val ez = if (seg.dirX) tailZ else tailZ + seg.length
        segEndX[slot] = ex
        segEndY[slot] = nextY
        segEndZ[slot] = ez

        segCoinActive[slot] = seg.hasCoin
        val dcBoost = doubleCoinLevel() > 0 && ((seg.index + runSeed.toInt()) and 1) == 0
        segCoinDouble[slot] = seg.isDoubleCoin || dcBoost
        val t = seg.coinOffsetFrac
        segCoinX[slot] = tailX + (ex - tailX) * t
        segCoinY[slot] = tailY + (nextY - tailY) * t + 0.9f
        segCoinZ[slot] = tailZ + (ez - tailZ) * t

        segTex[slot] = when {
            seg.isBridge -> SurfaceTextures.TEX_ASPHALT
            seg.isRamp -> SurfaceTextures.TEX_NEON_GRID
            (seg.index and 3) == 2 -> SurfaceTextures.TEX_ASPHALT
            else -> SurfaceTextures.TEX_NEON_GRID
        }
        segColor[slot] = when {
            seg.isBridge -> 0xFFCBD5E1.toInt()
            seg.isRamp -> 0xFFE0B1FF.toInt()
            segTex[slot] == SurfaceTextures.TEX_ASPHALT -> 0xFFCBD5E1.toInt()
            else -> 0xFFD0F4FF.toInt()
        }
        segRailColor[slot] = when {
            seg.isBridge -> 0xFFFFBE0B.toInt()
            seg.isRamp -> 0xFFFF006E.toInt()
            seg.dirX -> 0xFF00F5D4.toInt()
            else -> 0xFF4F8CFF.toInt()
        }

        tailX = ex
        tailY = nextY
        tailZ = ez
    }

    private fun startGame() {
        refreshUpgradeCache()
        score = 0
        runCoins = 0
        combo = 1
        bestRunCombo = 1
        lastIsNewBest = false
        lastMedal = StatsStore.MEDAL_NONE
        gameEnded = false
        speed = 13.5f * Progression.speedMult
        targetFov = 54f
        cameraRig.reset()
        cameraRig.baseFov = 54f
        cameraRig.fov = 54f
        hitStop.reset()
        floatingText.clear()
        clearPopupQueue()
        resetTrack(System.nanoTime())
        runStartMs = System.currentTimeMillis()
        state = STATE_PLAY
        if (hasPlayedOnce) {
            GameStats.recordPlayStart(INFO.id, INFO.category)
        }
        hasPlayedOnce = true
        SoundEngine.setMood(SoundEngine.Mood.ACTION)
        SoundEngine.setIntensity(0.45f)
        SoundEngine.boost()
        SoundEngine.haptic(app, heavy = false)
        app.postInvalidate()
    }

    private fun queuePopup(text: String, color: Int, scale: Float, yBias: Float) {
        synchronized(popLock) {
            val next = (popTail + 1) % POPUP_QUEUE_CAP
            if (next == popHead) popHead = (popHead + 1) % POPUP_QUEUE_CAP
            popTexts[popTail] = text
            popColors[popTail] = color
            popScales[popTail] = scale
            popYBias[popTail] = yBias
            popTail = next
        }
    }

    private fun clearPopupQueue() {
        synchronized(popLock) {
            popHead = 0
            popTail = 0
        }
    }

    private fun drainPopupsToFloatingPool() {
        if (width <= 0 || height <= 0) return
        synchronized(popLock) {
            while (popHead != popTail) {
                val px = width * 0.5f
                val py = height * popYBias[popHead]
                floatingText.spawn(px, py, popTexts[popHead], popColors[popHead], popScales[popHead], 0.90f)
                popHead = (popHead + 1) % POPUP_QUEUE_CAP
            }
        }
    }

    override fun onGlInit() {
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
        coinMesh = MeshBuilder().torus(0.38f, 0.13f, 14, 8, 1f, 0.86f, 0.15f).build()
        turntableMesh = MeshBuilder().cylinder(2.2f, 0.28f, 24, 0.22f, 0.28f, 0.58f).build()

        for (i in 0 until CAR_COUNT) {
            carMeshes[i] = buildCarMesh(i)
        }
    }

    private fun buildCarMesh(index: Int): Mesh3D {
        val c = carColor(index)
        val r = ((c ushr 16) and 0xFF) / 255f
        val g = ((c ushr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val ac = carAccent(index)
        val ar = ((ac ushr 16) and 0xFF) / 255f
        val ag = ((ac ushr 8) and 0xFF) / 255f
        val ab = (ac and 0xFF) / 255f
        val mb = MeshBuilder()

        when (index) {
            0 -> { // Neon Dart (sleek sport coupe)
                mb.car(r, g, b)
                mb.box(0.34f, 0.08f, 2.3f, ar, ag, ab, 0f, 0.65f, -0.05f)
            }
            1 -> { // Apex Viper (wide GT with big twin-strut wing)
                mb.box(1.42f, 0.36f, 2.65f, r, g, b, 0f, 0.38f, 0f)
                mb.box(1.06f, 0.36f, 1.15f, 0.12f, 0.16f, 0.30f, 0f, 0.72f, 0.12f)
                mb.box(1.52f, 0.09f, 0.36f, ar, ag, ab, 0f, 0.96f, 1.18f)
                mb.box(0.10f, 0.34f, 0.16f, ar, ag, ab, -0.45f, 0.76f, 1.18f)
                mb.box(0.10f, 0.34f, 0.16f, ar, ag, ab, 0.45f, 0.76f, 1.18f)
                addTires(mb, 0.70f, 0.48f, 0.82f)
                addHeadTaillights(mb, 1.32f, -1.32f)
            }
            2 -> { // Solar GT (low wedge supercar + center dorsal fin)
                mb.box(1.38f, 0.32f, 2.70f, r, g, b, 0f, 0.34f, 0f)
                mb.box(0.98f, 0.30f, 1.05f, 0.14f, 0.18f, 0.34f, 0f, 0.64f, 0.02f)
                mb.box(0.12f, 0.36f, 1.10f, ar, ag, ab, 0f, 0.78f, 0.58f)
                mb.box(1.36f, 0.10f, 0.24f, ar, ag, ab, 0f, 0.50f, -1.26f)
                addTires(mb, 0.68f, 0.44f, 0.84f)
                addHeadTaillights(mb, 1.35f, -1.35f)
            }
            3 -> { // Cyber Wedge (angular armored interceptor)
                mb.box(1.40f, 0.42f, 2.50f, r, g, b, 0f, 0.44f, 0f)
                mb.box(1.20f, 0.38f, 1.45f, ar, ag, ab, 0f, 0.78f, -0.05f)
                mb.box(1.38f, 0.14f, 0.26f, 0.10f, 0.12f, 0.20f, 0f, 0.60f, -1.16f)
                addTires(mb, 0.72f, 0.54f, 0.78f)
                addHeadTaillights(mb, 1.26f, -1.26f)
            }
            4 -> { // Phantom F1 (open-wheel formula racer)
                mb.box(0.76f, 0.34f, 2.75f, r, g, b, 0f, 0.36f, 0f)
                mb.box(0.56f, 0.30f, 0.82f, 0.14f, 0.18f, 0.30f, 0f, 0.64f, 0.10f)
                mb.box(1.56f, 0.08f, 0.42f, ar, ag, ab, 0f, 0.24f, -1.28f)
                mb.box(1.44f, 0.10f, 0.38f, ar, ag, ab, 0f, 0.82f, 1.22f)
                addTires(mb, 0.72f, 0.52f, 0.88f)
                addHeadTaillights(mb, 1.38f, -1.38f)
            }
            5 -> { // Titan Buggy (lifted neon off-road rover)
                mb.box(1.36f, 0.48f, 2.35f, r, g, b, 0f, 0.54f, 0f)
                mb.box(1.08f, 0.42f, 1.15f, 0.16f, 0.22f, 0.34f, 0f, 0.94f, 0.08f)
                mb.box(1.16f, 0.14f, 0.22f, ar, ag, ab, 0f, 1.20f, -0.30f)
                addTires(mb, 0.76f, 0.62f, 0.78f)
                addHeadTaillights(mb, 1.18f, -1.18f)
            }
            6 -> { // Volt Hyper (twin-pod electric speedster)
                mb.box(0.44f, 0.34f, 2.65f, r, g, b, -0.44f, 0.38f, 0f)
                mb.box(0.44f, 0.34f, 2.65f, r, g, b, 0.44f, 0.38f, 0f)
                mb.box(0.92f, 0.26f, 1.75f, ar, ag, ab, 0f, 0.46f, 0.08f)
                mb.box(0.74f, 0.32f, 1.05f, 0.14f, 0.24f, 0.42f, 0f, 0.72f, 0.04f)
                addTires(mb, 0.70f, 0.46f, 0.84f)
                addHeadTaillights(mb, 1.32f, -1.32f)
            }
            else -> { // Astral Crown (gold hypercar with twin fins)
                mb.box(1.42f, 0.36f, 2.75f, r, g, b, 0f, 0.38f, 0f)
                mb.box(1.00f, 0.34f, 1.20f, 0.18f, 0.14f, 0.26f, 0f, 0.70f, 0.05f)
                mb.box(0.12f, 0.42f, 0.72f, ar, ag, ab, -0.58f, 0.76f, 0.96f)
                mb.box(0.12f, 0.42f, 0.72f, ar, ag, ab, 0.58f, 0.76f, 0.96f)
                mb.box(1.48f, 0.10f, 0.32f, 1f, 0.95f, 0.75f, 0f, 0.96f, 1.22f)
                addTires(mb, 0.72f, 0.48f, 0.86f)
                addHeadTaillights(mb, 1.38f, -1.38f)
            }
        }
        return mb.build()
    }

    private fun addTires(mb: MeshBuilder, tx: Float, tireSize: Float, tz: Float) {
        val wc = 0.14f
        val ty = tireSize * 0.5f
        mb.box(0.28f, tireSize, tireSize * 1.12f, wc, wc, wc, -tx, ty, -tz)
        mb.box(0.28f, tireSize, tireSize * 1.12f, wc, wc, wc, tx, ty, -tz)
        mb.box(0.28f, tireSize, tireSize * 1.12f, wc, wc, wc, -tx, ty, tz)
        mb.box(0.28f, tireSize, tireSize * 1.12f, wc, wc, wc, tx, ty, tz)
    }

    private fun addHeadTaillights(mb: MeshBuilder, rearZ: Float, frontZ: Float) {
        mb.box(0.32f, 0.12f, 0.08f, 1f, 0.18f, 0.25f, -0.44f, 0.44f, rearZ)
        mb.box(0.32f, 0.12f, 0.08f, 1f, 0.18f, 0.25f, 0.44f, 0.44f, rearZ)
        mb.box(0.28f, 0.10f, 0.08f, 0.85f, 0.98f, 1f, -0.42f, 0.42f, frontZ)
        mb.box(0.28f, 0.10f, 0.08f, 0.85f, 0.98f, 1f, 0.42f, 0.42f, frontZ)
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val box = boxMesh ?: return
        val coin = coinMesh ?: return

        coinSpin += dt * 190f
        if (state == STATE_GARAGE) {
            renderGarageFrame(dt, shader, box)
            return
        }

        // Shift sky atmosphere smoothly with distance/score
        val biomePhase = (score % 1200) / 1200f
        skyR = 0.05f + 0.06f * sin(biomePhase * 2f * PI.toFloat()).coerceAtLeast(0f)
        skyG = 0.06f + 0.04f * sin((biomePhase + 0.33f) * 2f * PI.toFloat()).coerceAtLeast(0f)
        skyB = 0.17f + 0.08f * sin((biomePhase + 0.66f) * 2f * PI.toFloat()).coerceAtLeast(0f)

        if (state == STATE_MENU) {
            stepAttractMode(dt)
        } else if (state == STATE_PLAY && dt > 0f) {
            stepGameplay(dt)
        } else if (state == STATE_OVER && dt > 0f && falling) {
            stepFalling(dt)
        }

        // Recycle pillars ahead of car
        val carMid = (carX + carZ) * 0.5f
        for (i in 0 until PILLAR_POOL) {
            val pMid = (pilX[i] + pilZ[i]) * 0.5f
            if (pMid < carMid - 32f) {
                pilX[i] += PILLAR_POOL * 7.5f
                pilZ[i] += PILLAR_POOL * 7.5f
            }
        }

        // Isometric follow camera
        val rad = Math.toRadians(headingDeg.toDouble()).toFloat()
        val fwdX = sin(rad)
        val fwdZ = cos(rad)
        val camYBase = if (falling) currentSurfaceY else carY
        val camEx = carX - 9.2f + shakeOffsetX()
        val camEy = camYBase + 13.4f + shakeOffsetY()
        val camEz = carZ - 9.2f
        val camCx = carX + 3.4f + fwdX * 1.1f
        val camCy = camYBase + 0.3f
        val camCz = carZ + 3.4f + fwdZ * 1.1f

        mat.setCamera(camEx, camEy, camEz, camCx, camCy, camCz)
        shader.setCameraPos(camEx, camEy, camEz)
        shader.setLight(-0.42f, 0.92f, -0.25f)

        // Draw sky pillars
        for (i in 0 until PILLAR_POOL) {
            mat.draw(
                shader, box,
                pilX[i], pilY[i] + pilH[i] * 0.5f, pilZ[i],
                pilW[i], pilH[i], pilW[i],
                tintHex = pilCol[i]
            )
            mat.draw(
                shader, box,
                pilX[i], pilY[i] + pilH[i] + 0.14f, pilZ[i],
                pilW[i] + 0.18f, 0.22f, pilW[i] + 0.18f,
                tintHex = if (i % 2 == 0) 0xFF00F5D4.toInt() else 0xFFFF006E.toInt(),
                emissive = 0.72f
            )
        }

        // Draw sky-track segments
        for (slot in 0 until TRACK_POOL) {
            drawSegment(shader, box, coin, slot)
        }

        // Draw contact shadow under car when near track height
        shadowMesh?.let { sh ->
            if (!falling || carY > currentSurfaceY - 1.6f) {
                val hAbove = (carY - currentSurfaceY).coerceAtLeast(0f)
                val alpha = (0.52f - hAbove * 0.22f).coerceIn(0.06f, 0.52f)
                val radBlob = 1.25f + hAbove * 0.18f
                mat.drawContactShadow(shader, sh, carX, currentSurfaceY, carZ, radius = radBlob, alpha = alpha)
            }
        }

        // Draw Player Car
        val activeCarMesh = carMeshes[selectedCar] ?: carMeshes[0]
        if (activeCarMesh != null) {
            val carRotY = 180f + headingDeg + slipDeg
            mat.draw(
                shader, activeCarMesh,
                carX, carY, carZ,
                0.88f, 0.88f, 0.88f,
                rotX = carPitch,
                rotY = carRotY,
                rotZ = carRoll
            )
        }

        val now = System.currentTimeMillis()
        if (now - lastHudTick > 45L) {
            lastHudTick = now
            app.postInvalidate()
        }
    }

    private fun renderGarageFrame(dt: Float, shader: Shader3D, box: Mesh3D) {
        garageRot = (garageRot + dt * 52f) % 360f
        targetFov = 48f

        val camEx = 0f + shakeOffsetX()
        val camEy = 2.9f + shakeOffsetY()
        val camEz = 5.6f
        mat.setCamera(camEx, camEy, camEz, 0f, 0.75f, 0f)
        shader.setCameraPos(camEx, camEy, camEz)
        shader.setLight(0.45f, 0.9f, 0.6f)

        // Glowing garage floor grid
        mat.draw(
            shader, box,
            0f, -0.55f, -4f,
            18f, 0.8f, 18f,
            tintHex = 0xFFD0F4FF.toInt(),
            gridMode = 1f,
            texId = textureId(SurfaceTextures.TEX_NEON_GRID),
            uvScale = 4f
        )

        // Rotating turntable pedestal
        val unlocked = isCarUnlocked(garageCarIndex)
        val ringTint = if (unlocked) carColor(garageCarIndex) else 0xFF4B5582.toInt()
        turntableMesh?.let { tt ->
            mat.draw(shader, tt, 0f, 0.05f, 0f, 1f, 1f, 1f, rotY = garageRot, tintHex = ringTint, emissive = if (unlocked) 0.45f else 0.1f)
        }
        shadowMesh?.let { sh ->
            mat.drawContactShadow(shader, sh, 0f, 0.19f, 0f, radius = 1.65f, alpha = 0.55f)
        }

        val previewMesh = carMeshes[garageCarIndex] ?: carMeshes[0]
        if (previewMesh != null) {
            val tint = if (unlocked) 0xFFFFFFFF.toInt() else 0xFF7B85A8.toInt()
            mat.draw(
                shader, previewMesh,
                0f, 0.20f, 0f,
                1.18f, 1.18f, 1.18f,
                rotY = garageRot + 145f,
                tintHex = tint,
                emissive = if (unlocked) 0.18f else 0.02f
            )
        }

        val now = System.currentTimeMillis()
        if (now - lastHudTick > 50L) {
            lastHudTick = now
            app.postInvalidate()
        }
    }

    private fun drawSegment(shader: Shader3D, box: Mesh3D, coin: Mesh3D, slot: Int) {
        val sx = segStartX[slot]
        val sy = segStartY[slot]
        val sz = segStartZ[slot]
        val ex = segEndX[slot]
        val ey = segEndY[slot]
        val ez = segEndZ[slot]
        val len = segLen[slot]
        val w = segWidth[slot]
        val dirX = segDirX[slot]
        val isRamp = segRamp[slot]
        val isBridge = segBridge[slot]

        val dy = ey - sy
        val mx = (sx + ex) * 0.5f
        val my = (sy + ey) * 0.5f
        val mz = (sz + ez) * 0.5f
        val totalLen = len + w
        val slopeLen = sqrt(len * len + dy * dy).coerceAtLeast(0.1f)
        val slopeDeg = Math.toDegrees(atan2(dy.toDouble(), len.toDouble())).toFloat()
        val yJitter = (segIndex[slot] and 1) * 0.004f
        val tex = textureId(segTex[slot])

        if (dirX) {
            val rotZ = if (isRamp) slopeDeg else 0f
            val slabLen = if (isRamp) slopeLen + w * 0.55f else totalLen
            mat.draw(
                shader, box,
                mx, my - 0.36f - yJitter, mz,
                slabLen, 0.72f, w,
                rotZ = rotZ,
                tintHex = segColor[slot],
                gridMode = if (tex == 0) 2f else 0f,
                texId = tex,
                uvScale = if (isBridge) 2f else 1f
            )
            // Neon under-trim / bridge edge rails
            mat.draw(
                shader, box,
                mx, my - 0.76f - yJitter, mz,
                slabLen + 0.06f, 0.12f, w + 0.14f,
                rotZ = rotZ,
                tintHex = segRailColor[slot],
                emissive = 0.72f
            )
            if (isBridge) {
                mat.draw(shader, box, mx, my + 0.09f, mz - w * 0.5f, slabLen, 0.14f, 0.12f, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.85f)
                mat.draw(shader, box, mx, my + 0.09f, mz + w * 0.5f, slabLen, 0.14f, 0.12f, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.85f)
            }
        } else {
            val rotX = if (isRamp) -slopeDeg else 0f
            val slabLen = if (isRamp) slopeLen + w * 0.55f else totalLen
            mat.draw(
                shader, box,
                mx, my - 0.36f - yJitter, mz,
                w, 0.72f, slabLen,
                rotX = rotX,
                tintHex = segColor[slot],
                gridMode = if (tex == 0) 2f else 0f,
                texId = tex,
                uvScale = if (isBridge) 2f else 1f
            )
            mat.draw(
                shader, box,
                mx, my - 0.76f - yJitter, mz,
                w + 0.14f, 0.12f, slabLen + 0.06f,
                rotX = rotX,
                tintHex = segRailColor[slot],
                emissive = 0.72f
            )
            if (isBridge) {
                mat.draw(shader, box, mx - w * 0.5f, my + 0.09f, mz, 0.12f, 0.14f, slabLen, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.85f)
                mat.draw(shader, box, mx + w * 0.5f, my + 0.09f, mz, 0.12f, 0.14f, slabLen, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.85f)
            }
        }

        // Corner cap node on ramps so junctions are flush
        if (isRamp) {
            mat.draw(
                shader, box,
                ex, ey - 0.36f, ez,
                w, 0.72f, w,
                tintHex = segColor[slot],
                texId = tex
            )
        }

        // Collectible Coin + contact shadow
        if (segCoinActive[slot]) {
            val cx = segCoinX[slot]
            val cy = segCoinY[slot]
            val cz = segCoinZ[slot]
            val groundCy = cy - 0.9f
            val bob = sin((coinSpin * 0.04f + slot).toDouble()).toFloat() * 0.14f
            val isDouble = segCoinDouble[slot]

            shadowMesh?.let { sh ->
                mat.drawContactShadow(shader, sh, cx, groundCy, cz, radius = if (isDouble) 0.65f else 0.48f, alpha = 0.32f)
            }

            if (isDouble) {
                mat.draw(
                    shader, coin,
                    cx, cy + bob, cz,
                    1.22f, 1.22f, 1.22f,
                    rotY = coinSpin + slot * 25f,
                    tintHex = 0xFFFF006E.toInt(),
                    emissive = 0.75f
                )
                mat.draw(
                    shader, coin,
                    cx, cy + bob + 0.24f, cz,
                    0.82f, 0.82f, 0.82f,
                    rotY = -coinSpin + slot * 25f,
                    tintHex = 0xFFFFD166.toInt(),
                    emissive = 0.85f
                )
            } else {
                mat.draw(
                    shader, coin,
                    cx, cy + bob, cz,
                    1f, 1f, 1f,
                    rotY = coinSpin + slot * 25f,
                    tintHex = 0xFFFFD166.toInt(),
                    emissive = 0.65f
                )
            }
        }
    }

    private fun stepAttractMode(dt: Float) {
        if (dt <= 0f) return
        // Auto-pilot along current segment direction
        var activeSlot = -1
        for (slot in 0 until TRACK_POOL) {
            if (segIndex[slot] == currentSegIndex) {
                activeSlot = slot
                break
            }
        }
        if (activeSlot >= 0) {
            val sx = segStartX[activeSlot]
            val sz = segStartZ[activeSlot]
            val len = segLen[activeSlot]
            val dirX = segDirX[activeSlot]
            val along = if (dirX) carX - sx else carZ - sz
            if (along >= len - 0.15f) {
                attractHold = !dirX
            } else {
                attractHold = dirX
            }
        }
        val targetHeading = if (attractHold) 90f else 0f
        val diff = targetHeading - headingDeg
        val step = 540f * dt
        headingDeg = if (abs(diff) <= step) targetHeading else headingDeg + (if (diff > 0f) step else -step)
        slipDeg = (targetHeading - headingDeg) * 0.35f

        val rad = Math.toRadians(headingDeg.toDouble()).toFloat()
        carX += sin(rad) * 11.5f * dt
        carZ += cos(rad) * 11.5f * dt

        val bestSlot = findSupportingSlot(0.8f)
        if (bestSlot >= 0) {
            val sy = segStartY[bestSlot]
            val ey = segEndY[bestSlot]
            val along = if (segDirX[bestSlot]) carX - segStartX[bestSlot] else carZ - segStartZ[bestSlot]
            val t = (along / segLen[bestSlot]).coerceIn(0f, 1f)
            currentSurfaceY = sy + (ey - sy) * t
            carY += (currentSurfaceY - carY) * (dt * 14f).coerceAtMost(1f)
            currentSegIndex = segIndex[bestSlot]
            recyclePassedSegments()
        } else {
            resetTrack(runSeed + 1L)
        }
    }

    private fun stepGameplay(dt: Float) {
        if (falling) {
            stepFalling(dt)
            return
        }

        val gripLv = gripLevel()
        val magnetLv = magnetLevel()
        val dm = Progression.speedMult
        speed = ((13.5f + highestSegIndex * 0.20f) * dm).coerceAtMost(29.5f)
        targetFov = 54f + ((speed - 13.5f) * 0.55f).coerceIn(0f, 11f) + (combo - 1) * 0.45f

        val targetHeading = if (holding) 90f else 0f
        val turnSpeed = 540f + gripLv * 50f
        val diff = targetHeading - headingDeg
        val turnStep = turnSpeed * dt
        headingDeg = if (abs(diff) <= turnStep) targetHeading else headingDeg + (if (diff > 0f) turnStep else -turnStep)

        val targetSlip = (targetHeading - headingDeg) * 0.45f
        slipDeg += (targetSlip - slipDeg) * (dt * 16f).coerceAtMost(1f)

        val rad = Math.toRadians(headingDeg.toDouble()).toFloat()
        carX += sin(rad) * speed * dt
        carZ += cos(rad) * speed * dt

        // Tire smoke while drifting/turning
        val turning = abs(targetHeading - headingDeg) > 4f
        smokeCd -= dt
        if ((turning || combo >= 3) && smokeCd <= 0f) {
            smokeCd = if (turning) 0.042f else 0.095f
            val rearX = carX - sin(rad) * 0.95f
            val rearZ = carZ - cos(rad) * 0.95f
            val smokeCol = if (combo >= 5) 0xFFFFD166.toInt() else if (turning) 0xFFCBD5E1.toInt() else 0xFF7AD7F0.toInt()
            particles.burst(rearX, carY + 0.16f, rearZ, smokeCol, count = if (turning) 2 else 1, speed = 2.6f, sz = 0.22f)
        }

        // Magnet pull & coin collection
        val magnetRadius = 1.55f + magnetLv * 0.85f
        val magnetRadSq = magnetRadius * magnetRadius
        val collectRadSq = (1.30f + magnetLv * 0.12f) * (1.30f + magnetLv * 0.12f)

        for (slot in 0 until TRACK_POOL) {
            if (!segCoinActive[slot]) continue
            val dx = carX - segCoinX[slot]
            val dz = carZ - segCoinZ[slot]
            val d2 = dx * dx + dz * dz
            if (d2 < collectRadSq && abs(carY + 0.6f - segCoinY[slot]) < 2.2f) {
                segCoinActive[slot] = false
                val isDouble = segCoinDouble[slot]
                val dcLv = doubleCoinLevel()
                val baseVal = if (isDouble) 2 else 1
                val coinVal = if (dcLv > 0) baseVal * 2 + (dcLv - 1) / 2 else baseVal
                runCoins += coinVal
                score += coinVal * 15
                particles.burst(segCoinX[slot], segCoinY[slot], segCoinZ[slot], if (isDouble) 0xFFFF006E.toInt() else 0xFFFFD166.toInt(), 12, 6.5f, 0.22f)
                SoundEngine.coin((combo + runCoins) % 12)
                SoundEngine.haptic(app, heavy = false)
                if (isDouble) {
                    hitStop.trigger(0.028f)
                    cameraRig.zoomPunch(-2.4f)
                    queuePopup("DOUBLE COIN +$coinVal!", 0xFFFFD166.toInt(), 1.15f, 0.28f)
                } else {
                    queuePopup("+$coinVal 🪙", 0xFFFFD166.toInt(), 0.95f, 0.30f)
                }
            } else if (magnetLv > 0 && d2 < magnetRadSq) {
                val dist = sqrt(d2).coerceAtLeast(0.01f)
                val pull = (12f + magnetLv * 3.5f) * dt
                segCoinX[slot] += (dx / dist) * pull
                segCoinZ[slot] += (dz / dist) * pull
                segCoinY[slot] += ((carY + 0.8f) - segCoinY[slot]) * (dt * 8f).coerceAtMost(1f)
            }
        }

        // Track support & razor-edge combo evaluation
        val gripMargin = 0.26f + gripLv * 0.08f
        val bestSlot = findSupportingSlot(gripMargin)
        if (bestSlot < 0) {
            triggerFallOff()
            return
        }

        val sy = segStartY[bestSlot]
        val ey = segEndY[bestSlot]
        val len = segLen[bestSlot]
        val halfW = segWidth[bestSlot] * 0.5f
        val along = if (segDirX[bestSlot]) carX - segStartX[bestSlot] else carZ - segStartZ[bestSlot]
        val perp = abs(if (segDirX[bestSlot]) carZ - segStartZ[bestSlot] else carX - segStartX[bestSlot])
        val t = (along / len).coerceIn(0f, 1f)
        currentSurfaceY = sy + (ey - sy) * t

        // Vertical follow / ramp pitch
        val targetPitch = if (segRamp[bestSlot]) {
            val slope = Math.toDegrees(atan2((ey - sy).toDouble(), len.toDouble())).toFloat()
            val align = if (segDirX[bestSlot]) sin(rad) else cos(rad)
            slope * align
        } else {
            0f
        }
        carPitch += (targetPitch - carPitch) * (dt * 14f).coerceAtMost(1f)
        carRoll += (slipDeg * -0.28f - carRoll) * (dt * 14f).coerceAtMost(1f)

        val dyGap = carY - currentSurfaceY
        if (dyGap > 0.15f) {
            carVy -= 34f * dt
            carY += carVy * dt
            if (carY <= currentSurfaceY) {
                carY = currentSurfaceY
                carVy = 0f
                onGround = true
            } else {
                onGround = false
            }
        } else {
            carY = currentSurfaceY
            carVy = 0f
            onGround = true
        }

        val newIdx = segIndex[bestSlot]
        if (newIdx > highestSegIndex) {
            highestSegIndex = newIdx
            currentSegIndex = newIdx

            val perpRatio = (perp / halfW).coerceIn(0f, 1.25f)
            val isEdge = perpRatio >= 0.58f
            val isCenter = perpRatio <= 0.30f

            if (isEdge || isCenter) {
                combo = (combo + 1).coerceAtMost(10)
                if (combo > bestRunCombo) bestRunCombo = combo
                Progression.recordCombo(combo)
                val basePts = if (segBridge[bestSlot] || segRamp[bestSlot]) 15 else 10
                val edgeBonus = if (isEdge) 6 else 0
                score += (basePts + edgeBonus) * combo
                if (combo >= 2) {
                    SoundEngine.perfect(combo)
                    cameraRig.zoomPunch(-1.8f)
                    particles.burst(carX, carY + 0.3f, carZ, if (isEdge) 0xFFFF006E.toInt() else 0xFF00F5D4.toInt(), 12, 7.5f, 0.24f)
                    if (isEdge) {
                        queuePopup(RAZOR_LABELS[combo], 0xFFFF5C8A.toInt(), 1.15f, 0.34f)
                    } else {
                        queuePopup(COMBO_LABELS[combo], 0xFF00F5D4.toInt(), 1.10f, 0.34f)
                    }
                    if (combo >= 5) hitStop.trigger(0.032f)
                }
            } else {
                combo = 1
                score += if (segBridge[bestSlot] || segRamp[bestSlot]) 14 else 10
                SoundEngine.tap()
            }

            SoundEngine.setIntensity((0.45f + combo * 0.055f + (speed - 13.5f) * 0.015f).coerceIn(0.45f, 1.0f))
            recyclePassedSegments()
        } else {
            currentSegIndex = newIdx
        }
    }

    private fun findSupportingSlot(gripMargin: Float): Int {
        var bestSlot = -1
        var bestScore = Float.MAX_VALUE
        for (slot in 0 until TRACK_POOL) {
            val sx = segStartX[slot]
            val sz = segStartZ[slot]
            val len = segLen[slot]
            val halfW = segWidth[slot] * 0.5f
            val allow = halfW + gripMargin

            val along: Float
            val perp: Float
            if (segDirX[slot]) {
                along = carX - sx
                perp = abs(carZ - sz)
            } else {
                along = carZ - sz
                perp = abs(carX - sx)
            }

            if (along >= -allow && along <= len + allow && perp <= allow) {
                val normPerp = perp / halfW
                if (normPerp < bestScore) {
                    bestScore = normPerp
                    bestSlot = slot
                }
            }
        }
        return bestSlot
    }

    private fun recyclePassedSegments() {
        val cutoff = currentSegIndex - 5
        for (slot in 0 until TRACK_POOL) {
            if (segIndex[slot] < cutoff) {
                fillSegmentSlot(slot, nextGenIndex++)
            }
        }
    }

    private fun triggerFallOff() {
        falling = true
        fallTimer = 0f
        onGround = false
        carVy = 1.5f
        hitStop.trigger(0.075f)
        cameraRig.addTrauma(0.95f)
        cameraRig.kick(0f, -0.45f)
        cameraRig.zoomPunch(6f)
        particles.burst(carX, carY + 0.4f, carZ, 0xFFFF4D6D.toInt(), 26, 10.5f, 0.30f)
        SoundEngine.hit()
        SoundEngine.haptic(app, heavy = true)
        queuePopup("OFF THE EDGE!", 0xFFFF4D6D.toInt(), 1.25f, 0.36f)
    }

    private fun stepFalling(dt: Float) {
        fallTimer += dt
        val rad = Math.toRadians(headingDeg.toDouble()).toFloat()
        carX += sin(rad) * (speed * 0.65f) * dt
        carZ += cos(rad) * (speed * 0.65f) * dt
        carVy -= 38f * dt
        carY += carVy * dt
        carPitch += 140f * dt
        carRoll += 220f * dt

        if (state == STATE_PLAY && fallTimer >= 0.48f) {
            endGame()
        }
    }

    private fun endGame() {
        if (gameEnded) return
        gameEnded = true
        state = STATE_OVER
        SoundEngine.lose()
        SoundEngine.setMood(SoundEngine.Mood.MENU)

        val finalScore = score
        val durSec = ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L)
        val delta = GameStats.recordResult(
            gameId = INFO.id,
            score = finalScore,
            won = finalScore >= TRACK_MEDALS[0],
            durationSec = durSec,
            difficulty = Progression.difficulty,
            medalThresholds = TRACK_MEDALS,
            category = INFO.category
        )
        Progression.awardGame(finalScore, bonusCoins = runCoins)

        if (finalScore > bestScore) {
            bestScore = finalScore
            prefs.edit().putInt("driftedge3d_best", bestScore).apply()
        }
        lastIsNewBest = delta.isNewBest || finalScore >= bestScore && finalScore > 0
        lastMedal = delta.medalEarned
        cachedOverSummary = "Coins +$runCoins  ·  Best Combo x$bestRunCombo"
        cachedOverBest = if (lastIsNewBest) "NEW BEST · $bestScore" else "BEST $bestScore"
        val ml = StatsStore.medalLabel(lastMedal)
        cachedMedalText = if (ml.isNotEmpty()) "$ml MEDAL EARNED!" else ""
        cachedWallet = -1
        app.postInvalidate()
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(14f)
        val btnSz = Ui.dp(44f)
        backBtn.rect.set(margin, margin, margin + btnSz, margin + btnSz)
        backBtn.textSize = Ui.dp(28f)

        val pillW = minOf(w * 0.40f, Ui.dp(190f))
        topHudPill.set((w - pillW) * 0.5f, margin, (w + pillW) * 0.5f, margin + Ui.dp(56f))
        comboPill.set((w - Ui.dp(180f)) * 0.5f, topHudPill.bottom + Ui.dp(8f), (w + Ui.dp(180f)) * 0.5f, topHudPill.bottom + Ui.dp(34f))
        walletPill.set(w - margin - Ui.dp(118f), margin, w - margin, margin + Ui.dp(38f))

        val isWide = w > h * 0.92f
        val isShort = h < Ui.dp(500f)
        val bw = minOf(w * 0.76f, Ui.dp(340f))

        if (isWide) {
            val halfBw = minOf(w * 0.34f, Ui.dp(230f))
            val gap = Ui.dp(12f)
            val mainH = minOf(Ui.dp(62f), h * 0.16f).coerceAtLeast(Ui.dp(42f))
            val diffH = minOf(Ui.dp(40f), h * 0.11f).coerceAtLeast(Ui.dp(32f))
            val vGap = minOf(Ui.dp(10f), h * 0.025f)
            val totalMenuH = mainH + vGap + diffH
            val rowY = minOf(h * 0.64f, h - margin - totalMenuH).coerceAtLeast(h * 0.38f)
            playBtn.rect.set(w * 0.5f - halfBw - gap * 0.5f, rowY, w * 0.5f - gap * 0.5f, rowY + mainH)
            garageBtn.rect.set(w * 0.5f + gap * 0.5f, rowY, w * 0.5f + halfBw + gap * 0.5f, rowY + mainH)
            diffBtn.rect.set((w - Ui.dp(136f)) * 0.5f, rowY + mainH + vGap, (w + Ui.dp(136f)) * 0.5f, rowY + mainH + vGap + diffH)
        } else {
            val mainH = minOf(Ui.dp(64f), h * 0.11f).coerceAtLeast(Ui.dp(46f))
            val secH = minOf(Ui.dp(56f), h * 0.095f).coerceAtLeast(Ui.dp(42f))
            val diffH = minOf(Ui.dp(40f), h * 0.075f).coerceAtLeast(Ui.dp(32f))
            val vGap = Ui.dp(10f)
            val totalMenuH = mainH + secH + diffH + vGap * 2f
            val playTop = minOf(h * 0.62f, h - margin - totalMenuH).coerceAtLeast(h * 0.38f)
            playBtn.rect.set((w - bw) * 0.5f, playTop, (w + bw) * 0.5f, playTop + mainH)
            garageBtn.rect.set((w - bw) * 0.5f, playBtn.rect.bottom + vGap, (w + bw) * 0.5f, playBtn.rect.bottom + vGap + secH)
            diffBtn.rect.set((w - Ui.dp(140f)) * 0.5f, garageBtn.rect.bottom + vGap, (w + Ui.dp(140f)) * 0.5f, garageBtn.rect.bottom + vGap + diffH)
        }

        val cw = minOf(w * 0.86f, if (isWide && isShort) Ui.dp(440f) else Ui.dp(380f))
        val ch = minOf(h - margin * 2f, if (isWide && isShort) Ui.dp(250f) else Ui.dp(330f))
        cardRect.set((w - cw) * 0.5f, (h - ch) * 0.5f, (w + cw) * 0.5f, (h + ch) * 0.5f)
        if (isWide && isShort) {
            val obw = (cw - Ui.dp(44f)) * 0.5f
            val obTop = cardRect.bottom - Ui.dp(62f)
            retryBtn.rect.set(cardRect.left + Ui.dp(16f), obTop, cardRect.left + Ui.dp(16f) + obw, cardRect.bottom - Ui.dp(14f))
            overGarageBtn.rect.set(cardRect.right - Ui.dp(16f) - obw, obTop, cardRect.right - Ui.dp(16f), cardRect.bottom - Ui.dp(14f))
        } else {
            val obw = cw - Ui.dp(36f)
            retryBtn.rect.set((w - obw) * 0.5f, cardRect.bottom - Ui.dp(124f), (w + obw) * 0.5f, cardRect.bottom - Ui.dp(70f))
            overGarageBtn.rect.set((w - obw) * 0.5f, cardRect.bottom - Ui.dp(60f), (w + obw) * 0.5f, cardRect.bottom - Ui.dp(14f))
        }

        // Garage layout (responsive for portrait phone & unfolded Fold / short landscape)
        val gw = minOf(w * 0.94f, if (isWide) Ui.dp(620f) else Ui.dp(520f))
        val gLeft = (w - gw) * 0.5f
        val gRight = (w + gw) * 0.5f
        val navSz = if (isShort) Ui.dp(38f) else Ui.dp(44f)
        val minPanelTop = walletPill.bottom + Ui.dp(6f) + navSz + Ui.dp(6f)
        val panelTop = maxOf(if (isShort) h * 0.39f else h * 0.44f, minPanelTop)
        val panelBottom = h - margin
        garagePanelRect.set(gLeft, panelTop, gRight, panelBottom)

        val carRowY = panelTop - navSz - Ui.dp(8f)
        prevCarBtn.rect.set(gLeft, carRowY, gLeft + navSz, carRowY + navSz)
        nextCarBtn.rect.set(gRight - navSz, carRowY, gRight, carRowY + navSz)
        swatchRect.set(prevCarBtn.rect.right + Ui.dp(10f), carRowY, nextCarBtn.rect.left - Ui.dp(10f), carRowY + navSz)

        val pad = if (isShort) Ui.dp(10f) else Ui.dp(14f)
        val actionW = (gw - pad * 3f) * 0.5f
        val actionH = if (isShort) Ui.dp(38f) else Ui.dp(48f)
        val actionTop = panelTop + pad
        carActionBtn.rect.set(gLeft + pad, actionTop, gLeft + pad + actionW, actionTop + actionH)
        garagePlayBtn.rect.set(gRight - pad - actionW, actionTop, gRight - pad, actionTop + actionH)

        val boostTop = carActionBtn.rect.bottom + (if (isShort) Ui.dp(8f) else Ui.dp(12f))
        val availH = (panelBottom - pad - boostTop).coerceAtLeast(Ui.dp(40f))
        if (isWide && availH < Ui.dp(138f)) {
            // Short landscape: lay out the 3 boosters in a single horizontal row so nothing clips!
            val colGap = Ui.dp(8f)
            val colW = (gw - pad * 2f - colGap * 2f) / BOOSTER_COUNT
            val rowH = availH.coerceIn(Ui.dp(40f), Ui.dp(72f))
            val btnTs = if (colW < Ui.dp(160f)) Ui.dp(10.5f) else Ui.dp(11.5f)
            for (i in 0 until BOOSTER_COUNT) {
                val left = gLeft + pad + i * (colW + colGap)
                boosterBtns[i].rect.set(left, boostTop, left + colW, boostTop + rowH)
                boosterBtns[i].textSize = btnTs
                boosterBtns[i].sub = if (colW < Ui.dp(165f)) null else BOOSTER_DESCS[i]
            }
        } else {
            val rowGap = if (availH < Ui.dp(150f)) Ui.dp(6f) else Ui.dp(8f)
            val bH = ((availH - rowGap * 2f) / 3f).coerceIn(Ui.dp(28f), Ui.dp(64f))
            val btnTs = if (bH < Ui.dp(38f)) Ui.dp(11f) else Ui.dp(12.5f)
            for (i in 0 until BOOSTER_COUNT) {
                val top = boostTop + i * (bH + rowGap)
                boosterBtns[i].rect.set(gLeft + pad, top, gRight - pad, top + bH)
                boosterBtns[i].textSize = btnTs
                boosterBtns[i].sub = if (bH < Ui.dp(40f)) null else BOOSTER_DESCS[i]
            }
        }
    }

    private fun refreshCachedHudStrings() {
        val w = Progression.coins
        if (w != cachedWallet) {
            cachedWallet = w
            cachedWalletText = "🪙 $w"
        }
        if (score != cachedScore) {
            cachedScore = score
            cachedScoreText = "$score"
        }
        if (runCoins != cachedCoins) {
            cachedCoins = runCoins
            cachedCoinsText = "🪙 $runCoins"
        }
        if (bestScore != cachedBest) {
            cachedBest = bestScore
            cachedBestText = "BEST $bestScore"
        }
        if (state == STATE_GARAGE) {
            val idx = garageCarIndex
            val unlocked = isCarUnlocked(idx)
            if (idx != cachedCarIdx || unlocked != cachedCarUnlocked) {
                cachedCarIdx = idx
                cachedCarUnlocked = unlocked
                cachedCarTitle = carName(idx)
                if (unlocked) {
                    val eq = idx == selectedCar
                    cachedCarStatus = if (eq) "EQUIPPED" else "UNLOCKED"
                    carActionBtn.label = if (eq) "EQUIPPED ✓" else "SELECT CAR"
                    carActionBtn.color = if (eq) Ui.GOOD else Ui.ACCENT
                } else {
                    val cost = carUnlockCost(idx)
                    cachedCarStatus = "UNLOCK · $cost 🪙"
                    carActionBtn.label = "UNLOCK · $cost 🪙"
                    carActionBtn.color = 0xFFFFBE0B.toInt()
                }
            }
            for (i in 0 until BOOSTER_COUNT) {
                val lv = boosterLevel(i)
                if (lv != cachedBoosterLv[i]) {
                    cachedBoosterLv[i] = lv
                    val cost = boosterUpgradeCost(i, lv)
                    cachedBoosterLabels[i] = if (lv >= BOOSTER_MAX_LEVEL) {
                        "${BOOSTER_NAMES[i]} · MAX (Lv.$lv)"
                    } else {
                        "${BOOSTER_NAMES[i]} Lv.$lv  ·  $cost 🪙"
                    }
                    boosterBtns[i].label = cachedBoosterLabels[i]
                    boosterBtns[i].color = if (lv >= BOOSTER_MAX_LEVEL) Ui.GOOD else Ui.CARD2
                }
            }
        }
    }

    override fun draw(c: Canvas) {
        val nowNs = System.nanoTime()
        val hudDt = if (lastUiDrawNs == 0L) 0.016f else ((nowNs - lastUiDrawNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastUiDrawNs = nowNs

        drainPopupsToFloatingPool()
        floatingText.update(hudDt)
        scoreSpring.update(hudDt)
        comboSpring.update(hudDt)
        refreshCachedHudStrings()

        backBtn.draw(c)

        // Top-right wallet pill (Menu, GameOver, Garage)
        if (state != STATE_PLAY) {
            Ui.roundRect(c, walletPill, Ui.dp(18f), 0xCC12162E.toInt())
            Ui.textCenter(c, cachedWalletText, walletPill.centerX(), walletPill.centerY(), Ui.dp(14f), 0xFFFFD166.toInt())
        }

        when (state) {
            STATE_MENU -> {
                Ui.textCenter(c, "DRIFT EDGE 3D", width * 0.5f, height * 0.19f, Ui.dp(34f), 0xFFFFFFFF.toInt())
                Ui.textCenter(c, "HOLD TO DRIFT +X  ·  RELEASE FOR +Z", width * 0.5f, height * 0.19f + Ui.dp(34f), Ui.dp(12f), 0xFF00F5D4.toInt())
                Ui.textCenter(c, cachedBestText, width * 0.5f, height * 0.19f + Ui.dp(58f), Ui.dp(15f), 0xFFFFD166.toInt())
                playBtn.draw(c)
                garageBtn.draw(c)
                diffBtn.draw(c)
            }
            STATE_PLAY -> {
                Ui.roundRect(c, topHudPill, Ui.dp(16f), 0xAA10142C.toInt())
                Ui.textCenter(c, cachedScoreText, topHudPill.centerX(), topHudPill.top + Ui.dp(22f), Ui.dp(24f), 0xFFFFFFFF.toInt())
                Ui.textCenter(c, cachedCoinsText, topHudPill.centerX(), topHudPill.top + Ui.dp(44f), Ui.dp(13f), 0xFFFFD166.toInt())

                if (combo >= 2) {
                    Ui.roundRect(c, comboPill, Ui.dp(13f), 0xCCFF006E.toInt())
                    Ui.textCenter(c, COMBO_LABELS[combo.coerceIn(2, 10)], comboPill.centerX(), comboPill.centerY(), Ui.dp(12f), 0xFFFFFFFF.toInt())
                }
            }
            STATE_OVER -> {
                Ui.roundRect(c, cardRect, Ui.dp(20f), 0xEE10142C.toInt())
                pillBorderPaint.color = 0x55FFFFBE.toInt()
                c.drawRoundRect(cardRect, Ui.dp(20f), Ui.dp(20f), pillBorderPaint)

                Ui.textCenter(c, "RUN OVER", width * 0.5f, cardRect.top + Ui.dp(38f), Ui.dp(26f), 0xFFFF5C8A.toInt())
                Ui.textCenter(c, cachedScoreText, width * 0.5f, cardRect.top + Ui.dp(82f), Ui.dp(38f), 0xFFFFFFFF.toInt())
                Ui.textCenter(c, cachedOverSummary, width * 0.5f, cardRect.top + Ui.dp(116f), Ui.dp(13f), Ui.MUTED, bold = false)
                Ui.textCenter(c, cachedOverBest, width * 0.5f, cardRect.top + Ui.dp(142f), Ui.dp(15f), 0xFFFFD166.toInt())
                if (cachedMedalText.isNotEmpty()) {
                    Ui.textCenter(c, cachedMedalText, width * 0.5f, cardRect.top + Ui.dp(166f), Ui.dp(13f), 0xFF00F5D4.toInt())
                }
                retryBtn.draw(c)
                overGarageBtn.draw(c)
            }
            STATE_GARAGE -> {
                Ui.textCenter(c, "GARAGE", width * 0.5f, Ui.dp(36f), Ui.dp(22f), 0xFFFFFFFF.toInt())
                Ui.roundRect(c, swatchRect, Ui.dp(14f), 0xCC12162E.toInt())
                Ui.textCenter(c, cachedCarTitle, swatchRect.centerX(), swatchRect.centerY() - Ui.dp(7f), Ui.dp(15f), carColor(garageCarIndex))
                Ui.textCenter(c, cachedCarStatus, swatchRect.centerX(), swatchRect.centerY() + Ui.dp(10f), Ui.dp(11f), Ui.MUTED, bold = false)
                prevCarBtn.draw(c)
                nextCarBtn.draw(c)

                Ui.roundRect(c, garagePanelRect, Ui.dp(20f), 0xE610142C.toInt())
                carActionBtn.draw(c)
                garagePlayBtn.draw(c)
                for (i in 0 until BOOSTER_COUNT) {
                    boosterBtns[i].draw(c)
                    // Level indicator pips along bottom of each booster button
                    val lv = cachedBoosterLv[i].coerceAtLeast(0)
                    val r = boosterBtns[i].rect
                    val barW = r.width() * 0.42f
                    val bx0 = r.centerX() - barW * 0.5f
                    val by = r.bottom - Ui.dp(4.5f)
                    barBgRect.set(bx0, by, bx0 + barW, by + Ui.dp(2.5f))
                    Ui.roundRect(c, barBgRect, Ui.dp(1.5f), 0x55FFFFFF)
                    if (lv > 0) {
                        val fillW = barW * (lv.toFloat() / BOOSTER_MAX_LEVEL.toFloat())
                        barFillRect.set(bx0, by, bx0 + fillW, by + Ui.dp(2.5f))
                        Ui.roundRect(c, barFillRect, Ui.dp(1.5f), 0xFF00F5D4.toInt())
                    }
                }
            }
        }

        floatingText.draw(c, Ui.dp(18f))
        if (floatingText.activeCount > 0) {
            app.postInvalidateOnAnimation()
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        when (state) {
            STATE_MENU -> {
                touchSet.items.add(playBtn)
                touchSet.items.add(garageBtn)
                touchSet.items.add(diffBtn)
            }
            STATE_OVER -> {
                touchSet.items.add(retryBtn)
                touchSet.items.add(overGarageBtn)
            }
            STATE_GARAGE -> {
                touchSet.items.add(prevCarBtn)
                touchSet.items.add(nextCarBtn)
                touchSet.items.add(carActionBtn)
                touchSet.items.add(garagePlayBtn)
                for (i in 0 until BOOSTER_COUNT) touchSet.items.add(boosterBtns[i])
            }
        }
        if (touchSet.onTouch(e, app)) return true

        if (state == STATE_PLAY) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!backBtn.rect.contains(e.x, e.y)) {
                        if (!holding) SoundEngine.flip()
                        holding = true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    if (e.pointerCount <= 1) {
                        holding = false
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    holding = false
                }
            }
        }
        return true
    }

    override fun onDestroy() {
        if (state == STATE_PLAY && !gameEnded && score > 0) {
            GameStats.recordActiveResultIfPending(score, won = score >= TRACK_MEDALS[0], difficulty = Progression.difficulty)
        }
        super.onDestroy()
    }
}
