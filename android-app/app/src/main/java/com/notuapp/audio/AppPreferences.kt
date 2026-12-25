package com.notuapp.audio

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.Locale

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
    val startupVolumeCap: Int = 30,
    val fullscreenImmersiveMode: Boolean = true,
    val autoReleaseDacOnFocusLoss: Boolean = true,
    val autoReleaseOnPause: Boolean = true,
    val usbDacPresetKey: String = "OFF_BIT_PERFECT",
    val usbDacCustomBands: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val speakerPresetKey: String = "BASS_PLUS",
    val speakerCustomBands: List<Float> = listOf(4.5f, 2.5f, 0f, 0.5f, 1.0f),
    val lastNonOffUsbPresetKey: String = "HARMAN"
)

private val Context.notUappDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "not_uapp_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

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
        val FULLSCREEN_IMMERSIVE = booleanPreferencesKey("fullscreen_immersive_mode")
        val AUTO_RELEASE_FOCUS = booleanPreferencesKey("auto_release_dac_on_focus_loss")
        val AUTO_RELEASE_PAUSE = booleanPreferencesKey("auto_release_on_pause")
        val USB_DAC_PRESET = stringPreferencesKey("usb_dac_preset")
        val USB_DAC_CUSTOM_BANDS = stringPreferencesKey("usb_dac_custom_bands")
        val SPEAKER_PRESET = stringPreferencesKey("speaker_preset")
        val SPEAKER_CUSTOM_BANDS = stringPreferencesKey("speaker_custom_bands")
        val LAST_NON_OFF_USB_PRESET = stringPreferencesKey("last_non_off_usb_preset")
    }

    val settingsFlow: Flow<UserAppSettings> = dataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
        val bitPerfect = prefs[Keys.BIT_PERFECT_OUTPUT] ?: true
        val rawUsbPreset = prefs[Keys.USB_DAC_PRESET] ?: if (bitPerfect) "OFF_BIT_PERFECT" else "HARMAN"
        val effectiveBitPerfect = bitPerfect && rawUsbPreset == "OFF_BIT_PERFECT"
        UserAppSettings(
            theme = AppThemeId.fromKey(prefs[Keys.THEME]),
            autoUsbDspClean = prefs[Keys.AUTO_USB_DSP_CLEAN] ?: true,
            autoRestoreEveryday = prefs[Keys.AUTO_RESTORE_EVERYDAY] ?: true,
            preferOpus48k = prefs[Keys.PREFER_OPUS_48K] ?: true,
            gaplessPlayback = prefs[Keys.GAPLESS_PLAYBACK] ?: true,
            hardwareVolumeControl = prefs[Keys.HARDWARE_VOLUME] ?: true,
            bitPerfectOutput = effectiveBitPerfect,
            startupVolumeCap = (prefs[Keys.STARTUP_VOL_CAP] ?: 30).coerceIn(5, 100),
            fullscreenImmersiveMode = prefs[Keys.FULLSCREEN_IMMERSIVE] ?: true,
            autoReleaseDacOnFocusLoss = prefs[Keys.AUTO_RELEASE_FOCUS] ?: true,
            autoReleaseOnPause = prefs[Keys.AUTO_RELEASE_PAUSE] ?: true,
            usbDacPresetKey = if (effectiveBitPerfect) "OFF_BIT_PERFECT" else rawUsbPreset,
            usbDacCustomBands = parseBands(prefs[Keys.USB_DAC_CUSTOM_BANDS], listOf(0f, 0f, 0f, 0f, 0f)),
            speakerPresetKey = prefs[Keys.SPEAKER_PRESET] ?: "BASS_PLUS",
            speakerCustomBands = parseBands(prefs[Keys.SPEAKER_CUSTOM_BANDS], listOf(4.5f, 2.5f, 0f, 0.5f, 1.0f)),
            lastNonOffUsbPresetKey = prefs[Keys.LAST_NON_OFF_USB_PRESET] ?: "HARMAN"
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

    suspend fun setBitPerfectAndUsbPreset(
        bitPerfect: Boolean,
        usbPresetKey: String,
        lastNonOffKey: String? = null
    ) {
        dataStore.edit {
            it[Keys.BIT_PERFECT_OUTPUT] = bitPerfect
            it[Keys.USB_DAC_PRESET] = usbPresetKey
            if (lastNonOffKey != null) {
                it[Keys.LAST_NON_OFF_USB_PRESET] = lastNonOffKey
            }
        }
    }

    suspend fun setUsbCustomBands(bands: List<Float>) {
        dataStore.edit {
            it[Keys.USB_DAC_CUSTOM_BANDS] = serializeBands(bands)
            it[Keys.USB_DAC_PRESET] = "CUSTOM"
            it[Keys.LAST_NON_OFF_USB_PRESET] = "CUSTOM"
            it[Keys.BIT_PERFECT_OUTPUT] = false
        }
    }

    suspend fun setSpeakerPreset(presetKey: String) {
        dataStore.edit { it[Keys.SPEAKER_PRESET] = presetKey }
    }

    suspend fun setSpeakerCustomBands(bands: List<Float>) {
        dataStore.edit {
            it[Keys.SPEAKER_CUSTOM_BANDS] = serializeBands(bands)
            it[Keys.SPEAKER_PRESET] = "CUSTOM"
        }
    }

    suspend fun setStartupVolumeCap(percent: Int) {
        dataStore.edit { it[Keys.STARTUP_VOL_CAP] = percent.coerceIn(5, 100) }
    }

    suspend fun setFullscreenImmersiveMode(enabled: Boolean) {
        dataStore.edit { it[Keys.FULLSCREEN_IMMERSIVE] = enabled }
    }

    suspend fun setAutoReleaseDacOnFocusLoss(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_RELEASE_FOCUS] = enabled }
    }

    suspend fun setAutoReleaseOnPause(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_RELEASE_PAUSE] = enabled }
    }

    companion object {
        fun serializeBands(bands: List<Float>): String =
            bands.take(5).joinToString(",") { String.format(Locale.US, "%.1f", it.coerceIn(-6f, 6f)) }

        fun parseBands(raw: String?, fallback: List<Float>): List<Float> {
            if (raw.isNullOrBlank()) return fallback
            val parsed = raw.split(',').mapNotNull { it.trim().toFloatOrNull()?.coerceIn(-6f, 6f) }
            return if (parsed.size == 5) parsed else fallback
        }
    }
}
