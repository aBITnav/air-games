// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.net

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

class HostInfo(val address: String, val port: Int, val name: String, val game: String, val players: Int)

/** Finds hosts via UDP beacons, plus a fallback probe of the Wi-Fi gateway (the host when it is the hotspot). */
class Discovery(ctx: Context, private val onHost: (HostInfo) -> Unit) {
    private val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val main = Handler(Looper.getMainLooper())
    private var lock: WifiManager.MulticastLock? = null
    private var sock: DatagramSocket? = null
    @Volatile private var running = false

    fun start() {
        running = true
        try { lock = wifi.createMulticastLock("airgames").apply { setReferenceCounted(false); acquire() } } catch (_: Exception) {}
        thread(name = "ag-discovery", isDaemon = true) {
            try {
                val s = DatagramSocket(null)
                s.reuseAddress = true; s.broadcast = true; s.soTimeout = 1000
                s.bind(InetSocketAddress(Net.UDP_PORT))
                sock = s
                val buf = ByteArray(512)
                while (running) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val parts = String(p.data, 0, p.length, Charsets.UTF_8).split("|")
                        if (parts.size >= 5 && parts[0] == "AIRGAMES1") {
                            val h = HostInfo(p.address.hostAddress ?: continue, parts[1].toIntOrNull() ?: Net.TCP_PORT, parts[2], parts[3], parts[4].toIntOrNull() ?: 1)
                            main.post { if (running) onHost(h) }
                        }
                    } catch (_: java.net.SocketTimeoutException) {}
                }
            } catch (_: Exception) {}
        }
        thread(name = "ag-gateway", isDaemon = true) {
            while (running) {
                try {
                    @Suppress("DEPRECATION") val gw = wifi.dhcpInfo?.gateway ?: 0
                    if (gw != 0) {
                        val ip = "${gw and 0xFF}.${gw shr 8 and 0xFF}.${gw shr 16 and 0xFF}.${gw shr 24 and 0xFF}"
                        Socket().use { it.connect(InetSocketAddress(ip, Net.TCP_PORT), 800) }
                        main.post { if (running) onHost(HostInfo(ip, Net.TCP_PORT, "Hotspot host", "", 0)) }
                    }
                } catch (_: Exception) {}
                Thread.sleep(2500)
            }
        }
    }

    fun stop() {
        running = false
        try { sock?.close() } catch (_: Exception) {}
        try { lock?.release() } catch (_: Exception) {}
    }
}

/** Wraps WifiManager.startLocalOnlyHotspot: Android generates the SSID/password and we display them. */
class Hotspot(ctx: Context) {
    private val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    val active get() = reservation != null

    fun start(onReady: (String, String) -> Unit, onFail: (String) -> Unit) {
        try {
            wifi.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                    reservation = r
                    if (Build.VERSION.SDK_INT >= 30) {
                        val c = r.softApConfiguration
                        @Suppress("DEPRECATION") onReady(c.ssid ?: "?", c.passphrase ?: "")
                    } else {
                        @Suppress("DEPRECATION") val c = r.wifiConfiguration
                        @Suppress("DEPRECATION") onReady(c?.SSID ?: "?", c?.preSharedKey ?: "")
                    }
                }
                override fun onStopped() { reservation = null }
                override fun onFailed(reason: Int) {
                    onFail("Couldn't create hotspot (code $reason). Turn on Mobile Hotspot from Quick Settings instead.")
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            onFail("Permission denied. Enable Nearby devices / Location permission.")
        } catch (e: Exception) {
            onFail(e.message ?: "Hotspot error")
        }
    }

    fun stop() { try { reservation?.close() } catch (_: Exception) {}; reservation = null }
}

object Device {
    fun name(ctx: Context): String =
        (Settings.Global.getString(ctx.contentResolver, "device_name") ?: Build.MODEL ?: "Player")
}
