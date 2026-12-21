// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.kart3d

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Pure-Kotlin track sample point for JVM-testable circuit math and 3D rendering. */
data class TrackPoint(
    val x: Float,
    val y: Float,
    val z: Float,
    val tx: Float,
    val ty: Float,
    val tz: Float,
    val rx: Float,
    val rz: Float
)

/**
 * **Apex Kart 3D** — *Mario Kart / Horizon Chase* inspired 3D curving circuit racer!
 * Features:
 *  - True 3D curving circuit with elevation hills, neon tunnel arches, textured asphalt & grass verges
 *  - 3-tier Drift Mini-Turbo (Blue -> Orange -> Purple sparks + FOV zoom punch + boost burst)
 *  - 4 Item Box power-ups (Homing Rocket, Turbo Shroom, Shield Bubble, Oil Slick) fired with 1 tap
 *  - 6 racers (humans + rubber-banded AI bots scaled by Progression.difficulty), 3 laps, live rank & mini-map
 *  - Coin Garage upgrades (`kart_engine`, `kart_drift`, `kart_turbo`)
 *  - Host-authoritative LAN Multiplayer (`s|...` / `i|...`) with seamless bot takeover on disconnect
 */
class ApexKart3DGame(app: AppView, session: Session) : Game3D(app, session) {

    companion object {
        val INFO = GameInfo(
            id = "kart3d",
            name = "Apex Kart 3D",
            tagline = "3D drift-turbo kart racing + LAN MP",
            color = 0xFF00B4D8.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 4,
            category = "3D"
        ) { a, s -> ApexKart3DGame(a, s) }

        const val STATE_MENU = 0
        const val STATE_RACING = 1
        const val STATE_RESULTS = 2

        const val MAX_RACERS = 6
        const val TOTAL_LAPS = 3
        const val ROAD_HALF_WIDTH = 5.8f
        const val BARRIER_HALF_WIDTH = 8.4f

        const val ITEM_NONE = 0
        const val ITEM_ROCKET = 1
        const val ITEM_SHROOM = 2
        const val ITEM_SHIELD = 3
        const val ITEM_OIL = 4

        const val DRIFT_TIER_NONE = 0
        const val DRIFT_TIER_BLUE = 1
        const val DRIFT_TIER_ORANGE = 2
        const val DRIFT_TIER_PURPLE = 3

        private const val DRIFT_T1_SEC = 0.55f
        private const val DRIFT_T2_SEC = 1.25f
        private const val DRIFT_T3_SEC = 2.15f

        const val UPG_ENGINE = "kart_engine"
        const val UPG_DRIFT = "kart_drift"
        const val UPG_TURBO = "kart_turbo"
        const val MAX_UPGRADE_LV = 5

        private const val LUT_SIZE = 512
        private const val TRACK_SEGS = 224
        private const val ITEM_BOX_SETS = 4
        private const val ITEM_BOX_COUNT = ITEM_BOX_SETS * 3
        private const val MAX_ROCKETS = 6
        private const val MAX_OILS = 10
        private const val BOOST_PAD_COUNT = 3
        private const val MINIMAP_PTS = 72

        private val ITEM_BOX_S = floatArrayOf(0.14f, 0.39f, 0.64f, 0.86f)
        private val ITEM_BOX_LAT = floatArrayOf(-3.3f, 0f, 3.3f)
        private val BOOST_PAD_S = floatArrayOf(0.24f, 0.52f, 0.78f)
        private val BOOST_PAD_LAT = floatArrayOf(-1.8f, 0f, 1.8f)

        private val KART_COLORS = intArrayOf(
            0xFF00B4D8.toInt(), // Cyan
            0xFFFF3366.toInt(), // Crimson
            0xFFFFD166.toInt(), // Gold
            0xFF2EC4B6.toInt(), // Emerald
            0xFF9B5DE5.toInt(), // Violet
            0xFFFF7B00.toInt()  // Tangerine
        )
        private val BOT_NAMES = arrayOf("Nova", "Blaze", "Vortex", "Pixel", "Apex", "Dash")
        private val RANK_LABELS = arrayOf("1st / 6", "2nd / 6", "3rd / 6", "4th / 6", "5th / 6", "6th / 6")
        private val RANK_SHORT = arrayOf("1st", "2nd", "3rd", "4th", "5th", "6th")
        private val FINISH_HEADLINES = arrayOf(
            "VICTORY · 1st PLACE!",
            "FINISHED 2nd!",
            "FINISHED 3rd!",
            "FINISHED 4th!",
            "FINISHED 5th!",
            "FINISHED 6th!"
        )
        private val LAP_LABELS = arrayOf("LAP 1 / 3", "LAP 2 / 3", "LAP 3 / 3")
        private val ITEM_LABELS = arrayOf("EMPTY", "ROCKET", "SHROOM", "SHIELD", "OIL")
        private val ITEM_COLORS = intArrayOf(
            0xFF262D5A.toInt(),
            0xFFFF4D6D.toInt(),
            0xFFFF9F1C.toInt(),
            0xFF00F5D4.toInt(),
            0xFF9B5DE5.toInt()
        )
        private val DRIFT_COLORS = intArrayOf(
            0xFFFFFFFF.toInt(),
            0xFF00E5FF.toInt(),
            0xFFFF9F1C.toInt(),
            0xFFC77DFF.toInt()
        )

        private val lutX = FloatArray(LUT_SIZE + 1)
        private val lutY = FloatArray(LUT_SIZE + 1)
        private val lutZ = FloatArray(LUT_SIZE + 1)
        private val lutTx = FloatArray(LUT_SIZE + 1)
        private val lutTy = FloatArray(LUT_SIZE + 1)
        private val lutTz = FloatArray(LUT_SIZE + 1)
        private val lutRx = FloatArray(LUT_SIZE + 1)
        private val lutRz = FloatArray(LUT_SIZE + 1)
        private val lutCurv = FloatArray(LUT_SIZE + 1)

        val TRACK_LENGTH: Float

        init {
            val rawX = FloatArray(LUT_SIZE + 1)
            val rawY = FloatArray(LUT_SIZE + 1)
            val rawZ = FloatArray(LUT_SIZE + 1)
            val cumDist = FloatArray(LUT_SIZE + 1)
            val twoPi = (2.0 * PI).toFloat()

            for (i in 0..LUT_SIZE) {
                val t = twoPi * (i.toFloat() / LUT_SIZE)
                val r = 92f + 26f * cos(2f * t) + 14f * sin(3f * t) + 10f * cos(4f * t - 0.6f)
                rawX[i] = r * cos(t) * 1.15f
                rawZ[i] = r * sin(t) * 0.85f
                rawY[i] = 5.2f + 3.4f * sin(2f * t + 0.4f) + 1.5f * cos(3f * t)
                if (i > 0) {
                    val dx = rawX[i] - rawX[i - 1]
                    val dy = rawY[i] - rawY[i - 1]
                    val dz = rawZ[i] - rawZ[i - 1]
                    cumDist[i] = cumDist[i - 1] + sqrt(dx * dx + dy * dy + dz * dz)
                }
            }
            TRACK_LENGTH = cumDist[LUT_SIZE]

            var k = 0
            for (i in 0 until LUT_SIZE) {
                val target = (i.toFloat() / LUT_SIZE) * TRACK_LENGTH
                while (k < LUT_SIZE - 1 && cumDist[k + 1] < target) k++
                val seg = (cumDist[k + 1] - cumDist[k]).coerceAtLeast(1e-6f)
                val frac = ((target - cumDist[k]) / seg).coerceIn(0f, 1f)
                lutX[i] = rawX[k] + (rawX[k + 1] - rawX[k]) * frac
                lutY[i] = rawY[k] + (rawY[k + 1] - rawY[k]) * frac
                lutZ[i] = rawZ[k] + (rawZ[k + 1] - rawZ[k]) * frac
            }
            lutX[LUT_SIZE] = lutX[0]
            lutY[LUT_SIZE] = lutY[0]
            lutZ[LUT_SIZE] = lutZ[0]

            val segLen = TRACK_LENGTH / LUT_SIZE
            for (i in 0 until LUT_SIZE) {
                val prev = (i - 1 + LUT_SIZE) % LUT_SIZE
                val next = (i + 1) % LUT_SIZE
                val dx = lutX[next] - lutX[prev]
                val dy = lutY[next] - lutY[prev]
                val dz = lutZ[next] - lutZ[prev]
                val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
                val tx = dx / len
                val ty = dy / len
                val tz = dz / len
                val hLen = hypot(tx, tz).coerceAtLeast(1e-6f)
                lutTx[i] = tx
                lutTy[i] = ty
                lutTz[i] = tz
                lutRx[i] = -tz / hLen
                lutRz[i] = tx / hLen
            }
            lutTx[LUT_SIZE] = lutTx[0]
            lutTy[LUT_SIZE] = lutTy[0]
            lutTz[LUT_SIZE] = lutTz[0]
            lutRx[LUT_SIZE] = lutRx[0]
            lutRz[LUT_SIZE] = lutRz[0]

            // Signed horizontal curvature at each LUT vertex
            for (i in 0 until LUT_SIZE) {
                val prev = (i - 2 + LUT_SIZE) % LUT_SIZE
                val next = (i + 2) % LUT_SIZE
                val dtx = lutTx[next] - lutTx[prev]
                val dtz = lutTz[next] - lutTz[prev]
                // Projection onto right vector gives signed turn rate (>0 turning right, <0 turning left)
                val dotRight = dtx * lutRx[i] + dtz * lutRz[i]
                lutCurv[i] = dotRight / (4f * segLen)
            }
            lutCurv[LUT_SIZE] = lutCurv[0]
        }

        /**
         * Pure-Kotlin 3-tier Mini-Turbo drift threshold lookup:
         * 0 = charging (<0.55s), 1 = Blue (0.55s+), 2 = Orange (1.25s+), 3 = Purple (2.15s+).
         */
        @JvmStatic
        fun driftTierForDuration(sec: Float): Int {
            if (sec.isNaN() || sec < DRIFT_T1_SEC) return DRIFT_TIER_NONE
            if (sec < DRIFT_T2_SEC) return DRIFT_TIER_BLUE
            if (sec < DRIFT_T3_SEC) return DRIFT_TIER_ORANGE
            return DRIFT_TIER_PURPLE
        }

        /**
         * Pure-Kotlin closed-loop arc-length parameterized circuit evaluator.
         * `s` wraps seamlessly modulo 1.0 (0.0 = start/finish line, 0.5 = halfway).
         */
        @JvmStatic
        fun trackPointAt(s: Float): TrackPoint {
            val buf = FloatArray(8)
            sampleTrackAt(s, buf)
            return TrackPoint(buf[0], buf[1], buf[2], buf[3], buf[4], buf[5], buf[6], buf[7])
        }

        internal fun sampleTrackAt(s: Float, out: FloatArray) {
            val cleanS = if (s.isFinite()) s else 0f
            var u = cleanS % 1f
            if (u < 0f) u += 1f
            val fIdx = u * LUT_SIZE
            val i0 = fIdx.toInt().coerceIn(0, LUT_SIZE - 1)
            val i1 = i0 + 1
            val f = fIdx - i0

            out[0] = lutX[i0] + (lutX[i1] - lutX[i0]) * f
            out[1] = lutY[i0] + (lutY[i1] - lutY[i0]) * f
            out[2] = lutZ[i0] + (lutZ[i1] - lutZ[i0]) * f

            val tx = lutTx[i0] + (lutTx[i1] - lutTx[i0]) * f
            val ty = lutTy[i0] + (lutTy[i1] - lutTy[i0]) * f
            val tz = lutTz[i0] + (lutTz[i1] - lutTz[i0]) * f
            val len = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
            val ntx = tx / len
            val nty = ty / len
            val ntz = tz / len
            out[3] = ntx
            out[4] = nty
            out[5] = ntz

            val hLen = hypot(ntx, ntz).coerceAtLeast(1e-6f)
            out[6] = -ntz / hLen
            out[7] = ntx / hLen
        }

        internal fun curvatureAt(s: Float): Float {
            val cleanS = if (s.isFinite()) s else 0f
            var u = cleanS % 1f
            if (u < 0f) u += 1f
            val fIdx = u * LUT_SIZE
            val i0 = fIdx.toInt().coerceIn(0, LUT_SIZE - 1)
            val f = fIdx - i0
            return lutCurv[i0] + (lutCurv[i0 + 1] - lutCurv[i0]) * f
        }

        fun upgradeCost(currentLevel: Int): Int = 30 + currentLevel * 25
    }

    override val skyR = 0.05f
    override val skyG = 0.07f
    override val skyB = 0.18f
    override val fogDensity = 0.0052f
    override val musicMood = SoundEngine.Mood.ACTION

    // Pre-allocated 3D meshes
    private var roadMesh: Mesh3D? = null
    private var vergeMesh: Mesh3D? = null
    private var curbMesh: Mesh3D? = null
    private var pylonMesh: Mesh3D? = null
    private var archMesh: Mesh3D? = null
    private var neonArchMesh: Mesh3D? = null
    private var gantryMesh: Mesh3D? = null
    private var boostPadMesh: Mesh3D? = null
    private var floorMesh: Mesh3D? = null
    private var kartBodyMesh: Mesh3D? = null
    private var kartDetailMesh: Mesh3D? = null
    private var itemBoxMesh: Mesh3D? = null
    private var rocketMesh: Mesh3D? = null
    private var oilMesh: Mesh3D? = null
    private var shieldRingMesh: Mesh3D? = null

    private class Racer(val index: Int) {
        var playerId = -1
        var isBot = true
        var name = BOT_NAMES[index]
        var color = KART_COLORS[index]
        var s = 0f
        var lat = 0f
        var relAngle = 0f
        var speed = 0f
        var hopY = 0f
        var hopVel = 0f

        var driftDir = 0
        var driftDuration = 0f
        var lastDriftTier = 0
        var sparkTimer = 0f

        var heldItem = ITEM_NONE
        var boostTimer = 0f
        var boostPower = 0f
        var shieldTimer = 0f
        var spinTimer = 0f

        var finishedRank = 0
        var finishTime = 0f
        var lastLap = 1
        var rank = index + 1
        var driftScore = 0
        var hitScore = 0

        // AI & Network input state
        var aiTargetLat = 0f
        var aiItemDelay = 1.5f
        var aiDriftCd = 0f
        var netSteer = 0f
        var netDrift = false
        var lastFireSeq = 0
        var netFireQueued = false

        // Guest interpolation snapshot
        var wx = 0f
        var wy = 0f
        var wz = 0f
        var yawDeg = 0f
        var pitchDeg = 0f
        var rollDeg = 0f
    }

    private val racers = Array(MAX_RACERS) { Racer(it) }
    private val rankOrder = IntArray(MAX_RACERS) { it }

    // Track hazards & pickups (fixed pools, zero allocs)
    private val boxS = FloatArray(ITEM_BOX_COUNT)
    private val boxLat = FloatArray(ITEM_BOX_COUNT)
    private val boxRespawn = FloatArray(ITEM_BOX_COUNT)

