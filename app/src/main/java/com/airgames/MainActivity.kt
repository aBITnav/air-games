// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.GameStats
import com.airgames.core.PlatformViewScreen
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.games.Game
import com.airgames.screens.HomeScreen

class MainActivity : Activity() {
    lateinit var appView: AppView
    private lateinit var root: FrameLayout
    private var activeGlView: GLSurfaceView? = null
    private var activePlatformScreen: PlatformViewScreen? = null
    private var activePlatformView: View? = null
    private val permCallbacks = HashMap<Int, (Boolean) -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.density = resources.displayMetrics.density
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        Progression.init(this)
        GameStats.init(this)
        SoundEngine.init(this)

        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        appView = AppView(this)
        root.addView(appView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)
        appView.push(HomeScreen(appView))
    }

    /** Mounts/unmounts a hardware-accelerated OpenGL ES view behind the transparent AppView HUD and sets music mood. */
    fun syncGlSurface(top: Any?) {
        val g3d = top as? Game3D
        val current = activeGlView
        if (g3d == null) {
            if (current != null) {
                current.onPause()
                root.removeView(current)
                activeGlView = null
            }
            appView.setBackgroundColor(Ui.BG)
            when (top) {
                is Game -> SoundEngine.setMood(SoundEngine.Mood.CHILL)
                else -> SoundEngine.setMood(SoundEngine.Mood.MENU)
            }
            return
        }
        SoundEngine.setMood(g3d.musicMood)
        val existing = g3d.glView
        if (existing != null && existing === current) return
        if (current != null) {
            current.onPause()
            root.removeView(current)
        }
        val newGl = existing ?: g3d.createGlView()
        root.addView(newGl, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        activeGlView = newGl
        newGl.onResume()
        appView.setBackgroundColor(0x00000000)
    }

    /** Mounts/unmounts a [PlatformViewScreen]'s Android View above [appView] and manages its lifecycle. */
    fun syncPlatformViews(top: Any?) {
        val pScreen = top as? PlatformViewScreen
        val curScreen = activePlatformScreen
        val curView = activePlatformView

        if (pScreen == null) {
            if (curView != null || curScreen != null) {
                curScreen?.onPlatformPause()
                if (curView != null) root.removeView(curView)
                curScreen?.onPlatformDestroy()
                activePlatformScreen = null
                activePlatformView = null
            }
            return
        }

        if (curScreen === pScreen && curView != null) {
            updatePlatformViewLayout(curView, appView.width, appView.height)
            pScreen.onPlatformResume()
            return
        }

        if (curView != null || curScreen != null) {
            curScreen?.onPlatformPause()
            if (curView != null) root.removeView(curView)
            curScreen?.onPlatformDestroy()
            activePlatformScreen = null
            activePlatformView = null
        }

        val view = pScreen.createPlatformView(this)
        val lp = if (appView.width > 0 && appView.height > 0) {
            FrameLayout.LayoutParams(appView.width, appView.height)
        } else {
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(view, lp)
        activePlatformScreen = pScreen
        activePlatformView = view
        pScreen.onPlatformResume()
        view.requestFocus()
    }

    /** Updates mounted platform view bounds when [AppView] resizes (e.g. Samsung Galaxy Fold fold/unfold/rotate). */
    fun onPlatformViewSizeChanged(screen: PlatformViewScreen, w: Int, h: Int) {
        if (screen === activePlatformScreen) {
            activePlatformView?.let { updatePlatformViewLayout(it, w, h) }
        }
    }

    private fun updatePlatformViewLayout(view: View, w: Int, h: Int) {
        val targetW = if (w > 0) w else ViewGroup.LayoutParams.MATCH_PARENT
        val targetH = if (h > 0) h else ViewGroup.LayoutParams.MATCH_PARENT
        val lp = (view.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(targetW, targetH)
        if (lp.width != targetW || lp.height != targetH) {
            lp.width = targetW
            lp.height = targetH
            view.layoutParams = lp
        }
        view.requestLayout()
    }

    override fun onPause() {
        appView.pauseAutoPlay()
        activePlatformScreen?.onPlatformPause()
        activeGlView?.onPause()
        SoundEngine.pause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        activeGlView?.onResume()
        activePlatformScreen?.onPlatformResume()
        appView.syncAutoPlay()
        SoundEngine.resume()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!appView.back()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    fun requestWifiPermission(cb: (Boolean) -> Unit) {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            cb(true)
            return
        }
        permCallbacks[REQ_WIFI] = cb
        requestPermissions(arrayOf(perm), REQ_WIFI)
    }

    fun requestNotificationPermission(cb: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) {
            cb(true)
            return
        }
        val perm = Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            cb(true)
            return
        }
        permCallbacks[REQ_NOTIF] = cb
        requestPermissions(arrayOf(perm), REQ_NOTIF)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        permCallbacks.remove(requestCode)?.invoke(ok)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Ui.density = resources.displayMetrics.density
        if (appView.width > 0 && appView.height > 0) {
            appView.top?.doLayout(appView.width, appView.height)
        }
        appView.requestLayout()
        appView.invalidate()
    }

    override fun onDestroy() {
        activePlatformScreen?.onPlatformPause()
        activePlatformView?.let { root.removeView(it) }
        activePlatformScreen?.onPlatformDestroy()
        activePlatformScreen = null
        activePlatformView = null
        activeGlView?.onPause()
        SoundEngine.stop()
        appView.destroyAll()
        super.onDestroy()
    }

    companion object {
        private const val REQ_WIFI = 7
        private const val REQ_NOTIF = 8
    }
}
