// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.airmesh

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Best-effort mDNS / DNS-SD advertiser (`_http._tcp.` named `"airgames"`) using Android `NsdManager`
 * so LAN/hotspot guests can discover the AirMesh portal without external internet.
 */
class NsdAdvertiser(context: Context) {

    companion object {
        const val SERVICE_TYPE = "_http._tcp."
        const val SERVICE_NAME = "airgames"
    }

    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private var regListener: NsdManager.RegistrationListener? = null

    @Volatile var registeredName: String? = null
        private set

    @Volatile var active: Boolean = false
        private set

    fun start(port: Int, serviceName: String = SERVICE_NAME) {
        stop()
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredName = serviceInfo.serviceName
                active = true
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                active = false
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                active = false
                registeredName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                active = false
            }
        }
        regListener = listener
        try {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            regListener = null
            active = false
        }
    }

    fun stop() {
        val listener = regListener
        regListener = null
        active = false
        registeredName = null
        if (listener != null) {
            try {
                nsdManager?.unregisterService(listener)
            } catch (_: Exception) {}
        }
    }
}
