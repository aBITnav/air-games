// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.flight3d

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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Ace Canyon 3D — Star Fox / Ace Combat inspired 3D jet combat!
 * Features:
 *  - Lock-on homing missiles (hold/sweep reticle across squadrons & dreadnought turrets)
 *  - Barrel-roll dodge (double-tap or ROLL button -> 360° roll + invulnerability + laser deflection)
 *  - Glowing canyon boost rings with CameraRig FOV warp surge
 *  - Enemy fighter squadrons & Giant Airborne Dreadnought bosses (destructible turrets + exposed core)
 *  - Mid-run 3-card Flight Draft & Coin Garage upgrades (Thrusters, Missiles, Armor)
 */
class AirCanyon3DGame(app: AppView, session: Session) : Game3D(app, session) {

    data class AceDraftOption(
        val id: Int,
        val title: String,
        val subtitle: String,
        val color: Int
    )

    companion object {
        val INFO = GameInfo(
            id = "flight3d",
            name = "Ace Canyon 3D",
            tagline = "3D jet combat, lock-on missiles & bosses",
            color = 0xFF4F8CFF.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { app, session -> AirCanyon3DGame(app, session) }

        const val DRAFT_TWIN_BLASTERS = 0
        const val DRAFT_HOMING_CAPACITY = 1
        const val DRAFT_SHIELD_REGEN = 2
        const val DRAFT_TURBO_AFTERBURNER = 3

        const val UPGRADE_THRUSTERS = "ace_thrusters"
        const val UPGRADE_MISSILES = "ace_missiles"
        const val UPGRADE_ARMOR = "ace_armor"
        const val MAX_GARAGE_LEVEL = 5

        private const val STATE_MENU = 0
        private const val STATE_PLAY = 1
        private const val STATE_DRAFT = 2
        private const val STATE_OVER = 3

        private const val RINGS = 8
        private const val PILLARS = 20
        private const val MAX_ENEMIES = 18
        private const val MAX_PBULLETS = 36
        private const val MAX_EBULLETS = 28
        private const val MAX_MISSILES = 16
        private const val BOSS_TURRETS = 4

        private const val TARGET_NONE = 0
        private const val TARGET_ENEMY = 1
        private const val TARGET_TURRET = 2
        private const val TARGET_BOSS_CORE = 3

        private val ALL_DRAFT_OPTIONS = arrayOf(
            AceDraftOption(DRAFT_TWIN_BLASTERS, "TWIN BLASTERS", "+1 laser stream & faster fire", 0xFF00F5D4.toInt()),
            AceDraftOption(DRAFT_HOMING_CAPACITY, "HOMING CAPACITY", "+2 lock slots & faster lock", 0xFFFF9F1C.toInt()),
            AceDraftOption(DRAFT_SHIELD_REGEN, "SHIELD REGEN", "+1 max shield & auto-recharge", 0xFF2EB872.toInt()),
            AceDraftOption(DRAFT_TURBO_AFTERBURNER, "TURBO AFTERBURNER", "+20% speed & faster roll", 0xFFFF5C8A.toInt())
        )

        private val FOX_LABELS = arrayOf(
            "FOX-1!", "FOX-2!", "FOX-3!", "FOX-4!",
            "FOX-5!", "FOX-6!", "FOX-7!", "FOX-8!"
        )
        private val RING_LABELS = arrayOf(
            "RING BOOST!", "BOOST x2!", "BOOST x3!", "BOOST x4!", "HYPER x5!"
        )
        private val ROLL_CD_LABELS = Array(20) { i -> "${i / 10}.${i % 10}s" }
        private val MSL_LOCKED_LABELS = Array(11) { i -> "MSL ($i)" }
        private val MSL_EMPTY_LABELS = Array(11) { m -> "LOCK 0/$m" }
        private val TURRET_STATUS_LABELS = Array(BOSS_TURRETS + 1) { n ->
            if (n == 0) "DREADNOUGHT CORE EXPOSED!" else "DREADNOUGHT · TURRETS $n/$BOSS_TURRETS"
        }
        private val AFTERBURNER_LABELS = Array(16) { n ->
            if (n <= 1) "AFTERBURNER!" else "AFTERBURNER x$n"
        }

        @JvmStatic
        fun upgradeCost(level: Int): Int = 40 + level.coerceIn(0, MAX_GARAGE_LEVEL) * 35

        @JvmStatic
        fun computeLockMultiplier(lockCount: Int, missileUpgradeLevel: Int = 0): Float {
            if (lockCount <= 0) return 1f
            val locks = lockCount.coerceIn(1, 12)
            val lvl = missileUpgradeLevel.coerceIn(0, MAX_GARAGE_LEVEL)
            return (1f + (locks - 1) * 0.35f) * (1f + lvl * 0.10f)
        }

        @JvmStatic
        fun rollAceDraft(seed: Long, wave: Int = 1): List<AceDraftOption> {
            val mixedSeed = seed xor (wave.toLong() * 0x517CC1B727220A95L)
            val rng = Random(mixedSeed)
            val pool = intArrayOf(
                DRAFT_TWIN_BLASTERS,
                DRAFT_HOMING_CAPACITY,
                DRAFT_SHIELD_REGEN,
                DRAFT_TURBO_AFTERBURNER
            )
            for (i in pool.size - 1 downTo 1) {
                val j = rng.nextInt(i + 1)
                val tmp = pool[i]
                pool[i] = pool[j]
                pool[j] = tmp
            }
            return listOf(
                ALL_DRAFT_OPTIONS[pool[0]],
                ALL_DRAFT_OPTIONS[pool[1]],
                ALL_DRAFT_OPTIONS[pool[2]]
            )
        }
    }

    override val skyR = 0.05f
    override val skyG = 0.09f
    override val skyB = 0.22f
    override val fogDensity = 0.0115f
    override val musicMood = SoundEngine.Mood.ACTION

    // 3D meshes
    private var jetMesh: Mesh3D? = null
    private var enemyJetMesh: Mesh3D? = null
    private var ringMesh: Mesh3D? = null
    private var boxMesh: Mesh3D? = null
    private var sphereMesh: Mesh3D? = null
    private var missileMesh: Mesh3D? = null
    private var dreadMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("flight3d_best", 0)
    @Volatile private var state = STATE_MENU
    @Volatile private var score = 0
    @Volatile private var wave = 1
    @Volatile private var ringsCleared = 0
    @Volatile private var ringStreak = 0
    @Volatile private var bossesDefeated = 0
    @Volatile private var hp = 5
    @Volatile private var maxHp = 5
    @Volatile private var speed = 28f
    @Volatile private var lockCount = 0
    @Volatile private var maxLocks = 4
    @Volatile private var rollCd = 0f
    @Volatile private var rollTimer = 0f
    @Volatile private var boostTimer = 0f

    // Player jet kinematics & state
    private var jx = 0f
    private var jy = 0f
    private var tx = 0f
    private var ty = 0f
    private var roll = 0f
    private var pitch = 0f
    private var rollDir = 1f
    private var invulnTimer = 0f
    private var shieldRegenTimer = 0f
    private var fireCd = 0f
    private var enginePulseTimer = 0f
    private var fingerDown = false
    private var fingerHoldTime = 0f
    private var fullLockAutoTimer = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTapMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var lastHud = 0L
    private var runStartMs = 0L
    private var resultRecorded = false
    private var hasPlayedOnce = false
    @Volatile private var finishingRun = false
    private var worldTime = 0f
    private val combatLock = Any()

    // Upgrades & mid-run draft state
    private var thrusterLvl = 0
    private var missileLvl = 0
    private var armorLvl = 0
    private var draftBlasterLvl = 0
    private var draftHomingLvl = 0
    private var draftRegenLvl = 0
    private var draftTurboLvl = 0
    private var draftSeed = 1337L
    private val draftSlotIds = IntArray(3)
    private var waveSquadronsRemaining = 0
    private var squadSpawnTimer = 0f
    private var pendingDraftAfterClear = false
    private var waveBannerTimer = 0f
    @Volatile private var waveBannerText = "WAVE 1"

    // Screen-projected reticle coordinates (0..1 normalized)
    @Volatile private var aimScrX = 0.5f
    @Volatile private var aimScrY = 0.45f
    @Volatile private var aimOnScr = true

    // Glowing Canyon Rings
    private val ringX = FloatArray(RINGS)
    private val ringY = FloatArray(RINGS)
    private val ringZ = FloatArray(RINGS)
    private val ringHit = BooleanArray(RINGS)

    // Canyon Pillars
    private val pilX = FloatArray(PILLARS)
    private val pilZ = FloatArray(PILLARS)
    private val pilH = FloatArray(PILLARS)
    private val pilW = FloatArray(PILLARS)

    // Enemy Fighter Squadrons
    private val eActive = BooleanArray(MAX_ENEMIES)
    private val ex = FloatArray(MAX_ENEMIES)
    private val ey = FloatArray(MAX_ENEMIES)
    private val ez = FloatArray(MAX_ENEMIES)
    private val evx = FloatArray(MAX_ENEMIES)
    private val evy = FloatArray(MAX_ENEMIES)
    private val eTargetZ = FloatArray(MAX_ENEMIES)
    private val eHp = IntArray(MAX_ENEMIES)
    private val eMaxHp = IntArray(MAX_ENEMIES)
    private val ePhase = FloatArray(MAX_ENEMIES)
    private val eFireCd = FloatArray(MAX_ENEMIES)
    private val eDiving = BooleanArray(MAX_ENEMIES)
    private val eSquadId = IntArray(MAX_ENEMIES)
    private val eLocked = BooleanArray(MAX_ENEMIES)
    private val eLockProg = FloatArray(MAX_ENEMIES)
    private val eScrX = FloatArray(MAX_ENEMIES)
    private val eScrY = FloatArray(MAX_ENEMIES)
    private val eOnScr = BooleanArray(MAX_ENEMIES)
    private var nextSquadId = 1

    // Dreadnought Boss & Destructible Turrets
    @Volatile private var bossActive = false
    private var bossTier = 1
    private var bossX = 0f
    private var bossY = 0.5f
    private var bossZ = -95f
    @Volatile private var bossCoreHp = 0
    @Volatile private var bossCoreMaxHp = 1
    private var bossCoreLocked = false
    private var bossCoreLockProg = 0f
    private var bossCoreScrX = 0.5f
    private var bossCoreScrY = 0.35f
    private var bossCoreOnScr = false

    private val btAlive = BooleanArray(BOSS_TURRETS)
    private val btOffX = floatArrayOf(-4.8f, 4.8f, -1.8f, 1.8f)
    private val btOffY = floatArrayOf(-0.3f, -0.3f, 1.55f, -1.45f)
    private val btOffZ = floatArrayOf(1.4f, 1.4f, -0.6f, 0.8f)
    private val btHp = IntArray(BOSS_TURRETS)
    private val btMaxHp = IntArray(BOSS_TURRETS)
    private val btFireCd = FloatArray(BOSS_TURRETS)
    private val btLocked = BooleanArray(BOSS_TURRETS)
    private val btLockProg = FloatArray(BOSS_TURRETS)
    private val btScrX = FloatArray(BOSS_TURRETS)
    private val btScrY = FloatArray(BOSS_TURRETS)
    private val btOnScr = BooleanArray(BOSS_TURRETS)
    @Volatile private var bossTurretsAliveCount = 0

    // Player Laser Bolts
    private val pbActive = BooleanArray(MAX_PBULLETS)
    private val pbx = FloatArray(MAX_PBULLETS)
    private val pby = FloatArray(MAX_PBULLETS)
    private val pbz = FloatArray(MAX_PBULLETS)
    private val pbvx = FloatArray(MAX_PBULLETS)
    private val pbvy = FloatArray(MAX_PBULLETS)
    private val pbvz = FloatArray(MAX_PBULLETS)

    // Enemy Plasma Bolts
    private val ebActive = BooleanArray(MAX_EBULLETS)
    private val ebx = FloatArray(MAX_EBULLETS)
    private val eby = FloatArray(MAX_EBULLETS)
    private val ebz = FloatArray(MAX_EBULLETS)
    private val ebvx = FloatArray(MAX_EBULLETS)
    private val ebvy = FloatArray(MAX_EBULLETS)
    private val ebvz = FloatArray(MAX_EBULLETS)

    // Lock-On Homing Missiles
    private val mActive = BooleanArray(MAX_MISSILES)
    private val mx = FloatArray(MAX_MISSILES)
    private val my = FloatArray(MAX_MISSILES)
    private val mz = FloatArray(MAX_MISSILES)
    private val mvx = FloatArray(MAX_MISSILES)
    private val mvy = FloatArray(MAX_MISSILES)
    private val mvz = FloatArray(MAX_MISSILES)
    private val mTargetType = IntArray(MAX_MISSILES)
    private val mTargetIdx = IntArray(MAX_MISSILES)
    private val mSalvoSize = IntArray(MAX_MISSILES)
    private val mLife = FloatArray(MAX_MISSILES)
    private val mExhaustCd = FloatArray(MAX_MISSILES)

    // Floating combat popups (zero-alloc draw)
    private val floatingText = FloatingTextPool(28)

    // Pre-allocated HUD Paints, RectFs & zero-alloc CharArray buffers
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hudFontMetrics = Paint.FontMetrics()
    private val hudChars = CharArray(64)
    private val cardRect = RectF()
    private val draftPanelRect = RectF()
    private val barBgRect = RectF()
    private val barFgRect = RectF()
    private val bossBarBgRect = RectF()
    private val bossBarFgRect = RectF()

    // Cached HUD strings (updated only on state/value transitions, never inside draw())
    @Volatile private var hudMenuBestCoins = "BEST 0  ·  🪙 100"
    @Volatile private var hudOverScore = "SCORE: 0"
    @Volatile private var hudOverDetails = "WAVE 1  ·  RINGS 0  ·  BOSSES 0"
    @Volatile private var hudOverBest = "BEST: 0  ·  🪙 100"

    // Buttons
    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val diffBtn = Button("NORMAL", Ui.ACCENT) { cycleDifficulty() }
    private val playBtn = Button("LAUNCH 3D", 0xFF4F8CFF.toInt(), "Drag to aim & lock · Double-tap to roll") { startGame() }
    private val upgThrusterBtn = Button("THRUSTERS", Ui.CARD2) { buyGarageUpgrade(UPGRADE_THRUSTERS) }
    private val upgMissileBtn = Button("MISSILES", Ui.CARD2) { buyGarageUpgrade(UPGRADE_MISSILES) }
    private val upgArmorBtn = Button("ARMOR", Ui.CARD2) { buyGarageUpgrade(UPGRADE_ARMOR) }
    private val rollBtn = Button("ROLL", 0xFF00B4D8.toInt()) { triggerBarrelRoll() }
    private val missileBtn = Button("MSL", 0xFFFF9F1C.toInt()) { launchLockedMissiles() }
    private val draftBtn0 = Button("UPGRADE 1", Ui.ACCENT) { selectDraftCard(0) }
    private val draftBtn1 = Button("UPGRADE 2", Ui.ACCENT) { selectDraftCard(1) }
    private val draftBtn2 = Button("UPGRADE 3", Ui.ACCENT) { selectDraftCard(2) }
    private val retryBtn = Button("FLY AGAIN", 0xFF4F8CFF.toInt()) { startGame() }
    private val touchSet = ButtonSet()

    init {
        syncGarageButtons()
        resetWorld()
    }

    override fun onGlInit() {
        jetMesh = MeshBuilder().jet(0.85f).build()
        enemyJetMesh = buildEnemyJetMesh()
        ringMesh = MeshBuilder().torus(2.75f, 0.24f, 24, 10, 1f, 1f, 1f).build()
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
        sphereMesh = MeshBuilder().sphere(0.65f, 10, 14).build()
        missileMesh = MeshBuilder()
            .box(0.22f, 0.22f, 1.15f, 0.96f, 0.96f, 1f, 0f, 0f, 0f)
            .box(0.58f, 0.06f, 0.34f, 1f, 0.42f, 0.16f, 0f, 0f, 0.36f)
            .box(0.06f, 0.44f, 0.34f, 1f, 0.42f, 0.16f, 0f, 0f, 0.36f)
            .build()
        dreadMesh = buildDreadnoughtMesh()
    }

    private fun buildEnemyJetMesh(): Mesh3D {
        val mb = MeshBuilder()
        // Fuselage pointing along +Z toward player
        mb.box(0.58f, 0.30f, 1.85f, 0.85f, 0.20f, 0.32f, 0f, 0f, 0f)
        // Pointed nose cone (+Z)
        mb.vUv(0f, 0f, 1.65f, 0f, 0.3f, 1f, 1f, 0.36f, 0.48f, 0.5f, 1f)
        mb.vUv(-0.28f, 0.14f, 0.92f, -0.5f, 0.5f, 0.5f, 0.92f, 0.25f, 0.36f, 0f, 0f)
        mb.vUv(0.28f, 0.14f, 0.92f, 0.5f, 0.5f, 0.5f, 0.92f, 0.25f, 0.36f, 1f, 0f)
        mb.vUv(0f, 0f, 1.65f, 0f, -0.3f, 1f, 1f, 0.36f, 0.48f, 0.5f, 1f)
        mb.vUv(0.28f, -0.14f, 0.92f, 0.5f, -0.5f, 0.5f, 0.72f, 0.18f, 0.28f, 1f, 0f)
        mb.vUv(-0.28f, -0.14f, 0.92f, -0.5f, -0.5f, 0.5f, 0.72f, 0.18f, 0.28f, 0f, 0f)
        // Forward-swept wings & twin stabilizers
        mb.box(2.55f, 0.08f, 0.72f, 0.96f, 0.28f, 0.42f, 0f, 0f, -0.12f)
        mb.box(0.08f, 0.56f, 0.52f, 1f, 0.75f, 0.22f, -0.65f, 0.30f, -0.55f)
        mb.box(0.08f, 0.56f, 0.52f, 1f, 0.75f, 0.22f, 0.65f, 0.30f, -0.55f)
        mb.box(0.30f, 0.18f, 0.56f, 1f, 0.85f, 0.25f, 0f, 0.18f, 0.20f)
        return mb.build()
    }

    private fun buildDreadnoughtMesh(): Mesh3D {
        val mb = MeshBuilder()
        // Main armored hull
        mb.box(6.2f, 2.2f, 12.5f, 0.74f, 0.78f, 0.86f, 0f, 0f, 0f)
        // Swept outrigger battle wings
        mb.box(13.8f, 0.9f, 5.2f, 0.64f, 0.68f, 0.78f, 0f, -0.1f, 0.6f)
        // Command bridge citadel
        mb.box(2.8f, 1.5f, 4.2f, 0.86f, 0.88f, 0.94f, 0f, 1.65f, -1.5f)
        // Nose ram prow
        mb.box(3.4f, 1.4f, 3.2f, 0.88f, 0.32f, 0.44f, 0f, -0.15f, 7.1f)
        // Twin engine nacelles
        mb.box(1.7f, 1.4f, 4.8f, 0.45f, 0.50f, 0.62f, -4.4f, 0.2f, -3.4f)
        mb.box(1.7f, 1.4f, 4.8f, 0.45f, 0.50f, 0.62f, 4.4f, 0.2f, -3.4f)
        return mb.build()
    }

    private fun syncGarageButtons() {
        thrusterLvl = Progression.getUpgradeLevel(UPGRADE_THRUSTERS).coerceIn(0, MAX_GARAGE_LEVEL)
        missileLvl = Progression.getUpgradeLevel(UPGRADE_MISSILES).coerceIn(0, MAX_GARAGE_LEVEL)
        armorLvl = Progression.getUpgradeLevel(UPGRADE_ARMOR).coerceIn(0, MAX_GARAGE_LEVEL)

        syncGarageBtn(upgThrusterBtn, "THRUST", thrusterLvl)
        syncGarageBtn(upgMissileBtn, "MISSILE", missileLvl)
        syncGarageBtn(upgArmorBtn, "ARMOR", armorLvl)

        diffBtn.label = Progression.diffName
        diffBtn.color = Progression.diffColor
        refreshMenuHudText()
    }

    private fun refreshMenuHudText() {
        hudMenuBestCoins = "BEST $bestScore  ·  🪙 ${Progression.coins}"
    }

    private fun refreshOverHudText() {
        hudOverScore = "SCORE: $score"
        hudOverDetails = "WAVE $wave  ·  RINGS $ringsCleared  ·  BOSSES $bossesDefeated"
        hudOverBest = "BEST: $bestScore  ·  🪙 ${Progression.coins}"
    }

    private fun syncGarageBtn(btn: Button, name: String, lvl: Int) {
        if (lvl >= MAX_GARAGE_LEVEL) {
            btn.label = "$name MAX"
            btn.sub = "Lv.$lvl/$MAX_GARAGE_LEVEL"
            btn.color = Ui.GOOD
            btn.enabled = false
        } else {
            val cost = upgradeCost(lvl)
            btn.label = "$name Lv.$lvl"
            btn.sub = "🪙 $cost"
            btn.color = if (Progression.coins >= cost) Ui.CARD2 else Ui.CARD
            btn.enabled = Progression.coins >= cost
        }
    }

    private fun buyGarageUpgrade(key: String) {
        if (state != STATE_MENU) return
        val cur = Progression.getUpgradeLevel(key)
        if (cur >= MAX_GARAGE_LEVEL) return
        val cost = upgradeCost(cur)
        if (Progression.upgradeItem(key, MAX_GARAGE_LEVEL, cost)) {
            SoundEngine.coin(cur + 2)
            SoundEngine.haptic(app, heavy = false)
            syncGarageButtons()
            app.postInvalidate()
        } else {
            SoundEngine.click()
        }
    }

    private fun cycleDifficulty() {
        if (state != STATE_MENU) return
        Progression.cycleDifficulty()
        SoundEngine.click()
        syncGarageButtons()
        app.postInvalidate()
    }

    private fun resetWorld() {
        thrusterLvl = Progression.getUpgradeLevel(UPGRADE_THRUSTERS).coerceIn(0, MAX_GARAGE_LEVEL)
        missileLvl = Progression.getUpgradeLevel(UPGRADE_MISSILES).coerceIn(0, MAX_GARAGE_LEVEL)
        armorLvl = Progression.getUpgradeLevel(UPGRADE_ARMOR).coerceIn(0, MAX_GARAGE_LEVEL)

        draftBlasterLvl = 0
        draftHomingLvl = 0
        draftRegenLvl = 0
        draftTurboLvl = 0
        maxHp = 4 + armorLvl
        hp = maxHp
        maxLocks = (4 + missileLvl).coerceAtMost(10)

        score = 0
        wave = 1
        ringsCleared = 0
        ringStreak = 0
        bossesDefeated = 0
        speed = 28f * Progression.speedMult
        jx = 0f; jy = 0f; tx = 0f; ty = 0f; roll = 0f; pitch = 0f
        rollCd = 0f; rollTimer = 0f; boostTimer = 0f; invulnTimer = 0f
        shieldRegenTimer = 0f; fireCd = 0.1f; enginePulseTimer = 0f
        fingerDown = false; fingerHoldTime = 0f; fullLockAutoTimer = 0f
        lockCount = 0
        bossActive = false
        bossCoreLocked = false
        bossCoreLockProg = 0f
        pendingDraftAfterClear = false
        waveSquadronsRemaining = 2
        squadSpawnTimer = 0.6f
        waveBannerText = "WAVE 1"
        waveBannerTimer = 1.8f

        for (i in 0 until RINGS) {
            ringX[i] = (Random.nextFloat() - 0.5f) * 9.5f
            ringY[i] = (Random.nextFloat() - 0.5f) * 4.8f
            ringZ[i] = -32f - i * 24f
            ringHit[i] = false
        }
        for (i in 0 until PILLARS) {
            val side = if (i % 2 == 0) -1f else 1f
            pilX[i] = side * (10.5f + Random.nextFloat() * 14f)
            pilZ[i] = -i * 10.5f
            pilH[i] = 14f + Random.nextFloat() * 24f
            pilW[i] = 4.2f + Random.nextFloat() * 2.5f
        }
        synchronized(combatLock) {
            lockCount = 0
            bossActive = false
            bossCoreLocked = false
            bossCoreLockProg = 0f
            bossTurretsAliveCount = 0
            for (i in 0 until MAX_ENEMIES) {
                eActive[i] = false
                eLocked[i] = false
                eLockProg[i] = 0f
                eOnScr[i] = false
            }
            for (t in 0 until BOSS_TURRETS) {
                btAlive[t] = false
                btLocked[t] = false
                btLockProg[t] = 0f
                btOnScr[t] = false
            }
            for (i in 0 until MAX_PBULLETS) pbActive[i] = false
            for (i in 0 until MAX_EBULLETS) ebActive[i] = false
            for (i in 0 until MAX_MISSILES) mActive[i] = false
        }

        synchronized(floatingText) { floatingText.clear() }
        hitStop.reset()
        cameraRig.reset()
    }

    private fun startGame() {
        resetWorld()
        draftSeed = System.currentTimeMillis()
        runStartMs = draftSeed
        resultRecorded = false
        finishingRun = false
        state = STATE_PLAY
        if (hasPlayedOnce) {
            GameStats.recordPlayStart(INFO.id, INFO.category)
        } else {
            hasPlayedOnce = true
        }
        SoundEngine.setMood(SoundEngine.Mood.ACTION)
        SoundEngine.boost()
        cameraRig.zoomPunch(6f)
        app.postInvalidate()
    }

    private fun spawnSquadron() {
        val count = (3 + wave / 2).coerceAtMost(5)
        val sqId = nextSquadId++
        val centerX = (Random.nextFloat() - 0.5f) * 7.5f
        val centerY = (Random.nextFloat() - 0.5f) * 3.0f + 0.4f
        val pattern = sqId % 3

        var spawned = 0
        synchronized(combatLock) {
            for (k in 0 until count) {
                val idx = eActive.indexOfFirst { !it }
                if (idx < 0) break
                eActive[idx] = true
                val offsetIdx = k - (count - 1) * 0.5f
                val ox = when (pattern) {
                    0 -> offsetIdx * 2.5f
                    1 -> offsetIdx * 2.2f
                    else -> cos(k * 1.4f) * 2.8f
                }
                val oy = when (pattern) {
                    0 -> abs(offsetIdx) * 0.85f
                    1 -> offsetIdx * 0.65f
                    else -> sin(k * 1.4f) * 1.8f
                }
                ex[idx] = (centerX + ox).coerceIn(-7.2f, 7.2f)
                ey[idx] = (centerY + oy).coerceIn(-2.8f, 4.0f)
                ez[idx] = -96f - k * 4.5f
                evx[idx] = if (pattern == 2) sin(k.toFloat()) * 1.8f else 0f
                evy[idx] = 0f
                eTargetZ[idx] = -22f - (k % 3) * 5.5f
                val baseHp = 2 + (wave / 2) + (if (Progression.difficulty >= 2) 1 else 0)
                eHp[idx] = baseHp
                eMaxHp[idx] = baseHp
                ePhase[idx] = k * 1.1f
                eFireCd[idx] = (1.3f + Random.nextFloat() * 1.2f) / (0.75f + Progression.botIQ * 0.6f)
                eDiving[idx] = false
                eSquadId[idx] = sqId
                eLocked[idx] = false
                eLockProg[idx] = 0f
                eOnScr[idx] = false
                spawned++
            }
        }
        if (spawned > 0) waveSquadronsRemaining = (waveSquadronsRemaining - 1).coerceAtLeast(0)
    }

    private fun spawnDreadnought() {
        synchronized(combatLock) {
            bossTier = (wave / 2).coerceAtLeast(1)
            bossX = 0f
            bossY = 0.8f
            bossZ = -98f
            val coreHp = 28 + bossTier * 14 + Progression.difficulty * 8
            bossCoreHp = coreHp
            bossCoreMaxHp = coreHp
            bossCoreLocked = false
            bossCoreLockProg = 0f

            val turretHp = 6 + bossTier * 3
            bossTurretsAliveCount = BOSS_TURRETS
            for (t in 0 until BOSS_TURRETS) {
                btAlive[t] = true
                btHp[t] = turretHp
                btMaxHp[t] = turretHp
                btFireCd[t] = 1.2f + t * 0.45f
                btLocked[t] = false
                btLockProg[t] = 0f
                btOnScr[t] = false
            }
            bossActive = true
        }
        SoundEngine.setMood(SoundEngine.Mood.TENSE)
        waveBannerText = "⚠ DREADNOUGHT MK-$bossTier"
        waveBannerTimer = 2.4f
        shake(0.55f)
        spawnPopup(0.5f, 0.30f, "DREADNOUGHT INBOUND!", 0xFFFF006E.toInt(), 1.2f)
    }

    private fun spawnPopup(normX: Float, normY: Float, text: String, color: Int, scale: Float = 1f) {
        val w = width.coerceAtLeast(360).toFloat()
        val h = height.coerceAtLeast(640).toFloat()
        synchronized(floatingText) {
            floatingText.spawn(
                normX.coerceIn(0.12f, 0.88f) * w,
                normY.coerceIn(0.14f, 0.84f) * h,
                text,
                color,
                scale,
                0.9f
            )
        }
    }

    private fun triggerBarrelRoll() {
        if (state != STATE_PLAY) return
        if (rollTimer > 0f || rollCd > 0f) return
        rollTimer = 0.48f
        rollDir = if (tx >= jx) -1f else 1f
        val cdReduction = thrusterLvl * 0.12f + draftTurboLvl * 0.15f
        rollCd = (1.35f - cdReduction).coerceAtLeast(0.52f)
        SoundEngine.flip()
        SoundEngine.haptic(app, heavy = false)
        particles.burst(jx, jy, 0f, 0xFF00F5D4.toInt(), 10, 6f, 0.18f)
    }

    private fun launchLockedMissiles() {
        var fired = 0
        synchronized(combatLock) {
            if (state != STATE_PLAY || lockCount <= 0) return
            val salvo = lockCount

            for (i in 0 until MAX_ENEMIES) {
                if (eActive[i] && eLocked[i]) {
                    eLocked[i] = false
                    eLockProg[i] = 0f
                    if (spawnHomingMissile(TARGET_ENEMY, i, salvo, fired)) fired++
                }
            }
            if (bossActive) {
                for (t in 0 until BOSS_TURRETS) {
                    if (btAlive[t] && btLocked[t]) {
                        btLocked[t] = false
                        btLockProg[t] = 0f
                        if (spawnHomingMissile(TARGET_TURRET, t, salvo, fired)) fired++
                    }
                }
                if (bossCoreLocked) {
                    bossCoreLocked = false
                    bossCoreLockProg = 0f
                    if (spawnHomingMissile(TARGET_BOSS_CORE, 0, salvo, fired)) fired++
                }
            }

            lockCount = 0
            fullLockAutoTimer = 0f
        }
        if (fired > 0) {
            SoundEngine.boost()
            SoundEngine.haptic(app, heavy = false)
            cameraRig.kick(0f, 0.10f)
            val label = FOX_LABELS[(fired - 1).coerceIn(0, FOX_LABELS.size - 1)]
            spawnPopup(aimScrX, (aimScrY - 0.08f).coerceAtLeast(0.16f), label, 0xFFFF9F1C.toInt(), 1.1f)
        }
    }

    private fun spawnHomingMissile(tType: Int, tIdx: Int, salvoSize: Int, orderIdx: Int): Boolean {
        val slot = mActive.indexOfFirst { !it }
        if (slot < 0) return false
        mActive[slot] = true
        val side = if (orderIdx % 2 == 0) -1f else 1f
        mx[slot] = jx + side * (0.65f + (orderIdx / 2) * 0.25f)
        my[slot] = jy - 0.2f
        mz[slot] = -0.8f
        mvx[slot] = side * 9f
        mvy[slot] = 3.5f + (orderIdx % 3) * 1.4f
        mvz[slot] = -36f
        mTargetType[slot] = tType
        mTargetIdx[slot] = tIdx
        mSalvoSize[slot] = salvoSize
        mLife[slot] = 3.6f
        mExhaustCd[slot] = 0f
        return true
    }

    private fun openFlightDraft() {
        val options = rollAceDraft(draftSeed + wave * 97L, wave)
        for (i in 0 until 3) {
            draftSlotIds[i] = options[i].id
        }
        applyDraftBtnMeta(draftBtn0, options[0])
        applyDraftBtnMeta(draftBtn1, options[1])
        applyDraftBtnMeta(draftBtn2, options[2])
        state = STATE_DRAFT
        fingerDown = false
        SoundEngine.perfect(wave)
        app.postInvalidate()
    }

    private fun applyDraftBtnMeta(btn: Button, opt: AceDraftOption) {
        btn.label = opt.title
        btn.sub = opt.subtitle
        btn.color = opt.color
    }

    private fun selectDraftCard(slotIdx: Int) {
        if (state != STATE_DRAFT) return
        val optId = draftSlotIds[slotIdx.coerceIn(0, 2)]
        when (optId) {
            DRAFT_TWIN_BLASTERS -> draftBlasterLvl++
            DRAFT_HOMING_CAPACITY -> {
                draftHomingLvl++
                maxLocks = (4 + missileLvl + draftHomingLvl * 2).coerceAtMost(10)
            }
            DRAFT_SHIELD_REGEN -> {
                draftRegenLvl++
                maxHp++
                hp = (hp + 2).coerceAtMost(maxHp)
            }
            DRAFT_TURBO_AFTERBURNER -> {
                draftTurboLvl++
                boostTimer = maxOf(boostTimer, 1.5f)
            }
        }
        SoundEngine.coin(4 + slotIdx)
        SoundEngine.haptic(app, heavy = false)
        advanceToNextWave()
        state = STATE_PLAY
        app.postInvalidate()
    }

    private fun advanceToNextWave() {
        wave++
        pendingDraftAfterClear = false
        if (wave % 2 == 0) {
            waveSquadronsRemaining = 1
            squadSpawnTimer = 0.7f
            spawnDreadnought()
        } else {
            waveSquadronsRemaining = 2 + (wave / 3).coerceAtMost(2)
            squadSpawnTimer = 0.6f
            waveBannerText = "WAVE $wave"
            waveBannerTimer = 1.8f
        }
        SoundEngine.setMood(SoundEngine.Mood.ACTION)
    }

    private fun firePlayerBlasters() {
        val streamCount = (2 + draftBlasterLvl).coerceAtMost(4)
        when (streamCount) {
            2 -> {
                spawnPlayerBullet(jx - 0.58f, jy, -0.9f, 0f)
                spawnPlayerBullet(jx + 0.58f, jy, -0.9f, 0f)
            }
            3 -> {
                spawnPlayerBullet(jx, jy + 0.12f, -1.1f, 0f)
                spawnPlayerBullet(jx - 0.72f, jy - 0.05f, -0.8f, -1.4f)
                spawnPlayerBullet(jx + 0.72f, jy - 0.05f, -0.8f, 1.4f)
            }
            else -> {
                spawnPlayerBullet(jx - 0.32f, jy + 0.1f, -1.1f, -0.5f)
                spawnPlayerBullet(jx + 0.32f, jy + 0.1f, -1.1f, 0.5f)
                spawnPlayerBullet(jx - 0.88f, jy - 0.05f, -0.8f, -2.2f)
                spawnPlayerBullet(jx + 0.88f, jy - 0.05f, -0.8f, 2.2f)
            }
        }
        SoundEngine.laser()
    }

    private fun spawnPlayerBullet(x: Float, y: Float, z: Float, vx: Float) {
        val i = pbActive.indexOfFirst { !it }
        if (i < 0) return
        pbActive[i] = true
        pbx[i] = x
        pby[i] = y
        pbz[i] = z
        pbvx[i] = vx
        pbvy[i] = 0f
        pbvz[i] = -76f
    }

    private fun spawnEnemyBolt(sx: Float, sy: Float, sz: Float, leadFactor: Float) {
        val i = ebActive.indexOfFirst { !it }
        if (i < 0) return
        val dx = (jx - sx) * (0.85f + 0.15f * leadFactor)
        val dy = (jy - sy) * (0.85f + 0.15f * leadFactor)
        val dz = 0f - sz
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.01f)
        val boltSpeed = (28f + wave * 1.4f) * (0.82f + 0.25f * Progression.speedMult)
        ebActive[i] = true
        ebx[i] = sx
        eby[i] = sy
        ebz[i] = sz
        ebvx[i] = (dx / len) * boltSpeed
        ebvy[i] = (dy / len) * boltSpeed
        ebvz[i] = (dz / len) * boltSpeed
    }

