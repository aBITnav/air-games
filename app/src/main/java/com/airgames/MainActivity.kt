package com.airgames

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import com.airgames.core.AppView
import com.airgames.core.Ui
import com.airgames.screens.HomeScreen

class MainActivity : Activity() {
    lateinit var appView: AppView
    private var permCallback: ((Boolean) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.density = resources.displayMetrics.density
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        appView = AppView(this)
        setContentView(appView)
        appView.push(HomeScreen(appView))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!appView.back()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    /** Permission needed by LocalOnlyHotspot. */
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
        appView.destroyAll()
        super.onDestroy()
    }
}
