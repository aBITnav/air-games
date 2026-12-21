// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.playtest

import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import com.airgames.MainActivity
import com.airgames.core.AppView
import com.airgames.core.AutoGesture
import com.airgames.core.AutoPlayController
import com.airgames.core.ButtonSet
import com.airgames.core.GameStats
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.games.Game
import com.airgames.games.GameInfo
import com.airgames.games.GameRegistry
import com.airgames.games.partyweb.PartyWebGame
import com.airgames.net.OfflineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.Field

/**
 * Full-catalog automated JVM self-playtest across all 89 flagship games in [GameRegistry.games],
 * driving Fold cover/unfolded/landscape layouts, real [MotionEvent] gesture sequences planned by
 * [AutoPlayController], 180+ simulation frames + OpenGL ES 2.0 frame passes, and Canvas NaN checks.
 */
class FullCatalogPlaytestTest {

    private data class Viewport(val label: String, val w: Int, val h: Int)

    private val foldViewports = listOf(
        Viewport("FoldCover", 904, 2316),
        Viewport("FoldUnfolded", 1812, 2176),
        Viewport("FoldLandscape", 2176, 1812)
    )

    private data class GamePlaytestRecord(
        val index: Int,
        val id: String,
        val name: String,
        val category: String,
        val kind: String,
        val framesRun: Int,
        val gesturesSent: Int,
        val canvasDraws: Int,
        val glDraws: Int,
        val nanCount: Int,
        val error: String?
    )

    @Before
    fun setUp() {
        Ui.density = 2.6f
        Progression.resetForTest(initialCoins = 1000, initialXp = 0, initialDifficulty = 0, powerSaver = false)
        GameStats.resetForTest()
    }

    @Test
    fun autoPlayControllerPlansSafeFiniteGesturesAcrossCategoriesAndFoldViewports() {
        val sampleGames = listOf(
            "racer3d" to "3D",
            "horde3d" to "3D",
            "fruitninja" to "Viral",
            "g2048" to "Puzzle",
            "chess8" to "Board",
            "pong" to "Action"
        )
        for ((id, cat) in sampleGames) {
            for (vp in foldViewports) {
                for (step in 0..40) {
                    val g1 = AutoPlayController.planGesture(id, cat, vp.w, vp.h, step)
                    val g2 = AutoPlayController.planGesture(id, cat, vp.w, vp.h, step)
                    assertEquals("Gesture must be deterministic for $id step=$step", g1, g2)
                    assertTrue(g1.x1.isFinite() && g1.y1.isFinite() && g1.x2.isFinite() && g1.y2.isFinite())
                    assertTrue(g1.x1 in 0f..vp.w.toFloat() && g1.y1 in 0f..vp.h.toFloat())
                    assertTrue(g1.x2 in 0f..vp.w.toFloat() && g1.y2 in 0f..vp.h.toFloat())
                    assertTrue(g1.holdMs in 40L..600L)
                    // Top-left back button safe zone check
                    assertFalseSafeZoneViolation(id, vp, g1.x1, g1.y1)
                    assertFalseSafeZoneViolation(id, vp, g1.x2, g1.y2)
                }
            }
        }
    }

    @Test
    fun selfPlayAll89FlagshipGamesAcrossFoldViewportsAndDifficulties() {
        val games = GameRegistry.games
        assertEquals(89, games.size)

        val activity = MainActivity()
        val appView = AppView(activity)
        val canvas = Canvas()
        val records = ArrayList<GamePlaytestRecord>(games.size)
        val failures = ArrayList<String>()

        games.forEachIndexed { idx, info ->
            val rec = playtestSingleGame(idx + 1, info, activity, appView, canvas)
            records.add(rec)
            if (rec.error != null) {
                failures.add("${rec.id} (${rec.name}): ${rec.error}")
            }
        }

        writeSummaryMarkdown(records, failures)
        assertTrue(
            "Playtest failures (${failures.size}/89):\n${failures.joinToString("\n")}",
            failures.isEmpty()
        )
    }

