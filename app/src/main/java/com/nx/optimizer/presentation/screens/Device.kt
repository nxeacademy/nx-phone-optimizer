package com.nx.optimizer.presentation.screens

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.Prefs
import com.nx.optimizer.data.dataStore
import androidx.datastore.preferences.core.edit
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.theme.NxAmber
import com.nx.optimizer.presentation.theme.NxCyan
import com.nx.optimizer.presentation.theme.NxGreen
import com.nx.optimizer.presentation.theme.NxMuted
import com.nx.optimizer.presentation.theme.NxRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DeviceInfoScreen() {
    val ctx = LocalContext.current
    val ram = remember { DeviceMetrics.ram(ctx) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Device Information")
        NxCard {
            MetricRow("Manufacturer", Build.MANUFACTURER); MetricRow("Model", Build.MODEL)
            MetricRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            MetricRow("CPU cores", Runtime.getRuntime().availableProcessors().toString())
            MetricRow("Supported ABIs", Build.SUPPORTED_ABIS.joinToString())
            MetricRow("RAM total", Compat.formatBytes(ram.total))
            MetricRow("Display", "${ctx.resources.displayMetrics.widthPixels} × ${ctx.resources.displayMetrics.heightPixels} @ ${ctx.resources.displayMetrics.densityDpi} dpi")
            MetricRow("App version", "1.0.0 (com.nx.optimizer)")
            MetricRow("Native engine", if (NativeBridge.available) NativeBridge.engineVersion() else "Unavailable")
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
            val sensors = remember { sm.getSensorList(android.hardware.Sensor.TYPE_ALL) }
            MetricRow("Sensors detected", sensors.size.toString())
            Text(sensors.take(12).joinToString { it.name }, style = MaterialTheme.typography.bodySmall, color = NxMuted)
            var gpu by remember { mutableStateOf<Pair<String, String>?>(null) }
            LaunchedEffect(Unit) { gpu = withContext(Dispatchers.IO) { com.nx.optimizer.platform.GlInfo.query() } }
            MetricRow("GPU renderer", gpu?.first ?: "Querying / N/A")
            MetricRow("GPU vendor", gpu?.second?.ifBlank { "N/A" } ?: "N/A")
        }
    }
}

