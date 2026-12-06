package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.nx.optimizer.services.overlay.FloatingAssistantService

/**
 * State + actions for the Floating Assistant Settings screen.
 *
 * Owns the overlay permission state and the sidebar appearance preferences
 * (SharedPreferences "nx_overlay", the same store FloatingAssistantService
 * reads at startup: opacity_pct 40–100, size_pct 70–150). The MediaProjection
 * consent launcher itself stays in the composable (ActivityResult contracts
 * are composition-bound); everything else lives here.
 */
class OverlayViewModel(app: Application) : AndroidViewModel(app) {
    private val context: Context get() = getApplication()
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var canOverlay by mutableStateOf(Settings.canDrawOverlays(context))
        private set

    var opacityPct by mutableFloatStateOf(prefs.getInt(KEY_OPACITY, 90).toFloat())
        private set

    var sizePct by mutableFloatStateOf(prefs.getInt(KEY_SIZE, 100).toFloat())
        private set

    /** Sidebar service running state as last commanded from this screen. */
    var sidebarCommanded by mutableStateOf(false)
        private set

    fun refreshPermission() {
        canOverlay = Settings.canDrawOverlays(context)
    }

    fun setOpacity(value: Float) {
        opacityPct = value
        prefs.edit().putInt(KEY_OPACITY, value.toInt()).apply()
    }

    fun setSize(value: Float) {
        sizePct = value
        prefs.edit().putInt(KEY_SIZE, value.toInt()).apply()
    }

    /** Starts the sidebar when the overlay permission is present; returns whether it started. */
    fun startSidebar(): Boolean {
        refreshPermission()
        if (!canOverlay) return false
        ContextCompat.startForegroundService(context, Intent(context, FloatingAssistantService::class.java))
        sidebarCommanded = true
        return true
    }

    fun stopSidebar() {
        context.stopService(Intent(context, FloatingAssistantService::class.java))
        sidebarCommanded = false
    }

    fun overlaySettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + context.packageName))

    companion object {
        const val PREFS_NAME = "nx_overlay"
        const val KEY_OPACITY = "opacity_pct"
        const val KEY_SIZE = "size_pct"
        const val OPACITY_MIN = 40f
        const val OPACITY_MAX = 100f
        const val SIZE_MIN = 70f
        const val SIZE_MAX = 150f
    }
}
