package com.notuapp.audio

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AppThemeId(val storageKey: String, val displayName: String, val subtitle: String) {
    MATERIAL_3_EXPRESSIVE(
        storageKey = "material_3_expressive",
        displayName = "Material 3 Expressive",
        subtitle = "Android 16 berry-plum & deep navy"
    ),
    MIDNIGHT_VIOLET_WAVE(
        storageKey = "midnight_violet_wave",
        displayName = "Midnight Violet Wave",
        subtitle = "Muted dusky indigo & waveform dock"
    ),
    SAMSUNG_ONE_UI_85(
        storageKey = "samsung_one_ui_85",
        displayName = "Samsung One UI 8.5",
        subtitle = "Pure AMOLED black & Samsung Blue"
    );

    companion object {
        fun fromKey(key: String?): AppThemeId {
            return entries.firstOrNull { it.storageKey == key } ?: MATERIAL_3_EXPRESSIVE
        }
    }
}

data class UserAppSettings(
    val theme: AppThemeId = AppThemeId.MATERIAL_3_EXPRESSIVE,
    val autoUsbDspClean: Boolean = true,
    val autoRestoreEveryday: Boolean = true,
    val preferOpus48k: Boolean = true,
    val gaplessPlayback: Boolean = true,
    val hardwareVolumeControl: Boolean = true,
    val bitPerfectOutput: Boolean = true,
    val startupVolumeCap: Int = 30
)

private val Context.notUappDataStore: DataStore<Preferences> by preferencesDataStore(name = "not_uapp_settings")

class AppPreferencesRepository(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.notUappDataStore)

    private object Keys {
        val THEME = stringPreferencesKey("app_theme")
        val AUTO_USB_DSP_CLEAN = booleanPreferencesKey("auto_usb_dsp_clean")
        val AUTO_RESTORE_EVERYDAY = booleanPreferencesKey("auto_restore_everyday")
        val PREFER_OPUS_48K = booleanPreferencesKey("prefer_opus_48k")
        val GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback")
        val HARDWARE_VOLUME = booleanPreferencesKey("hardware_volume_control")
        val BIT_PERFECT_OUTPUT = booleanPreferencesKey("bit_perfect_output")
        val STARTUP_VOL_CAP = intPreferencesKey("startup_volume_cap")
    }

    val settingsFlow: Flow<UserAppSettings> = dataStore.data.map { prefs ->
        UserAppSettings(
            theme = AppThemeId.fromKey(prefs[Keys.THEME]),
            autoUsbDspClean = prefs[Keys.AUTO_USB_DSP_CLEAN] ?: true,
            autoRestoreEveryday = prefs[Keys.AUTO_RESTORE_EVERYDAY] ?: true,
            preferOpus48k = prefs[Keys.PREFER_OPUS_48K] ?: true,
            gaplessPlayback = prefs[Keys.GAPLESS_PLAYBACK] ?: true,
            hardwareVolumeControl = prefs[Keys.HARDWARE_VOLUME] ?: true,
            bitPerfectOutput = prefs[Keys.BIT_PERFECT_OUTPUT] ?: true,
            startupVolumeCap = (prefs[Keys.STARTUP_VOL_CAP] ?: 30).coerceIn(5, 100)
        )
    }

    suspend fun setTheme(theme: AppThemeId) {
        dataStore.edit { it[Keys.THEME] = theme.storageKey }
    }

    suspend fun setAutoUsbDspClean(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_USB_DSP_CLEAN] = enabled }
    }

    suspend fun setAutoRestoreEveryday(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_RESTORE_EVERYDAY] = enabled }
    }

    suspend fun setPreferOpus48k(enabled: Boolean) {
        dataStore.edit { it[Keys.PREFER_OPUS_48K] = enabled }
    }

    suspend fun setGaplessPlayback(enabled: Boolean) {
        dataStore.edit { it[Keys.GAPLESS_PLAYBACK] = enabled }
    }

    suspend fun setHardwareVolumeControl(enabled: Boolean) {
        dataStore.edit { it[Keys.HARDWARE_VOLUME] = enabled }
    }

    suspend fun setBitPerfectOutput(enabled: Boolean) {
        dataStore.edit { it[Keys.BIT_PERFECT_OUTPUT] = enabled }
    }

    suspend fun setStartupVolumeCap(percent: Int) {
        dataStore.edit { it[Keys.STARTUP_VOL_CAP] = percent.coerceIn(5, 100) }
    }
}
