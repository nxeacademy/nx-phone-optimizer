package com.nx.optimizer

import android.app.Application
import com.nx.optimizer.data.NxRepository
import com.nx.optimizer.data.dataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class NXOptimizerApp : Application() {
    lateinit var repository: NxRepository
    override fun onCreate() {
        super.onCreate(); repository = NxRepository.get(this)
        // Periodic battery/thermal warnings (15-min WorkManager minimum, honest system limits).
        com.nx.optimizer.services.monitoring.WarningWorker.schedule(this)
        com.nx.optimizer.services.monitoring.RetentionWorker.schedule(this)
        // Restore the user's background-monitoring choice after process death/reboot:
        // if the Settings toggle is on, the foreground service runs; if off, it never starts.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            val on = try {
                dataStore.data.first()[androidx.datastore.preferences.core.booleanPreferencesKey("bg_monitoring")] ?: false
            } catch (e: Exception) { false }
            if (on) com.nx.optimizer.services.monitoring.MonitoringService.start(this@NXOptimizerApp)
        }
    }
}
