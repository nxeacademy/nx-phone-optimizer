package com.nx.optimizer.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build

data class WifiInfo2(val ssid: String, val bssid: String, val rssiDbm: Int, val linkSpeedMbps: Int,
                     val frequencyMhz: Int, val signalLevel: Int, val standard: String)

/** Wi-Fi diagnostics from WifiManager. SSID/BSSID need location permission on modern Android —
 * when Android redacts them ("<unknown ssid>" / 02:00:00:00:00:00) we surface that honestly. */
object WifiDiagnostics {
    fun current(context: Context): WifiInfo2? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val info = wm.connectionInfo ?: return null
        val level = WifiManager.calculateSignalLevel(info.rssi, 5)
        val standard = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && info.wifiStandard == 6 -> "Wi-Fi 6 (802.11ax)"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && info.wifiStandard == 5 -> "Wi-Fi 5 (802.11ac)"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && info.wifiStandard == 4 -> "Wi-Fi 4 (802.11n)"
            else -> "Unknown / legacy"
        }
        return WifiInfo2(
            ssid = info.ssid?.trim('"') ?: "N/A",
            bssid = info.bssid ?: "N/A",
            rssiDbm = info.rssi,
            linkSpeedMbps = info.linkSpeed,
            frequencyMhz = info.frequency,
            signalLevel = level,
            standard = standard
        )
    }

    fun signalQualityLabel(rssiDbm: Int): String = when {
        rssiDbm >= -50 -> "Excellent"
        rssiDbm >= -60 -> "Good"
        rssiDbm >= -70 -> "Fair"
        rssiDbm >= -80 -> "Weak"
        else -> "Very weak"
    }
}