    private val rktActive = BooleanArray(MAX_ROCKETS)
    private val rktOwner = IntArray(MAX_ROCKETS)
    private val rktTarget = IntArray(MAX_ROCKETS)
    private val rktS = FloatArray(MAX_ROCKETS)
    private val rktLat = FloatArray(MAX_ROCKETS)
    private val rktLife = FloatArray(MAX_ROCKETS)

    private val oilActive = BooleanArray(MAX_OILS)
    private val oilOwner = IntArray(MAX_OILS)
    private val oilS = FloatArray(MAX_OILS)
    private val oilLat = FloatArray(MAX_OILS)
    private val oilTimer = FloatArray(MAX_OILS)
    private var oilPtr = 0

    // Reusable scratch buffers for GLThread (zero allocs in onGlFrame)
    private val tmpPt = FloatArray(8)
    private val tmpCamPt = FloatArray(8)
    private val tmpLookPt = FloatArray(8)
    private var camPosX = 0f
    private var camPosY = 8f
    private var camPosZ = 12f
    private var camInit = false

    // Shared state between GLThread, MainThread & Net
    private val simLock = Any()
    @Volatile private var gameState = STATE_MENU
    @Volatile private var countdownTimer = 0f
    @Volatile private var lastCountdownBeep = 4
    @Volatile private var raceTime = 0f
    @Volatile private var localSlot = 0
    @Volatile private var hasPlayedOnce = false
    @Volatile private var statsRecordedForRace = false
    @Volatile private var activeEngineLv = 0
    @Volatile private var activeDriftLv = 0
    @Volatile private var activeTurboLv = 0
    @Volatile private var netNotice = ""
    @Volatile private var netNoticeTimer = 0f

    // HUD snapshots updated safely for zero-alloc draw()
    @Volatile private var hudRank = 1
    @Volatile private var hudLap = 1
    @Volatile private var hudItem = ITEM_NONE
    @Volatile private var hudDriftTier = DRIFT_TIER_NONE
    @Volatile private var hudDriftFrac = 0f
    @Volatile private var hudShield = false
    @Volatile private var hudKmh = 0
    @Volatile private var hudCountdownIdx = 0 // 0=none, 1="3", 2="2", 3="1", 4="GO!"
    @Volatile private var hudResultsReady = false
    @Volatile private var uiRefreshNeeded = false

    // Minimap precomputed coordinates (normalized 0..1)
    private val mapNormX = FloatArray(MINIMAP_PTS)
    private val mapNormZ = FloatArray(MINIMAP_PTS)
    private val racerMapX = FloatArray(MAX_RACERS)
    private val racerMapZ = FloatArray(MAX_RACERS)
    private val racerColorsSnapshot = IntArray(MAX_RACERS) { KART_COLORS[it] }

    // Results snapshot arrays (zero-alloc draw)
    private val resRanks = IntArray(MAX_RACERS)
    private val resColors = IntArray(MAX_RACERS)
    private val resNames = Array(MAX_RACERS) { BOT_NAMES[it] }
    private val resTimeStrs = Array(MAX_RACERS) { "RACING" }
    private val resIsLocal = BooleanArray(MAX_RACERS)

    // Popup event queue (GLThread -> MainThread FloatingTextPool)
    private val popupLock = Any()
    private val popupKinds = IntArray(16)
    private var popupHead = 0
    private var popupTail = 0
    private val floatingText = FloatingTextPool(24)

    // Controls & input state
    private var leftSteerPtr = -1
    private var rightSteerPtr = -1
    private var driftPtr = -1
    private var steerInput = 0f
    private var driftHeld = false
    private var localFireQueued = false
    private var localFireSeq = 0
    private var netSyncTimer = 0f
    private val netSb = StringBuilder(512)

    // Cached HUD strings (only allocated when integer values change)
    private var cachedKmh = -1
    private var cachedKmhStr = "0 km/h"
    private var cachedTimeTenth = -1
    private var cachedTimeStr = "0:00.0"
    private var cachedCoins = -1
    private var cachedCoinsStr = "100"
    private var cachedRewardStr = ""
    private var cachedEngineLv = -1
    private var cachedDriftLv = -1
    private var cachedTurboLv = -1
    private var cachedDiff = -1
    private var cachedDiffStr = "DIFF: NORMAL"

    // Pre-allocated Paints, Rects, Paths for zero-alloc Canvas draw()
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pMapPath = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val miniMapPath = Path()

    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val diffBtn = Button("NORMAL", 0xFF4F8CFF.toInt()) { cycleDifficultyFromMenu() }
    private val upgEngBtn = Button("ENGINE", 0xFF1C2246.toInt()) { buyUpgrade(UPG_ENGINE) }
    private val upgDrfBtn = Button("DRIFT", 0xFF1C2246.toInt()) { buyUpgrade(UPG_DRIFT) }
    private val upgTrbBtn = Button("TURBO", 0xFF1C2246.toInt()) { buyUpgrade(UPG_TURBO) }
    private val raceBtn = Button("RACE 3D", 0xFF00B4D8.toInt(), "Steer · Hold DRIFT · Tap ITEM") {
        if (!session.isOnline || session.isHost) startRace()
    }
    private val retryBtn = Button("RACE AGAIN", 0xFF00B4D8.toInt()) {
        if (!session.isOnline || session.isHost) startRace()
    }
    private val garageBtn = Button("GARAGE", 0xFF262D5A.toInt()) {
        if (!session.isOnline || session.isHost) returnToGarage()
    }
    private val menuButtons = ButtonSet()

    // Layout rects (updated in layout(w, h))
    private val steerLeftRect = RectF()
    private val steerRightRect = RectF()
    private val driftRect = RectF()
    private val itemRect = RectF()
    private val hudPillRect = RectF()
    private val mapRect = RectF()
    private val driftBarRect = RectF()
    private val driftFillRect = RectF()
    private val cardRect = RectF()
    private val menuHeaderRect = RectF()
    private val tmpRect = RectF()
    private var isCompactH = false
    private var isShortResultsH = false
    private var isTwoColResults = false

    init {
        initMinimap()
        initItemBoxes()
        setupRacersForLobby()
        refreshGarageLabels(force = true)
        startLoop()
    }

    private fun initMinimap() {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        val pt = FloatArray(8)
        for (i in 0 until MINIMAP_PTS) {
            sampleTrackAt(i.toFloat() / MINIMAP_PTS, pt)
            if (pt[0] < minX) minX = pt[0]
            if (pt[0] > maxX) maxX = pt[0]
            if (pt[2] < minZ) minZ = pt[2]
            if (pt[2] > maxZ) maxZ = pt[2]
        }
        val span = maxOf(maxX - minX, maxZ - minZ).coerceAtLeast(1f)
        val padX = (span - (maxX - minX)) * 0.5f
        val padZ = (span - (maxZ - minZ)) * 0.5f
        for (i in 0 until MINIMAP_PTS) {
            sampleTrackAt(i.toFloat() / MINIMAP_PTS, pt)
            mapNormX[i] = (pt[0] - minX + padX) / span
            mapNormZ[i] = (pt[2] - minZ + padZ) / span
        }
    }

    private fun initItemBoxes() {
        var idx = 0
        for (setIdx in 0 until ITEM_BOX_SETS) {
            for (latIdx in 0 until 3) {
                boxS[idx] = ITEM_BOX_S[setIdx]
                boxLat[idx] = ITEM_BOX_LAT[latIdx]
                boxRespawn[idx] = 0f
                idx++
            }
        }
    }

    private fun setupRacersForLobby() {
        synchronized(simLock) {
            val humans = session.players
            val humanCount = if (session.isOnline) minOf(humans.size, 4) else 1
            for (i in 0 until MAX_RACERS) {
                val r = racers[i]
                r.color = KART_COLORS[i]
                racerColorsSnapshot[i] = r.color
                if (i < humanCount) {
                    val p = humans.getOrNull(i)
                    r.isBot = false
                    r.playerId = p?.id ?: session.localId
                    r.name = p?.name ?: "You"
                } else {
                    r.isBot = true
                    r.playerId = -1
                    r.name = BOT_NAMES[i]
                }
                if (r.playerId == session.localId) localSlot = i
                resetRacerForGrid(r, i)
            }
            if (!session.isOnline) {
                localSlot = 0
                racers[0].playerId = 0
                racers[0].isBot = false
                racers[0].name = "You"
            }
            updateAllKartWorldTransforms()
        }
    }

    private fun resetRacerForGrid(r: Racer, slot: Int) {
        val row = slot / 2
        val col = if (slot % 2 == 0) -2.4f else 2.4f
        r.s = -(0.008f + row * 0.011f)
        r.lat = col
        r.relAngle = 0f
        r.speed = 0f
        r.hopY = 0f
        r.hopVel = 0f
        r.driftDir = 0
        r.driftDuration = 0f
        r.lastDriftTier = 0
        r.sparkTimer = 0f
        r.heldItem = ITEM_NONE
        r.boostTimer = 0f
        r.boostPower = 0f
        r.shieldTimer = 0f
        r.spinTimer = 0f
        r.finishedRank = 0
        r.finishTime = 0f
        r.lastLap = 1
        r.rank = slot + 1
        r.driftScore = 0
        r.hitScore = 0
        r.aiTargetLat = col
        r.aiItemDelay = 1.4f + (slot % 3) * 0.6f
        r.aiDriftCd = 0f
        r.netSteer = 0f
        r.netDrift = false
        r.netFireQueued = false
        rankOrder[slot] = slot
    }

    private fun startRace() {
        synchronized(simLock) {
            setupRacersForLobby()
            initItemBoxes()
            for (i in 0 until MAX_ROCKETS) rktActive[i] = false
            for (i in 0 until MAX_OILS) oilActive[i] = false
            raceTime = 0f
            countdownTimer = 3.2f
            lastCountdownBeep = 4
            statsRecordedForRace = false
            hudResultsReady = false
            hudRank = localSlot + 1
            hudLap = 1
            hudItem = ITEM_NONE
            hudDriftTier = DRIFT_TIER_NONE
            hudDriftFrac = 0f
            hudShield = false
            hudKmh = 0
            hudCountdownIdx = 1
            steerInput = 0f
            driftHeld = false
            localFireQueued = false
            leftSteerPtr = -1
            rightSteerPtr = -1
            driftPtr = -1
            camInit = false
            gameState = STATE_RACING
        }
        floatingText.clear()
        hitStop.reset()
        cameraRig.reset()
        activeEngineLv = Progression.getUpgradeLevel(UPG_ENGINE)
        activeDriftLv = Progression.getUpgradeLevel(UPG_DRIFT)
        activeTurboLv = Progression.getUpgradeLevel(UPG_TURBO)
        if (hasPlayedOnce) {
            GameStats.recordPlayStart("kart3d", "3D")
        } else {
            hasPlayedOnce = true
        }
        SoundEngine.setIntensity(0.75f)
        if (session.isOnline && session.isHost) {
            broadcastHostState()
        }
        app.postInvalidate()
    }

    private fun returnToGarage() {
        synchronized(simLock) {
            gameState = STATE_MENU
            setupRacersForLobby()
        }
        SoundEngine.setIntensity(0.45f)
        if (session.isOnline && session.isHost) {
            broadcastHostState()
        }
        app.postInvalidate()
    }

    private fun cycleDifficultyFromMenu() {
        Progression.cycleDifficulty()
        SoundEngine.click()
        refreshGarageLabels(force = true)
        app.invalidate()
    }

    private fun buyUpgrade(key: String) {
        val cur = Progression.getUpgradeLevel(key)
        if (cur >= MAX_UPGRADE_LV) {
            SoundEngine.tap()
            floatingText.spawn(width * 0.5f, height * 0.45f, "MAX LEVEL!", 0xFFFFD166.toInt(), 1.0f, 0.7f)
            return
        }
        val cost = upgradeCost(cur)
        if (Progression.upgradeItem(key, MAX_UPGRADE_LV, cost)) {
            SoundEngine.coin(cur + 2)
            SoundEngine.haptic(app, heavy = false)
            floatingText.spawn(width * 0.5f, height * 0.44f, "UPGRADED LV.${cur + 1}!", 0xFF00F5D4.toInt(), 1.1f, 0.85f)
            refreshGarageLabels(force = true)
        } else {
            SoundEngine.hit()
            floatingText.spawn(width * 0.5f, height * 0.44f, "NEED $cost COINS!", 0xFFFF4D6D.toInt(), 1.0f, 0.75f)
        }
        app.invalidate()
    }

    private fun refreshGarageLabels(force: Boolean = false) {
        val eng = Progression.getUpgradeLevel(UPG_ENGINE)
        val drf = Progression.getUpgradeLevel(UPG_DRIFT)
        val trb = Progression.getUpgradeLevel(UPG_TURBO)
        val coins = Progression.coins
        val diff = Progression.difficulty
        if (!force && eng == cachedEngineLv && drf == cachedDriftLv && trb == cachedTurboLv &&
            coins == cachedCoins && diff == cachedDiff
        ) return

        cachedEngineLv = eng
        cachedDriftLv = drf
        cachedTurboLv = trb
        activeEngineLv = eng
        activeDriftLv = drf
        activeTurboLv = trb
        cachedCoins = coins
        cachedCoinsStr = coins.toString()
        cachedDiff = diff
        cachedDiffStr = "AI: ${Progression.diffName}"
        diffBtn.label = cachedDiffStr
        diffBtn.color = Progression.diffColor

        upgEngBtn.label = "ENGINE Lv.$eng"
        upgEngBtn.sub = if (eng >= MAX_UPGRADE_LV) "MAXED" else "${upgradeCost(eng)} COINS"
        upgEngBtn.color = if (eng >= MAX_UPGRADE_LV) 0xFF2EB872.toInt() else 0xFF1E2952.toInt()

        upgDrfBtn.label = "DRIFT Lv.$drf"
        upgDrfBtn.sub = if (drf >= MAX_UPGRADE_LV) "MAXED" else "${upgradeCost(drf)} COINS"
        upgDrfBtn.color = if (drf >= MAX_UPGRADE_LV) 0xFF2EB872.toInt() else 0xFF1E2952.toInt()

        upgTrbBtn.label = "TURBO Lv.$trb"
        upgTrbBtn.sub = if (trb >= MAX_UPGRADE_LV) "MAXED" else "${upgradeCost(trb)} COINS"
        upgTrbBtn.color = if (trb >= MAX_UPGRADE_LV) 0xFF2EB872.toInt() else 0xFF1E2952.toInt()

        if (session.isOnline && !session.isHost) {
            raceBtn.label = "WAITING FOR HOST..."
            raceBtn.sub = "LAN MP · ${session.players.size} Players"
            raceBtn.enabled = false
            retryBtn.label = "WAITING FOR HOST..."
            retryBtn.enabled = false
            garageBtn.enabled = false
        } else {
            raceBtn.label = if (session.isOnline) "START LAN RACE" else "RACE 3D"
            raceBtn.sub = "Steer · Hold DRIFT · Tap ITEM"
            raceBtn.enabled = true
            retryBtn.label = "RACE AGAIN"
            retryBtn.enabled = true
            garageBtn.enabled = true
        }
    }

    // ---- 3D Mesh Generation ----

    override fun onGlInit() {
        buildTrackMeshes()
        buildKartMeshes()
        buildPropMeshes()
    }

