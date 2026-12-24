package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import com.example.core.online.OnlineTrustStore
import com.example.core.platform.AndroidDiscoveryAdapter
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.ogPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "og_share_prefs")

data class OgPreferences(
    val deviceId: String = "",
    val deviceName: String = "",
    val themeMode: ThemeMode = ThemeMode.DARK_AMOLED,
    val accentPreset: AccentPreset = AccentPreset.ELECTRIC_BLUE,
    val highContrast: Boolean = false,
    val reducedMotion: Boolean = false,
    val floatingIslands: Boolean = false,
    val requireApproval: Boolean = true,
    val visibleOnLan: Boolean = true,
    val chunkSizeBytes: Long = 1024L * 1024L,
    val maxHyperFlowStreams: Int = 4,
    val onlineEnabled: Boolean = false,
    val onlineServerUrl: String = "",
    val onlineRelayUrl: String = "",
    val allowRelayFallback: Boolean = false
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_PRESET = stringPreferencesKey("accent_preset")
        val HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val FLOATING_ISLANDS = booleanPreferencesKey("floating_islands")
        val REQUIRE_APPROVAL = booleanPreferencesKey("require_approval")
        val VISIBLE_ON_LAN = booleanPreferencesKey("visible_on_lan")
        val CHUNK_SIZE_BYTES = longPreferencesKey("chunk_size_bytes")
        val MAX_STREAMS = intPreferencesKey("max_hyperflow_streams")
        val ONLINE_ENABLED = booleanPreferencesKey("online_enabled")
        val ONLINE_SERVER_URL = stringPreferencesKey("online_server_url")
        val ONLINE_RELAY_URL = stringPreferencesKey("online_relay_url")
        val ALLOW_RELAY = booleanPreferencesKey("allow_relay_fallback")
        val ONLINE_TRUSTED = stringSetPreferencesKey("online_trusted_ids")
    }

    val preferences: Flow<OgPreferences> = context.ogPrefsDataStore.data.map { prefs ->
        val mode = runCatching {
            ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK_AMOLED.name)
        }.getOrDefault(ThemeMode.DARK_AMOLED)
        val accent = runCatching {
            AccentPreset.valueOf(prefs[Keys.ACCENT_PRESET] ?: AccentPreset.ELECTRIC_BLUE.name)
        }.getOrDefault(AccentPreset.ELECTRIC_BLUE)

        OgPreferences(
            deviceId = prefs[Keys.DEVICE_ID].orEmpty(),
            deviceName = prefs[Keys.DEVICE_NAME]
                ?.ifBlank { AndroidDiscoveryAdapter.defaultDeviceDisplayName() }
                ?: AndroidDiscoveryAdapter.defaultDeviceDisplayName(),
            themeMode = mode,
            accentPreset = accent,
            highContrast = prefs[Keys.HIGH_CONTRAST] ?: false,
            reducedMotion = prefs[Keys.REDUCED_MOTION] ?: false,
            floatingIslands = prefs[Keys.FLOATING_ISLANDS] ?: false,
            requireApproval = prefs[Keys.REQUIRE_APPROVAL] ?: true,
            visibleOnLan = prefs[Keys.VISIBLE_ON_LAN] ?: true,
            chunkSizeBytes = prefs[Keys.CHUNK_SIZE_BYTES] ?: (1024L * 1024L),
            maxHyperFlowStreams = (prefs[Keys.MAX_STREAMS] ?: 4).coerceIn(1, 16),
            onlineEnabled = prefs[Keys.ONLINE_ENABLED] ?: false,
            onlineServerUrl = prefs[Keys.ONLINE_SERVER_URL] ?: BuildConfig.ONLINE_SERVER_URL,
            onlineRelayUrl = prefs[Keys.ONLINE_RELAY_URL].orEmpty(),
            // Until the user decides, relay fallback comes with online mode; many networks need it.
            allowRelayFallback = prefs[Keys.ALLOW_RELAY] ?: prefs[Keys.ONLINE_ENABLED] ?: false
        )
    }

    suspend fun ensureDeviceIdentity() {
        context.ogPrefsDataStore.edit { prefs ->
            if (prefs[Keys.DEVICE_ID].isNullOrBlank()) {
                prefs[Keys.DEVICE_ID] = UUID.randomUUID().toString()
            }
            if (prefs[Keys.DEVICE_NAME].isNullOrBlank()) {
                prefs[Keys.DEVICE_NAME] = AndroidDiscoveryAdapter.defaultDeviceDisplayName()
            }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.ogPrefsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAccentPreset(preset: AccentPreset) {
        context.ogPrefsDataStore.edit { it[Keys.ACCENT_PRESET] = preset.name }
    }

    suspend fun setHighContrast(enabled: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.HIGH_CONTRAST] = enabled }
    }

    suspend fun setReducedMotion(enabled: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.REDUCED_MOTION] = enabled }
    }

    suspend fun setFloatingIslands(enabled: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.FLOATING_ISLANDS] = enabled }
    }

    suspend fun setRequireApproval(enabled: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.REQUIRE_APPROVAL] = enabled }
    }

    suspend fun setVisibleOnLan(enabled: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.VISIBLE_ON_LAN] = enabled }
    }

    suspend fun setChunkSizeBytes(sizeBytes: Long) {
        context.ogPrefsDataStore.edit { it[Keys.CHUNK_SIZE_BYTES] = sizeBytes }
    }

    suspend fun setMaxHyperFlowStreams(streams: Int) {
        context.ogPrefsDataStore.edit { it[Keys.MAX_STREAMS] = streams.coerceIn(1, 16) }
    }

    suspend fun setOnlineEnabled(enabled: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.ONLINE_ENABLED] = enabled }
    }

    suspend fun setOnlineServerUrl(url: String) {
        context.ogPrefsDataStore.edit { it[Keys.ONLINE_SERVER_URL] = url }
    }

    suspend fun setOnlineRelayUrl(url: String) {
        context.ogPrefsDataStore.edit { it[Keys.ONLINE_RELAY_URL] = url }
    }

    suspend fun setAllowRelayFallback(allowed: Boolean) {
        context.ogPrefsDataStore.edit { it[Keys.ALLOW_RELAY] = allowed }
    }

    /** Devices whose identity the user verified and saved for online sessions. */
    val onlineTrustStore = object : OnlineTrustStore {
        override suspend fun load(): Set<String> = context.ogPrefsDataStore.data.first()[Keys.ONLINE_TRUSTED].orEmpty()

        override suspend fun save(deviceIds: Set<String>) {
            context.ogPrefsDataStore.edit { it[Keys.ONLINE_TRUSTED] = deviceIds }
        }
    }

    suspend fun setDeviceName(name: String) {
        val clean = name.trim().take(32)
        if (clean.isNotEmpty()) {
            context.ogPrefsDataStore.edit { it[Keys.DEVICE_NAME] = clean }
        }
    }
}
