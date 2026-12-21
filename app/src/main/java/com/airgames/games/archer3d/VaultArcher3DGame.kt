// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.archer3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Vault Archer 3D — Archero-inspired stop-to-shoot 3D room-by-room dungeon crawler.
 * Move with 1-thumb joystick to dodge telegraphed laser lines & bouncing orbs;
 * release or hold still to auto-fire arrows at the nearest dungeon foe!
 */
class VaultArcher3DGame(app: AppView, session: Session) : Game3D(app, session) {

    enum class DungeonUpgrade(
        val title: String,
        val desc: String,
        val badge: String,
        val color: Int
    ) {
        RICOCHET("Ricochet", "Arrows bounce to nearby foes", "⚡", 0xFF00F5D4.toInt()),
        MULTISHOT("Multishot (+1)", "+1 arrow per forward volley", "🏹", 0xFFFF9F1C.toInt()),
        DIAGONAL("Diagonal Arrows", "+2 angled side arrows", "⤢", 0xFF9B5DE5.toInt()),
        BOUNCY_WALLS("Bouncy Walls", "Arrows rebound off walls", "◈", 0xFF4F8CFF.toInt()),
        PIERCING("Piercing", "Arrows pierce through foes", "➤", 0xFFFF5C8A.toInt()),
        ATTACK_SPEED("Attack Speed", "+22% faster bow draw", "✦", 0xFF2EB872.toInt())
    }

    companion object {
        val INFO = GameInfo(
            id = "archer3d",
            name = "Vault Archer 3D",
            tagline = "Stop-to-shoot 3D dungeon crawler",
            color = 0xFFFF9F1C.toInt(),
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = "3D"
        ) { a, s -> VaultArcher3DGame(a, s) }

        const val GEAR_BOW = "archer_bow"
        const val GEAR_QUIVER = "archer_quiver"
        const val GEAR_CLOAK = "archer_cloak"
        const val GEAR_MAX_LEVEL = 5

        private const val STATE_MENU = 0
        private const val STATE_PLAY = 1
        private const val STATE_DRAFT = 2
        private const val STATE_OVER = 3

        private const val ROOM_HALF_W = 8.0f
        private const val ROOM_HALF_D = 10.5f
        private const val PLAY_HALF_W = 7.25f
        private const val PLAY_HALF_D = 9.55f

        private const val MAX_OBS = 8
        private const val MAX_ENEMIES = 16
        private const val MAX_ARROWS = 64
        private const val MAX_E_ORBS = 48
        private const val MAX_LOOT = 28

        private const val ENEMY_SNIPER = 0
        private const val ENEMY_ORB_IMP = 1
        private const val ENEMY_CHARGER = 2
        private const val ENEMY_BOSS = 3

        private const val ORB_BOUNCE = 0
        private const val ORB_LASER = 1

        private const val RAD_TO_DEG = (180.0 / PI).toFloat()
        private const val DEG_TO_RAD = (PI / 180.0).toFloat()

        private val BOSS_NAMES = arrayOf("VAULT TITAN", "OBSIDIAN ARCHON", "IRON COLOSSUS")

        /** Pure-Kotlin shot spread calculator (degrees relative to aim direction), testable on JVM. */
        @JvmStatic
        fun computeShotAngles(multishot: Int, diagonal: Int): FloatArray {
            val fwd = 1 + multishot.coerceIn(0, 6)
            val diag = diagonal.coerceIn(0, 3)
            val out = FloatArray(fwd + diag * 2)
            var idx = 0
            if (fwd == 1) {
                out[idx++] = 0f
            } else {
                val step = 10f
                val half = (fwd - 1) * 0.5f
                for (i in 0 until fwd) {
                    out[idx++] = (i - half) * step
                }
            }
            for (d in 0 until diag) {
                val ang = 35f + d * 14f
                out[idx++] = -ang
                out[idx++] = ang
            }
            out.sort()
            return out
        }

        /** Pure-Kotlin deterministic 3-card roguelite draft roller, testable on JVM. */
        @JvmStatic
        fun rollDungeonDraft(seed: Long): List<DungeonUpgrade> {
            val pool = DungeonUpgrade.entries.toMutableList()
            val rng = Random(seed)
            for (i in pool.size - 1 downTo 1) {
                val j = rng.nextInt(i + 1)
                val tmp = pool[i]
                pool[i] = pool[j]
                pool[j] = tmp
            }
            return listOf(pool[0], pool[1], pool[2])
        }

        @JvmStatic
        fun gearUpgradeCost(currentLevel: Int): Int = 25 + currentLevel.coerceAtLeast(0) * 25
    }

    override val skyR = 0.05f
    override val skyG = 0.05f
    override val skyB = 0.11f
    override val fogDensity = 0.011f
    override val musicMood = SoundEngine.Mood.ACTION

    // GL Meshes (created in onGlInit)
    private var boxMesh: Mesh3D? = null
    private var pillarMesh: Mesh3D? = null
    private var sphereMesh: Mesh3D? = null
    private var torusMesh: Mesh3D? = null
    private var arrowMesh: Mesh3D? = null
    private var bowMesh: Mesh3D? = null

    private val prefs = app.context.getSharedPreferences("airgames_scores", Context.MODE_PRIVATE)
    @Volatile private var bestScore = prefs.getInt("archer3d_best", 0)
    @Volatile private var bestStage = prefs.getInt("archer3d_best_stage", 1)

    @Volatile private var state = STATE_MENU
    @Volatile private var endingRun = false
    @Volatile private var draftPending = false
    @Volatile private var stage = 1
    @Volatile private var score = 0
    @Volatile private var hp = 5
    @Volatile private var maxHp = 5
    @Volatile private var runCoins = 0
    @Volatile private var roomCleared = false
    @Volatile private var bossActiveIdx = -1
    @Volatile private var bossHpNow = 0
    @Volatile private var bossHpMax = 1
    @Volatile private var bossName = "VAULT TITAN"
    @Volatile private var bannerText = ""
    @Volatile private var bannerTimer = 0f

    private var runSeed = 1L
    private var runStartMs = 0L
    private var hasPlayedOnce = false
    private var lastHudTick = 0L

    // Player physics & combat state
    private var px = 0f
    private var pz = 7.4f
    private var playerYaw = 0f // 0 = facing -Z (north)
    private var bowRecoil = 0f
    private var invulnTimer = 0f
    private var fireCd = 0f
    @Volatile private var isMoving = false
    @Volatile private var moveX = 0f
    @Volatile private var moveZ = 0f

    // Roguelite draft stacks
    private var upgRicochet = 0
    private var upgMultishot = 0
    private var upgDiagonal = 0
    private var upgBouncyWalls = 0
    private var upgPiercing = 0
    private var upgAtkSpeed = 0

    private val cachedShotAngles = FloatArray(16)
    private var cachedShotCount = 1

    // 1-thumb virtual joystick state
    @Volatile private var joyActive = false
    @Volatile private var joyPointerId = -1
    @Volatile private var joyBaseX = 0f
    @Volatile private var joyBaseY = 0f
    @Volatile private var joyCurX = 0f
    @Volatile private var joyCurY = 0f
    private var joyDeadzonePx = 12f
    private var joyMaxRadPx = 76f

    // Obstacles / Pillars pool
    private val obsActive = BooleanArray(MAX_OBS)
    private val obsX = FloatArray(MAX_OBS)
    private val obsZ = FloatArray(MAX_OBS)
    private val obsR = FloatArray(MAX_OBS)
    private val obsKind = IntArray(MAX_OBS) // 0=marble, 1=wood, 2=metal

    // Enemies pool
    private val eActive = BooleanArray(MAX_ENEMIES)
    private val eType = IntArray(MAX_ENEMIES)
    private val eX = FloatArray(MAX_ENEMIES)
    private val eZ = FloatArray(MAX_ENEMIES)
    private val eVx = FloatArray(MAX_ENEMIES)
    private val eVz = FloatArray(MAX_ENEMIES)
    private val eHp = IntArray(MAX_ENEMIES)
    private val eMaxHp = IntArray(MAX_ENEMIES)
    private val eRad = FloatArray(MAX_ENEMIES)
    private val eCd = FloatArray(MAX_ENEMIES)
    private val eTelegraph = FloatArray(MAX_ENEMIES)
    private val eTeleMax = FloatArray(MAX_ENEMIES)
    private val eAimX = FloatArray(MAX_ENEMIES)
    private val eAimZ = FloatArray(MAX_ENEMIES)
    private val ePattern = IntArray(MAX_ENEMIES)
    private val eHitFlash = FloatArray(MAX_ENEMIES)
    private val eYaw = FloatArray(MAX_ENEMIES)

    // Player arrows pool
    private val aActive = BooleanArray(MAX_ARROWS)
    private val aX = FloatArray(MAX_ARROWS)
    private val aZ = FloatArray(MAX_ARROWS)
    private val aVx = FloatArray(MAX_ARROWS)
    private val aVz = FloatArray(MAX_ARROWS)
    private val aYaw = FloatArray(MAX_ARROWS)
    private val aDmg = IntArray(MAX_ARROWS)
    private val aRicochetLeft = IntArray(MAX_ARROWS)
    private val aWallBounceLeft = IntArray(MAX_ARROWS)
    private val aPiercing = BooleanArray(MAX_ARROWS)
    private val aLastHit = IntArray(MAX_ARROWS)
    private val aLife = FloatArray(MAX_ARROWS)

    // Enemy projectiles / orbs pool
    private val eoActive = BooleanArray(MAX_E_ORBS)
    private val eoKind = IntArray(MAX_E_ORBS)
    private val eoX = FloatArray(MAX_E_ORBS)
    private val eoZ = FloatArray(MAX_E_ORBS)
    private val eoVx = FloatArray(MAX_E_ORBS)
    private val eoVz = FloatArray(MAX_E_ORBS)
    private val eoRad = FloatArray(MAX_E_ORBS)
    private val eoBounces = IntArray(MAX_E_ORBS)
    private val eoLife = FloatArray(MAX_E_ORBS)

    // Loot coins & hearts pool
    private val lActive = BooleanArray(MAX_LOOT)
    private val lKind = IntArray(MAX_LOOT) // 0=coin, 1=heart
    private val lX = FloatArray(MAX_LOOT)
    private val lZ = FloatArray(MAX_LOOT)
    private val lValue = IntArray(MAX_LOOT)

    // Draft choices (pre-allocated array)
    private val draftChoices = Array(3) { DungeonUpgrade.MULTISHOT }
    private val draftButtons = Array(3) { idx ->
        Button("", 0xFF1C2246.toInt()) { chooseDraft(idx) }
    }

    // Coin Garage buttons (pre-allocated array)
    private val garageKeys = arrayOf(GEAR_BOW, GEAR_QUIVER, GEAR_CLOAK)
    private val garageTitles = arrayOf("BOW", "QUIVER", "CLOAK")
    private val garageEffects = arrayOf("+20% DMG", "+10% SPD", "+1 HP")
    private val garageButtons = Array(3) { idx ->
        Button("", 0xFF262D5A.toInt()) { buyGearUpgrade(idx) }
    }

