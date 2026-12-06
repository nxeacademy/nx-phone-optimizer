package com.nx.optimizer.platform

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** One output device as reported by AudioManager.getDevices(GET_DEVICES_OUTPUTS). */
data class AudioOutputDevice(
    val id: Int,
    val type: Int,
    val typeName: String,
    val productName: String,
    /** Highest sample rate the device advertises; -1 when it publishes none. */
    val maxSampleRate: Int,
    /** Largest channel count across its channel masks' popcounts is not exposed;
     *  this is the widest channel-count array entry the device publishes. */
    val maxChannels: Int,
    val encodingCount: Int
)

data class AudioDiagnosticsReport(
    val outputs: List<AudioOutputDevice>,
    val outputCount: Int,
    /** Count of devices per type name, e.g. {"Built-in speaker": 1, "Bluetooth A2DP": 1}. */
    val countByType: Map<String, Int>,
    val hasBuiltInSpeaker: Boolean,
    val hasBuiltInEarpiece: Boolean,
    val hasWiredHeadset: Boolean,
    val hasWiredHeadphones: Boolean,
    val hasBluetoothOutput: Boolean,
    val hasUsbOutput: Boolean,
    val hasHdmiOutput: Boolean,
    /** AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE — native output sample rate, Hz. */
    val outputSampleRateHz: Int,
    /** AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER — native buffer size, frames. */
    val outputFramesPerBuffer: Int,
    /** Estimated native buffer latency at the native rate, ms; -1 when inputs unknown. */
    val nativeBufferLatencyMs: Double,
    val modeName: String,
    val isSpeakerphoneOn: Boolean,
    val isBluetoothScoOn: Boolean,
    val musicVolume: Int,
    val musicMaxVolume: Int,
    val musicVolumePct: Int
)

object AudioDiagnostics {

    fun deviceTypeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Built-in earpiece"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Built-in speaker"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line analog"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line digital"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB device"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB accessory"
        AudioDeviceInfo.TYPE_DOCK -> "Dock"
        AudioDeviceInfo.TYPE_FM -> "FM"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Built-in mic"
        AudioDeviceInfo.TYPE_TELEPHONY -> "Telephony"
        AudioDeviceInfo.TYPE_AUX_LINE -> "Aux line"
        AudioDeviceInfo.TYPE_IP -> "IP"
        AudioDeviceInfo.TYPE_BUS -> "Bus"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
        AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing aid"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "Built-in speaker (safe)"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "Remote submix"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE headset"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE speaker"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI eARC"
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth LE broadcast"
        else -> "Type $type"
    }

    fun modeName(mode: Int): String = when (mode) {
        AudioManager.MODE_NORMAL -> "Normal"
        AudioManager.MODE_RINGTONE -> "Ringtone"
        AudioManager.MODE_IN_CALL -> "In call"
        AudioManager.MODE_IN_COMMUNICATION -> "In communication"
        AudioManager.MODE_CALL_SCREENING -> "Call screening"
        AudioManager.MODE_CALL_REDIRECT -> "Call redirect"
        AudioManager.MODE_COMMUNICATION_REDIRECT -> "Communication redirect"
        else -> "Mode $mode"
    }

    private fun toDevice(d: AudioDeviceInfo): AudioOutputDevice = AudioOutputDevice(
        id = d.id,
        type = d.type,
        typeName = deviceTypeName(d.type),
        productName = try { d.productName?.toString() ?: "" } catch (e: Exception) { "" },
        maxSampleRate = try { d.sampleRates.maxOrNull() ?: -1 } catch (e: Exception) { -1 },
        maxChannels = try { d.channelCounts.maxOrNull() ?: -1 } catch (e: Exception) { -1 },
        encodingCount = try { d.encodings.size } catch (e: Exception) { 0 }
    )

    fun diagnose(context: Context): AudioDiagnosticsReport? {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null

        val devices: List<AudioDeviceInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }
            catch (e: Exception) { emptyList() }
        } else emptyList()
        val outputs = devices.filter { it.isSink }.map { toDevice(it) }
        val types = outputs.map { it.type }.toSet()

        val sampleRate = try {
            am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: -1
        } catch (e: Exception) { -1 }
        val framesPerBuffer = try {
            am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: -1
        } catch (e: Exception) { -1 }
        val latency = if (sampleRate > 0 && framesPerBuffer > 0) {
            framesPerBuffer * 1000.0 / sampleRate
        } else -1.0

        val musicVol = try { am.getStreamVolume(AudioManager.STREAM_MUSIC) } catch (e: Exception) { -1 }
        val musicMax = try { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } catch (e: Exception) { -1 }

        @Suppress("DEPRECATION")
        val speakerOn = try { am.isSpeakerphoneOn } catch (e: Exception) { false }
        val scoOn = try { am.isBluetoothScoOn } catch (e: Exception) { false }

        return AudioDiagnosticsReport(
            outputs = outputs,
            outputCount = outputs.size,
            countByType = outputs.groupingBy { it.typeName }.eachCount(),
            hasBuiltInSpeaker = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER in types ||
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE in types,
            hasBuiltInEarpiece = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE in types,
            hasWiredHeadset = AudioDeviceInfo.TYPE_WIRED_HEADSET in types,
            hasWiredHeadphones = AudioDeviceInfo.TYPE_WIRED_HEADPHONES in types,
            hasBluetoothOutput = types.any {
                it == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it == AudioDeviceInfo.TYPE_BLE_HEADSET || it == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                    it == AudioDeviceInfo.TYPE_BLE_BROADCAST
            },
            hasUsbOutput = types.any {
                it == AudioDeviceInfo.TYPE_USB_DEVICE || it == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
                    it == AudioDeviceInfo.TYPE_USB_HEADSET
            },
            hasHdmiOutput = types.any {
                it == AudioDeviceInfo.TYPE_HDMI || it == AudioDeviceInfo.TYPE_HDMI_ARC ||
                    it == AudioDeviceInfo.TYPE_HDMI_EARC
            },
            outputSampleRateHz = sampleRate,
            outputFramesPerBuffer = framesPerBuffer,
            nativeBufferLatencyMs = latency,
            modeName = modeName(try { am.mode } catch (e: Exception) { Int.MIN_VALUE }),
            isSpeakerphoneOn = speakerOn,
            isBluetoothScoOn = scoOn,
            musicVolume = musicVol,
            musicMaxVolume = musicMax,
            musicVolumePct = if (musicVol >= 0 && musicMax > 0) musicVol * 100 / musicMax else -1
        )
    }

    /** Output devices only, without the rest of the report — for lightweight callers. */
    fun outputs(context: Context): List<AudioOutputDevice> = diagnose(context)?.outputs ?: emptyList()
}
