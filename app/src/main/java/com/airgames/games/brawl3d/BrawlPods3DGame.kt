// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.brawl3d

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.Matrix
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
import kotlin.math.*
import kotlin.random.Random

/**
 * Brawl Pods 3D — Brawl Stars inspired 3D twin-stick arena brawler!
 * Features 4 distinct heroes, twin-stick + 1-hand tap auto-aim fallback,
 * destructible cover walls, Gem Grab 3v3 & Showdown battle royale,
 * Coin Garage upgrades, Power-Up Crates, AI bots, and host-authoritative LAN MP (2-6).
 */
class BrawlPods3DGame(app: AppView, session: Session) : Game3D(app, session) {

    data class HeroSpec(
        val id: Int,
        val name: String,
        val role: String,
        val color: Int,
        val accentColor: Int,
        val maxHp: Int,
        val moveSpeed: Float,
        val fireCd: Float,
        val damage: Int,
        val projSpeed: Float,
        val projRange: Float,
        val pellets: Int,
        val spreadDeg: Float,
        val projRadius: Float,
        val superDamage: Int,
        val superChargePerHit: Float,
        val superLabel: String
    )

    companion object {
        val INFO = GameInfo(
            id = "brawl3d",
            name = "Brawl Pods 3D",
            tagline = "3D hero arena brawler + LAN MP",
            color = 0xFFFF006E.toInt(),
            singlePlayer = true,
            multiPlayer = true,
            maxPlayers = 6,
            category = "3D"
        ) { a, s -> BrawlPods3DGame(a, s) }

        const val HERO_BLASTER = 0
        const val HERO_TANK = 1
        const val HERO_SNIPER = 2
        const val HERO_ASSASSIN = 3
        const val HERO_COUNT = 4

        const val MODE_GEM_GRAB = 0
        const val MODE_SHOWDOWN = 1

        const val UPGRADE_KEY = "brawl_power"
        const val MAX_POWER_LEVEL = 5

        private const val STATE_MENU = 0
        private const val STATE_PLAY = 1
        private const val STATE_OVER = 2

        private const val MAX_PODS = 6
        private const val MAX_PROJS = 48
        private const val MAX_DROPS = 32
        private const val MAX_WALLS = 16
        private const val MAX_CRATES = 4
        private const val MAX_RINGS = 8

        private const val DROP_GEM = 0
        private const val DROP_CUBE = 1

        private const val ARENA_HALF_W = 18f
        private const val ARENA_HALF_Z = 14f
        private const val POD_RADIUS = 0.72f
        private const val GEM_WIN_THRESHOLD = 10
        private const val GEM_HOLD_DURATION = 15f
        private const val MATCH_TIME_LIMIT = 120f

        private val HERO_SPECS = arrayOf(
            HeroSpec(
                id = HERO_BLASTER,
                name = "Blaster",
                role = "Rapid Twin Bolts",
                color = 0xFF00B4D8.toInt(),
                accentColor = 0xFF00F5D4.toInt(),
                maxHp = 3200,
                moveSpeed = 7.4f,
                fireCd = 0.24f,
                damage = 340,
                projSpeed = 24f,
                projRange = 13.5f,
                pellets = 2,
                spreadDeg = 6f,
                projRadius = 0.30f,
                superDamage = 480,
                superChargePerHit = 14f,
                superLabel = "HYPER VOLLEY"
            ),
            HeroSpec(
                id = HERO_TANK,
                name = "Tank",
                role = "Heavy Cone Blast",
                color = 0xFFFF595E.toInt(),
                accentColor = 0xFFFFBE0B.toInt(),
                maxHp = 5200,
                moveSpeed = 6.3f,
                fireCd = 0.56f,
                damage = 280,
                projSpeed = 20f,
                projRange = 8.2f,
                pellets = 5,
                spreadDeg = 34f,
                projRadius = 0.36f,
                superDamage = 950,
                superChargePerHit = 10f,
                superLabel = "SEISMIC LEAP"
            ),
            HeroSpec(
                id = HERO_SNIPER,
                name = "Sniper",
                role = "Long Rail Shot",
                color = 0xFF9B5DE5.toInt(),
                accentColor = 0xFFF15BB5.toInt(),
                maxHp = 2500,
                moveSpeed = 7.2f,
                fireCd = 0.72f,
                damage = 1150,
                projSpeed = 38f,
                projRange = 21.0f,
                pellets = 1,
                spreadDeg = 0f,
                projRadius = 0.28f,
                superDamage = 1550,
                superChargePerHit = 34f,
                superLabel = "PIERCING BEAM"
            ),
            HeroSpec(
                id = HERO_ASSASSIN,
                name = "Dash Assassin",
                role = "Fast Blade Burst",
                color = 0xFFFF006E.toInt(),
                accentColor = 0xFFFFD166.toInt(),
                maxHp = 3400,
                moveSpeed = 8.7f,
                fireCd = 0.26f,
                damage = 460,
                projSpeed = 26f,
                projRange = 6.0f,
                pellets = 2,
                spreadDeg = 18f,
                projRadius = 0.44f,
                superDamage = 1100,
                superChargePerHit = 20f,
                superLabel = "DASH STRIKE"
            )
        )

        /** Pure-Kotlin hero spec lookup (testable on JVM). */
        @JvmStatic
        fun heroSpec(id: Int): HeroSpec = HERO_SPECS[id.coerceIn(0, HERO_COUNT - 1)]

        /** Pure-Kotlin Super charge accumulation math (testable on JVM). */
        @JvmStatic
        @JvmOverloads
        fun computeSuperCharge(
            currentCharge: Float,
            damageDealt: Int,
            heroId: Int,
            isSuperAttack: Boolean = false
        ): Float {
            val safeCharge = if (currentCharge.isFinite()) currentCharge else 0f
            val clamped = safeCharge.coerceIn(0f, 100f)
            if (damageDealt <= 0) return clamped
            val spec = heroSpec(heroId)
            val baseRef = spec.damage.coerceAtLeast(1).toFloat()
            val ratio = (damageDealt.toFloat() / baseRef).coerceIn(0.25f, 3.0f)
            val factor = if (isSuperAttack) 0.25f else 1.0f
            return (clamped + spec.superChargePerHit * ratio * factor).coerceIn(0f, 100f)
        }

        /** Pure-Kotlin upgraded damage calculation factoring Garage Power + mid-match Power Cubes. */
        @JvmStatic
        fun effectiveDamage(baseDamage: Int, garagePowerLevel: Int, matchPowerCubes: Int): Int {
            val gMul = 1f + garagePowerLevel.coerceIn(0, MAX_POWER_LEVEL) * 0.08f
            val cMul = 1f + matchPowerCubes.coerceAtLeast(0) * 0.14f
            return (baseDamage * gMul * cMul).roundToInt().coerceAtLeast(1)
        }

        /** Pure-Kotlin upgraded Max HP calculation factoring Garage Power + mid-match Power Cubes. */
        @JvmStatic
        fun effectiveMaxHp(baseHp: Int, garagePowerLevel: Int, matchPowerCubes: Int): Int {
            val gMul = 1f + garagePowerLevel.coerceIn(0, MAX_POWER_LEVEL) * 0.08f
            val cubeBonus = matchPowerCubes.coerceAtLeast(0) * 260f
            return (baseHp * gMul + cubeBonus).roundToInt().coerceAtLeast(100)
        }

        /** Pure-Kotlin Coin Garage upgrade cost curve. */
        @JvmStatic
        fun upgradeCostForLevel(currentLevel: Int): Int =
            40 + currentLevel.coerceIn(0, MAX_POWER_LEVEL) * 35

        // Symmetric cover layout [x, z, halfW, halfD, isMetal]
        private val WALL_LAYOUT = arrayOf(
            floatArrayOf(-5.5f, -3.8f, 1.0f, 0.9f, 0f),
            floatArrayOf(5.5f, -3.8f, 1.0f, 0.9f, 0f),
            floatArrayOf(-5.5f, 3.8f, 1.0f, 0.9f, 0f),
            floatArrayOf(5.5f, 3.8f, 1.0f, 0.9f, 0f),
            floatArrayOf(-9.5f, 0.0f, 0.9f, 1.6f, 1f),
            floatArrayOf(9.5f, 0.0f, 0.9f, 1.6f, 1f),
            floatArrayOf(0.0f, -6.4f, 1.6f, 0.85f, 1f),
            floatArrayOf(0.0f, 6.4f, 1.6f, 0.85f, 1f),
            floatArrayOf(-12.5f, -7.8f, 1.1f, 1.0f, 0f),
            floatArrayOf(12.5f, -7.8f, 1.1f, 1.0f, 0f),
            floatArrayOf(-12.5f, 7.8f, 1.1f, 1.0f, 0f),
            floatArrayOf(12.5f, 7.8f, 1.1f, 1.0f, 0f),
            floatArrayOf(-3.2f, -9.8f, 0.95f, 0.95f, 0f),
            floatArrayOf(3.2f, -9.8f, 0.95f, 0.95f, 0f),
            floatArrayOf(-3.2f, 9.8f, 0.95f, 0.95f, 0f),
            floatArrayOf(3.2f, 9.8f, 0.95f, 0.95f, 0f)
        )

        private val CRATE_SPOTS_X = floatArrayOf(-11.2f, 11.2f, -11.2f, 11.2f)
        private val CRATE_SPOTS_Z = floatArrayOf(-3.4f, -3.4f, 3.4f, 3.4f)

        private val GEM_SPAWN_X = floatArrayOf(-14.5f, -12.0f, -14.5f, 14.5f, 12.0f, 14.5f)
        private val GEM_SPAWN_Z = floatArrayOf(-5.5f, 0.0f, 5.5f, -5.5f, 0.0f, 5.5f)

        private val SD_SPAWN_X = floatArrayOf(-14.2f, 0.0f, 14.2f, -14.2f, 0.0f, 14.2f)
        private val SD_SPAWN_Z = floatArrayOf(10.0f, 10.6f, 10.0f, -10.0f, -10.6f, -10.0f)
    }

    override val skyR = 0.05f
    override val skyG = 0.07f
    override val skyB = 0.16f
    override val fogDensity = 0.011f
    override val musicMood = SoundEngine.Mood.ACTION

    // 3D Meshes (built in onGlInit)
    private var boxMesh: Mesh3D? = null
    private var sphereMesh: Mesh3D? = null
    private var cylMesh: Mesh3D? = null
    private var ringMesh: Mesh3D? = null
    private var gemMesh: Mesh3D? = null
    private val heroMeshes = arrayOfNulls<Mesh3D>(HERO_COUNT)

    // Locks
    private val simLock = Any()
    private val hudLock = Any()

    // Game State
    @Volatile private var gameState = STATE_MENU
    @Volatile private var gameMode = MODE_GEM_GRAB
    @Volatile private var selectedHero = HERO_BLASTER
    @Volatile private var localSlot = 0
    @Volatile private var localTakeover = false
    @Volatile private var hasPlayedOnce = false
    @Volatile private var cachedBestScore = GameStats.get("brawl3d").bestScore
    @Volatile private var cachedOverToast = ""
    @Volatile private var matchTime = 0f
    @Volatile private var gemMineTimer = 1.8f
    @Volatile private var crateSpawnTimer = 5.0f
    @Volatile private var gemCountdown = -1f
    @Volatile private var gemCountdownTeam = -1
    @Volatile private var stormRadius = 23f
    @Volatile private var winnerTeam = -1
    @Volatile private var playerWon = false
    @Volatile private var finalScore = 0
    @Volatile private var localPlacement = 1
    @Volatile private var hintTimer = 0f
    @Volatile private var matchSeed = 1337

    // Pod State (fixed-size arrays for zero-alloc simulation/render)
    private val podActive = BooleanArray(MAX_PODS)
    private val podAlive = BooleanArray(MAX_PODS)
    private val podIsBot = BooleanArray(MAX_PODS)
    private val podPlayerId = IntArray(MAX_PODS) { -1 }
    private val podHero = IntArray(MAX_PODS)
    private val podPowerLv = IntArray(MAX_PODS)
    private val podTeam = IntArray(MAX_PODS)
    private val podX = FloatArray(MAX_PODS)
    private val podZ = FloatArray(MAX_PODS)
    private val podY = FloatArray(MAX_PODS)
    private val podVx = FloatArray(MAX_PODS)
    private val podVz = FloatArray(MAX_PODS)
    private val podYaw = FloatArray(MAX_PODS)
    private val podHp = IntArray(MAX_PODS)
    private val podMaxHp = IntArray(MAX_PODS)
    private val podSuper = FloatArray(MAX_PODS)
    private val podGems = IntArray(MAX_PODS)
    private val podCubes = IntArray(MAX_PODS)
    private val podKills = IntArray(MAX_PODS)
    private val podRespawn = FloatArray(MAX_PODS)
    private val podShield = FloatArray(MAX_PODS)
    private val podFireCd = FloatArray(MAX_PODS)
    private val podHitFlash = FloatArray(MAX_PODS)
    private val podStormTick = FloatArray(MAX_PODS)

    // Special Super movement state (Tank leap / Assassin dash)
    private val podDashTimer = FloatArray(MAX_PODS)
    private val podDashVx = FloatArray(MAX_PODS)
    private val podDashVz = FloatArray(MAX_PODS)
    private val podLeapTimer = FloatArray(MAX_PODS)
    private val podLeapDur = FloatArray(MAX_PODS)
    private val podLeapSx = FloatArray(MAX_PODS)
    private val podLeapSz = FloatArray(MAX_PODS)
    private val podLeapEx = FloatArray(MAX_PODS)
    private val podLeapEz = FloatArray(MAX_PODS)

    // Per-pod remote/AI input buffers
    private val podInMx = FloatArray(MAX_PODS)
    private val podInMz = FloatArray(MAX_PODS)
    private val podInAx = FloatArray(MAX_PODS)
    private val podInAz = FloatArray(MAX_PODS)
    private val podInFire = BooleanArray(MAX_PODS)
    private val podInSuper = BooleanArray(MAX_PODS)
    private val podAiTimer = FloatArray(MAX_PODS)
    private val podNames = Array(MAX_PODS) { "Bot ${it + 1}" }

    // Remote client hero preferences
    private val netPlayerHero = HashMap<Int, Int>()
    private val netPlayerPower = HashMap<Int, Int>()

    // Projectiles
    private val projActive = BooleanArray(MAX_PROJS)
    private val projOwner = IntArray(MAX_PROJS)
    private val projTeam = IntArray(MAX_PROJS)
    private val projX = FloatArray(MAX_PROJS)
    private val projZ = FloatArray(MAX_PROJS)
    private val projVx = FloatArray(MAX_PROJS)
    private val projVz = FloatArray(MAX_PROJS)
    private val projDist = FloatArray(MAX_PROJS)
    private val projMaxRange = FloatArray(MAX_PROJS)
    private val projDmg = IntArray(MAX_PROJS)
    private val projRadius = FloatArray(MAX_PROJS)
    private val projCol = IntArray(MAX_PROJS)
    private val projPiercing = BooleanArray(MAX_PROJS)
    private val projIsSuper = BooleanArray(MAX_PROJS)

    // Drops (Gems & Power Cubes)
    private val dropActive = BooleanArray(MAX_DROPS)
    private val dropKind = IntArray(MAX_DROPS)
    private val dropX = FloatArray(MAX_DROPS)
    private val dropZ = FloatArray(MAX_DROPS)
    private val dropAge = FloatArray(MAX_DROPS)

    // Destructible Cover Walls
    private val wallAlive = BooleanArray(MAX_WALLS)
    private val wallX = FloatArray(MAX_WALLS)
    private val wallZ = FloatArray(MAX_WALLS)
    private val wallHw = FloatArray(MAX_WALLS)
    private val wallHd = FloatArray(MAX_WALLS)
    private val wallMetal = BooleanArray(MAX_WALLS)
    private val wallHp = IntArray(MAX_WALLS)
    private val wallMaxHp = IntArray(MAX_WALLS)
    private val wallFlash = FloatArray(MAX_WALLS)

    // Power-Up Crates
    private val crateAlive = BooleanArray(MAX_CRATES)
    private val crateX = FloatArray(MAX_CRATES)
    private val crateZ = FloatArray(MAX_CRATES)
    private val crateHp = IntArray(MAX_CRATES)
    private val crateMaxHp = IntArray(MAX_CRATES)
    private val crateFlash = FloatArray(MAX_CRATES)

