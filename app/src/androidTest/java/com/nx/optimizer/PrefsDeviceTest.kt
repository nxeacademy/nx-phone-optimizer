package com.nx.optimizer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nx.optimizer.data.Prefs
import com.nx.optimizer.data.dataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device DataStore round-trip test against the real `nx_settings` store
 * (data/Prefs.kt). Prefs exposes a `darkTheme` Flow and suspend setters; the
 * accent has no Flow getter in Prefs, so it is read back through the same
 * `Context.dataStore` extension and the public `Prefs.ACCENT` key — exactly
 * what the app itself persists. Defaults (accent "Cyan", dark theme true)
 * are restored in a finally block so other tests see a clean store.
 */
@RunWith(AndroidJUnit4::class)
class PrefsDeviceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private suspend fun accent(): String =
        context.dataStore.data.map { it[Prefs.ACCENT] ?: "Cyan" }.first()

    @Test fun accentAndDarkThemeRoundTrip() = runBlocking {
        try {
            Prefs.setAccent(context, "Green")
            assertEquals("Green", accent())

            Prefs.setDarkTheme(context, false)
            assertEquals(false, Prefs.darkTheme(context).first())
        } finally {
            // Restore the app defaults whatever the assertions did.
            Prefs.setAccent(context, "Cyan")
            Prefs.setDarkTheme(context, true)
        }
        assertEquals("Cyan", accent())
        assertEquals(true, Prefs.darkTheme(context).first())
    }
}
