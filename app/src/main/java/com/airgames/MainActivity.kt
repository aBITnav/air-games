// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://abitnav.github.io/eAbhiSoft/license.html

package com.airgames

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.airgames.audio.SoundEngine
import com.airgames.core.AppView
import com.airgames.core.Progression
import com.airgames.core.Ui
import com.airgames.engine3d.Game3D
import com.airgames.games.Game
import com.airgames.screens.HomeScreen

class MainActivity : Activity() {
    lateinit var appView: AppView
    private lateinit var root: FrameLayout
    private var activeGlView: GLSurfaceView? = null
    private var permCallback: ((Boolean) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.density = resources.displayMetrics.density
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        Progression.init(this)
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

    override fun onPause() {
        activeGlView?.onPause()
        SoundEngine.pause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        activeGlView?.onResume()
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
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) { cb(true); return }
        permCallback = cb
        requestPermissions(arrayOf(perm), 7)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        permCallback?.invoke(ok)
        permCallback = null
    }

    override fun onDestroy() {
        activeGlView?.onPause()
        SoundEngine.stop()
        appView.destroyAll()
        super.onDestroy()
    }
}