    private fun buildTrackMeshes() {
        val roadMb = MeshBuilder()
        val vergeMb = MeshBuilder()
        val curbMb = MeshBuilder()
        val pylonMb = MeshBuilder()
        val archMb = MeshBuilder()
        val neonMb = MeshBuilder()
        val gantryMb = MeshBuilder()
        val boostMb = MeshBuilder()

        val p0 = FloatArray(8)
        val p1 = FloatArray(8)
        val vTileTotal = 70f
        val vergeOut = ROAD_HALF_WIDTH + 7.6f
        val curbOut = ROAD_HALF_WIDTH + 0.72f

        for (i in 0 until TRACK_SEGS) {
            val s0 = i.toFloat() / TRACK_SEGS
            val s1 = (i + 1).toFloat() / TRACK_SEGS
            sampleTrackAt(s0, p0)
            sampleTrackAt(s1, p1)

            val v0 = s0 * vTileTotal
            val v1 = s1 * vTileTotal

            // Track surface normal from cross(right, forward)
            val nx = -p0[7] * p0[4]
            val ny = p0[7] * p0[3] - p0[6] * p0[5]
            val nz = p0[6] * p0[4]
            val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            val unx = nx / nLen
            val uny = ny / nLen
            val unz = nz / nLen

            // Asphalt road quad (u: 0..1 across width so TEX_ASPHALT lane dashes stay centered!)
            val lx0 = p0[0] - p0[6] * ROAD_HALF_WIDTH
            val lz0 = p0[2] - p0[7] * ROAD_HALF_WIDTH
            val rx0 = p0[0] + p0[6] * ROAD_HALF_WIDTH
            val rz0 = p0[2] + p0[7] * ROAD_HALF_WIDTH
            val lx1 = p1[0] - p1[6] * ROAD_HALF_WIDTH
            val lz1 = p1[2] - p1[7] * ROAD_HALF_WIDTH
            val rx1 = p1[0] + p1[6] * ROAD_HALF_WIDTH
            val rz1 = p1[2] + p1[7] * ROAD_HALF_WIDTH

            roadMb.quadUv(
                lx0, p0[1], lz0,
                rx0, p0[1], rz0,
                rx1, p1[1], rz1,
                lx1, p1[1], lz1,
                unx, uny, unz,
                0.95f, 0.96f, 1.0f,
                0f, v0, 1f, v0, 1f, v1, 0f, v1
            )

            // Grass verges (left & right) sloping slightly downward at outer bank
            val lox0 = p0[0] - p0[6] * vergeOut
            val loz0 = p0[2] - p0[7] * vergeOut
            val lox1 = p1[0] - p1[6] * vergeOut
            val loz1 = p1[2] - p1[7] * vergeOut
            val rox0 = p0[0] + p0[6] * vergeOut
            val roz0 = p0[2] + p0[7] * vergeOut
            val rox1 = p1[0] + p1[6] * vergeOut
            val roz1 = p1[2] + p1[7] * vergeOut

            vergeMb.quadUv(
                lox0, p0[1] - 0.35f, loz0,
                lx0, p0[1] - 0.04f, lz0,
                lx1, p1[1] - 0.04f, lz1,
                lox1, p1[1] - 0.35f, loz1,
                unx, uny, unz,
                0.85f, 1.0f, 0.85f,
                0f, v0, 1f, v0, 1f, v1, 0f, v1
            )
            vergeMb.quadUv(
                rx0, p0[1] - 0.04f, rz0,
                rox0, p0[1] - 0.35f, roz0,
                rox1, p1[1] - 0.35f, roz1,
                rx1, p1[1] - 0.04f, rz1,
                unx, uny, unz,
                0.85f, 1.0f, 0.85f,
                0f, v0, 1f, v0, 1f, v1, 0f, v1
            )

            // Alternating red/white racing curbs
            val redCurb = (i % 2 == 0)
            val cr = if (redCurb) 0.96f else 0.95f
            val cg = if (redCurb) 0.22f else 0.96f
            val cb = if (redCurb) 0.30f else 0.98f

            val lcx0 = p0[0] - p0[6] * curbOut
            val lcz0 = p0[2] - p0[7] * curbOut
            val lcx1 = p1[0] - p1[6] * curbOut
            val lcz1 = p1[2] - p1[7] * curbOut
            val rcx0 = p0[0] + p0[6] * curbOut
            val rcz0 = p0[2] + p0[7] * curbOut
            val rcx1 = p1[0] + p1[6] * curbOut
            val rcz1 = p1[2] + p1[7] * curbOut

            curbMb.quad(
                lcx0, p0[1] + 0.07f, lcz0,
                lx0, p0[1] + 0.03f, lz0,
                lx1, p1[1] + 0.03f, lz1,
                lcx1, p1[1] + 0.07f, lcz1,
                unx, uny, unz, cr, cg, cb
            )
            curbMb.quad(
                rx0, p0[1] + 0.03f, rz0,
                rcx0, p0[1] + 0.07f, rcz0,
                rcx1, p1[1] + 0.07f, rcz1,
                rx1, p1[1] + 0.03f, rz1,
                unx, uny, unz, cr, cg, cb
            )

            // Elevated track support pylons every 8 segments
            if (i % 8 == 0 && p0[1] > 0.5f) {
                val pyH = p0[1] + 2.0f
                val pyCy = p0[1] - pyH * 0.5f - 0.1f
                pylonMb.box(1.1f, pyH, 1.1f, 0.28f, 0.34f, 0.52f, p0[0] - p0[6] * 4.2f, pyCy, p0[2] - p0[7] * 4.2f)
                pylonMb.box(1.1f, pyH, 1.1f, 0.28f, 0.34f, 0.52f, p0[0] + p0[6] * 4.2f, pyCy, p0[2] + p0[7] * 4.2f)
            }
        }

        // Neon tunnel arches (cluster at s = 0.42..0.56 + sector arches at 0.16, 0.28, 0.72, 0.88)
        val archPos = floatArrayOf(0.16f, 0.28f, 0.42f, 0.443f, 0.466f, 0.49f, 0.513f, 0.536f, 0.56f, 0.72f, 0.88f)
        for (aIdx in archPos.indices) {
            sampleTrackAt(archPos[aIdx], p0)
            val span = ROAD_HALF_WIDTH + 1.2f
            val h = 5.4f
            val lx = p0[0] - p0[6] * span
            val lz = p0[2] - p0[7] * span
            val rx = p0[0] + p0[6] * span
            val rz = p0[2] + p0[7] * span
            val baseY = p0[1]
            // Dark metallic pillars
            addOrientedBox(archMb, lx, baseY + h * 0.5f, lz, p0[6], p0[7], p0[3], p0[5], 0.55f, h, 0.55f, 0.24f, 0.30f, 0.48f)
            addOrientedBox(archMb, rx, baseY + h * 0.5f, rz, p0[6], p0[7], p0[3], p0[5], 0.55f, h, 0.55f, 0.24f, 0.30f, 0.48f)
            // Glowing neon overhead crossbeam & inner side strips
            val nr = if (aIdx % 3 == 0) 0f else if (aIdx % 3 == 1) 1f else 1f
            val ng = if (aIdx % 3 == 0) 0.95f else if (aIdx % 3 == 1) 0.25f else 0.82f
            val nb = if (aIdx % 3 == 0) 0.88f else if (aIdx % 3 == 1) 0.65f else 0.30f
            addOrientedBox(neonMb, p0[0], baseY + h, p0[2], p0[6], p0[7], p0[3], p0[5], span * 2f + 0.7f, 0.45f, 0.5f, nr, ng, nb)
            addOrientedBox(neonMb, lx + p0[6] * 0.32f, baseY + h * 0.5f, lz + p0[7] * 0.32f, p0[6], p0[7], p0[3], p0[5], 0.14f, h - 0.5f, 0.22f, nr, ng, nb)
            addOrientedBox(neonMb, rx - p0[6] * 0.32f, baseY + h * 0.5f, rz - p0[7] * 0.32f, p0[6], p0[7], p0[3], p0[5], 0.14f, h - 0.5f, 0.22f, nr, ng, nb)
        }

        // Start/Finish Checkered Gantry at s = 0
        sampleTrackAt(0f, p0)
        val gSpan = ROAD_HALF_WIDTH + 1.0f
        val gh = 5.8f
        addOrientedBox(archMb, p0[0] - p0[6] * gSpan, p0[1] + gh * 0.5f, p0[2] - p0[7] * gSpan, p0[6], p0[7], p0[3], p0[5], 0.7f, gh, 0.7f, 0.9f, 0.92f, 0.98f)
        addOrientedBox(archMb, p0[0] + p0[6] * gSpan, p0[1] + gh * 0.5f, p0[2] + p0[7] * gSpan, p0[6], p0[7], p0[3], p0[5], 0.7f, gh, 0.7f, 0.9f, 0.92f, 0.98f)
        for (c in 0 until 8) {
            val latOff = -gSpan + (c + 0.5f) * (gSpan * 2f / 8f)
            val cx = p0[0] + p0[6] * latOff
            val cz = p0[2] + p0[7] * latOff
            val bw = gSpan * 2f / 8f
            val white = c % 2 == 0
            gantryMb.let {
                addOrientedBox(it, cx, p0[1] + gh, cz, p0[6], p0[7], p0[3], p0[5], bw, 0.85f, 0.55f, if (white) 1f else 0.12f, if (white) 1f else 0.14f, if (white) 1f else 0.20f)
                addOrientedBox(it, cx, p0[1] + 0.04f, cz, p0[6], p0[7], p0[3], p0[5], bw, 0.05f, 1.3f, if (white) 0.98f else 0.10f, if (white) 0.98f else 0.12f, if (white) 0.98f else 0.16f)
            }
        }

        // Boost Pads (glowing cyan/gold chevrons)
        for (bIdx in 0 until BOOST_PAD_COUNT) {
            sampleTrackAt(BOOST_PAD_S[bIdx], p0)
            val bl = BOOST_PAD_LAT[bIdx]
            val bx = p0[0] + p0[6] * bl
            val bz = p0[2] + p0[7] * bl
            addOrientedBox(boostMb, bx, p0[1] + 0.05f, bz, p0[6], p0[7], p0[3], p0[5], 2.5f, 0.06f, 4.2f, 0.05f, 0.96f, 0.88f)
        }

        roadMesh = roadMb.build()
        vergeMesh = vergeMb.build()
        curbMesh = curbMb.build()
        pylonMesh = pylonMb.build()
        archMesh = archMb.build()
        neonArchMesh = neonMb.build()
        gantryMesh = gantryMb.build()
        boostPadMesh = boostMb.build()
        floorMesh = MeshBuilder().box(1f, 1f, 1f).build()
    }

    private fun addOrientedBox(
        mb: MeshBuilder,
        cx: Float, cy: Float, cz: Float,
        rx: Float, rz: Float,
        fx: Float, fz: Float,
        w: Float, h: Float, d: Float,
        r: Float, g: Float, b: Float
    ) {
        val fLen = hypot(fx, fz).coerceAtLeast(1e-5f)
        val ufx = fx / fLen
        val ufz = fz / fLen
        val hw = w * 0.5f
        val hh = h * 0.5f
        val hd = d * 0.5f

        val x0 = cx - rx * hw - ufx * hd; val z0 = cz - rz * hw - ufz * hd
        val x1 = cx + rx * hw - ufx * hd; val z1 = cz + rz * hw - ufz * hd
        val x2 = cx + rx * hw + ufx * hd; val z2 = cz + rz * hw + ufz * hd
        val x3 = cx - rx * hw + ufx * hd; val z3 = cz - rz * hw + ufz * hd
        val y0 = cy - hh
        val y1 = cy + hh

        mb.quad(x0, y1, z0, x1, y1, z1, x2, y1, z2, x3, y1, z3, 0f, 1f, 0f, r, g, b)
        mb.quad(x3, y0, z3, x2, y0, z2, x1, y0, z1, x0, y0, z0, 0f, -1f, 0f, r, g, b)
        mb.quad(x0, y0, z0, x1, y0, z1, x1, y1, z1, x0, y1, z0, -ufx, 0f, -ufz, r, g, b)
        mb.quad(x2, y0, z2, x3, y0, z3, x3, y1, z3, x2, y1, z2, ufx, 0f, ufz, r, g, b)
        mb.quad(x3, y0, z3, x0, y0, z0, x0, y1, z0, x3, y1, z3, -rx, 0f, -rz, r, g, b)
        mb.quad(x1, y0, z1, x2, y0, z2, x2, y1, z2, x1, y1, z1, rx, 0f, rz, r, g, b)
    }

    private fun buildKartMeshes() {
        // Painted body shell (white vertices so Mat3D tintHex colors it cleanly per racer)
        val body = MeshBuilder()
        body.box(1.18f, 0.32f, 2.05f, 1f, 1f, 1f, 0f, 0.34f, 0.05f) // main tub
        body.box(0.76f, 0.24f, 0.75f, 1f, 1f, 1f, 0f, 0.32f, -0.85f) // tapered nose cone
        body.box(1.42f, 0.22f, 0.95f, 0.90f, 0.92f, 0.96f, 0f, 0.30f, 0.15f) // side pods
        body.box(1.36f, 0.09f, 0.32f, 1f, 1f, 1f, 0f, 0.86f, 0.96f) // rear wing
        body.box(0.10f, 0.36f, 0.20f, 0.85f, 0.85f, 0.9f, -0.44f, 0.66f, 0.95f) // wing strut L
        body.box(0.10f, 0.36f, 0.20f, 0.85f, 0.85f, 0.9f, 0.44f, 0.66f, 0.95f) // wing strut R
        kartBodyMesh = body.build()

        // Untinted chassis: 4 tires, dark seat, driver helmet, twin exhausts
        val det = MeshBuilder()
        val wc = 0.14f
        det.box(0.32f, 0.48f, 0.56f, wc, wc, wc, -0.78f, 0.24f, -0.68f) // FL tire
        det.box(0.32f, 0.48f, 0.56f, wc, wc, wc, 0.78f, 0.24f, -0.68f)  // FR tire
        det.box(0.38f, 0.54f, 0.64f, wc, wc, wc, -0.82f, 0.27f, 0.68f)  // RL tire
        det.box(0.38f, 0.54f, 0.64f, wc, wc, wc, 0.82f, 0.27f, 0.68f)   // RR tire
        det.box(0.54f, 0.32f, 0.48f, 0.18f, 0.20f, 0.28f, 0f, 0.58f, 0.16f) // cockpit/seat
        det.box(0.46f, 0.44f, 0.46f, 0.94f, 0.96f, 1.0f, 0f, 0.90f, 0.12f) // driver helmet
        det.box(0.36f, 0.14f, 0.08f, 0.10f, 0.85f, 1.0f, 0f, 0.92f, -0.10f) // visor
        det.box(0.16f, 0.16f, 0.38f, 0.70f, 0.74f, 0.82f, -0.28f, 0.42f, 1.08f) // exhaust L
        det.box(0.16f, 0.16f, 0.38f, 0.70f, 0.74f, 0.82f, 0.28f, 0.42f, 1.08f)  // exhaust R
        kartDetailMesh = det.build()
    }