    private fun playtestSingleGame(
        index: Int,
        info: GameInfo,
        activity: MainActivity,
        appView: AppView,
        canvas: Canvas
    ): GamePlaytestRecord {
        var totalFrames = 0
        var totalGestures = 0
        var totalCanvasDraws = 0
        var totalGlDraws = 0
        var totalNans = 0
        var kind = "2D"
        var errorMsg: String? = null

        val difficulties = intArrayOf(0, 3) // EASY & INSANE
        for ((dIdx, diff) in difficulties.withIndex()) {
            Progression.resetForTest(initialCoins = 1000, initialXp = 0, initialDifficulty = diff, powerSaver = false)
            GameStats.resetForTest()
            resetCanvasTelemetry(canvas)
            resetGlTelemetry()

            var game: Game? = null
            try {
                GameStats.recordPlayStart(info.id, info.category)
                game = info.create(appView, OfflineSession("Playtester"))
                kind = when (game) {
                    is Game3D -> "3D"
                    is PartyWebGame -> "PartyWeb"
                    else -> "2D"
                }

                if (game is Game3D) {
                    game.onSurfaceCreated(null, null)
                }

                // Check all 3 Galaxy Fold viewports
                val viewportsToCheck = if (dIdx == 0) foldViewports else listOf(foldViewports[1])
                for (vp in viewportsToCheck) {
                    setViewBounds(appView, vp.w, vp.h)
                    setCanvasSize(canvas, vp.w, vp.h)
                    game.doLayout(vp.w, vp.h)
                    assertEquals("Width mismatch for ${info.id}", vp.w, game.width)
                    assertEquals("Height mismatch for ${info.id}", vp.h, game.height)
                    if (game is Game3D) {
                        game.onSurfaceChanged(null, vp.w, vp.h)
                        game.onDrawFrame(null)
                    }
                    game.draw(canvas)
                }

                // Leave game in FoldUnfolded (1812x2176) for self-play simulation
                val activeVp = foldViewports[1]
                setViewBounds(appView, activeVp.w, activeVp.h)
                setCanvasSize(canvas, activeVp.w, activeVp.h)
                game.doLayout(activeVp.w, activeVp.h)
                if (game is Game3D) {
                    game.onSurfaceChanged(null, activeVp.w, activeVp.h)
                }

                // Tap visible launch CTA button (if present in a ButtonSet field) to enter active play immediately
                if (tapMenuStartButtonIfPresent(game, appView)) {
                    totalGestures++
                }

                // Simulate 180 frames on EASY (3.0s at 60Hz) and 60 frames on INSANE (1.0s at 60Hz)
                val frames = if (dIdx == 0) 180 else 60
                var step = 0
                for (f in 0 until frames) {
                    if (f % 12 == 0) {
                        val gesture = AutoPlayController.planGesture(info.id, info.category, activeVp.w, activeVp.h, step++)
                        dispatchGestureToGame(game, gesture)
                        totalGestures++
                    }
                    game.update(0.016f)
                    totalFrames++
                    if (game is Game3D) {
                        game.onDrawFrame(null)
                    }
                    if (f % 10 == 0 || f == frames - 1) {
                        game.draw(canvas)
                    }
                }

                val draws = getCanvasDrawCount(canvas)
                val nans = getCanvasNanCount(canvas)
                val glDraws = getGlDrawCount()
                totalCanvasDraws += draws
                totalGlDraws += glDraws
                totalNans += nans

                if (draws <= 0) {
                    errorMsg = "Zero Canvas draw calls on diff=$diff"
                    break
                }
                if (game is Game3D && glDraws <= 0) {
                    errorMsg = "Zero GLES20 draw calls for Game3D on diff=$diff"
                    break
                }
                if (nans > 0) {
                    errorMsg = "Canvas NaN/Infinity detected ($nans): ${getCanvasLastNanDetail(canvas)}"
                    break
                }
            } catch (t: Throwable) {
                val at = t.stackTrace.firstOrNull { it.className.startsWith("com.airgames.") }
                    ?.let { " @ ${it.fileName}:${it.lineNumber}" } ?: ""
                errorMsg = "${t::class.java.simpleName}: ${t.message}$at"
                break
            } finally {
                try {
                    game?.onDestroy()
                } catch (t: Throwable) {
                    if (errorMsg == null) {
                        errorMsg = "onDestroy threw ${t::class.java.simpleName}: ${t.message}"
                    }
                }
            }
        }

        return GamePlaytestRecord(
            index = index,
            id = info.id,
            name = info.name,
            category = info.category,
            kind = kind,
            framesRun = totalFrames,
            gesturesSent = totalGestures,
            canvasDraws = totalCanvasDraws,
            glDraws = totalGlDraws,
            nanCount = totalNans,
            error = errorMsg
        )
    }

    private fun dispatchGestureToGame(game: Game, g: AutoGesture) {
        val downTime = SystemClock.uptimeMillis()
        sendMotion(game, downTime, downTime, MotionEvent.ACTION_DOWN, g.x1, g.y1)
        if (g.kind != AutoPlayController.KIND_TAP) {
            for (i in 1..3) {
                val t = i / 3f
                val mx = g.x1 + (g.x2 - g.x1) * t
                val my = g.y1 + (g.y2 - g.y1) * t
                sendMotion(game, downTime, downTime + i * 20L, MotionEvent.ACTION_MOVE, mx, my)
            }
        }
        sendMotion(game, downTime, downTime + g.holdMs, MotionEvent.ACTION_UP, g.x2, g.y2)
    }

