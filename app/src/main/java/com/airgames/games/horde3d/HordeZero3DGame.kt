// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.horde3d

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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Horde Zero 3D — True OpenGL ES 2.0 top-down 3D survivor auto-shooter with
 * 1-thumb virtual joystick, 5 auto-firing evolvable weapons, mid-run 3-card
 * roguelite drafts, magnetic XP gems, milestone mega-bosses & Coin Garage.
 */
class HordeZero3DGame(app: AppView, session: Session) : Game3D(app, session) {

    data class DraftOption(
        val index: Int,
        val key: String,
        val title: String,
        val subtitle: String,
        val currentLevel: Int,
        val nextLevel: Int,
        val isEvolution: Boolean,
        val color: Int
    )

    companion object {
        val INFO = GameInfo(
            id = "horde3d",
            name = "Horde Zero 3D",
            tagline = "3D survivor auto-shooter & drafts",
            color = 0xFF8338EC.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { a, s -> HordeZero3DGame(a, s) }

        const val MAX_WEAPON_LEVEL = 5
        const val EVOLVED_LEVEL = 6
        const val UPGRADE_COUNT = 8
        const val WEAPON_COUNT = 5

        const val UP_BLADES = 0
        const val UP_LIGHTNING = 1
        const val UP_NOVA = 2
        const val UP_MISSILES = 3
        const val UP_RAILGUN = 4
        const val UP_OVERDRIVE = 5
        const val UP_ARMOR = 6
        const val UP_MAGNET = 7

        const val GARAGE_MIGHT = "horde_might"
        const val GARAGE_MAGNET = "horde_magnet"
        const val GARAGE_ARMOR = "horde_armor"
        const val GARAGE_MAX_LVL = 5

        private const val STATE_MENU = 0
        private const val STATE_PLAYING = 1
        private const val STATE_DRAFT = 2
        private const val STATE_PAUSED = 3
        private const val STATE_OVER = 4

        private const val ARENA_HALF = 28f
        private const val MAX_ENEMIES = 72
        private const val MAX_PROJ = 64
        private const val MAX_GEMS = 120
        private const val MAX_ARCS = 16
        private const val MAX_NOVAS = 6
        private const val MAX_BEAMS = 8

        // Accelerated survivor clock: 1 real sec = 3 survivor sec -> 2m at 40s, 5m at 100s, 10m at 200s
        private const val CLOCK_SCALE = 3.0f
        private const val MILESTONE_2M_SEC = 120f
        private const val MILESTONE_5M_SEC = 300f
        private const val MILESTONE_10M_SEC = 600f

        private val UPGRADE_KEYS = arrayOf(
            "blades", "lightning", "nova", "missiles", "railgun",
            "overdrive", "armor", "magnet"
        )
        private val UPGRADE_TITLES = arrayOf(
            "Plasma Blades", "Chain Lightning", "Frost Nova", "Homing Missiles", "Piercing Railgun",
            "Overdrive Core", "Nano-Armor", "Flux Magnet"
        )
        private val UPGRADE_SHORT = arrayOf(
            "BLD", "ARC", "ICE", "MSL", "RAIL"
        )
        private val EVOLVED_TITLES = arrayOf(
            "Phantom Sawstorm", "Storm Conduit", "Absolute Zero", "Swarm Salvo", "Hyperion Lance",
            "Overdrive Core", "Nano-Armor", "Flux Magnet"
        )
        private val UPGRADE_DESCS = arrayOf(
            "Orbiting neon blades slice hordes",
            "High-voltage arcs jump across foes",
            "Cryo shockwave slows & shatters",
            "Seeking warheads blast clusters",
            "Hyper-velocity piercing laser bolt",
            "+14% weapon damage & fire rate",
            "+1 Max HP, heal +2 & armor",
            "+25% gem magnet & +8% speed"
        )
        private val EVOLVED_DESCS = arrayOf(
            "EVOLVED: 8 twin-ring sawblades + crit",
            "EVOLVED: 10-chain hyper arcs + stun",
            "EVOLVED: Massive cryo freeze shatter",
            "EVOLVED: 6-salvo heavy splash rockets",
            "EVOLVED: Triple infinite-pierce lance",
            "MAXED", "MAXED", "MAXED"
        )
        private val UPGRADE_COLORS = intArrayOf(
            0xFF00F5D4.toInt(),
            0xFF4CC9F0.toInt(),
            0xFF90E0EF.toInt(),
            0xFFFFBE0B.toInt(),
            0xFFFF006E.toInt(),
            0xFFF77F00.toInt(),
            0xFF2EB872.toInt(),
            0xFF9B5DE5.toInt()
        )
        private val EVOLVED_COLORS = intArrayOf(
            0xFFFF006E.toInt(),
            0xFFB5179E.toInt(),
            0xFF00BBF9.toInt(),
            0xFFFF5400.toInt(),
            0xFFFFD166.toInt(),
            0xFFF77F00.toInt(),
            0xFF2EB872.toInt(),
            0xFF9B5DE5.toInt()
        )

        fun isWeapon(index: Int): Boolean = index in 0 until WEAPON_COUNT

        fun maxLevelFor(index: Int): Int = if (isWeapon(index)) EVOLVED_LEVEL else MAX_WEAPON_LEVEL

        fun garageCost(level: Int): Int = 25 + level.coerceIn(0, GARAGE_MAX_LVL) * 20

        /**
         * Pure-Kotlin boss HP scaling across wave milestones and difficulty (0..3).
         * Safe to call and verify on JVM without Android Context.
         */
        fun computeBossHp(wave: Int, difficulty: Int): Int {
            val w = wave.coerceAtLeast(1)
            val diffMult = when (difficulty.coerceIn(0, 3)) {
                0 -> 0.72f
                2 -> 1.45f
                3 -> 2.10f
                else -> 1.0f
            }
            val raw = (180f + w * 110f + w * w * 18f) * diffMult
            return raw.toInt().coerceAtLeast(100)
        }

        /**
         * Pure-Kotlin deterministic 3-card roguelite draft roller.
         * Prioritizes weapon evolutions when a weapon reaches Lv.5 and always returns up to 3 distinct cards.
         */
        fun rollDraftOptions(ownedLevels: IntArray, seed: Long): List<DraftOption> {
            val rng = Random(seed)
            val candidates = ArrayList<Int>(UPGRADE_COUNT)
            val weights = ArrayList<Int>(UPGRADE_COUNT)

            for (i in 0 until UPGRADE_COUNT) {
                val cur = if (i < ownedLevels.size) ownedLevels[i].coerceAtLeast(0) else 0
                val cap = maxLevelFor(i)
                if (cur < cap) {
                    candidates.add(i)
                    val w = when {
                        isWeapon(i) && cur == MAX_WEAPON_LEVEL -> 5 // Highlight ready evolutions
                        isWeapon(i) && cur > 0 -> 3
                        isWeapon(i) -> 2
                        else -> 2
                    }
                    weights.add(w)
                }
            }

            // If nearly everything is maxed, allow remaining passives or fallback tactical boosts
            if (candidates.isEmpty()) {
                return listOf(
                    buildOption(UP_OVERDRIVE, MAX_WEAPON_LEVEL),
                    buildOption(UP_ARMOR, MAX_WEAPON_LEVEL),
                    buildOption(UP_MAGNET, MAX_WEAPON_LEVEL)
                )
            }

            val picked = ArrayList<DraftOption>(3)
            val used = BooleanArray(UPGRADE_COUNT)
            val count = minOf(3, candidates.size)
            for (slot in 0 until count) {
                var totalWeight = 0
                for (w in weights) totalWeight += w
                var roll = if (totalWeight > 0) rng.nextInt(totalWeight) else 0
                var chosenPos = 0
                for (j in weights.indices) {
                    roll -= weights[j]
                    if (roll < 0) {
                        chosenPos = j
                        break
                    }
                }
                val idx = candidates.removeAt(chosenPos)
                weights.removeAt(chosenPos)
                used[idx] = true
                val cur = if (idx < ownedLevels.size) ownedLevels[idx].coerceAtLeast(0) else 0
                picked.add(buildOption(idx, cur))
            }

            // Pad to 3 distinct cards if < 3 non-maxed upgrades remained
            for (offset in 0 until 3) {
                if (picked.size >= 3) break
                val padIdx = UP_OVERDRIVE + offset
                if (!used[padIdx]) {
                    used[padIdx] = true
                    val cur = if (padIdx < ownedLevels.size) ownedLevels[padIdx].coerceAtLeast(0) else 0
                    picked.add(buildOption(padIdx, cur))
                }
            }
            return picked
        }

        /** Map-based overload for ergonomic JVM tests and callers. */
        fun rollDraftOptions(ownedLevels: Map<String, Int>, seed: Long): List<DraftOption> {
            val arr = IntArray(UPGRADE_COUNT) { i -> ownedLevels[UPGRADE_KEYS[i]] ?: 0 }
            return rollDraftOptions(arr, seed)
        }

        /**
         * Pure-Kotlin upgrade application helper.
         * Advances weapon levels `0..5 -> 6 (Evolved)` or passive levels `0..5`.
         * Returns the resulting level.
         */
        fun applyUpgrade(ownedLevels: IntArray, upgradeIndex: Int): Int {
            if (upgradeIndex !in 0 until UPGRADE_COUNT || upgradeIndex >= ownedLevels.size) return 0
            val cap = maxLevelFor(upgradeIndex)
            val next = (ownedLevels[upgradeIndex].coerceAtLeast(0) + 1).coerceAtMost(cap)
            ownedLevels[upgradeIndex] = next
            return next
        }

        /** Map-based overload for pure-Kotlin upgrade testing. */
        fun applyUpgrade(ownedLevels: MutableMap<String, Int>, upgradeKey: String): Int {
            val idx = UPGRADE_KEYS.indexOf(upgradeKey)
            if (idx < 0) return 0
            val cap = maxLevelFor(idx)
            val cur = (ownedLevels[upgradeKey] ?: 0).coerceAtLeast(0)
            val next = (cur + 1).coerceAtMost(cap)
            ownedLevels[upgradeKey] = next
            return next
        }

        private fun buildOption(idx: Int, cur: Int): DraftOption {
            val cap = maxLevelFor(idx)
            val next = (cur + 1).coerceAtMost(cap)
            val evo = isWeapon(idx) && cur == MAX_WEAPON_LEVEL && next == EVOLVED_LEVEL
            val title = if (evo) EVOLVED_TITLES[idx] else UPGRADE_TITLES[idx]
            val sub = when {
                evo -> EVOLVED_DESCS[idx]
                cur == 0 && isWeapon(idx) -> "NEW · ${UPGRADE_DESCS[idx]}"
                else -> "Lv $cur → Lv $next · ${UPGRADE_DESCS[idx]}"
            }
            val col = if (evo) EVOLVED_COLORS[idx] else UPGRADE_COLORS[idx]
            return DraftOption(
                index = idx,
                key = UPGRADE_KEYS[idx],
                title = title,
                subtitle = sub,
                currentLevel = cur,
                nextLevel = next,
                isEvolution = evo,
                color = col
            )
        }
    }

    override val skyR = 0.04f
    override val skyG = 0.03f
    override val skyB = 0.11f
    override val fogDensity = 0.011f
    override val musicMood = SoundEngine.Mood.ACTION

    // 3D Meshes
    private var boxMesh: Mesh3D? = null
    private var sphereMesh: Mesh3D? = null
    private var heroMesh: Mesh3D? = null
    private var bossMesh: Mesh3D? = null
    private var bladeMesh: Mesh3D? = null
    private var gemMesh: Mesh3D? = null
    private var ringMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("horde3d_best", 0)
    @Volatile private var gameState = STATE_MENU

    // Run State
    private var runSeed = 1L
    private var realRunSec = 0f
    @Volatile private var survClockSec = 0f
    @Volatile private var wave = 1
    @Volatile private var kills = 0
    @Volatile private var bossesKilled = 0
    @Volatile private var score = 0
    @Volatile private var heroLevel = 1
    @Volatile private var heroXp = 0
    @Volatile private var xpToNext = 5
    @Volatile private var heroHp = 5
    private var heroMaxHp = 5
    private var heroInvuln = 0f
    private var heroHurtFlash = 0f
    @Volatile private var milestoneIdx = 0 // 0->2m, 1->5m, 2->10m, 3->endless
    @Volatile private var activeBossSlot = -1
    @Volatile private var bannerTimer = 0f
    @Volatile private var bannerText = ""
    @Volatile private var bannerColor = 0xFFFFD166.toInt()
    @Volatile private var runWon = false
    @Volatile private var endingRun = false
    private var hasPlayedOnce = false

    // Hero kinematics
    private var heroX = 0f
    private var heroZ = 0f
    private var heroVx = 0f
    private var heroVz = 0f
    private var heroYaw = 0f
    private var heroRoll = 0f
    private var camX = 0f
    private var camZ = 12.5f

    // Weapon & passive state (0..6)
    private val ownedLevels = IntArray(UPGRADE_COUNT)
    private var bladeOrbitDeg = 0f
    private var lightningCd = 0f
    private var novaCd = 0f
    private var missileCd = 0f
    private var railgunCd = 0f
    private var spawnCd = 0f
    private var xpTextCd = 0f
    private var levelUpFlash = 0f

    // Active 3-card draft options (pre-allocated slot refs)
    private val draftSlots = arrayOfNulls<DraftOption>(3)

    // Floating 1-thumb joystick state
    private var joyActive = false
    private var joyPointerId = -1
    private var joyOriginX = 0f
    private var joyOriginY = 0f
    private var joyKnobX = 0f
    private var joyKnobY = 0f
    private var joyNormX = 0f
    private var joyNormY = 0f
    private var joyMaxRadius = 110f
    private var joyDeadzone = 16f

    // Enemy pool
    private val eActive = BooleanArray(MAX_ENEMIES)
    private val ex = FloatArray(MAX_ENEMIES)
    private val ez = FloatArray(MAX_ENEMIES)
    private val evx = FloatArray(MAX_ENEMIES)
    private val evz = FloatArray(MAX_ENEMIES)
    private val ehp = IntArray(MAX_ENEMIES)
    private val eMaxHp = IntArray(MAX_ENEMIES)
    private val eType = IntArray(MAX_ENEMIES) // 0=swarmer, 1=charger, 2=brute, 3=elite, 4=MEGA BOSS
    private val eSpeed = FloatArray(MAX_ENEMIES)
    private val eRadius = FloatArray(MAX_ENEMIES)
    private val eFlash = FloatArray(MAX_ENEMIES)
    private val eChill = FloatArray(MAX_ENEMIES)
    private val eBladeCd = FloatArray(MAX_ENEMIES)
    private val ePhase = FloatArray(MAX_ENEMIES)

    // Projectile pool (0=homing missile, 1=railgun bolt)
    private val pActive = BooleanArray(MAX_PROJ)
    private val px = FloatArray(MAX_PROJ)
    private val py = FloatArray(MAX_PROJ)
    private val pz = FloatArray(MAX_PROJ)
    private val pvx = FloatArray(MAX_PROJ)
    private val pvz = FloatArray(MAX_PROJ)
    private val pType = IntArray(MAX_PROJ)
    private val pDmg = IntArray(MAX_PROJ)
    private val pLife = FloatArray(MAX_PROJ)
    private val pPierce = IntArray(MAX_PROJ)
    private val pTarget = IntArray(MAX_PROJ)
    private val pCrit = BooleanArray(MAX_PROJ)
    private val pEvolved = BooleanArray(MAX_PROJ)

    // Lightning arc pool
    private val arcActive = BooleanArray(MAX_ARCS)
    private val arcX0 = FloatArray(MAX_ARCS)
    private val arcZ0 = FloatArray(MAX_ARCS)
    private val arcX1 = FloatArray(MAX_ARCS)
    private val arcZ1 = FloatArray(MAX_ARCS)
    private val arcLife = FloatArray(MAX_ARCS)
    private val arcMaxLife = FloatArray(MAX_ARCS)
    private val arcColor = IntArray(MAX_ARCS)

    // Frost nova ring pool
    private val novaActive = BooleanArray(MAX_NOVAS)
    private val novaX = FloatArray(MAX_NOVAS)
    private val novaZ = FloatArray(MAX_NOVAS)
    private val novaRad = FloatArray(MAX_NOVAS)
    private val novaMaxRad = FloatArray(MAX_NOVAS)
    private val novaLife = FloatArray(MAX_NOVAS)
    private val novaMaxLife = FloatArray(MAX_NOVAS)
    private val novaEvolved = BooleanArray(MAX_NOVAS)

    // Railgun beam flash pool
    private val beamActive = BooleanArray(MAX_BEAMS)
    private val beamX = FloatArray(MAX_BEAMS)
    private val beamZ = FloatArray(MAX_BEAMS)
    private val beamAngle = FloatArray(MAX_BEAMS)
    private val beamLen = FloatArray(MAX_BEAMS)
    private val beamLife = FloatArray(MAX_BEAMS)
    private val beamMaxLife = FloatArray(MAX_BEAMS)
    private val beamColor = IntArray(MAX_BEAMS)

    // Magnetic XP gem pool
    private val gActive = BooleanArray(MAX_GEMS)
    private val gx = FloatArray(MAX_GEMS)
    private val gz = FloatArray(MAX_GEMS)
    private val gVal = IntArray(MAX_GEMS)
    private val gKind = IntArray(MAX_GEMS) // 0=cyan, 1=gold, 2=mega magenta
    private val gBob = FloatArray(MAX_GEMS)

    // Scratch arrays for zero-allocation chain targeting
    private val chainUsed = BooleanArray(MAX_ENEMIES)

    // FloatingTextPool + thread synchronization lock between GL and Canvas UI threads
    private val textLock = Any()
    private val floatingText = FloatingTextPool(40)

    // Pre-allocated UI geometry & paints (zero allocations in draw())
    private val backBtn = Button("‹", 0x9912162E.toInt()) { handleBackButton() }
    private val pauseBtn = Button("❚❚", 0x9912162E.toInt()) { togglePause() }
    private val playBtn = Button("SURVIVE 3D", 0xFF8338EC.toInt(), "1-Thumb Joystick · Auto-Fire & Draft") { startGame() }
    private val diffBtn = Button(Progression.diffName, Progression.diffColor) { cycleDiff() }
    private val resumeBtn = Button("RESUME", 0xFF2EB872.toInt()) { resumeFromPause() }
    private val quitBtn = Button("MENU", 0xFF4F8CFF.toInt()) { returnToMenu() }
    private val retryBtn = Button("RUN AGAIN", 0xFF8338EC.toInt()) { startGame() }

    private val garageKeys = arrayOf(GARAGE_MIGHT, GARAGE_MAGNET, GARAGE_ARMOR)
    private val garageNames = arrayOf("MIGHT", "MAGNET", "ARMOR")
    private val garageEffects = arrayOf("+12% DMG", "+18% RNG", "+1 HP/DEF")
    private val garageColors = intArrayOf(0xFFFF006E.toInt(), 0xFF00F5D4.toInt(), 0xFF2EB872.toInt())
    private val garageBtns = Array(3) { idx ->
        Button(garageNames[idx], garageColors[idx]) { buyGarageUpgrade(idx) }
    }

    private val draftBtns = Array(3) { idx ->
        Button("", 0xFF8338EC.toInt()) { pickDraftCard(idx) }
    }

    private val touchSet = ButtonSet()
    private val cardRect = RectF()
    private val menuPanelRect = RectF()
    private val xpBarBgRect = RectF()
    private val xpBarFillRect = RectF()
    private val bossBarBgRect = RectF()
    private val bossBarFillRect = RectF()
    private val draftPanelRect = RectF()
    private val draftCardRects = Array(3) { RectF() }
    private val weaponBadgeRect = RectF()
    private val joyBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x7700F5D4.toInt()
    }
    private val joyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x2200F5D4
    }
    private val joyKnobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xCC00F5D4.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wrapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val draftLock = Any()

    // Cached HUD strings & zero-allocation CharArray buffers for draw() and onGlFrame()
    private val hudCharBuf = CharArray(80)
    private val draftSubLines = Array(3) { Array(3) { "" } }
    private val draftSubLineCounts = IntArray(3)
    private var hudBestText = "BEST 0   ·   🪙 100"
    @Volatile private var hudOverScoreText = "SCORE: 0"
    @Volatile private var hudOverSubText = "Time 00:00 · 0 Kills · Wave 1"
    @Volatile private var hudOverBestText = "BEST: 0"
    @Volatile private var hudPauseSubText = "00:00  ·  WAVE 1"
    private var menuTitleY = 0f
    private var menuBestY = 0f
    private var pauseTitleY = 0f
    private var pauseSubY = 0f
    private var overTitleY = 0f
    private var overScoreY = 0f
    private var overSubY = 0f
    private var overBestY = 0f
    private var cardTitleSize = 0f
    private var cardScoreSize = 0f
    private var cardSubSize = 0f
    private var cardBestSize = 0f
    private val weaponLabels = Array(WEAPON_COUNT) { w ->
        Array(EVOLVED_LEVEL + 1) { lvl ->
            when (lvl) {
                0 -> ""
                EVOLVED_LEVEL -> "${UPGRADE_SHORT[w]} ★"
                else -> "${UPGRADE_SHORT[w]} $lvl"
            }
        }
    }
    private val garageLevelLabels = Array(GARAGE_MAX_LVL + 1) { lvl ->
        if (lvl >= GARAGE_MAX_LVL) "MAX" else "Lv $lvl/$GARAGE_MAX_LVL"
    }
    private val garageCostLabels = Array(GARAGE_MAX_LVL + 1) { lvl ->
        if (lvl >= GARAGE_MAX_LVL) "MAXED" else "${garageCost(lvl)} 🪙"
    }
    private val garageBtnLabels = Array(3) { idx ->
        Array(GARAGE_MAX_LVL + 1) { lvl -> "${garageNames[idx]} ${garageLevelLabels[lvl]}" }
    }
    private val garageSubLabels = Array(3) { idx ->
        Array(GARAGE_MAX_LVL + 1) { lvl -> "${garageEffects[idx]} · ${garageCostLabels[lvl]}" }
    }
    private val hpHeartCache = Array(16) { n ->
        if (n <= 0) "" else "♥".repeat(n)
    }

    private var lastHudSyncMs = 0L
    private var isNarrowLayout = true
    private var lastDrawWidth = 0
    private var lastDrawHeight = 0

    init {
        refreshMenuLabels()
    }

    private fun handleBackButton() {
        when (gameState) {
            STATE_PLAYING -> togglePause()
            STATE_PAUSED -> returnToMenu()
            STATE_DRAFT -> {} // Keep player inside draft until choice or device back
            else -> app.back()
        }
    }

    override fun onBack(): Boolean {
        return when (gameState) {
            STATE_PLAYING -> { togglePause(); true }
            STATE_PAUSED -> { resumeFromPause(); true }
            STATE_DRAFT -> true
            else -> false
        }
    }

    private fun togglePause() {
        if (gameState == STATE_PLAYING) {
            val totalSec = survClockSec.toInt().coerceAtLeast(0)
            val mins = totalSec / 60
            val secs = totalSec % 60
            val mm = if (mins < 10) "0$mins" else "$mins"
            val ss = if (secs < 10) "0$secs" else "$secs"
            hudPauseSubText = "$mm:$ss  ·  WAVE $wave"
            gameState = STATE_PAUSED
            joyActive = false
            joyNormX = 0f; joyNormY = 0f
            app.postInvalidate()
        } else if (gameState == STATE_PAUSED) {
            resumeFromPause()
        }
    }

    private fun resumeFromPause() {
        if (gameState == STATE_PAUSED) {
            gameState = STATE_PLAYING
            app.postInvalidate()
        }
    }

    private fun returnToMenu() {
        gameState = STATE_MENU
        joyActive = false
        joyNormX = 0f; joyNormY = 0f
        refreshMenuLabels()
        app.postInvalidate()
    }

    private fun cycleDiff() {
        Progression.cycleDifficulty()
        refreshMenuLabels()
        SoundEngine.click()
        app.postInvalidate()
    }

    private fun buyGarageUpgrade(idx: Int) {
        val key = garageKeys[idx]
        val cur = Progression.getUpgradeLevel(key)
        if (cur >= GARAGE_MAX_LVL) return
        val cost = garageCost(cur)
        if (Progression.upgradeItem(key, GARAGE_MAX_LVL, cost)) {
            SoundEngine.coin(cur + 2)
            SoundEngine.haptic(app, heavy = false)
            refreshMenuLabels()
        } else {
            SoundEngine.hit()
        }
        app.postInvalidate()
    }

    private fun refreshMenuLabels() {
        diffBtn.label = "DIFF: ${Progression.diffName}"
        diffBtn.color = Progression.diffColor
        hudBestText = "BEST $bestScore   ·   🪙 ${Progression.coins}"
        for (i in 0 until 3) {
            val lvl = Progression.getUpgradeLevel(garageKeys[i]).coerceIn(0, GARAGE_MAX_LVL)
            garageBtns[i].label = garageBtnLabels[i][lvl]
            garageBtns[i].sub = garageSubLabels[i][lvl]
            garageBtns[i].enabled = lvl < GARAGE_MAX_LVL && Progression.coins >= garageCost(lvl)
        }
    }

    private fun startGame() {
        runSeed = System.nanoTime() xor (bestScore.toLong() shl 16)
        realRunSec = 0f
        survClockSec = 0f
        wave = 1
        kills = 0
        bossesKilled = 0
        score = 0
        heroLevel = 1
        heroXp = 0
        xpToNext = 5
        val armorLvl = Progression.getUpgradeLevel(GARAGE_ARMOR)
        heroMaxHp = 5 + armorLvl
        heroHp = heroMaxHp
        heroInvuln = 0f
        heroHurtFlash = 0f
        milestoneIdx = 0
        activeBossSlot = -1
        bannerText = "HORDE ZERO · SURVIVE!"
        bannerColor = 0xFF00F5D4.toInt()
        bannerTimer = 2.0f
        runWon = false
        endingRun = false

        heroX = 0f; heroZ = 0f
        heroVx = 0f; heroVz = 0f
        heroYaw = 0f; heroRoll = 0f
        camX = 0f; camZ = 12.5f

        for (i in 0 until UPGRADE_COUNT) ownedLevels[i] = 0
        ownedLevels[UP_BLADES] = 1
        bladeOrbitDeg = 0f
        lightningCd = 0.6f
        novaCd = 1.4f
        missileCd = 0.8f
        railgunCd = 1.0f
        spawnCd = 0.35f
        xpTextCd = 0f
        levelUpFlash = 0f

        joyActive = false
        joyPointerId = -1
        joyNormX = 0f; joyNormY = 0f

        for (i in 0 until MAX_ENEMIES) eActive[i] = false
        for (i in 0 until MAX_PROJ) pActive[i] = false
        for (i in 0 until MAX_GEMS) gActive[i] = false
        for (i in 0 until MAX_ARCS) arcActive[i] = false
        for (i in 0 until MAX_NOVAS) novaActive[i] = false
        for (i in 0 until MAX_BEAMS) beamActive[i] = false
        synchronized(textLock) { floatingText.clear() }

        // Initial ring of swarmers around the arena so action begins immediately
        for (k in 0 until 6) spawnEnemy(isBoss = false, forcedWave = 1)

        if (hasPlayedOnce) {
            GameStats.recordPlayStart("horde3d", "3D")
        }
        hasPlayedOnce = true
        gameState = STATE_PLAYING
        SoundEngine.boost()
        SoundEngine.setIntensity(0.65f)
        app.postInvalidate()
    }

    private fun endGame(won: Boolean = false) {
        if (gameState == STATE_OVER || endingRun) return
        endingRun = true
        runWon = won
        joyActive = false
        joyNormX = 0f; joyNormY = 0f

        val finalScore = computeFinalScore()
        score = finalScore
        if (finalScore > bestScore) {
            bestScore = finalScore
            prefs.edit().putInt("horde3d_best", bestScore).apply()
        }

        val durationSec = realRunSec.toLong().coerceAtLeast(1L)
        GameStats.recordResult(
            gameId = "horde3d",
            score = finalScore,
            won = won,
            durationSec = durationSec,
            difficulty = Progression.difficulty,
            category = "3D"
        )
        Progression.awardGame(finalScore, bonusCoins = kills / 12 + bossesKilled * 18)

        hudOverScoreText = "SCORE: $finalScore"
        val mins = (survClockSec.toInt()) / 60
        val secs = (survClockSec.toInt()) % 60
        val mm = if (mins < 10) "0$mins" else "$mins"
        val ss = if (secs < 10) "0$secs" else "$secs"
        hudOverSubText = "Clock $mm:$ss · $kills Kills · Lv $heroLevel · $bossesKilled Boss"
        hudOverBestText = "BEST: $bestScore   ·   🪙 ${Progression.coins}"

        shake(0.95f)
        hitStop.trigger(0.05f)
        if (won) SoundEngine.win() else SoundEngine.lose()
        SoundEngine.haptic(app, heavy = true)
        refreshMenuLabels()
        gameState = STATE_OVER
        app.postInvalidate()
    }

    private fun computeFinalScore(): Int {
        val base = kills * 12 + bossesKilled * 350 + survClockSec.toInt() * 2 + heroLevel * 25
        return (base * Progression.xpMult).toInt().coerceAtLeast(0)
    }

    private fun preWrapDraftSubtitles() {
        val maxW = (draftCardRects[0].width() - Ui.dp(24f)).coerceAtLeast(Ui.dp(80f))
        wrapPaint.textSize = Ui.dp(12.5f)
        for (i in 0 until 3) {
            val opt = draftSlots[i]
            if (opt == null) {
                draftSubLineCounts[i] = 0
                continue
            }
            val words = opt.subtitle.split(' ')
            var lineIdx = 0
            val sb = StringBuilder()
            for (w in words) {
                val prevLen = sb.length
                if (prevLen > 0) sb.append(' ')
                sb.append(w)
                if (wrapPaint.measureText(sb, 0, sb.length) > maxW && prevLen > 0) {
                    if (lineIdx < 2) {
                        draftSubLines[i][lineIdx++] = sb.substring(0, prevLen)
                        sb.clear()
                        sb.append(w)
                    }
                }
            }
            if (sb.isNotEmpty() && lineIdx < 3) {
                draftSubLines[i][lineIdx++] = sb.toString()
            }
            draftSubLineCounts[i] = lineIdx
        }
    }

    private fun mightMult(): Float {
        val garageMight = Progression.getUpgradeLevel(GARAGE_MIGHT)
        val passiveOverdrive = ownedLevels[UP_OVERDRIVE]
        return (1f + garageMight * 0.12f) * (1f + passiveOverdrive * 0.14f)
    }

    private fun fireRateMult(): Float {
        return 1f + ownedLevels[UP_OVERDRIVE] * 0.14f
    }

    private fun magnetRadius(): Float {
        val garageMag = Progression.getUpgradeLevel(GARAGE_MAGNET)
        val passiveMag = ownedLevels[UP_MAGNET]
        return 4.6f * (1f + garageMag * 0.18f) * (1f + passiveMag * 0.25f)
    }

    private fun heroMoveSpeed(): Float {
        val garageArmor = Progression.getUpgradeLevel(GARAGE_ARMOR)
        return 10.2f * (1f + garageArmor * 0.04f + ownedLevels[UP_MAGNET] * 0.08f)
    }

    private fun triggerLevelUpDraft() {
        heroLevel++
        xpToNext = 5 + (heroLevel - 1) * 6 + ((heroLevel - 1) * (heroLevel - 1)) / 2
        val options = rollDraftOptions(ownedLevels, runSeed + heroLevel * 7919L + kills * 31L)
        synchronized(draftLock) {
            for (i in 0 until 3) {
                val opt = options[i]
                draftSlots[i] = opt
                draftBtns[i].label = opt.title
                draftBtns[i].sub = opt.subtitle
                draftBtns[i].color = opt.color
                draftBtns[i].enabled = true
                draftBtns[i].visible = true
            }
            preWrapDraftSubtitles()
        }
        joyActive = false
        joyNormX = 0f; joyNormY = 0f
        levelUpFlash = 0.65f
        gameState = STATE_DRAFT
        SoundEngine.perfect(heroLevel)
        SoundEngine.haptic(app, heavy = false)
        spawnWorldText(heroX, 1.8f, heroZ, "LEVEL UP!", 0xFFFFD166.toInt(), 1.35f, 1.1f)
        app.postInvalidate()
    }

    private fun pickDraftCard(idx: Int) {
        if (gameState != STATE_DRAFT) return
        val opt = synchronized(draftLock) { draftSlots[idx] } ?: return
        val wasMaxed = opt.currentLevel >= maxLevelFor(opt.index)
        val newLvl = applyUpgrade(ownedLevels, opt.index)

        if (opt.index == UP_ARMOR) {
            heroMaxHp++
            heroHp = (heroHp + 2).coerceAtMost(heroMaxHp)
        } else if (wasMaxed) {
            heroHp = (heroHp + 1).coerceAtMost(heroMaxHp)
            kills += 2
        }

        if (opt.isEvolution) {
            bannerText = "★ ${opt.title.uppercase()}!"
            bannerColor = opt.color
            bannerTimer = 2.2f
            hitStop.trigger(0.045f)
            shake(0.55f)
            SoundEngine.explode()
            SoundEngine.perfect(10)
            particles.burst(heroX, 1.1f, heroZ, opt.color, 26, 10f, 0.28f)
            spawnWorldText(heroX, 2.2f, heroZ, "EVOLVED!", 0xFFFF006E.toInt(), 1.55f, 1.25f)
        } else {
            SoundEngine.perfect(newLvl)
            particles.burst(heroX, 1.0f, heroZ, opt.color, 14, 7f, 0.22f)
            spawnWorldText(heroX, 1.9f, heroZ, opt.title.uppercase(), opt.color, 1.15f, 0.9f)
        }

        gameState = STATE_PLAYING
        app.postInvalidate()
    }

    private fun spawnWorldText(wx: Float, wy: Float, wz: Float, msg: String, color: Int, scale: Float, dur: Float) {
        val w = lastDrawWidth.coerceAtLeast(1)
        val h = lastDrawHeight.coerceAtLeast(1)
        val vp = mat.vp
        val cw = vp[3] * wx + vp[7] * wy + vp[11] * wz + vp[15]
        val sx: Float
        val sy: Float
        if (cw > 0.05f) {
            val cx = vp[0] * wx + vp[4] * wy + vp[8] * wz + vp[12]
            val cy = vp[1] * wx + vp[5] * wy + vp[9] * wz + vp[13]
            sx = ((cx / cw) * 0.5f + 0.5f) * w
            sy = (0.5f - (cy / cw) * 0.5f) * h
        } else {
            sx = w * 0.5f
            sy = h * 0.45f
        }
        synchronized(textLock) {
            floatingText.spawn(sx, sy, msg, color, scale, dur)
        }
    }

    override fun onGlInit() {
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
        sphereMesh = MeshBuilder().sphere(0.55f, 10, 14).build()
        ringMesh = MeshBuilder().torus(1f, 0.09f, 24, 8, 1f, 1f, 1f).build()

        // Sleek 3D Survivor Cyber-Hero mesh
        heroMesh = MeshBuilder()
            .box(0.85f, 1.05f, 0.56f, 0.25f, 0.72f, 1f, 0f, 0.95f, 0f)     // armored torso
            .box(0.58f, 0.52f, 0.54f, 0.85f, 0.95f, 1f, 0f, 1.72f, 0f)     // helmet
            .box(0.48f, 0.18f, 0.10f, 0f, 0.98f, 0.85f, 0f, 1.74f, 0.28f)  // neon visor
            .box(0.30f, 0.45f, 0.30f, 0.55f, 0.25f, 0.95f, -0.58f, 1.15f, 0f) // shoulder L
            .box(0.30f, 0.45f, 0.30f, 0.55f, 0.25f, 0.95f, 0.58f, 1.15f, 0f)  // shoulder R
            .box(0.36f, 0.60f, 0.24f, 0.15f, 0.88f, 1f, 0f, 1.0f, -0.36f)  // energy pack
            .box(0.28f, 0.46f, 0.30f, 0.18f, 0.24f, 0.45f, -0.22f, 0.24f, 0f) // boot L
            .box(0.28f, 0.46f, 0.30f, 0.18f, 0.24f, 0.45f, 0.22f, 0.24f, 0f)  // boot R
            .build()

        // Towering 3D Mega Boss mech-titan
        bossMesh = MeshBuilder()
            .box(1.5f, 1.7f, 1.1f, 0.95f, 0.18f, 0.42f, 0f, 1.35f, 0f)
            .box(0.95f, 0.85f, 0.85f, 0.25f, 0.15f, 0.35f, 0f, 2.55f, 0f)
            .box(0.22f, 0.65f, 0.22f, 1f, 0.82f, 0.2f, -0.42f, 3.10f, 0.1f)
            .box(0.22f, 0.65f, 0.22f, 1f, 0.82f, 0.2f, 0.42f, 3.10f, 0.1f)
            .box(0.65f, 0.20f, 0.15f, 1f, 0.95f, 0.25f, 0f, 2.55f, 0.44f)
            .box(0.55f, 0.85f, 0.55f, 0.85f, 0.12f, 0.32f, -1.05f, 1.65f, 0f)
            .box(0.55f, 0.85f, 0.55f, 0.85f, 0.12f, 0.32f, 1.05f, 1.65f, 0f)
            .build()

        // Razor energy blade
        bladeMesh = MeshBuilder()
            .box(0.22f, 0.10f, 1.25f, 0.1f, 1f, 0.92f, 0f, 0f, 0f)
            .box(0.36f, 0.14f, 0.45f, 1f, 1f, 1f, 0f, 0f, 0.22f)
            .build()

        // Faceted XP Crystal
        gemMesh = MeshBuilder()
            .box(0.36f, 0.52f, 0.36f, 1f, 1f, 1f, 0f, 0f, 0f)
            .box(0.24f, 0.72f, 0.24f, 1f, 1f, 1f, 0f, 0f, 0f)
            .build()
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val box = boxMesh ?: return
        val sphere = sphereMesh ?: return
        val hero = heroMesh ?: return
        val boss = bossMesh ?: return
        val blade = bladeMesh ?: return
        val gem = gemMesh ?: return
        val ring = ringMesh ?: return

        if (gameState == STATE_PLAYING && dt > 0f) {
            updateSimulation(dt)
        } else if (gameState == STATE_MENU) {
            // Attract mode slow camera orbit around cyber hero
            heroX = 0f; heroZ = 0f
            heroYaw = elapsedTime * 28f
        }

        // Update floating text pool (even during pause/hitstop/draft decay)
        synchronized(textLock) {
            floatingText.update(if (gameState == STATE_PLAYING) dt.coerceAtLeast(0.012f) else 0.016f)
        }

        // Top-down angled survivor camera
        val targetCamX = heroX * 0.92f
        val targetCamZ = heroZ + 12.8f
        camX += (targetCamX - camX) * 0.14f
        camZ += (targetCamZ - camZ) * 0.14f
        val cx = camX + shakeOffsetX()
        val cy = 18.2f + shakeOffsetY()
        val cz = camZ

        targetFov = when {
            bannerTimer > 0.8f -> 67f
            levelUpFlash > 0f -> 65f
            else -> 61f
        }

        mat.setCamera(cx, cy, cz, heroX * 0.92f, 0.6f, heroZ - 1.6f)
        shader.setCameraPos(cx, cy, cz)
        shader.setLight(-0.35f, 0.92f, 0.42f)

        drawArena(shader, box, ring)
        drawGems(shader, gem)
        drawEnemies(shader, box, sphere, boss)
        drawHero(shader, hero, ring)
        drawWeapons(shader, box, blade, ring)

        // Throttle 2D Canvas HUD refresh to ~25 Hz during active play
        val now = System.currentTimeMillis()
        if (gameState == STATE_PLAYING && now - lastHudSyncMs > 40L) {
            lastHudSyncMs = now
            app.postInvalidate()
        }
    }

    private fun updateSimulation(dt: Float) {
        realRunSec += dt
        survClockSec += dt * CLOCK_SCALE
        wave = 1 + (survClockSec / 45f).toInt()

        if (bannerTimer > 0f) bannerTimer = (bannerTimer - dt).coerceAtLeast(0f)
        if (heroInvuln > 0f) heroInvuln = (heroInvuln - dt).coerceAtLeast(0f)
        if (heroHurtFlash > 0f) heroHurtFlash = (heroHurtFlash - dt).coerceAtLeast(0f)
        if (levelUpFlash > 0f) levelUpFlash = (levelUpFlash - dt).coerceAtLeast(0f)
        if (xpTextCd > 0f) xpTextCd = (xpTextCd - dt).coerceAtLeast(0f)

        // Wave Milestone Mega Bosses (2m / 5m / 10m scaled cleanly)
        if (milestoneIdx == 0 && survClockSec >= MILESTONE_2M_SEC) {
            milestoneIdx = 1
            spawnMilestoneBoss(2, "⚠ 02:00 BOSS: DREAD GOLIATH!", 0xFFFFBE0B.toInt())
        } else if (milestoneIdx == 1 && survClockSec >= MILESTONE_5M_SEC) {
            milestoneIdx = 2
            spawnMilestoneBoss(5, "⚠ 05:00 BOSS: VOID LEVIATHAN!", 0xFFFF006E.toInt())
        } else if (milestoneIdx == 2 && survClockSec >= MILESTONE_10M_SEC) {
            milestoneIdx = 3
            spawnMilestoneBoss(10, "☠ 10:00 MEGA BOSS: OMEGA OVERLORD!", 0xFFFF3366.toInt())
        }

        // Hero movement via 1-thumb virtual joystick
        val moveSpd = heroMoveSpeed()
        val targetVx = joyNormX * moveSpd
        val targetVz = joyNormY * moveSpd
        val accel = (dt * 16f).coerceAtMost(1f)
        heroVx += (targetVx - heroVx) * accel
        heroVz += (targetVz - heroVz) * accel
        heroX = (heroX + heroVx * dt).coerceIn(-ARENA_HALF + 1.2f, ARENA_HALF - 1.2f)
        heroZ = (heroZ + heroVz * dt).coerceIn(-ARENA_HALF + 1.2f, ARENA_HALF - 1.2f)

        val spdSq = heroVx * heroVx + heroVz * heroVz
        if (spdSq > 0.25f) {
            val desiredYaw = Math.toDegrees(atan2(heroVx.toDouble(), heroVz.toDouble())).toFloat()
            var diff = desiredYaw - heroYaw
            while (diff > 180f) diff -= 360f
            while (diff < -180f) diff += 360f
            heroYaw += diff * (dt * 14f).coerceAtMost(1f)
        }
        heroRoll = (-heroVx * 1.4f).coerceIn(-16f, 16f)

        // Hordes spawning
        spawnCd -= dt
        if (spawnCd <= 0f) {
            val crowdCount = if (wave >= 6) 3 else if (wave >= 3) 2 else 1
            for (c in 0 until crowdCount) spawnEnemy(isBoss = false, forcedWave = wave)
            val baseInterval = (0.95f - wave * 0.055f).coerceAtLeast(0.24f)
            spawnCd = baseInterval / Progression.speedMult.coerceAtLeast(0.6f)
        }

        // Auto-firing Weapons
        updateWeapons(dt)
        updateProjectiles(dt)
        updateEnemies(dt)
        updateGems(dt)
        updateEffects(dt)

        SoundEngine.setIntensity((0.50f + wave * 0.05f + if (activeBossSlot >= 0) 0.2f else 0f).coerceIn(0.45f, 1f))
    }

    private fun spawnMilestoneBoss(milestoneWave: Int, msg: String, col: Int) {
        bannerText = msg
        bannerColor = col
        bannerTimer = 2.6f
        shake(0.70f)
        hitStop.trigger(0.04f)
        SoundEngine.explode()
        SoundEngine.haptic(app, heavy = true)
        spawnWorldText(heroX, 2.5f, heroZ - 2f, "MEGA BOSS!", col, 1.5f, 1.3f)
        spawnEnemy(isBoss = true, forcedWave = milestoneWave)
    }

    private fun spawnEnemy(isBoss: Boolean, forcedWave: Int) {
        val i = eActive.indexOfFirst { !it }
        if (i < 0) return

        val ang = Random.nextFloat() * 6.2832f
        val dist = if (isBoss) 16.5f else 15f + Random.nextFloat() * 6f
        val sx = (heroX + cos(ang) * dist).coerceIn(-ARENA_HALF + 1.5f, ARENA_HALF - 1.5f)
        val sz = (heroZ + sin(ang) * dist).coerceIn(-ARENA_HALF + 1.5f, ARENA_HALF - 1.5f)

        eActive[i] = true
        ex[i] = sx
        ez[i] = sz
        evx[i] = 0f
        evz[i] = 0f
        eFlash[i] = 0f
        eChill[i] = 0f
        eBladeCd[i] = 0f
        ePhase[i] = Random.nextFloat() * 6.28f

        val spdMult = Progression.speedMult
        if (isBoss) {
            eType[i] = 4
            val hp = computeBossHp(forcedWave, Progression.difficulty)
            ehp[i] = hp
            eMaxHp[i] = hp
            eSpeed[i] = (3.4f + forcedWave * 0.14f) * spdMult.coerceAtMost(1.35f)
            eRadius[i] = 1.95f
            activeBossSlot = i
        } else {
            val r = Random.nextFloat()
            val eliteChance = (0.04f + forcedWave * 0.012f + Progression.botIQ * 0.04f).coerceAtMost(0.18f)
            val bruteChance = (0.14f + forcedWave * 0.02f).coerceAtMost(0.32f)
            val hpScale = 1f + (forcedWave - 1) * 0.35f + Progression.difficulty * 0.25f
            when {
                r < eliteChance -> {
                    eType[i] = 3
                    val hp = (18f * hpScale).toInt().coerceAtLeast(10)
                    ehp[i] = hp; eMaxHp[i] = hp
                    eSpeed[i] = 4.5f * spdMult
                    eRadius[i] = 1.15f
                }
                r < eliteChance + bruteChance -> {
                    eType[i] = 2
                    val hp = (10f * hpScale).toInt().coerceAtLeast(6)
                    ehp[i] = hp; eMaxHp[i] = hp
                    eSpeed[i] = 3.2f * spdMult
                    eRadius[i] = 1.0f
                }
                r < 0.65f -> {
                    eType[i] = 1
                    val hp = (4f * hpScale).toInt().coerceAtLeast(3)
                    ehp[i] = hp; eMaxHp[i] = hp
                    eSpeed[i] = 5.4f * spdMult
                    eRadius[i] = 0.72f
                }
                else -> {
                    eType[i] = 0
                    val hp = (2.5f * hpScale).toInt().coerceAtLeast(2)
                    ehp[i] = hp; eMaxHp[i] = hp
                    eSpeed[i] = 4.6f * spdMult
                    eRadius[i] = 0.62f
                }
            }
        }
    }

    private fun updateWeapons(dt: Float) {
        val dmgMult = mightMult()
        val rateMult = fireRateMult()

        // 1. Orbiting Plasma Blades
        val bladeLvl = ownedLevels[UP_BLADES]
        if (bladeLvl > 0) {
            val evolved = bladeLvl >= EVOLVED_LEVEL
            val count = if (evolved) 8 else (bladeLvl + 1)
            val radius = if (evolved) 4.0f else (2.6f + bladeLvl * 0.22f)
            val spinSpeed = if (evolved) 320f else (175f + bladeLvl * 24f)
            bladeOrbitDeg = (bladeOrbitDeg + spinSpeed * dt) % 360f
            val baseDmg = (if (evolved) 16f else (4f + bladeLvl * 2.5f)) * dmgMult

            for (b in 0 until count) {
                val deg = bladeOrbitDeg + b * (360f / count)
                val rad = Math.toRadians(deg.toDouble()).toFloat()
                val ringR = if (evolved && b % 2 == 1) radius * 0.68f else radius
                val bx = heroX + cos(rad) * ringR
                val bz = heroZ + sin(rad) * ringR
                for (i in 0 until MAX_ENEMIES) {
                    if (!eActive[i] || eBladeCd[i] > 0f) continue
                    val hitR = eRadius[i] + 0.68f
                    val dx = ex[i] - bx
                    val dz = ez[i] - bz
                    if (dx * dx + dz * dz <= hitR * hitR) {
                        eBladeCd[i] = if (evolved) 0.16f else 0.28f
                        val isCrit = evolved && Random.nextFloat() < 0.28f
                        damageEnemy(i, baseDmg, isCrit, dx, dz, 3.8f)
                    }
                }
            }
        }

        // 2. Chain Lightning
        val arcLvl = ownedLevels[UP_LIGHTNING]
        if (arcLvl > 0) {
            lightningCd -= dt * rateMult
            if (lightningCd <= 0f) {
                val evolved = arcLvl >= EVOLVED_LEVEL
                lightningCd = if (evolved) 0.68f else (1.75f - arcLvl * 0.15f).coerceAtLeast(0.95f)
                fireChainLightning(arcLvl, evolved, dmgMult)
            }
        }

        // 3. Frost Nova
        val novaLvl = ownedLevels[UP_NOVA]
        if (novaLvl > 0) {
            novaCd -= dt * rateMult
            if (novaCd <= 0f) {
                val evolved = novaLvl >= EVOLVED_LEVEL
                novaCd = if (evolved) 1.55f else (3.4f - novaLvl * 0.28f).coerceAtLeast(1.9f)
                triggerFrostNova(novaLvl, evolved, dmgMult)
            }
        }

        // 4. Homing Missiles
        val misLvl = ownedLevels[UP_MISSILES]
        if (misLvl > 0) {
            missileCd -= dt * rateMult
            if (missileCd <= 0f) {
                val evolved = misLvl >= EVOLVED_LEVEL
                missileCd = if (evolved) 0.75f else (1.45f - misLvl * 0.10f).coerceAtLeast(0.90f)
                fireHomingMissiles(misLvl, evolved, dmgMult)
            }
        }

        // 5. Piercing Railgun
        val railLvl = ownedLevels[UP_RAILGUN]
        if (railLvl > 0) {
            railgunCd -= dt * rateMult
            if (railgunCd <= 0f) {
                val evolved = railLvl >= EVOLVED_LEVEL
                railgunCd = if (evolved) 1.05f else (2.05f - railLvl * 0.18f).coerceAtLeast(1.1f)
                firePiercingRailgun(railLvl, evolved, dmgMult)
            }
        }
    }

    private fun findNearestEnemy(fromX: Float, fromZ: Float, maxDistSq: Float, excludeVisited: Boolean): Int {
        var best = -1
        var bestD = maxDistSq
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            if (excludeVisited && chainUsed[i]) continue
            val dx = ex[i] - fromX
            val dz = ez[i] - fromZ
            val d2 = dx * dx + dz * dz
            if (d2 < bestD) {
                bestD = d2
                best = i
            }
        }
        return best
    }

    private fun fireChainLightning(lvl: Int, evolved: Boolean, dmgMult: Float) {
        for (i in 0 until MAX_ENEMIES) chainUsed[i] = false
        val chains = if (evolved) 10 else (2 + lvl)
        var curX = heroX
        var curZ = heroZ
        var dmg = (if (evolved) 26f else (7f + lvl * 3.5f)) * dmgMult
        var hitAny = false
        val arcCol = if (evolved) 0xFFB5179E.toInt() else 0xFF4CC9F0.toInt()

        for (step in 0 until chains) {
            val range = if (step == 0) 14f else 9.5f
            val target = findNearestEnemy(curX, curZ, range * range, excludeVisited = true)
            if (target < 0) break
            hitAny = true
            chainUsed[target] = true
            val tx = ex[target]
            val tz = ez[target]
            spawnArc(curX, curZ, tx, tz, arcCol)
            val crit = evolved && step == 0
            damageEnemy(target, dmg, crit, tx - curX, tz - curZ, 2.5f)
            if (evolved) eChill[target] = maxOf(eChill[target], 1.1f)
            curX = tx
            curZ = tz
            dmg *= 0.90f
        }
        if (hitAny) SoundEngine.laser()
    }

    private fun triggerFrostNova(lvl: Int, evolved: Boolean, dmgMult: Float) {
        val maxRad = if (evolved) 9.8f else (4.8f + lvl * 0.85f)
        val dmg = (if (evolved) 28f else (6f + lvl * 3.2f)) * dmgMult
        val chillSec = if (evolved) 3.0f else (1.4f + lvl * 0.25f)

        val slot = novaActive.indexOfFirst { !it }
        if (slot >= 0) {
            novaActive[slot] = true
            novaX[slot] = heroX
            novaZ[slot] = heroZ
            novaRad[slot] = 0.6f
            novaMaxRad[slot] = maxRad
            novaLife[slot] = 0.42f
            novaMaxLife[slot] = 0.42f
            novaEvolved[slot] = evolved
        }

        val r2 = maxRad * maxRad
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            val dx = ex[i] - heroX
            val dz = ez[i] - heroZ
            if (dx * dx + dz * dz <= r2) {
                eChill[i] = maxOf(eChill[i], chillSec)
                val shatterCrit = evolved && ehp[i] <= eMaxHp[i] * 0.45f
                damageEnemy(i, dmg, shatterCrit, dx, dz, if (evolved) 7.5f else 5.0f)
            }
        }
        SoundEngine.explode()
        particles.burst(heroX, 0.7f, heroZ, if (evolved) 0xFF00BBF9.toInt() else 0xFF90E0EF.toInt(), 12, 8f, 0.22f)
    }

    private fun fireHomingMissiles(lvl: Int, evolved: Boolean, dmgMult: Float) {
        val count = if (evolved) 6 else (1 + lvl / 2 + if (lvl >= 4) 1 else 0)
        val dmg = (if (evolved) 30f else (10f + lvl * 4f)) * dmgMult
        val firstTarget = findNearestEnemy(heroX, heroZ, 26f * 26f, excludeVisited = false)
        if (firstTarget < 0) return

        for (m in 0 until count) {
            val slot = pActive.indexOfFirst { !it }
            if (slot < 0) break
            val spread = (m - (count - 1) * 0.5f) * 0.45f
            val baseAng = atan2((ez[firstTarget] - heroZ).toDouble(), (ex[firstTarget] - heroX).toDouble()).toFloat() + spread
            val spd = if (evolved) 21f else 17f
            pActive[slot] = true
            px[slot] = heroX
            py[slot] = 1.0f
            pz[slot] = heroZ
            pvx[slot] = cos(baseAng) * spd
            pvz[slot] = sin(baseAng) * spd
            pType[slot] = 0
            pDmg[slot] = dmg.toInt().coerceAtLeast(1)
            pLife[slot] = 2.6f
            pPierce[slot] = 1
            pTarget[slot] = firstTarget
            pCrit[slot] = evolved && Random.nextFloat() < 0.25f
            pEvolved[slot] = evolved
        }
        SoundEngine.laser()
    }

    private fun firePiercingRailgun(lvl: Int, evolved: Boolean, dmgMult: Float) {
        val target = findNearestEnemy(heroX, heroZ, 24f * 24f, excludeVisited = false)
        val baseAng = if (target >= 0) {
            atan2((ez[target] - heroZ).toDouble(), (ex[target] - heroX).toDouble()).toFloat()
        } else {
            Math.toRadians((90f - heroYaw).toDouble()).toFloat()
        }

        val shots = if (evolved) 3 else if (lvl >= 5) 2 else 1
        val dmg = (if (evolved) 42f else (14f + lvl * 5f)) * dmgMult
        val pierce = if (evolved) 99 else (2 + lvl * 2)
        val beamCol = if (evolved) 0xFFFFD166.toInt() else 0xFFFF006E.toInt()

        for (s in 0 until shots) {
            val offset = if (shots == 1) 0f else (s - (shots - 1) * 0.5f) * 0.16f
            val ang = baseAng + offset
            val dirX = cos(ang)
            val dirZ = sin(ang)
            val beamRange = 22f

            // Visual beam flash
            val bSlot = beamActive.indexOfFirst { !it }
            if (bSlot >= 0) {
                beamActive[bSlot] = true
                beamX[bSlot] = heroX + dirX * (beamRange * 0.5f)
                beamZ[bSlot] = heroZ + dirZ * (beamRange * 0.5f)
                beamAngle[bSlot] = Math.toDegrees(atan2(dirX.toDouble(), dirZ.toDouble())).toFloat()
                beamLen[bSlot] = beamRange
                beamLife[bSlot] = 0.20f
                beamMaxLife[bSlot] = 0.20f
                beamColor[bSlot] = beamCol
            }

            // Instant line-segment hit check along the piercing rail beam
            var hits = 0
            val halfWidth = if (evolved) 1.35f else 0.95f
            for (i in 0 until MAX_ENEMIES) {
                if (!eActive[i] || hits >= pierce) continue
                val relX = ex[i] - heroX
                val relZ = ez[i] - heroZ
                val along = relX * dirX + relZ * dirZ
                if (along < -0.5f || along > beamRange) continue
                val perp = abs(relX * -dirZ + relZ * dirX)
                if (perp <= eRadius[i] + halfWidth) {
                    hits++
                    val crit = Random.nextFloat() < (if (evolved) 0.45f else 0.18f + lvl * 0.04f)
                    damageEnemy(i, dmg, crit, dirX, dirZ, 6.0f)
                }
            }
        }
        SoundEngine.laser()
        shake(if (evolved) 0.16f else 0.08f)
    }

    private fun updateProjectiles(dt: Float) {
        for (i in 0 until MAX_PROJ) {
            if (!pActive[i]) continue
            pLife[i] -= dt
            if (pLife[i] <= 0f) {
                pActive[i] = false
                continue
            }

            if (pType[i] == 0) {
                // Homing steering
                var t = pTarget[i]
                if (t < 0 || t >= MAX_ENEMIES || !eActive[t]) {
                    t = findNearestEnemy(px[i], pz[i], 18f * 18f, excludeVisited = false)
                    pTarget[i] = t
                }
                if (t >= 0) {
                    val dx = ex[t] - px[i]
                    val dz = ez[t] - pz[i]
                    val dist = hypot(dx, dz).coerceAtLeast(0.01f)
                    val curSpd = hypot(pvx[i], pvz[i]).coerceAtLeast(10f)
                    val turn = (dt * 9.5f).coerceAtMost(1f)
                    pvx[i] += ((dx / dist) * curSpd - pvx[i]) * turn
                    pvz[i] += ((dz / dist) * curSpd - pvz[i]) * turn
                }
            }

            px[i] += pvx[i] * dt
            pz[i] += pvz[i] * dt

            // Collision with enemies
            for (k in 0 until MAX_ENEMIES) {
                if (!eActive[k]) continue
                val hitR = eRadius[k] + 0.55f
                val dx = ex[k] - px[i]
                val dz = ez[k] - pz[i]
                if (dx * dx + dz * dz <= hitR * hitR) {
                    pActive[i] = false
                    val splashR = if (pEvolved[i]) 4.2f else 2.6f
                    val splashR2 = splashR * splashR
                    val baseDmg = pDmg[i].toFloat()
                    for (m in 0 until MAX_ENEMIES) {
                        if (!eActive[m]) continue
                        val sx = ex[m] - px[i]
                        val sz = ez[m] - pz[i]
                        if (sx * sx + sz * sz <= splashR2) {
                            damageEnemy(m, baseDmg, pCrit[i] && m == k, sx, sz, 5.2f)
                        }
                    }
                    particles.burst(px[i], 0.9f, pz[i], if (pEvolved[i]) 0xFFFF5400.toInt() else 0xFFFFBE0B.toInt(), 10, 8f, 0.22f)
                    SoundEngine.explode()
                    if (pEvolved[i]) shake(0.12f)
                    break
                }
            }
        }
    }

    private fun updateEnemies(dt: Float) {
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            if (eFlash[i] > 0f) eFlash[i] = (eFlash[i] - dt).coerceAtLeast(0f)
            if (eChill[i] > 0f) eChill[i] = (eChill[i] - dt).coerceAtLeast(0f)
            if (eBladeCd[i] > 0f) eBladeCd[i] = (eBladeCd[i] - dt).coerceAtLeast(0f)

            val dx = heroX - ex[i]
            val dz = heroZ - ez[i]
            val dist = hypot(dx, dz).coerceAtLeast(0.001f)
            val chillMult = if (eChill[i] > 0f) 0.45f else 1f
            var spd = eSpeed[i] * chillMult

            // Charger weave
            var dirX = dx / dist
            var dirZ = dz / dist
            if (eType[i] == 1) {
                ePhase[i] += dt * 4.2f
                val weave = sin(ePhase[i]) * 0.42f
                val wx = -dirZ * weave
                val wz = dirX * weave
                dirX += wx; dirZ += wz
            }

            evx[i] = evx[i] * (1f - (dt * 8f).coerceAtMost(1f)) + dirX * spd * (dt * 8f).coerceAtMost(1f)
            evz[i] = evz[i] * (1f - (dt * 8f).coerceAtMost(1f)) + dirZ * spd * (dt * 8f).coerceAtMost(1f)
            ex[i] = (ex[i] + evx[i] * dt).coerceIn(-ARENA_HALF + 0.8f, ARENA_HALF - 0.8f)
            ez[i] = (ez[i] + evz[i] * dt).coerceIn(-ARENA_HALF + 0.8f, ARENA_HALF - 0.8f)

            // Soft separation from neighbors so hordes swarm smoothly instead of stacking identically
            for (j in i + 1 until MAX_ENEMIES) {
                if (!eActive[j]) continue
                val sx = ex[i] - ex[j]
                val sz = ez[i] - ez[j]
                val minDist = (eRadius[i] + eRadius[j]) * 0.72f
                val d2 = sx * sx + sz * sz
                if (d2 in 0.0001f..(minDist * minDist)) {
                    val d = sqrt(d2)
                    val push = (minDist - d) * 0.35f
                    val nx = sx / d
                    val nz = sz / d
                    ex[i] += nx * push; ez[i] += nz * push
                    ex[j] -= nx * push; ez[j] -= nz * push
                }
            }

            // Hero collision
            val hitDist = eRadius[i] + 0.62f
            if (dist < hitDist && heroInvuln <= 0f) {
                heroInvuln = 0.75f
                heroHurtFlash = 0.25f
                // Knockback hero slightly away from enemy
                heroVx -= dirX * 9f
                heroVz -= dirZ * 9f

                // Armor mitigation check (passive + garage)
                val armorRoll = (ownedLevels[UP_ARMOR] * 0.08f + Progression.getUpgradeLevel(GARAGE_ARMOR) * 0.05f).coerceAtMost(0.45f)
                val blocked = eType[i] != 4 && Random.nextFloat() < armorRoll
                if (blocked) {
                    spawnWorldText(heroX, 1.9f, heroZ, "ARMOR!", 0xFF2EB872.toInt(), 1.05f, 0.75f)
                    SoundEngine.clink()
                } else {
                    heroHp--
                    hitStop.trigger(0.035f)
                    shake(0.65f)
                    SoundEngine.hit()
                    SoundEngine.haptic(app, heavy = true)
                    particles.burst(heroX, 1.0f, heroZ, 0xFFFF006E.toInt(), 14, 7f, 0.24f)
                    spawnWorldText(heroX, 1.9f, heroZ, "-1 HP", 0xFFFF4D6D.toInt(), 1.1f, 0.8f)
                    if (heroHp <= 0) {
                        endGame(won = false)
                        return
                    }
                }
            }
        }
    }

    private fun damageEnemy(i: Int, rawDmg: Float, isCrit: Boolean, pushX: Float, pushZ: Float, knockForce: Float) {
        if (!eActive[i]) return
        val dmg = (if (isCrit) rawDmg * 1.85f else rawDmg).toInt().coerceAtLeast(1)
        ehp[i] -= dmg
        eFlash[i] = 0.11f

        val pLen = hypot(pushX, pushZ).coerceAtLeast(0.01f)
        val kbMult = if (eType[i] == 4) 0.15f else 1f
        evx[i] += (pushX / pLen) * knockForce * kbMult
        evz[i] += (pushZ / pLen) * knockForce * kbMult

        if (isCrit) {
            spawnWorldText(ex[i], 1.5f, ez[i], "CRIT!", 0xFFFFD166.toInt(), 1.15f, 0.72f)
        }

        if (ehp[i] <= 0) {
            killEnemy(i)
        }
    }

    private fun killEnemy(i: Int) {
        val type = eType[i]
        val kx = ex[i]
        val kz = ez[i]
        eActive[i] = false
        kills++

        val col = when (type) {
            4 -> 0xFFFF006E.toInt()
            3 -> 0xFFFFBE0B.toInt()
            2 -> 0xFFFF595E.toInt()
            1 -> 0xFFF77F00.toInt()
            else -> 0xFF9B5DE5.toInt()
        }
        particles.burst(kx, 0.9f, kz, col, if (type == 4) 36 else 10, if (type == 4) 12f else 6.5f, if (type == 4) 0.34f else 0.20f)

        // Drop XP gem
        val gKindVal = when (type) {
            4 -> 2
            3, 2 -> 1
            else -> 0
        }
        val gXp = when (type) {
            4 -> 18
            3 -> 5
            2 -> 3
            else -> 1
        }
        spawnGem(kx, kz, gXp, gKindVal)

        if (type == 4) {
            if (activeBossSlot == i) activeBossSlot = -1
            bossesKilled++
            hitStop.trigger(0.055f)
            shake(0.85f)
            SoundEngine.explode()
            SoundEngine.perfect(8)
            SoundEngine.haptic(app, heavy = true)
            spawnWorldText(kx, 2.2f, kz, "BOSS SLAIN!", 0xFFFFD166.toInt(), 1.5f, 1.3f)

            // If 10:00 Omega Overlord was slain, celebrate victory + keep endless mode or reward!
            if (milestoneIdx >= 3 && !runWon) {
                runWon = true
                bannerText = "★ OMEGA CLEARED · ENDLESS MODE!"
                bannerColor = 0xFF2EB872.toInt()
                bannerTimer = 2.6f
            }
        }
    }

    private fun spawnGem(x: Float, z: Float, xpVal: Int, kind: Int) {
        val slot = gActive.indexOfFirst { !it }
        if (slot < 0) return
        gActive[slot] = true
        gx[slot] = x
        gz[slot] = z
        gVal[slot] = xpVal
        gKind[slot] = kind
        gBob[slot] = Random.nextFloat() * 6.28f
    }

    private fun updateGems(dt: Float) {
        val magR = magnetRadius()
        val magR2 = magR * magR
        for (i in 0 until MAX_GEMS) {
            if (!gActive[i]) continue
            gBob[i] += dt * 4.5f
            val dx = heroX - gx[i]
            val dz = heroZ - gz[i]
            val d2 = dx * dx + dz * dz
            if (d2 < magR2) {
                val d = sqrt(d2).coerceAtLeast(0.001f)
                val pullSpd = 12f + (1f - d / magR) * 18f
                gx[i] += (dx / d) * pullSpd * dt
                gz[i] += (dz / d) * pullSpd * dt
            }
            if (d2 < 1.15f * 1.15f) {
                gActive[i] = false
                val gained = max(1, (gVal[i] * Progression.xpMult).toInt())
                heroXp += gained
                SoundEngine.coin(heroLevel % 10)
                if (xpTextCd <= 0f) {
                    xpTextCd = 0.22f
                    spawnWorldText(heroX, 1.6f, heroZ, "+XP", 0xFF00F5D4.toInt(), 0.90f, 0.55f)
                }
                if (heroXp >= xpToNext) {
                    heroXp -= xpToNext
                    triggerLevelUpDraft()
                    return
                }
            }
        }
    }

    private fun spawnArc(x0: Float, z0: Float, x1: Float, z1: Float, col: Int) {
        val slot = arcActive.indexOfFirst { !it }
        if (slot < 0) return
        arcActive[slot] = true
        arcX0[slot] = x0; arcZ0[slot] = z0
        arcX1[slot] = x1; arcZ1[slot] = z1
        arcLife[slot] = 0.18f
        arcMaxLife[slot] = 0.18f
        arcColor[slot] = col
    }

    private fun updateEffects(dt: Float) {
        for (i in 0 until MAX_ARCS) {
            if (!arcActive[i]) continue
            arcLife[i] -= dt
            if (arcLife[i] <= 0f) arcActive[i] = false
        }
        for (i in 0 until MAX_NOVAS) {
            if (!novaActive[i]) continue
            novaLife[i] -= dt
            if (novaLife[i] <= 0f) {
                novaActive[i] = false
            } else {
                val p = 1f - (novaLife[i] / novaMaxLife[i])
                novaRad[i] = 0.6f + (novaMaxRad[i] - 0.6f) * p
            }
        }
        for (i in 0 until MAX_BEAMS) {
            if (!beamActive[i]) continue
            beamLife[i] -= dt
            if (beamLife[i] <= 0f) beamActive[i] = false
        }
    }

    // ---- 3D Rendering (Zero Allocations) ----

    private fun drawArena(shader: Shader3D, box: Mesh3D, ring: Mesh3D) {
        val texGrid = textureId(SurfaceTextures.TEX_NEON_GRID)
        val texMetal = textureId(SurfaceTextures.TEX_METAL)

        // Textured cyber-grid floor
        mat.draw(
            shader, box,
            0f, -0.52f, 0f,
            ARENA_HALF * 2f + 2f, 1f, ARENA_HALF * 2f + 2f,
            tintHex = 0xFF7AE8FF.toInt(),
            emissive = 0.18f,
            texId = texGrid,
            uvScale = 14f
        )

        // Central metal reactor platform
        mat.draw(
            shader, box,
            0f, -0.44f, 0f,
            11f, 1f, 11f,
            tintHex = 0xFF3E4C7A.toInt(),
            emissive = 0.08f,
            texId = texMetal,
            uvScale = 3f
        )
        mat.draw(shader, ring, 0f, 0.08f, 0f, 5.4f, 1f, 5.4f, rotX = 90f, tintHex = 0xFF8338EC.toInt(), emissive = 0.65f)

        // Metal perimeter walls & neon edge rails
        val wallPos = ARENA_HALF + 0.8f
        val wallLen = ARENA_HALF * 2f + 2.4f
        mat.draw(shader, box, 0f, 0.7f, -wallPos, wallLen, 1.8f, 1.2f, tintHex = 0xFF2B3554.toInt(), texId = texMetal, uvScale = 6f)
        mat.draw(shader, box, 0f, 0.7f, wallPos, wallLen, 1.8f, 1.2f, tintHex = 0xFF2B3554.toInt(), texId = texMetal, uvScale = 6f)
        mat.draw(shader, box, -wallPos, 0.7f, 0f, 1.2f, 1.8f, wallLen, tintHex = 0xFF2B3554.toInt(), texId = texMetal, uvScale = 6f)
        mat.draw(shader, box, wallPos, 0.7f, 0f, 1.2f, 1.8f, wallLen, tintHex = 0xFF2B3554.toInt(), texId = texMetal, uvScale = 6f)

        // Glowing neon top strips
        mat.draw(shader, box, 0f, 1.65f, -wallPos, wallLen, 0.16f, 0.4f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.9f)
        mat.draw(shader, box, 0f, 1.65f, wallPos, wallLen, 0.16f, 0.4f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.9f)
        mat.draw(shader, box, -wallPos, 1.65f, 0f, 0.4f, 0.16f, wallLen, tintHex = 0xFFFF006E.toInt(), emissive = 0.9f)
        mat.draw(shader, box, wallPos, 1.65f, 0f, 0.4f, 0.16f, wallLen, tintHex = 0xFFFF006E.toInt(), emissive = 0.9f)

        // 4 corner monolith pylons for clear spatial orientation
        val pOff = ARENA_HALF - 3.5f
        for (sx in -1..1 step 2) {
            for (sz in -1..1 step 2) {
                val pxPos = sx * pOff
                val pzPos = sz * pOff
                mat.draw(shader, box, pxPos, 2.2f, pzPos, 1.6f, 4.4f, 1.6f, tintHex = 0xFF344168.toInt(), texId = texMetal, uvScale = 2f)
                mat.draw(shader, box, pxPos, 4.55f, pzPos, 1.85f, 0.35f, 1.85f, tintHex = 0xFF8338EC.toInt(), emissive = 0.9f)
            }
        }
    }

    private fun drawHero(shader: Shader3D, hero: Mesh3D, ring: Mesh3D) {
        val sMesh = shadowMesh
        if (sMesh != null) {
            mat.drawContactShadow(shader, sMesh, heroX, 0f, heroZ, radius = 1.15f, alpha = 0.52f)
        }
        val moving = heroVx * heroVx + heroVz * heroVz > 0.3f
        val bob = if (moving) abs(sin(elapsedTime * 12f)) * 0.16f else sin(elapsedTime * 3f) * 0.05f
        val isFlash = heroHurtFlash > 0f || (heroInvuln > 0f && ((elapsedTime * 18f).toInt() and 1) == 0)
        val tint = if (isFlash) 0xFFFFFFFF.toInt() else 0xFFEAF4FF.toInt()
        val em = if (isFlash) 0.95f else 0.15f

        mat.draw(
            shader, hero,
            heroX, bob, heroZ,
            1f, 1f, 1f,
            rotY = heroYaw, rotZ = heroRoll,
            tintHex = tint, emissive = em
        )

        // Subtle magnet/nova ground indicator ring around hero
        if (gameState == STATE_PLAYING) {
            val pulse = 1.0f + sin(elapsedTime * 4f) * 0.06f
            mat.draw(shader, ring, heroX, 0.08f, heroZ, 1.15f * pulse, 1f, 1.15f * pulse, rotX = 90f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.6f)
        }
    }

    private fun drawEnemies(shader: Shader3D, box: Mesh3D, sphere: Mesh3D, boss: Mesh3D) {
        val sMesh = shadowMesh
        val texMetal = textureId(SurfaceTextures.TEX_METAL)

        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            val rad = eRadius[i]
            if (sMesh != null) {
                mat.drawContactShadow(shader, sMesh, ex[i], 0f, ez[i], radius = rad * 1.18f, alpha = 0.45f)
            }

            val flash = eFlash[i] > 0f
            val chilled = eChill[i] > 0f
            val bob = abs(sin(elapsedTime * 6f + i)) * 0.20f

            if (eType[i] == 4) {
                // Mega Boss
                val bossYaw = Math.toDegrees(atan2((heroX - ex[i]).toDouble(), (heroZ - ez[i]).toDouble())).toFloat()
                val tint = when {
                    flash -> 0xFFFFFFFF.toInt()
                    chilled -> 0xFF80ED99.toInt()
                    milestoneIdx >= 3 -> 0xFFFF2A5F.toInt()
                    milestoneIdx == 2 -> 0xFF9B5DE5.toInt()
                    else -> 0xFFFFBE0B.toInt()
                }
                mat.draw(
                    shader, boss,
                    ex[i], bob * 0.6f, ez[i],
                    1.25f, 1.25f, 1.25f,
                    rotY = bossYaw,
                    tintHex = tint,
                    emissive = if (flash) 0.95f else 0.25f,
                    texId = if (flash) 0 else texMetal,
                    uvScale = 2f
                )
            } else {
                val sc = when (eType[i]) {
                    3 -> 1.55f
                    2 -> 1.35f
                    1 -> 0.95f
                    else -> 0.80f
                }
                val baseCol = when (eType[i]) {
                    3 -> 0xFFFFBE0B.toInt()
                    2 -> 0xFFFF595E.toInt()
                    1 -> 0xFFF77F00.toInt()
                    else -> 0xFF9B5DE5.toInt()
                }
                val col = when {
                    flash -> 0xFFFFFFFF.toInt()
                    chilled -> 0xFF72EFDD.toInt()
                    else -> baseCol
                }
                val em = if (flash) 0.95f else 0.22f
                val spin = elapsedTime * (if (eType[i] == 0) 140f else 65f) + i * 25f
                mat.draw(
                    shader, box,
                    ex[i], sc * 0.52f + bob, ez[i],
                    sc, sc, sc,
                    rotY = spin,
                    tintHex = col, emissive = em, gridMode = 2f
                )
                // Glowing eyes
                mat.draw(
                    shader, sphere,
                    ex[i], sc * 0.72f + bob, ez[i] + sc * 0.32f,
                    sc * 0.34f, sc * 0.22f, sc * 0.22f,
                    tintHex = if (flash) 0xFFFFFFFF.toInt() else 0xFFFFF3B0.toInt(),
                    emissive = 1.0f
                )
            }
        }
    }

    private fun drawGems(shader: Shader3D, gem: Mesh3D) {
        val sMesh = shadowMesh
        for (i in 0 until MAX_GEMS) {
            if (!gActive[i]) continue
            if (sMesh != null) {
                mat.drawContactShadow(shader, sMesh, gx[i], 0f, gz[i], radius = 0.42f, alpha = 0.35f)
            }
            val col = when (gKind[i]) {
                2 -> 0xFFFF006E.toInt()
                1 -> 0xFFFFD166.toInt()
                else -> 0xFF00F5D4.toInt()
            }
            val sc = when (gKind[i]) {
                2 -> 1.45f
                1 -> 1.05f
                else -> 0.80f
            }
            mat.draw(
                shader, gem,
                gx[i], 0.55f + sin(gBob[i]) * 0.14f, gz[i],
                sc, sc, sc,
                rotY = elapsedTime * 150f + i * 18f,
                tintHex = col, emissive = 0.85f
            )
        }
    }

    private fun drawWeapons(shader: Shader3D, box: Mesh3D, blade: Mesh3D, ring: Mesh3D) {
        // 1. Orbiting Plasma Blades
        val bladeLvl = ownedLevels[UP_BLADES]
        if (bladeLvl > 0) {
            val evolved = bladeLvl >= EVOLVED_LEVEL
            val count = if (evolved) 8 else (bladeLvl + 1)
            val radius = if (evolved) 4.0f else (2.6f + bladeLvl * 0.22f)
            val col = if (evolved) 0xFFFF006E.toInt() else 0xFF00F5D4.toInt()
            for (b in 0 until count) {
                val deg = bladeOrbitDeg + b * (360f / count)
                val rad = Math.toRadians(deg.toDouble()).toFloat()
                val ringR = if (evolved && b % 2 == 1) radius * 0.68f else radius
                val bx = heroX + cos(rad) * ringR
                val bz = heroZ + sin(rad) * ringR
                mat.draw(
                    shader, blade,
                    bx, 0.90f, bz,
                    1.05f, 1.05f, 1.05f,
                    rotY = -deg,
                    tintHex = col, emissive = 0.95f
                )
            }
        }

        // 2. Homing Missiles
        for (i in 0 until MAX_PROJ) {
            if (!pActive[i]) continue
            val yaw = Math.toDegrees(atan2(pvx[i].toDouble(), pvz[i].toDouble())).toFloat()
            val col = if (pEvolved[i]) 0xFFFF5400.toInt() else 0xFFFFBE0B.toInt()
            mat.draw(
                shader, box,
                px[i], py[i], pz[i],
                0.28f, 0.28f, 1.05f,
                rotY = yaw,
                tintHex = col, emissive = 0.95f
            )
        }

        // 3. Chain Lightning Arcs (2-segment jagged bolts)
        for (i in 0 until MAX_ARCS) {
            if (!arcActive[i]) continue
            val mx = (arcX0[i] + arcX1[i]) * 0.5f + sin(elapsedTime * 55f + i) * 0.35f
            val mz = (arcZ0[i] + arcZ1[i]) * 0.5f + cos(elapsedTime * 48f + i) * 0.35f
            drawBeamSegment(shader, box, arcX0[i], arcZ0[i], mx, mz, 0.16f, arcColor[i])
            drawBeamSegment(shader, box, mx, mz, arcX1[i], arcZ1[i], 0.16f, arcColor[i])
        }

        // 4. Frost Nova Expanding Rings
        for (i in 0 until MAX_NOVAS) {
            if (!novaActive[i]) continue
            val col = if (novaEvolved[i]) 0xFF00BBF9.toInt() else 0xFF90E0EF.toInt()
            val r = novaRad[i]
            mat.draw(
                shader, ring,
                novaX[i], 0.28f, novaZ[i],
                r, 1f, r,
                rotX = 90f,
                tintHex = col, emissive = 0.95f
            )
        }

        // 5. Piercing Railgun Beams
        for (i in 0 until MAX_BEAMS) {
            if (!beamActive[i]) continue
            val fade = (beamLife[i] / beamMaxLife[i]).coerceIn(0.15f, 1f)
            mat.draw(
                shader, box,
                beamX[i], 0.95f, beamZ[i],
                0.28f * fade + 0.08f, 0.22f * fade + 0.06f, beamLen[i],
                rotY = beamAngle[i],
                tintHex = beamColor[i], emissive = 1.0f
            )
        }
    }

    private fun drawBeamSegment(
        shader: Shader3D, box: Mesh3D,
        x0: Float, z0: Float, x1: Float, z1: Float,
        thickness: Float, color: Int
    ) {
        val dx = x1 - x0
        val dz = z1 - z0
        val len = hypot(dx, dz).coerceAtLeast(0.05f)
        val yaw = Math.toDegrees(atan2(dx.toDouble(), dz.toDouble())).toFloat()
        mat.draw(
            shader, box,
            (x0 + x1) * 0.5f, 1.05f, (z0 + z1) * 0.5f,
            thickness, thickness, len,
            rotY = yaw,
            tintHex = color, emissive = 1.0f
        )
    }

    // ---- Galaxy Fold Responsive Layout ----

    override fun layout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        lastDrawWidth = w
        lastDrawHeight = h
        isNarrowLayout = w < h * 0.95f || w < Ui.dp(500f)

        val pad = Ui.dp(14f)
        backBtn.rect.set(pad, pad, pad + Ui.dp(44f), pad + Ui.dp(44f))
        backBtn.textSize = Ui.dp(26f)

        pauseBtn.rect.set(w - pad - Ui.dp(44f), pad, w - pad, pad + Ui.dp(44f))
        pauseBtn.textSize = Ui.dp(16f)

        // Adaptive joystick metrics for Galaxy Fold narrow cover vs wide unfolded
        joyMaxRadius = minOf(w, h) * (if (isNarrowLayout) 0.14f else 0.11f)
        joyMaxRadius = joyMaxRadius.coerceIn(Ui.dp(46f), Ui.dp(74f))
        joyDeadzone = joyMaxRadius * (if (isNarrowLayout) 0.16f else 0.13f)

        // HUD XP Bar & Boss Bar
        val topBarL = backBtn.rect.right + Ui.dp(10f)
        val topBarR = pauseBtn.rect.left - Ui.dp(10f)
        xpBarBgRect.set(topBarL, pad + Ui.dp(34f), topBarR, pad + Ui.dp(44f))
        bossBarBgRect.set(
            maxOf(topBarL, w * 0.5f - Ui.dp(140f)),
            pad + Ui.dp(82f),
            minOf(topBarR, w * 0.5f + Ui.dp(140f)),
            pad + Ui.dp(96f)
        )

        // Menu Layout (Coin Garage + Diff + Play) — safe across narrow 21:9 Fold cover, wide unfolded & short landscape
        menuTitleY = maxOf(Ui.dp(36f), if (isNarrowLayout) h * 0.11f else h * 0.09f)
        menuBestY = menuTitleY + Ui.dp(30f)

        val panelW = minOf(w * 0.92f, Ui.dp(520f))
        val panelL = (w - panelW) * 0.5f
        val panelR = panelL + panelW
        val minMenuTop = menuBestY + Ui.dp(52f)
        val menuTop = maxOf(minMenuTop, if (isNarrowLayout) h * 0.24f else h * 0.23f)
        val availH = (h - menuTop - Ui.dp(16f)).coerceAtLeast(Ui.dp(160f))
        val garGap = Ui.dp(8f)

        if (isNarrowLayout) {
            // Vertical stack for 21:9 cover display
            val garH = minOf(Ui.dp(58f), (availH - Ui.dp(150f)) / 3f).coerceAtLeast(Ui.dp(42f))
            val diffH = minOf(Ui.dp(48f), availH * 0.14f).coerceAtLeast(Ui.dp(38f))
            val playH = minOf(Ui.dp(66f), availH * 0.20f).coerceAtLeast(Ui.dp(46f))
            for (i in 0 until 3) {
                val top = menuTop + i * (garH + garGap)
                garageBtns[i].rect.set(panelL + Ui.dp(12f), top, panelR - Ui.dp(12f), top + garH)
                garageBtns[i].textSize = Ui.dp(15f)
            }
            val garBottom = menuTop + 3 * garH + 2 * garGap
            diffBtn.rect.set(panelL + Ui.dp(12f), garBottom + Ui.dp(12f), panelR - Ui.dp(12f), garBottom + Ui.dp(12f) + diffH)
            diffBtn.textSize = Ui.dp(15f)
            playBtn.rect.set(panelL + Ui.dp(12f), diffBtn.rect.bottom + Ui.dp(10f), panelR - Ui.dp(12f), diffBtn.rect.bottom + Ui.dp(10f) + playH)
            playBtn.textSize = Ui.dp(19f)
            menuPanelRect.set(panelL, menuTop - Ui.dp(32f), panelR, playBtn.rect.bottom + Ui.dp(12f))
        } else {
            // Wide unfolded display: 3 garage cards side-by-side
            val garH = minOf(Ui.dp(74f), availH * 0.42f).coerceAtLeast(Ui.dp(52f))
            val row2H = minOf(Ui.dp(66f), availH * 0.36f).coerceAtLeast(Ui.dp(46f))
            val innerW = panelW - Ui.dp(24f) - garGap * 2f
            val cardW = innerW / 3f
            for (i in 0 until 3) {
                val left = panelL + Ui.dp(12f) + i * (cardW + garGap)
                garageBtns[i].rect.set(left, menuTop, left + cardW, menuTop + garH)
                garageBtns[i].textSize = Ui.dp(14.5f)
            }
            val row2Top = menuTop + garH + Ui.dp(14f)
            val diffW = minOf(Ui.dp(168f), (panelW - Ui.dp(32f)) * 0.36f)
            diffBtn.rect.set(panelL + Ui.dp(12f), row2Top, panelL + Ui.dp(12f) + diffW, row2Top + row2H)
            diffBtn.textSize = Ui.dp(15f)
            playBtn.rect.set(diffBtn.rect.right + Ui.dp(10f), row2Top, panelR - Ui.dp(12f), row2Top + row2H)
            playBtn.textSize = Ui.dp(19f)
            menuPanelRect.set(panelL, menuTop - Ui.dp(32f), panelR, playBtn.rect.bottom + Ui.dp(12f))
        }

        // 3-Card Roguelite Draft Overlay Layout (Fold Responsive!)
        if (isNarrowLayout) {
            // Vertical stack on narrow ~21:9 cover screen
            val dW = minOf(w * 0.90f, Ui.dp(380f))
            val dL = (w - dW) * 0.5f
            val cardH = minOf(Ui.dp(92f), (h * 0.54f) / 3f)
            val gap = Ui.dp(12f)
            val startY = maxOf(xpBarBgRect.bottom + Ui.dp(88f), h * 0.25f)
            for (i in 0 until 3) {
                val top = startY + i * (cardH + gap)
                draftCardRects[i].set(dL, top, dL + dW, top + cardH)
                draftBtns[i].rect.set(draftCardRects[i])
                draftBtns[i].textSize = Ui.dp(17f)
            }
            draftPanelRect.set(dL - Ui.dp(12f), startY - Ui.dp(54f), dL + dW + Ui.dp(12f), draftCardRects[2].bottom + Ui.dp(14f))
        } else {
            // Horizontal row on wide unfolded display
            val totalW = minOf(w * 0.90f, Ui.dp(680f))
            val gap = Ui.dp(12f)
            val cardW = (totalW - gap * 2f) / 3f
            val cardH = minOf(Ui.dp(210f), h * 0.48f)
            val startX = (w - totalW) * 0.5f
            val top = maxOf(xpBarBgRect.bottom + Ui.dp(88f), h * 0.28f)
            for (i in 0 until 3) {
                val left = startX + i * (cardW + gap)
                draftCardRects[i].set(left, top, left + cardW, top + cardH)
                draftBtns[i].rect.set(draftCardRects[i])
                draftBtns[i].textSize = Ui.dp(16f)
            }
            draftPanelRect.set(startX - Ui.dp(14f), top - Ui.dp(56f), startX + totalW + Ui.dp(14f), top + cardH + Ui.dp(16f))
        }
        synchronized(draftLock) {
            if (gameState == STATE_DRAFT) preWrapDraftSubtitles()
        }

        // Pause / Game Over card (compact & non-overlapping on short landscape h < 500dp)
        val isShort = h < Ui.dp(500f)
        val cw = minOf(w * 0.84f, Ui.dp(370f))
        val ch = minOf(h - Ui.dp(32f), if (isShort) Ui.dp(276f) else Ui.dp(324f))
        val cardTop = ((h - ch) * 0.5f).coerceAtLeast(Ui.dp(16f))
        cardRect.set((w - cw) * 0.5f, cardTop, (w + cw) * 0.5f, cardTop + ch)
        val bw = minOf(cw - Ui.dp(32f), Ui.dp(290f))
        val btnL = (w - bw) * 0.5f
        val btnR = (w + bw) * 0.5f
        val cardPad = if (isShort) Ui.dp(12f) else Ui.dp(18f)

        // Game Over layout inside cardRect
        val retryH = if (isShort) Ui.dp(42f) else Ui.dp(54f)
        retryBtn.rect.set(btnL, cardRect.bottom - cardPad - retryH, btnR, cardRect.bottom - cardPad)
        retryBtn.textSize = if (isShort) Ui.dp(16f) else Ui.dp(19f)
        val overTextH = (retryBtn.rect.top - cardRect.top - Ui.dp(6f)).coerceAtLeast(Ui.dp(90f))
        overTitleY = cardRect.top + overTextH * 0.21f
        overScoreY = cardRect.top + overTextH * 0.47f
        overSubY = cardRect.top + overTextH * 0.69f
        overBestY = cardRect.top + overTextH * 0.89f
        cardTitleSize = if (isShort) Ui.dp(21f) else Ui.dp(26f)
        cardScoreSize = if (isShort) Ui.dp(18f) else Ui.dp(22f)
        cardSubSize = if (isShort) Ui.dp(11.5f) else Ui.dp(13f)
        cardBestSize = if (isShort) Ui.dp(13.5f) else Ui.dp(15f)

        // Pause layout inside cardRect
        val pBtnH = if (isShort) Ui.dp(40f) else Ui.dp(50f)
        val pGap = if (isShort) Ui.dp(8f) else Ui.dp(12f)
        quitBtn.rect.set(btnL, cardRect.bottom - cardPad - pBtnH, btnR, cardRect.bottom - cardPad)
        quitBtn.textSize = if (isShort) Ui.dp(15f) else Ui.dp(18f)
        resumeBtn.rect.set(btnL, quitBtn.rect.top - pGap - pBtnH, btnR, quitBtn.rect.top - pGap)
        resumeBtn.textSize = if (isShort) Ui.dp(15f) else Ui.dp(18f)
        val pauseTextH = (resumeBtn.rect.top - cardRect.top - Ui.dp(4f)).coerceAtLeast(Ui.dp(56f))
        pauseTitleY = cardRect.top + pauseTextH * 0.36f
        pauseSubY = cardRect.top + pauseTextH * 0.72f
    }

    // ---- 2D HUD & Overlays (Zero Allocations in draw()) ----

    override fun draw(c: Canvas) {
        if (lastDrawWidth != width || lastDrawHeight != height) {
            lastDrawWidth = width
            lastDrawHeight = height
        }

        // Floating world popups (CRIT!, EVOLVED!, +XP)
        synchronized(textLock) {
            floatingText.draw(c, Ui.dp(18f))
        }

        when (gameState) {
            STATE_MENU -> drawMenu(c)
            STATE_PLAYING -> drawHud(c)
            STATE_DRAFT -> {
                drawHud(c)
                drawDraftOverlay(c)
            }
            STATE_PAUSED -> {
                drawHud(c)
                drawPauseOverlay(c)
            }
            STATE_OVER -> drawGameOver(c)
        }
        backBtn.draw(c)
    }

    private fun drawMenu(c: Canvas) {
        Ui.textCenter(c, "HORDE ZERO 3D", width * 0.5f, menuTitleY, Ui.dp(30f))
        Ui.textCenter(c, hudBestText, width * 0.5f, menuBestY, Ui.dp(15f), 0xFFFFD166.toInt())

        Ui.roundRect(c, menuPanelRect, Ui.dp(18f), 0xDD0E1228.toInt())
        borderPaint.color = 0x558338EC
        borderPaint.strokeWidth = Ui.dp(1.5f)
        c.drawRoundRect(menuPanelRect, Ui.dp(18f), Ui.dp(18f), borderPaint)

        Ui.textCenter(
            c,
            "COIN GARAGE LOADOUT",
            menuPanelRect.centerX(),
            menuPanelRect.top + Ui.dp(17f),
            Ui.dp(13f),
            0xFF00F5D4.toInt()
        )
        for (i in 0 until 3) garageBtns[i].draw(c)
        diffBtn.draw(c)
        playBtn.draw(c)
    }

    private fun appendLiteral(pos: Int, s: String): Int {
        var p = pos
        for (i in s.indices) {
            if (p >= hudCharBuf.size) break
            hudCharBuf[p++] = s[i]
        }
        return p
    }

    private fun appendInt(pos: Int, value: Int): Int {
        var p = pos
        var v = value
        if (v < 0) {
            if (p < hudCharBuf.size) hudCharBuf[p++] = '-'
            v = -v
        }
        if (v == 0) {
            if (p < hudCharBuf.size) hudCharBuf[p++] = '0'
            return p
        }
        val start = p
        while (v > 0 && p < hudCharBuf.size) {
            hudCharBuf[p++] = ('0'.code + (v % 10)).toChar()
            v /= 10
        }
        var l = start
        var r = p - 1
        while (l < r) {
            val tmp = hudCharBuf[l]
            hudCharBuf[l] = hudCharBuf[r]
            hudCharBuf[r] = tmp
            l++; r--
        }
        return p
    }

    private fun appendTwoDigits(pos: Int, value: Int): Int {
        var p = pos
        val v = value.coerceIn(0, 99)
        if (p + 1 < hudCharBuf.size) {
            hudCharBuf[p++] = ('0'.code + (v / 10)).toChar()
            hudCharBuf[p++] = ('0'.code + (v % 10)).toChar()
        }
        return p
    }

    private fun drawCenteredChars(c: Canvas, len: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val p = Ui.text
        p.textSize = size
        p.color = color
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        c.drawText(hudCharBuf, 0, len, cx, cy - (fm.ascent + fm.descent) * 0.5f, p)
    }

    private fun drawHud(c: Canvas) {
        pauseBtn.draw(c)

        val cx = width * 0.5f
        val topPad = Ui.dp(14f)
        val totalSec = survClockSec.toInt().coerceAtLeast(0)
        var pos = 0
        pos = appendTwoDigits(pos, totalSec / 60)
        pos = appendLiteral(pos, ":")
        pos = appendTwoDigits(pos, totalSec % 60)
        pos = appendLiteral(pos, "  ·  WAVE ")
        pos = appendInt(pos, wave)
        drawCenteredChars(c, pos, cx, topPad + Ui.dp(12f), Ui.dp(16f), Ui.TEXT)

        // XP Progress bar
        Ui.roundRect(c, xpBarBgRect, Ui.dp(5f), 0x99161B38.toInt())
        val xpFrac = (heroXp.toFloat() / xpToNext.coerceAtLeast(1)).coerceIn(0f, 1f)
        xpBarFillRect.set(
            xpBarBgRect.left,
            xpBarBgRect.top,
            xpBarBgRect.left + xpBarBgRect.width() * xpFrac,
            xpBarBgRect.bottom
        )
        if (xpFrac > 0.01f) {
            Ui.roundRect(c, xpBarFillRect, Ui.dp(5f), 0xFF00F5D4.toInt())
        }

        val liveScore = computeFinalScore()
        score = liveScore
        pos = 0
        pos = appendLiteral(pos, "LV ")
        pos = appendInt(pos, heroLevel)
        pos = appendLiteral(pos, "  ·  ")
        pos = appendInt(pos, kills)
        pos = appendLiteral(pos, " KILLS  ·  ")
        pos = appendInt(pos, liveScore)
        drawCenteredChars(c, pos, cx, xpBarBgRect.bottom + Ui.dp(14f), Ui.dp(12f), Ui.MUTED)

        val clampedHp = heroHp.coerceIn(0, hpHeartCache.size - 1)
        Ui.textCenter(c, hpHeartCache[clampedHp], cx, xpBarBgRect.bottom + Ui.dp(31f), Ui.dp(15f), 0xFFFF5C8A.toInt())

        // Boss HP bar
        val bSlot = activeBossSlot
        if (bSlot in 0 until MAX_ENEMIES && eActive[bSlot]) {
            Ui.roundRect(c, bossBarBgRect, Ui.dp(7f), 0xBB180820.toInt())
            val bFrac = (ehp[bSlot].toFloat() / eMaxHp[bSlot].coerceAtLeast(1)).coerceIn(0f, 1f)
            bossBarFillRect.set(
                bossBarBgRect.left,
                bossBarBgRect.top,
                bossBarBgRect.left + bossBarBgRect.width() * bFrac,
                bossBarBgRect.bottom
            )
            if (bFrac > 0.005f) {
                Ui.roundRect(c, bossBarFillRect, Ui.dp(7f), 0xFFFF006E.toInt())
            }
            val mName = when {
                milestoneIdx >= 3 -> "OMEGA OVERLORD  "
                milestoneIdx == 2 -> "VOID LEVIATHAN  "
                else -> "DREAD GOLIATH  "
            }
            pos = 0
            pos = appendLiteral(pos, mName)
            pos = appendInt(pos, ehp[bSlot].coerceAtLeast(0))
            pos = appendLiteral(pos, "/")
            pos = appendInt(pos, eMaxHp[bSlot])
            drawCenteredChars(c, pos, cx, bossBarBgRect.centerY(), Ui.dp(10f), Ui.TEXT)
        }

        // Owned weapon badges strip at bottom-left
        drawWeaponBadges(c)

        // Milestone / Evolution banner
        if (bannerTimer > 0f) {
            Ui.textCenter(c, bannerText, cx, height * 0.23f, Ui.dp(20f), bannerColor)
        }

        // Floating 1-thumb virtual joystick visual
        if (joyActive && gameState == STATE_PLAYING) {
            joyBasePaint.strokeWidth = Ui.dp(2.5f)
            c.drawCircle(joyOriginX, joyOriginY, joyMaxRadius, joyFillPaint)
            c.drawCircle(joyOriginX, joyOriginY, joyMaxRadius, joyBasePaint)
            c.drawCircle(joyKnobX, joyKnobY, joyMaxRadius * 0.36f, joyKnobPaint)
        }
    }

    private fun drawWeaponBadges(c: Canvas) {
        val badgeW = Ui.dp(56f)
        val badgeH = Ui.dp(22f)
        val gap = Ui.dp(6f)
        var x = Ui.dp(14f)
        val y = height - Ui.dp(34f)
        for (w in 0 until WEAPON_COUNT) {
            val lvl = ownedLevels[w].coerceIn(0, EVOLVED_LEVEL)
            if (lvl <= 0) continue
            weaponBadgeRect.set(x, y, x + badgeW, y + badgeH)
            val bg = if (lvl >= EVOLVED_LEVEL) EVOLVED_COLORS[w] else 0xBB161C38.toInt()
            Ui.roundRect(c, weaponBadgeRect, Ui.dp(6f), bg)
            borderPaint.color = if (lvl >= EVOLVED_LEVEL) 0xFFFFFFFF.toInt() else UPGRADE_COLORS[w]
            borderPaint.strokeWidth = Ui.dp(1.2f)
            c.drawRoundRect(weaponBadgeRect, Ui.dp(6f), Ui.dp(6f), borderPaint)
            Ui.textCenter(c, weaponLabels[w][lvl], weaponBadgeRect.centerX(), weaponBadgeRect.centerY(), Ui.dp(10f), Ui.TEXT)
            x += badgeW + gap
            if (x + badgeW > width - Ui.dp(14f)) break
        }
    }

    private fun drawDraftOverlay(c: Canvas) {
        barPaint.color = 0xAA060814.toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), barPaint)

        Ui.roundRect(c, draftPanelRect, Ui.dp(20f), 0xEE111530.toInt())
        borderPaint.color = 0xAA8338EC.toInt()
        borderPaint.strokeWidth = Ui.dp(2f)
        c.drawRoundRect(draftPanelRect, Ui.dp(20f), Ui.dp(20f), borderPaint)

        Ui.textCenter(c, "LEVEL UP! PICK AN UPGRADE", draftPanelRect.centerX(), draftPanelRect.top + Ui.dp(26f), Ui.dp(18f), 0xFFFFD166.toInt())

        synchronized(draftLock) {
            for (i in 0 until 3) {
                val opt = draftSlots[i] ?: continue
                val r = draftCardRects[i]
                val btn = draftBtns[i]
                val bg = if (opt.isEvolution) 0xFF34124E.toInt() else 0xFF1A2146.toInt()
                Ui.roundRect(c, r, Ui.dp(14f), bg)
                if (btn.pressed) Ui.roundRect(c, r, Ui.dp(14f), 0x33FFFFFF)
                borderPaint.color = opt.color
                borderPaint.strokeWidth = Ui.dp(if (opt.isEvolution) 2.5f else 1.5f)
                c.drawRoundRect(r, Ui.dp(14f), Ui.dp(14f), borderPaint)

                if (isNarrowLayout) {
                    Ui.textCenter(c, opt.title, r.centerX(), r.centerY() - Ui.dp(13f), Ui.dp(17f), opt.color)
                    Ui.textCenter(c, opt.subtitle, r.centerX(), r.centerY() + Ui.dp(13f), Ui.dp(12f), Ui.TEXT, bold = false)
                } else {
                    Ui.textCenter(c, opt.title, r.centerX(), r.top + Ui.dp(40f), Ui.dp(16f), opt.color)
                    val lineCount = draftSubLineCounts[i]
                    val lineStep = Ui.dp(17f)
                    var ly = r.top + Ui.dp(78f)
                    for (li in 0 until lineCount) {
                        Ui.textCenter(c, draftSubLines[i][li], r.centerX(), ly, Ui.dp(12.5f), Ui.TEXT, bold = false)
                        ly += lineStep
                    }
                }
            }
        }
    }

    private fun drawPauseOverlay(c: Canvas) {
        barPaint.color = 0xAA060814.toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), barPaint)
        Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
        Ui.textCenter(c, "PAUSED", cardRect.centerX(), pauseTitleY, cardTitleSize, 0xFF00F5D4.toInt())
        Ui.textCenter(c, hudPauseSubText, cardRect.centerX(), pauseSubY, cardSubSize, Ui.MUTED, bold = false)
        resumeBtn.draw(c)
        quitBtn.draw(c)
    }

    private fun drawGameOver(c: Canvas) {
        barPaint.color = 0x99060814.toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), barPaint)
        Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
        borderPaint.color = if (runWon) 0xFF2EB872.toInt() else 0xFFFF006E.toInt()
        borderPaint.strokeWidth = Ui.dp(2f)
        c.drawRoundRect(cardRect, Ui.dp(18f), Ui.dp(18f), borderPaint)

        Ui.textCenter(
            c,
            if (runWon) "LEGENDARY RUN!" else "OVERRUN!",
            cardRect.centerX(),
            overTitleY,
            cardTitleSize,
            if (runWon) 0xFF2EB872.toInt() else 0xFFFF006E.toInt()
        )
        Ui.textCenter(c, hudOverScoreText, cardRect.centerX(), overScoreY, cardScoreSize)
        Ui.textCenter(c, hudOverSubText, cardRect.centerX(), overSubY, cardSubSize, Ui.MUTED, bold = false)
        Ui.textCenter(c, hudOverBestText, cardRect.centerX(), overBestY, cardBestSize, 0xFFFFD166.toInt())
        retryBtn.draw(c)
    }

    // ---- 1-Thumb Floating Virtual Joystick & Touch ----

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        when (gameState) {
            STATE_MENU -> {
                for (i in 0 until 3) touchSet.items.add(garageBtns[i])
                touchSet.items.add(diffBtn)
                touchSet.items.add(playBtn)
            }
            STATE_PLAYING -> {
                touchSet.items.add(pauseBtn)
            }
            STATE_DRAFT -> {
                for (i in 0 until 3) touchSet.items.add(draftBtns[i])
            }
            STATE_PAUSED -> {
                touchSet.items.add(resumeBtn)
                touchSet.items.add(quitBtn)
            }
            STATE_OVER -> {
                touchSet.items.add(retryBtn)
            }
        }
        if (touchSet.onTouch(e, app)) return true

        if (gameState != STATE_PLAYING) return true

        val action = e.actionMasked
        val actionIdx = e.actionIndex
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (!joyActive) {
                    joyActive = true
                    joyPointerId = e.getPointerId(actionIdx)
                    joyOriginX = e.getX(actionIdx)
                    joyOriginY = e.getY(actionIdx)
                    joyKnobX = joyOriginX
                    joyKnobY = joyOriginY
                    joyNormX = 0f
                    joyNormY = 0f
                    app.invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (joyActive) {
                    val pIdx = e.findPointerIndex(joyPointerId)
                    if (pIdx >= 0) {
                        val dx = e.getX(pIdx) - joyOriginX
                        val dy = e.getY(pIdx) - joyOriginY
                        val dist = hypot(dx, dy)
                        if (dist <= joyDeadzone) {
                            joyKnobX = e.getX(pIdx)
                            joyKnobY = e.getY(pIdx)
                            joyNormX = 0f
                            joyNormY = 0f
                        } else {
                            val clamped = min(dist, joyMaxRadius)
                            val nx = dx / dist
                            val ny = dy / dist
                            joyKnobX = joyOriginX + nx * clamped
                            joyKnobY = joyOriginY + ny * clamped
                            val mag = ((clamped - joyDeadzone) / (joyMaxRadius - joyDeadzone).coerceAtLeast(1f)).coerceIn(0f, 1f)
                            joyNormX = nx * mag
                            joyNormY = ny * mag
                        }
                        app.invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val upId = e.getPointerId(actionIdx)
                if (joyActive && upId == joyPointerId) {
                    joyActive = false
                    joyPointerId = -1
                    joyNormX = 0f
                    joyNormY = 0f
                    app.invalidate()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                joyActive = false
                joyPointerId = -1
                joyNormX = 0f
                joyNormY = 0f
                app.invalidate()
            }
        }
        return true
    }
}
