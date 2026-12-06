package com.nx.optimizer.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore by preferencesDataStore(name = "nx_settings")

object Prefs {
    val DARK_THEME = booleanPreferencesKey("dark_theme")
    val ACCENT = stringPreferencesKey("accent")
    val MONITOR_INTERVAL_SEC = intPreferencesKey("monitor_interval_sec")
    val NOTIFICATIONS = booleanPreferencesKey("notifications")
    val HAPTICS = booleanPreferencesKey("haptics")
    fun darkTheme(context: Context): Flow<Boolean> = context.dataStore.data.map { it[DARK_THEME] ?: true }
    suspend fun setDarkTheme(context: Context, v: Boolean) = context.dataStore.edit { it[DARK_THEME] = v }
    suspend fun setAccent(context: Context, v: String) = context.dataStore.edit { it[ACCENT] = v }
    suspend fun setNotifications(context: Context, v: Boolean) = context.dataStore.edit { it[NOTIFICATIONS] = v }
}
