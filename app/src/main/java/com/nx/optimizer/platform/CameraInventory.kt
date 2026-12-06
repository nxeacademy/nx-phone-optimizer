package com.nx.optimizer.platform

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Size

/**
 * Camera2 inventory: one honest summary per camera id. Every characteristic
 * read is individually guarded — OEMs legitimately omit keys, and a missing
 * key must degrade that field to its "unknown" value, never crash the scan
 * or invent a spec.
 */
data class CameraSummary(
    val cameraId: String,
    val facing: String,
    /** Pixel-array megapixels (the sensor's full resolution, not a capture mode). */
    val megapixels: Double,
    val pixelArrayWidth: Int,
    val pixelArrayHeight: Int,
    /** Physical sensor width/height in mm; diagonal derived from them. */
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    val sensorDiagonalMm: Double,
    val sensorOrientationDeg: Int,
    val hasFlash: Boolean,
    /** True when the lens reports an optical-stabilization ON mode. */
    val hasOis: Boolean,
    val maxDigitalZoom: Float,
    /** Minimum focus distance in diopters; 0 == fixed focus. -1 == unreported. */
    val minFocusDistanceDiopters: Float,
    val hardwareLevel: String,
    /** Capability names (RAW, BURST_CAPTURE, …) the camera advertises. */
    val capabilities: List<String>,
    /** Largest JPEG output size the scaler advertises, in megapixels. */
    val maxJpegMegapixels: Double,
    /** Highest AE target FPS range upper bound across the advertised ranges. */
    val maxAeFps: Int
)

data class CameraInventoryReport(
    val cameras: List<CameraSummary>,
    val cameraCount: Int,
    val hasBackCamera: Boolean,
    val hasFrontCamera: Boolean,
    val bestMegapixels: Double,
    val anyOis: Boolean,
    val anyFlash: Boolean
)

object CameraInventory {

    fun facingName(facing: Int?): String = when (facing) {
        CameraCharacteristics.LENS_FACING_BACK -> "Back"
        CameraCharacteristics.LENS_FACING_FRONT -> "Front"
        CameraCharacteristics.LENS_FACING_EXTERNAL -> "External"
        else -> "Unknown"
    }

    fun hardwareLevelName(level: Int?): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "External"
        else -> "Unknown"
    }

    private fun capabilityName(cap: Int): String = when (cap) {
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> "Backward compatible"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW -> "RAW"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> "Burst capture"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> "Manual sensor"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> "Manual post-processing"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> "Read sensor settings"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> "Private reprocessing"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> "YUV reprocessing"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> "Depth output"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO -> "High-speed video"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> "Logical multi-camera"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME -> "Monochrome"
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_STREAM_USE_CASE -> "Stream use case"
        else -> "Capability $cap"
    }

    private fun summarize(manager: CameraManager, id: String): CameraSummary? {
        val ch = try { manager.getCameraCharacteristics(id) } catch (e: Exception) { return null }

        val pixelArray: Size? = try {
            ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        } catch (e: Exception) { null }
        val mp = if (pixelArray != null) {
            pixelArray.width.toLong() * pixelArray.height / 1_000_000.0
        } else -1.0

        val physical = try { ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) } catch (e: Exception) { null }
        val sensorW = physical?.width ?: -1f
        val sensorH = physical?.height ?: -1f
        val diagonal = if (sensorW > 0 && sensorH > 0) {
            kotlin.math.sqrt((sensorW * sensorW + sensorH * sensorH).toDouble())
        } else -1.0

        val oisModes = try {
            ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        } catch (e: Exception) { null }
        val hasOis = oisModes?.any {
            it == CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
        } ?: false

        val caps = try {
            ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        } catch (e: Exception) { null }
        val capNames = caps?.map { capabilityName(it) } ?: emptyList()

        var maxJpegMp = -1.0
        var maxFps = -1
        try {
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpegSizes = map?.getOutputSizes(android.graphics.ImageFormat.JPEG)
            if (jpegSizes != null) {
                maxJpegMp = jpegSizes.maxOfOrNull { it.width.toLong() * it.height }?.let { it / 1_000_000.0 } ?: -1.0
            }
        } catch (e: Exception) { /* scaler map absent on some virtual cameras */ }
        try {
            val ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            if (ranges != null) maxFps = ranges.maxOfOrNull { it.upper } ?: -1
        } catch (e: Exception) { /* leave -1 */ }

        return CameraSummary(
            cameraId = id,
            facing = facingName(try { ch.get(CameraCharacteristics.LENS_FACING) } catch (e: Exception) { null }),
            megapixels = mp,
            pixelArrayWidth = pixelArray?.width ?: -1,
            pixelArrayHeight = pixelArray?.height ?: -1,
            sensorWidthMm = sensorW,
            sensorHeightMm = sensorH,
            sensorDiagonalMm = diagonal,
            sensorOrientationDeg = try {
                ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: -1
            } catch (e: Exception) { -1 },
            hasFlash = try {
                ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: false
            } catch (e: Exception) { false },
            hasOis = hasOis,
            maxDigitalZoom = try {
                ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: -1f
            } catch (e: Exception) { -1f },
            minFocusDistanceDiopters = try {
                ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: -1f
            } catch (e: Exception) { -1f },
            hardwareLevel = hardwareLevelName(
                try { ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) } catch (e: Exception) { null }
            ),
            capabilities = capNames,
            maxJpegMegapixels = maxJpegMp,
            maxAeFps = maxFps
        )
    }

    fun inventory(context: Context): CameraInventoryReport {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return CameraInventoryReport(emptyList(), 0, false, false, -1.0, false, false)
        val ids = try { manager.cameraIdList.toList() } catch (e: Exception) { emptyList() }
        val cameras = ids.mapNotNull { summarize(manager, it) }
        return CameraInventoryReport(
            cameras = cameras,
            cameraCount = cameras.size,
            hasBackCamera = cameras.any { it.facing == "Back" },
            hasFrontCamera = cameras.any { it.facing == "Front" },
            bestMegapixels = cameras.maxOfOrNull { it.megapixels } ?: -1.0,
            anyOis = cameras.any { it.hasOis },
            anyFlash = cameras.any { it.hasFlash }
        )
    }
}
