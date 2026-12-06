package com.nx.optimizer.platform

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager

data class TelephonyInfo(
    val simState: String,
    val simOperatorName: String,
    val networkOperatorName: String,
    val networkType: String,
    val dataState: String,
    val phoneCount: Int,
    val hasIccCard: Boolean,
    val isNetworkRoaming: Boolean,
    val simCountryIso: String,
    val networkCountryIso: String
)

/**
 * Telephony diagnostics from TelephonyManager — only fields Android exposes
 * WITHOUT phone-state permission. Anything permission-gated (signal strength
 * details, cell identity, subscriber ids) is deliberately not read: NX holds
 * no READ_PHONE_STATE permission and never will for a diagnostics card.
 */
object TelephonyDiagnostics {
    fun current(context: Context): TelephonyInfo? {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        return try {
            TelephonyInfo(
                simState = simStateName(tm.simState),
                simOperatorName = tm.simOperatorName?.takeIf { it.isNotBlank() } ?: "N/A",
                networkOperatorName = tm.networkOperatorName?.takeIf { it.isNotBlank() } ?: "N/A",
                networkType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) networkTypeName(tm.dataNetworkType) else "N/A (API < 24)",
                dataState = dataStateName(tm.dataState),
                phoneCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) tm.phoneCount else 1,
                hasIccCard = tm.hasIccCard(),
                isNetworkRoaming = tm.isNetworkRoaming,
                simCountryIso = tm.simCountryIso?.takeIf { it.isNotBlank() }?.uppercase() ?: "N/A",
                networkCountryIso = tm.networkCountryIso?.takeIf { it.isNotBlank() }?.uppercase() ?: "N/A"
            )
        } catch (e: Exception) { null }
    }

    fun simStateName(state: Int): String = when (state) {
        TelephonyManager.SIM_STATE_READY -> "Ready"
        TelephonyManager.SIM_STATE_ABSENT -> "Absent"
        TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN required"
        TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK required"
        TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "Network locked"
        TelephonyManager.SIM_STATE_NOT_READY -> "Not ready"
        else -> "Unknown ($state)"
    }

    fun dataStateName(state: Int): String = when (state) {
        TelephonyManager.DATA_CONNECTED -> "Connected"
        TelephonyManager.DATA_CONNECTING -> "Connecting"
        TelephonyManager.DATA_DISCONNECTED -> "Disconnected"
        TelephonyManager.DATA_SUSPENDED -> "Suspended"
        else -> "Unknown ($state)"
    }

    fun networkTypeName(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
        TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA -> "3G HSPA"
        TelephonyManager.NETWORK_TYPE_UMTS -> "3G UMTS"
        TelephonyManager.NETWORK_TYPE_EDGE -> "2G EDGE"
        TelephonyManager.NETWORK_TYPE_GPRS -> "2G GPRS"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN (Wi-Fi calling)"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "Unknown"
        else -> "Type $type"
    }
}
