package com.example.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.util.UUID

private val Context.pairDeckDataStore by preferencesDataStore(name = "pairdeck_device_identity")

class DeviceIdentityStore(private val appContext: Context) {

    private val deviceIdKey = stringPreferencesKey("stable_device_id")

    suspend fun getOrCreateDeviceId(): String {
        val existing = appContext.pairDeckDataStore.data.first()[deviceIdKey]
        if (!existing.isNullOrBlank()) {
            return existing
        }
        val generated = "dev_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        appContext.pairDeckDataStore.edit { prefs ->
            prefs[deviceIdKey] = generated
        }
        return generated
    }

    fun getDeviceDisplayName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val raw = when {
            model.isBlank() -> "Android Device"
            manufacturer.isBlank() -> model
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "${manufacturer.replaceFirstChar { it.uppercaseChar() }} $model"
        }
        return raw.take(80).ifBlank { "Android Device" }
    }

    fun getDeviceModelString(): String {
        val release = Build.VERSION.RELEASE.orEmpty().ifBlank { "Android" }
        return "${getDeviceDisplayName()} (Android $release)".take(80)
    }
}