    // UI Buttons & Pre-allocated Canvas Paints/Rects (ZERO allocs in draw!)
    private val backBtn = Button("‹", 0x9912162E.toInt()) { app.back() }
    private val playBtn = Button("ENTER VAULT", 0xFFFF9F1C.toInt(), "Move to dodge · stop to shoot") { startGame() }
    private val diffBtn = Button("NORMAL", 0xFF4F8CFF.toInt(), "Difficulty") {
        Progression.cycleDifficulty()
        syncMenuLabels()
        app.postInvalidate()
    }
    private val retryBtn = Button("DESCEND AGAIN", 0xFFFF9F1C.toInt()) { startGame() }
    private val menuBtn = Button("COIN GARAGE", 0xFF262D5A.toInt()) {
        state = STATE_MENU
        syncMenuLabels()
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        app.postInvalidate()
    }
    private val touchSet = ButtonSet()

    private val floatingText = FloatingTextPool(32)
    private val projIn = FloatArray(4)
    private val projOut = FloatArray(4)

    // Pre-allocated drawing rects & paints for zero-alloc draw()
    private val cardRect = RectF()
    private val garagePanelRect = RectF()
    private val bossBarBg = RectF()
    private val bossBarFill = RectF()
    private val hpPillRect = RectF()
    private val draftBackdrop = RectF()
    private val joyPaintOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x77FFFFFF.toInt()
    }
    private val joyPaintInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x99FF9F1C.toInt()
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    // Cached HUD strings to prevent String allocation in draw()
    private var lastSyncedStage = -1
    private var lastSyncedScore = -1
    private var lastSyncedHp = -1
    private var lastSyncedMaxHp = -1
    private var lastSyncedCoins = -1
    private var lastSyncedBossHp = -1
    private var lastSyncedBossName = ""
    @Volatile private var cachedStageHud = "STAGE 1"
    @Volatile private var cachedScoreHud = "SCORE 0"
    @Volatile private var cachedHpHud = "HP 5/5"
    @Volatile private var cachedRunCoinsHud = "🪙 0"
    @Volatile private var cachedBossHud = ""
    @Volatile private var cachedMenuCoinsHud = "🪙 100"
    @Volatile private var cachedMenuBestHud = "BEST 0 · STAGE 1"
    @Volatile private var cachedOverScoreHud = "SCORE 0 · STAGE 1"
    @Volatile private var cachedOverBestHud = "BEST 0 · STAGE 1"
    @Volatile private var cachedOverCoinsHud = "+0 🪙 EARNED"
    @Volatile private var cachedDraftTitle = "STAGE 1 CLEARED!"

    // Computed Fold-responsive text anchor positions (set in layout)
    private var menuTitleY = 0f
    private var menuTitleSize = 0f
    private var menuBestY = 0f
    private var menuCoinsY = 0f
    private var draftTitleY = 0f
    private var draftSubY = 0f
    private var overTitleY = 0f
    private var overScoreY = 0f
    private var overBestY = 0f
    private var overCoinsY = 0f

    init {
        buildRoomLayout(1)
        syncMenuLabels()
    }

    private fun refreshShotAnglesCache() {
        val angles = computeShotAngles(upgMultishot, upgDiagonal)
        cachedShotCount = min(angles.size, cachedShotAngles.size)
        for (i in 0 until cachedShotCount) cachedShotAngles[i] = angles[i]
    }

    private fun syncMenuLabels() {
        diffBtn.label = Progression.diffName
        diffBtn.color = Progression.diffColor
        cachedMenuCoinsHud = "🪙 ${Progression.coins}"
        cachedMenuBestHud = "BEST $bestScore · STAGE $bestStage"
        for (i in 0 until 3) {
            val lv = Progression.getUpgradeLevel(garageKeys[i])
            val cost = gearUpgradeCost(lv)
            val b = garageButtons[i]
            if (lv >= GEAR_MAX_LEVEL) {
                b.label = "${garageTitles[i]} MAX"
                b.sub = garageEffects[i]
                b.color = 0xFF2EB872.toInt()
                b.enabled = false
            } else {
                b.label = "${garageTitles[i]} Lv.$lv"
                b.sub = "${garageEffects[i]} · $cost🪙"
                b.color = if (Progression.coins >= cost) 0xFF33417A.toInt() else Ui.CARD
                b.enabled = Progression.coins >= cost
            }
        }
    }

    private fun buyGearUpgrade(idx: Int) {
        if (state != STATE_MENU) return
        val key = garageKeys[idx]
        val lv = Progression.getUpgradeLevel(key)
        val cost = gearUpgradeCost(lv)
        if (Progression.upgradeItem(key, GEAR_MAX_LEVEL, cost)) {
            SoundEngine.coin(lv + 1)
            SoundEngine.perfect(lv + 1)
            SoundEngine.haptic(app, heavy = false)
            val btn = garageButtons[idx]
            synchronized(floatingText) {
                floatingText.spawn(btn.rect.centerX(), btn.rect.top, "${garageTitles[idx]} LV.${lv + 1}!", 0xFFFFD166.toInt(), 1.05f, 0.9f)
            }
            syncMenuLabels()
            app.postInvalidate()
        }
    }

    private fun startGame() {
        if (hasPlayedOnce) {
            GameStats.recordPlayStart(INFO.id, INFO.category)
        }
        hasPlayedOnce = true
        endingRun = false
        draftPending = false
        runStartMs = System.currentTimeMillis()
        runSeed = runStartMs xor (bestScore.toLong() shl 16) xor 0x5EEDL

        val cloakLv = Progression.getUpgradeLevel(GEAR_CLOAK)
        maxHp = 5 + cloakLv
        hp = maxHp
        stage = 1
        score = 0
        runCoins = 0

        upgRicochet = 0
        upgMultishot = 0
        upgDiagonal = 0
        upgBouncyWalls = 0
        upgPiercing = 0
        upgAtkSpeed = 0
        refreshShotAnglesCache()

        synchronized(floatingText) { floatingText.clear() }
        joyActive = false
        joyPointerId = -1
        isMoving = false
        moveX = 0f
        moveZ = 0f

        setupStage(1)
        state = STATE_PLAY
        SoundEngine.setMood(SoundEngine.Mood.ACTION)
        SoundEngine.boost()
        syncHudCache()
        app.postInvalidate()
    }

    private fun setupStage(stageNum: Int) {
        stage = stageNum
        px = 0f
        pz = 7.4f
        playerYaw = 0f
        bowRecoil = 0f
        invulnTimer = 0.9f
        fireCd = 0.25f
        roomCleared = false
        bossActiveIdx = -1

        for (i in 0 until MAX_ARROWS) aActive[i] = false
        for (i in 0 until MAX_E_ORBS) eoActive[i] = false
        for (i in 0 until MAX_LOOT) lActive[i] = false
        for (i in 0 until MAX_ENEMIES) eActive[i] = false

        buildRoomLayout(stageNum)
        spawnStageEnemies(stageNum)

        val isBoss = stageNum % 5 == 0
        SoundEngine.setMood(if (isBoss) SoundEngine.Mood.TENSE else SoundEngine.Mood.ACTION)
        SoundEngine.setIntensity((0.40f + stageNum * 0.04f).coerceIn(0.4f, 0.95f))
        bannerText = if (isBoss) "⚠ BOSS STAGE $stageNum!" else "STAGE $stageNum"
        bannerTimer = 1.6f
        if (isBoss) {
            cameraRig.zoomPunch(-5f)
            shake(0.55f)
        }
        syncHudCache()
    }

    private fun buildRoomLayout(stageNum: Int) {
        for (i in 0 until MAX_OBS) obsActive[i] = false
        val pattern = (stageNum - 1) % 4
        when (pattern) {
            0 -> {
                setObs(0, -3.6f, -3.2f, 0.72f, 0)
                setObs(1, 3.6f, -3.2f, 0.72f, 0)
                setObs(2, -3.6f, 3.2f, 0.72f, 1)
                setObs(3, 3.6f, 3.2f, 0.72f, 1)
            }
            1 -> {
                setObs(0, -4.3f, 0f, 0.75f, 2)
                setObs(1, 4.3f, 0f, 0.75f, 2)
                setObs(2, -2.3f, -4.4f, 0.65f, 1)
                setObs(3, 2.3f, -4.4f, 0.65f, 1)
                setObs(4, -2.3f, 3.9f, 0.65f, 0)
                setObs(5, 2.3f, 3.9f, 0.65f, 0)
            }
            2 -> {
                setObs(0, -3.1f, -1.8f, 0.74f, 0)
                setObs(1, 3.1f, -1.8f, 0.74f, 0)
                setObs(2, -4.8f, 3.4f, 0.68f, 1)
                setObs(3, 4.8f, 3.4f, 0.68f, 1)
                setObs(4, 0f, -5.0f, 0.68f, 2)
            }
            else -> {
                setObs(0, -4.6f, -4.8f, 0.75f, 2)
                setObs(1, 4.6f, -4.8f, 0.75f, 2)
                setObs(2, -4.6f, 4.2f, 0.75f, 0)
                setObs(3, 4.6f, 4.2f, 0.75f, 0)
            }
        }
    }

    private fun setObs(idx: Int, x: Float, z: Float, r: Float, kind: Int) {
        obsActive[idx] = true
        obsX[idx] = x
        obsZ[idx] = z
        obsR[idx] = r
        obsKind[idx] = kind
    }

    private fun spawnStageEnemies(stageNum: Int) {
        val diffMult = Progression.speedMult
        val hpScale = 1f + (stageNum - 1) * 0.24f + Progression.difficulty * 0.28f

        if (stageNum % 5 == 0) {
            // Boss stage
            val bossTier = (stageNum / 5).coerceAtLeast(1)
            val idx = 0
            eActive[idx] = true
            eType[idx] = ENEMY_BOSS
            eX[idx] = 0f
            eZ[idx] = -4.2f
            eVx[idx] = 0f
            eVz[idx] = 0f
            val bHp = (220f * hpScale * (0.9f + bossTier * 0.25f)).toInt()
            eHp[idx] = bHp
            eMaxHp[idx] = bHp
            eRad[idx] = 1.45f
            eCd[idx] = 1.0f
            eTelegraph[idx] = 0f
            eTeleMax[idx] = 0.95f
            eAimX[idx] = 0f
            eAimZ[idx] = 7f
            ePattern[idx] = 0
            eHitFlash[idx] = 0f
            eYaw[idx] = 180f

            bossActiveIdx = idx
            bossHpNow = bHp
            bossHpMax = bHp
            bossName = BOSS_NAMES[(bossTier - 1) % BOSS_NAMES.size]

            // Two escort imps on higher boss stages
            if (bossTier >= 2) {
                spawnEnemy(1, ENEMY_ORB_IMP, -4.8f, -6.4f, hpScale * 0.8f, diffMult)
                spawnEnemy(2, ENEMY_SNIPER, 4.8f, -6.4f, hpScale * 0.8f, diffMult)
            }
            return
        }

        val count = (3 + stageNum / 2).coerceAtMost(9)
        for (k in 0 until count) {
            val sx = ((k % 3) - 1) * 4.4f + (((stageNum * 37 + k * 53) % 100) / 100f - 0.5f) * 1.4f
            val sz = -7.2f + (k / 3) * 2.8f
            val type = when ((stageNum + k) % 3) {
                0 -> ENEMY_SNIPER
                1 -> ENEMY_ORB_IMP
                else -> ENEMY_CHARGER
            }
            spawnEnemy(k, type, sx.coerceIn(-6.2f, 6.2f), sz.coerceIn(-8.2f, 0.5f), hpScale, diffMult)
        }
    }

    private fun spawnEnemy(idx: Int, type: Int, x: Float, z: Float, hpScale: Float, diffMult: Float) {
        if (idx !in 0 until MAX_ENEMIES) return
        eActive[idx] = true
        eType[idx] = type
        eX[idx] = x
        eZ[idx] = z
        resolveCircleObstacles(eX, eZ, idx, 0.72f)
        eVx[idx] = 0f
        eVz[idx] = 0f
        val baseHp = when (type) {
            ENEMY_CHARGER -> 46f
            ENEMY_ORB_IMP -> 34f
            else -> 28f
        }
        val totalHp = (baseHp * hpScale).toInt().coerceAtLeast(18)
        eHp[idx] = totalHp
        eMaxHp[idx] = totalHp
        eRad[idx] = when (type) {
            ENEMY_CHARGER -> 0.82f
            ENEMY_ORB_IMP -> 0.65f
            else -> 0.62f
        }
        eCd[idx] = (0.7f + (idx % 4) * 0.35f) / diffMult.coerceAtLeast(0.7f)
        eTelegraph[idx] = 0f
        eTeleMax[idx] = 0.85f
        eAimX[idx] = px
        eAimZ[idx] = pz
        ePattern[idx] = 0
        eHitFlash[idx] = 0f
        eYaw[idx] = 180f
    }

    private fun resolveCircleObstacles(xs: FloatArray, zs: FloatArray, idx: Int, rad: Float) {
        var cx = xs[idx].coerceIn(-PLAY_HALF_W + rad, PLAY_HALF_W - rad)
        var cz = zs[idx].coerceIn(-PLAY_HALF_D + rad, PLAY_HALF_D - rad)
        for (o in 0 until MAX_OBS) {
            if (!obsActive[o]) continue
            val dx = cx - obsX[o]
            val dz = cz - obsZ[o]
            val minD = rad + obsR[o]
            val d2 = dx * dx + dz * dz
            if (d2 < minD * minD) {
                val d = sqrt(d2).coerceAtLeast(0.001f)
                val push = minD - d
                cx += (dx / d) * push
                cz += (dz / d) * push
            }
        }
        xs[idx] = cx.coerceIn(-PLAY_HALF_W + rad, PLAY_HALF_W - rad)
        zs[idx] = cz.coerceIn(-PLAY_HALF_D + rad, PLAY_HALF_D - rad)
    }

    private fun resolvePlayerObstacles() {
        val rad = 0.56f
        px = px.coerceIn(-PLAY_HALF_W + rad, PLAY_HALF_W - rad)
        pz = pz.coerceIn(-PLAY_HALF_D + rad, PLAY_HALF_D - rad)
        for (o in 0 until MAX_OBS) {
            if (!obsActive[o]) continue
            val dx = px - obsX[o]
            val dz = pz - obsZ[o]
            val minD = rad + obsR[o]
            val d2 = dx * dx + dz * dz
            if (d2 < minD * minD) {
                val d = sqrt(d2).coerceAtLeast(0.001f)
                val push = minD - d
                px += (dx / d) * push
                pz += (dz / d) * push
            }
        }
        px = px.coerceIn(-PLAY_HALF_W + rad, PLAY_HALF_W - rad)
        pz = pz.coerceIn(-PLAY_HALF_D + rad, PLAY_HALF_D - rad)
    }

    private fun spawnWorldPopup(wx: Float, wy: Float, wz: Float, text: String, color: Int, scale: Float = 1f) {
        projIn[0] = wx; projIn[1] = wy; projIn[2] = wz; projIn[3] = 1f
        Matrix.multiplyMV(projOut, 0, mat.vp, 0, projIn, 0)
        val w = projOut[3]
        if (w > 0.05f) {
            val sx = (projOut[0] / w + 1f) * 0.5f * glWidth
            val sy = (1f - projOut[1] / w) * 0.5f * glHeight
            synchronized(floatingText) {
                floatingText.spawn(sx, sy, text, color, scale, 0.85f)
            }
        }
    }

    private fun chooseDraft(idx: Int) {
        if (state != STATE_DRAFT) return
        draftPending = false
        val upg = draftChoices[idx]
        when (upg) {
            DungeonUpgrade.RICOCHET -> upgRicochet = (upgRicochet + 1).coerceAtMost(3)
            DungeonUpgrade.MULTISHOT -> upgMultishot = (upgMultishot + 1).coerceAtMost(4)
            DungeonUpgrade.DIAGONAL -> upgDiagonal = (upgDiagonal + 1).coerceAtMost(3)
            DungeonUpgrade.BOUNCY_WALLS -> upgBouncyWalls = (upgBouncyWalls + 1).coerceAtMost(2)
            DungeonUpgrade.PIERCING -> upgPiercing++
            DungeonUpgrade.ATTACK_SPEED -> upgAtkSpeed++
        }
        refreshShotAnglesCache()
        SoundEngine.perfect(stage)
        SoundEngine.haptic(app, heavy = false)
        synchronized(floatingText) {
            floatingText.spawn(width * 0.5f, height * 0.35f, "${upg.title.uppercase()}!", upg.color, 1.25f, 1.0f)
        }
        // Small heal between rooms on boss clear or every 2 stages
        if (stage % 2 == 0 && hp < maxHp) {
            hp = (hp + 1).coerceAtMost(maxHp)
        }
        setupStage(stage + 1)
        state = STATE_PLAY
        app.postInvalidate()
    }

    private fun openDraftScreen() {
        if (draftPending || state != STATE_PLAY) return
        draftPending = true
        val rolled = rollDungeonDraft(runSeed + stage * 7919L)
        for (i in 0 until 3) {
            draftChoices[i] = rolled[i]
        }
        joyActive = false
        joyPointerId = -1
        isMoving = false
        moveX = 0f
        moveZ = 0f
        cachedDraftTitle = "STAGE $stage CLEARED!"
        SoundEngine.perfect(stage + 2)
        cameraRig.zoomPunch(-3.5f)
        post(0L) {
            if (!destroyed && draftPending) {
                for (i in 0 until 3) {
                    val u = draftChoices[i]
                    draftButtons[i].label = u.title
                    draftButtons[i].sub = u.desc
                    draftButtons[i].color = u.color
                }
                state = STATE_DRAFT
                app.invalidate()
            }
        }
    }

    private fun endGame() {
        if (state != STATE_PLAY || endingRun) return
        endingRun = true
        joyActive = false
        isMoving = false
        val durationSec = if (runStartMs > 0L) ((System.currentTimeMillis() - runStartMs) / 1000L).coerceAtLeast(1L) else 1L
        val wonRun = stage > 5
        GameStats.recordResult(
            gameId = INFO.id,
            score = score,
            won = wonRun,
            durationSec = durationSec,
            difficulty = Progression.difficulty,
            category = INFO.category
        )
        Progression.awardGame(score, bonusCoins = runCoins + stage * 3)
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("archer3d_best", bestScore).apply()
        }
        if (stage > bestStage) {
            bestStage = stage
            prefs.edit().putInt("archer3d_best_stage", bestStage).apply()
        }
        cachedOverScoreHud = "SCORE $score · STAGE $stage"
        cachedOverBestHud = "BEST $bestScore · BEST STAGE $bestStage"
        cachedOverCoinsHud = "+$runCoins 🪙 LOOTED"
        cachedMenuCoinsHud = "🪙 ${Progression.coins}"
        cachedMenuBestHud = "BEST $bestScore · STAGE $bestStage"
        state = STATE_OVER
        SoundEngine.lose()
        SoundEngine.setMood(SoundEngine.Mood.MENU)
        post(0L) {
            if (!destroyed) {
                syncMenuLabels()
                app.invalidate()
            }
        }
    }

    private fun findNearestEnemy(): Int {
        var bestIdx = -1
        var bestDist2 = Float.MAX_VALUE
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            val dx = eX[i] - px
            val dz = eZ[i] - pz
            val d2 = dx * dx + dz * dz
            if (d2 < bestDist2) {
                bestDist2 = d2
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun fireArcherVolley(targetIdx: Int) {
        val dx = eX[targetIdx] - px
        val dz = eZ[targetIdx] - pz
        val baseAngleRad = atan2(dx, -dz) // 0 = -Z, +angle = +X
        playerYaw = baseAngleRad * RAD_TO_DEG

        val bowLv = Progression.getUpgradeLevel(GEAR_BOW)
        val quiverLv = Progression.getUpgradeLevel(GEAR_QUIVER)
        val dmg = ((18f * (1f + bowLv * 0.20f)) * (if (upgMultishot > 0) 0.92f else 1f)).toInt().coerceAtLeast(12)
        val arrowSpeed = 24f + quiverLv * 1.8f

        for (i in 0 until cachedShotCount) {
            val slot = findFreeArrowSlot()
            if (slot < 0) break
            val angRad = baseAngleRad + cachedShotAngles[i] * DEG_TO_RAD
            val vx = sin(angRad) * arrowSpeed
            val vz = -cos(angRad) * arrowSpeed
            aActive[slot] = true
            aX[slot] = px + sin(angRad) * 0.65f
            aZ[slot] = pz - cos(angRad) * 0.65f
            aVx[slot] = vx
            aVz[slot] = vz
            aYaw[slot] = angRad * RAD_TO_DEG
            aDmg[slot] = dmg
            aRicochetLeft[slot] = upgRicochet
            aWallBounceLeft[slot] = upgBouncyWalls
            aPiercing[slot] = upgPiercing > 0
            aLastHit[slot] = -1
            aLife[slot] = 2.2f
        }
        bowRecoil = 1f
        SoundEngine.laser()
    }

    private fun findFreeArrowSlot(): Int {
        for (i in 0 until MAX_ARROWS) if (!aActive[i]) return i
        return -1
    }

    private fun spawnEnemyOrb(kind: Int, x: Float, z: Float, vx: Float, vz: Float, bounces: Int, rad: Float) {
        for (i in 0 until MAX_E_ORBS) {
            if (eoActive[i]) continue
            eoActive[i] = true
            eoKind[i] = kind
            eoX[i] = x
            eoZ[i] = z
            eoVx[i] = vx
            eoVz[i] = vz
            eoBounces[i] = bounces
            eoRad[i] = rad
            eoLife[i] = if (kind == ORB_LASER) 2.5f else 5.0f
            return
        }
    }

    private fun spawnLoot(x: Float, z: Float, kind: Int, value: Int) {
        for (i in 0 until MAX_LOOT) {
            if (lActive[i]) continue
            lActive[i] = true
            lKind[i] = kind
            lX[i] = x
            lZ[i] = z
            lValue[i] = value
            return
        }
    }

    private fun damagePlayer() {
        if (invulnTimer > 0f || state != STATE_PLAY) return
        hp--
        invulnTimer = 1.05f
        shake(0.85f)
        cameraRig.kick((Random.nextFloat() - 0.5f) * 0.45f, 0.35f)
        hitStop.trigger(0.055f)
        SoundEngine.hit()
        SoundEngine.haptic(app, heavy = true)
        particles.burst(px, 1.0f, pz, 0xFFFF3B6B.toInt(), 16, 8f, 0.25f)
        spawnWorldPopup(px, 1.9f, pz, "-1 ❤", 0xFFFF3B6B.toInt(), 1.15f)
        syncHudCache()
        if (hp <= 0) {
            endGame()
        }
    }

    private fun killEnemy(idx: Int) {
        val type = eType[idx]
        val ex = eX[idx]
        val ez = eZ[idx]
        eActive[idx] = false

        val col = when (type) {
            ENEMY_BOSS -> 0xFFFF006E.toInt()
            ENEMY_CHARGER -> 0xFFFF9F1C.toInt()
            ENEMY_ORB_IMP -> 0xFF9B5DE5.toInt()
            else -> 0xFFFF3B6B.toInt()
        }
        val pts = when (type) {
            ENEMY_BOSS -> 250 + stage * 25
            ENEMY_CHARGER -> 45
            ENEMY_ORB_IMP -> 35
            else -> 25
        }
        score += pts
        particles.burst(ex, 1.0f, ez, col, if (type == ENEMY_BOSS) 36 else 14, 9f, 0.28f)
        spawnLoot(ex, ez, 0, if (type == ENEMY_BOSS) 25 else 5)
        if (hp < maxHp && (type == ENEMY_BOSS || (idx + stage) % 4 == 0)) {
            spawnLoot((ex + 0.6f).coerceIn(-6.5f, 6.5f), ez, 1, 1)
        }

        if (type == ENEMY_BOSS) {
            bossActiveIdx = -1
            bossHpNow = 0
            hitStop.trigger(0.095f)
            cameraRig.zoomPunch(-7f)
            shake(1.0f)
            SoundEngine.explode()
            SoundEngine.cheer()
            spawnWorldPopup(ex, 2.5f, ez, "BOSS SLAIN +$pts", 0xFFFFD166.toInt(), 1.3f)
        } else {
            hitStop.trigger(0.032f)
            SoundEngine.explode()
            spawnWorldPopup(ex, 1.6f, ez, "+$pts", 0xFFFFD166.toInt(), 0.95f)
        }

        // Check if room is now cleared
        var anyLeft = false
        for (k in 0 until MAX_ENEMIES) {
            if (eActive[k]) { anyLeft = true; break }
        }
        if (!anyLeft && !roomCleared) {
            roomCleared = true
            for (i in 0 until MAX_E_ORBS) eoActive[i] = false
            SoundEngine.perfect(stage)
            bannerText = "PORTAL OPEN ▲"
            bannerTimer = 2.6f
            spawnWorldPopup(0f, 2.0f, -8.5f, "PORTAL OPEN!", 0xFF00F5D4.toInt(), 1.25f)
        }
        syncHudCache()
    }

    private fun syncHudCache() {
        if (stage != lastSyncedStage) {
            lastSyncedStage = stage
            cachedStageHud = if (stage % 5 == 0) "BOSS · STAGE $stage" else "STAGE $stage"
        }
        if (score != lastSyncedScore) {
            lastSyncedScore = score
            cachedScoreHud = "SCORE $score"
        }
        if (hp != lastSyncedHp || maxHp != lastSyncedMaxHp) {
            lastSyncedHp = hp
            lastSyncedMaxHp = maxHp
            cachedHpHud = "❤ $hp/$maxHp"
        }
        if (runCoins != lastSyncedCoins) {
            lastSyncedCoins = runCoins
            cachedRunCoinsHud = "🪙 $runCoins"
        }
        if (bossActiveIdx >= 0 && (bossHpNow != lastSyncedBossHp || bossName != lastSyncedBossName)) {
            lastSyncedBossHp = bossHpNow
            lastSyncedBossName = bossName
            cachedBossHud = "$bossName  $bossHpNow/$bossHpMax"
        }
    }

    override fun onGlInit() {
        boxMesh = MeshBuilder().box(1f, 1f, 1f).build()
        pillarMesh = MeshBuilder().cylinder(0.68f, 2.5f, 14).build()
        sphereMesh = MeshBuilder().sphere(0.5f, 10, 12).build()
        torusMesh = MeshBuilder().torus(1.0f, 0.14f, 20, 8).build()
        arrowMesh = MeshBuilder()
            .box(0.11f, 0.10f, 0.85f, 0.96f, 0.82f, 0.45f, 0f, 0f, 0.08f)
            .box(0.24f, 0.12f, 0.24f, 0.2f, 0.98f, 0.9f, 0f, 0f, -0.42f)
            .build()
        bowMesh = MeshBuilder()
            .ringWedge(0.45f, 0.56f, 0.14f, -155f, 130f, 10, 1f, 0.72f, 0.2f)
            .build()
    }

    private fun updateCameraForViewport() {
        val portrait = glWidth < glHeight
        val narrowFold = glWidth.toFloat() / max(1, glHeight).toFloat() < 0.75f
        targetFov = when {
            narrowFold -> 68f
            portrait -> 64f
            else -> 56f
        }
        val camY = if (narrowFold) 17.5f else 14.8f
        val camZOffset = if (narrowFold) 15.0f else 13.0f

        if (state == STATE_PLAY || state == STATE_DRAFT) {
            val followX = px * (if (narrowFold) 0.62f else 0.46f)
            val camX = followX + shakeOffsetX()
            val camZ = pz * 0.55f + camZOffset
            val lookX = px * 0.42f
            val lookZ = pz * 0.62f - 1.5f
            mat.setCamera(camX, camY + shakeOffsetY(), camZ, lookX, 0.25f, lookZ)
            shader?.setCameraPos(camX, camY, camZ)
        } else {
            val orb = elapsedTime * 0.35f
            val camX = sin(orb) * 9.5f
            val camZ = cos(orb) * 10.5f + 4.0f
            mat.setCamera(camX, 13.5f, camZ, 0f, 0.6f, -1.5f)
            shader?.setCameraPos(camX, 13.5f, camZ)
        }
        shader?.setLight(-0.35f, 0.92f, 0.45f)
    }

    private fun stepSimulation(dt: Float) {
        if (bannerTimer > 0f) bannerTimer = (bannerTimer - dt).coerceAtLeast(0f)
        if (bowRecoil > 0f) bowRecoil = (bowRecoil - dt * 5.5f).coerceAtLeast(0f)
        if (invulnTimer > 0f) invulnTimer = (invulnTimer - dt).coerceAtLeast(0f)

        synchronized(floatingText) { floatingText.update(dt) }

        if (state != STATE_PLAY || draftPending || endingRun) return

        // 1. Player movement or stop-to-shoot
        val cloakLv = Progression.getUpgradeLevel(GEAR_CLOAK)
        val quiverLv = Progression.getUpgradeLevel(GEAR_QUIVER)
        val moveSpeed = 6.8f * (1f + cloakLv * 0.05f)

        if (isMoving) {
            px += moveX * moveSpeed * dt
            pz += moveZ * moveSpeed * dt
            resolvePlayerObstacles()
            playerYaw = atan2(moveX, -moveZ) * RAD_TO_DEG
        } else {
            fireCd -= dt
            if (fireCd <= 0f) {
                val target = findNearestEnemy()
                if (target >= 0) {
                    fireArcherVolley(target)
                    val speedFactor = (1f + quiverLv * 0.10f) * (1f + upgAtkSpeed * 0.22f)
                    fireCd = (0.44f / speedFactor).coerceAtLeast(0.11f)
                } else {
                    fireCd = 0.08f
                }
            }
        }

        // Check portal entry when room is cleared
        if (roomCleared && abs(px) < 1.85f && pz < -8.0f) {
            openDraftScreen()
            return
        }

        // 2. Update Player Arrows
        for (i in 0 until MAX_ARROWS) {
            if (!aActive[i]) continue
            aLife[i] -= dt
            if (aLife[i] <= 0f) { aActive[i] = false; continue }

            val nx = aX[i] + aVx[i] * dt
            val nz = aZ[i] + aVz[i] * dt
            var bounced = false

            if (nx < -PLAY_HALF_W || nx > PLAY_HALF_W) {
                if (aWallBounceLeft[i] > 0) {
                    aWallBounceLeft[i]--
                    aVx[i] = -aVx[i]
                    aYaw[i] = atan2(aVx[i], -aVz[i]) * RAD_TO_DEG
                    aX[i] = nx.coerceIn(-PLAY_HALF_W, PLAY_HALF_W)
                    bounced = true
                } else {
                    aActive[i] = false
                    particles.burst(nx.coerceIn(-PLAY_HALF_W, PLAY_HALF_W), 0.9f, nz, 0xFF00F5D4.toInt(), 5, 4f, 0.14f)
                    continue
                }
            } else {
                aX[i] = nx
            }
            if (nz < -PLAY_HALF_D || nz > PLAY_HALF_D) {
                if (aWallBounceLeft[i] > 0) {
                    aWallBounceLeft[i]--
                    aVz[i] = -aVz[i]
                    aYaw[i] = atan2(aVx[i], -aVz[i]) * RAD_TO_DEG
                    aZ[i] = nz.coerceIn(-PLAY_HALF_D, PLAY_HALF_D)
                    bounced = true
                } else {
                    aActive[i] = false
                    particles.burst(nx, 0.9f, nz.coerceIn(-PLAY_HALF_D, PLAY_HALF_D), 0xFF00F5D4.toInt(), 5, 4f, 0.14f)
                    continue
                }
            } else {
                aZ[i] = nz
            }
            if (bounced) {
                particles.burst(aX[i], 0.9f, aZ[i], 0xFF4F8CFF.toInt(), 3, 3f, 0.12f)
            }

            // Obstacle collision for arrows
            var hitObs = false
            for (o in 0 until MAX_OBS) {
                if (!obsActive[o]) continue
                val dx = aX[i] - obsX[o]
                val dz = aZ[i] - obsZ[o]
                val r = obsR[o] + 0.18f
                val d2 = dx * dx + dz * dz
                if (d2 < r * r) {
                    if (aWallBounceLeft[i] > 0) {
                        aWallBounceLeft[i]--
                        val d = sqrt(d2).coerceAtLeast(0.001f)
                        val normX = dx / d
                        val normZ = dz / d
                        val dot = aVx[i] * normX + aVz[i] * normZ
                        if (dot < 0f) {
                            aVx[i] -= 2f * dot * normX
                            aVz[i] -= 2f * dot * normZ
                            aYaw[i] = atan2(aVx[i], -aVz[i]) * RAD_TO_DEG
                        }
                        aX[i] = obsX[o] + normX * (r + 0.08f)
                        aZ[i] = obsZ[o] + normZ * (r + 0.08f)
                    } else {
                        hitObs = true
                    }
                    break
                }
            }
            if (hitObs) {
                aActive[i] = false
                particles.burst(aX[i], 0.9f, aZ[i], 0xFFFFD166.toInt(), 4, 3.5f, 0.13f)
                continue
            }

            // Enemy hit check
            for (k in 0 until MAX_ENEMIES) {
                if (!eActive[k] || aLastHit[i] == k) continue
                val dx = aX[i] - eX[k]
                val dz = aZ[i] - eZ[k]
                val hitR = eRad[k] + 0.28f
                if (dx * dx + dz * dz <= hitR * hitR) {
                    aLastHit[i] = k
                    val dmg = aDmg[i]
                    eHp[k] -= dmg
                    eHitFlash[k] = 0.12f
                    if (k == bossActiveIdx) {
                        bossHpNow = eHp[k].coerceAtLeast(0)
                    }
                    particles.burst(aX[i], 1.0f, aZ[i], 0xFF00F5D4.toInt(), 6, 5f, 0.16f)
                    spawnWorldPopup(eX[k], 1.7f, eZ[k], "-$dmg", 0xFFFFFFFF.toInt(), 0.85f)
                    SoundEngine.clink()

                    if (eHp[k] <= 0) {
                        killEnemy(k)
                    }

                    // Ricochet or Piercing
                    if (aRicochetLeft[i] > 0) {
                        val nextTarget = findRicochetTarget(k, aX[i], aZ[i])
                        if (nextTarget >= 0) {
                            aRicochetLeft[i]--
                            val spd = sqrt(aVx[i] * aVx[i] + aVz[i] * aVz[i]).coerceAtLeast(18f)
                            val rdx = eX[nextTarget] - aX[i]
                            val rdz = eZ[nextTarget] - aZ[i]
                            val rd = sqrt(rdx * rdx + rdz * rdz).coerceAtLeast(0.01f)
                            aVx[i] = (rdx / rd) * spd
                            aVz[i] = (rdz / rd) * spd
                            aYaw[i] = atan2(aVx[i], -aVz[i]) * RAD_TO_DEG
                            break
                        }
                    }
                    if (!aPiercing[i]) {
                        aActive[i] = false
                    }
                    break
                }
            }
        }

        // 3. Update Enemies & AI Telegraphs
        val diffSpeed = Progression.speedMult
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            if (eHitFlash[i] > 0f) eHitFlash[i] = (eHitFlash[i] - dt).coerceAtLeast(0f)

            val dx = px - eX[i]
            val dz = pz - eZ[i]
            val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)

            when (eType[i]) {
                ENEMY_SNIPER -> updateSniperEnemy(i, dt, dx, dz, dist, diffSpeed)
                ENEMY_ORB_IMP -> updateOrbImpEnemy(i, dt, dx, dz, dist, diffSpeed)
                ENEMY_CHARGER -> updateChargerEnemy(i, dt, dx, dz, dist, diffSpeed)
                ENEMY_BOSS -> updateBossEnemy(i, dt, dx, dz, dist, diffSpeed)
            }

            // Contact damage check
            val touchR = eRad[i] + 0.50f
            val pdx = px - eX[i]
            val pdz = pz - eZ[i]
            if (pdx * pdx + pdz * pdz < touchR * touchR) {
                damagePlayer()
            }
        }

        // 4. Update Enemy Orbs & Laser Bolts
        for (i in 0 until MAX_E_ORBS) {
            if (!eoActive[i]) continue
            eoLife[i] -= dt
            if (eoLife[i] <= 0f) { eoActive[i] = false; continue }

            val nx = eoX[i] + eoVx[i] * dt
            val nz = eoZ[i] + eoVz[i] * dt

            if (nx < -PLAY_HALF_W || nx > PLAY_HALF_W) {
                if (eoBounces[i] > 0) {
                    eoBounces[i]--
                    eoVx[i] = -eoVx[i]
                    eoX[i] = nx.coerceIn(-PLAY_HALF_W, PLAY_HALF_W)
                } else {
                    eoActive[i] = false; continue
                }
            } else {
                eoX[i] = nx
            }
            if (nz < -PLAY_HALF_D || nz > PLAY_HALF_D) {
                if (eoBounces[i] > 0) {
                    eoBounces[i]--
                    eoVz[i] = -eoVz[i]
                    eoZ[i] = nz.coerceIn(-PLAY_HALF_D, PLAY_HALF_D)
                } else {
                    eoActive[i] = false; continue
                }
            } else {
                eoZ[i] = nz
            }

            // Obstacle bounce/block for enemy projectiles
            var blocked = false
            for (o in 0 until MAX_OBS) {
                if (!obsActive[o]) continue
                val odx = eoX[i] - obsX[o]
                val odz = eoZ[i] - obsZ[o]
                val minD = obsR[o] + eoRad[i]
                val d2 = odx * odx + odz * odz
                if (d2 < minD * minD) {
                    if (eoBounces[i] > 0) {
                        eoBounces[i]--
                        val d = sqrt(d2).coerceAtLeast(0.001f)
                        val normX = odx / d
                        val normZ = odz / d
                        val dot = eoVx[i] * normX + eoVz[i] * normZ
                        if (dot < 0f) {
                            eoVx[i] -= 2f * dot * normX
                            eoVz[i] -= 2f * dot * normZ
                        }
                        eoX[i] = obsX[o] + normX * (minD + 0.06f)
                        eoZ[i] = obsZ[o] + normZ * (minD + 0.06f)
                    } else {
                        blocked = true
                    }
                    break
                }
            }
            if (blocked) {
                eoActive[i] = false
                particles.burst(eoX[i], 0.8f, eoZ[i], 0xFFFF3B6B.toInt(), 4, 3f, 0.14f)
                continue
            }

            // Player hit check
            val pdx = eoX[i] - px
            val pdz = eoZ[i] - pz
            val hitR = eoRad[i] + 0.44f
            if (pdx * pdx + pdz * pdz <= hitR * hitR) {
                eoActive[i] = false
                damagePlayer()
            }
        }

        // 5. Update Loot (coins & hearts magnetize when room cleared or close)
        for (i in 0 until MAX_LOOT) {
            if (!lActive[i]) continue
            val dx = px - lX[i]
            val dz = pz - lZ[i]
            val d2 = dx * dx + dz * dz
            val magnetR = if (roomCleared) 25f else 2.6f
            if (d2 < magnetR * magnetR) {
                val d = sqrt(d2).coerceAtLeast(0.01f)
                val spd = if (roomCleared) 14f else 8.5f
                lX[i] += (dx / d) * spd * dt
                lZ[i] += (dz / d) * spd * dt
            }
            if (d2 < 0.72f * 0.72f) {
                lActive[i] = false
                if (lKind[i] == 0) {
                    runCoins += lValue[i]
                    score += lValue[i] * 2
                    SoundEngine.coin(runCoins / 10)
                    spawnWorldPopup(px, 1.8f, pz, "+${lValue[i]} 🪙", 0xFFFFD166.toInt(), 0.9f)
                } else {
                    if (hp < maxHp) hp++
                    SoundEngine.perfect(2)
                    spawnWorldPopup(px, 1.8f, pz, "+1 ❤", 0xFF2EB872.toInt(), 1.0f)
                }
                syncHudCache()
            }
        }
    }

    private fun findRicochetTarget(excludeIdx: Int, fromX: Float, fromZ: Float): Int {
        var best = -1
        var bestD2 = 9.5f * 9.5f
        for (k in 0 until MAX_ENEMIES) {
            if (!eActive[k] || k == excludeIdx) continue
            val dx = eX[k] - fromX
            val dz = eZ[k] - fromZ
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                best = k
            }
        }
        return best
    }

    private fun updateSniperEnemy(i: Int, dt: Float, dx: Float, dz: Float, dist: Float, diffMult: Float) {
        if (eTelegraph[i] > 0f) {
            eTelegraph[i] -= dt
            eYaw[i] = atan2(eAimX[i] - eX[i], -(eAimZ[i] - eZ[i])) * RAD_TO_DEG
            if (eTelegraph[i] <= 0f) {
                val tx = eAimX[i] - eX[i]
                val tz = eAimZ[i] - eZ[i]
                val td = sqrt(tx * tx + tz * tz).coerceAtLeast(0.01f)
                val spd = 17.5f * diffMult
                spawnEnemyOrb(ORB_LASER, eX[i], eZ[i], (tx / td) * spd, (tz / td) * spd, 0, 0.25f)
                eCd[i] = (2.1f / diffMult).coerceAtLeast(1.1f)
            }
            return
        }
        eYaw[i] = atan2(dx, -dz) * RAD_TO_DEG
        // Keep comfortable sniping range
        if (dist < 4.5f) {
            eX[i] -= (dx / dist) * 2.2f * dt
            eZ[i] -= (dz / dist) * 2.2f * dt
            resolveCircleObstacles(eX, eZ, i, eRad[i])
        }
        eCd[i] -= dt
        if (eCd[i] <= 0f) {
            eAimX[i] = px
            eAimZ[i] = pz
            eTeleMax[i] = (0.90f / diffMult.coerceAtLeast(0.75f)).coerceIn(0.55f, 1.1f)
            eTelegraph[i] = eTeleMax[i]
        }
    }

    private fun updateOrbImpEnemy(i: Int, dt: Float, dx: Float, dz: Float, dist: Float, diffMult: Float) {
        if (eTelegraph[i] > 0f) {
            eTelegraph[i] -= dt
            if (eTelegraph[i] <= 0f) {
                val baseAng = atan2(eAimX[i] - eX[i], -(eAimZ[i] - eZ[i]))
                val spd = 8.4f * diffMult
                val spread = if (stage >= 4) 0.26f else 0f
                spawnEnemyOrb(ORB_BOUNCE, eX[i], eZ[i], sin(baseAng - spread) * spd, -cos(baseAng - spread) * spd, 2, 0.32f)
                if (stage >= 4) {
                    spawnEnemyOrb(ORB_BOUNCE, eX[i], eZ[i], sin(baseAng + spread) * spd, -cos(baseAng + spread) * spd, 2, 0.32f)
                }
                eCd[i] = (2.0f / diffMult).coerceAtLeast(1.1f)
            }
            return
        }
        val strafe = sin(elapsedTime * 2.3f + i * 1.7f)
        val perpX = -dz / dist
        val perpZ = dx / dist
        val moveSpd = 2.6f * diffMult
        eX[i] += (perpX * strafe + (dx / dist) * 0.25f) * moveSpd * dt
        eZ[i] += (perpZ * strafe + (dz / dist) * 0.25f) * moveSpd * dt
        resolveCircleObstacles(eX, eZ, i, eRad[i])
        eYaw[i] = atan2(dx, -dz) * RAD_TO_DEG

        eCd[i] -= dt
        if (eCd[i] <= 0f) {
            eAimX[i] = px
            eAimZ[i] = pz
            eTeleMax[i] = 0.48f
            eTelegraph[i] = eTeleMax[i]
        }
    }

    private fun updateChargerEnemy(i: Int, dt: Float, dx: Float, dz: Float, dist: Float, diffMult: Float) {
        if (ePattern[i] == 1) {
            // Dashing
            eCd[i] -= dt
            eX[i] += eVx[i] * dt
            eZ[i] += eVz[i] * dt
            resolveCircleObstacles(eX, eZ, i, eRad[i])
            if (eCd[i] <= 0f) {
                ePattern[i] = 0
                eVx[i] = 0f; eVz[i] = 0f
                eCd[i] = (1.35f / diffMult).coerceAtLeast(0.75f)
            }
            return
        }
        if (eTelegraph[i] > 0f) {
            eTelegraph[i] -= dt
            if (eTelegraph[i] <= 0f) {
                val tx = eAimX[i] - eX[i]
                val tz = eAimZ[i] - eZ[i]
                val td = sqrt(tx * tx + tz * tz).coerceAtLeast(0.01f)
                val dashSpd = 12.2f * diffMult
                eVx[i] = (tx / td) * dashSpd
                eVz[i] = (tz / td) * dashSpd
                ePattern[i] = 1
                eCd[i] = 0.52f
            }
            return
        }
        // Stalk toward player
        val stalkSpd = 2.4f * diffMult
        eX[i] += (dx / dist) * stalkSpd * dt
        eZ[i] += (dz / dist) * stalkSpd * dt
        resolveCircleObstacles(eX, eZ, i, eRad[i])
        eYaw[i] = atan2(dx, -dz) * RAD_TO_DEG

        eCd[i] -= dt
        if (eCd[i] <= 0f && dist < 8.5f) {
            eAimX[i] = px
            eAimZ[i] = pz
            eTeleMax[i] = 0.65f
            eTelegraph[i] = eTeleMax[i]
        }
    }

    private fun updateBossEnemy(i: Int, dt: Float, dx: Float, dz: Float, dist: Float, diffMult: Float) {
        if (ePattern[i] == 3) {
            // Boss dash phase
            eCd[i] -= dt
            eX[i] += eVx[i] * dt
            eZ[i] += eVz[i] * dt
            resolveCircleObstacles(eX, eZ, i, eRad[i])
            if (eCd[i] <= 0f) {
                ePattern[i] = 0
                eVx[i] = 0f; eVz[i] = 0f
                eCd[i] = (1.35f / diffMult).coerceAtLeast(0.8f)
                shake(0.45f)
                SoundEngine.kickHit()
                // Shockwave ring of 6 orbs
                val spd = 7.6f * diffMult
                for (k in 0 until 6) {
                    val ang = k * (2f * PI.toFloat() / 6f)
                    spawnEnemyOrb(ORB_BOUNCE, eX[i], eZ[i], sin(ang) * spd, -cos(ang) * spd, 1, 0.34f)
                }
            }
            return
        }

        if (eTelegraph[i] > 0f) {
            eTelegraph[i] -= dt
            if (eTelegraph[i] <= 0f) {
                when (ePattern[i]) {
                    0 -> {
                        // Tri-Laser Fan
                        val base = atan2(eAimX[i] - eX[i], -(eAimZ[i] - eZ[i]))
                        val spd = 17.5f * diffMult
                        for (s in -1..1) {
                            val a = base + s * 0.34f
                            spawnEnemyOrb(ORB_LASER, eX[i], eZ[i], sin(a) * spd, -cos(a) * spd, 0, 0.28f)
                        }
                        SoundEngine.laser()
                        ePattern[i] = 1
                        eCd[i] = (1.3f / diffMult).coerceAtLeast(0.75f)
                    }
                    1 -> {
                        // Radial Bouncing Orb Nova
                        val count = (8 + (stage / 5) * 2).coerceAtMost(14)
                        val spd = 8.0f * diffMult
                        for (k in 0 until count) {
                            val a = k * (2f * PI.toFloat() / count) + elapsedTime * 0.5f
                            spawnEnemyOrb(ORB_BOUNCE, eX[i], eZ[i], sin(a) * spd, -cos(a) * spd, 1, 0.34f)
                        }
                        SoundEngine.boost()
                        ePattern[i] = 2
                        eCd[i] = (1.4f / diffMult).coerceAtLeast(0.8f)
                    }
                    else -> {
                        // Initiate Boss Dash
                        val tx = eAimX[i] - eX[i]
                        val tz = eAimZ[i] - eZ[i]
                        val td = sqrt(tx * tx + tz * tz).coerceAtLeast(0.01f)
                        val dashSpd = 12.8f * diffMult
                        eVx[i] = (tx / td) * dashSpd
                        eVz[i] = (tz / td) * dashSpd
                        ePattern[i] = 3
                        eCd[i] = 0.62f
                    }
                }
            }
            return
        }

        // Boss stalks steadily toward center/player
        val moveSpd = 2.0f * diffMult
        eX[i] += (dx / dist) * moveSpd * dt
        eZ[i] += (dz / dist) * moveSpd * dt
        resolveCircleObstacles(eX, eZ, i, eRad[i])
        eYaw[i] = atan2(dx, -dz) * RAD_TO_DEG

        eCd[i] -= dt
        if (eCd[i] <= 0f) {
            eAimX[i] = px
            eAimZ[i] = pz
            eTeleMax[i] = when (ePattern[i]) {
                0 -> 0.92f
                1 -> 0.78f
                else -> 0.72f
            }
            eTelegraph[i] = eTeleMax[i]
        }
    }

    override fun onGlFrame(dt: Float, shader: Shader3D) {
        val box = boxMesh ?: return
        val pil = pillarMesh ?: return
        val sph = sphereMesh ?: return
        val tor = torusMesh ?: return
        val arr = arrowMesh ?: return
        val bow = bowMesh ?: return

        updateCameraForViewport()
        if (dt > 0f) {
            stepSimulation(dt)
        }

        val texMarble = textureId(SurfaceTextures.TEX_MARBLE)
        val texWood = textureId(SurfaceTextures.TEX_WOOD)
        val texMetal = textureId(SurfaceTextures.TEX_METAL)
        val shMesh = shadowMesh

        // 1. Dungeon Floor (TEX_MARBLE) & Outer Walls (TEX_MARBLE / TEX_METAL)
        mat.draw(
            shader, box,
            0f, -0.5f, 0f,
            ROOM_HALF_W * 2f, 1f, ROOM_HALF_D * 2f,
            tintHex = 0xFFD9E2EC.toInt(),
            gridMode = 3f,
            texId = texMarble,
            uvScale = 6f
        )
        // North walls (split left/right of portal gate)
        mat.draw(shader, box, -4.9f, 1.3f, -ROOM_HALF_D, 6.4f, 2.6f, 0.9f, tintHex = 0xFF9AA5B8.toInt(), texId = texMarble, uvScale = 2f)
        mat.draw(shader, box, 4.9f, 1.3f, -ROOM_HALF_D, 6.4f, 2.6f, 0.9f, tintHex = 0xFF9AA5B8.toInt(), texId = texMarble, uvScale = 2f)
        // South, West, East Dungeon Walls
        mat.draw(shader, box, 0f, 1.3f, ROOM_HALF_D, ROOM_HALF_W * 2f + 0.9f, 2.6f, 0.9f, tintHex = 0xFF8C97AB.toInt(), texId = texMarble, uvScale = 4f)
        mat.draw(shader, box, -ROOM_HALF_W, 1.3f, 0f, 0.9f, 2.6f, ROOM_HALF_D * 2f, tintHex = 0xFF8C97AB.toInt(), texId = texMarble, uvScale = 4f)
        mat.draw(shader, box, ROOM_HALF_W, 1.3f, 0f, 0.9f, 2.6f, ROOM_HALF_D * 2f, tintHex = 0xFF8C97AB.toInt(), texId = texMarble, uvScale = 4f)

        // 2. North Portal Gate (sealed red while enemies remain; open glowing cyan/gold when roomCleared)
        mat.draw(shader, pil, -1.65f, 1.25f, -ROOM_HALF_D + 0.25f, 0.65f, 1.15f, 0.65f, tintHex = 0xFFB8C4D8.toInt(), texId = texMetal)
        mat.draw(shader, pil, 1.65f, 1.25f, -ROOM_HALF_D + 0.25f, 0.65f, 1.15f, 0.65f, tintHex = 0xFFB8C4D8.toInt(), texId = texMetal)
        mat.draw(shader, box, 0f, 2.7f, -ROOM_HALF_D + 0.25f, 4.1f, 0.55f, 0.9f, tintHex = 0xFFA2B0C6.toInt(), texId = texMetal)
        if (roomCleared) {
            val pulse = 0.78f + 0.22f * sin(elapsedTime * 5f)
            mat.draw(
                shader, tor,
                0f, 1.35f, -ROOM_HALF_D + 0.3f,
                1.25f, 1.25f, 0.55f,
                rotZ = elapsedTime * 80f,
                tintHex = 0xFF00F5D4.toInt(),
                emissive = 0.95f * pulse
            )
            mat.draw(
                shader, sph,
                0f, 1.35f, -ROOM_HALF_D + 0.3f,
                1.8f * pulse, 1.8f * pulse, 0.25f,
                tintHex = 0xFFFFD166.toInt(),
                emissive = 0.85f
            )
            if (shMesh != null) {
                mat.drawContactShadow(shader, shMesh, 0f, 0f, -8.8f, 1.65f, 0.35f)
            }
        } else {
            mat.draw(shader, box, 0f, 1.3f, -ROOM_HALF_D + 0.25f, 2.4f, 2.2f, 0.18f, tintHex = 0xFFFF3B6B.toInt(), emissive = 0.65f)
        }

        // 3. Textured Dungeon Pillars & Crates + Contact Shadows
        for (o in 0 until MAX_OBS) {
            if (!obsActive[o]) continue
            val x = obsX[o]
            val z = obsZ[o]
            val r = obsR[o]
            if (shMesh != null) {
                mat.drawContactShadow(shader, shMesh, x, 0f, z, r * 1.45f, 0.48f)
            }
            when (obsKind[o]) {
                0 -> {
                    // Marble Column
                    mat.draw(shader, pil, x, 1.25f, z, r * 1.25f, 1f, r * 1.25f, tintHex = 0xFFE8EEF5.toInt(), texId = texMarble)
                    mat.draw(shader, box, x, 2.45f, z, r * 2.0f, 0.28f, r * 2.0f, tintHex = 0xFFCED8E8.toInt(), texId = texMarble)
                }
                1 -> {
                    // Wood Crate Stack
                    mat.draw(shader, box, x, 0.65f, z, r * 1.9f, 1.3f, r * 1.9f, tintHex = 0xFFE4B484.toInt(), texId = texWood)
                    mat.draw(shader, box, x, 1.55f, z, r * 1.2f, 0.65f, r * 1.2f, rotY = 22f, tintHex = 0xFFD9A066.toInt(), texId = texWood)
                }
                else -> {
                    // Metal Pillar
                    mat.draw(shader, pil, x, 1.25f, z, r * 1.2f, 1f, r * 1.2f, tintHex = 0xFFAEC2DC.toInt(), texId = texMetal)
                    mat.draw(shader, box, x, 0.22f, z, r * 2.0f, 0.44f, r * 2.0f, tintHex = 0xFF8AA0BC.toInt(), texId = texMetal)
                }
            }
        }

        // 4. Loot Coins & Hearts + Contact Shadows
        for (i in 0 until MAX_LOOT) {
            if (!lActive[i]) continue
            val lx = lX[i]
            val lz = lZ[i]
            val bob = 0.45f + 0.14f * sin(elapsedTime * 5f + i)
            if (shMesh != null) mat.drawContactShadow(shader, shMesh, lx, 0f, lz, 0.42f, 0.35f)
            if (lKind[i] == 0) {
                mat.draw(shader, sph, lx, bob, lz, 0.42f, 0.42f, 0.14f, rotY = elapsedTime * 210f + i * 30f, tintHex = 0xFFFFD166.toInt(), emissive = 0.8f)
            } else {
                mat.draw(shader, sph, lx, bob, lz, 0.48f, 0.48f, 0.48f, rotY = elapsedTime * 120f, tintHex = 0xFF2EB872.toInt(), emissive = 0.85f)
            }
        }

        // 5. Enemies, Telegraphed Laser Lines & Contact Shadows
        for (i in 0 until MAX_ENEMIES) {
            if (!eActive[i]) continue
            val ex = eX[i]
            val ez = eZ[i]
            val er = eRad[i]
            val flash = eHitFlash[i] > 0f

            if (shMesh != null) {
                mat.drawContactShadow(shader, shMesh, ex, 0f, ez, er * 1.45f, 0.50f)
            }

            // Draw Telegraphed Laser Lines / Charge Paths
            if (eTelegraph[i] > 0f) {
                val frac = 1f - (eTelegraph[i] / eTeleMax[i].coerceAtLeast(0.1f)).coerceIn(0f, 1f)
                val blink = if (frac > 0.68f && ((elapsedTime * 28f).toInt() % 2 == 0)) 0xFFFFFFFF.toInt() else 0xFFFF2A5F.toInt()
                if (eType[i] == ENEMY_SNIPER || (eType[i] == ENEMY_BOSS && ePattern[i] == 0)) {
                    val base = atan2(eAimX[i] - ex, -(eAimZ[i] - ez))
                    val rays = if (eType[i] == ENEMY_BOSS) 3 else 1
                    for (r in 0 until rays) {
                        val ang = if (rays == 1) base else base + (r - 1) * 0.34f
                        val len = 16f
                        val mx = ex + sin(ang) * (len * 0.5f)
                        val mz = ez - cos(ang) * (len * 0.5f)
                        val thick = 0.08f + frac * 0.10f
                        mat.draw(
                            shader, box,
                            mx, 0.62f, mz,
                            thick, 0.05f, len,
                            rotY = -ang * RAD_TO_DEG,
                            tintHex = blink,
                            emissive = 1.0f
                        )
                    }
                } else if (eType[i] == ENEMY_CHARGER || (eType[i] == ENEMY_BOSS && ePattern[i] == 2)) {
                    val ang = atan2(eAimX[i] - ex, -(eAimZ[i] - ez))
                    val len = 8.5f
                    val mx = ex + sin(ang) * (len * 0.5f)
                    val mz = ez - cos(ang) * (len * 0.5f)
                    mat.draw(
                        shader, box,
                        mx, 0.06f, mz,
                        er * 1.6f, 0.04f, len,
                        rotY = -ang * RAD_TO_DEG,
                        tintHex = blink,
                        emissive = 0.85f
                    )
                } else {
                    // Orb nova telegraph ring
                    val ringScale = (0.8f + frac * 0.8f) * er
                    mat.draw(shader, tor, ex, 0.15f, ez, ringScale, ringScale, 0.3f, rotX = 90f, tintHex = 0xFF9B5DE5.toInt(), emissive = 0.95f)
                }
            }

            // Enemy body rendering
            val yaw = -eYaw[i]
            when (eType[i]) {
                ENEMY_SNIPER -> {
                    val col = if (flash) 0xFFFFFFFF.toInt() else 0xFFFF3B6B.toInt()
                    mat.draw(shader, pil, ex, 0.72f, ez, 0.72f, 0.58f, 0.72f, rotY = yaw, tintHex = col, texId = texMetal)
                    mat.draw(shader, sph, ex, 1.55f, ez, 0.52f, 0.52f, 0.52f, tintHex = 0xFFFFD166.toInt(), emissive = 0.85f)
                }
                ENEMY_ORB_IMP -> {
                    val bob = 0.75f + 0.18f * abs(sin(elapsedTime * 5f + i))
                    val col = if (flash) 0xFFFFFFFF.toInt() else 0xFF9B5DE5.toInt()
                    mat.draw(shader, sph, ex, bob, ez, 1.05f, 1.05f, 1.05f, rotY = yaw, tintHex = col, emissive = 0.35f)
                    mat.draw(shader, tor, ex, bob, ez, 0.72f, 0.72f, 0.4f, rotX = 75f, rotY = elapsedTime * 150f, tintHex = 0xFF00F5D4.toInt(), emissive = 0.8f)
                }
                ENEMY_CHARGER -> {
                    val col = if (flash) 0xFFFFFFFF.toInt() else 0xFFFF7B00.toInt()
                    mat.draw(shader, box, ex, 0.75f, ez, 1.35f, 1.35f, 1.35f, rotY = yaw, tintHex = col, gridMode = 2f, texId = texMetal)
                    mat.draw(shader, box, ex, 1.55f, ez, 0.75f, 0.45f, 0.75f, rotY = yaw, tintHex = 0xFFFFD166.toInt(), emissive = 0.4f)
                }
                else -> {
                    // BOSS
                    val bob = 0.14f * abs(sin(elapsedTime * 3.5f))
                    val col = if (flash) 0xFFFFFFFF.toInt() else 0xFFD90429.toInt()
                    mat.draw(shader, box, ex, 1.35f + bob, ez, 2.15f, 2.3f, 2.15f, rotY = yaw, tintHex = col, gridMode = 2f, texId = texMetal)
                    mat.draw(shader, sph, ex, 2.78f + bob, ez, 1.25f, 1.15f, 1.25f, tintHex = 0xFFFFBE0B.toInt(), emissive = 0.55f)
                    mat.draw(shader, tor, ex, 1.4f + bob, ez, 1.65f, 1.65f, 0.45f, rotX = 90f, rotZ = elapsedTime * 90f, tintHex = 0xFFFF006E.toInt(), emissive = 0.9f)
                }
            }
        }

        // 6. Player Arrows
        for (i in 0 until MAX_ARROWS) {
            if (!aActive[i]) continue
            mat.draw(shader, arr, aX[i], 0.85f, aZ[i], 1.1f, 1.1f, 1.1f, rotY = -aYaw[i], tintHex = 0xFFFFFFFF.toInt(), emissive = 0.85f)
        }

        // 7. Enemy Projectiles / Bouncing Orbs + Shadows
        for (i in 0 until MAX_E_ORBS) {
            if (!eoActive[i]) continue
            val ox = eoX[i]
            val oz = eoZ[i]
            if (shMesh != null) mat.drawContactShadow(shader, shMesh, ox, 0f, oz, eoRad[i] * 1.3f, 0.32f)
            if (eoKind[i] == ORB_LASER) {
                val ang = atan2(eoVx[i], -eoVz[i]) * RAD_TO_DEG
                mat.draw(shader, box, ox, 0.72f, oz, 0.24f, 0.24f, 1.35f, rotY = -ang, tintHex = 0xFFFF2A5F.toInt(), emissive = 1.0f)
            } else {
                mat.draw(shader, sph, ox, 0.72f, oz, eoRad[i] * 2.1f, eoRad[i] * 2.1f, eoRad[i] * 2.1f, tintHex = 0xFFB5179E.toInt(), emissive = 0.92f)
            }
        }

        // 8. Player Archer + Contact Shadow + Bow
        if (shMesh != null) {
            mat.drawContactShadow(shader, shMesh, px, 0f, pz, 0.88f, 0.52f)
        }
        val blinkHide = invulnTimer > 0f && ((invulnTimer * 18f).toInt() % 2 == 0)
        if (!blinkHide) {
            val cloakLv = Progression.getUpgradeLevel(GEAR_CLOAK)
            val cloakTint = when {
                cloakLv >= 4 -> 0xFF00F5D4.toInt()
                cloakLv >= 2 -> 0xFF4F8CFF.toInt()
                else -> 0xFF2EB872.toInt()
            }
            val walkBob = if (isMoving) abs(sin(elapsedTime * 14f)) * 0.16f else sin(elapsedTime * 3f) * 0.04f
            val pYaw = -playerYaw
            // Body cloak
            mat.draw(shader, pil, px, 0.65f + walkBob, pz, 0.68f, 0.52f, 0.68f, rotY = pYaw, tintHex = cloakTint)
            // Hood / head
            mat.draw(shader, sph, px, 1.48f + walkBob, pz, 0.66f, 0.66f, 0.66f, rotY = pYaw, tintHex = 0xFFFFD166.toInt())
            // Bow arc held forward (-Z in local space)
            val bowPush = 0.58f - bowRecoil * 0.16f
            val radYaw = playerYaw * DEG_TO_RAD
            val bx = px + sin(radYaw) * bowPush
            val bz = pz - cos(radYaw) * bowPush
            mat.draw(shader, bow, bx, 0.92f + walkBob, bz, 1.0f, 1.0f, 1.0f, rotY = pYaw, tintHex = 0xFFFF9F1C.toInt(), emissive = 0.45f)
        }

        val now = System.currentTimeMillis()
        if (now - lastHudTick > 50) {
            lastHudTick = now
            app.postInvalidate()
        }
    }

    override fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        joyDeadzonePx = Ui.dp(10f)
        joyMaxRadPx = Ui.dp(56f)

        backBtn.rect.set(Ui.dp(14f), Ui.dp(14f), Ui.dp(56f), Ui.dp(56f))
        backBtn.textSize = Ui.dp(26f)

        val wide = w > h * 1.1f
        val compactH = h < Ui.dp(520f)
        val gap = Ui.dp(8f)

        // Menu layout: Header + Coin Garage + Difficulty + Play (non-overlapping across all Fold heights)
        if (compactH) {
            menuTitleSize = Ui.dp(22f)
            menuTitleY = Ui.dp(30f)
            menuBestY = Ui.dp(54f)
            menuCoinsY = Ui.dp(74f)
        } else {
            menuTitleSize = Ui.dp(28f)
            menuTitleY = h * 0.16f
            menuBestY = menuTitleY + Ui.dp(32f)
            menuCoinsY = menuTitleY + Ui.dp(56f)
        }

        val panelW = minOf(w * 0.92f, Ui.dp(500f))
        val panelLeft = (w - panelW) * 0.5f
        val playW = minOf(w * 0.68f, Ui.dp(300f))
        val playH = if (compactH) minOf(Ui.dp(52f), h * 0.16f) else Ui.dp(62f)
        val panelHeaderH = if (compactH) Ui.dp(24f) else Ui.dp(30f)
        val panelPadB = if (compactH) Ui.dp(10f) else Ui.dp(12f)
        val minPanelTop = menuCoinsY + (if (compactH) Ui.dp(14f) else Ui.dp(24f))
        val maxPlayY = h - playH - Ui.dp(14f)
        val gTop = if (compactH) {
            minPanelTop + panelHeaderH
        } else {
            maxOf(minPanelTop + panelHeaderH, h * 0.40f)
        }
        val availGarageH = (maxPlayY - Ui.dp(14f) - gTop - panelPadB).coerceAtLeast(Ui.dp(48f))
        val gH = minOf(if (compactH) Ui.dp(70f) else Ui.dp(82f), availGarageH)
        garagePanelRect.set(panelLeft - Ui.dp(8f), gTop - panelHeaderH, panelLeft + panelW + Ui.dp(8f), gTop + gH + panelPadB)

        val gBtnW = (panelW - gap * 2f) / 3f
        for (i in 0 until 3) {
            val l = panelLeft + i * (gBtnW + gap)
            garageButtons[i].rect.set(l, gTop, l + gBtnW, gTop + gH)
            garageButtons[i].textSize = if (compactH) Ui.dp(13f) else Ui.dp(15f)
        }

        val playY = minOf(if (compactH) h * 0.74f else h * 0.74f, maxPlayY).coerceAtLeast(garagePanelRect.bottom + Ui.dp(12f))
        playBtn.rect.set((w - playW) * 0.5f, playY, (w + playW) * 0.5f, playY + playH)
        diffBtn.rect.set(w - Ui.dp(122f), Ui.dp(14f), w - Ui.dp(14f), Ui.dp(52f))
        diffBtn.textSize = Ui.dp(13f)

        // HUD Boss bar & HP pill
        val bossW = minOf(w * 0.58f, Ui.dp(320f))
        bossBarBg.set((w - bossW) * 0.5f, Ui.dp(68f), (w + bossW) * 0.5f, Ui.dp(82f))
        hpPillRect.set(Ui.dp(66f), Ui.dp(14f), Ui.dp(170f), Ui.dp(46f))

        // Mid-run 3-card Draft layout (reserve header space cleanly above draftButtons)
        val dPad = Ui.dp(14f)
        val dTop = if (compactH) Ui.dp(62f) else h * 0.14f
        val dBot = if (compactH) h - Ui.dp(14f) else h * 0.88f
        draftBackdrop.set(dPad, dTop, w - dPad, dBot)
        draftTitleY = draftBackdrop.top + (if (compactH) Ui.dp(24f) else Ui.dp(34f))
        draftSubY = draftTitleY + (if (compactH) Ui.dp(22f) else Ui.dp(28f))
        val draftHeaderBottom = draftSubY + (if (compactH) Ui.dp(14f) else Ui.dp(20f))
        val draftAvailH = (draftBackdrop.bottom - Ui.dp(14f) - draftHeaderBottom).coerceAtLeast(Ui.dp(64f))

        if (w >= Ui.dp(480f) || wide) {
            val cw = minOf((w - Ui.dp(64f)) / 3f, Ui.dp(175f))
            val ch = minOf(draftAvailH * (if (compactH) 0.92f else 0.82f), Ui.dp(230f)).coerceAtLeast(Ui.dp(60f))
            val totalW = cw * 3f + gap * 2f
            val startX = (w - totalW) * 0.5f
            val cy = draftHeaderBottom + (draftAvailH - ch) * 0.45f
            for (i in 0 until 3) {
                val l = startX + i * (cw + gap)
                draftButtons[i].rect.set(l, cy, l + cw, cy + ch)
                draftButtons[i].textSize = if (compactH) Ui.dp(14f) else Ui.dp(16f)
            }
        } else {
            val cw = minOf(w * 0.86f, Ui.dp(340f))
            val rowGap = Ui.dp(10f)
            val ch = minOf((draftAvailH - rowGap * 2f) / 3f, Ui.dp(88f)).coerceAtLeast(Ui.dp(48f))
            val totalH = ch * 3f + rowGap * 2f
            val startY = draftHeaderBottom + (draftAvailH - totalH) * 0.4f
            for (i in 0 until 3) {
                val t = startY + i * (ch + rowGap)
                draftButtons[i].rect.set((w - cw) * 0.5f, t, (w + cw) * 0.5f, t + ch)
                draftButtons[i].textSize = Ui.dp(16f)
            }
        }

        // Game Over Card (side-by-side buttons on short landscape; vertical stack otherwise)
        val cardW = minOf(w * 0.86f, if (compactH) Ui.dp(420f) else Ui.dp(360f))
        val cardH = if (compactH) {
            minOf(h - Ui.dp(28f), Ui.dp(260f)).coerceAtLeast(Ui.dp(210f))
        } else {
            maxOf(h * 0.52f, Ui.dp(295f)).coerceAtMost(h - Ui.dp(40f))
        }
        val cTop = (h - cardH) * 0.5f
        cardRect.set((w - cardW) * 0.5f, cTop, (w + cardW) * 0.5f, cTop + cardH)

        if (compactH) {
            overTitleY = cardRect.top + Ui.dp(28f)
            overScoreY = cardRect.top + Ui.dp(62f)
            overBestY = cardRect.top + Ui.dp(88f)
            overCoinsY = cardRect.top + Ui.dp(114f)
            val btnRowW = (cardW - Ui.dp(48f)) * 0.5f
            val btnBot = cardRect.bottom - Ui.dp(14f)
            val btnTop = (btnBot - Ui.dp(48f)).coerceAtLeast(overCoinsY + Ui.dp(16f))
            retryBtn.rect.set(cardRect.left + Ui.dp(18f), btnTop, cardRect.left + Ui.dp(18f) + btnRowW, btnBot)
            menuBtn.rect.set(cardRect.right - Ui.dp(18f) - btnRowW, btnTop, cardRect.right - Ui.dp(18f), btnBot)
            menuBtn.textSize = Ui.dp(14f)
        } else {
            overTitleY = cardRect.top + Ui.dp(40f)
            overScoreY = cardRect.top + Ui.dp(82f)
            overBestY = cardRect.top + Ui.dp(110f)
            overCoinsY = cardRect.top + Ui.dp(138f)
            val btnW = cardW - Ui.dp(40f)
            retryBtn.rect.set((w - btnW) * 0.5f, cardRect.bottom - Ui.dp(126f), (w + btnW) * 0.5f, cardRect.bottom - Ui.dp(74f))
            menuBtn.rect.set((w - btnW) * 0.5f, cardRect.bottom - Ui.dp(62f), (w + btnW) * 0.5f, cardRect.bottom - Ui.dp(16f))
            menuBtn.textSize = Ui.dp(15f)
        }
    }

    override fun draw(c: Canvas) {
        backBtn.draw(c)

        when (state) {
            STATE_MENU -> {
                diffBtn.draw(c)
                Ui.textCenter(c, "VAULT ARCHER 3D", width * 0.5f, menuTitleY, menuTitleSize, 0xFFFFFFFF.toInt())
                Ui.textCenter(c, cachedMenuBestHud, width * 0.5f, menuBestY, Ui.dp(14f), 0xFFFFD166.toInt())
                Ui.textCenter(c, cachedMenuCoinsHud, width * 0.5f, menuCoinsY, Ui.dp(15f), 0xFF00F5D4.toInt())

                Ui.roundRect(c, garagePanelRect, Ui.dp(16f), 0xCC10142C.toInt())
                Ui.textCenter(c, "COIN GARAGE · GEAR UPGRADES", width * 0.5f, garagePanelRect.top + Ui.dp(13f), Ui.dp(11f), 0xFF9AA3C7.toInt())
                for (i in 0 until 3) garageButtons[i].draw(c)
                playBtn.draw(c)
            }

            STATE_PLAY -> {
                Ui.textCenter(c, cachedStageHud, width * 0.5f, Ui.dp(28f), Ui.dp(18f), 0xFFFFFFFF.toInt())
                Ui.textCenter(c, cachedScoreHud, width * 0.5f, Ui.dp(50f), Ui.dp(14f), 0xFFFFD166.toInt())

                Ui.roundRect(c, hpPillRect, Ui.dp(12f), 0xAA10142C.toInt())
                Ui.textCenter(c, cachedHpHud, hpPillRect.centerX(), hpPillRect.centerY(), Ui.dp(14f), 0xFFFF5C8A.toInt())
                Ui.textCenter(c, cachedRunCoinsHud, width - Ui.dp(46f), Ui.dp(32f), Ui.dp(15f), 0xFFFFD166.toInt())

                if (bossActiveIdx >= 0 && bossHpNow > 0) {
                    val ratio = (bossHpNow.toFloat() / bossHpMax.coerceAtLeast(1)).coerceIn(0f, 1f)
                    Ui.roundRect(c, bossBarBg, Ui.dp(7f), 0xCC140C1C.toInt())
                    bossBarFill.set(
                        bossBarBg.left + Ui.dp(2f),
                        bossBarBg.top + Ui.dp(2f),
                        bossBarBg.left + Ui.dp(2f) + (bossBarBg.width() - Ui.dp(4f)) * ratio,
                        bossBarBg.bottom - Ui.dp(2f)
                    )
                    barPaint.color = 0xFFFF006E.toInt()
                    c.drawRoundRect(bossBarFill, Ui.dp(5f), Ui.dp(5f), barPaint)
                    barStroke.color = 0x88FFFFFF.toInt()
                    barStroke.strokeWidth = Ui.dp(1.5f)
                    c.drawRoundRect(bossBarBg, Ui.dp(7f), Ui.dp(7f), barStroke)
                    Ui.textCenter(c, cachedBossHud, width * 0.5f, bossBarBg.bottom + Ui.dp(14f), Ui.dp(12f), 0xFFFF5C8A.toInt())
                }

                if (bannerTimer > 0f) {
                    val col = if (roomCleared) 0xFF00F5D4.toInt() else 0xFFFFD166.toInt()
                    Ui.textCenter(c, bannerText, width * 0.5f, height * 0.22f, Ui.dp(24f), col)
                }

                if (joyActive) {
                    joyPaintOuter.strokeWidth = Ui.dp(2.5f)
                    c.drawCircle(joyBaseX, joyBaseY, joyMaxRadPx, joyPaintOuter)
                    val dx = joyCurX - joyBaseX
                    val dy = joyCurY - joyBaseY
                    val d = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
                    val cl = min(d, joyMaxRadPx)
                    c.drawCircle(joyBaseX + (dx / d) * cl, joyBaseY + (dy / d) * cl, Ui.dp(20f), joyPaintInner)
                }
            }

            STATE_DRAFT -> {
                Ui.roundRect(c, draftBackdrop, Ui.dp(20f), 0xDD0B0E20.toInt())
                Ui.textCenter(c, cachedDraftTitle, width * 0.5f, draftTitleY, Ui.dp(20f), 0xFF00F5D4.toInt())
                Ui.textCenter(c, "CHOOSE 1 ARCHER UPGRADE", width * 0.5f, draftSubY, Ui.dp(13f), 0xFFFFD166.toInt())
                for (i in 0 until 3) draftButtons[i].draw(c)
            }

            STATE_OVER -> {
                Ui.roundRect(c, cardRect, Ui.dp(18f), 0xEE10142C.toInt())
                Ui.textCenter(c, "FALLEN IN THE VAULT", width * 0.5f, overTitleY, Ui.dp(21f), 0xFFFF3B6B.toInt())
                Ui.textCenter(c, cachedOverScoreHud, width * 0.5f, overScoreY, Ui.dp(16f), 0xFFFFFFFF.toInt())
                Ui.textCenter(c, cachedOverBestHud, width * 0.5f, overBestY, Ui.dp(14f), 0xFFFFD166.toInt())
                Ui.textCenter(c, cachedOverCoinsHud, width * 0.5f, overCoinsY, Ui.dp(15f), 0xFF00F5D4.toInt())
                retryBtn.draw(c)
                menuBtn.draw(c)
            }
        }

        synchronized(floatingText) {
            floatingText.draw(c, Ui.dp(18f))
        }
    }

    override fun onTouch(e: MotionEvent): Boolean {
        touchSet.clear()
        touchSet.add(backBtn)
        when (state) {
            STATE_MENU -> {
                touchSet.add(diffBtn)
                touchSet.add(playBtn)
                for (i in 0 until 3) touchSet.add(garageButtons[i])
            }
            STATE_DRAFT -> {
                for (i in 0 until 3) touchSet.add(draftButtons[i])
            }
            STATE_OVER -> {
                touchSet.add(retryBtn)
                touchSet.add(menuBtn)
            }
        }
        if (touchSet.onTouch(e, app)) return true

        if (state == STATE_PLAY) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    joyActive = true
                    joyPointerId = e.getPointerId(0)
                    joyBaseX = e.x
                    joyBaseY = e.y
                    joyCurX = e.x
                    joyCurY = e.y
                    isMoving = false
                    moveX = 0f
                    moveZ = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    if (joyActive) {
                        val pIdx = e.findPointerIndex(joyPointerId)
                        if (pIdx >= 0) {
                            joyCurX = e.getX(pIdx)
                            joyCurY = e.getY(pIdx)
                            val dx = joyCurX - joyBaseX
                            val dy = joyCurY - joyBaseY
                            val dist = sqrt(dx * dx + dy * dy)
                            if (dist > joyDeadzonePx) {
                                isMoving = true
                                moveX = dx / dist
                                moveZ = dy / dist
                            } else {
                                isMoving = false
                                moveX = 0f
                                moveZ = 0f
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    joyActive = false
                    joyPointerId = -1
                    isMoving = false
                    moveX = 0f
                    moveZ = 0f
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val idx = e.actionIndex
                    if (e.getPointerId(idx) == joyPointerId) {
                        joyActive = false
                        joyPointerId = -1
                        isMoving = false
                        moveX = 0f
                        moveZ = 0f
                    }
                }
            }
        }
        return true
    }
}