    private fun damagePlayer(scrX: Float, scrY: Float) {
        if (rollTimer > 0f || invulnTimer > 0f || state != STATE_PLAY) return
        hp--
        invulnTimer = 1.05f
        ringStreak = 0
        shake(0.85f)
        hitStop.trigger(0.055f)
        cameraRig.zoomPunch(-5f)
        SoundEngine.hit()
        SoundEngine.haptic(app, heavy = true)
        particles.burst(jx, jy, 0f, 0xFFFF5C8A.toInt(), 18, 9f, 0.28f)
        spawnPopup(scrX, scrY, "HULL HIT!", 0xFFFF5C8A.toInt(), 1.15f)
        if (hp <= 0) {
            finishRun()
        }
    }

    private fun finishRun() {
        synchronized(combatLock) {
            if (state == STATE_OVER || finishingRun) return
            finishingRun = true
        }
        shake(1.1f)
        hitStop.trigger(0.09f)
        particles.burst(jx, jy, 0f, 0xFFFF5C8A.toInt(), 32, 11f, 0.34f)
        SoundEngine.explode()
        SoundEngine.lose()
        SoundEngine.haptic(app, heavy = true)

        if (!resultRecorded) {
            resultRecorded = true
            val durationSec = ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L)
            GameStats.recordResult(
                gameId = INFO.id,
                score = score,
                won = bossesDefeated > 0,
                durationSec = durationSec,
                difficulty = Progression.difficulty,
                category = INFO.category
            )
            Progression.awardGame(score, bonusCoins = ringsCleared * 2 + bossesDefeated * 25)
        }
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("flight3d_best", bestScore).apply()
        }
        syncGarageButtons()
        refreshOverHudText()
        state = STATE_OVER
        finishingRun = false
        app.postInvalidate()
    }

    private fun killEnemyFighter(i: Int, isMissile: Boolean, salvoSize: Int) {
        val sx = if (eOnScr[i]) eScrX[i] else 0.5f
        val sy = if (eOnScr[i]) eScrY[i] else 0.45f
        var sqId: Int
        var anyLeftInSq = false

        synchronized(combatLock) {
            sqId = eSquadId[i]
            eActive[i] = false
            if (eLocked[i]) {
                eLocked[i] = false
                lockCount = (lockCount - 1).coerceAtLeast(0)
            }
            eLockProg[i] = 0f

            for (k in 0 until MAX_ENEMIES) {
                if (eActive[k] && eSquadId[k] == sqId) {
                    anyLeftInSq = true
                    break
                }
            }
        }

        val mult = if (isMissile) computeLockMultiplier(salvoSize, missileLvl) else 1f
        val pts = (100f * mult).toInt()
        score += pts

        particles.burst(ex[i], ey[i], ez[i], 0xFFFF9F1C.toInt(), 18, 9f, 0.28f)
        hitStop.trigger(if (isMissile) 0.045f else 0.028f)
        shake(if (isMissile) 0.45f else 0.28f)
        SoundEngine.explode()
        SoundEngine.haptic(app, heavy = isMissile)
        spawnPopup(sx, sy, if (isMissile) "LOCK KILL!" else "DESTROYED!", 0xFFFFD166.toInt(), 1.0f)

        if (!anyLeftInSq) {
            score += 150
            SoundEngine.coin(6)
            spawnPopup(sx, (sy - 0.08f).coerceAtLeast(0.15f), "SQUADRON CLEAR +150", 0xFF00F5D4.toInt(), 1.15f)
        }
    }

    private fun damageBossTurret(t: Int, dmg: Int, isMissile: Boolean, salvoSize: Int) {
        var killedTurret = false
        var remainingTurrets = 0
        val txPos = bossX + btOffX[t]
        val tyPos = bossY + btOffY[t]
        val tzPos = bossZ + btOffZ[t]

        synchronized(combatLock) {
            if (!btAlive[t]) return
            btHp[t] -= dmg
            if (btHp[t] <= 0) {
                killedTurret = true
                btAlive[t] = false
                if (btLocked[t]) {
                    btLocked[t] = false
                    lockCount = (lockCount - 1).coerceAtLeast(0)
                }
                btLockProg[t] = 0f
                bossTurretsAliveCount = (bossTurretsAliveCount - 1).coerceAtLeast(0)
                remainingTurrets = bossTurretsAliveCount
            }
        }

        particles.burst(txPos, tyPos, tzPos, 0xFFFFBE0B.toInt(), 8, 6f, 0.22f)

        if (killedTurret) {
            val mult = if (isMissile) computeLockMultiplier(salvoSize, missileLvl) else 1f
            score += (250f * mult).toInt()
            particles.burst(txPos, tyPos, tzPos, 0xFFFF006E.toInt(), 24, 10f, 0.34f)
            hitStop.trigger(0.06f)
            shake(0.6f)
            SoundEngine.explode()
            SoundEngine.haptic(app, heavy = true)

            val sx = if (btOnScr[t]) btScrX[t] else 0.5f
            val sy = if (btOnScr[t]) btScrY[t] else 0.35f
            if (remainingTurrets == 0) {
                spawnPopup(0.5f, 0.28f, "CORE EXPOSED!", 0xFF00F5D4.toInt(), 1.3f)
                SoundEngine.perfect(8)
            } else {
                spawnPopup(sx, sy, "TURRET DOWN!", 0xFFFF9F1C.toInt(), 1.15f)
            }
        }
    }

    private fun damageBossCore(baseDmg: Int, isMissile: Boolean, salvoSize: Int) {
        var killedBoss = false
        var turretsUp: Int
        synchronized(combatLock) {
            if (!bossActive) return
            turretsUp = bossTurretsAliveCount
            val exposedMult = if (turretsUp == 0) 2.5f else 1f
            val lockMult = if (isMissile) computeLockMultiplier(salvoSize, missileLvl) else 1f
            val totalDmg = (baseDmg * exposedMult * lockMult).toInt().coerceAtLeast(1)
            bossCoreHp -= totalDmg
            if (bossCoreHp <= 0) {
                killedBoss = true
                bossCoreHp = 0
                bossActive = false
                bossCoreLocked = false
                bossCoreLockProg = 0f
                for (t in 0 until BOSS_TURRETS) {
                    btAlive[t] = false
                    if (btLocked[t]) {
                        btLocked[t] = false
                        lockCount = (lockCount - 1).coerceAtLeast(0)
                    }
                }
                bossTurretsAliveCount = 0
            }
        }

        particles.burst(bossX, bossY, bossZ + 2.5f, if (turretsUp == 0) 0xFF00F5D4.toInt() else 0xFFFF5C8A.toInt(), 8, 7f, 0.22f)

        if (killedBoss) {
            bossesDefeated++
            score += 1000 * bossTier
            particles.burst(bossX, bossY, bossZ, 0xFFFFD166.toInt(), 42, 14f, 0.45f)
            particles.burst(bossX - 3f, bossY + 1f, bossZ, 0xFFFF006E.toInt(), 28, 12f, 0.38f)
            particles.burst(bossX + 3f, bossY - 0.5f, bossZ, 0xFF00F5D4.toInt(), 28, 12f, 0.38f)
            hitStop.trigger(0.11f)
            cameraRig.zoomPunch(-6f)
            shake(1.0f)
            SoundEngine.explode()
            SoundEngine.win()
            SoundEngine.haptic(app, heavy = true)
            spawnPopup(0.5f, 0.32f, "DREADNOUGHT DESTROYED!", 0xFFFFD166.toInt(), 1.35f)
            pendingDraftAfterClear = true
        }
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val jet = jetMesh ?: return
        val eJet = enemyJetMesh ?: return
        val ring = ringMesh ?: return
        val box = boxMesh ?: return
        val sph = sphereMesh ?: return
        val msl = missileMesh ?: return
        val dread = dreadMesh ?: return

        // CRITICAL GUARD: Never divide by dt when dt == 0f (e.g. HitStop freeze-frames)!
        if (dt > 0f) {
            worldTime += dt
            synchronized(floatingText) { floatingText.update(dt) }
            if (waveBannerTimer > 0f) waveBannerTimer = (waveBannerTimer - dt).coerceAtLeast(0f)

            val dz = (if (state == STATE_PLAY) speed else if (state == STATE_DRAFT) 0f else 15f) * dt

            if (state == STATE_PLAY) {
                if (rollTimer > 0f) rollTimer = (rollTimer - dt).coerceAtLeast(0f)
                if (rollCd > 0f) rollCd = (rollCd - dt).coerceAtLeast(0f)
                if (boostTimer > 0f) boostTimer = (boostTimer - dt).coerceAtLeast(0f)
                if (invulnTimer > 0f) invulnTimer = (invulnTimer - dt).coerceAtLeast(0f)

                // Shield Regen draft passive
                if (draftRegenLvl > 0 && hp < maxHp) {
                    shieldRegenTimer += dt
                    val interval = (11f - draftRegenLvl * 2.5f).coerceAtLeast(4f)
                    if (shieldRegenTimer >= interval) {
                        shieldRegenTimer = 0f
                        hp = (hp + 1).coerceAtMost(maxHp)
                        SoundEngine.coin(10)
                        spawnPopup(0.5f, 0.72f, "SHIELD +1", 0xFF2EB872.toInt(), 1.0f)
                    }
                }

                // Speed, FOV & Maneuverability
                val thrusterBonus = 1f + thrusterLvl * 0.06f + draftTurboLvl * 0.14f
                val boostAdd = if (boostTimer > 0f) 16f + draftTurboLvl * 5f else 0f
                speed = ((28f + wave * 1.8f + score * 0.004f) * Progression.speedMult * thrusterBonus + boostAdd).coerceAtMost(76f)
                targetFov = 62f + ((speed - 26f) * 0.36f).coerceIn(0f, 18f) + if (boostTimer > 0f) 4f else 0f

                // Smooth jet steering with guarded / dt
                val ox = jx
                val oy = jy
                val steerRate = 8.2f + thrusterLvl * 0.8f
                val step = (dt * steerRate).coerceAtMost(1f)
                jx += (tx - jx) * step
                jy += (ty - jy) * step
                val targetRoll = ((jx - ox) / dt) * -3.9f
                val targetPitch = ((jy - oy) / dt) * 2.6f
                roll += (targetRoll.coerceIn(-42f, 42f) - roll) * (dt * 12f).coerceAtMost(1f)
                pitch += (targetPitch.coerceIn(-26f, 26f) - pitch) * (dt * 12f).coerceAtMost(1f)

                // Throttled jet engine pulse audio
                enginePulseTimer -= dt
                if (enginePulseTimer <= 0f) {
                    enginePulseTimer = if (boostTimer > 0f) 0.16f else 0.28f
                    val rev = ((speed - 24f) / 48f).coerceIn(0.15f, 1f)
                    SoundEngine.enginePulse(rev)
                }

                // Auto-fire blasters
                fireCd -= dt
                if (fireCd <= 0f) {
                    firePlayerBlasters()
                    fireCd = (0.21f - draftBlasterLvl * 0.025f).coerceAtLeast(0.11f)
                }

                // Update canyon rings
                for (i in 0 until RINGS) {
                    ringZ[i] += dz
                    if (!ringHit[i] && abs(ringZ[i]) < 1.55f) {
                        val dist = hypot(jx - ringX[i], jy - ringY[i])
                        if (dist < 3.05f) {
                            ringHit[i] = true
                            ringsCleared++
                            ringStreak++
                            val pts = 50 * ringStreak.coerceAtMost(5)
                            score += pts
                            boostTimer = maxOf(boostTimer, 1.55f + draftTurboLvl * 0.4f)
                            cameraRig.zoomPunch(8.5f)
                            particles.burst(ringX[i], ringY[i], 0f, 0xFF00F5D4.toInt(), 18, 9f, 0.24f)
                            SoundEngine.boost()
                            SoundEngine.coin(ringStreak % 12)
                            SoundEngine.haptic(app, heavy = false)
                            val lbl = RING_LABELS[(ringStreak - 1).coerceIn(0, RING_LABELS.size - 1)]
                            spawnPopup(0.5f, 0.62f, lbl, 0xFF00F5D4.toInt(), 1.1f)
                        }
                    }
                    if (ringZ[i] > 11f) {
                        if (!ringHit[i]) ringStreak = 0
                        ringZ[i] -= RINGS * 24f
                        ringX[i] = (Random.nextFloat() - 0.5f) * 9.5f
                        ringY[i] = (Random.nextFloat() - 0.5f) * 4.8f
                        ringHit[i] = false
                    }
                }

                // Update canyon rock pillars & collision
                for (i in 0 until PILLARS) {
                    pilZ[i] += dz
                    if (pilZ[i] > 16f) {
                        pilZ[i] -= PILLARS * 10.5f
                        val side = if (i % 2 == 0) -1f else 1f
                        pilX[i] = side * (10.2f + Random.nextFloat() * 14f)
                    }
                    if (abs(pilZ[i]) < 1.8f && abs(jx - pilX[i]) < pilW[i] * 0.5f + 0.55f && jy < -8f + pilH[i]) {
                        damagePlayer(0.5f, 0.55f)
                    }
                }

                // Wave & squadron spawner
                if (!bossActive && !pendingDraftAfterClear) {
                    if (waveSquadronsRemaining > 0) {
                        squadSpawnTimer -= dt
                        if (squadSpawnTimer <= 0f) {
                            spawnSquadron()
                            squadSpawnTimer = (4.8f - wave * 0.25f).coerceAtLeast(2.5f)
                        }
                    } else {
                        var aliveEnemies = 0
                        for (i in 0 until MAX_ENEMIES) if (eActive[i]) aliveEnemies++
                        if (aliveEnemies == 0) {
                            pendingDraftAfterClear = true
                        }
                    }
                }

                if (pendingDraftAfterClear) {
                    var aliveEnemies = 0
                    for (i in 0 until MAX_ENEMIES) if (eActive[i]) aliveEnemies++
                    if (!bossActive && aliveEnemies == 0) {
                        openFlightDraft()
                    }
                }

                // Update enemy fighter squadrons
                for (i in 0 until MAX_ENEMIES) {
                    if (!eActive[i]) continue
                    ePhase[i] += dt * 2.6f
                    if (!eDiving[i]) {
                        ez[i] += (24f + wave * 1.2f) * dt
                        if (ez[i] >= eTargetZ[i]) {
                            ez[i] = eTargetZ[i]
                            eDiving[i] = true
                        }
                    } else {
                        // Strafe/hover briefly then sweep toward player
                        ez[i] += (3.8f + wave * 0.45f) * Progression.speedMult * dt
                    }
                    ex[i] = (ex[i] + sin(ePhase[i]) * 3.4f * dt + evx[i] * dt).coerceIn(-7.8f, 7.8f)
                    ey[i] = (ey[i] + cos(ePhase[i] * 0.8f) * 1.5f * dt + evy[i] * dt).coerceIn(-3.2f, 4.2f)

                    // Enemy laser fire
                    if (ez[i] in -60f..-6f) {
                        eFireCd[i] -= dt
                        if (eFireCd[i] <= 0f) {
                            spawnEnemyBolt(ex[i], ey[i], ez[i] + 1.2f, Progression.botIQ)
                            eFireCd[i] = (2.1f - wave * 0.08f).coerceAtLeast(0.85f) / (0.65f + Progression.botIQ * 0.6f)
                        }
                    }

                    // Collision with player jet
                    if (abs(ez[i]) < 1.6f && hypot(jx - ex[i], jy - ey[i]) < 1.45f) {
                        killEnemyFighter(i, isMissile = false, salvoSize = 1)
                        damagePlayer(0.5f, 0.55f)
                        continue
                    }

                    if (ez[i] > 10f) {
                        synchronized(combatLock) {
                            eActive[i] = false
                            if (eLocked[i]) {
                                eLocked[i] = false
                                lockCount = (lockCount - 1).coerceAtLeast(0)
                            }
                            eLockProg[i] = 0f
                        }
                        eOnScr[i] = false
                    }
                }

                // Update Dreadnought Boss
                if (bossActive) {
                    if (bossZ < -32f) {
                        bossZ += 18f * dt
                        if (bossZ > -32f) bossZ = -32f
                    } else {
                        bossX = sin(worldTime * 0.55f) * 3.6f
                        bossY = 0.8f + cos(worldTime * 0.8f) * 0.7f
                    }

                    for (t in 0 until BOSS_TURRETS) {
                        if (!btAlive[t]) continue
                        btFireCd[t] -= dt
                        if (btFireCd[t] <= 0f && bossZ >= -44f) {
                            val txPos = bossX + btOffX[t]
                            val tyPos = bossY + btOffY[t]
                            val tzPos = bossZ + btOffZ[t] + 0.8f
                            spawnEnemyBolt(txPos, tyPos, tzPos, (Progression.botIQ + 0.2f).coerceAtMost(1f))
                            btFireCd[t] = (1.9f - bossTier * 0.14f).coerceAtLeast(0.75f)
                        }
                    }
                }

                // Update player blasters
                for (i in 0 until MAX_PBULLETS) {
                    if (!pbActive[i]) continue
                    pbx[i] += pbvx[i] * dt
                    pby[i] += pbvy[i] * dt
                    pbz[i] += pbvz[i] * dt
                    if (pbz[i] < -105f || pbz[i] > 12f) {
                        pbActive[i] = false
                        continue
                    }

                    var consumed = false
                    // Hit enemy fighters
                    for (k in 0 until MAX_ENEMIES) {
                        if (!eActive[k]) continue
                        if (abs(pbz[i] - ez[k]) < 1.9f && hypot(pbx[i] - ex[k], pby[i] - ey[k]) < 1.35f) {
                            pbActive[i] = false
                            consumed = true
                            eHp[k]--
                            particles.burst(pbx[i], pby[i], pbz[i], 0xFF00F5D4.toInt(), 4, 4f, 0.15f)
                            if (eHp[k] <= 0) {
                                killEnemyFighter(k, isMissile = false, salvoSize = 1)
                            } else {
                                SoundEngine.clink()
                            }
                            break
                        }
                    }
                    if (consumed) continue

                    // Hit Dreadnought turrets & core
                    if (bossActive) {
                        for (t in 0 until BOSS_TURRETS) {
                            if (!btAlive[t]) continue
                            val txPos = bossX + btOffX[t]
                            val tyPos = bossY + btOffY[t]
                            val tzPos = bossZ + btOffZ[t]
                            if (abs(pbz[i] - tzPos) < 2.2f && hypot(pbx[i] - txPos, pby[i] - tyPos) < 1.65f) {
                                pbActive[i] = false
                                consumed = true
                                damageBossTurret(t, 1, isMissile = false, salvoSize = 1)
                                break
                            }
                        }
                        if (!consumed && abs(pbz[i] - bossZ) < 4.5f && hypot(pbx[i] - bossX, pby[i] - bossY) < 3.2f) {
                            pbActive[i] = false
                            damageBossCore(1, isMissile = false, salvoSize = 1)
                        }
                    }
                }

                // Update enemy plasma bolts & barrel-roll deflection
                for (i in 0 until MAX_EBULLETS) {
                    if (!ebActive[i]) continue
                    ebx[i] += ebvx[i] * dt
                    eby[i] += ebvy[i] * dt
                    ebz[i] += ebvz[i] * dt
                    if (ebz[i] > 10f || ebz[i] < -110f) {
                        ebActive[i] = false
                        continue
                    }

                    val dist = hypot(ebx[i] - jx, eby[i] - jy)
                    if (rollTimer > 0f && abs(ebz[i]) < 2.6f && dist < 3.4f) {
                        // Barrel-roll laser deflection!
                        ebActive[i] = false
                        score += 25
                        particles.burst(ebx[i], eby[i], ebz[i], 0xFF00F5D4.toInt(), 10, 7f, 0.2f)
                        SoundEngine.clink()
                        spawnPlayerBullet(ebx[i], eby[i], -1f, (ebx[i] - jx) * 4f)
                        spawnPopup(0.5f, 0.56f, "DEFLECT +25!", 0xFF00F5D4.toInt(), 1.0f)
                        continue
                    }

                    if (abs(ebz[i]) < 1.15f && dist < 1.05f) {
                        ebActive[i] = false
                        damagePlayer(0.5f, 0.55f)
                    }
                }

                // Lock-On target acquisition while holding/sweeping or close-aiming
                val lockRadius = (if (fingerDown) 4.6f else 2.1f) + missileLvl * 0.35f + draftHomingLvl * 0.55f
                val lockSpeed = 5.2f + missileLvl * 0.7f + draftHomingLvl * 0.9f
                if (fingerDown) {
                    fingerHoldTime += dt
                } else {
                    fingerHoldTime = 0f
                }

                var newLockSound = 0
                var fullLocks: Boolean
                synchronized(combatLock) {
                    if (lockCount < maxLocks) {
                        for (i in 0 until MAX_ENEMIES) {
                            if (!eActive[i] || eLocked[i] || ez[i] > -4f || ez[i] < -95f) continue
                            val d = hypot(ex[i] - jx, ey[i] - jy)
                            if (d < lockRadius) {
                                eLockProg[i] += lockSpeed * dt
                                if (eLockProg[i] >= 1f) {
                                    eLocked[i] = true
                                    lockCount++
                                    newLockSound = lockCount
                                    if (lockCount >= maxLocks) break
                                }
                            } else {
                                eLockProg[i] = (eLockProg[i] - dt * 1.5f).coerceAtLeast(0f)
                            }
                        }

                        if (bossActive && lockCount < maxLocks) {
                            for (t in 0 until BOSS_TURRETS) {
                                if (!btAlive[t] || btLocked[t]) continue
                                val txPos = bossX + btOffX[t]
                                val tyPos = bossY + btOffY[t]
                                val d = hypot(txPos - jx, tyPos - jy)
                                if (d < lockRadius) {
                                    btLockProg[t] += lockSpeed * dt
                                    if (btLockProg[t] >= 1f) {
                                        btLocked[t] = true
                                        lockCount++
                                        newLockSound = lockCount
                                        if (lockCount >= maxLocks) break
                                    }
                                } else {
                                    btLockProg[t] = (btLockProg[t] - dt * 1.5f).coerceAtLeast(0f)
                                }
                            }
                            if (!bossCoreLocked && lockCount < maxLocks) {
                                val d = hypot(bossX - jx, bossY - jy)
                                if (d < lockRadius) {
                                    bossCoreLockProg += lockSpeed * 0.85f * dt
                                    if (bossCoreLockProg >= 1f) {
                                        bossCoreLocked = true
                                        lockCount++
                                        newLockSound = lockCount
                                    }
                                } else {
                                    bossCoreLockProg = (bossCoreLockProg - dt * 1.2f).coerceAtLeast(0f)
                                }
                            }
                        }
                    }
                    fullLocks = lockCount >= maxLocks
                }
                if (newLockSound > 0) {
                    SoundEngine.coin(newLockSound % 12)
                    SoundEngine.haptic(app, heavy = false)
                }

                // Auto-launch if holding at full lock capacity for 0.55s
                if (fullLocks) {
                    fullLockAutoTimer += dt
                    if (fullLockAutoTimer >= 0.55f) {
                        launchLockedMissiles()
                    }
                } else {
                    fullLockAutoTimer = 0f
                }

                // Update Homing Missiles (synchronized with UI-thread launchLockedMissiles)
                for (i in 0 until MAX_MISSILES) {
                    var activeMissile: Boolean
                    var hasTarget = false
                    var txPos = 0f
                    var tyPos = 0f
                    var tzPos = -50f
                    var tType = TARGET_NONE
                    var tIdx = 0
                    var salvo = 1
                    var emitExhaust = false
                    var impact = false
                    var hitEnemyAlive: Boolean

                    synchronized(combatLock) {
                        activeMissile = mActive[i]
                        if (activeMissile) {
                            mLife[i] -= dt
                            if (mLife[i] <= 0f) {
                                mActive[i] = false
                                activeMissile = false
                            } else {
                                tType = mTargetType[i]
                                tIdx = mTargetIdx[i]
                                salvo = mSalvoSize[i]
                                when (tType) {
                                    TARGET_ENEMY -> if (tIdx in 0 until MAX_ENEMIES && eActive[tIdx]) {
                                        hasTarget = true
                                        txPos = ex[tIdx]; tyPos = ey[tIdx]; tzPos = ez[tIdx]
                                    }
                                    TARGET_TURRET -> if (bossActive && tIdx in 0 until BOSS_TURRETS && btAlive[tIdx]) {
                                        hasTarget = true
                                        txPos = bossX + btOffX[tIdx]; tyPos = bossY + btOffY[tIdx]; tzPos = bossZ + btOffZ[tIdx]
                                    }
                                    TARGET_BOSS_CORE -> if (bossActive) {
                                        hasTarget = true
                                        txPos = bossX; tyPos = bossY; tzPos = bossZ + 1.2f
                                    }
                                }

                                if (hasTarget) {
                                    val dx = txPos - mx[i]
                                    val dy = tyPos - my[i]
                                    val dzT = tzPos - mz[i]
                                    val dist = sqrt(dx * dx + dy * dy + dzT * dzT).coerceAtLeast(0.01f)
                                    val mSpeed = 52f + missileLvl * 3f
                                    val desVx = (dx / dist) * mSpeed
                                    val desVy = (dy / dist) * mSpeed
                                    val desVz = (dzT / dist) * mSpeed
                                    val turn = (dt * 9.5f).coerceAtMost(1f)
                                    mvx[i] += (desVx - mvx[i]) * turn
                                    mvy[i] += (desVy - mvy[i]) * turn
                                    mvz[i] += (desVz - mvz[i]) * turn
                                }

                                mx[i] += mvx[i] * dt
                                my[i] += mvy[i] * dt
                                mz[i] += mvz[i] * dt

                                mExhaustCd[i] -= dt
                                if (mExhaustCd[i] <= 0f) {
                                    mExhaustCd[i] = 0.032f
                                    emitExhaust = true
                                }

                                if (hasTarget) {
                                    val hitDist = sqrt((txPos - mx[i]) * (txPos - mx[i]) + (tyPos - my[i]) * (tyPos - my[i]) + (tzPos - mz[i]) * (tzPos - mz[i]))
                                    val hitRad = if (tType == TARGET_BOSS_CORE) 3.4f else 1.85f
                                    if (hitDist < hitRad) {
                                        mActive[i] = false
                                        impact = true
                                    }
                                }
                                if (!impact && (mz[i] < -115f || mz[i] > 14f)) {
                                    mActive[i] = false
                                }
                            }
                        }
                    }

                    if (!activeMissile) continue
                    if (emitExhaust) {
                        particles.burst(mx[i], my[i], mz[i] + 0.5f, 0xFFFF9F1C.toInt(), 1, 1.5f, 0.14f)
                    }
                    if (impact) {
                        val mDmg = 3 + missileLvl
                        when (tType) {
                            TARGET_ENEMY -> {
                                synchronized(combatLock) {
                                    if (eActive[tIdx]) {
                                        eHp[tIdx] -= mDmg
                                        hitEnemyAlive = eHp[tIdx] > 0
                                    } else {
                                        hitEnemyAlive = false
                                    }
                                }
                                if (!hitEnemyAlive) {
                                    killEnemyFighter(tIdx, isMissile = true, salvoSize = salvo)
                                } else {
                                    particles.burst(mx[i], my[i], mz[i], 0xFFFF9F1C.toInt(), 10, 7f, 0.24f)
                                    SoundEngine.explode()
                                }
                            }
                            TARGET_TURRET -> damageBossTurret(tIdx, mDmg, isMissile = true, salvoSize = salvo)
                            TARGET_BOSS_CORE -> damageBossCore(mDmg, isMissile = true, salvoSize = salvo)
                        }
                    }
                }
            } else if (state == STATE_MENU || state == STATE_OVER) {
                // Smooth autopilot attract flight
                jx = sin(worldTime * 1.15f) * 2.2f
                jy = cos(worldTime * 1.55f) * 1.0f
                roll = cos(worldTime * 1.15f) * -16f
                pitch = sin(worldTime * 1.55f) * 8f
                for (i in 0 until RINGS) {
                    ringZ[i] += dz
                    if (ringZ[i] > 11f) ringZ[i] -= RINGS * 24f
                }
                for (i in 0 until PILLARS) {
                    pilZ[i] += dz
                    if (pilZ[i] > 16f) pilZ[i] -= PILLARS * 10.5f
                }
            }
        }

        // Camera setup (with CameraRig trauma shake)
        val camX = jx * 0.55f + shakeOffsetX()
        val camY = jy * 0.55f + 2.25f + shakeOffsetY()
        mat.setCamera(camX, camY, 7.6f, jx * 0.35f, jy * 0.35f, -24f)
        shader.setCameraPos(camX, camY, 7.6f)
        shader.setLight(0.32f, 0.92f, 0.45f)

        // Update 2D screen projections for reticle & targets
        projectAimPoint(jx, jy, -22f)
        for (i in 0 until MAX_ENEMIES) {
            if (eActive[i]) projectNorm(ex[i], ey[i], ez[i], i, eScrX, eScrY, eOnScr)
            else eOnScr[i] = false
        }
        if (bossActive) {
            projectBossCore(bossX, bossY, bossZ + 1.2f)
            for (t in 0 until BOSS_TURRETS) {
                if (btAlive[t]) {
                    projectNorm(bossX + btOffX[t], bossY + btOffY[t], bossZ + btOffZ[t], t, btScrX, btScrY, btOnScr)
                } else {
                    btOnScr[t] = false
                }
            }
        } else {
            bossCoreOnScr = false
            for (t in 0 until BOSS_TURRETS) btOnScr[t] = false
        }

        val metalTex = textureId(SurfaceTextures.TEX_METAL)
        val gridTex = textureId(SurfaceTextures.TEX_NEON_GRID)

        // Textured glowing neon-grid canyon floor deck
        mat.draw(
            shader, box, 0f, -8.5f, -72f, 92f, 1f, 210f,
            tintHex = 0xFF102854.toInt(), gridMode = 1f, texId = gridTex, uvScale = 22f
        )

        // Textured metallic canyon pillars with neon beacon strips
        for (i in 0 until PILLARS) {
            mat.draw(
                shader, box, pilX[i], -8f + pilH[i] * 0.5f, pilZ[i], pilW[i], pilH[i], pilW[i],
                tintHex = 0xFF324678.toInt(), gridMode = 2f, texId = metalTex, uvScale = 2f
            )
            mat.draw(
                shader, box, pilX[i], -8f + pilH[i] + 0.18f, pilZ[i], pilW[i] + 0.2f, 0.35f, pilW[i] + 0.2f,
                tintHex = if (i % 2 == 0) 0xFF00F5D4.toInt() else 0xFFFF5C8A.toInt(), emissive = 0.72f
            )
        }

        // Glowing canyon boost rings
        for (i in 0 until RINGS) {
            val col = if (ringHit[i]) 0xFF2EB872.toInt() else 0xFF00F5D4.toInt()
            mat.draw(
                shader, ring, ringX[i], ringY[i], ringZ[i], 1f, 1f, 1f,
                rotZ = worldTime * 28f + i * 25f,
                tintHex = col, emissive = 0.78f, texId = gridTex, uvScale = 4f
            )
        }

        // Enemy Fighter Squadrons
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            val bank = cos(ePhase[i]) * 24f
            val tint = if (eLocked[i]) 0xFFFFD166.toInt() else 0xFFFF5C8A.toInt()
            mat.draw(
                shader, eJet, ex[i], ey[i], ez[i], 1f, 1f, 1f,
                rotZ = bank, tintHex = tint, emissive = if (eLocked[i]) 0.35f else 0.12f,
                texId = metalTex, uvScale = 1.5f
            )
        }

        // Giant Airborne Dreadnought Boss
        if (bossActive) {
            val bossTilt = sin(worldTime * 0.55f) * 6f
            mat.draw(
                shader, dread, bossX, bossY, bossZ, 1f, 1f, 1f,
                rotZ = bossTilt, tintHex = 0xFF7B88A8.toInt(), gridMode = 2f, texId = metalTex, uvScale = 3f
            )
            // Glowing Dreadnought Core
            val coreCol = if (bossTurretsAliveCount == 0) 0xFF00F5D4.toInt() else 0xFFFF006E.toInt()
            val corePulse = 1f + sin(worldTime * 7f) * 0.14f
            mat.draw(
                shader, sph, bossX, bossY - 0.1f, bossZ + 4.4f, 1.85f * corePulse, 1.85f * corePulse, 1.85f * corePulse,
                tintHex = coreCol, emissive = 0.92f, texId = gridTex, uvScale = 2f
            )
            // Destructible Turrets
            for (t in 0 until BOSS_TURRETS) {
                if (!btAlive[t]) continue
                val txPos = bossX + btOffX[t]
                val tyPos = bossY + btOffY[t]
                val tzPos = bossZ + btOffZ[t]
                val tCol = if (btLocked[t]) 0xFFFFD166.toInt() else 0xFFFF595E.toInt()
                mat.draw(
                    shader, box, txPos, tyPos, tzPos, 1.35f, 0.95f, 1.65f,
                    tintHex = tCol, emissive = 0.35f, texId = metalTex, uvScale = 2f
                )
                mat.draw(
                    shader, sph, txPos, tyPos + 0.35f, tzPos + 0.65f, 0.55f, 0.55f, 0.55f,
                    tintHex = 0xFFFFBE0B.toInt(), emissive = 0.85f
                )
            }
        }

        // Player blasters
        for (i in 0 until MAX_PBULLETS) {
            if (!pbActive[i]) continue
            mat.draw(
                shader, box, pbx[i], pby[i], pbz[i], 0.16f, 0.16f, 1.8f,
                tintHex = 0xFF00F5D4.toInt(), emissive = 1f
            )
        }

        // Enemy plasma bolts
        for (i in 0 until MAX_EBULLETS) {
            if (!ebActive[i]) continue
            mat.draw(
                shader, sph, ebx[i], eby[i], ebz[i], 0.45f, 0.45f, 0.45f,
                tintHex = 0xFFFF006E.toInt(), emissive = 1f
            )
        }

        // Homing missiles
        for (i in 0 until MAX_MISSILES) {
            if (!mActive[i]) continue
            mat.draw(
                shader, msl, mx[i], my[i], mz[i], 1f, 1f, 1f,
                rotZ = worldTime * 360f, tintHex = 0xFFFF9F1C.toInt(), emissive = 0.7f
            )
        }

        // Player 3D Jet (with 360° barrel-roll animation & invulnerability pulse)
        val barrelDeg = if (rollTimer > 0f) rollDir * (1f - rollTimer / 0.48f) * 360f else 0f
        val jetRoll = (roll.coerceIn(-40f, 40f) + barrelDeg)
        val jetTint = when {
            rollTimer > 0f -> 0xFF00F5D4.toInt()
            invulnTimer > 0f && ((worldTime * 18f).toInt() % 2 == 0) -> 0xFFFF5C8A.toInt()
            boostTimer > 0f -> 0xFF9BF6FF.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
        mat.draw(
            shader, jet, jx, jy, 0f, 1f, 1f, 1f,
            rotX = pitch.coerceIn(-25f, 25f), rotZ = jetRoll,
            tintHex = jetTint, emissive = if (rollTimer > 0f) 0.45f else 0f,
            texId = metalTex, uvScale = 1.5f
        )

        // Shield energy ring aura during barrel roll
        if (rollTimer > 0f) {
            mat.draw(
                shader, ring, jx, jy, 0f, 0.48f, 0.48f, 0.48f,
                rotZ = worldTime * 380f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.95f
            )
        }

        val now = System.currentTimeMillis()
        if (now - lastHud > 45) {
            lastHud = now
            app.postInvalidate()
        }
    }

    private fun projectNorm(
        wx: Float, wy: Float, wz: Float,
        idx: Int, sxArr: FloatArray, syArr: FloatArray, visArr: BooleanArray
    ) {
        val m = mat.vp
        val cx = m[0] * wx + m[4] * wy + m[8] * wz + m[12]
        val cy = m[1] * wx + m[5] * wy + m[9] * wz + m[13]
        val cw = m[3] * wx + m[7] * wy + m[11] * wz + m[15]
        if (cw <= 0.1f) {
            visArr[idx] = false
            return
        }
        val ndcX = cx / cw
        val ndcY = cy / cw
        if (ndcX < -1.25f || ndcX > 1.25f || ndcY < -1.25f || ndcY > 1.25f) {
            visArr[idx] = false
            return
        }
        sxArr[idx] = (ndcX + 1f) * 0.5f
        syArr[idx] = (1f - ndcY) * 0.5f
        visArr[idx] = true
    }

    private fun projectAimPoint(wx: Float, wy: Float, wz: Float) {
        val m = mat.vp
        val cx = m[0] * wx + m[4] * wy + m[8] * wz + m[12]
        val cy = m[1] * wx + m[5] * wy + m[9] * wz + m[13]
        val cw = m[3] * wx + m[7] * wy + m[11] * wz + m[15]
        if (cw <= 0.1f) {
            aimOnScr = false
            return
        }
        aimScrX = ((cx / cw) + 1f) * 0.5f
        aimScrY = (1f - (cy / cw)) * 0.5f
        aimOnScr = true
    }

    private fun projectBossCore(wx: Float, wy: Float, wz: Float) {
        val m = mat.vp
        val cx = m[0] * wx + m[4] * wy + m[8] * wz + m[12]
        val cy = m[1] * wx + m[5] * wy + m[9] * wz + m[13]
        val cw = m[3] * wx + m[7] * wy + m[11] * wz + m[15]
        if (cw <= 0.1f) {
            bossCoreOnScr = false
            return
        }
        val ndcX = cx / cw
        val ndcY = cy / cw
        bossCoreScrX = (ndcX + 1f) * 0.5f
        bossCoreScrY = (1f - ndcY) * 0.5f
        bossCoreOnScr = ndcX in -1.2f..1.2f && ndcY in -1.2f..1.2f
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val margin = Ui.dp(14f)
        backBtn.rect.set(margin, margin, margin + Ui.dp(44f), margin + Ui.dp(44f))
        backBtn.textSize = Ui.dp(26f)

        val diffW = Ui.dp(92f)
        diffBtn.rect.set(w - margin - diffW, margin, w - margin, margin + Ui.dp(38f))
        diffBtn.textSize = Ui.dp(13f)

        val landscape = w > h * 1.05f
        val bw = minOf(w * 0.72f, Ui.dp(340f))

        // Menu Garage & Launch layout (Fold-responsive: landscape vs portrait)
        if (landscape) {
            val garageW = minOf(w * 0.86f, Ui.dp(620f))
            val gap = Ui.dp(10f)
            val cardW = (garageW - gap * 2f) / 3f
            val cardH = minOf(h * 0.23f, Ui.dp(72f))
            val cardTop = maxOf(h * 0.40f, Ui.dp(108f)).coerceAtMost(h * 0.48f)
            val startX = (w - garageW) * 0.5f
            upgThrusterBtn.rect.set(startX, cardTop, startX + cardW, cardTop + cardH)
            upgMissileBtn.rect.set(startX + cardW + gap, cardTop, startX + cardW * 2f + gap, cardTop + cardH)
            upgArmorBtn.rect.set(startX + (cardW + gap) * 2f, cardTop, startX + garageW, cardTop + cardH)

            val launchH = minOf(h * 0.18f, Ui.dp(58f))
            val launchTop = (cardTop + cardH + Ui.dp(12f)).coerceAtMost(h - launchH - Ui.dp(14f))
            playBtn.rect.set((w - bw) * 0.5f, launchTop, (w + bw) * 0.5f, launchTop + launchH)
            val ts = minOf(Ui.dp(13f), cardW * 0.14f)
            upgThrusterBtn.textSize = ts
            upgMissileBtn.textSize = ts
            upgArmorBtn.textSize = ts
        } else {
            val garageW = minOf(w * 0.90f, Ui.dp(420f))
            val gap = Ui.dp(8f)
            val cardW = (garageW - gap * 2f) / 3f
            val cardH = Ui.dp(68f)
            val cardTop = h * 0.48f
            val startX = (w - garageW) * 0.5f
            upgThrusterBtn.rect.set(startX, cardTop, startX + cardW, cardTop + cardH)
            upgMissileBtn.rect.set(startX + cardW + gap, cardTop, startX + cardW * 2f + gap, cardTop + cardH)
            upgArmorBtn.rect.set(startX + (cardW + gap) * 2f, cardTop, startX + garageW, cardTop + cardH)

            val launchTop = cardTop + cardH + Ui.dp(18f)
            playBtn.rect.set((w - bw) * 0.5f, launchTop, (w + bw) * 0.5f, launchTop + Ui.dp(64f))
            val ts = minOf(Ui.dp(12.5f), cardW * 0.145f)
            upgThrusterBtn.textSize = ts
            upgMissileBtn.textSize = ts
            upgArmorBtn.textSize = ts
        }

        // In-game action buttons (bottom corners, comfortable thumb reach on Fold)
        val actW = Ui.dp(92f)
        val actH = Ui.dp(54f)
        rollBtn.rect.set(margin, h - margin - actH, margin + actW, h - margin)
        rollBtn.textSize = Ui.dp(15f)
        missileBtn.rect.set(w - margin - actW, h - margin - actH, w - margin, h - margin)
        missileBtn.textSize = Ui.dp(15f)

        // Mid-run 3-card Flight Draft layout
        val panelW = minOf(w * 0.92f, if (landscape) Ui.dp(680f) else Ui.dp(390f))
        val panelH = minOf(h * 0.78f, if (landscape) Ui.dp(290f) else Ui.dp(390f))
        draftPanelRect.set((w - panelW) * 0.5f, (h - panelH) * 0.5f, (w + panelW) * 0.5f, (h + panelH) * 0.5f)

        val dPad = Ui.dp(16f)
        val dTop = draftPanelRect.top + Ui.dp(76f)
        val dBot = draftPanelRect.bottom - dPad
        if (landscape) {
            val dGap = Ui.dp(12f)
            val cW = (panelW - dPad * 2f - dGap * 2f) / 3f
            val cH = (dBot - dTop).coerceAtLeast(Ui.dp(88f))
            val dLeft = draftPanelRect.left + dPad
            draftBtn0.rect.set(dLeft, dTop, dLeft + cW, dTop + cH)
            draftBtn1.rect.set(dLeft + cW + dGap, dTop, dLeft + cW * 2f + dGap, dTop + cH)
            draftBtn2.rect.set(dLeft + (cW + dGap) * 2f, dTop, draftPanelRect.right - dPad, dTop + cH)
        } else {
            val dGap = Ui.dp(10f)
            val cH = ((dBot - dTop - dGap * 2f) / 3f).coerceAtLeast(Ui.dp(62f))
            val dLeft = draftPanelRect.left + dPad
            val dRight = draftPanelRect.right - dPad
            draftBtn0.rect.set(dLeft, dTop, dRight, dTop + cH)
            draftBtn1.rect.set(dLeft, dTop + cH + dGap, dRight, dTop + cH * 2f + dGap)
            draftBtn2.rect.set(dLeft, dTop + (cH + dGap) * 2f, dRight, dTop + cH * 3f + dGap * 2f)
        }
        draftBtn0.textSize = Ui.dp(16f)
        draftBtn1.textSize = Ui.dp(16f)
        draftBtn2.textSize = Ui.dp(16f)

        // Game Over Card
        val goW = minOf(w * 0.86f, Ui.dp(370f))
        val goH = minOf(h * 0.82f, Ui.dp(310f))
        cardRect.set((w - goW) * 0.5f, (h - goH) * 0.5f, (w + goW) * 0.5f, (h + goH) * 0.5f)
        val rW = minOf(goW * 0.82f, Ui.dp(280f))
        val rH = minOf(goH * 0.22f, Ui.dp(54f))
        retryBtn.rect.set((w - rW) * 0.5f, cardRect.bottom - rH - Ui.dp(14f), (w + rW) * 0.5f, cardRect.bottom - Ui.dp(14f))
        refreshMenuHudText()
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        val w = width.toFloat()
        val h = height.toFloat()

        when (state) {
            STATE_PLAY -> {
                drawCombatHud(c, w, h)
                synchronized(floatingText) { floatingText.draw(c, Ui.dp(18f)) }
            }
            STATE_DRAFT -> {
                drawCombatHud(c, w, h)
                hudPaint.color = 0xAA080B18.toInt()
                c.drawRect(0f, 0f, w, h, hudPaint)
                Ui.roundRect(c, draftPanelRect, Ui.dp(20f), 0xF2121834.toInt())
                Ui.textCenter(c, "FLIGHT UPGRADE DRAFT", w * 0.5f, draftPanelRect.top + Ui.dp(32f), Ui.dp(22f), 0xFF00F5D4.toInt())
                Ui.textCenter(c, "Choose 1 tactical system", w * 0.5f, draftPanelRect.top + Ui.dp(56f), Ui.dp(13f), Ui.MUTED, bold = false)
                draftBtn0.draw(c)
                draftBtn1.draw(c)
                draftBtn2.draw(c)
            }
            STATE_MENU -> {
                diffBtn.draw(c)
                val titleSz = minOf(Ui.dp(32f), h * 0.095f)
                val titleY = if (w > h) minOf(h * 0.16f, upgThrusterBtn.rect.top - Ui.dp(56f)) else h * 0.22f
                Ui.textCenter(c, "ACE CANYON 3D", w * 0.5f, titleY, titleSz)
                Ui.textCenter(
                    c,
                    hudMenuBestCoins,
                    w * 0.5f,
                    titleY + titleSz * 1.05f,
                    minOf(Ui.dp(15f), h * 0.048f),
                    0xFFFFD166.toInt()
                )
                Ui.textCenter(
                    c,
                    "GARAGE UPGRADES",
                    w * 0.5f,
                    upgThrusterBtn.rect.top - Ui.dp(14f),
                    Ui.dp(11f),
                    Ui.MUTED
                )
                upgThrusterBtn.draw(c)
                upgMissileBtn.draw(c)
                upgArmorBtn.draw(c)
                playBtn.draw(c)
            }
            STATE_OVER -> {
                Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
                Ui.textCenter(c, "SQUADRON DOWN!", w * 0.5f, cardRect.top + Ui.dp(42f), Ui.dp(25f), 0xFFFF5C8A.toInt())
                Ui.textCenter(c, hudOverScore, w * 0.5f, cardRect.top + Ui.dp(88f), Ui.dp(24f))
                Ui.textCenter(
                    c,
                    hudOverDetails,
                    w * 0.5f,
                    cardRect.top + Ui.dp(124f),
                    Ui.dp(13f),
                    Ui.MUTED,
                    bold = false
                )
                Ui.textCenter(c, hudOverBest, w * 0.5f, cardRect.top + Ui.dp(158f), Ui.dp(16f), 0xFFFFD166.toInt())
                retryBtn.draw(c)
            }
        }
    }

    private fun drawCombatHud(c: Canvas, w: Float, h: Float) {
        val locksNow: Int
        synchronized(combatLock) {
            locksNow = lockCount
            // Lock-on diamond brackets on enemies & boss turrets
            for (i in 0 until MAX_ENEMIES) {
                if (eActive[i] && eOnScr[i] && (eLocked[i] || eLockProg[i] > 0.08f)) {
                    drawLockDiamond(c, eScrX[i] * w, eScrY[i] * h, eLocked[i], eLockProg[i])
                }
            }
            if (bossActive) {
                for (t in 0 until BOSS_TURRETS) {
                    if (btAlive[t] && btOnScr[t] && (btLocked[t] || btLockProg[t] > 0.08f)) {
                        drawLockDiamond(c, btScrX[t] * w, btScrY[t] * h, btLocked[t], btLockProg[t])
                    }
                }
                if (bossCoreOnScr && (bossCoreLocked || bossCoreLockProg > 0.08f)) {
                    drawLockDiamond(c, bossCoreScrX * w, bossCoreScrY * h, bossCoreLocked, bossCoreLockProg)
                }
            }
        }

        // Aim reticle in 3D space
        if (aimOnScr) {
            val rx = aimScrX * w
            val ry = aimScrY * h
            val r = Ui.dp(18f)
            hudStroke.strokeWidth = Ui.dp(2f)
            hudStroke.color = if (locksNow > 0) 0xFFFF9F1C.toInt() else 0xAA00F5D4.toInt()
            c.drawCircle(rx, ry, r, hudStroke)
            c.drawLine(rx - r * 1.35f, ry, rx - r * 0.65f, ry, hudStroke)
            c.drawLine(rx + r * 0.65f, ry, rx + r * 1.35f, ry, hudStroke)
            c.drawLine(rx, ry - r * 1.35f, rx, ry - r * 0.65f, hudStroke)
            c.drawLine(rx, ry + r * 0.65f, rx, ry + r * 1.35f, hudStroke)
        }

        // Top score & wave (zero-allocation CharArray + pre-allocated FontMetrics)
        val waveScoreLen = formatWaveScoreChars(wave, score)
        drawCenteredChars(c, hudChars, waveScoreLen, w * 0.5f, Ui.dp(28f), Ui.dp(20f), 0xFFFFD166.toInt())

        // Shield bar (zero string-repeat allocation)
        val barW = minOf(w * 0.38f, Ui.dp(170f))
        val barH = Ui.dp(10f)
        barBgRect.set((w - barW) * 0.5f, Ui.dp(46f), (w + barW) * 0.5f, Ui.dp(46f) + barH)
        Ui.roundRect(c, barBgRect, Ui.dp(5f), 0x8812162E.toInt())
        val frac = (hp.toFloat() / maxHp.coerceAtLeast(1)).coerceIn(0f, 1f)
        barFgRect.set(barBgRect.left, barBgRect.top, barBgRect.left + barW * frac, barBgRect.bottom)
        val hpCol = when {
            rollTimer > 0f -> 0xFF00F5D4.toInt()
            frac > 0.45f -> 0xFF2EB872.toInt()
            else -> 0xFFFF5C8A.toInt()
        }
        Ui.roundRect(c, barFgRect, Ui.dp(5f), hpCol)

        // Boss health bar
        if (bossActive) {
            val bW = minOf(w * 0.62f, Ui.dp(280f))
            bossBarBgRect.set((w - bW) * 0.5f, Ui.dp(68f), (w + bW) * 0.5f, Ui.dp(78f))
            Ui.roundRect(c, bossBarBgRect, Ui.dp(5f), 0xAA1A1028.toInt())
            val bFrac = (bossCoreHp.toFloat() / bossCoreMaxHp.coerceAtLeast(1)).coerceIn(0f, 1f)
            bossBarFgRect.set(bossBarBgRect.left, bossBarBgRect.top, bossBarBgRect.left + bW * bFrac, bossBarBgRect.bottom)
            val tAlive = bossTurretsAliveCount.coerceIn(0, BOSS_TURRETS)
            Ui.roundRect(
                c,
                bossBarFgRect,
                Ui.dp(5f),
                if (tAlive == 0) 0xFF00F5D4.toInt() else 0xFFFF006E.toInt()
            )
            Ui.textCenter(
                c,
                TURRET_STATUS_LABELS[tAlive],
                w * 0.5f,
                Ui.dp(92f),
                Ui.dp(11f),
                if (tAlive == 0) 0xFF00F5D4.toInt() else 0xFFFF9F1C.toInt()
            )
        } else if (boostTimer > 0f) {
            val streakLabel = AFTERBURNER_LABELS[ringStreak.coerceIn(0, AFTERBURNER_LABELS.size - 1)]
            Ui.textCenter(c, streakLabel, w * 0.5f, Ui.dp(72f), Ui.dp(13f), 0xFF00F5D4.toInt())
        }

        if (waveBannerTimer > 0f) {
            Ui.textCenter(c, waveBannerText, w * 0.5f, h * 0.25f, Ui.dp(26f), 0xFFFFD166.toInt())
        }

        // Action buttons (zero-allocation cached label lookup)
        rollBtn.enabled = rollCd <= 0f && rollTimer <= 0f
        rollBtn.color = if (rollTimer > 0f) 0xFF00F5D4.toInt() else if (rollBtn.enabled) 0xFF00B4D8.toInt() else Ui.CARD
        rollBtn.label = when {
            rollTimer > 0f -> "ROLL!"
            rollBtn.enabled -> "ROLL"
            else -> ROLL_CD_LABELS[(rollCd * 10f).toInt().coerceIn(0, ROLL_CD_LABELS.size - 1)]
        }
        rollBtn.draw(c)

        missileBtn.enabled = locksNow > 0
        missileBtn.color = if (locksNow > 0) 0xFFFF9F1C.toInt() else Ui.CARD
        missileBtn.label = if (locksNow > 0) {
            MSL_LOCKED_LABELS[locksNow.coerceIn(0, MSL_LOCKED_LABELS.size - 1)]
        } else {
            MSL_EMPTY_LABELS[maxLocks.coerceIn(0, MSL_EMPTY_LABELS.size - 1)]
        }
        missileBtn.draw(c)
    }

    private fun drawCenteredChars(c: Canvas, buf: CharArray, len: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val p = Ui.text
        p.textSize = size
        p.color = color
        p.textAlign = Paint.Align.CENTER
        p.getFontMetrics(hudFontMetrics)
        c.drawText(buf, 0, len, cx, cy - (hudFontMetrics.ascent + hudFontMetrics.descent) * 0.5f, p)
    }

    private fun formatWaveScoreChars(wVal: Int, sVal: Int): Int {
        var pos = putAscii(0, "WAVE ")
        pos = putInt(pos, wVal)
        pos = putAscii(pos, "  ·  ")
        pos = putInt(pos, sVal)
        return pos
    }

    private fun putAscii(start: Int, s: String): Int {
        var pos = start
        val max = hudChars.size
        for (i in 0 until s.length) {
            if (pos >= max) break
            hudChars[pos++] = s[i]
        }
        return pos
    }

    private fun putInt(start: Int, raw: Int): Int {
        var pos = start
        val max = hudChars.size
        if (pos >= max) return pos
        var v = raw.coerceAtLeast(0)
        if (v == 0) {
            hudChars[pos++] = '0'
            return pos
        }
        var n = v
        var digits = 0
        while (n > 0) {
            digits++
            n /= 10
        }
        val end = (pos + digits).coerceAtMost(max)
        var writeIdx = pos + digits - 1
        n = v
        while (n > 0 && writeIdx >= pos) {
            val ch = ('0'.code + (n % 10)).toChar()
            if (writeIdx < max) hudChars[writeIdx] = ch
            writeIdx--
            n /= 10
        }
        return end
    }

    private fun drawLockDiamond(c: Canvas, cx: Float, cy: Float, locked: Boolean, prog: Float) {
        val r = if (locked) Ui.dp(18f) else Ui.dp(26f - prog * 8f)
        hudStroke.strokeWidth = Ui.dp(if (locked) 2.5f else 1.8f)
        hudStroke.color = if (locked) 0xFFFF9F1C.toInt() else 0xCCFFFFFF.toInt()
        c.drawLine(cx, cy - r, cx + r, cy, hudStroke)
        c.drawLine(cx + r, cy, cx, cy + r, hudStroke)
        c.drawLine(cx, cy + r, cx - r, cy, hudStroke)
        c.drawLine(cx - r, cy, cx, cy - r, hudStroke)
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.items.clear()
        touchSet.items.add(backBtn)
        when (state) {
            STATE_MENU -> {
                touchSet.items.add(diffBtn)
                touchSet.items.add(upgThrusterBtn)
                touchSet.items.add(upgMissileBtn)
                touchSet.items.add(upgArmorBtn)
                touchSet.items.add(playBtn)
            }
            STATE_PLAY -> {
                touchSet.items.add(rollBtn)
                touchSet.items.add(missileBtn)
            }
            STATE_DRAFT -> {
                touchSet.items.add(draftBtn0)
                touchSet.items.add(draftBtn1)
                touchSet.items.add(draftBtn2)
            }
            STATE_OVER -> touchSet.items.add(retryBtn)
        }
        if (touchSet.onTouch(e, app)) return true

        if (state == STATE_PLAY) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fingerDown = true
                    lastX = e.x
                    lastY = e.y
                    val now = System.currentTimeMillis()
                    if (now - lastTapMs < 290L && hypot(e.x - lastTapX, e.y - lastTapY) < Ui.dp(75f)) {
                        triggerBarrelRoll()
                        lastTapMs = 0L
                    } else {
                        lastTapMs = now
                        lastTapX = e.x
                        lastTapY = e.y
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - lastX
                    val dy = e.y - lastY
                    lastX = e.x
                    lastY = e.y
                    val sens = 0.022f + thrusterLvl * 0.0012f
                    tx = (tx + dx * sens).coerceIn(-6.8f, 6.8f)
                    ty = (ty - dy * sens * 0.85f).coerceIn(-3.4f, 4.2f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    fingerDown = false
                    if (lockCount > 0) {
                        launchLockedMissiles()
                    }
                    fingerHoldTime = 0f
                }
            }
        }
        return true
    }
}
