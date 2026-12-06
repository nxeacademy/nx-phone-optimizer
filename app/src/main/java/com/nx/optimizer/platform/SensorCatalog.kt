package com.nx.optimizer.platform

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build

/** Functional grouping used by the Device screen's sensor section. */
enum class SensorCategory { MOTION, POSITION, ENVIRONMENT, HEALTH, OTHER }

/** Immutable summary of one physical/virtual sensor as reported by SensorManager. */
data class SensorInfo(
    val name: String,
    val vendor: String,
    val type: Int,
    val typeName: String,
    val category: SensorCategory,
    val version: Int,
    /** Quoted current draw in mA — the sensor's own datasheet figure, not a live measurement. */
    val powerMa: Float,
    val maximumRange: Float,
    val resolution: Float,
    val minDelayUs: Int,
    val maxDelayUs: Int,
    val fifoReservedEventCount: Int,
    val fifoMaxEventCount: Int,
    val isWakeUp: Boolean,
    val isDynamic: Boolean,
    val isAdditionalInfoSupported: Boolean
)

data class SensorCatalogReport(
    val sensors: List<SensorInfo>,
    val totalCount: Int,
    val byCategory: Map<SensorCategory, Int>,
    /** Standard sensor type name -> whether a default sensor of that type exists. */
    val defaultPresence: Map<String, Boolean>,
    val wakeUpCount: Int,
    val totalQuotedPowerMa: Float
)

object SensorCatalog {

    /** Standard types whose presence/absence is worth surfacing even when absent. */
    private val standardTypes: List<Pair<Int, String>> = listOf(
        Sensor.TYPE_ACCELEROMETER to "Accelerometer",
        Sensor.TYPE_GYROSCOPE to "Gyroscope",
        Sensor.TYPE_MAGNETIC_FIELD to "Magnetometer",
        Sensor.TYPE_PROXIMITY to "Proximity",
        Sensor.TYPE_LIGHT to "Ambient light",
        Sensor.TYPE_PRESSURE to "Barometer",
        Sensor.TYPE_RELATIVE_HUMIDITY to "Humidity",
        Sensor.TYPE_AMBIENT_TEMPERATURE to "Ambient temperature",
        Sensor.TYPE_STEP_COUNTER to "Step counter",
        Sensor.TYPE_STEP_DETECTOR to "Step detector",
        Sensor.TYPE_HEART_RATE to "Heart rate",
        Sensor.TYPE_GRAVITY to "Gravity",
        Sensor.TYPE_LINEAR_ACCELERATION to "Linear acceleration",
        Sensor.TYPE_ROTATION_VECTOR to "Rotation vector",
        Sensor.TYPE_SIGNIFICANT_MOTION to "Significant motion"
    )

    fun categoryOf(type: Int): SensorCategory = when (type) {
        Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION,
        Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED,
        Sensor.TYPE_SIGNIFICANT_MOTION, Sensor.TYPE_STEP_DETECTOR, Sensor.TYPE_STEP_COUNTER,
        Sensor.TYPE_ACCELEROMETER_UNCALIBRATED -> SensorCategory.MOTION
        Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED,
        Sensor.TYPE_ORIENTATION, Sensor.TYPE_PROXIMITY, Sensor.TYPE_ROTATION_VECTOR,
        Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR,
        Sensor.TYPE_POSE_6DOF, Sensor.TYPE_STATIONARY_DETECT, Sensor.TYPE_MOTION_DETECT,
        Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT -> SensorCategory.POSITION
        Sensor.TYPE_AMBIENT_TEMPERATURE, Sensor.TYPE_TEMPERATURE, Sensor.TYPE_LIGHT,
        Sensor.TYPE_PRESSURE, Sensor.TYPE_RELATIVE_HUMIDITY -> SensorCategory.ENVIRONMENT
        Sensor.TYPE_HEART_RATE, Sensor.TYPE_HEART_BEAT -> SensorCategory.HEALTH
        else -> SensorCategory.OTHER
    }

    private fun toInfo(s: Sensor): SensorInfo {
        val typeName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            try { s.stringType ?: s.type.toString() } catch (e: Exception) { s.type.toString() }
        } else s.type.toString()
        return SensorInfo(
            name = s.name ?: "Unknown",
            vendor = s.vendor ?: "Unknown",
            type = s.type,
            typeName = typeName,
            category = categoryOf(s.type),
            version = s.version,
            powerMa = s.power,
            maximumRange = s.maximumRange,
            resolution = s.resolution,
            minDelayUs = s.minDelay,
            maxDelayUs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) s.maxDelay else -1,
            fifoReservedEventCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) s.fifoReservedEventCount else -1,
            fifoMaxEventCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) s.fifoMaxEventCount else -1,
            isWakeUp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && s.isWakeUpSensor,
            isDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && s.isDynamicSensor,
            isAdditionalInfoSupported =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && s.isAdditionalInfoSupported
        )
    }

    /** Full enumeration of every sensor the HAL exposes (TYPE_ALL), sorted for stable UI. */
    fun enumerate(context: Context): List<SensorInfo> {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return emptyList()
        val all = try { sm.getSensorList(Sensor.TYPE_ALL) } catch (e: Exception) { emptyList() }
        return all.map { toInfo(it) }
            .sortedWith(compareBy({ it.category.ordinal }, { it.typeName }, { it.name }))
    }

    /** Presence map for the standard types, via getDefaultSensor (null == not present). */
    fun defaultPresence(context: Context): Map<String, Boolean> {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return standardTypes.associate { it.second to false }
        return standardTypes.associate { (type, label) ->
            label to (try { sm.getDefaultSensor(type) != null } catch (e: Exception) { false })
        }
    }

    fun catalog(context: Context): SensorCatalogReport {
        val sensors = enumerate(context)
        return SensorCatalogReport(
            sensors = sensors,
            totalCount = sensors.size,
            byCategory = sensors.groupingBy { it.category }.eachCount(),
            defaultPresence = defaultPresence(context),
            wakeUpCount = sensors.count { it.isWakeUp },
            totalQuotedPowerMa = sensors.fold(0f) { acc, s -> acc + s.powerMa }
        )
    }

    /** Sensors of one category only — e.g. everything the step/tilt features could use. */
    fun byCategory(context: Context, category: SensorCategory): List<SensorInfo> =
        enumerate(context).filter { it.category == category }
}
