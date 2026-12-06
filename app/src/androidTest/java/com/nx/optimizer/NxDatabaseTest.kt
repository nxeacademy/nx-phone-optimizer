package com.nx.optimizer

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.NxDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NxDatabaseTest {
    private lateinit var db: NxDatabase
    @Before fun create() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, NxDatabase::class.java).build()
    }
    @After fun close() = db.close()
    @Test fun metricInsertAndRead() = runBlocking {
        db.metricDao().insertMetric(DeviceMetricEntity(timestamp = 1L, cpuPct = 10.0, ramUsedPct = 50.0,
            storageUsedPct = 40.0, batteryPct = 80, batteryTempC = 30.0, thermalStatus = 0, healthScore = 95, charging = 1))
        val rows = db.metricDao().recent(10).first()
        assertEquals(1, rows.size)
        assertEquals(95, rows[0].healthScore)
        assertEquals(1, rows[0].charging)
    }
}