    // Expanding 3D Shockwave Rings
    private val ringActive = BooleanArray(MAX_RINGS)
    private val ringX = FloatArray(MAX_RINGS)
    private val ringZ = FloatArray(MAX_RINGS)
    private val ringLife = FloatArray(MAX_RINGS)
    private val ringMaxLife = FloatArray(MAX_RINGS)
    private val ringMaxR = FloatArray(MAX_RINGS)
    private val ringCol = IntArray(MAX_RINGS)

    // Twin-stick touch controls
    private var movePointerId = -1
    private var moveCenterX = 0f
    private var moveCenterY = 0f
    private var moveKnobX = 0f
    private var moveKnobY = 0f
    private var inputMoveX = 0f
    private var inputMoveZ = 0f

    private var aimPointerId = -1
    private var aimCenterX = 0f
    private var aimCenterY = 0f
    private var aimKnobX = 0f
    private var aimKnobY = 0f
    private var aimStartTimeNs = 0L
    private var aimDragged = false
    private var aimIsSuper = false
    private var inputAimX = 0f
    private var inputAimZ = -1f
    private var inputFiring = false
    private var queuedAutoFire = false
    private var queuedSuper = false

    // Responsive Layout Metrics
    private var stickRadius = 72f
    private var defaultMovePadX = 140f
    private var defaultMovePadY = 420f
    private var defaultAimPadX = 580f
    private var defaultAimPadY = 420f
    private var superBtnX = 480f
    private var superBtnY = 320f
    private var superBtnR = 46f
    private var isWideLayout = false

    // Pre-allocated projection & HUD snapshot buffers (zero allocation in draw/onGlFrame)
    private val tmpVec4 = FloatArray(4)
    private val tmpOut4 = FloatArray(4)
    private val podScreenX = FloatArray(MAX_PODS)
    private val podScreenY = FloatArray(MAX_PODS)
    private val podScreenVis = BooleanArray(MAX_PODS)
    private val hudPodAlive = BooleanArray(MAX_PODS)
    private val hudPodHp = IntArray(MAX_PODS)
    private val hudPodMaxHp = IntArray(MAX_PODS)
    private val hudPodTeam = IntArray(MAX_PODS)
    private val hudPodHero = IntArray(MAX_PODS)
    private val hudPodGems = IntArray(MAX_PODS)
    private val hudPodCubes = IntArray(MAX_PODS)
    private val hudPodSuper = FloatArray(MAX_PODS)
    private val hudPodShield = BooleanArray(MAX_PODS)
    private val hudPodRespawn = FloatArray(MAX_PODS)
    private var hudTeam0Gems = 0
    private var hudTeam1Gems = 0
    private var hudAliveCount = 0
    private var hudStormMeters = 23
    private var hudMatchSec = 0
    private var hudCountdownSec = -1
    private var hudCountdownTeam = -1
    private var hudLocalHp = 3200
    private var hudLocalMaxHp = 3200
    private var hudLocalSuper = 0f
    private var hudLocalCubes = 0
    private var hudLocalKills = 0
    private var hudLocalAlive = true
    private var hudLocalRespawn = 0f

    // Pre-allocated StringBuilders & Paints for zero-allocation Canvas drawing
    private val sbScore = StringBuilder(48)
    private val sbSub = StringBuilder(48)
    private val sbSuper = StringBuilder(24)
    private val sbBanner = StringBuilder(32)
    private val sbBadge = StringBuilder(16)
    private val sbOverTitle = StringBuilder(32)
    private val sbOverStats = StringBuilder(64)
    private val sbOverBest = StringBuilder(32)
    private val sbGarInfo = StringBuilder(48)
    private val sbNetInfo = StringBuilder(48)