    private fun buildPropMeshes() {
        itemBoxMesh = MeshBuilder().box(1.15f, 1.15f, 1.15f).build()
        val rkt = MeshBuilder()
        rkt.box(0.36f, 0.36f, 1.25f, 1f, 0.24f, 0.32f, 0f, 0f, 0f)
        rkt.box(0.52f, 0.12f, 0.42f, 1f, 0.82f, 0.20f, 0f, 0f, 0.38f)
        rkt.box(0.12f, 0.52f, 0.42f, 1f, 0.82f, 0.20f, 0f, 0f, 0.38f)
        rocketMesh = rkt.build()
        oilMesh = MeshBuilder().cylinder(1.35f, 0.08f, 14, 0.14f, 0.10f, 0.24f).build()
        shieldRingMesh = MeshBuilder().torus(1.45f, 0.11f, 20, 8, 0.1f, 0.95f, 0.88f).build()
    }

    // ---- Simulation & Physics (Host / SP) ----

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val road = roadMesh ?: return
        val verge = vergeMesh ?: return
        val curb = curbMesh ?: return
        val pylon = pylonMesh ?: return
        val arch = archMesh ?: return
        val neon = neonArchMesh ?: return
        val gantry = gantryMesh ?: return
        val boostPad = boostPadMesh ?: return
        val floor = floorMesh ?: return
        val kBody = kartBodyMesh ?: return
        val kDetail = kartDetailMesh ?: return
        val boxMesh = itemBoxMesh ?: return
        val rktMesh = rocketMesh ?: return
        val oilM = oilMesh ?: return
        val shieldM = shieldRingMesh ?: return

        synchronized(simLock) {
            if (!session.isOnline || session.isHost) {
                stepSimulation(dt)
            } else {
                stepGuestVisuals(dt)
            }
            updateCameraAndHud(dt)
        }

        // Draw sky floor grid beneath elevated track
        mat.draw(
            shader, floor,
            0f, -2.3f, 0f,
            420f, 1f, 420f,
            tintHex = 0xFF1A2246.toInt(),
            texId = textureId(SurfaceTextures.TEX_NEON_GRID),
            uvScale = 48f
        )

        // Draw textured circuit track & grass verges & curbs
        mat.draw(shader, road, 0f, 0f, 0f, texId = textureId(SurfaceTextures.TEX_ASPHALT), uvScale = 1f)
        mat.draw(shader, verge, 0f, 0f, 0f, texId = textureId(SurfaceTextures.TEX_GRASS), uvScale = 1f)
        mat.draw(shader, curb, 0f, 0f, 0f)
        mat.draw(shader, pylon, 0f, 0f, 0f)
        mat.draw(shader, arch, 0f, 0f, 0f)
        mat.draw(shader, neon, 0f, 0f, 0f, emissive = 0.88f)
        mat.draw(shader, gantry, 0f, 0f, 0f, emissive = 0.28f)
        mat.draw(shader, boostPad, 0f, 0f, 0f, emissive = 0.85f)

        // Draw floating rotating Item Boxes
        val spinY = elapsedTime * 115f
        val spinX = elapsedTime * 48f
        for (i in 0 until ITEM_BOX_COUNT) {
            if (boxRespawn[i] > 0f) continue
            sampleTrackAt(boxS[i], tmpPt)
            val bx = tmpPt[0] + tmpPt[6] * boxLat[i]
            val bz = tmpPt[2] + tmpPt[7] * boxLat[i]
            val by = tmpPt[1] + 1.05f + sin(elapsedTime * 3.6f + i) * 0.20f
            mat.draw(
                shader, boxMesh,
                bx, by, bz,
                1f, 1f, 1f,
                rotX = spinX, rotY = spinY + i * 28f,
                tintHex = if (i % 2 == 0) 0xFF00E5FF.toInt() else 0xFFFFD166.toInt(),
                emissive = 0.55f,
                gridMode = 2f
            )
        }

        // Draw active Oil Slicks
        for (i in 0 until MAX_OILS) {
            if (!oilActive[i]) continue
            sampleTrackAt(oilS[i], tmpPt)
            val ox = tmpPt[0] + tmpPt[6] * oilLat[i]
            val oz = tmpPt[2] + tmpPt[7] * oilLat[i]
            mat.draw(shader, oilM, ox, tmpPt[1] + 0.06f, oz, 1f, 1f, 1f, tintHex = 0xFF2B1B4D.toInt(), emissive = 0.15f)
        }

        // Draw Homing Rockets
        for (i in 0 until MAX_ROCKETS) {
            if (!rktActive[i]) continue
            sampleTrackAt(rktS[i], tmpPt)
            val rx = tmpPt[0] + tmpPt[6] * rktLat[i]
            val rz = tmpPt[2] + tmpPt[7] * rktLat[i]
            val ry = tmpPt[1] + 0.72f
            val rYaw = atan2(-tmpPt[3], -tmpPt[5]) * (180f / PI.toFloat())
            mat.draw(shader, rktMesh, rx, ry, rz, 1.15f, 1.15f, 1.15f, rotY = rYaw, rotZ = elapsedTime * 360f, tintHex = 0xFFFFFFFF.toInt(), emissive = 0.8f)
        }

