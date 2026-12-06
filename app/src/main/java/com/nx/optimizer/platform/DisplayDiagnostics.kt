package com.nx.optimizer.platform

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager

/**
 * Deep display diagnostics. [DeviceMetrics] deliberately covers battery/RAM/
 * storage/thermal only — everything panel-related lives here instead:
 * supported modes, HDR capabilities, color modes and physical density.
 * Nothing in this file repeats a DeviceMetrics field.
 */

data class DisplayModeInfo(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float,
    /** True when this is the mode the display is currently driving. */
    val isActive: Boolean
)

data class HdrInfo(
    /** Human-readable names of the HDR formats the panel + pipeline support. */
    val supportedFormats: List<String>,
    /** Desired max luminance of the preferred HDR format, in nits (<=0 == unknown). */
    val desiredMaxLuminance: Float,
    val desiredMaxAverageLuminance: Float,
    val desiredMinLuminance: Float
)

data class DisplayDiagnosticsReport(
    val displayName: String,
    val displayId: Int,
    val stateName: String,
    val rotationName: String,
    /** Current mode's refresh rate (the number the UI should show as "Hz"). */
    val currentRefreshRate: Float,
    val peakRefreshRate: Float,
    val modes: List<DisplayModeInfo>,
    /** Distinct refresh rates across all modes, ascending — e.g. [60, 90, 120]. */
    val distinctRefreshRates: List<Float>,
    val hdr: HdrInfo?,
    val isWideColorGamut: Boolean,
    /** Name of the display's preferred wide-gamut color space (API 29+), "" when none. */
    val preferredColorSpaceName: String,
    val preferredColorSpaceIsWideGamut: Boolean,
    /** Current HDR/SDR brightness ratio (API 34+); 1.0 == SDR or unavailable. */
    val hdrSdrRatio: Float,
    val hdrSdrRatioAvailable: Boolean,
    val widthPx: Int,
    val heightPx: Int,
    val realWidthPx: Int,
    val realHeightPx: Int,
    val density: Float,
    val densityDpi: Int,
    val scaledDensity: Float,
    val xDpi: Float,
    val yDpi: Float,
    /** Physical diagonal estimated from real pixels and x/y DPI; -1 when DPI is bogus. */
    val diagonalInches: Double,
    val isHdrCapable: Boolean
)

object DisplayDiagnostics {

    private fun defaultDisplay(context: Context): Display? {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null
        @Suppress("DEPRECATION")
        return try { wm.defaultDisplay } catch (e: Exception) { null }
    }

    fun rotationName(rotation: Int): String = when (rotation) {
        Surface.ROTATION_0 -> "Portrait (0°)"
        Surface.ROTATION_90 -> "Landscape (90°)"
        Surface.ROTATION_180 -> "Portrait inverted (180°)"
        Surface.ROTATION_270 -> "Landscape (270°)"
        else -> "Unknown"
    }

    fun stateName(state: Int): String = when (state) {
        Display.STATE_OFF -> "Off"
        Display.STATE_ON -> "On"
        Display.STATE_DOZE -> "Doze"
        Display.STATE_DOZE_SUSPEND -> "Doze suspend"
        Display.STATE_VR -> "VR"
        Display.STATE_ON_SUSPEND -> "On suspend"
        else -> "Unknown"
    }

    private fun hdrFormatName(type: Int): String = when (type) {
        Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
        Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
        Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
        Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
        else -> "HDR type $type"
    }

    fun hdrInfo(display: Display): HdrInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val caps = try { display.hdrCapabilities } catch (e: Exception) { null } ?: return null
        return HdrInfo(
            supportedFormats = caps.supportedHdrTypes.map { hdrFormatName(it) },
            desiredMaxLuminance = caps.desiredMaxLuminance,
            desiredMaxAverageLuminance = caps.desiredMaxAverageLuminance,
            desiredMinLuminance = caps.desiredMinLuminance
        )
    }

    fun supportedModes(display: Display): List<DisplayModeInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return emptyList()
        val activeId = try { display.mode?.modeId ?: -1 } catch (e: Exception) { -1 }
        return try {
            display.supportedModes.map { m ->
                DisplayModeInfo(m.modeId, m.physicalWidth, m.physicalHeight, m.refreshRate, m.modeId == activeId)
            }.sortedBy { it.refreshRate }
        } catch (e: Exception) { emptyList() }
    }

    fun diagnose(context: Context): DisplayDiagnosticsReport? {
        val display = defaultDisplay(context) ?: return null
        val metrics = DisplayMetrics()
        val realMetrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        try { display.getMetrics(metrics); display.getRealMetrics(realMetrics) } catch (e: Exception) { /* keep zeros */ }

        val modes = supportedModes(display)
        val hdr = hdrInfo(display)
        // The API-36 SDK removed Display's legacy color-mode getters; the
        // supported route is the preferred wide-gamut ColorSpace (API 29+).
        val preferredSpace = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try { display.preferredWideGamutColorSpace } catch (e: Exception) { null }
        } else null
        val wideGamut = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (try { display.isWideColorGamut } catch (e: Exception) { false })
        val hdrSdrAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            (try { display.isHdrSdrRatioAvailable } catch (e: Exception) { false })
        val hdrSdrRatio = if (hdrSdrAvailable) {
            try { display.hdrSdrRatio } catch (e: Exception) { 1f }
        } else 1f

        val diagonal = if (realMetrics.xdpi > 0f && realMetrics.ydpi > 0f) {
            val wIn = realMetrics.widthPixels / realMetrics.xdpi.toDouble()
            val hIn = realMetrics.heightPixels / realMetrics.ydpi.toDouble()
            kotlin.math.sqrt(wIn * wIn + hIn * hIn)
        } else -1.0

        @Suppress("DEPRECATION")
        val currentRate = try { display.refreshRate } catch (e: Exception) { 0f }
        return DisplayDiagnosticsReport(
            displayName = try { display.name ?: "Built-in" } catch (e: Exception) { "Built-in" },
            displayId = display.displayId,
            stateName = stateName(display.state),
            rotationName = rotationName(display.rotation),
            currentRefreshRate = currentRate,
            peakRefreshRate = modes.maxOfOrNull { it.refreshRate } ?: currentRate,
            modes = modes,
            distinctRefreshRates = modes.map { it.refreshRate }.distinct().sorted(),
            hdr = hdr,
            isWideColorGamut = wideGamut,
            preferredColorSpaceName = preferredSpace?.name ?: "",
            preferredColorSpaceIsWideGamut = preferredSpace?.isWideGamut ?: false,
            hdrSdrRatio = hdrSdrRatio,
            hdrSdrRatioAvailable = hdrSdrAvailable,
            widthPx = metrics.widthPixels,
            heightPx = metrics.heightPixels,
            realWidthPx = realMetrics.widthPixels,
            realHeightPx = realMetrics.heightPixels,
            density = metrics.density,
            densityDpi = metrics.densityDpi,
            scaledDensity = metrics.scaledDensity,
            xDpi = metrics.xdpi,
            yDpi = metrics.ydpi,
            diagonalInches = diagonal,
            isHdrCapable = hdr != null && hdr.supportedFormats.isNotEmpty()
        )
    }
}