    private val hudFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hudText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val hudSubText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.MUTED
        textAlign = Paint.Align.CENTER
    }
    private val hpBarBg = RectF()
    private val hpBarFg = RectF()
    private val hudPillRect = RectF()
    private val cardRect = RectF()
    private val toastRect = RectF()
    private val floatingText = FloatingTextPool(28)

    // Pre-allocated UI Buttons
    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val modeBtn = Button("MODE: GEM GRAB 3v3", 0xFF3A86FF.toInt()) { toggleMode() }
    private val upgradeBtn = Button("⚡ POWER LV.0", 0xFFFFBE0B.toInt()) { buyGarageUpgrade() }
    private val playBtn = Button("BRAWL!", 0xFFFF006E.toInt(), "Twin-stick or tap to auto-fire") { onPlayClicked() }
    private val retryBtn = Button("PLAY AGAIN", 0xFFFF006E.toInt()) { onPlayClicked() }
    private val heroesBtn = Button("HEROES", 0xFF262D5A.toInt()) { backToMenu() }
    private val heroBtns = Array(HERO_COUNT) { idx ->
        val sp = HERO_SPECS[idx]
        Button(sp.name, sp.color, sp.role) { selectHero(idx) }
    }
    private val touchSet = ButtonSet()

    // Networking cadence
    private var netBroadcastAccum = 0f
    private var netClientSendAccum = 0f
    private val netSb = StringBuilder(512)
    private var lastHudPostMs = 0L
    private var camX = 0f
    private var camZ = 14f
    private var statusBanner = ""
    private var statusBannerTimer = 0f
    private var simRng = Random(1337)

    init {
        refreshGarageButton()
        refreshHeroButtons()
        if (session.isOnline && !session.isHost) {
            playBtn.label = "WAITING FOR HOST"
            playBtn.sub = "Pick your hero & upgrade while host starts"
            playBtn.enabled = false
        }
        setupMenuPreviewPods()
    }

    // ---- Menu Actions ----

    private fun toggleMode() {
        if (session.isOnline && !session.isHost && !localTakeover) return
        gameMode = if (gameMode == MODE_GEM_GRAB) MODE_SHOWDOWN else MODE_GEM_GRAB
        modeBtn.label = if (gameMode == MODE_GEM_GRAB) "MODE: GEM GRAB 3v3" else "MODE: SHOWDOWN"
        modeBtn.color = if (gameMode == MODE_GEM_GRAB) 0xFF3A86FF.toInt() else 0xFFFF595E.toInt()
        SoundEngine.click()
        app.postInvalidate()
    }

    private fun selectHero(idx: Int) {
        selectedHero = idx.coerceIn(0, HERO_COUNT - 1)
        refreshHeroButtons()
        SoundEngine.click()
        if (session.isOnline && !session.isHost) {
            val lv = Progression.getUpgradeLevel(UPGRADE_KEY)
            val myName = Session.clean(session.nameOf(session.localId))
            session.sendToHost("h|${session.localId}|$selectedHero|$lv|$myName")
        }
        app.postInvalidate()
    }

    private fun buyGarageUpgrade() {
        val cur = Progression.getUpgradeLevel(UPGRADE_KEY)
        if (cur >= MAX_POWER_LEVEL) {
            SoundEngine.tap()
            showFloatingCenter("MAX POWER!", 0xFFFFD166.toInt())
            return
        }
        val cost = upgradeCostForLevel(cur)
        if (Progression.upgradeItem(UPGRADE_KEY, MAX_POWER_LEVEL, cost)) {
            SoundEngine.perfect(cur + 1)
            SoundEngine.haptic(app, heavy = true)
            refreshGarageButton()
            showFloatingCenter("POWER LV.${cur + 1}!", 0xFFFFBE0B.toInt())
            if (session.isOnline && !session.isHost) {
                val lv = Progression.getUpgradeLevel(UPGRADE_KEY)
                val myName = Session.clean(session.nameOf(session.localId))
                session.sendToHost("h|${session.localId}|$selectedHero|$lv|$myName")
            }
        } else {
            SoundEngine.hit()
            showFloatingCenter("NEED $cost COINS", 0xFFFF5C8A.toInt())
        }
        app.postInvalidate()
    }

    private fun refreshGarageButton() {
        val lv = Progression.getUpgradeLevel(UPGRADE_KEY).coerceIn(0, MAX_POWER_LEVEL)
        if (lv >= MAX_POWER_LEVEL) {
            upgradeBtn.label = "⚡ POWER MAX LV.$MAX_POWER_LEVEL"
            upgradeBtn.sub = "+40% HP & DMG"
            upgradeBtn.color = 0xFF2EB872.toInt()
        } else {
            val cost = upgradeCostForLevel(lv)
            upgradeBtn.label = "⚡ POWER LV.$lv → ${lv + 1}"
            upgradeBtn.sub = "Cost: $cost coins (+8% HP/DMG)"
            upgradeBtn.color = if (Progression.coins >= cost) 0xFFFFBE0B.toInt() else 0xFF39426A.toInt()
        }
    }

    private fun refreshHeroButtons() {
        for (i in 0 until HERO_COUNT) {
            val sp = HERO_SPECS[i]
            heroBtns[i].color = if (i == selectedHero) sp.color else 0xFF1C2246.toInt()
        }
    }

    private fun backToMenu() {
        if (session.isOnline && !session.isHost && !localTakeover) {
            // Guest stays synced with host if host returns, or enters local menu preview
            gameState = STATE_MENU
        } else {
            synchronized(simLock) {
                gameState = STATE_MENU
                setupMenuPreviewPods()
            }
            if (session.isOnline && session.isHost && !localTakeover) {
                session.broadcast("m")
            }
        }
        refreshGarageButton()
        app.postInvalidate()
    }

    private fun onPlayClicked() {
        if (session.isOnline && !session.isHost && !localTakeover) return
        val seed = Random.nextInt(1000, 999999)
        startMatchHost(seed)
    }

    private fun setupMenuPreviewPods() {
        for (i in 0 until MAX_PODS) {
            podActive[i] = i < 4
            podAlive[i] = i < 4
            podHero[i] = i % HERO_COUNT
            podTeam[i] = if (i < 2) 0 else 1
            podX[i] = cos(i * 1.57f) * 5.2f
            podZ[i] = sin(i * 1.57f) * 4.2f
            podY[i] = 0f
            podYaw[i] = i * 90f
            podHp[i] = HERO_SPECS[i % HERO_COUNT].maxHp
            podMaxHp[i] = HERO_SPECS[i % HERO_COUNT].maxHp
        }
        for (w in 0 until MAX_WALLS) {
            val wl = WALL_LAYOUT[w]
            wallAlive[w] = true
            wallX[w] = wl[0]; wallZ[w] = wl[1]; wallHw[w] = wl[2]; wallHd[w] = wl[3]
            wallMetal[w] = wl[4] > 0.5f
            wallMaxHp[w] = if (wallMetal[w]) 1800 else 1100
            wallHp[w] = wallMaxHp[w]
        }
        for (c in 0 until MAX_CRATES) crateAlive[c] = false
        for (d in 0 until MAX_DROPS) dropActive[d] = false
        for (p in 0 until MAX_PROJS) projActive[p] = false
        for (r in 0 until MAX_RINGS) ringActive[r] = false
    }

    private fun startMatchHost(seed: Int) {
        synchronized(simLock) {
            if (!session.isOnline || session.isHost) localTakeover = false
            matchSeed = seed
            simRng = Random(seed)
            resetArenaEntities()

            // Assign players to slots 0..5
            val plist = session.players.sortedBy { it.id }
            var assignedLocal = 0
            for (s in 0 until MAX_PODS) {
                podActive[s] = true
                podAlive[s] = true
                podGems[s] = 0
                podCubes[s] = 0
                podKills[s] = 0
                podSuper[s] = 0f
                podRespawn[s] = 0f
                podShield[s] = 1.6f
                podFireCd[s] = 0f
                podHitFlash[s] = 0f
                podDashTimer[s] = 0f
                podLeapTimer[s] = 0f
                podInMx[s] = 0f; podInMz[s] = 0f
                podInAx[s] = 0f; podInAz[s] = -1f
                podInFire[s] = false; podInSuper[s] = false

                if (s < plist.size) {
                    val pl = plist[s]
                    podIsBot[s] = false
                    podPlayerId[s] = pl.id
                    podNames[s] = pl.name
                    if (pl.id == session.localId) {
                        assignedLocal = s
                        podHero[s] = selectedHero
                        podPowerLv[s] = Progression.getUpgradeLevel(UPGRADE_KEY)
                    } else {
                        podHero[s] = netPlayerHero[pl.id] ?: ((s + 1) % HERO_COUNT)
                        podPowerLv[s] = netPlayerPower[pl.id] ?: 0
                    }
                } else {
                    podIsBot[s] = true
                    podPlayerId[s] = -1
                    podHero[s] = (s + simRng.nextInt(HERO_COUNT)) % HERO_COUNT
                    podPowerLv[s] = (Progression.difficulty).coerceIn(0, 3)
                    podNames[s] = "Bot ${HERO_SPECS[podHero[s]].name.take(5)}"
                }
                podTeam[s] = if (gameMode == MODE_GEM_GRAB) (if (s < 3) 0 else 1) else s
                placePodAtSpawn(s)
                val sp = heroSpec(podHero[s])
                val mhp = effectiveMaxHp(sp.maxHp, podPowerLv[s], 0)
                podMaxHp[s] = mhp
                podHp[s] = mhp
            }
            localSlot = assignedLocal

            if (gameMode == MODE_SHOWDOWN) {
                for (c in 0 until 2) spawnCrateAt(c * 2)
            } else {
                spawnCrateAt(0); spawnCrateAt(3)
            }

            matchTime = 0f
            gemMineTimer = 1.6f
            crateSpawnTimer = 10f
            gemCountdown = -1f
            gemCountdownTeam = -1
            stormRadius = 23f
            winnerTeam = -1
            playerWon = false
            finalScore = 0
            localPlacement = 1
            hintTimer = 5.5f
            gameState = STATE_PLAY
            camX = podX[localSlot]
            camZ = podZ[localSlot] + 13f
            netBroadcastAccum = 0.05f
            if (session.isOnline && session.isHost) {
                broadcastMatchStart()
            }
        }

        clearControls()
        if (hasPlayedOnce) {
            GameStats.recordPlayStart("brawl3d", "3D")
        }
        hasPlayedOnce = true
        SoundEngine.boost()
        app.postInvalidate()
    }

    private fun resetArenaEntities() {
        for (w in 0 until MAX_WALLS) {
            val wl = WALL_LAYOUT[w]
            wallAlive[w] = true
            wallX[w] = wl[0]; wallZ[w] = wl[1]; wallHw[w] = wl[2]; wallHd[w] = wl[3]
            wallMetal[w] = wl[4] > 0.5f
            wallMaxHp[w] = if (wallMetal[w]) 1800 else 1100
            wallHp[w] = wallMaxHp[w]
            wallFlash[w] = 0f
        }
        for (c in 0 until MAX_CRATES) crateAlive[c] = false
        for (d in 0 until MAX_DROPS) dropActive[d] = false
        for (p in 0 until MAX_PROJS) projActive[p] = false
        for (r in 0 until MAX_RINGS) ringActive[r] = false
    }

    private fun placePodAtSpawn(s: Int) {
        if (gameMode == MODE_GEM_GRAB) {
            // Team 0 left (-x), Team 1 right (+x)
            podX[s] = GEM_SPAWN_X[s]
            podZ[s] = GEM_SPAWN_Z[s]
            podYaw[s] = if (podTeam[s] == 0) -90f else 90f
        } else {
            podX[s] = SD_SPAWN_X[s]
            podZ[s] = SD_SPAWN_Z[s]
            podYaw[s] = atan2(-podX[s], -podZ[s]) * (180f / PI.toFloat())
        }
        podY[s] = 0f
        podVx[s] = 0f
        podVz[s] = 0f
    }

    private fun spawnCrateAt(slot: Int) {
        val c = slot.coerceIn(0, MAX_CRATES - 1)
        crateAlive[c] = true
        crateX[c] = CRATE_SPOTS_X[c]
        crateZ[c] = CRATE_SPOTS_Z[c]
        crateMaxHp[c] = 1600
        crateHp[c] = 1600
        crateFlash[c] = 0f
    }

    private fun clearControls() {
        movePointerId = -1
        aimPointerId = -1
        inputMoveX = 0f
        inputMoveZ = 0f
        inputFiring = false
        queuedAutoFire = false
        queuedSuper = false
        aimIsSuper = false
    }

    // ---- Networking ----

    private fun broadcastMatchStart() {
        netSb.setLength(0)
        netSb.append("go|").append(gameMode).append('|').append(matchSeed)
        for (s in 0 until MAX_PODS) {
            netSb.append('|').append(podPlayerId[s]).append(',')
                .append(podHero[s]).append(',')
                .append(podPowerLv[s]).append(',')
                .append(Session.clean(podNames[s]))
        }
        session.broadcast(netSb.toString())
    }

    private fun broadcastHostState() {
        netSb.setLength(0)
        netSb.append("s|").append(gameMode)
            .append('|').append((matchTime * 10f).roundToInt())
            .append('|').append((gemCountdown * 10f).roundToInt())
            .append('|').append(gemCountdownTeam)
            .append('|').append((stormRadius * 10f).roundToInt())
            .append('|').append(gameState)
            .append('|').append(winnerTeam)
            .append('|')

        for (s in 0 until MAX_PODS) {
            if (s > 0) netSb.append(';')
            netSb.append(if (podAlive[s]) 1 else 0).append(',')
                .append((podX[s] * 100f).roundToInt()).append(',')
                .append((podZ[s] * 100f).roundToInt()).append(',')
                .append((podY[s] * 100f).roundToInt()).append(',')
                .append(podYaw[s].roundToInt()).append(',')
                .append(podHp[s]).append(',')
                .append(podMaxHp[s]).append(',')
                .append(podSuper[s].roundToInt()).append(',')
                .append(podGems[s]).append(',')
                .append(podCubes[s]).append(',')
                .append(podKills[s]).append(',')
                .append((podRespawn[s] * 10f).roundToInt()).append(',')
                .append(if (podShield[s] > 0f) 1 else 0)
        }
        netSb.append('|')
        var wallMask = 0
        for (w in 0 until MAX_WALLS) if (wallAlive[w]) wallMask = wallMask or (1 shl w)
        netSb.append(wallMask).append('|')
        for (c in 0 until MAX_CRATES) {
            if (c > 0) netSb.append(';')
            netSb.append(if (crateAlive[c]) crateHp[c] else 0)
        }
        netSb.append('|')
        var firstDrop = true
        for (d in 0 until MAX_DROPS) {
            if (!dropActive[d]) continue
            if (!firstDrop) netSb.append(';')
            firstDrop = false
            netSb.append(dropKind[d]).append(',')
                .append((dropX[d] * 10f).roundToInt()).append(',')
                .append((dropZ[d] * 10f).roundToInt())
        }
        netSb.append('|')
        var firstProj = true
        for (p in 0 until MAX_PROJS) {
            if (!projActive[p]) continue
            if (!firstProj) netSb.append(';')
            firstProj = false
            netSb.append(projOwner[p]).append(',')
                .append((projX[p] * 10f).roundToInt()).append(',')
                .append((projZ[p] * 10f).roundToInt()).append(',')
                .append(if (projIsSuper[p]) 1 else 0)
        }
        session.broadcast(netSb.toString())
    }

    override fun onNetMessage(from: Int, msg: String) {
        val parts = msg.split('|')
        if (parts.isEmpty()) return
        when (parts[0]) {
            "h" -> if (session.isHost && parts.size >= 5) {
                val pid = parts[1].toIntOrNull() ?: from
                val hId = (parts[2].toIntOrNull() ?: 0).coerceIn(0, HERO_COUNT - 1)
                val pLv = (parts[3].toIntOrNull() ?: 0).coerceIn(0, MAX_POWER_LEVEL)
                netPlayerHero[pid] = hId
                netPlayerPower[pid] = pLv
            }
            "i" -> if (session.isHost && parts.size >= 6) {
                synchronized(simLock) {
                    val slot = findSlotByPlayerId(from)
                    if (slot >= 0) {
                        podInMx[slot] = ((parts[1].toIntOrNull() ?: 0) / 100f).coerceIn(-1f, 1f)
                        podInMz[slot] = ((parts[2].toIntOrNull() ?: 0) / 100f).coerceIn(-1f, 1f)
                        podInAx[slot] = ((parts[3].toIntOrNull() ?: 0) / 100f).coerceIn(-1f, 1f)
                        podInAz[slot] = ((parts[4].toIntOrNull() ?: 0) / 100f).coerceIn(-1f, 1f)
                        val bits = parts[5].toIntOrNull() ?: 0
                        podInFire[slot] = (bits and 1) != 0
                        if ((bits and 2) != 0) podInSuper[slot] = true
                    }
                }
            }
            "go" -> if (!session.isHost && parts.size >= 3 + MAX_PODS) {
                synchronized(simLock) {
                    gameMode = (parts[1].toIntOrNull() ?: 0).coerceIn(0, 1)
                    matchSeed = parts[2].toIntOrNull() ?: 1337
                    resetArenaEntities()
                    for (s in 0 until MAX_PODS) {
                        val sp = parts[3 + s].split(',')
                        podActive[s] = true
                        podAlive[s] = true
                        podPlayerId[s] = sp.getOrNull(0)?.toIntOrNull() ?: -1
                        podIsBot[s] = podPlayerId[s] < 0
                        podHero[s] = (sp.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, HERO_COUNT - 1)
                        podPowerLv[s] = (sp.getOrNull(2)?.toIntOrNull() ?: 0).coerceIn(0, MAX_POWER_LEVEL)
                        podNames[s] = sp.getOrNull(3) ?: "Pod ${s + 1}"
                        podTeam[s] = if (gameMode == MODE_GEM_GRAB) (if (s < 3) 0 else 1) else s
                        if (podPlayerId[s] == session.localId) localSlot = s
                        placePodAtSpawn(s)
                        val hs = heroSpec(podHero[s])
                        podMaxHp[s] = effectiveMaxHp(hs.maxHp, podPowerLv[s], 0)
                        podHp[s] = podMaxHp[s]
                        podSuper[s] = 0f
                        podGems[s] = 0
                        podCubes[s] = 0
                        podKills[s] = 0
                    }
                    matchTime = 0f
                    gemCountdown = -1f
                    stormRadius = 23f
                    winnerTeam = -1
                    localPlacement = 1
                    localTakeover = false
                    hintTimer = 5.5f
                    gameState = STATE_PLAY
                    camX = podX[localSlot]
                    camZ = podZ[localSlot] + 13f
                }
                clearControls()
                if (hasPlayedOnce) {
                    GameStats.recordPlayStart("brawl3d", "3D")
                }
                hasPlayedOnce = true
                SoundEngine.boost()
                app.postInvalidate()
            }
            "m" -> if (!session.isHost) {
                synchronized(simLock) {
                    gameState = STATE_MENU
                    setupMenuPreviewPods()
                }
                app.postInvalidate()
            }
            "s" -> if (!session.isHost && parts.size >= 13) {
                applyClientSnapshot(parts)
            }
            "e" -> if (!session.isHost && parts.size >= 5) {
                val kind = parts[1].toIntOrNull() ?: 0
                val wx = (parts[2].toIntOrNull() ?: 0) / 10f
                val wz = (parts[3].toIntOrNull() ?: 0) / 10f
                val col = parts[4].toIntOrNull() ?: 0xFFFFFFFF.toInt()
                when (kind) {
                    1 -> {
                        particles.burst(wx, 0.9f, wz, col, 14, 8f, 0.25f)
                        SoundEngine.explode()
                        shake(0.35f)
                    }
                    2 -> {
                        spawnShockwave(wx, wz, 4.4f, col)
                        SoundEngine.explode()
                        shake(0.55f)
                    }
                    3 -> {
                        particles.burst(wx, 0.8f, wz, col, 6, 4.5f, 0.16f)
                        SoundEngine.hit()
                    }
                    4 -> SoundEngine.coin(1)
                }
            }
        }
    }

    private fun applyClientSnapshot(parts: List<String>) {
        val wasState = gameState
        synchronized(simLock) {
            val wasLocalAlive = podAlive[localSlot]
            gameMode = (parts[1].toIntOrNull() ?: 0).coerceIn(0, 1)
            matchTime = (parts[2].toIntOrNull() ?: 0) / 10f
            gemCountdown = (parts[3].toIntOrNull() ?: -10) / 10f
            gemCountdownTeam = parts[4].toIntOrNull() ?: -1
            stormRadius = (parts[5].toIntOrNull() ?: 230) / 10f
            val newState = (parts[6].toIntOrNull() ?: STATE_PLAY).coerceIn(STATE_MENU, STATE_OVER)
            winnerTeam = parts[7].toIntOrNull() ?: -1

            val podTokens = parts[8].split(';')
            for (s in 0 until minOf(MAX_PODS, podTokens.size)) {
                val f = podTokens[s].split(',')
                if (f.size >= 13) {
                    podAlive[s] = f[0] == "1"
                    val tx = (f[1].toIntOrNull() ?: 0) / 100f
                    val tz = (f[2].toIntOrNull() ?: 0) / 100f
                    podX[s] += (tx - podX[s]) * 0.55f
                    podZ[s] += (tz - podZ[s]) * 0.55f
                    podY[s] = (f[3].toIntOrNull() ?: 0) / 100f
                    podYaw[s] = (f[4].toIntOrNull() ?: 0).toFloat()
                    podHp[s] = f[5].toIntOrNull() ?: 0
                    podMaxHp[s] = f[6].toIntOrNull() ?: 1000
                    podSuper[s] = (f[7].toIntOrNull() ?: 0).toFloat()
                    podGems[s] = f[8].toIntOrNull() ?: 0
                    podCubes[s] = f[9].toIntOrNull() ?: 0
                    podKills[s] = f[10].toIntOrNull() ?: 0
                    podRespawn[s] = (f[11].toIntOrNull() ?: 0) / 10f
                    podShield[s] = if (f[12] == "1") 0.5f else 0f
                }
            }

            if (gameMode == MODE_SHOWDOWN && wasLocalAlive && !podAlive[localSlot]) {
                localPlacement = (countAlivePods() + 1).coerceIn(2, MAX_PODS)
            }

            val wallMask = parts[9].toIntOrNull() ?: 0
            for (w in 0 until MAX_WALLS) {
                wallAlive[w] = (wallMask and (1 shl w)) != 0
            }

            val crateTokens = parts[10].split(';')
            for (c in 0 until minOf(MAX_CRATES, crateTokens.size)) {
                val chp = crateTokens[c].toIntOrNull() ?: 0
                crateAlive[c] = chp > 0
                if (chp > 0) {
                    crateHp[c] = chp
                    crateX[c] = CRATE_SPOTS_X[c]
                    crateZ[c] = CRATE_SPOTS_Z[c]
                    crateMaxHp[c] = 1600
                }
            }

            for (d in 0 until MAX_DROPS) dropActive[d] = false
            if (parts[11].isNotEmpty()) {
                val dTokens = parts[11].split(';')
                for (i in 0 until minOf(MAX_DROPS, dTokens.size)) {
                    val df = dTokens[i].split(',')
                    if (df.size >= 3) {
                        dropActive[i] = true
                        dropKind[i] = df[0].toIntOrNull() ?: 0
                        dropX[i] = (df[1].toIntOrNull() ?: 0) / 10f
                        dropZ[i] = (df[2].toIntOrNull() ?: 0) / 10f
                    }
                }
            }

            for (p in 0 until MAX_PROJS) projActive[p] = false
            if (parts[12].isNotEmpty()) {
                val pTokens = parts[12].split(';')
                for (i in 0 until minOf(MAX_PROJS, pTokens.size)) {
                    val pf = pTokens[i].split(',')
                    if (pf.size >= 4) {
                        projActive[i] = true
                        projOwner[i] = pf[0].toIntOrNull() ?: 0
                        projX[i] = (pf[1].toIntOrNull() ?: 0) / 10f
                        projZ[i] = (pf[2].toIntOrNull() ?: 0) / 10f
                        projIsSuper[i] = pf[3] == "1"
                        val sp = heroSpec(podHero[projOwner[i].coerceIn(0, MAX_PODS - 1)])
                        projCol[i] = if (projIsSuper[i]) sp.accentColor else sp.color
                    }
                }
            }

            if (wasState == STATE_PLAY && newState == STATE_OVER) {
                finishMatchForLocal(winnerTeam == podTeam[localSlot])
            } else {
                gameState = newState
            }
        }
    }

    private fun findSlotByPlayerId(pid: Int): Int {
        for (s in 0 until MAX_PODS) if (podPlayerId[s] == pid) return s
        return -1
    }

    override fun onPlayerLeft(id: Int) {
        synchronized(simLock) {
            val slot = findSlotByPlayerId(id)
            if (slot >= 0) {
                podIsBot[slot] = true
                podPlayerId[slot] = -1
                podNames[slot] = "Bot ${HERO_SPECS[podHero[slot]].name.take(5)}"
                statusBanner = "Player left — AI Bot took over!"
                statusBannerTimer = 2.5f
            }
        }
        app.postInvalidate()
    }

    override fun onSessionClosed(reason: String) {
        if (!session.isHost) {
            synchronized(simLock) {
                localTakeover = true
                playBtn.label = "BRAWL!"
                playBtn.sub = "Offline Bot Match"
                playBtn.enabled = true
                if (gameState == STATE_PLAY) {
                    // Convert cleanly to local authoritative simulation with AI bots!
                    for (s in 0 until MAX_PODS) {
                        if (s != localSlot) {
                            podIsBot[s] = true
                            podPlayerId[s] = -1
                            podNames[s] = "Bot ${HERO_SPECS[podHero[s]].name.take(5)}"
                        }
                    }
                    statusBanner = "Host left — AI Bots took over!"
                    statusBannerTimer = 2.8f
                } else {
                    statusBanner = "Host left — Solo Bot Mode"
                    statusBannerTimer = 2.5f
                }
            }
        }
        app.postInvalidate()
    }

    // ---- 3D Mesh Creation ----

    override fun onGlInit() {
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
        sphereMesh = MeshBuilder().sphere(0.5f, 10, 14).build()
        cylMesh = MeshBuilder().cylinder(0.5f, 1f, 16).build()
        ringMesh = MeshBuilder().ringWedge(0.84f, 1.0f, 0.08f, 0f, 360f, 24).build()
        gemMesh = MeshBuilder()
            .box(0.46f, 0.62f, 0.46f, 1f, 1f, 1f, 0f, 0.35f, 0f)
            .box(0.32f, 0.86f, 0.32f, 0.9f, 1f, 1f, 0f, 0.35f, 0f)
            .build()

        // 0: Blaster Pod — sleek hovering chassis + twin plasma barrels
        heroMeshes[HERO_BLASTER] = MeshBuilder()
            .cylinder(0.56f, 0.36f, 16, 0.92f, 0.95f, 1f)
            .box(0.58f, 0.34f, 0.54f, 0.85f, 0.92f, 1f, 0f, 0.36f, 0.06f)
            .box(0.42f, 0.14f, 0.24f, 0.15f, 0.95f, 1f, 0f, 0.40f, -0.18f)
            .box(0.14f, 0.16f, 0.66f, 0.78f, 0.88f, 1f, -0.34f, 0.30f, -0.32f)
            .box(0.14f, 0.16f, 0.66f, 0.78f, 0.88f, 1f, 0.34f, 0.30f, -0.32f)
            .build()

        // 1: Tank Pod — wide armored hull + heavy twin cannon + bullbar
        heroMeshes[HERO_TANK] = MeshBuilder()
            .box(1.16f, 0.42f, 1.18f, 0.92f, 0.90f, 0.92f, 0f, 0.26f, 0f)
            .box(0.72f, 0.36f, 0.70f, 0.80f, 0.82f, 0.88f, 0f, 0.62f, 0.08f)
            .box(0.44f, 0.22f, 0.72f, 0.35f, 0.38f, 0.48f, 0f, 0.58f, -0.46f)
            .box(1.22f, 0.18f, 0.16f, 1f, 0.78f, 0.2f, 0f, 0.24f, -0.62f)
            .build()

        // 2: Sniper Pod — slender hover pod + long rail barrel + scope
        heroMeshes[HERO_SNIPER] = MeshBuilder()
            .cylinder(0.46f, 0.30f, 14, 0.94f, 0.90f, 1f)
            .box(0.48f, 0.34f, 0.60f, 0.86f, 0.84f, 1f, 0f, 0.34f, 0.10f)
            .box(0.14f, 0.14f, 1.18f, 0.92f, 0.96f, 1f, 0f, 0.36f, -0.58f)
            .box(0.12f, 0.18f, 0.34f, 1f, 0.45f, 0.85f, 0f, 0.54f, -0.14f)
            .build()

        // 3: Dash Assassin Pod — swept wing blades + dual daggers + thruster
        heroMeshes[HERO_ASSASSIN] = MeshBuilder()
            .box(0.62f, 0.30f, 0.92f, 0.95f, 0.92f, 0.98f, 0f, 0.28f, 0f)
            .box(1.28f, 0.10f, 0.42f, 1f, 0.32f, 0.62f, 0f, 0.28f, 0.06f)
            .box(0.10f, 0.12f, 0.76f, 1f, 0.86f, 0.25f, -0.52f, 0.28f, -0.34f)
            .box(0.10f, 0.12f, 0.76f, 1f, 0.86f, 0.25f, 0.52f, 0.28f, -0.34f)
            .box(0.40f, 0.24f, 0.40f, 0.22f, 0.24f, 0.38f, 0f, 0.50f, 0.04f)
            .build()
    }

    // ---- Simulation Loop (called from GLThread) ----

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val box = boxMesh ?: return
        val sph = sphereMesh ?: return
        val cyl = cylMesh ?: return
        val ring = ringMesh ?: return
        val gem = gemMesh ?: return

        if (statusBannerTimer > 0f) statusBannerTimer = (statusBannerTimer - dt).coerceAtLeast(0f)

        // Update floating text pool safely
        synchronized(hudLock) {
            floatingText.update(dt)
        }

        val isAuthoritative = !session.isOnline || session.isHost || localTakeover
        if (gameState == STATE_PLAY) {
            if (hintTimer > 0f) hintTimer = (hintTimer - dt).coerceAtLeast(0f)
            if (isAuthoritative) {
                synchronized(simLock) {
                    if (gameState == STATE_PLAY) {
                        stepSimulation(dt)
                        if (session.isOnline && session.isHost && !localTakeover) {
                            netBroadcastAccum += dt
                            if (netBroadcastAccum >= 0.05f) {
                                netBroadcastAccum = 0f
                                broadcastHostState()
                            }
                        }
                    }
                }
            } else {
                // Client sends input intents at 20Hz
                synchronized(simLock) {
                    netClientSendAccum += dt
                    if (netClientSendAccum >= 0.05f || queuedAutoFire || queuedSuper) {
                        netClientSendAccum = 0f
                        sendClientIntent()
                    }
                    // Update local ring animations & flashes
                    stepVisualEffectsOnly(dt)
                }
            }
        } else {
            // Orbiting preview showcase in Menu / Over
            synchronized(simLock) {
                for (i in 0 until MAX_PODS) {
                    if (podActive[i]) podYaw[i] += dt * 28f
                }
                stepVisualEffectsOnly(dt)
            }
        }

        // Camera positioning
        if (gameState == STATE_PLAY) {
            val tx = podX[localSlot].coerceIn(-ARENA_HALF_W + 4f, ARENA_HALF_W - 4f)
            val tz = podZ[localSlot].coerceIn(-ARENA_HALF_Z + 4f, ARENA_HALF_Z - 4f) + 12.6f
            val k = (dt * 9f).coerceIn(0f, 1f)
            camX += (tx - camX) * k
            camZ += (tz - camZ) * k
            val ex = camX + shakeOffsetX()
            val ey = 16.5f + shakeOffsetY()
            mat.setCamera(ex, ey, camZ, camX, 0.4f, camZ - 12.4f)
            shader.setCameraPos(ex, ey, camZ)
        } else {
            val ang = elapsedTime * 0.28f
            val ex = cos(ang) * 19f + shakeOffsetX()
            val ez = sin(ang) * 15f
            val ey = 13.5f + shakeOffsetY()
            mat.setCamera(ex, ey, ez, 0f, 0.5f, 0f)
            shader.setCameraPos(ex, ey, ez)
        }
        shader.setLight(-0.32f, 0.92f, 0.42f)

        // Render 3D Textured Arena & Entities (ZERO allocations!)
        renderArena(shader, box, cyl, ring, gem)
        renderWorldEntities(shader, box, sph, cyl, ring, gem)

        // Project pod coordinates to 2D screen & update HUD snapshot
        syncHudSnapshot()

        val now = System.currentTimeMillis()
        if (now - lastHudPostMs > 33L) {
            lastHudPostMs = now
            app.postInvalidate()
        }
    }

    private fun sendClientIntent() {
        var ax = inputAimX
        var az = inputAimZ
        var fire = inputFiring
        if (queuedAutoFire) {
            val targetIdx = findNearestTargetFor(localSlot, 22f)
            if (targetIdx >= 0) {
                val dx = podX[targetIdx] - podX[localSlot]
                val dz = podZ[targetIdx] - podZ[localSlot]
                val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                ax = dx / len; az = dz / len
            } else {
                val rad = podYaw[localSlot] * (PI.toFloat() / 180f)
                ax = -sin(rad); az = -cos(rad)
            }
            fire = true
            queuedAutoFire = false
        }
        var sup = false
        if (queuedSuper) {
            if (!aimDragged) {
                val targetIdx = findNearestTargetFor(localSlot, 22f)
                if (targetIdx >= 0) {
                    val dx = podX[targetIdx] - podX[localSlot]
                    val dz = podZ[targetIdx] - podZ[localSlot]
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    ax = dx / len; az = dz / len
                }
            }
            sup = true
            queuedSuper = false
        }
        val bits = (if (fire) 1 else 0) or (if (sup) 2 else 0)
        netSb.setLength(0)
        netSb.append("i|")
            .append((inputMoveX * 100f).roundToInt()).append('|')
            .append((inputMoveZ * 100f).roundToInt()).append('|')
            .append((ax * 100f).roundToInt()).append('|')
            .append((az * 100f).roundToInt()).append('|')
            .append(bits)
        session.sendToHost(netSb.toString())
    }

    private fun stepVisualEffectsOnly(dt: Float) {
        for (i in 0 until MAX_PODS) {
            if (podHitFlash[i] > 0f) podHitFlash[i] = (podHitFlash[i] - dt).coerceAtLeast(0f)
        }
        for (w in 0 until MAX_WALLS) {
            if (wallFlash[w] > 0f) wallFlash[w] = (wallFlash[w] - dt).coerceAtLeast(0f)
        }
        for (c in 0 until MAX_CRATES) {
            if (crateFlash[c] > 0f) crateFlash[c] = (crateFlash[c] - dt).coerceAtLeast(0f)
        }
        for (r in 0 until MAX_RINGS) {
            if (!ringActive[r]) continue
            ringLife[r] -= dt
            if (ringLife[r] <= 0f) ringActive[r] = false
        }
    }

    private fun stepSimulation(dt: Float) {
        if (dt <= 0f) {
            stepVisualEffectsOnly(0.016f)
            return
        }
        matchTime += dt
        stepVisualEffectsOnly(dt)

        // Apply local player twin-stick input into localSlot
        applyLocalInputToSlot()

        // Gem Mine & Power-Up Crates & Storm Ring
        if (gameMode == MODE_GEM_GRAB) {
            gemMineTimer -= dt
            if (gemMineTimer <= 0f) {
                gemMineTimer = 2.7f
                if (countActiveDrops(DROP_GEM) + totalHeldGems() < 26) {
                    val ang = simRng.nextFloat() * 6.2832f
                    val rad = 0.8f + simRng.nextFloat() * 1.4f
                    spawnDrop(DROP_GEM, cos(ang) * rad, sin(ang) * rad)
                    SoundEngine.clink()
                }
            }
        } else {
            // Showdown shrinking toxic storm
            if (matchTime > 8f) {
                stormRadius = (stormRadius - dt * 0.42f).coerceAtLeast(3.5f)
            }
        }

        crateSpawnTimer -= dt
        if (crateSpawnTimer <= 0f) {
            crateSpawnTimer = 14f
            for (c in 0 until MAX_CRATES) {
                if (!crateAlive[c]) {
                    spawnCrateAt(c)
                    break
                }
            }
        }

        // Update Pods (AI + Movement + Combat + Supers)
        for (s in 0 until MAX_PODS) {
            if (!podActive[s]) continue
            if (!podAlive[s]) {
                if (gameMode == MODE_GEM_GRAB) {
                    podRespawn[s] -= dt
                    if (podRespawn[s] <= 0f) {
                        podAlive[s] = true
                        placePodAtSpawn(s)
                        val sp = heroSpec(podHero[s])
                        podMaxHp[s] = effectiveMaxHp(sp.maxHp, podPowerLv[s], podCubes[s])
                        podHp[s] = podMaxHp[s]
                        podShield[s] = 1.6f
                        spawnShockwave(podX[s], podZ[s], 2.0f, sp.accentColor)
                    }
                }
                continue
            }

            if (podShield[s] > 0f) podShield[s] = (podShield[s] - dt).coerceAtLeast(0f)
            if (podFireCd[s] > 0f) podFireCd[s] = (podFireCd[s] - dt).coerceAtLeast(0f)

            if (podIsBot[s]) {
                stepBotAi(s, dt)
            }

            // Tank Seismic Leap active arc
            if (podLeapTimer[s] > 0f) {
                podLeapTimer[s] -= dt
                val dur = podLeapDur[s].coerceAtLeast(0.1f)
                val t = (1f - podLeapTimer[s] / dur).coerceIn(0f, 1f)
                podX[s] = podLeapSx[s] + (podLeapEx[s] - podLeapSx[s]) * t
                podZ[s] = podLeapSz[s] + (podLeapEz[s] - podLeapSz[s]) * t
                podY[s] = sin(t * PI.toFloat()) * 3.4f
                resolveArenaBounds(s)
                if (podLeapTimer[s] <= 0f) {
                    podY[s] = 0f
                    resolveWallCollisions(s)
                    onTankSeismicLand(s)
                }
                continue
            }

            // Assassin Dash Strike active dash
            if (podDashTimer[s] > 0f) {
                podDashTimer[s] -= dt
                podX[s] += podDashVx[s] * dt
                podZ[s] += podDashVz[s] * dt
                resolveArenaBounds(s)
                resolveWallCollisions(s)
                checkAssassinDashHits(s)
                if (podDashTimer[s] <= 0f) {
                    podDashVx[s] = 0f; podDashVz[s] = 0f
                }
                continue
            }

            // Normal movement
            val sp = heroSpec(podHero[s])
            var mx = podInMx[s]
            var mz = podInMz[s]
            val mlen = sqrt(mx * mx + mz * mz)
            if (mlen > 1f) { mx /= mlen; mz /= mlen }
            podVx[s] = mx * sp.moveSpeed
            podVz[s] = mz * sp.moveSpeed
            podX[s] += podVx[s] * dt
            podZ[s] += podVz[s] * dt
            resolveArenaBounds(s)
            resolveWallCollisions(s)

            // Facing direction: aim vector when firing or manual aiming, else movement vector
            if (podInFire[s] || (abs(podInAx[s]) + abs(podInAz[s]) > 0.2f && s == localSlot && aimDragged)) {
                podYaw[s] = atan2(-podInAx[s], -podInAz[s]) * (180f / PI.toFloat())
            } else if (mlen > 0.12f) {
                podYaw[s] = atan2(-mx, -mz) * (180f / PI.toFloat())
            }

            // Fire Primary Attack
            if (podInFire[s] && podFireCd[s] <= 0f) {
                firePrimary(s)
                podFireCd[s] = sp.fireCd
            }

            // Trigger Super Attack
            if (podInSuper[s]) {
                podInSuper[s] = false
                if (podSuper[s] >= 100f) {
                    fireSuper(s)
                }
            }

            // Showdown Toxic Storm tick
            if (gameMode == MODE_SHOWDOWN) {
                val distCenter = sqrt(podX[s] * podX[s] + podZ[s] * podZ[s])
                if (distCenter > stormRadius) {
                    podStormTick[s] += dt
                    if (podStormTick[s] >= 0.65f) {
                        podStormTick[s] = 0f
                        damagePod(s, -1, 260, isSuper = false)
                    }
                } else {
                    podStormTick[s] = 0f
                }
            }
        }

        // Pod-vs-Pod soft separation
        for (a in 0 until MAX_PODS) {
            if (!podActive[a] || !podAlive[a] || podLeapTimer[a] > 0f) continue
            for (b in a + 1 until MAX_PODS) {
                if (!podActive[b] || !podAlive[b] || podLeapTimer[b] > 0f) continue
                val dx = podX[b] - podX[a]
                val dz = podZ[b] - podZ[a]
                val d2 = dx * dx + dz * dz
                val minD = POD_RADIUS * 2f
                if (d2 < minD * minD && d2 > 1e-5f) {
                    val d = sqrt(d2)
                    val push = (minD - d) * 0.5f
                    val nx = dx / d; val nz = dz / d
                    podX[a] -= nx * push; podZ[a] -= nz * push
                    podX[b] += nx * push; podZ[b] += nz * push
                }
            }
        }

        // Update Projectiles & Hits
        stepProjectiles(dt)

        // Update Drops & Pickups
        stepDrops(dt)

        // Check Victory Conditions
        checkWinConditions(dt)
    }

    private fun applyLocalInputToSlot() {
        val s = localSlot
        podInMx[s] = inputMoveX
        podInMz[s] = inputMoveZ

        var ax = inputAimX
        var az = inputAimZ
        var fire = inputFiring

        if (queuedAutoFire) {
            val targetIdx = findNearestTargetFor(s, 22f)
            if (targetIdx >= 0) {
                val dx = podX[targetIdx] - podX[s]
                val dz = podZ[targetIdx] - podZ[s]
                val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                ax = dx / len; az = dz / len
            } else {
                // Check nearest crate if no enemy in range
                val crateIdx = findNearestCrateFor(s, 14f)
                if (crateIdx >= 0) {
                    val dx = crateX[crateIdx] - podX[s]
                    val dz = crateZ[crateIdx] - podZ[s]
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    ax = dx / len; az = dz / len
                } else {
                    val rad = podYaw[s] * (PI.toFloat() / 180f)
                    ax = -sin(rad); az = -cos(rad)
                }
            }
            fire = true
            queuedAutoFire = false
        }

        if (queuedSuper) {
            if (!aimDragged) {
                val targetIdx = findNearestTargetFor(s, 22f)
                if (targetIdx >= 0) {
                    val dx = podX[targetIdx] - podX[s]
                    val dz = podZ[targetIdx] - podZ[s]
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    ax = dx / len; az = dz / len
                } else {
                    val rad = podYaw[s] * (PI.toFloat() / 180f)
                    ax = -sin(rad); az = -cos(rad)
                }
            }
            podInSuper[s] = true
            queuedSuper = false
        }

        podInAx[s] = ax
        podInAz[s] = az
        podInFire[s] = fire
    }

    private fun stepBotAi(s: Int, dt: Float) {
        podAiTimer[s] -= dt
        val sp = heroSpec(podHero[s])
        val iq = Progression.botIQ
        val px = podX[s]; val pz = podZ[s]

        // 1. Storm danger override in Showdown
        if (gameMode == MODE_SHOWDOWN) {
            val dc = sqrt(px * px + pz * pz)
            if (dc > stormRadius - 2.2f) {
                val len = dc.coerceAtLeast(0.001f)
                podInMx[s] = -px / len
                podInMz[s] = -pz / len
            }
        }

        // Find nearest enemy & nearest drop & nearest crate
        val enemy = findNearestTargetFor(s, 24f)
        val dropIdx = findNearestDropFor(s, 11f)
        val crateIdx = findNearestCrateFor(s, 10f)

        val lowHpRetreat = podHp[s] < podMaxHp[s] * 0.28f && (podGems[s] >= 3 || gameMode == MODE_SHOWDOWN)

        if (gameMode != MODE_SHOWDOWN || sqrt(px * px + pz * pz) <= stormRadius - 2.2f) {
            when {
                lowHpRetreat && enemy >= 0 -> {
                    val dx = px - podX[enemy]; val dz = pz - podZ[enemy]
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    podInMx[s] = dx / len; podInMz[s] = dz / len
                }
                dropIdx >= 0 -> {
                    val dx = dropX[dropIdx] - px; val dz = dropZ[dropIdx] - pz
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    podInMx[s] = dx / len; podInMz[s] = dz / len
                }
                enemy >= 0 -> {
                    val dx = podX[enemy] - px; val dz = podZ[enemy] - pz
                    val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    val idealDist = when (podHero[s]) {
                        HERO_SNIPER -> 12.5f
                        HERO_BLASTER -> 8.2f
                        HERO_TANK -> 4.6f
                        else -> 3.6f
                    }
                    val strafeDir = if ((s + (matchTime * 0.4f).toInt()) % 2 == 0) 1f else -1f
                    val perpX = -dz / dist * strafeDir
                    val perpZ = dx / dist * strafeDir
                    val radDir = when {
                        dist > idealDist + 1.5f -> 0.85f
                        dist < idealDist - 1.5f -> -0.75f
                        else -> 0.1f
                    }
                    podInMx[s] = (dx / dist) * radDir + perpX * (0.45f + iq * 0.35f)
                    podInMz[s] = (dz / dist) * radDir + perpZ * (0.45f + iq * 0.35f)
                }
                crateIdx >= 0 -> {
                    val dx = crateX[crateIdx] - px; val dz = crateZ[crateIdx] - pz
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    podInMx[s] = dx / len; podInMz[s] = dz / len
                }
                else -> {
                    // Patrol near Gem Mine
                    val ang = elapsedTime * 0.55f + s * 1.1f
                    val tx = cos(ang) * 4.2f; val tz = sin(ang) * 3.5f
                    val dx = tx - px; val dz = tz - pz
                    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    podInMx[s] = dx / len; podInMz[s] = dz / len
                }
            }
        }

        // Aim & Shoot decision
        podInFire[s] = false
        if (enemy >= 0) {
            val lead = iq * 0.18f
            val tx = podX[enemy] + podVx[enemy] * lead - px
            val tz = podZ[enemy] + podVz[enemy] * lead - pz
            val dist = sqrt(tx * tx + tz * tz).coerceAtLeast(0.001f)
            if (dist <= sp.projRange + 1.4f) {
                val jitter = (1f - iq) * 0.22f * sin(elapsedTime * 7f + s)
                podInAx[s] = tx / dist + jitter
                podInAz[s] = tz / dist - jitter
                val norm = sqrt(podInAx[s] * podInAx[s] + podInAz[s] * podInAz[s]).coerceAtLeast(0.001f)
                podInAx[s] /= norm; podInAz[s] /= norm
                podInFire[s] = podAiTimer[s] <= 0f || iq > 0.6f
                if (podAiTimer[s] <= 0f) podAiTimer[s] = 0.25f + (1f - iq) * 0.35f

                // Use Super intelligently when charged
                if (podSuper[s] >= 100f && dist <= sp.projRange * 0.95f && iq > 0.3f) {
                    podInSuper[s] = true
                }
            }
        } else if (crateIdx >= 0) {
            val dx = crateX[crateIdx] - px; val dz = crateZ[crateIdx] - pz
            val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
            if (dist <= sp.projRange) {
                podInAx[s] = dx / dist; podInAz[s] = dz / dist
                podInFire[s] = true
            }
        }
    }

    private fun firePrimary(s: Int) {
        val sp = heroSpec(podHero[s])
        val baseAngle = atan2(podInAx[s], podInAz[s])
        val dmg = effectiveDamage(sp.damage, podPowerLv[s], podCubes[s])
        val count = sp.pellets
        val spreadRad = sp.spreadDeg * (PI.toFloat() / 180f)

        for (k in 0 until count) {
            val offset = if (count <= 1) 0f else ((k.toFloat() / (count - 1)) - 0.5f) * spreadRad
            val ang = baseAngle + offset
            val vx = sin(ang) * sp.projSpeed
            val vz = cos(ang) * sp.projSpeed
            val startOff = if (count == 2 && k == 0) -0.22f else if (count == 2 && k == 1) 0.22f else 0f
            val px = podX[s] + cos(ang) * startOff + sin(ang) * 0.65f
            val pz = podZ[s] - sin(ang) * startOff + cos(ang) * 0.65f
            spawnProjectile(
                owner = s, team = podTeam[s],
                x = px, z = pz, vx = vx, vz = vz,
                range = sp.projRange, dmg = dmg, radius = sp.projRadius,
                col = sp.color, piercing = false, isSuper = false
            )
        }
        if (s == localSlot) {
            if (podHero[s] == HERO_TANK) SoundEngine.hit() else SoundEngine.laser()
            cameraRig.kick(-podInAx[s] * 0.08f, -podInAz[s] * 0.08f)
        }
    }

    private fun fireSuper(s: Int) {
        val sp = heroSpec(podHero[s])
        podSuper[s] = 0f
        val ax = podInAx[s]; val az = podInAz[s]
        val len = sqrt(ax * ax + az * az).coerceAtLeast(0.001f)
        val dx = ax / len; val dz = az / len
        podYaw[s] = atan2(-dx, -dz) * (180f / PI.toFloat())
        val supDmg = effectiveDamage(sp.superDamage, podPowerLv[s], podCubes[s])

        when (podHero[s]) {
            HERO_BLASTER -> {
                // Hyper Volley: 7 high-speed bolts in wide fan + brief shield
                val baseAngle = atan2(dx, dz)
                val spreadRad = 44f * (PI.toFloat() / 180f)
                for (k in 0 until 7) {
                    val ang = baseAngle + ((k / 6f) - 0.5f) * spreadRad
                    spawnProjectile(
                        owner = s, team = podTeam[s],
                        x = podX[s] + sin(ang) * 0.8f, z = podZ[s] + cos(ang) * 0.8f,
                        vx = sin(ang) * 28f, vz = cos(ang) * 28f,
                        range = 16.5f, dmg = supDmg, radius = 0.38f,
                        col = sp.accentColor, piercing = false, isSuper = true
                    )
                }
                podShield[s] = maxOf(podShield[s], 0.8f)
                SoundEngine.boost()
            }
            HERO_TANK -> {
                // Seismic Leap: leap 7.5m forward over walls and slam shockwave!
                val leapDist = 7.5f
                podLeapSx[s] = podX[s]; podLeapSz[s] = podZ[s]
                podLeapEx[s] = (podX[s] + dx * leapDist).coerceIn(-ARENA_HALF_W + 1f, ARENA_HALF_W - 1f)
                podLeapEz[s] = (podZ[s] + dz * leapDist).coerceIn(-ARENA_HALF_Z + 1f, ARENA_HALF_Z - 1f)
                podLeapDur[s] = 0.44f
                podLeapTimer[s] = 0.44f
                podShield[s] = maxOf(podShield[s], 0.6f)
                SoundEngine.jump()
            }
            HERO_SNIPER -> {
                // Piercing Beam: ultra-fast piercing mega rail shot that shatters walls & pierces enemies!
                spawnProjectile(
                    owner = s, team = podTeam[s],
                    x = podX[s] + dx * 0.8f, z = podZ[s] + dz * 0.8f,
                    vx = dx * 44f, vz = dz * 44f,
                    range = 25f, dmg = supDmg, radius = 0.55f,
                    col = sp.accentColor, piercing = true, isSuper = true
                )
                SoundEngine.boost()
                if (s == localSlot) { shake(0.45f); cameraRig.zoomPunch(-4.5f) }
            }
            else -> {
                // Dash Strike: high-speed dash slashing through enemies
                podDashTimer[s] = 0.30f
                podDashVx[s] = dx * 28f
                podDashVz[s] = dz * 28f
                podShield[s] = maxOf(podShield[s], 0.55f)
                particles.burst(podX[s], 0.7f, podZ[s], sp.accentColor, 14, 7f, 0.25f)
                SoundEngine.boost()
            }
        }
        if (s == localSlot) {
            SoundEngine.haptic(app, heavy = true)
            spawnWorldText(podX[s], podZ[s], sp.superLabel, sp.accentColor, 1.15f)
        }
    }

    private fun onTankSeismicLand(s: Int) {
        val sp = heroSpec(HERO_TANK)
        val supDmg = effectiveDamage(sp.superDamage, podPowerLv[s], podCubes[s])
        val slamR = 4.6f
        spawnShockwave(podX[s], podZ[s], slamR, sp.accentColor)
        particles.burst(podX[s], 0.6f, podZ[s], sp.accentColor, 22, 10f, 0.32f)
        SoundEngine.explode()
        if (s == localSlot) {
            shake(0.75f)
            hitStop.trigger(0.045f)
            cameraRig.zoomPunch(-4f)
        } else if (session.isOnline && session.isHost) {
            broadcastEvent(2, podX[s], podZ[s], sp.accentColor)
        }

        // Shatter nearby destructible walls & crates
        for (w in 0 until MAX_WALLS) {
            if (!wallAlive[w]) continue
            val dx = wallX[w] - podX[s]; val dz = wallZ[w] - podZ[s]
            if (dx * dx + dz * dz < (slamR + 0.8f) * (slamR + 0.8f)) {
                damageWall(w, supDmg * 2)
            }
        }
        for (c in 0 until MAX_CRATES) {
            if (!crateAlive[c]) continue
            val dx = crateX[c] - podX[s]; val dz = crateZ[c] - podZ[s]
            if (dx * dx + dz * dz < (slamR + 0.8f) * (slamR + 0.8f)) {
                damageCrate(c, supDmg)
            }
        }
        // Damage & knockback enemy pods
        for (e in 0 until MAX_PODS) {
            if (!podActive[e] || !podAlive[e] || podTeam[e] == podTeam[s]) continue
            val dx = podX[e] - podX[s]; val dz = podZ[e] - podZ[s]
            val d2 = dx * dx + dz * dz
            if (d2 < slamR * slamR) {
                val d = sqrt(d2).coerceAtLeast(0.1f)
                podX[e] += (dx / d) * 2.1f
                podZ[e] += (dz / d) * 2.1f
                resolveArenaBounds(e)
                damagePod(e, s, supDmg, isSuper = true)
            }
        }
    }

    private fun checkAssassinDashHits(s: Int) {
        val sp = heroSpec(HERO_ASSASSIN)
        val supDmg = effectiveDamage(sp.superDamage, podPowerLv[s], podCubes[s])
        for (e in 0 until MAX_PODS) {
            if (!podActive[e] || !podAlive[e] || podTeam[e] == podTeam[s]) continue
            if (podHitFlash[e] > 0.08f) continue // avoid double-hitting same dash frame
            val dx = podX[e] - podX[s]; val dz = podZ[e] - podZ[s]
            if (dx * dx + dz * dz < 1.65f * 1.65f) {
                damagePod(e, s, supDmg, isSuper = true)
                particles.burst(podX[e], 0.9f, podZ[e], sp.accentColor, 14, 8f, 0.28f)
                if (s == localSlot) {
                    hitStop.trigger(0.045f)
                    shake(0.55f)
                }
            }
        }
        for (c in 0 until MAX_CRATES) {
            if (!crateAlive[c] || crateFlash[c] > 0.08f) continue
            val dx = crateX[c] - podX[s]; val dz = crateZ[c] - podZ[s]
            if (dx * dx + dz * dz < 1.7f * 1.7f) {
                damageCrate(c, supDmg)
            }
        }
    }

    private fun spawnProjectile(
        owner: Int, team: Int, x: Float, z: Float, vx: Float, vz: Float,
        range: Float, dmg: Int, radius: Float, col: Int, piercing: Boolean, isSuper: Boolean
    ) {
        for (i in 0 until MAX_PROJS) {
            if (projActive[i]) continue
            projActive[i] = true
            projOwner[i] = owner
            projTeam[i] = team
            projX[i] = x; projZ[i] = z
            projVx[i] = vx; projVz[i] = vz
            projDist[i] = 0f
            projMaxRange[i] = range
            projDmg[i] = dmg
            projRadius[i] = radius
            projCol[i] = col
            projPiercing[i] = piercing
            projIsSuper[i] = isSuper
            return
        }
    }

    private fun stepProjectiles(dt: Float) {
        for (i in 0 until MAX_PROJS) {
            if (!projActive[i]) continue
            val dx = projVx[i] * dt
            val dz = projVz[i] * dt
            projX[i] += dx
            projZ[i] += dz
            projDist[i] += sqrt(dx * dx + dz * dz)

            if (projDist[i] >= projMaxRange[i] ||
                abs(projX[i]) > ARENA_HALF_W || abs(projZ[i]) > ARENA_HALF_Z
            ) {
                projActive[i] = false
                continue
            }

            // Check walls
            var consumed = false
            for (w in 0 until MAX_WALLS) {
                if (!wallAlive[w]) continue
                if (abs(projX[i] - wallX[w]) < wallHw[w] + projRadius[i] * 0.5f &&
                    abs(projZ[i] - wallZ[w]) < wallHd[w] + projRadius[i] * 0.5f
                ) {
                    damageWall(w, projDmg[i])
                    particles.burst(projX[i], 0.8f, projZ[i], if (wallMetal[w]) 0xFF8CA0C8.toInt() else 0xFFD9A66C.toInt(), 5, 4f, 0.16f)
                    if (!projPiercing[i]) {
                        projActive[i] = false
                        consumed = true
                        break
                    }
                }
            }
            if (consumed) continue

            // Check crates
            for (c in 0 until MAX_CRATES) {
                if (!crateAlive[c]) continue
                if (abs(projX[i] - crateX[c]) < 0.95f + projRadius[i] * 0.4f &&
                    abs(projZ[i] - crateZ[c]) < 0.95f + projRadius[i] * 0.4f
                ) {
                    damageCrate(c, projDmg[i])
                    if (!projPiercing[i]) {
                        projActive[i] = false
                        consumed = true
                        break
                    }
                }
            }
            if (consumed) continue

            // Check enemy pods
            for (e in 0 until MAX_PODS) {
                if (!podActive[e] || !podAlive[e] || podTeam[e] == projTeam[i] || podLeapTimer[e] > 0f) continue
                val pdx = projX[i] - podX[e]
                val pdz = projZ[i] - podZ[e]
                val hitR = POD_RADIUS + projRadius[i]
                if (pdx * pdx + pdz * pdz <= hitR * hitR) {
                    damagePod(e, projOwner[i], projDmg[i], projIsSuper[i])
                    particles.burst(projX[i], 0.85f, projZ[i], projCol[i], 6, 5f, 0.18f)
                    if (!projPiercing[i]) {
                        projActive[i] = false
                        break
                    }
                }
            }
        }
    }

    private fun damageWall(w: Int, dmg: Int) {
        wallHp[w] -= dmg
        wallFlash[w] = 0.14f
        if (wallHp[w] <= 0) {
            wallAlive[w] = false
            val col = if (wallMetal[w]) 0xFF8CA0C8.toInt() else 0xFFD9A66C.toInt()
            particles.burst(wallX[w], 0.9f, wallZ[w], col, 16, 7f, 0.28f)
            SoundEngine.explode()
            if (session.isOnline && session.isHost) broadcastEvent(1, wallX[w], wallZ[w], col)
        }
    }

    private fun damageCrate(c: Int, dmg: Int) {
        crateHp[c] -= dmg
        crateFlash[c] = 0.14f
        if (crateHp[c] <= 0) {
            crateAlive[c] = false
            particles.burst(crateX[c], 0.9f, crateZ[c], 0xFFFFBE0B.toInt(), 18, 7.5f, 0.28f)
            spawnDrop(DROP_CUBE, crateX[c], crateZ[c])
            SoundEngine.explode()
            if (session.isOnline && session.isHost) broadcastEvent(1, crateX[c], crateZ[c], 0xFFFFBE0B.toInt())
        }
    }

    private fun damagePod(target: Int, attacker: Int, rawDmg: Int, isSuper: Boolean) {
        val dmg = if (podShield[target] > 0f) (rawDmg * 0.35f).roundToInt() else rawDmg
        podHp[target] = (podHp[target] - dmg).coerceAtLeast(0)
        podHitFlash[target] = 0.18f

        if (attacker in 0 until MAX_PODS) {
            podSuper[attacker] = computeSuperCharge(podSuper[attacker], dmg, podHero[attacker], isSuper)
        }
        if (target == localSlot || attacker == localSlot) {
            spawnWorldText(podX[target], podZ[target], "-$dmg", if (target == localSlot) 0xFFFF5C8A.toInt() else 0xFFFFD166.toInt(), 0.95f)
        }
        if (target == localSlot) {
            SoundEngine.hit()
            shake(0.28f)
        }

        if (podHp[target] <= 0) {
            eliminatePod(target, attacker)
        }
    }

    private fun eliminatePod(target: Int, attacker: Int) {
        podAlive[target] = false
        val sp = heroSpec(podHero[target])
        particles.burst(podX[target], 1.0f, podZ[target], sp.color, 26, 10f, 0.34f)
        spawnShockwave(podX[target], podZ[target], 2.8f, sp.color)
        SoundEngine.explode()

        if (attacker in 0 until MAX_PODS && attacker != target) {
            podKills[attacker]++
            if (attacker == localSlot) {
                hitStop.trigger(0.055f)
                shake(0.55f)
                cameraRig.zoomPunch(-4f)
                SoundEngine.haptic(app, heavy = true)
                spawnWorldText(podX[target], podZ[target], "KO!", 0xFFFF006E.toInt(), 1.3f)
            }
        }
        if (target == localSlot) {
            shake(0.85f)
            hitStop.trigger(0.06f)
            SoundEngine.haptic(app, heavy = true)
        }
        if (session.isOnline && session.isHost) {
            broadcastEvent(1, podX[target], podZ[target], sp.color)
        }

        if (gameMode == MODE_GEM_GRAB) {
            // Drop all carried gems
            val dropped = podGems[target]
            podGems[target] = 0
            for (k in 0 until dropped) {
                val a = (k.toFloat() / maxOf(1, dropped)) * 6.2832f + simRng.nextFloat() * 0.5f
                spawnDrop(DROP_GEM, podX[target] + cos(a) * 1.1f, podZ[target] + sin(a) * 1.1f)
            }
            podRespawn[target] = 3.2f
        } else {
            // Showdown: drop Power Cubes & check if local player was eliminated
            val cubesToDrop = maxOf(1, podCubes[target] / 2)
            for (k in 0 until cubesToDrop) {
                val a = k * 2.1f
                spawnDrop(DROP_CUBE, podX[target] + cos(a) * 0.9f, podZ[target] + sin(a) * 0.9f)
            }
            if (target == localSlot && (!session.isOnline || localTakeover)) {
                val aliveNow = countAlivePods()
                localPlacement = (aliveNow + 1).coerceIn(2, MAX_PODS)
                finishMatchHost(-1)
            }
        }
    }

    private fun spawnDrop(kind: Int, x: Float, z: Float) {
        val cx = x.coerceIn(-ARENA_HALF_W + 1f, ARENA_HALF_W - 1f)
        val cz = z.coerceIn(-ARENA_HALF_Z + 1f, ARENA_HALF_Z - 1f)
        for (i in 0 until MAX_DROPS) {
            if (dropActive[i]) continue
            dropActive[i] = true
            dropKind[i] = kind
            dropX[i] = cx
            dropZ[i] = cz
            dropAge[i] = 0f
            return
        }
    }

    private fun stepDrops(dt: Float) {
        for (d in 0 until MAX_DROPS) {
            if (!dropActive[d]) continue
            dropAge[d] += dt
            for (s in 0 until MAX_PODS) {
                if (!podActive[s] || !podAlive[s] || podLeapTimer[s] > 0f) continue
                val dx = podX[s] - dropX[d]
                val dz = podZ[s] - dropZ[d]
                if (dx * dx + dz * dz < 1.25f * 1.25f) {
                    dropActive[d] = false
                    if (dropKind[d] == DROP_GEM) {
                        podGems[s]++
                        if (s == localSlot) {
                            SoundEngine.coin(podGems[s])
                            spawnWorldText(podX[s], podZ[s], "+1 GEM", 0xFF00F5D4.toInt(), 1.0f)
                        } else if (session.isOnline && session.isHost) {
                            broadcastEvent(4, podX[s], podZ[s], 0xFF00F5D4.toInt())
                        }
                    } else {
                        podCubes[s]++
                        val sp = heroSpec(podHero[s])
                        val newMax = effectiveMaxHp(sp.maxHp, podPowerLv[s], podCubes[s])
                        podMaxHp[s] = newMax
                        podHp[s] = (podHp[s] + 450).coerceAtMost(newMax)
                        if (s == localSlot) {
                            SoundEngine.perfect(podCubes[s])
                            spawnWorldText(podX[s], podZ[s], "+POWER!", 0xFFFFBE0B.toInt(), 1.1f)
                        }
                    }
                    break
                }
            }
        }
    }

    private fun checkWinConditions(dt: Float) {
        if (gameMode == MODE_GEM_GRAB) {
            val t0 = teamGems(0)
            val t1 = teamGems(1)
            val leader = when {
                t0 >= GEM_WIN_THRESHOLD && t0 > t1 -> 0
                t1 >= GEM_WIN_THRESHOLD && t1 > t0 -> 1
                else -> -1
            }
            if (leader >= 0) {
                if (gemCountdownTeam != leader || gemCountdown < 0f) {
                    gemCountdownTeam = leader
                    gemCountdown = GEM_HOLD_DURATION
                } else {
                    gemCountdown -= dt
                    if (gemCountdown <= 0f) {
                        finishMatchHost(leader)
                    }
                }
            } else {
                gemCountdown = -1f
                gemCountdownTeam = -1
            }
            if (gameState == STATE_PLAY && matchTime >= MATCH_TIME_LIMIT && t0 != t1) {
                finishMatchHost(if (t0 > t1) 0 else 1)
            }
        } else {
            val alive = countAlivePods()
            if (alive <= 1) {
                var winSlot = 0
                for (s in 0 until MAX_PODS) if (podActive[s] && podAlive[s]) { winSlot = s; break }
                localPlacement = if (podAlive[localSlot]) 1 else 2
                finishMatchHost(podTeam[winSlot])
            }
        }
    }

    // Override checkWinConditions call cleanly
    private fun finishMatchHost(winTeam: Int) {
        winnerTeam = winTeam
        val won = winTeam == podTeam[localSlot]
        finishMatchForLocal(won)
        if (session.isOnline && session.isHost && !localTakeover) {
            broadcastHostState()
        }
    }

    private fun finishMatchForLocal(won: Boolean) {
        if (gameState == STATE_OVER) return
        playerWon = won
        if (won) localPlacement = 1 else if (localPlacement <= 1) localPlacement = 2
        val kills = podKills[localSlot]
        hudLocalKills = kills
        val gemsOrCubes = if (gameMode == MODE_GEM_GRAB) podGems[localSlot] else podCubes[localSlot]
        val winBonus = if (won) 220 else 45
        finalScore = winBonus + kills * 90 + gemsOrCubes * 35
        val bonusCoins = (if (won) 25 else 8) + kills * 4
        GameStats.recordResult(
            gameId = "brawl3d",
            score = finalScore,
            won = won,
            durationSec = matchTime.toLong().coerceAtLeast(1L),
            difficulty = Progression.difficulty,
            category = "3D"
        )
        Progression.awardGame(finalScore, bonusCoins = bonusCoins)
        cachedBestScore = GameStats.get("brawl3d").bestScore
        cachedOverToast = Progression.lastToast
        refreshGarageButton()
        gameState = STATE_OVER
        if (won) SoundEngine.win() else SoundEngine.lose()
        app.postInvalidate()
    }

    // ---- Collision & Spatial Helpers ----

    private fun resolveArenaBounds(s: Int) {
        val maxX = ARENA_HALF_W - POD_RADIUS - 0.3f
        val maxZ = ARENA_HALF_Z - POD_RADIUS - 0.3f
        podX[s] = podX[s].coerceIn(-maxX, maxX)
        podZ[s] = podZ[s].coerceIn(-maxZ, maxZ)
    }

    private fun resolveWallCollisions(s: Int) {
        for (w in 0 until MAX_WALLS) {
            if (!wallAlive[w]) continue
            pushOutBox(s, wallX[w], wallZ[w], wallHw[w], wallHd[w])
        }
        for (c in 0 until MAX_CRATES) {
            if (!crateAlive[c]) continue
            pushOutBox(s, crateX[c], crateZ[c], 0.85f, 0.85f)
        }
    }

    private fun pushOutBox(s: Int, bx: Float, bz: Float, hw: Float, hd: Float) {
        val cx = podX[s].coerceIn(bx - hw, bx + hw)
        val cz = podZ[s].coerceIn(bz - hd, bz + hd)
        val dx = podX[s] - cx
        val dz = podZ[s] - cz
        val d2 = dx * dx + dz * dz
        if (d2 < POD_RADIUS * POD_RADIUS) {
            if (d2 > 1e-5f) {
                val d = sqrt(d2)
                val push = POD_RADIUS - d
                podX[s] += (dx / d) * push
                podZ[s] += (dz / d) * push
            } else {
                // Inside box center fallback
                val ox = (hw + POD_RADIUS) - abs(podX[s] - bx)
                val oz = (hd + POD_RADIUS) - abs(podZ[s] - bz)
                if (ox < oz) {
                    podX[s] += if (podX[s] >= bx) ox else -ox
                } else {
                    podZ[s] += if (podZ[s] >= bz) oz else -oz
                }
            }
        }
    }

    private fun findNearestTargetFor(s: Int, maxRange: Float): Int {
        var best = -1
        var bestD2 = maxRange * maxRange
        val px = podX[s]; val pz = podZ[s]
        for (i in 0 until MAX_PODS) {
            if (i == s || !podActive[i] || !podAlive[i] || podTeam[i] == podTeam[s]) continue
            val dx = podX[i] - px; val dz = podZ[i] - pz
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) { bestD2 = d2; best = i }
        }
        return best
    }

    private fun findNearestCrateFor(s: Int, maxRange: Float): Int {
        var best = -1
        var bestD2 = maxRange * maxRange
        val px = podX[s]; val pz = podZ[s]
        for (c in 0 until MAX_CRATES) {
            if (!crateAlive[c]) continue
            val dx = crateX[c] - px; val dz = crateZ[c] - pz
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) { bestD2 = d2; best = c }
        }
        return best
    }

    private fun findNearestDropFor(s: Int, maxRange: Float): Int {
        var best = -1
        var bestD2 = maxRange * maxRange
        val px = podX[s]; val pz = podZ[s]
        for (d in 0 until MAX_DROPS) {
            if (!dropActive[d]) continue
            val dx = dropX[d] - px; val dz = dropZ[d] - pz
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) { bestD2 = d2; best = d }
        }
        return best
    }

    private fun teamGems(team: Int): Int {
        var sum = 0
        for (s in 0 until MAX_PODS) if (podActive[s] && podTeam[s] == team) sum += podGems[s]
        return sum
    }

    private fun totalHeldGems(): Int {
        var sum = 0
        for (s in 0 until MAX_PODS) if (podActive[s]) sum += podGems[s]
        return sum
    }

    private fun countActiveDrops(kind: Int): Int {
        var n = 0
        for (d in 0 until MAX_DROPS) if (dropActive[d] && dropKind[d] == kind) n++
        return n
    }

    private fun countAlivePods(): Int {
        var n = 0
        for (s in 0 until MAX_PODS) if (podActive[s] && podAlive[s]) n++
        return n
    }

    private fun spawnShockwave(x: Float, z: Float, maxR: Float, col: Int) {
        for (r in 0 until MAX_RINGS) {
            if (ringActive[r]) continue
            ringActive[r] = true
            ringX[r] = x; ringZ[r] = z
            ringMaxLife[r] = 0.42f; ringLife[r] = 0.42f
            ringMaxR[r] = maxR
            ringCol[r] = col
            return
        }
    }

    private fun broadcastEvent(kind: Int, x: Float, z: Float, col: Int) {
        netSb.setLength(0)
        netSb.append("e|").append(kind).append('|')
            .append((x * 10f).roundToInt()).append('|')
            .append((z * 10f).roundToInt()).append('|')
            .append(col)
        session.broadcast(netSb.toString())
    }

    // ---- 3D Rendering (ZERO allocations!) ----

    private fun renderArena(shader: Shader3D, box: Mesh3D, cyl: Mesh3D, ring: Mesh3D, gem: Mesh3D) {
        val grassTex = textureId(SurfaceTextures.TEX_GRASS)
        val metalTex = textureId(SurfaceTextures.TEX_METAL)

        // Grass Arena Floor
        mat.draw(
            shader, box, 0f, -0.5f, 0f,
            sx = ARENA_HALF_W * 2f, sy = 1f, sz = ARENA_HALF_Z * 2f,
            tintHex = 0xFFDCFFE6.toInt(), texId = grassTex, uvScale = 8f
        )

        // Metallic Outer Border Trim & Neon Edge Strips
        val bw = ARENA_HALF_W * 2f + 1.2f
        val bd = ARENA_HALF_Z * 2f + 1.2f
        mat.draw(shader, box, 0f, 0.45f, -ARENA_HALF_Z - 0.35f, bw, 1.1f, 0.7f, tintHex = 0xFFD4E2FF.toInt(), texId = metalTex, uvScale = 6f)
        mat.draw(shader, box, 0f, 0.45f, ARENA_HALF_Z + 0.35f, bw, 1.1f, 0.7f, tintHex = 0xFFD4E2FF.toInt(), texId = metalTex, uvScale = 6f)
        mat.draw(shader, box, -ARENA_HALF_W - 0.35f, 0.45f, 0f, 0.7f, 1.1f, bd, tintHex = 0xFF3A86FF.toInt(), texId = metalTex, uvScale = 5f)
        mat.draw(shader, box, ARENA_HALF_W + 0.35f, 0.45f, 0f, 0.7f, 1.1f, bd, tintHex = 0xFFFF006E.toInt(), texId = metalTex, uvScale = 5f)

        // Central Gem Mine Pad (Metal + Glowing Ring + Floating Crystal)
        mat.draw(shader, cyl, 0f, 0.04f, 0f, 3.4f, 0.14f, 3.4f, tintHex = 0xFFCCE0FF.toInt(), texId = metalTex, uvScale = 2f)
        val mineCol = if (gameMode == MODE_GEM_GRAB) 0xFF00F5D4.toInt() else 0xFFFF595E.toInt()
        mat.draw(shader, ring, 0f, 0.12f, 0f, 1.9f, 1f, 1.9f, tintHex = mineCol, emissive = 0.85f)
        if (gameMode == MODE_GEM_GRAB) {
            val bob = sin(elapsedTime * 3.2f) * 0.22f
            mat.draw(shader, gem, 0f, 1.15f + bob, 0f, 0.75f, 0.75f, 0.75f, rotY = elapsedTime * 95f, tintHex = 0xFFB5179E.toInt(), emissive = 0.9f)
        }

        // Showdown Toxic Storm Perimeter Ring Markers
        if (gameMode == MODE_SHOWDOWN && stormRadius < 22f) {
            mat.draw(shader, ring, 0f, 0.14f, 0f, stormRadius, 2.2f, stormRadius, tintHex = 0xFFFF006E.toInt(), emissive = 0.95f)
        }
    }

    private fun renderWorldEntities(
        shader: Shader3D, box: Mesh3D, sph: Mesh3D, cyl: Mesh3D, ring: Mesh3D, gem: Mesh3D
    ) {
        val woodTex = textureId(SurfaceTextures.TEX_WOOD)
        val metalTex = textureId(SurfaceTextures.TEX_METAL)
        val sm = shadowMesh

        // 1. Destructible Cover Walls
        for (w in 0 until MAX_WALLS) {
            if (!wallAlive[w]) continue
            val dmgScale = (0.65f + 0.35f * (wallHp[w].toFloat() / wallMaxHp[w].coerceAtLeast(1)))
            val h = (if (wallMetal[w]) 1.65f else 1.45f) * dmgScale
            val tint = when {
                wallFlash[w] > 0f -> 0xFFFFFFFF.toInt()
                wallMetal[w] -> 0xFFD0DEFF.toInt()
                else -> 0xFFFFEBD2.toInt()
            }
            val tex = if (wallMetal[w]) metalTex else woodTex
            val em = if (wallFlash[w] > 0f) 0.75f else 0f
            mat.draw(shader, box, wallX[w], h * 0.5f, wallZ[w], wallHw[w] * 2f, h, wallHd[w] * 2f, tintHex = tint, emissive = em, texId = tex, uvScale = 1.5f)
        }

        // 2. Power-Up Crates
        for (c in 0 until MAX_CRATES) {
            if (!crateAlive[c]) continue
            val x = crateX[c]; val z = crateZ[c]
            sm?.let { mat.drawContactShadow(shader, it, x, 0f, z, 1.15f, 0.42f) }
            val tint = if (crateFlash[c] > 0f) 0xFFFFFFFF.toInt() else 0xFFFFE2B8.toInt()
            mat.draw(shader, box, x, 0.72f, z, 1.45f, 1.45f, 1.45f, tintHex = tint, emissive = if (crateFlash[c] > 0f) 0.8f else 0.05f, texId = woodTex, uvScale = 1f)
            mat.draw(shader, box, x, 1.48f, z, 1.1f, 0.18f, 1.1f, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.7f)
        }

        // 3. Collectible Gems & Power Cubes
        for (d in 0 until MAX_DROPS) {
            if (!dropActive[d]) continue
            val x = dropX[d]; val z = dropZ[d]
            val bob = sin(elapsedTime * 4.5f + d) * 0.15f
            sm?.let { mat.drawContactShadow(shader, it, x, 0f, z, 0.58f, 0.36f) }
            if (dropKind[d] == DROP_GEM) {
                mat.draw(shader, gem, x, 0.32f + bob, z, 0.9f, 0.9f, 0.9f, rotY = elapsedTime * 120f + d * 30f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.85f)
            } else {
                mat.draw(shader, box, x, 0.52f + bob, z, 0.64f, 0.64f, 0.64f, rotY = elapsedTime * 100f + d * 40f, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.8f, gridMode = 2f)
            }
        }

        // 4. Hero Pods + Contact Shadows + Team/Aim Rings
        for (s in 0 until MAX_PODS) {
            if (!podActive[s] || !podAlive[s]) continue
            val x = podX[s]; val y = podY[s]; val z = podZ[s]
            val sp = heroSpec(podHero[s])

            // Contact shadow scales down as Tank leaps high
            val shRadius = (1.05f - y * 0.12f).coerceIn(0.45f, 1.1f)
            val shAlpha = (0.48f - y * 0.08f).coerceIn(0.18f, 0.48f)
            sm?.let { mat.drawContactShadow(shader, it, x, 0f, z, shRadius, shAlpha) }

            // Team/Player ring
            val ringCol = when {
                s == localSlot && podSuper[s] >= 100f -> 0xFFFFD166.toInt()
                s == localSlot -> 0xFF00F5D4.toInt()
                podTeam[s] == podTeam[localSlot] -> 0xFF3A86FF.toInt()
                else -> 0xFFFF006E.toInt()
            }
            mat.draw(shader, ring, x, 0.05f, z, 1.02f, 1f, 1.02f, tintHex = ringCol, emissive = 0.8f)

            // Spawn / Dash Shield Bubble
            if (podShield[s] > 0f) {
                mat.draw(shader, ring, x, 0.58f + y, z, 1.18f, 1.8f, 1.18f, rotY = elapsedTime * 180f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.95f)
            }

            // Hero 3D Mesh
            val hover = if (podLeapTimer[s] <= 0f) sin(elapsedTime * 5.2f + s) * 0.07f else 0f
            val hMesh = heroMeshes[podHero[s]] ?: cyl
            val bodyTint = if (podHitFlash[s] > 0f) 0xFFFFFFFF.toInt() else sp.color
            val em = if (podHitFlash[s] > 0f) 0.9f else 0.18f
            mat.draw(shader, hMesh, x, 0.12f + y + hover, z, 1.05f, 1.05f, 1.05f, rotY = podYaw[s], tintHex = bodyTint, emissive = em)
        }

        // 5. Local Player Aim Sightline (when dragging right stick or super)
        if (gameState == STATE_PLAY && podAlive[localSlot] && aimPointerId != -1 && aimDragged) {
            val sp = heroSpec(podHero[localSlot])
            val ax = inputAimX; val az = inputAimZ
            val aimLen = sp.projRange * 0.5f
            val aimCol = if (aimIsSuper) 0xFFFFD166.toInt() else sp.accentColor
            val yaw = atan2(-ax, -az) * (180f / PI.toFloat())
            mat.draw(
                shader, box,
                podX[localSlot] + ax * (aimLen * 0.5f + 0.8f),
                0.08f,
                podZ[localSlot] + az * (aimLen * 0.5f + 0.8f),
                0.22f, 0.04f, aimLen,
                rotY = yaw, tintHex = aimCol, emissive = 0.95f
            )
        }

        // 6. Projectiles + Shadows
        for (i in 0 until MAX_PROJS) {
            if (!projActive[i]) continue
            val x = projX[i]; val z = projZ[i]
            sm?.let { mat.drawContactShadow(shader, it, x, 0f, z, 0.36f, 0.30f) }
            val sc = if (projIsSuper[i]) 0.72f else 0.46f
            mat.draw(shader, sph, x, 0.58f, z, sc, sc, sc * 1.4f, tintHex = projCol[i], emissive = 0.95f)
        }

        // 7. Shockwave Rings
        for (r in 0 until MAX_RINGS) {
            if (!ringActive[r]) continue
            val p = (1f - ringLife[r] / ringMaxLife[r].coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            val curR = 0.6f + p * ringMaxR[r]
            mat.draw(shader, ring, ringX[r], 0.14f, ringZ[r], curR, 1.4f, curR, tintHex = ringCol[r], emissive = 0.95f)
        }
    }

    // ---- 3D -> 2D Screen Projection & HUD Snapshot ----

    private fun projectWorldToScreen(wx: Float, wy: Float, wz: Float, outIdx: Int): Boolean {
        if (glWidth <= 0 || glHeight <= 0) return false
        tmpVec4[0] = wx; tmpVec4[1] = wy; tmpVec4[2] = wz; tmpVec4[3] = 1f
        Matrix.multiplyMV(tmpOut4, 0, mat.vp, 0, tmpVec4, 0)
        val w = tmpOut4[3]
        if (w <= 0.05f) return false
        val ndcX = tmpOut4[0] / w
        val ndcY = tmpOut4[1] / w
        val sx = (ndcX * 0.5f + 0.5f) * width.coerceAtLeast(1)
        val sy = (0.5f - ndcY * 0.5f) * height.coerceAtLeast(1)
        podScreenX[outIdx] = sx
        podScreenY[outIdx] = sy
        return true
    }

    private fun spawnWorldText(wx: Float, wz: Float, text: String, col: Int, scale: Float) {
        if (glWidth <= 0 || glHeight <= 0) return
        tmpVec4[0] = wx; tmpVec4[1] = 1.6f; tmpVec4[2] = wz; tmpVec4[3] = 1f
        Matrix.multiplyMV(tmpOut4, 0, mat.vp, 0, tmpVec4, 0)
        val w = tmpOut4[3]
        if (w <= 0.05f) return
        val sx = ((tmpOut4[0] / w) * 0.5f + 0.5f) * width.coerceAtLeast(1)
        val sy = (0.5f - (tmpOut4[1] / w) * 0.5f) * height.coerceAtLeast(1)
        synchronized(hudLock) {
            floatingText.spawn(sx, sy, text, col, scale, 0.85f)
        }
    }

    private fun showFloatingCenter(text: String, col: Int) {
        synchronized(hudLock) {
            floatingText.spawn(width * 0.5f, height * 0.42f, text, col, 1.15f, 1.0f)
        }
    }

    private fun syncHudSnapshot() {
        synchronized(hudLock) {
            for (s in 0 until MAX_PODS) {
                val alive = podActive[s] && podAlive[s]
                hudPodAlive[s] = alive
                hudPodHp[s] = podHp[s]
                hudPodMaxHp[s] = podMaxHp[s]
                hudPodTeam[s] = podTeam[s]
                hudPodHero[s] = podHero[s]
                hudPodGems[s] = podGems[s]
                hudPodCubes[s] = podCubes[s]
                hudPodSuper[s] = podSuper[s]
                hudPodShield[s] = podShield[s] > 0f
                hudPodRespawn[s] = podRespawn[s]
                podScreenVis[s] = alive && projectWorldToScreen(podX[s], 1.55f + podY[s], podZ[s], s)
            }
            hudTeam0Gems = teamGems(0)
            hudTeam1Gems = teamGems(1)
            hudAliveCount = countAlivePods()
            hudStormMeters = stormRadius.roundToInt()
            hudMatchSec = matchTime.toInt()
            hudCountdownSec = if (gemCountdown >= 0f) ceil(gemCountdown).toInt() else -1
            hudCountdownTeam = gemCountdownTeam
            hudLocalHp = podHp[localSlot]
            hudLocalMaxHp = podMaxHp[localSlot]
            hudLocalSuper = podSuper[localSlot]
            hudLocalCubes = podCubes[localSlot]
            hudLocalKills = podKills[localSlot]
            hudLocalAlive = podAlive[localSlot]
            hudLocalRespawn = podRespawn[localSlot]
        }
    }

    // ---- Fold-Responsive Layout ----

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        isWideLayout = w > h * 1.12f
        val minDim = minOf(w, h).toFloat()
        val narrowCover = w < Ui.dp(420f)
        val shortLand = isWideLayout && h < Ui.dp(460f)

        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(56f), Ui.dp(56f))
        backBtn.textSize = Ui.dp(26f)

        // Twin-stick pads adapt cleanly to folded cover vs unfolded inner display
        stickRadius = if (narrowCover) {
            (minDim * 0.13f).coerceIn(Ui.dp(42f), Ui.dp(58f))
        } else {
            (minDim * 0.145f).coerceIn(Ui.dp(54f), Ui.dp(86f))
        }
        val edgePad = (if (narrowCover) Ui.dp(16f) else Ui.dp(24f)) + stickRadius
        defaultMovePadX = edgePad
        defaultMovePadY = h - edgePad - Ui.dp(6f)
        defaultAimPadX = w - edgePad
        defaultAimPadY = h - edgePad - Ui.dp(6f)

        superBtnR = if (narrowCover) {
            (stickRadius * 0.60f).coerceIn(Ui.dp(28f), Ui.dp(36f))
        } else {
            (stickRadius * 0.60f).coerceIn(Ui.dp(34f), Ui.dp(52f))
        }
        // Place Super button clearly above-left of Aim pad and firmly on the right side
        if (narrowCover) {
            superBtnX = (defaultAimPadX - stickRadius * 0.40f).coerceAtLeast(w * 0.58f + superBtnR * 1.25f)
            superBtnY = (defaultAimPadY - stickRadius - superBtnR - Ui.dp(18f)).coerceAtLeast(Ui.dp(80f))
        } else {
            val diag = (stickRadius + superBtnR + Ui.dp(18f)) * 0.72f
            superBtnX = (defaultAimPadX - diag).coerceAtLeast(w * 0.55f + superBtnR * 1.25f)
            superBtnY = (defaultAimPadY - diag).coerceAtLeast(Ui.dp(80f))
        }

        // Menu layout (monotonically stacked with zero overlap across portrait, cover & short landscape)
        val panelW = minOf(w * 0.90f, Ui.dp(540f))
        val panelLeft = (w - panelW) * 0.5f
        val gap = Ui.dp(10f)

        if (shortLand) {
            // Short landscape: mode + upgrade share top row, 4 hero cards middle, playBtn bottom
            val row1Top = Ui.dp(64f)
            val row1H = Ui.dp(42f)
            val halfW = (panelW - gap) * 0.5f
            modeBtn.rect.set(panelLeft, row1Top, panelLeft + halfW, row1Top + row1H)
            modeBtn.textSize = Ui.dp(14f)
            upgradeBtn.rect.set(panelLeft + halfW + gap, row1Top, panelLeft + panelW, row1Top + row1H)
            upgradeBtn.textSize = Ui.dp(14f)

            val heroTop = row1Top + row1H + Ui.dp(10f)
            val playH = Ui.dp(50f)
            val playTop = (h - playH - Ui.dp(14f)).coerceAtLeast(heroTop + Ui.dp(66f))
            val ch = (playTop - heroTop - Ui.dp(12f)).coerceIn(Ui.dp(54f), Ui.dp(86f))
            val cw = (panelW - gap * 3f) / 4f
            for (i in 0 until HERO_COUNT) {
                val x = panelLeft + i * (cw + gap)
                heroBtns[i].rect.set(x, heroTop, x + cw, heroTop + ch)
                heroBtns[i].textSize = Ui.dp(15f)
            }
            val playW = minOf(panelW, Ui.dp(320f))
            playBtn.rect.set((w - playW) * 0.5f, playTop, (w + playW) * 0.5f, playTop + playH)
            playBtn.textSize = Ui.dp(18f)
        } else {
            val modeW = minOf(panelW * 0.72f, Ui.dp(290f))
            val modeTop = Ui.dp(70f)
            val modeH = Ui.dp(40f)
            modeBtn.rect.set((w - modeW) * 0.5f, modeTop, (w + modeW) * 0.5f, modeTop + modeH)
            modeBtn.textSize = Ui.dp(15f)

            val heroTop = maxOf(modeTop + modeH + Ui.dp(12f), h * 0.22f)
            val heroBottom: Float
            if (isWideLayout || w >= Ui.dp(520f)) {
                val cw = (panelW - gap * 3f) / 4f
                val ch = Ui.dp(88f)
                for (i in 0 until HERO_COUNT) {
                    val x = panelLeft + i * (cw + gap)
                    heroBtns[i].rect.set(x, heroTop, x + cw, heroTop + ch)
                    heroBtns[i].textSize = Ui.dp(16f)
                }
                heroBottom = heroTop + ch
            } else {
                val availForHeroes = (h - heroTop - Ui.dp(166f)).coerceAtLeast(Ui.dp(116f))
                val ch = minOf(Ui.dp(74f), (availForHeroes - gap) * 0.5f)
                val cw = (panelW - gap) * 0.5f
                for (i in 0 until HERO_COUNT) {
                    val col = i % 2
                    val row = i / 2
                    val x = panelLeft + col * (cw + gap)
                    val y = heroTop + row * (ch + gap)
                    heroBtns[i].rect.set(x, y, x + cw, y + ch)
                    heroBtns[i].textSize = Ui.dp(15f)
                }
                heroBottom = heroTop + ch * 2f + gap
            }

            val upgTop = heroBottom + Ui.dp(12f)
            val upgH = Ui.dp(50f)
            val upgW = minOf(panelW, Ui.dp(340f))
            upgradeBtn.rect.set((w - upgW) * 0.5f, upgTop, (w + upgW) * 0.5f, upgTop + upgH)
            upgradeBtn.textSize = Ui.dp(15f)

            val playH = Ui.dp(60f)
            val playTop = maxOf(upgTop + upgH + Ui.dp(18f), h - playH - Ui.dp(22f))
                .coerceAtMost(h - playH - Ui.dp(10f))
            val playW = minOf(panelW, Ui.dp(340f))
            playBtn.rect.set((w - playW) * 0.5f, playTop, (w + playW) * 0.5f, playTop + playH)
            playBtn.textSize = Ui.dp(20f)
        }

        // Game Over Card layout (guarantees zero overlap on short landscape & cover screens)
        val cardW = minOf(w * 0.88f, Ui.dp(400f))
        val cardH = maxOf(h * 0.54f, Ui.dp(278f)).coerceAtMost(h - Ui.dp(24f))
        val cardTop = ((h - cardH) * 0.5f).coerceAtLeast(Ui.dp(12f))
        cardRect.set((w - cardW) * 0.5f, cardTop, (w + cardW) * 0.5f, cardTop + cardH)
        if (cardH < Ui.dp(266f)) {
            val btnW = (cardW - Ui.dp(36f)) * 0.5f
            val btnTop = cardRect.bottom - Ui.dp(54f)
            retryBtn.rect.set(cardRect.left + Ui.dp(14f), btnTop, cardRect.left + Ui.dp(14f) + btnW, cardRect.bottom - Ui.dp(12f))
            heroesBtn.rect.set(cardRect.right - Ui.dp(14f) - btnW, btnTop, cardRect.right - Ui.dp(14f), cardRect.bottom - Ui.dp(12f))
        } else {
            val btnW = cardW - Ui.dp(40f)
            retryBtn.rect.set((w - btnW) * 0.5f, cardRect.bottom - Ui.dp(116f), (w + btnW) * 0.5f, cardRect.bottom - Ui.dp(66f))
            heroesBtn.rect.set((w - btnW) * 0.5f, cardRect.bottom - Ui.dp(56f), (w + btnW) * 0.5f, cardRect.bottom - Ui.dp(12f))
        }
        retryBtn.textSize = Ui.dp(16f)
        heroesBtn.textSize = Ui.dp(15f)
    }

    // ---- 2D HUD Drawing (ZERO allocations!) ----

    override fun draw(c: Canvas) {
        backBtn.draw(c)
        val w = width.toFloat()
        val h = height.toFloat()

        when (gameState) {
            STATE_MENU -> drawMenuHud(c, w)
            STATE_PLAY -> drawPlayHud(c, w, h)
            STATE_OVER -> drawOverHud(c, w)
        }

        // Status banner if active
        if (statusBannerTimer > 0f && statusBanner.isNotEmpty()) {
            toastRect.set(w * 0.5f - Ui.dp(150f), Ui.dp(66f), w * 0.5f + Ui.dp(150f), Ui.dp(96f))
            Ui.roundRect(c, toastRect, Ui.dp(14f), 0xCC10142C.toInt())
            Ui.textCenter(c, statusBanner, w * 0.5f, toastRect.centerY(), Ui.dp(13f), 0xFFFFD166.toInt())
        }

        // Pre-allocated floating text pool
        synchronized(hudLock) {
            floatingText.draw(c, Ui.dp(20f))
        }
    }

    private fun drawMenuHud(c: Canvas, w: Float) {
        Ui.textCenter(c, "BRAWL PODS 3D", w * 0.5f, Ui.dp(26f), Ui.dp(24f), Ui.TEXT)

        sbGarInfo.setLength(0)
        sbGarInfo.append("COINS: ").append(Progression.coins)
            .append("  ·  ").append(Progression.diffName)
            .append("  ·  BEST ").append(cachedBestScore)
        hudSubText.textSize = Ui.dp(13f)
        hudSubText.color = 0xFFFFD166.toInt()
        c.drawText(sbGarInfo, 0, sbGarInfo.length, w * 0.5f, Ui.dp(50f), hudSubText)

        val canCommand = !session.isOnline || session.isHost || localTakeover
        modeBtn.enabled = canCommand
        modeBtn.draw(c)

        for (i in 0 until HERO_COUNT) {
            val hb = heroBtns[i]
            if (i == selectedHero) {
                hpBarBg.set(hb.rect.left - Ui.dp(3f), hb.rect.top - Ui.dp(3f), hb.rect.right + Ui.dp(3f), hb.rect.bottom + Ui.dp(3f))
                Ui.roundRect(c, hpBarBg, Ui.dp(16f), 0xFFFFFFFF.toInt())
            }
            hb.draw(c)
        }

        upgradeBtn.draw(c)

        if (session.isOnline && !localTakeover) {
            sbNetInfo.setLength(0)
            sbNetInfo.append("LAN PLAYERS: ").append(session.players.size).append("/6 + AI BOTS")
            hudSubText.textSize = Ui.dp(12f)
            hudSubText.color = 0xFF00F5D4.toInt()
            val netInfoY = if (isWideLayout && height < Ui.dp(460f)) {
                playBtn.rect.top - Ui.dp(8f)
            } else {
                upgradeBtn.rect.bottom + Ui.dp(14f)
            }
            c.drawText(sbNetInfo, 0, sbNetInfo.length, w * 0.5f, netInfoY, hudSubText)
        }

        playBtn.enabled = canCommand
        playBtn.draw(c)
    }

    private fun drawPlayHud(c: Canvas, w: Float, h: Float) {
        synchronized(hudLock) {
            // Top Score Pill
            hudPillRect.set(w * 0.5f - Ui.dp(128f), Ui.dp(12f), w * 0.5f + Ui.dp(128f), Ui.dp(54f))
            Ui.roundRect(c, hudPillRect, Ui.dp(18f), 0xBB10142C.toInt())

            sbScore.setLength(0)
            if (gameMode == MODE_GEM_GRAB) {
                sbScore.append("BLUE ").append(hudTeam0Gems)
                    .append("  ·  ").append(hudMatchSec).append("s  ·  RED ").append(hudTeam1Gems)
            } else {
                sbScore.append("ALIVE ").append(hudAliveCount).append("/6  ·  RING ").append(hudStormMeters).append('m')
            }
            hudText.textSize = Ui.dp(15f)
            hudText.color = Ui.TEXT
            c.drawText(sbScore, 0, sbScore.length, w * 0.5f, Ui.dp(38f), hudText)

            // Gem Grab Countdown Banner
            if (gameMode == MODE_GEM_GRAB && hudCountdownSec >= 0) {
                sbBanner.setLength(0)
                if (hudCountdownTeam == hudPodTeam[localSlot]) {
                    sbBanner.append("HOLD GEMS! ").append(hudCountdownSec).append('s')
                    hudText.color = 0xFF00F5D4.toInt()
                } else {
                    sbBanner.append("ENEMY COUNTDOWN! ").append(hudCountdownSec).append('s')
                    hudText.color = 0xFFFF006E.toInt()
                }
                hudText.textSize = Ui.dp(20f)
                c.drawText(sbBanner, 0, sbBanner.length, w * 0.5f, Ui.dp(80f), hudText)
            }

            // Overhead Pod HP Bars & Gem/Cube Badges
            val bw = Ui.dp(56f)
            val bh = Ui.dp(7f)
            for (s in 0 until MAX_PODS) {
                if (!hudPodAlive[s] || !podScreenVis[s]) continue
                val sx = podScreenX[s]
                val sy = podScreenY[s] - Ui.dp(18f)
                val frac = (hudPodHp[s].toFloat() / hudPodMaxHp[s].coerceAtLeast(1)).coerceIn(0f, 1f)
                hpBarBg.set(sx - bw * 0.5f - 2f, sy - 2f, sx + bw * 0.5f + 2f, sy + bh + 2f)
                Ui.roundRect(c, hpBarBg, Ui.dp(4f), 0xCC090B18.toInt())

                val fillCol = when {
                    s == localSlot -> 0xFF2EB872.toInt()
                    hudPodTeam[s] == hudPodTeam[localSlot] -> 0xFF3A86FF.toInt()
                    else -> 0xFFFF006E.toInt()
                }
                hpBarFg.set(sx - bw * 0.5f, sy, sx - bw * 0.5f + bw * frac, sy + bh)
                Ui.roundRect(c, hpBarFg, Ui.dp(3f), fillCol)

                val countVal = if (gameMode == MODE_GEM_GRAB) hudPodGems[s] else hudPodCubes[s]
                if (countVal > 0) {
                    sbBadge.setLength(0)
                    sbBadge.append(if (gameMode == MODE_GEM_GRAB) "G:" else "P:").append(countVal)
                    hudText.textSize = Ui.dp(11f)
                    hudText.color = if (gameMode == MODE_GEM_GRAB) 0xFF00F5D4.toInt() else 0xFFFFBE0B.toInt()
                    c.drawText(sbBadge, 0, sbBadge.length, sx, sy - Ui.dp(5f), hudText)
                }
            }

            // Respawn / Spectate Overlay
            if (!hudLocalAlive) {
                if (gameMode == MODE_GEM_GRAB) {
                    sbBanner.setLength(0)
                    sbBanner.append("RESPAWNING IN ").append(ceil(hudLocalRespawn).toInt().coerceAtLeast(1)).append("s")
                    hudText.textSize = Ui.dp(24f)
                    hudText.color = 0xFFFFBE0B.toInt()
                    c.drawText(sbBanner, 0, sbBanner.length, w * 0.5f, h * 0.35f, hudText)
                } else {
                    hudText.textSize = Ui.dp(20f)
                    hudText.color = 0xFFFF5C8A.toInt()
                    c.drawText("ELIMINATED · SPECTATING", w * 0.5f, h * 0.24f, hudText)
                }
            }

            // Local Player Bottom-Center Compact Status
            sbSub.setLength(0)
            sbSub.append("HP ").append(hudLocalHp).append('/').append(hudLocalMaxHp)
                .append("  ·  KO ").append(hudLocalKills)
            if (hudLocalCubes > 0) sbSub.append("  ·  PWR +").append(hudLocalCubes)
            hudText.textSize = Ui.dp(13f)
            hudText.color = 0xFFE9ECEF.toInt()
            c.drawText(sbSub, 0, sbSub.length, w * 0.5f, h - Ui.dp(18f), hudText)

            if (hintTimer > 0f) {
                hudSubText.textSize = Ui.dp(12f)
                hudSubText.color = 0xCCFFFFFF.toInt()
                c.drawText("Left: Move · Right: Drag Aim or Tap Auto-Fire", w * 0.5f, h - Ui.dp(40f), hudSubText)
            }

            // Left Virtual Move Stick
            val mx = if (movePointerId != -1) moveCenterX else defaultMovePadX
            val my = if (movePointerId != -1) moveCenterY else defaultMovePadY
            val mkx = if (movePointerId != -1) moveKnobX else mx
            val mky = if (movePointerId != -1) moveKnobY else my
            hudFill.color = 0x33FFFFFF
            c.drawCircle(mx, my, stickRadius, hudFill)
            hudStroke.color = 0x77FFFFFF
            hudStroke.strokeWidth = Ui.dp(2f)
            c.drawCircle(mx, my, stickRadius, hudStroke)
            hudFill.color = if (movePointerId != -1) 0xCC00F5D4.toInt() else 0x88FFFFFF.toInt()
            c.drawCircle(mkx, mky, stickRadius * 0.40f, hudFill)

            // Right Virtual Aim/Fire Stick
            val ax = if (aimPointerId != -1 && !aimIsSuper) aimCenterX else defaultAimPadX
            val ay = if (aimPointerId != -1 && !aimIsSuper) aimCenterY else defaultAimPadY
            val akx = if (aimPointerId != -1 && !aimIsSuper) aimKnobX else ax
            val aky = if (aimPointerId != -1 && !aimIsSuper) aimKnobY else ay
            hudFill.color = 0x33FF006E
            c.drawCircle(ax, ay, stickRadius, hudFill)
            hudStroke.color = 0x88FF006E.toInt()
            hudStroke.strokeWidth = Ui.dp(2f)
            c.drawCircle(ax, ay, stickRadius, hudStroke)
            hudFill.color = if (aimPointerId != -1 && !aimIsSuper) 0xEEFF006E.toInt() else 0x99FF5C8A.toInt()
            c.drawCircle(akx, aky, stickRadius * 0.40f, hudFill)

            // SUPER Button
            val supFrac = (hudLocalSuper / 100f).coerceIn(0f, 1f)
            val supReady = supFrac >= 1f
            hudFill.color = if (supReady) 0xEEFFBE0B.toInt() else 0x661C2246
            c.drawCircle(superBtnX, superBtnY, superBtnR, hudFill)
            hudStroke.color = if (supReady) 0xFFFFFFFF.toInt() else 0xAAFFBE0B.toInt()
            hudStroke.strokeWidth = Ui.dp(if (supReady) 3.5f else 2f)
            c.drawCircle(superBtnX, superBtnY, superBtnR, hudStroke)
            if (!supReady && supFrac > 0.01f) {
                hpBarBg.set(superBtnX - superBtnR, superBtnY - superBtnR, superBtnX + superBtnR, superBtnY + superBtnR)
                hudStroke.color = 0xFFFFBE0B.toInt()
                hudStroke.strokeWidth = Ui.dp(4f)
                c.drawArc(hpBarBg, -90f, supFrac * 360f, false, hudStroke)
            }
            sbSuper.setLength(0)
            if (supReady) sbSuper.append("SUPER!") else sbSuper.append(hudLocalSuper.toInt()).append('%')
            hudText.textSize = Ui.dp(if (supReady) 13f else 12f)
            hudText.color = if (supReady) 0xFF0F1226.toInt() else Ui.TEXT
            c.drawText(sbSuper, 0, sbSuper.length, superBtnX, superBtnY + Ui.dp(4f), hudText)
        }
    }

    private fun drawOverHud(c: Canvas, w: Float) {
        Ui.roundRect(c, cardRect, Ui.dp(20f), 0xEE10142C.toInt())
        sbOverTitle.setLength(0)
        if (gameMode == MODE_GEM_GRAB) {
            sbOverTitle.append(if (playerWon) "VICTORY!" else "DEFEAT")
        } else {
            if (playerWon) sbOverTitle.append("#1 CHAMPION!")
            else sbOverTitle.append("RANK #").append(localPlacement)
        }
        hudText.textSize = Ui.dp(26f)
        hudText.color = if (playerWon) 0xFF00F5D4.toInt() else 0xFFFF006E.toInt()
        c.drawText(sbOverTitle, 0, sbOverTitle.length, w * 0.5f, cardRect.top + Ui.dp(40f), hudText)

        sbOverStats.setLength(0)
        sbOverStats.append("SCORE ").append(finalScore)
            .append("  ·  KO ").append(hudLocalKills)
        hudText.textSize = Ui.dp(17f)
        hudText.color = Ui.TEXT
        c.drawText(sbOverStats, 0, sbOverStats.length, w * 0.5f, cardRect.top + Ui.dp(76f), hudText)

        sbOverBest.setLength(0)
        sbOverBest.append("BEST ").append(cachedBestScore)
            .append("  ·  COINS ").append(Progression.coins)
        hudSubText.textSize = Ui.dp(14f)
        hudSubText.color = 0xFFFFD166.toInt()
        c.drawText(sbOverBest, 0, sbOverBest.length, w * 0.5f, cardRect.top + Ui.dp(106f), hudSubText)

        if (cachedOverToast.isNotEmpty()) {
            hudSubText.textSize = Ui.dp(13f)
            hudSubText.color = 0xFF2EB872.toInt()
            c.drawText(cachedOverToast, w * 0.5f, cardRect.top + Ui.dp(132f), hudSubText)
        }

        retryBtn.enabled = !session.isOnline || session.isHost || localTakeover
        retryBtn.draw(c)
        heroesBtn.draw(c)
    }

    // ---- Multi-Touch Twin-Stick + Auto-Aim Tap Fallback ----

    override fun onTouch(e: MotionEvent): Boolean {
        if (gameState != STATE_PLAY) {
            touchSet.items.clear()
            touchSet.items.add(backBtn)
            if (gameState == STATE_MENU) {
                touchSet.items.add(modeBtn)
                for (i in 0 until HERO_COUNT) touchSet.items.add(heroBtns[i])
                touchSet.items.add(upgradeBtn)
                touchSet.items.add(playBtn)
            } else {
                touchSet.items.add(retryBtn)
                touchSet.items.add(heroesBtn)
            }
            return touchSet.onTouch(e, app)
        }

        val action = e.actionMasked
        val idx = e.actionIndex
        val pid = e.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val tx = e.getX(idx)
                val ty = e.getY(idx)
                if (backBtn.rect.contains(tx, ty)) {
                    SoundEngine.tap()
                    app.back()
                    return true
                }
                val dSupX = tx - superBtnX
                val dSupY = ty - superBtnY
                if (dSupX * dSupX + dSupY * dSupY <= (superBtnR * 1.25f) * (superBtnR * 1.25f)) {
                    if (podSuper[localSlot] >= 100f && aimPointerId == -1) {
                        aimPointerId = pid
                        aimCenterX = superBtnX
                        aimCenterY = superBtnY
                        aimKnobX = tx
                        aimKnobY = ty
                        aimStartTimeNs = System.nanoTime()
                        aimDragged = false
                        aimIsSuper = true
                    }
                } else if (tx < width * 0.48f && movePointerId == -1) {
                    movePointerId = pid
                    moveCenterX = tx.coerceIn(stickRadius + Ui.dp(10f), width * 0.44f)
                    moveCenterY = ty.coerceIn(Ui.dp(90f), height - stickRadius - Ui.dp(10f))
                    updateMoveStick(tx, ty)
                } else if (tx >= width * 0.48f && aimPointerId == -1) {
                    aimPointerId = pid
                    aimCenterX = tx.coerceIn(width * 0.52f, width - stickRadius - Ui.dp(10f))
                    aimCenterY = ty.coerceIn(Ui.dp(90f), height - stickRadius - Ui.dp(10f))
                    aimKnobX = tx
                    aimKnobY = ty
                    aimStartTimeNs = System.nanoTime()
                    aimDragged = false
                    aimIsSuper = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until e.pointerCount) {
                    val pId = e.getPointerId(p)
                    val px = e.getX(p)
                    val py = e.getY(p)
                    if (pId == movePointerId) {
                        updateMoveStick(px, py)
                    } else if (pId == aimPointerId) {
                        updateAimStick(px, py)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (pid == movePointerId) {
                    movePointerId = -1
                    inputMoveX = 0f
                    inputMoveZ = 0f
                }
                if (pid == aimPointerId) {
                    val elapsedMs = (System.nanoTime() - aimStartTimeNs) / 1_000_000L
                    if (aimIsSuper) {
                        if (podSuper[localSlot] >= 100f) {
                            queuedSuper = true
                        }
                    } else if (!aimDragged || elapsedMs < 185L) {
                        // 1-hand / quick-tap auto-aim fallback!
                        queuedAutoFire = true
                    }
                    aimPointerId = -1
                    inputFiring = false
                    aimIsSuper = false
                }
            }
        }
        app.postInvalidate()
        return true
    }

    private fun updateMoveStick(tx: Float, ty: Float) {
        val dx = tx - moveCenterX
        val dy = ty - moveCenterY
        val dist = sqrt(dx * dx + dy * dy)
        val clamped = dist.coerceAtMost(stickRadius)
        if (dist > 1e-3f) {
            val nx = dx / dist
            val ny = dy / dist
            moveKnobX = moveCenterX + nx * clamped
            moveKnobY = moveCenterY + ny * clamped
            val mag = (clamped / stickRadius).coerceIn(0f, 1f)
            inputMoveX = nx * mag
            inputMoveZ = ny * mag
        } else {
            moveKnobX = moveCenterX; moveKnobY = moveCenterY
            inputMoveX = 0f; inputMoveZ = 0f
        }
    }

    private fun updateAimStick(tx: Float, ty: Float) {
        val dx = tx - aimCenterX
        val dy = ty - aimCenterY
        val dist = sqrt(dx * dx + dy * dy)
        val clamped = dist.coerceAtMost(stickRadius)
        if (dist > 1e-3f) {
            val nx = dx / dist
            val ny = dy / dist
            aimKnobX = aimCenterX + nx * clamped
            aimKnobY = aimCenterY + ny * clamped
            if (dist > Ui.dp(14f)) {
                aimDragged = true
                inputAimX = nx
                inputAimZ = ny
                if (!aimIsSuper) inputFiring = true
            }
        }
    }

    override fun onDestroy() {
        clearControls()
        super.onDestroy()
    }
}