    private fun sendMotion(game: Game, downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        try {
            game.onTouch(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun tapMenuStartButtonIfPresent(game: Game, appView: AppView): Boolean {
        val startKeywords = listOf("PLAY", "START", "DRIVE", "FLY", "RACE", "FIGHT", "SOLO", "NEW", "ROLL", "DEAL", "GO", "BEGIN")
        val visited = HashSet<Any>()
        var cls: Class<*>? = game::class.java
        while (cls != null && cls != Any::class.java) {
            for (field: Field in cls.declaredFields) {
                if (field.type != ButtonSet::class.java) continue
                field.isAccessible = true
                val bs = field.get(game) as? ButtonSet ?: continue
                if (!visited.add(bs)) continue
                for (btn in bs.items) {
                    if (!btn.visible || !btn.enabled || btn.rect.isEmpty) continue
                    val upper = btn.label.uppercase()
                    if (startKeywords.any { it in upper }) {
                        val cx = btn.rect.centerX()
                        val cy = btn.rect.centerY()
                        if (cx.isFinite() && cy.isFinite()) {
                            val t = SystemClock.uptimeMillis()
                            sendMotion(game, t, t, MotionEvent.ACTION_DOWN, cx, cy)
                            sendMotion(game, t, t + 40L, MotionEvent.ACTION_UP, cx, cy)
                            return true
                        }
                    }
                }
            }
            cls = cls.superclass
        }
        return false
    }

    private fun assertFalseSafeZoneViolation(gameId: String, vp: Viewport, x: Float, y: Float) {
        val inBackZone = x < 84f && y < 84f
        assertTrue("Back button safe zone violated for $gameId at ${vp.w}x${vp.h}: ($x, $y)", !inBackZone)
    }

    private fun setViewBounds(appView: AppView, w: Int, h: Int) {
        val m = appView::class.java.getMethod("setBoundsForTest", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        m.invoke(appView, w, h)
    }

    private fun setCanvasSize(c: Canvas, w: Int, h: Int) {
        Canvas::class.java.getMethod("setSizeForTest", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(c, w, h)
    }

    private fun resetCanvasTelemetry(c: Canvas) {
        Canvas::class.java.getMethod("resetTelemetry").invoke(c)
    }

    private fun getCanvasDrawCount(c: Canvas): Int =
        Canvas::class.java.getMethod("getDrawCount").invoke(c) as Int

    private fun getCanvasNanCount(c: Canvas): Int =
        Canvas::class.java.getMethod("getNanCount").invoke(c) as Int

    private fun getCanvasLastNanDetail(c: Canvas): String? =
        Canvas::class.java.getMethod("getLastNanDetail").invoke(c) as String?

    private fun resetGlTelemetry() {
        Class.forName("android.opengl.GLES20").getMethod("resetGlTelemetry").invoke(null)
    }

    private fun getGlDrawCount(): Int =
        Class.forName("android.opengl.GLES20").getMethod("getGlDrawCalls").invoke(null) as Int

    private fun writeSummaryMarkdown(records: List<GamePlaytestRecord>, failures: List<String>) {
        val buildDir = when {
            File("app/build").isDirectory -> File("app/build")
            File("build").isDirectory -> File("build")
            else -> File("build").apply { mkdirs() }
        }
        val outFile = File(buildDir, "playtest-summary.md")
        val passedCount = records.count { it.error == null }
        val sb = StringBuilder()
        sb.appendLine("# Air Games Automated Full-Catalog Playtest Summary (89 Flagships)")
        sb.appendLine()
        sb.appendLine("- **Total Flagship Games Tested:** ${records.size}")
        sb.appendLine("- **Passed:** $passedCount")
        sb.appendLine("- **Failed:** ${failures.size}")
        sb.appendLine("- **Viewports Verified per Game:** FoldCover (`904x2316`), FoldUnfolded (`1812x2176`), FoldLandscape (`2176x1812`)")
        sb.appendLine("- **Difficulties Verified per Game:** `EASY (0)` (180 frames) + `INSANE (3)` (60 frames)")
        sb.appendLine()
        if (failures.isNotEmpty()) {
            sb.appendLine("## Failures")
            for (f in failures) sb.appendLine("- $f")
            sb.appendLine()
        }
        sb.appendLine("## Per-Game Telemetry")
        sb.appendLine()
        sb.appendLine("| # | ID | Name | Category | Type | Frames | Gestures | Canvas Draws | GL Draws | NaNs | Status |")
        sb.appendLine("|---:|---|---|---|---|---:|---:|---:|---:|---:|---|")
        for (r in records) {
            val status = if (r.error == null) "PASS" else "FAIL: ${r.error.replace("|", "/")}"
            sb.appendLine("| ${r.index} | `${r.id}` | ${r.name} | ${r.category} | ${r.kind} | ${r.framesRun} | ${r.gesturesSent} | ${r.canvasDraws} | ${r.glDraws} | ${r.nanCount} | $status |")
        }
        outFile.writeText(sb.toString(), Charsets.UTF_8)
    }
}