        // Draw all 6 Karts + contact shadows + drift sparks + shield bubbles
        val cube = fxCube
        val sMesh = shadowMesh
        for (i in 0 until MAX_RACERS) {
            val r = racers[i]
            if (sMesh != null) {
                mat.drawContactShadow(shader, sMesh, r.wx, r.wy + 0.09f - r.hopY, r.wz, radius = 1.65f, alpha = 0.52f)
            }
            mat.draw(
                shader, kBody,
                r.wx, r.wy, r.wz,
                1f, 1f, 1f,
                rotX = r.pitchDeg, rotY = r.yawDeg, rotZ = r.rollDeg,
                tintHex = r.color,
                emissive = if (r.boostTimer > 0f) 0.35f else 0.05f
            )
            mat.draw(
                shader, kDetail,
                r.wx, r.wy, r.wz,
                1f, 1f, 1f,
                rotX = r.pitchDeg, rotY = r.yawDeg, rotZ = r.rollDeg
            )
            // 3-Tier Drift Spark glow behind rear tires
            if (r.driftDir != 0 && cube != null) {
                val tier = driftTierForDuration(r.driftDuration)
                val sparkCol = DRIFT_COLORS[tier]
                val spScale = 0.22f + tier * 0.11f
                val rad = r.yawDeg * (PI.toFloat() / 180f)
                val backX = sin(rad) * 1.18f
                val backZ = cos(rad) * 1.18f
                mat.draw(
                    shader, cube,
                    r.wx + backX, r.wy + 0.28f, r.wz + backZ,
                    spScale, spScale, spScale,
                    rotY = elapsedTime * 420f,
                    tintHex = sparkCol,
                    emissive = 1f
                )
            }
            // Shield Bubble aura
            if (r.shieldTimer > 0f) {
                mat.draw(
                    shader, shieldM,
                    r.wx, r.wy + 0.55f, r.wz,
                    1f, 1f, 1f,
                    rotX = 90f, rotY = elapsedTime * 160f, rotZ = elapsedTime * 90f,
                    tintHex = 0xFF00F5D4.toInt(),
                    emissive = 0.9f
                )
            }
        }
    }

    private fun stepSimulation(dt: Float) {
        if (gameState == STATE_MENU || gameState == STATE_RESULTS) {
            // Attract / victory lap autopilot cruise
            for (i in 0 until MAX_RACERS) {
                val r = racers[i]
                r.s = (r.s + (19f / TRACK_LENGTH) * dt) % 1f
                if (gameState == STATE_MENU) {
                    r.lat = sin(elapsedTime * 0.7f + i * 1.1f) * 3.0f
                }
                r.yawDeg = 0f
            }
            updateAllKartWorldTransforms()
            return
        }

        // Countdown 3..2..1..GO!
        if (countdownTimer > 0f) {
            countdownTimer = (countdownTimer - dt).coerceAtLeast(0f)
            val beep = when {
                countdownTimer > 2.15f -> 3
                countdownTimer > 1.15f -> 2
                countdownTimer > 0.15f -> 1
                else -> 0
            }
            if (beep < lastCountdownBeep) {
                lastCountdownBeep = beep
                if (beep > 0) {
                    hudCountdownIdx = 4 - beep // 1="3", 2="2", 3="1"
                    SoundEngine.tap()
                    SoundEngine.haptic(app, heavy = false)
                } else {
                    hudCountdownIdx = 4 // "GO!"
                    SoundEngine.boost()
                    SoundEngine.haptic(app, heavy = true)
                    queuePopup(POPUP_GO)
                }
            }
            if (countdownTimer <= 0.01f) {
                hudCountdownIdx = 0
            }
            updateAllKartWorldTransforms()
            return
        }

        if (dt <= 0f) {
            updateAllKartWorldTransforms()
            return
        }

        raceTime += dt

        // Respawn item boxes
        for (i in 0 until ITEM_BOX_COUNT) {
            if (boxRespawn[i] > 0f) boxRespawn[i] = (boxRespawn[i] - dt).coerceAtLeast(0f)
        }
        // Decay oil slicks
        for (i in 0 until MAX_OILS) {
            if (!oilActive[i]) continue
            oilTimer[i] -= dt
            if (oilTimer[i] <= 0f) oilActive[i] = false
        }

        val engLv = activeEngineLv
        val drfLv = activeDriftLv
        val trbLv = activeTurboLv
        val botIq = Progression.botIQ // 0.35, 0.65, 0.88, 1.0
        val diff = Progression.difficulty

        val leadHumanS = leadHumanProgress()

        // Step all 6 racers
        for (i in 0 until MAX_RACERS) {
            val r = racers[i]
            val isLocal = (i == localSlot) && !r.isBot

            var steer = 0f
            var drift = false
            var fireItem = false

            if (r.finishedRank > 0) {
                // Finished racers coast smoothly forward along centerline
                steer = (-r.lat * 0.25f).coerceIn(-0.6f, 0.6f)
            } else if (isLocal) {
                steer = steerInput
                drift = driftHeld
                if (localFireQueued) {
                    localFireQueued = false
                    fireItem = true
                }
            } else if (!r.isBot) {
                steer = r.netSteer
                drift = r.netDrift
                if (r.netFireQueued) {
                    r.netFireQueued = false
                    fireItem = true
                }
            } else {
                // Smart rubber-banded AI bot
                val curv = curvatureAt(r.s + 0.015f)
                val curvSharp = abs(curv)
                // Avoid oil slicks ahead, otherwise seek item box if empty, else apex line
                var desiredLat = -curv * 95f
                desiredLat = desiredLat.coerceIn(-4.2f, 4.2f)
                if (r.heldItem == ITEM_NONE) {
                    for (b in 0 until ITEM_BOX_COUNT) {
                        if (boxRespawn[b] > 0f) continue
                        val ds = wrapDeltaS(boxS[b] - r.s)
                        if (ds > 0f && ds < 0.045f && abs(boxLat[b] - r.lat) < 4.5f) {
                            desiredLat = boxLat[b]
                            break
                        }
                    }
                }
                for (o in 0 until MAX_OILS) {
                    if (!oilActive[o]) continue
                    val ds = wrapDeltaS(oilS[o] - r.s)
                    if (ds > 0.002f && ds < 0.03f && abs(oilLat[o] - r.lat) < 2.2f) {
                        desiredLat = if (oilLat[o] >= 0f) -3.8f else 3.8f
                        break
                    }
                }
                r.aiTargetLat += (desiredLat - r.aiTargetLat) * (dt * 4f).coerceAtMost(1f)
                steer = ((r.aiTargetLat - r.lat) * 0.45f - r.relAngle * 1.4f).coerceIn(-1f, 1f)

                if (r.aiDriftCd > 0f) r.aiDriftCd -= dt
                if (r.driftDir != 0) {
                    val targetTier = if (diff >= 2) DRIFT_TIER_ORANGE else DRIFT_TIER_BLUE
                    if (driftTierForDuration(r.driftDuration) >= targetTier || curvSharp < 0.008f) {
                        drift = false
                        r.aiDriftCd = 1.6f - botIq * 0.7f
                    } else {
                        drift = true
                    }
                } else if (r.aiDriftCd <= 0f && curvSharp > 0.015f && abs(steer) > 0.35f && r.speed > 20f && botIq > 0.4f) {
                    drift = true
                }

                if (r.heldItem != ITEM_NONE) {
                    r.aiItemDelay -= dt
                    if (r.aiItemDelay <= 0f) {
                        fireItem = true
                        r.aiItemDelay = 1.4f + Random.nextFloat() * 1.6f
                    }
                }
            }

            // Item firing
            if (fireItem && r.heldItem != ITEM_NONE && r.spinTimer <= 0f) {
                activateItem(r)
            }

            // Timers
            if (r.boostTimer > 0f) r.boostTimer = (r.boostTimer - dt).coerceAtLeast(0f)
            if (r.shieldTimer > 0f) r.shieldTimer = (r.shieldTimer - dt).coerceAtLeast(0f)

            // Spin-out state
            if (r.spinTimer > 0f) {
                r.spinTimer = (r.spinTimer - dt).coerceAtLeast(0f)
                r.driftDir = 0
                r.driftDuration = 0f
                r.lastDriftTier = 0
                r.speed += (10f - r.speed) * (dt * 6f).coerceAtMost(1f)
            } else {
                // Base top speed + upgrades + AI rubber-banding
                val playerBaseTop = 36f + engLv * 1.35f
                var topSpeed = if (!r.isBot) {
                    playerBaseTop
                } else {
                    val diffScale = when (diff) {
                        0 -> 0.86f
                        2 -> 1.01f
                        3 -> 1.06f
                        else -> 0.95f
                    }
                    val gap = leadHumanS - r.s
                    val rubber = (gap * 38f * (0.4f + botIq * 0.6f)).coerceIn(-3.5f - diff, 4.5f + diff * 1.2f)
                    (35.5f * diffScale + rubber).coerceIn(25f, 46f)
                }

                // Grass off-road penalty unless boosting
                val onGrass = abs(r.lat) > ROAD_HALF_WIDTH + 0.35f
                if (onGrass && r.boostTimer <= 0f) {
                    topSpeed *= 0.78f
                }
                if (r.shieldTimer > 0f) topSpeed += 2.5f
                if (r.boostTimer > 0f) topSpeed += r.boostPower

                val accel = if (r.boostTimer > 0f) 46f else (22f + engLv * 1.8f)
                r.speed += (topSpeed - r.speed) * (dt * (accel / topSpeed.coerceAtLeast(1f))).coerceAtMost(1f)

                // 3-Tier Drift Mini-Turbo mechanics
                val driftRate = if (r.isBot) 0.95f else (1f + drfLv * 0.08f)
                val turboMult = if (r.isBot) 1f else (1f + trbLv * 0.08f)

                if (drift && r.speed > 15f) {
                    if (r.driftDir == 0 && abs(steer) > 0.14f) {
                        r.driftDir = if (steer < 0f) -1 else 1
                        r.driftDuration = 0f
                        r.lastDriftTier = 0
                        r.hopVel = 3.8f
                        if (isLocal) SoundEngine.flip()
                    }
                    if (r.driftDir != 0) {
                        val extraRate = if (steer * r.driftDir > 0.2f) 1.18f else 0.88f
                        r.driftDuration += dt * driftRate * extraRate
                        val tier = driftTierForDuration(r.driftDuration)
                        if (tier > r.lastDriftTier) {
                            r.lastDriftTier = tier
                            if (isLocal) {
                                when (tier) {
                                    DRIFT_TIER_BLUE -> SoundEngine.tap()
                                    DRIFT_TIER_ORANGE -> SoundEngine.coin(2)
                                    DRIFT_TIER_PURPLE -> {
                                        SoundEngine.perfect(4)
                                        SoundEngine.haptic(app, heavy = false)
                                    }
                                }
                            }
                            particles.burst(r.wx, r.wy + 0.35f, r.wz, DRIFT_COLORS[tier], 8, 5.5f, 0.20f)
                        }
                        r.sparkTimer -= dt
                        if (tier > 0 && r.sparkTimer <= 0f) {
                            r.sparkTimer = 0.07f
                            particles.burst(r.wx, r.wy + 0.25f, r.wz, DRIFT_COLORS[tier], 2, 3.8f, 0.15f)
                        }
                        val driftTurn = r.driftDir * 0.62f + steer * 0.55f
                        val targetRel = (driftTurn * 0.55f).coerceIn(-0.78f, 0.78f)
                        r.relAngle += (targetRel - r.relAngle) * (dt * (5.2f + drfLv * 0.35f)).coerceAtMost(1f)
                    } else {
                        val targetRel = (steer * 0.64f).coerceIn(-0.75f, 0.75f)
                        r.relAngle += (targetRel - r.relAngle) * (dt * 6.5f).coerceAtMost(1f)
                    }
                } else {
                    if (r.driftDir != 0) {
                        val tier = driftTierForDuration(r.driftDuration)
                        if (tier >= DRIFT_TIER_BLUE) {
                            val bDur = when (tier) {
                                DRIFT_TIER_BLUE -> 0.75f
                                DRIFT_TIER_ORANGE -> 1.25f
                                else -> 1.85f
                            } * turboMult
                            val bPow = when (tier) {
                                DRIFT_TIER_BLUE -> 9.5f
                                DRIFT_TIER_ORANGE -> 13.5f
                                else -> 18.0f
                            } * turboMult
                            r.boostTimer = maxOf(r.boostTimer, bDur)
                            r.boostPower = maxOf(r.boostPower, bPow)
                            r.driftScore += tier * 50
                            if (isLocal) {
                                Progression.recordCombo(tier)
                                cameraRig.zoomPunch(6f + tier * 2.5f)
                                shake(0.18f + tier * 0.09f)
                                SoundEngine.boost()
                                SoundEngine.haptic(app, heavy = tier >= DRIFT_TIER_ORANGE)
                                queuePopup(
                                    when (tier) {
                                        DRIFT_TIER_BLUE -> POPUP_MINI_TURBO
                                        DRIFT_TIER_ORANGE -> POPUP_SUPER_TURBO
                                        else -> POPUP_ULTRA_TURBO
                                    }
                                )
                            }
                            particles.burst(r.wx, r.wy + 0.4f, r.wz, DRIFT_COLORS[tier], 14, 7.5f, 0.24f)
                        }
                        r.driftDir = 0
                        r.driftDuration = 0f
                        r.lastDriftTier = 0
                    }
                    val targetRel = (steer * 0.66f).coerceIn(-0.78f, 0.78f)
                    r.relAngle += (targetRel - r.relAngle) * (dt * 7.0f).coerceAtMost(1f)
                }
            }

            // Hop physics
            if (r.hopY > 0f || r.hopVel != 0f) {
                r.hopY += r.hopVel * dt
                r.hopVel -= 26f * dt
                if (r.hopY <= 0f) {
                    r.hopY = 0f
                    r.hopVel = 0f
                }
            }

            // Advance along track centerline + lateral offset + subtle corner centrifugal drift
            val fwdSpeed = r.speed * cos(r.relAngle)
            val latSpeed = r.speed * sin(r.relAngle)
            val curv = curvatureAt(r.s)
            val centrifugal = -curv * r.speed * r.speed * 0.0055f

            r.s += (fwdSpeed * dt) / TRACK_LENGTH
            r.lat += (latSpeed + centrifugal) * dt

            // Barrier collision
            if (r.lat < -BARRIER_HALF_WIDTH) {
                r.lat = -BARRIER_HALF_WIDTH
                r.relAngle = abs(r.relAngle) * 0.35f
                r.speed *= 0.88f
                if (isLocal) { shake(0.18f); SoundEngine.tap() }
            } else if (r.lat > BARRIER_HALF_WIDTH) {
                r.lat = BARRIER_HALF_WIDTH
                r.relAngle = -abs(r.relAngle) * 0.35f
                r.speed *= 0.88f
                if (isLocal) { shake(0.18f); SoundEngine.tap() }
            }

            // Check Boost Pads
            for (bIdx in 0 until BOOST_PAD_COUNT) {
                if (abs(wrapDeltaS(r.s - BOOST_PAD_S[bIdx])) < 0.008f && abs(r.lat - BOOST_PAD_LAT[bIdx]) < 1.65f) {
                    if (r.boostTimer < 0.45f) {
                        r.boostTimer = 0.72f
                        r.boostPower = maxOf(r.boostPower, 13.5f)
                        if (isLocal) {
                            cameraRig.zoomPunch(7f)
                            SoundEngine.boost()
                            queuePopup(POPUP_BOOST_PAD)
                        }
                    }
                }
            }

            // Check Item Boxes
            for (b in 0 until ITEM_BOX_COUNT) {
                if (boxRespawn[b] > 0f) continue
                if (abs(wrapDeltaS(r.s - boxS[b])) < 0.006f && abs(r.lat - boxLat[b]) < 1.55f) {
                    boxRespawn[b] = 4.2f
                    particles.burst(r.wx, r.wy + 0.9f, r.wz, 0xFFFFD166.toInt(), 12, 6.5f, 0.22f)
                    if (r.heldItem == ITEM_NONE) {
                        r.heldItem = rollItemForRank(r.rank)
                        if (isLocal) {
                            SoundEngine.coin(3)
                            SoundEngine.haptic(app, heavy = false)
                        }
                    }
                }
            }

            // Check Oil Slicks
            for (o in 0 until MAX_OILS) {
                if (!oilActive[o]) continue
                if (oilOwner[o] == i && oilTimer[o] > 13.2f) continue // brief arming grace
                if (abs(wrapDeltaS(r.s - oilS[o])) < 0.005f && abs(r.lat - oilLat[o]) < 1.45f) {
                    oilActive[o] = false
                    if (r.shieldTimer > 0f) {
                        r.shieldTimer = 0f
                        particles.burst(r.wx, r.wy + 0.7f, r.wz, 0xFF00F5D4.toInt(), 14, 7f, 0.24f)
                        if (isLocal) { SoundEngine.clink(); queuePopup(POPUP_BLOCKED) }
                    } else {
                        r.spinTimer = 0.95f
                        particles.burst(r.wx, r.wy + 0.6f, r.wz, 0xFF9B5DE5.toInt(), 14, 7f, 0.24f)
                        if (isLocal) {
                            shake(0.55f)
                            SoundEngine.hit()
                            SoundEngine.haptic(app, heavy = true)
                            queuePopup(POPUP_OIL_SPIN)
                        }
                    }
                }
            }

            // Lap progression & Finish detection
            val curLap = (r.s.toInt() + 1).coerceIn(1, TOTAL_LAPS)
            if (r.s >= 0f && curLap > r.lastLap && r.finishedRank == 0) {
                r.lastLap = curLap
                if (isLocal) {
                    SoundEngine.perfect(curLap + 1)
                    queuePopup(if (curLap == TOTAL_LAPS) POPUP_FINAL_LAP else POPUP_LAP2)
                }
            }
            if (r.s >= TOTAL_LAPS.toFloat() && r.finishedRank == 0) {
                var finishedCount = 0
                for (k in 0 until MAX_RACERS) if (racers[k].finishedRank > 0) finishedCount++
                r.finishedRank = finishedCount + 1
                r.finishTime = raceTime
                if (isLocal && !statsRecordedForRace) {
                    onLocalRaceFinished(r)
                }
            }
        }

        // Kart-to-kart collisions
        for (a in 0 until MAX_RACERS) {
            for (b in a + 1 until MAX_RACERS) {
                val ra = racers[a]
                val rb = racers[b]
                val dsMeters = (ra.s - rb.s) * TRACK_LENGTH
                val dLat = ra.lat - rb.lat
                if (abs(dsMeters) < 2.2f && abs(dLat) < 1.55f) {
                    val pushLat = if (dLat >= 0f) 0.32f else -0.32f
                    ra.lat = (ra.lat + pushLat).coerceIn(-BARRIER_HALF_WIDTH, BARRIER_HALF_WIDTH)
                    rb.lat = (rb.lat - pushLat).coerceIn(-BARRIER_HALF_WIDTH, BARRIER_HALF_WIDTH)
                    if (a == localSlot || b == localSlot) {
                        shake(0.18f)
                        SoundEngine.tap()
                    }
                }
            }
        }

        // Step Homing Rockets
        for (i in 0 until MAX_ROCKETS) {
            if (!rktActive[i]) continue
            rktLife[i] -= dt
            if (rktLife[i] <= 0f) { rktActive[i] = false; continue }

            val tgt = rktTarget[i]
            if (tgt in 0 until MAX_RACERS) {
                val tr = racers[tgt]
                rktLat[i] += (tr.lat - rktLat[i]) * (dt * 6.5f).coerceAtMost(1f)
            }
            rktS[i] += (62f * dt) / TRACK_LENGTH

            sampleTrackAt(rktS[i], tmpPt)
            val rx = tmpPt[0] + tmpPt[6] * rktLat[i]
            val rz = tmpPt[2] + tmpPt[7] * rktLat[i]
            if ((elapsedTime * 20f).toInt() % 2 == 0) {
                particles.burst(rx, tmpPt[1] + 0.65f, rz, 0xFFFF595E.toInt(), 1, 2.5f, 0.16f)
            }

            // Hit check against any racer except owner (unless wrapped)
            for (k in 0 until MAX_RACERS) {
                if (k == rktOwner[i] && rktLife[i] > 5.0f) continue
                val kr = racers[k]
                if (abs(wrapDeltaS(rktS[i] - kr.s)) < 0.0055f && abs(rktLat[i] - kr.lat) < 1.5f) {
                    rktActive[i] = false
                    if (kr.shieldTimer > 0f) {
                        kr.shieldTimer = 0f
                        particles.burst(kr.wx, kr.wy + 0.8f, kr.wz, 0xFF00F5D4.toInt(), 18, 8f, 0.25f)
                        if (k == localSlot || rktOwner[i] == localSlot) {
                            SoundEngine.clink()
                            queuePopup(POPUP_BLOCKED)
                        }
                    } else {
                        kr.spinTimer = 1.15f
                        kr.speed *= 0.45f
                        particles.burst(kr.wx, kr.wy + 0.8f, kr.wz, 0xFFFF4D6D.toInt(), 24, 10f, 0.30f)
                        if (rktOwner[i] == localSlot) {
                            racers[rktOwner[i]].hitScore += 100
                            hitStop.trigger(0.055f)
                            shake(0.65f)
                            SoundEngine.explode()
                            SoundEngine.haptic(app, heavy = true)
                            queuePopup(POPUP_DIRECT_HIT)
                        } else if (k == localSlot) {
                            hitStop.trigger(0.055f)
                            shake(0.85f)
                            SoundEngine.explode()
                            SoundEngine.haptic(app, heavy = true)
                            queuePopup(POPUP_ROCKET_HIT)
                        }
                    }
                    break
                }
            }
        }

        computeStandings()
        updateAllKartWorldTransforms()
    }

    private fun activateItem(r: Racer) {
        val item = r.heldItem
        r.heldItem = ITEM_NONE
        val isLocal = r.index == localSlot
        val trbLv = if (!r.isBot) activeTurboLv else 0
        val turboMult = 1f + trbLv * 0.08f

        when (item) {
            ITEM_ROCKET -> {
                val slot = rktActive.indexOfFirst { !it }
                if (slot >= 0) {
                    rktActive[slot] = true
                    rktOwner[slot] = r.index
                    rktS[slot] = r.s + 0.004f
                    rktLat[slot] = r.lat
                    rktLife[slot] = 5.5f
                    // Target nearest racer ahead of shooter
                    var bestTarget = -1
                    var bestDist = Float.MAX_VALUE
                    for (k in 0 until MAX_RACERS) {
                        if (k == r.index) continue
                        val ds = wrapDeltaS(racers[k].s - r.s)
                        val ahead = if (ds > 0f) ds else ds + 1f
                        if (ahead < bestDist) {
                            bestDist = ahead
                            bestTarget = k
                        }
                    }
                    rktTarget[slot] = bestTarget
                }
                if (isLocal) {
                    SoundEngine.laser()
                    SoundEngine.haptic(app, heavy = false)
                    queuePopup(POPUP_ROCKET_AWAY)
                }
            }
            ITEM_SHROOM -> {
                r.boostTimer = maxOf(r.boostTimer, 1.65f * turboMult)
                r.boostPower = maxOf(r.boostPower, 19.0f * turboMult)
                particles.burst(r.wx, r.wy + 0.4f, r.wz, 0xFFFF9F1C.toInt(), 16, 8f, 0.25f)
                if (isLocal) {
                    cameraRig.zoomPunch(11f)
                    shake(0.32f)
                    SoundEngine.boost()
                    SoundEngine.haptic(app, heavy = true)
                    queuePopup(POPUP_SHROOM)
                }
            }
            ITEM_SHIELD -> {
                r.shieldTimer = 6.5f
                if (isLocal) {
                    SoundEngine.perfect(2)
                    SoundEngine.haptic(app, heavy = false)
                    queuePopup(POPUP_SHIELD)
                }
            }
            ITEM_OIL -> {
                val slot = oilPtr % MAX_OILS
                oilPtr++
                oilActive[slot] = true
                oilOwner[slot] = r.index
                oilS[slot] = r.s - 0.004f
                oilLat[slot] = r.lat
                oilTimer[slot] = 14.0f
                if (isLocal) {
                    SoundEngine.tap()
                    queuePopup(POPUP_OIL_DROP)
                }
            }
        }
    }

    private fun rollItemForRank(rank: Int): Int {
        val roll = Random.nextFloat()
        return when {
            rank <= 2 -> when {
                roll < 0.36f -> ITEM_SHIELD
                roll < 0.72f -> ITEM_OIL
                roll < 0.90f -> ITEM_SHROOM
                else -> ITEM_ROCKET
            }
            rank <= 4 -> when {
                roll < 0.34f -> ITEM_ROCKET
                roll < 0.66f -> ITEM_SHROOM
                roll < 0.85f -> ITEM_SHIELD
                else -> ITEM_OIL
            }
            else -> when {
                roll < 0.50f -> ITEM_ROCKET
                roll < 0.90f -> ITEM_SHROOM
                else -> ITEM_SHIELD
            }
        }
    }

    private fun wrapDeltaS(ds: Float): Float {
        var d = ds % 1f
        if (d > 0.5f) d -= 1f
        if (d < -0.5f) d += 1f
        return d
    }

    private fun leadHumanProgress(): Float {
        var best = -99f
        for (i in 0 until MAX_RACERS) {
            if (!racers[i].isBot && racers[i].s > best) best = racers[i].s
        }
        return if (best > -90f) best else racers[0].s
    }

    private fun computeStandings() {
        for (i in 0 until MAX_RACERS) rankOrder[i] = i
        for (i in 0 until MAX_RACERS - 1) {
            for (j in i + 1 until MAX_RACERS) {
                val a = racers[rankOrder[i]]
                val b = racers[rankOrder[j]]
                val swap = when {
                    a.finishedRank > 0 && b.finishedRank > 0 -> b.finishedRank < a.finishedRank
                    a.finishedRank > 0 -> false
                    b.finishedRank > 0 -> true
                    else -> b.s > a.s
                }
                if (swap) {
                    val tmp = rankOrder[i]
                    rankOrder[i] = rankOrder[j]
                    rankOrder[j] = tmp
                }
            }
        }
        for (pos in 0 until MAX_RACERS) {
            racers[rankOrder[pos]].rank = pos + 1
        }
    }

    private fun onLocalRaceFinished(local: Racer) {
        statsRecordedForRace = true
        val rank = local.finishedRank.coerceIn(1, MAX_RACERS)
        val won = rank == 1
        val score = ((7 - rank) * 240 + local.driftScore + local.hitScore).coerceAtLeast(100)
        val durSec = raceTime.toLong().coerceAtLeast(1L)
        val bonusCoins = (7 - rank) * 8

        GameStats.recordResult(
            gameId = "kart3d",
            score = score,
            won = won,
            durationSec = durSec,
            difficulty = Progression.difficulty,
            category = "3D"
        )
        Progression.awardGame(score, bonusCoins = bonusCoins)
        cachedRewardStr = Progression.lastToast
        if (won) {
            SoundEngine.win()
            SoundEngine.cheer()
        } else if (rank <= 3) {
            SoundEngine.perfect(4)
        } else {
            SoundEngine.lose()
        }
        SoundEngine.haptic(app, heavy = true)
        uiRefreshNeeded = true

        // Populate results snapshot & move to results card
        for (pos in 0 until MAX_RACERS) {
            val idx = rankOrder[pos]
            val r = racers[idx]
            resRanks[pos] = pos + 1
            resColors[pos] = r.color
            resNames[pos] = r.name
            resIsLocal[pos] = (idx == localSlot)
            resTimeStrs[pos] = if (r.finishedRank > 0) formatTime(r.finishTime) else "RACING"
        }
        hudResultsReady = true
        gameState = STATE_RESULTS
    }

    private fun stepGuestVisuals(dt: Float) {
        // Guests smoothly advance between 20Hz host snapshots
        if (gameState == STATE_RACING && countdownTimer > 0f) {
            countdownTimer = (countdownTimer - dt).coerceAtLeast(0f)
        }
        if (gameState == STATE_MENU || gameState == STATE_RESULTS) {
            for (i in 0 until MAX_RACERS) {
                racers[i].s = (racers[i].s + (19f / TRACK_LENGTH) * dt) % 1f
            }
        } else if (gameState == STATE_RACING && countdownTimer <= 0f) {
            for (i in 0 until MAX_RACERS) {
                val r = racers[i]
                r.s += (r.speed * dt) / TRACK_LENGTH
            }
        }
        computeStandings()
        updateAllKartWorldTransforms()
    }

    private fun updateAllKartWorldTransforms() {
        for (i in 0 until MAX_RACERS) {
            val r = racers[i]
            sampleTrackAt(r.s, tmpPt)
            r.wx = tmpPt[0] + tmpPt[6] * r.lat
            r.wy = tmpPt[1] + r.hopY
            r.wz = tmpPt[2] + tmpPt[7] * r.lat

            val baseYawDeg = atan2(-tmpPt[3], -tmpPt[5]) * (180f / PI.toFloat())
            val relDeg = r.relAngle * (180f / PI.toFloat())
            val driftSlipDeg = if (r.driftDir != 0) r.driftDir * 22f else 0f
            val spinDeg = if (r.spinTimer > 0f) (1.15f - r.spinTimer) * 580f else 0f
            r.yawDeg = baseYawDeg - relDeg - driftSlipDeg + spinDeg
            r.pitchDeg = asin(tmpPt[4].coerceIn(-0.88f, 0.88f)) * (180f / PI.toFloat())
            r.rollDeg = (-relDeg * 0.28f).coerceIn(-16f, 16f)

            // Minimap norm coordinates
            var u = r.s % 1f
            if (u < 0f) u += 1f
            val mIdx = (u * MINIMAP_PTS).toInt().coerceIn(0, MINIMAP_PTS - 1)
            racerMapX[i] = mapNormX[mIdx]
            racerMapZ[i] = mapNormZ[mIdx]
        }
    }

    private fun updateCameraAndHud(dt: Float) {
        val local = racers[localSlot.coerceIn(0, MAX_RACERS - 1)]

        if (gameState == STATE_RACING) {
            sampleTrackAt(local.s, tmpCamPt)
            sampleTrackAt(local.s + 0.026f, tmpLookPt)
            val camDist = 7.4f
            val camH = 3.55f
            val latCam = local.lat * 0.72f
            val desiredX = tmpCamPt[0] + tmpCamPt[6] * latCam - tmpCamPt[3] * camDist
            val desiredY = tmpCamPt[1] + camH - tmpCamPt[4] * 1.4f
            val desiredZ = tmpCamPt[2] + tmpCamPt[7] * latCam - tmpCamPt[5] * camDist
            if (!camInit) {
                camPosX = desiredX; camPosY = desiredY; camPosZ = desiredZ
                camInit = true
            } else {
                val lerp = (dt * 9.5f).coerceIn(0.05f, 1f)
                camPosX += (desiredX - camPosX) * lerp
                camPosY += (desiredY - camPosY) * lerp
                camPosZ += (desiredZ - camPosZ) * lerp
            }
            val lookX = tmpLookPt[0] + tmpLookPt[6] * (local.lat * 0.45f)
            val lookY = tmpLookPt[1] + 1.05f
            val lookZ = tmpLookPt[2] + tmpLookPt[7] * (local.lat * 0.45f)
            val upTilt = sin(cameraRig.rotDeg * (PI.toFloat() / 180f))
            mat.setCamera(
                camPosX + shakeOffsetX(), camPosY + shakeOffsetY(), camPosZ,
                lookX, lookY, lookZ,
                upTilt, 1f, 0f
            )
            shader?.setCameraPos(camPosX, camPosY, camPosZ)
            targetFov = 62f + ((local.speed - 24f) * 0.42f).coerceIn(0f, 14f) +
                (if (local.boostTimer > 0f) 6f else 0f)
        } else {
            // Showcase chase camera behind lead kart on menu/results
            val focus = racers[0]
            sampleTrackAt(focus.s, tmpCamPt)
            sampleTrackAt(focus.s + 0.03f, tmpLookPt)
            val orbit = sin(elapsedTime * 0.4f) * 2.2f
            val ex = tmpCamPt[0] - tmpCamPt[3] * 8.5f + tmpCamPt[6] * orbit
            val ey = tmpCamPt[1] + 4.4f
            val ez = tmpCamPt[2] - tmpCamPt[5] * 8.5f + tmpCamPt[7] * orbit
            mat.setCamera(ex, ey, ez, tmpLookPt[0], tmpLookPt[1] + 0.8f, tmpLookPt[2])
            shader?.setCameraPos(ex, ey, ez)
            targetFov = 60f
        }
        shader?.setLight(-0.35f, 0.92f, 0.45f)

        // Update HUD snapshots
        hudRank = local.rank.coerceIn(1, MAX_RACERS)
        hudLap = (local.s.toInt() + 1).coerceIn(1, TOTAL_LAPS)
        hudItem = local.heldItem
        hudDriftTier = if (local.driftDir != 0) driftTierForDuration(local.driftDuration) else DRIFT_TIER_NONE
        hudDriftFrac = if (local.driftDir != 0) (local.driftDuration / DRIFT_T3_SEC).coerceIn(0f, 1f) else 0f
        hudShield = local.shieldTimer > 0f
        hudKmh = (local.speed * 4.2f).toInt().coerceAtLeast(0)
    }

    // ---- MainThread Update, Popup Drain & LAN MP Sync ----

    override fun update(dt: Float) {
        floatingText.update(dt)
        if (netNoticeTimer > 0f) netNoticeTimer = (netNoticeTimer - dt).coerceAtLeast(0f)

        // Drain GL-thread popup queue onto MainThread FloatingTextPool
        while (true) {
            val kind = synchronized(popupLock) {
                if (popupHead == popupTail) -1
                else {
                    val k = popupKinds[popupTail % popupKinds.size]
                    popupTail++
                    k
                }
            }
            if (kind < 0) break
            spawnPopupForKind(kind)
        }

        // Update cached strings ONLY when values change (zero alloc in draw())
        val kmh = hudKmh
        if (kmh != cachedKmh) {
            cachedKmh = kmh
            cachedKmhStr = "$kmh km/h"
        }
        val tenth = (raceTime * 10f).toInt().coerceAtLeast(0)
        if (tenth != cachedTimeTenth) {
            cachedTimeTenth = tenth
            cachedTimeStr = formatTime(tenth / 10f)
        }
        val forceRefresh = uiRefreshNeeded
        if (forceRefresh) uiRefreshNeeded = false
        refreshGarageLabels(force = forceRefresh)

        if (session.isOnline) {
            netSyncTimer += dt
            if (netSyncTimer >= 0.05f) {
                netSyncTimer = 0f
                if (session.isHost) {
                    broadcastHostState()
                } else if (gameState == STATE_RACING) {
                    sendGuestIntent()
                }
            }
        }
    }

    private fun spawnPopupForKind(kind: Int) {
        val cx = width * 0.5f
        val cy = height * 0.34f
        when (kind) {
            POPUP_GO -> floatingText.spawn(cx, cy, "GO!!", 0xFF00F5D4.toInt(), 1.45f, 0.9f)
            POPUP_MINI_TURBO -> floatingText.spawn(cx, cy, "MINI-TURBO!", 0xFF00E5FF.toInt(), 1.15f, 0.8f)
            POPUP_SUPER_TURBO -> floatingText.spawn(cx, cy, "SUPER TURBO!", 0xFFFF9F1C.toInt(), 1.25f, 0.9f)
            POPUP_ULTRA_TURBO -> floatingText.spawn(cx, cy, "ULTRA TURBO!!", 0xFFC77DFF.toInt(), 1.40f, 1.0f)
            POPUP_SHROOM -> floatingText.spawn(cx, cy, "TURBO SHROOM!", 0xFFFF9F1C.toInt(), 1.25f, 0.85f)
            POPUP_SHIELD -> floatingText.spawn(cx, cy, "SHIELD UP!", 0xFF00F5D4.toInt(), 1.15f, 0.8f)
            POPUP_ROCKET_AWAY -> floatingText.spawn(cx, cy, "ROCKET AWAY!", 0xFFFF4D6D.toInt(), 1.1f, 0.75f)
            POPUP_DIRECT_HIT -> floatingText.spawn(cx, cy - Ui.dp(24f), "DIRECT HIT! +100", 0xFFFFD166.toInt(), 1.25f, 0.95f)
            POPUP_ROCKET_HIT -> floatingText.spawn(cx, cy, "ROCKET HIT!", 0xFFFF4D6D.toInt(), 1.25f, 0.9f)
            POPUP_OIL_DROP -> floatingText.spawn(cx, cy, "OIL DROPPED!", 0xFF9B5DE5.toInt(), 1.05f, 0.75f)
            POPUP_OIL_SPIN -> floatingText.spawn(cx, cy, "OIL SPIN!", 0xFF9B5DE5.toInt(), 1.2f, 0.85f)
            POPUP_BLOCKED -> floatingText.spawn(cx, cy, "SHIELD BLOCKED!", 0xFF00F5D4.toInt(), 1.15f, 0.85f)
            POPUP_BOOST_PAD -> floatingText.spawn(cx, cy, "BOOST PAD!", 0xFF00E5FF.toInt(), 1.1f, 0.75f)
            POPUP_LAP2 -> floatingText.spawn(cx, cy - Ui.dp(30f), "LAP 2 / 3!", 0xFFFFD166.toInt(), 1.35f, 1.1f)
            POPUP_FINAL_LAP -> floatingText.spawn(cx, cy - Ui.dp(30f), "FINAL LAP!", 0xFFFF5C8A.toInt(), 1.45f, 1.2f)
        }
    }

    private fun queuePopup(kind: Int) {
        synchronized(popupLock) {
            popupKinds[popupHead % popupKinds.size] = kind
            popupHead++
        }
    }

    // ---- LAN Multiplayer Protocol (Host-authoritative s|... and Guest i|...) ----

    private fun broadcastHostState() {
        synchronized(simLock) {
            netSb.setLength(0)
            netSb.append("s|").append(gameState)
                .append('|').append((countdownTimer * 10f).toInt())
                .append('|').append((raceTime * 10f).toInt())
                .append('|')
            for (i in 0 until MAX_RACERS) {
                val r = racers[i]
                if (i > 0) netSb.append(';')
                netSb.append(i).append(',')
                    .append(r.playerId).append(',')
                    .append(if (r.isBot) 1 else 0).append(',')
                    .append((r.s * 10000f).toInt()).append(',')
                    .append((r.lat * 100f).toInt()).append(',')
                    .append((r.relAngle * 100f).toInt()).append(',')
                    .append((r.speed * 10f).toInt()).append(',')
                    .append(if (r.driftDir != 0) r.driftDir * (driftTierForDuration(r.driftDuration) + 1) else 0).append(',')
                    .append(r.heldItem).append(',')
                    .append((r.shieldTimer * 10f).toInt()).append(',')
                    .append((r.spinTimer * 10f).toInt()).append(',')
                    .append((r.boostTimer * 10f).toInt()).append(',')
                    .append(r.finishedRank).append(',')
                    .append(r.name.replace('|', ' ').replace(';', ' ').replace(',', ' '))
            }
            netSb.append('|')
            var boxMask = 0
            for (b in 0 until ITEM_BOX_COUNT) {
                if (boxRespawn[b] <= 0f) boxMask = boxMask or (1 shl b)
            }
            netSb.append(boxMask)
            session.broadcast(netSb.toString())
        }
    }

    private fun sendGuestIntent() {
        val steerInt = (steerInput * 100f).toInt().coerceIn(-100, 100)
        val driftInt = if (driftHeld) 1 else 0
        session.sendToHost("i|$steerInt|$driftInt|$localFireSeq")
    }

    override fun onNetMessage(from: Int, msg: String) {
        if (session.isHost) {
            if (msg.startsWith("i|")) {
                val parts = msg.split('|')
                if (parts.size >= 4) {
                    val steer = ((parts[1].toIntOrNull() ?: 0) / 100f).coerceIn(-1f, 1f)
                    val drift = parts[2] == "1"
                    val fSeq = parts[3].toIntOrNull() ?: 0
                    synchronized(simLock) {
                        for (i in 0 until MAX_RACERS) {
                            val r = racers[i]
                            if (!r.isBot && r.playerId == from) {
                                r.netSteer = steer
                                r.netDrift = drift
                                if (fSeq > r.lastFireSeq) {
                                    r.lastFireSeq = fSeq
                                    r.netFireQueued = true
                                }
                                break
                            }
                        }
                    }
                }
            }
        } else if (msg.startsWith("s|")) {
            parseHostState(msg)
        }
    }

    private fun parseHostState(msg: String) {
        val parts = msg.split('|')
        if (parts.size < 5) return
        val newState = parts[1].toIntOrNull() ?: return
        val newCd = (parts[2].toIntOrNull() ?: 0) / 10f
        val newTime = (parts[3].toIntOrNull() ?: 0) / 10f
        val entries = parts[4].split(';')
        val boxMask = parts.getOrNull(5)?.toIntOrNull() ?: ((1 shl ITEM_BOX_COUNT) - 1)

        synchronized(simLock) {
            val prevState = gameState
            val prevLocal = racers[localSlot]
            val prevItem = prevLocal.heldItem
            val prevBoost = prevLocal.boostTimer
            val prevLap = prevLocal.lastLap
            val prevFin = prevLocal.finishedRank

            val hostRestarted = newState == STATE_RACING && newCd > 2.5f && prevState != STATE_RACING
            if (newState == STATE_MENU || hostRestarted) {
                statsRecordedForRace = false
                hudResultsReady = false
                gameState = newState
            } else if (!(statsRecordedForRace && prevState == STATE_RESULTS && newState == STATE_RACING)) {
                gameState = newState
            }
            countdownTimer = newCd
            raceTime = newTime
            hudCountdownIdx = when {
                gameState != STATE_RACING || newCd <= 0.05f -> 0
                newCd > 2.15f -> 1
                newCd > 1.15f -> 2
                newCd > 0.15f -> 3
                else -> 4
            }

            if ((prevState != STATE_RACING && gameState == STATE_RACING) || hostRestarted) {
                statsRecordedForRace = false
                hudResultsReady = false
                camInit = false
                activeEngineLv = Progression.getUpgradeLevel(UPG_ENGINE)
                activeDriftLv = Progression.getUpgradeLevel(UPG_DRIFT)
                activeTurboLv = Progression.getUpgradeLevel(UPG_TURBO)
                if (hasPlayedOnce) {
                    GameStats.recordPlayStart("kart3d", "3D")
                } else {
                    hasPlayedOnce = true
                }
                SoundEngine.setIntensity(0.75f)
            }

            for (entry in entries) {
                val f = entry.split(',')
                if (f.size < 14) continue
                val idx = f[0].toIntOrNull() ?: continue
                if (idx !in 0 until MAX_RACERS) continue
                val r = racers[idx]
                r.playerId = f[1].toIntOrNull() ?: -1
                r.isBot = f[2] == "1"
                r.s = (f[3].toIntOrNull() ?: 0) / 10000f
                r.lat = (f[4].toIntOrNull() ?: 0) / 100f
                r.relAngle = (f[5].toIntOrNull() ?: 0) / 100f
                r.speed = (f[6].toIntOrNull() ?: 0) / 10f
                val dCode = f[7].toIntOrNull() ?: 0
                r.driftDir = when {
                    dCode > 0 -> 1
                    dCode < 0 -> -1
                    else -> 0
                }
                val dTier = if (dCode == 0) 0 else (abs(dCode) - 1).coerceIn(0, 3)
                r.driftDuration = when (dTier) {
                    1 -> 0.6f
                    2 -> 1.3f
                    3 -> 2.2f
                    else -> if (r.driftDir != 0) 0.2f else 0f
                }
                r.heldItem = f[8].toIntOrNull() ?: ITEM_NONE
                r.shieldTimer = (f[9].toIntOrNull() ?: 0) / 10f
                r.spinTimer = (f[10].toIntOrNull() ?: 0) / 10f
                r.boostTimer = (f[11].toIntOrNull() ?: 0) / 10f
                r.finishedRank = f[12].toIntOrNull() ?: 0
                r.name = f[13]
                if (r.playerId == session.localId && !r.isBot) localSlot = idx
            }

            for (b in 0 until ITEM_BOX_COUNT) {
                boxRespawn[b] = if ((boxMask and (1 shl b)) != 0) 0f else 1f
            }
            computeStandings()
            updateAllKartWorldTransforms()

            // Guest local juice cues
            val loc = racers[localSlot]
            if (newState == STATE_RACING) {
                if (prevItem == ITEM_NONE && loc.heldItem != ITEM_NONE) {
                    SoundEngine.coin(3)
                }
                if (prevBoost <= 0.1f && loc.boostTimer > 0.3f) {
                    cameraRig.zoomPunch(8f)
                    SoundEngine.boost()
                }
                val newLap = (loc.s.toInt() + 1).coerceIn(1, TOTAL_LAPS)
                if (newLap > prevLap) {
                    loc.lastLap = newLap
                    SoundEngine.perfect(newLap + 1)
                    queuePopup(if (newLap == TOTAL_LAPS) POPUP_FINAL_LAP else POPUP_LAP2)
                }
                if (prevFin == 0 && loc.finishedRank > 0 && !statsRecordedForRace) {
                    onLocalRaceFinished(loc)
                }
            } else if (newState == STATE_RESULTS && !statsRecordedForRace) {
                if (loc.finishedRank == 0) loc.finishedRank = loc.rank
                onLocalRaceFinished(loc)
            } else if (newState == STATE_RESULTS && !hudResultsReady) {
                for (pos in 0 until MAX_RACERS) {
                    val idx = rankOrder[pos]
                    val r = racers[idx]
                    resRanks[pos] = pos + 1
                    resColors[pos] = r.color
                    resNames[pos] = r.name
                    resIsLocal[pos] = (idx == localSlot)
                    resTimeStrs[pos] = if (r.finishedRank > 0) formatTime(r.finishTime) else "RACING"
                }
                hudResultsReady = true
            }
        }
    }

    override fun onPlayerLeft(id: Int) {
        if (!session.isHost) return
        synchronized(simLock) {
            for (i in 0 until MAX_RACERS) {
                val r = racers[i]
                if (!r.isBot && r.playerId == id) {
                    r.isBot = true
                    r.playerId = -1
                    r.name = "${r.name.take(12)} (BOT)"
                    netNotice = "${r.name} took over"
                    netNoticeTimer = 3.0f
                    break
                }
            }
        }
        if (session.isOnline) broadcastHostState()
    }

    override fun onSessionClosed(reason: String) {
        netNotice = reason
        netNoticeTimer = 4.0f
        if (!session.isHost && gameState == STATE_RACING) {
            synchronized(simLock) {
                gameState = STATE_MENU
            }
        }
        app.postInvalidate()
    }

    // ---- Fold-Responsive Layout & Zero-Alloc 2D HUD ----

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val minDim = minOf(w, h).toFloat()
        isCompactH = h < Ui.dp(460f)
        isShortResultsH = h < Ui.dp(420f)

        backBtn.rect.set(Ui.dp(12f), Ui.dp(12f), Ui.dp(54f), Ui.dp(54f))
        backBtn.textSize = Ui.dp(26f)

        // Menu / Garage layout
        val headerW = minOf(w * 0.86f, Ui.dp(520f))
        val topPad = if (isCompactH) Ui.dp(14f) else Ui.dp(24f)
        menuHeaderRect.set((w - headerW) * 0.5f, topPad, (w + headerW) * 0.5f, topPad + Ui.dp(88f))

        diffBtn.rect.set(
            w - Ui.dp(142f), Ui.dp(14f),
            w - Ui.dp(12f), Ui.dp(50f)
        )
        diffBtn.textSize = Ui.dp(12f)

        val gap = Ui.dp(10f)
        val rowW = minOf(w - Ui.dp(28f), Ui.dp(540f))
        val cardW = (rowW - gap * 2f) / 3f
        val cardH = if (isCompactH) Ui.dp(74f) else Ui.dp(96f)
        val cardTop = if (isCompactH) h * 0.38f else h * 0.44f
        val startX = (w - rowW) * 0.5f
        upgEngBtn.rect.set(startX, cardTop, startX + cardW, cardTop + cardH)
        upgDrfBtn.rect.set(startX + cardW + gap, cardTop, startX + cardW * 2f + gap, cardTop + cardH)
        upgTrbBtn.rect.set(startX + (cardW + gap) * 2f, cardTop, startX + rowW, cardTop + cardH)
        val uTs = minOf(Ui.dp(14f), cardW * 0.13f)
        upgEngBtn.textSize = uTs
        upgDrfBtn.textSize = uTs
        upgTrbBtn.textSize = uTs

        val raceW = minOf(w * 0.78f, Ui.dp(360f))
        val raceH = if (isCompactH) Ui.dp(54f) else Ui.dp(66f)
        val raceY = minOf(h - raceH - Ui.dp(18f), cardTop + cardH + Ui.dp(22f))
        raceBtn.rect.set((w - raceW) * 0.5f, raceY, (w + raceW) * 0.5f, raceY + raceH)

        // Racing HUD & Multitouch Controls
        val mapSize = (minDim * 0.19f).coerceIn(Ui.dp(66f), Ui.dp(114f))
        mapRect.set(w - mapSize - Ui.dp(12f), Ui.dp(12f), w - Ui.dp(12f), Ui.dp(12f) + mapSize)

        val pillMinLeft = backBtn.rect.right + Ui.dp(8f)
        val pillMaxRight = mapRect.left - Ui.dp(8f)
        val availPillW = (pillMaxRight - pillMinLeft).coerceAtLeast(Ui.dp(120f))
        val pillW = minOf(w * 0.48f, Ui.dp(250f), availPillW)
        val pillLeft = ((w - pillW) * 0.5f).coerceIn(pillMinLeft, (pillMaxRight - pillW).coerceAtLeast(pillMinLeft))
        hudPillRect.set(pillLeft, Ui.dp(12f), (pillLeft + pillW).coerceAtMost(pillMaxRight), Ui.dp(64f))

        val dBarW = minOf(w * 0.46f, Ui.dp(210f))
        driftBarRect.set((w - dBarW) * 0.5f, h - Ui.dp(24f), (w + dBarW) * 0.5f, h - Ui.dp(12f))

        val btnMargin = Ui.dp(14f)
        val steerBtnW = (minDim * 0.19f).coerceIn(Ui.dp(70f), Ui.dp(106f))
        val steerBtnH = (minDim * 0.17f).coerceIn(Ui.dp(66f), Ui.dp(98f))
        val ctrlBottom = h - Ui.dp(34f)
        steerLeftRect.set(btnMargin, ctrlBottom - steerBtnH, btnMargin + steerBtnW, ctrlBottom)
        steerRightRect.set(btnMargin + steerBtnW + Ui.dp(10f), ctrlBottom - steerBtnH, btnMargin + steerBtnW * 2f + Ui.dp(10f), ctrlBottom)

        val actSize = (minDim * 0.21f).coerceIn(Ui.dp(76f), Ui.dp(112f))
        driftRect.set(w - btnMargin - actSize, ctrlBottom - actSize, w - btnMargin, ctrlBottom)
        val itSize = (actSize * 0.84f).coerceAtLeast(Ui.dp(62f))
        itemRect.set(w - btnMargin - itSize, driftRect.top - Ui.dp(12f) - itSize, w - btnMargin, driftRect.top - Ui.dp(12f))

        // Rebuild pre-allocated minimap path
        miniMapPath.reset()
        val mPad = mapSize * 0.12f
        val mSpan = mapSize - mPad * 2f
        for (i in 0 until MINIMAP_PTS) {
            val px = mapRect.left + mPad + mapNormX[i] * mSpan
            val py = mapRect.top + mPad + mapNormZ[i] * mSpan
            if (i == 0) miniMapPath.moveTo(px, py) else miniMapPath.lineTo(px, py)
        }
        miniMapPath.close()

        // Results Card (responsive for narrow cover & short landscape < 420dp)
        val resW = if (isShortResultsH) minOf(w * 0.92f, Ui.dp(560f)) else minOf(w * 0.88f, Ui.dp(420f))
        val resH = if (isShortResultsH) (h - Ui.dp(20f)).coerceAtLeast(Ui.dp(220f)) else minOf(h * 0.82f, Ui.dp(440f))
        isTwoColResults = isShortResultsH && resW >= Ui.dp(380f)
        cardRect.set((w - resW) * 0.5f, (h - resH) * 0.5f, (w + resW) * 0.5f, (h + resH) * 0.5f)
        val halfBtnW = (resW - Ui.dp(42f)) * 0.5f
        val resBtnH = if (isShortResultsH) Ui.dp(42f) else Ui.dp(54f)
        val resBtnBottomPad = if (isShortResultsH) Ui.dp(10f) else Ui.dp(14f)
        val resBtnTop = cardRect.bottom - resBtnBottomPad - resBtnH
        garageBtn.rect.set(cardRect.left + Ui.dp(14f), resBtnTop, cardRect.left + Ui.dp(14f) + halfBtnW, cardRect.bottom - resBtnBottomPad)
        retryBtn.rect.set(cardRect.right - Ui.dp(14f) - halfBtnW, resBtnTop, cardRect.right - Ui.dp(14f), cardRect.bottom - resBtnBottomPad)
        garageBtn.textSize = Ui.dp(14f)
        retryBtn.textSize = Ui.dp(14f)
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)

        when (gameState) {
            STATE_MENU -> drawMenu(c)
            STATE_RACING -> drawRacingHud(c)
            STATE_RESULTS -> drawResults(c)
        }

        if (netNoticeTimer > 0f && netNotice.isNotEmpty()) {
            pText.textSize = Ui.dp(13f)
            pText.color = 0xFFFFD166.toInt()
            c.drawText(netNotice, width * 0.5f, Ui.dp(82f), pText)
        }

        floatingText.draw(c, Ui.dp(24f))
    }

    private fun drawMenu(c: Canvas) {
        diffBtn.draw(c)

        pText.color = 0xFFFFFFFF.toInt()
        pText.textSize = if (isCompactH) Ui.dp(26f) else Ui.dp(32f)
        c.drawText("APEX KART 3D", width * 0.5f, menuHeaderRect.top + Ui.dp(32f), pText)

        pText.color = 0xFF00E5FF.toInt()
        pText.textSize = Ui.dp(13f)
        c.drawText("3-TIER DRIFT · ITEMS · 6 RACERS", width * 0.5f, menuHeaderRect.top + Ui.dp(56f), pText)

        // Coin balance pill
        pText.color = 0xFFFFD166.toInt()
        pText.textSize = Ui.dp(15f)
        c.drawText(cachedCoinsStr, width * 0.5f + Ui.dp(24f), menuHeaderRect.top + Ui.dp(82f), pText)
        pText.color = 0xFF9AA3C7.toInt()
        pText.textSize = Ui.dp(12f)
        c.drawText("COINS:", width * 0.5f - Ui.dp(22f), menuHeaderRect.top + Ui.dp(81f), pText)

        // Garage Upgrades row
        upgEngBtn.draw(c)
        upgDrfBtn.draw(c)
        upgTrbBtn.draw(c)

        drawUpgradePips(c, upgEngBtn.rect, cachedEngineLv)
        drawUpgradePips(c, upgDrfBtn.rect, cachedDriftLv)
        drawUpgradePips(c, upgTrbBtn.rect, cachedTurboLv)

        raceBtn.draw(c)
    }

    private fun drawUpgradePips(c: Canvas, r: RectF, lv: Int) {
        val pipR = Ui.dp(3.2f)
        val step = Ui.dp(9f)
        val startX = r.centerX() - step * 2f
        val y = r.top + Ui.dp(11f)
        for (i in 0 until MAX_UPGRADE_LV) {
            pFill.color = if (i < lv) 0xFF00F5D4.toInt() else 0x44FFFFFF
            c.drawCircle(startX + i * step, y, pipR, pFill)
        }
    }

    private fun drawRacingHud(c: Canvas) {
        // Top-center position, lap & speed pill
        pFill.color = 0xAA0C1026.toInt()
        c.drawRoundRect(hudPillRect, Ui.dp(16f), Ui.dp(16f), pFill)

        val rankIdx = (hudRank - 1).coerceIn(0, MAX_RACERS - 1)
        val lapIdx = (hudLap - 1).coerceIn(0, TOTAL_LAPS - 1)
        val narrowPill = hudPillRect.width() < Ui.dp(185f)
        pText.textSize = if (narrowPill) Ui.dp(16f) else Ui.dp(20f)
        pText.color = if (rankIdx == 0) 0xFFFFD166.toInt() else 0xFFFFFFFF.toInt()
        c.drawText(RANK_LABELS[rankIdx], hudPillRect.left + hudPillRect.width() * 0.27f, hudPillRect.top + Ui.dp(27f), pText)

        pText.textSize = if (narrowPill) Ui.dp(13f) else Ui.dp(15f)
        pText.color = 0xFF00E5FF.toInt()
        c.drawText(LAP_LABELS[lapIdx], hudPillRect.left + hudPillRect.width() * 0.73f, hudPillRect.top + Ui.dp(26f), pText)

        pText.textSize = if (narrowPill) Ui.dp(10.5f) else Ui.dp(12f)
        pText.color = 0xFF9AA3C7.toInt()
        c.drawText(cachedKmhStr, hudPillRect.left + hudPillRect.width() * 0.28f, hudPillRect.top + Ui.dp(45f), pText)
        c.drawText(cachedTimeStr, hudPillRect.left + hudPillRect.width() * 0.73f, hudPillRect.top + Ui.dp(45f), pText)

        // Top-right Mini-map
        pFill.color = 0x880C1026.toInt()
        c.drawRoundRect(mapRect, Ui.dp(14f), Ui.dp(14f), pFill)
        pMapPath.color = 0xAA6A7AA8.toInt()
        pMapPath.strokeWidth = Ui.dp(3.5f)
        c.drawPath(miniMapPath, pMapPath)

        val mPad = mapRect.width() * 0.12f
        val mSpan = mapRect.width() - mPad * 2f
        for (i in 0 until MAX_RACERS) {
            val dx = mapRect.left + mPad + racerMapX[i] * mSpan
            val dy = mapRect.top + mPad + racerMapZ[i] * mSpan
            val isLoc = (i == localSlot)
            pFill.color = racerColorsSnapshot[i]
            c.drawCircle(dx, dy, if (isLoc) Ui.dp(4.6f) else Ui.dp(3.0f), pFill)
            if (isLoc) {
                pStroke.color = 0xFFFFFFFF.toInt()
                pStroke.strokeWidth = Ui.dp(1.5f)
                c.drawCircle(dx, dy, Ui.dp(5.2f), pStroke)
            }
        }

        // Countdown banner
        if (hudCountdownIdx in 1..4) {
            pText.textSize = Ui.dp(64f)
            pText.color = if (hudCountdownIdx == 4) 0xFF00F5D4.toInt() else 0xFFFFD166.toInt()
            val label = when (hudCountdownIdx) {
                1 -> "3"
                2 -> "2"
                3 -> "1"
                else -> "GO!"
            }
            c.drawText(label, width * 0.5f, height * 0.34f, pText)
        }

        // Drift charge gauge bar
        if (hudDriftTier > DRIFT_TIER_NONE || hudDriftFrac > 0.01f) {
            pFill.color = 0xAA0C1026.toInt()
            c.drawRoundRect(driftBarRect, Ui.dp(6f), Ui.dp(6f), pFill)
            driftFillRect.set(
                driftBarRect.left,
                driftBarRect.top,
                driftBarRect.left + driftBarRect.width() * hudDriftFrac.coerceIn(0f, 1f),
                driftBarRect.bottom
            )
            pFill.color = DRIFT_COLORS[hudDriftTier.coerceIn(0, 3)]
            c.drawRoundRect(driftFillRect, Ui.dp(6f), Ui.dp(6f), pFill)
        }

        // Left / Right steer buttons
        drawTouchPad(c, steerLeftRect, "◀", leftSteerPtr != -1, 0xFF4F8CFF.toInt())
        drawTouchPad(c, steerRightRect, "▶", rightSteerPtr != -1, 0xFF4F8CFF.toInt())

        // Drift button
        val driftCol = if (driftPtr != -1) DRIFT_COLORS[hudDriftTier.coerceIn(0, 3)] else 0xFFFF9F1C.toInt()
        drawTouchPad(c, driftRect, "DRIFT", driftPtr != -1, driftCol)

        // 1-Tap Item button
        val it = hudItem.coerceIn(0, 4)
        val hasItem = it != ITEM_NONE
        pFill.color = if (hasItem) ITEM_COLORS[it] else 0x661C2246.toInt()
        c.drawRoundRect(itemRect, Ui.dp(16f), Ui.dp(16f), pFill)
        pStroke.color = if (hasItem) 0xFFFFFFFF.toInt() else 0x449AA3C7
        pStroke.strokeWidth = Ui.dp(2f)
        c.drawRoundRect(itemRect, Ui.dp(16f), Ui.dp(16f), pStroke)
        pText.color = if (hasItem) 0xFFFFFFFF.toInt() else 0x889AA3C7.toInt()
        pText.textSize = Ui.dp(13f)
        c.drawText(ITEM_LABELS[it], itemRect.centerX(), itemRect.centerY() + Ui.dp(4f), pText)

        if (hudShield) {
            pText.color = 0xFF00F5D4.toInt()
            pText.textSize = Ui.dp(12f)
            c.drawText("SHIELD ACTIVE", width * 0.5f, hudPillRect.bottom + Ui.dp(18f), pText)
        }
    }

    private fun drawTouchPad(c: Canvas, rect: RectF, label: String, active: Boolean, accent: Int) {
        pFill.color = if (active) (accent and 0x00FFFFFF) or 0xAA000000.toInt() else 0x7712162E
        c.drawRoundRect(rect, Ui.dp(18f), Ui.dp(18f), pFill)
        pStroke.color = if (active) 0xFFFFFFFF.toInt() else accent
        pStroke.strokeWidth = Ui.dp(2f)
        c.drawRoundRect(rect, Ui.dp(18f), Ui.dp(18f), pStroke)
        pText.color = 0xFFFFFFFF.toInt()
        pText.textSize = Ui.dp(18f)
        c.drawText(label, rect.centerX(), rect.centerY() + Ui.dp(6f), pText)
    }

    private fun drawResults(c: Canvas) {
        pFill.color = 0xEE10142C.toInt()
        c.drawRoundRect(cardRect, Ui.dp(20f), Ui.dp(20f), pFill)

        var localRank = hudRank
        for (i in 0 until MAX_RACERS) {
            if (resIsLocal[i]) {
                localRank = resRanks[i]
                break
            }
        }
        val rankIdx = (localRank - 1).coerceIn(0, MAX_RACERS - 1)
        val headY = if (isShortResultsH) cardRect.top + Ui.dp(26f) else cardRect.top + Ui.dp(36f)
        pText.textSize = if (isShortResultsH) Ui.dp(20f) else Ui.dp(26f)
        pText.color = if (rankIdx == 0) 0xFFFFD166.toInt() else 0xFF00E5FF.toInt()
        c.drawText(FINISH_HEADLINES[rankIdx], cardRect.centerX(), headY, pText)

        if (cachedRewardStr.isNotEmpty()) {
            pText.textSize = if (isShortResultsH) Ui.dp(11.5f) else Ui.dp(13f)
            pText.color = 0xFF2EB872.toInt()
            c.drawText(cachedRewardStr, cardRect.centerX(), headY + Ui.dp(19f), pText)
        }

        val listTop = if (isShortResultsH) cardRect.top + Ui.dp(52f) else cardRect.top + Ui.dp(74f)
        val listBottom = garageBtn.rect.top - Ui.dp(8f)
        if (isTwoColResults) {
            val colGap = Ui.dp(8f)
            val colW = (cardRect.width() - Ui.dp(28f) - colGap) * 0.5f
            val rowH = ((listBottom - listTop) / 3f).coerceAtLeast(Ui.dp(26f))
            for (i in 0 until MAX_RACERS) {
                val col = i / 3
                val row = i % 3
                val rx = cardRect.left + Ui.dp(14f) + col * (colW + colGap)
                val ry = listTop + row * rowH
                tmpRect.set(rx, ry + Ui.dp(2f), rx + colW, ry + rowH - Ui.dp(2f))
                drawResultRow(c, i, tmpRect, Ui.dp(13f))
            }
        } else {
            val rowH = ((listBottom - listTop) / MAX_RACERS).coerceAtLeast(Ui.dp(22f))
            for (i in 0 until MAX_RACERS) {
                val ry = listTop + i * rowH
                tmpRect.set(cardRect.left + Ui.dp(16f), ry + Ui.dp(2f), cardRect.right - Ui.dp(16f), ry + rowH - Ui.dp(2f))
                drawResultRow(c, i, tmpRect, Ui.dp(14f))
            }
        }

        garageBtn.draw(c)
        retryBtn.draw(c)
    }

    private fun drawResultRow(c: Canvas, i: Int, rect: RectF, textSize: Float) {
        pFill.color = if (resIsLocal[i]) 0x5500B4D8 else 0x331C2246
        c.drawRoundRect(rect, Ui.dp(8f), Ui.dp(8f), pFill)

        pFill.color = resColors[i]
        c.drawCircle(rect.left + Ui.dp(14f), rect.centerY(), Ui.dp(4.5f), pFill)

        pText.textAlign = Paint.Align.LEFT
        pText.textSize = textSize
        pText.color = if (resIsLocal[i]) 0xFFFFFFFF.toInt() else 0xFFCFD6F0.toInt()
        val cy = rect.centerY() + textSize * 0.35f
        c.drawText(RANK_SHORT[i], rect.left + Ui.dp(24f), cy, pText)
        c.drawText(resNames[i], rect.left + Ui.dp(58f), cy, pText)

        pText.textAlign = Paint.Align.RIGHT
        pText.color = 0xFFFFD166.toInt()
        c.drawText(resTimeStrs[i], rect.right - Ui.dp(10f), cy, pText)
        pText.textAlign = Paint.Align.CENTER
    }

    // ---- Multitouch & Menu Input ----

    override fun onTouch(e: MotionEvent): Boolean {
        if (gameState != STATE_RACING) {
            menuButtons.items.clear()
            menuButtons.items.add(backBtn)
            if (gameState == STATE_MENU) {
                menuButtons.items.add(diffBtn)
                menuButtons.items.add(upgEngBtn)
                menuButtons.items.add(upgDrfBtn)
                menuButtons.items.add(upgTrbBtn)
                menuButtons.items.add(raceBtn)
            } else {
                menuButtons.items.add(garageBtn)
                menuButtons.items.add(retryBtn)
            }
            return menuButtons.onTouch(e, app)
        }

        val action = e.actionMasked
        val idx = e.actionIndex
        val ptrId = e.getPointerId(idx)

        // Back button check on primary down
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val px = e.getX(idx)
            val py = e.getY(idx)
            if (backBtn.rect.contains(px, py)) {
                app.back()
                return true
            }
            if (itemRect.contains(px, py)) {
                fireLocalItem()
                return true
            }
        }

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val px = e.getX(idx)
                val py = e.getY(idx)
                assignRacingPointer(ptrId, px, py)
            }
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until e.pointerCount) {
                    val id = e.getPointerId(p)
                    val px = e.getX(p)
                    val py = e.getY(p)
                    if (id == leftSteerPtr || id == rightSteerPtr) {
                        if (steerRightRect.contains(px, py)) {
                            leftSteerPtr = -1; rightSteerPtr = id
                        } else if (steerLeftRect.contains(px, py)) {
                            rightSteerPtr = -1; leftSteerPtr = id
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (ptrId == leftSteerPtr) leftSteerPtr = -1
                if (ptrId == rightSteerPtr) rightSteerPtr = -1
                if (ptrId == driftPtr) driftPtr = -1
            }
            MotionEvent.ACTION_CANCEL -> {
                leftSteerPtr = -1
                rightSteerPtr = -1
                driftPtr = -1
            }
        }

        steerInput = when {
            leftSteerPtr != -1 && rightSteerPtr == -1 -> -1f
            rightSteerPtr != -1 && leftSteerPtr == -1 -> 1f
            else -> 0f
        }
        driftHeld = (driftPtr != -1)
        return true
    }

    private fun assignRacingPointer(ptrId: Int, px: Float, py: Float) {
        when {
            steerLeftRect.contains(px, py) -> leftSteerPtr = ptrId
            steerRightRect.contains(px, py) -> rightSteerPtr = ptrId
            driftRect.contains(px, py) -> driftPtr = ptrId
            px < width * 0.48f -> {
                if (px < steerLeftRect.right + Ui.dp(5f)) leftSteerPtr = ptrId else rightSteerPtr = ptrId
            }
            else -> driftPtr = ptrId
        }
    }

    private fun fireLocalItem() {
        localFireSeq++
        if (!session.isOnline || session.isHost) {
            localFireQueued = true
        } else {
            sendGuestIntent()
        }
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }

    private fun formatTime(sec: Float): String {
        val totalTenths = (sec * 10f).toInt().coerceAtLeast(0)
        val mins = totalTenths / 600
        val secs = (totalTenths % 600) / 10
        val tenths = totalTenths % 10
        val secStr = if (secs < 10) "0$secs" else "$secs"
        return "$mins:$secStr.$tenths"
    }
}

private const val POPUP_GO = 1
private const val POPUP_MINI_TURBO = 2
private const val POPUP_SUPER_TURBO = 3
private const val POPUP_ULTRA_TURBO = 4
private const val POPUP_SHROOM = 5
private const val POPUP_SHIELD = 6
private const val POPUP_ROCKET_AWAY = 7
private const val POPUP_DIRECT_HIT = 8
private const val POPUP_ROCKET_HIT = 9
private const val POPUP_OIL_DROP = 10
private const val POPUP_OIL_SPIN = 11
private const val POPUP_BLOCKED = 12
private const val POPUP_BOOST_PAD = 13
private const val POPUP_LAP2 = 14
private const val POPUP_FINAL_LAP = 15
