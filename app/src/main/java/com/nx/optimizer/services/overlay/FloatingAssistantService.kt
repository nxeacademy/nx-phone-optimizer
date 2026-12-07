package com.nx.optimizer.services.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics

/**
 * Floating Game Assistant — Boss's Game Space-style floating SIDEBAR (Phase 6, pulled forward).
 * A draggable vertical icon rail snaps to the screen edge; tapping it expands a panel over the
 * game with LIVE metrics and the SAME real optimization use-cases as the in-app center:
 * real analysis (CPU/RAM/storage/battery/thermal + native health score), per-game profiles
 * (Balanced / Performance / Battery Saver), brightness control (needs WRITE_SETTINGS, honest
 * state), DND/focus shortcut (needs policy access, honest state), screenshot shortcut
 * (MediaProjection is user-consented per session; the button explains instead of faking it),
 * session timer. No dead icons: every control either acts or states why it cannot.
 */
class FloatingAssistantService : Service() {
    private var wm: WindowManager? = null
    private var rail: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var railParams: WindowManager.LayoutParams? = null
    private var metricsView: TextView? = null
    private var statusView: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var sessionStart = 0L
    /** Foreground package captured at session start via UsageStats (null without usage access —
     * then the sidebar session is timer-only and is NOT written to gaming history). */
    private var sessionPackage: String? = null
    private var profile = "Balanced"
    private var savedBrightnessMode = -1
    private var savedBrightness = -1
    // Measured session deltas (v1.1.1): real BatteryManager readings only.
    private var startBatteryPct = -1
    private var startTempC = -1.0
    private var peakTempC = -1.0
    private var thermalWarned = false
    private var crosshair: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val PREFS_GAME_BRIGHTNESS = "nx_game_brightness" }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun bg(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = radius
    }

    private fun railButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label; textSize = 11f; setTextColor(Color.parseColor("#F2F7FC"))
        background = bg(Color.parseColor("#182639"), 28f)
        setOnClickListener { action() }
        val sizePct = getSharedPreferences("nx_overlay", MODE_PRIVATE).getInt("size_pct", 100)
        val px = (120 * sizePct / 100).coerceIn(80, 200)
        layoutParams = LinearLayout.LayoutParams(px, px).apply { setMargins(6, 6, 6, 6) }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sessionStart = System.currentTimeMillis()
        DeviceMetrics.snapshot(this).let { startBatteryPct = it.battery.pct; startTempC = it.battery.tempC; peakTempC = it.battery.tempC }
        sessionPackage = runCatching { com.nx.optimizer.platform.UsageStatsHelper.currentForegroundPackage(this) }.getOrNull()
        // Automatic profile selection: if the foreground game has a saved NX profile,
        // the sidebar adopts it (the Game Library editor is the source of truth).
        val pkg = sessionPackage
        if (pkg != null) {
            val appRef = applicationContext as? com.nx.optimizer.NXOptimizerApp
            if (appRef != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching {
                        val saved = appRef.repository.games.all().first()
                        val match = saved.firstOrNull { it.packageName == pkg }
                        // Automatic profile selection (domain/GameAutoProfiler): thermal and
                        // low-battery safety rules can override the saved profile; the status
                        // line always says why.
                        val snap = DeviceMetrics.snapshot(this@FloatingAssistantService)
                        // History-aware: this game's own recorded temperature peaks
                        // (measured by past sidebar sessions) feed the decision.
                        val peaks = appRef.repository.sessions.recent(200).first()
                            .filter { it.packageName == pkg }.mapNotNull { it.peakTempC }
                        val history = com.nx.optimizer.domain.GameAutoProfiler.HistoryStats(
                            sessionsWithTemp = peaks.size,
                            averagePeakTempC = if (peaks.isEmpty()) null else peaks.average())
                        val decision = com.nx.optimizer.domain.GameAutoProfiler.decide(
                            savedProfile = match?.profile,
                            category = match?.category,
                            state = com.nx.optimizer.domain.GameAutoProfiler.DeviceState(
                                batteryPct = snap.battery.pct, batteryTempC = snap.battery.tempC,
                                thermalStatus = maxOf(0, snap.thermalStatus), charging = snap.battery.charging),
                            history = history)
                        if (decision.profile != profile) {
                            profile = decision.profile
                            getSharedPreferences("nx_overlay", MODE_PRIVATE).edit().putString("profile", profile).apply()
                        }
                        if (match != null || decision.overridden) {
                            handler.post { setStatus("Profile '${decision.profile}' — ${decision.reason}") }
                        }
                        // Per-game brightness memory: a level the user set for THIS
                        // game in a past session is re-applied automatically.
                        val remembered = getSharedPreferences(PREFS_GAME_BRIGHTNESS, MODE_PRIVATE).getInt(pkg, -1)
                        if (remembered in 10..255) {
                            handler.post {
                                applyBrightnessAbsolute(remembered)
                                setStatus("Applied your remembered brightness ($remembered) for this game.")
                            }
                        }
                    }
                }
            }
        }
        profile = getSharedPreferences("nx_overlay", MODE_PRIVATE).getString("profile", "Balanced") ?: "Balanced"
        buildRail()
        if (getSharedPreferences("nx_overlay", MODE_PRIVATE).getBoolean("crosshair_on", false)) toggleCrosshair()
        tick()
    }

    private fun startForegroundWithNotification() {
        val channelId = "nx_assistant"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channelId, "Floating Assistant", NotificationManager.IMPORTANCE_LOW))
        }
        val n: Notification = Notification.Builder(this, channelId)
            .setContentTitle("NX Floating Assistant").setContentText("Gaming sidebar is active")
            .setSmallIcon(android.R.drawable.ic_dialog_info).build()
        startForeground(1001, n)
    }

    private fun buildRail() {
        val w = wm ?: return
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(Color.parseColor("#CC111B2A"), 40f)
            setPadding(8, 12, 8, 12)
        }
        layout.addView(railButton("NX") { togglePanel() })
        layout.addView(railButton("OPT") { runAnalysis() })
        layout.addView(railButton("MODE") { cycleProfile() })
        layout.addView(railButton("X") { stopSelf() })
        val prefs = getSharedPreferences("nx_overlay", MODE_PRIVATE)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("rail_x", 0); y = prefs.getInt("rail_y", 300)
        }
        // Drag with edge snapping; a short tap still clicks the buttons (touch slop handled by buttons themselves).
        var downX = 0; var downY = 0; var startX = 0; var startY = 0
        layout.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX.toInt(); downY = ev.rawY.toInt(); startX = params.x; startY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (ev.rawX.toInt() - downX); params.y = startY + (ev.rawY.toInt() - downY)
                    runCatching { w.updateViewLayout(layout, params) }; true
                }
                MotionEvent.ACTION_UP -> {
                    val width = resources.displayMetrics.widthPixels
                    params.x = if (params.x + 70 < width / 2) 0 else width - 150
                    prefs.edit().putInt("rail_x", params.x).putInt("rail_y", params.y).apply()
                    runCatching { w.updateViewLayout(layout, params) }; true
                }
                else -> false
            }
        }
        layout.alpha = (prefs.getInt("opacity_pct", 90) / 100f).coerceIn(0.4f, 1f)
        rail = layout; railParams = params
        w.addView(layout, params)
    }

    private fun panelButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label; textSize = 12f; setTextColor(Color.parseColor("#04222E"))
        background = bg(Color.parseColor("#32D8FF"), 20f)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 6, 0, 6) }
    }

    private fun togglePanel() {
        val w = wm ?: return
        if (panel != null) { runCatching { w.removeView(panel) }; panel = null; return }
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(Color.parseColor("#F2111B2A"), 32f)
            setPadding(28, 24, 28, 24)
        }
        p.addView(TextView(this).apply { text = "NX GAME ASSISTANT"; textSize = 15f; setTextColor(Color.parseColor("#32D8FF")) })
        metricsView = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#F2F7FC")); setPadding(0, 10, 0, 4) }
        statusView = TextView(this).apply { textSize = 11f; setTextColor(Color.parseColor("#8FA3B8")) }
        p.addView(metricsView); p.addView(statusView)
        p.addView(panelButton("Run optimization analysis") { runAnalysis() })
        p.addView(panelButton("Profile: $profile (tap to change)") { cycleProfile(); togglePanel(); togglePanel() })
        p.addView(panelButton("Brightness +") { adjustBrightness(+30) })
        p.addView(panelButton("Brightness -") { adjustBrightness(-30) })
        p.addView(panelButton("Focus / Do Not Disturb") { openDndSettings() })
        p.addView(panelButton(if (crosshair != null) "Crosshair: ON (tap to hide)" else "Crosshair: OFF (tap to show)") { toggleCrosshair(); togglePanel(); togglePanel() })
        p.addView(panelButton("Screenshot") { screenshotNote() })
        p.addView(panelButton("Open NX app") { runCatching { startActivity(Intent(this, com.nx.optimizer.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
        p.addView(panelButton("Display settings (refresh rate / timeout)") { runCatching { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
        p.addView(panelButton("Close panel") { togglePanel() })
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.78).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START; x = 150
        }
        panel = p; w.addView(p, params); refreshMetrics()
    }

    private fun refreshMetrics() {
        val tv = metricsView ?: return
        val s = DeviceMetrics.snapshot(this)
        val mins = (System.currentTimeMillis() - sessionStart) / 60000
        val secs = ((System.currentTimeMillis() - sessionStart) / 1000) % 60
        tv.text = "CPU: ${if (s.cpuPct >= 0) String.format("%.0f%%", s.cpuPct) else "N/A"}   RAM: ${s.ram.usedPct.toInt()}%\n" +
            "Battery: ${s.battery.pct}% · ${String.format("%.1f°C", s.battery.tempC)}   Thermal: ${Compat.thermalLabel(s.thermalStatus)}\n" +
            "Health: ${s.health}/100   Profile: $profile   Session: ${mins}m ${secs}s"
    }

    private val ticker = object : Runnable {
        override fun run() {
            // The sampler runs for the WHOLE session (not only while the panel is
            // open): it tracks the peak battery temperature the session record
            // will honestly report, and applies the active profile's refresh
            // interval + thermal warning threshold (domain/ProfileBehavior).
            val s = DeviceMetrics.snapshot(this@FloatingAssistantService)
            if (s.battery.tempC > peakTempC) peakTempC = s.battery.tempC
            if (!thermalWarned && com.nx.optimizer.domain.ProfileBehavior.shouldWarnTemp(profile, s.battery.tempC)) {
                thermalWarned = true
                if (panel != null) setStatus("Thermal warning: battery at ${String.format("%.1f°C", s.battery.tempC)} under the $profile profile threshold.")
            }
            if (panel != null) refreshMetrics()
            handler.postDelayed(this, com.nx.optimizer.domain.ProfileBehavior.forProfile(profile).metricsRefreshMs)
        }
    }
    private fun tick() { handler.post(ticker) }

    private fun setStatus(msg: String) { statusView?.text = msg; Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    /** Real optimization analysis: the SAME use-case rules as the in-app Optimization Center. */
    private fun runAnalysis() {
        if (panel == null) togglePanel()
        val s = DeviceMetrics.snapshot(this)
        val tips = com.nx.optimizer.domain.usecases.GetOptimizationAdviceUseCase().advice(
            com.nx.optimizer.domain.usecases.GetOptimizationAdviceUseCase.Snapshot(
                ramUsedPct = s.ram.usedPct, storageUsedPct = s.storage.usedPct, batteryPct = s.battery.pct,
                batteryTempC = s.battery.tempC, thermalStatus = maxOf(0, s.thermalStatus), charging = s.battery.charging, healthScore = s.health))
        setStatus(tips.joinToString(" "))
        refreshMetrics()
    }

    private fun cycleProfile() {
        profile = when (profile) { "Balanced" -> "Performance"; "Performance" -> "Battery Saver"; else -> "Balanced" }
        getSharedPreferences("nx_overlay", MODE_PRIVATE).edit().putString("profile", profile).apply()
        thermalWarned = false // re-arm the thermal warning for the new profile's threshold
        val behavior = com.nx.optimizer.domain.ProfileBehavior.forProfile(profile)
        if (behavior.brightnessDeltaOnApply != 0) adjustBrightness(behavior.brightnessDeltaOnApply)
        setStatus(behavior.description)
        refreshMetrics()
    }

    private fun adjustBrightness(delta: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            setStatus("Brightness needs the 'Modify system settings' permission — opening it now.")
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        try {
            if (savedBrightness < 0) {
                savedBrightnessMode = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
                savedBrightness = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val cur = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            val target = (cur + delta).coerceIn(10, 255)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, target)
            // Per-game brightness memory: manual levels are remembered per game.
            sessionPackage?.let { getSharedPreferences(PREFS_GAME_BRIGHTNESS, MODE_PRIVATE).edit().putInt(it, target).apply() }
            setStatus("Brightness set to $target (restored when the assistant stops${if (sessionPackage != null) "; remembered for this game" else ""}).")
        } catch (e: Exception) { setStatus("Brightness unavailable: ${e.message}") }
    }

    /** Applies an absolute brightness level (per-game memory restore). Same
     * permission handling and original-value capture as [adjustBrightness]. */
    private fun applyBrightnessAbsolute(level: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) return
        try {
            if (savedBrightness < 0) {
                savedBrightnessMode = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
                savedBrightness = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, level.coerceIn(10, 255))
        } catch (e: Exception) { /* status already reported by caller path */ }
    }

    private fun openDndSettings() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !nm.isNotificationPolicyAccessGranted) {
            setStatus("Focus mode needs Do Not Disturb access — opening settings.")
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        try {
            val target = if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL)
                NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
            nm.setInterruptionFilter(target)
            setStatus(if (target == NotificationManager.INTERRUPTION_FILTER_ALL) "Focus mode OFF (all notifications allowed)." else "Focus mode ON (priority notifications only).")
        } catch (e: Exception) { setStatus("DND unavailable: ${e.message}") }
    }

    private fun screenshotNote() {
        setStatus("Opening NX — grant the one-time screenshot consent in Floating Assistant Settings. Nothing is captured silently.")
        runCatching { startActivity(Intent(this, com.nx.optimizer.MainActivity::class.java)
            .putExtra("nx_route", "overlay_settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Center-screen crosshair overlay (FPS players use it as an aim reference on
     * games without a built-in crosshair). Purely visual: NOT_TOUCHABLE, never
     * reads or affects the game. */
    private fun toggleCrosshair() {
        val w = wm ?: return
        if (crosshair != null) {
            runCatching { w.removeView(crosshair) }; crosshair = null
            getSharedPreferences("nx_overlay", MODE_PRIVATE).edit().putBoolean("crosshair_on", false).apply()
            setStatus("Crosshair hidden."); return
        }
        val sizePx = (resources.displayMetrics.density * 54).toInt()
        val view = object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                val paint = android.graphics.Paint().apply { color = Color.parseColor("#32D8FF"); strokeWidth = 3f; style = android.graphics.Paint.Style.STROKE }
                val cx = width / 2f; val cy = height / 2f
                canvas.drawLine(cx - 20f, cy, cx - 6f, cy, paint); canvas.drawLine(cx + 6f, cy, cx + 20f, cy, paint)
                canvas.drawLine(cx, cy - 20f, cx, cy - 6f, paint); canvas.drawLine(cx, cy + 6f, cx, cy + 20f, paint)
                paint.style = android.graphics.Paint.Style.FILL; canvas.drawCircle(cx, cy, 2.5f, paint)
            }
        }
        val params = WindowManager.LayoutParams(sizePx, sizePx, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
        runCatching { w.addView(view, params); crosshair = view }
        getSharedPreferences("nx_overlay", MODE_PRIVATE).edit().putBoolean("crosshair_on", true).apply()
        setStatus("Crosshair shown (visual only — it cannot affect the game).")
    }

    override fun onDestroy() {
        // Record the sidebar session into gaming history when we honestly know the game:
        // usage access granted AND a foreground package was captured at start AND the
        // session lasted at least 30 seconds. Otherwise nothing is recorded.
        val pkg = sessionPackage
        val durationMs = System.currentTimeMillis() - sessionStart
        if (pkg != null && durationMs >= 30_000L && sessionStart > 0L) {
            // Durable recording via WorkManager (the old fire-and-forget coroutine
            // could lose the session if the process died in onDestroy). Deltas are
            // the real readings sampled at start, the tracked peak, and now.
            val endSnap = runCatching { DeviceMetrics.snapshot(this) }.getOrNull()
            com.nx.optimizer.services.monitoring.SessionRecordWorker.enqueue(this,
                com.nx.optimizer.data.local.GamingSessionEntity(
                    packageName = pkg, startMs = sessionStart, endMs = System.currentTimeMillis(), profile = profile,
                    batteryStartPct = startBatteryPct.takeIf { it >= 0 },
                    batteryEndPct = endSnap?.battery?.pct,
                    startTempC = startTempC.takeIf { it >= 0 },
                    endTempC = endSnap?.battery?.tempC,
                    peakTempC = peakTempC.takeIf { it >= 0 }))
        }
        crosshair?.let { runCatching { wm?.removeView(it) } }; crosshair = null
        handler.removeCallbacksAndMessages(null)
        // Restore brightness changed during the session.
        if (savedBrightness >= 0 && Settings.System.canWrite(this)) {
            runCatching {
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, savedBrightness)
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, savedBrightnessMode)
            }
        }
        panel?.let { runCatching { wm?.removeView(it) } }
        rail?.let { runCatching { wm?.removeView(it) } }
        super.onDestroy()
    }
}
