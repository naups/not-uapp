package com.notuapp.audio

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.util.Log

data class SamsungDspSnapshot(
    val adaptSoundEnabled: Boolean = false,
    val adaptPresetName: String = "Off (USB Clean)",
    val equalizerPresetIndex: Int = 0,
    val equalizerPresetLabel: String = "Balanced",
    val volumeNormalizationEnabled: Boolean = false,
    val audioPath: Int = -1,
    val providerReachable: Boolean = false
)

object SamsungDspController {
    private const val TAG = "NotUappDsp"
    private val SA_URI: Uri by lazy { Uri.parse("content://com.sec.android.app.soundalive.compatibility.SAContentProvider") }
    private val ADAPT_URI: Uri by lazy { Uri.parse("content://com.sec.hearingadjust.compatibility.AdaptSoundProvider") }
    private val RETRY_DELAYS_MS = longArrayOf(250L, 500L, 1000L, 1000L, 1000L)

    @Volatile
    var exclusiveActive: Boolean = false

    fun queryColumn(ctx: Context, uri: Uri, col: String): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(col), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "query($col) failed: ${e.message}")
            null
        }
    }

    fun presetLabelForIndex(index: Int): String = when (index) {
        0 -> "Balanced"
        1 -> "Bass Boost"
        2 -> "Smooth"
        3 -> "Dynamic"
        4 -> "Clear (Vocal)"
        5 -> "Custom"
        else -> "Preset #$index"
    }

    fun readAudioPath(ctx: Context): Int {
        return runCatching {
            Settings.System.getInt(ctx.contentResolver, "SOUNDALIVE_AUDIO_PATH", -1)
        }.getOrDefault(-1)
    }

    fun readSnapshot(ctx: Context): SamsungDspSnapshot {
        val adapt = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_SWITCH")
        val presetName = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_PRESET_NAME")
        val eq = queryColumn(ctx, SA_URI, "EQUALIZER_PRESET_INDEX")
        val volNorm = queryColumn(ctx, SA_URI, "VOLUME_NORMALIZATION_EFFECT")
        val audioPath = readAudioPath(ctx)
        val eqIdx = eq?.toIntOrNull() ?: 0
        val reachable = adapt != null || eq != null || volNorm != null
        return SamsungDspSnapshot(
            adaptSoundEnabled = adapt == "true",
            adaptPresetName = presetName ?: if (adapt == "true") "Under 30 years old" else "Off (no boost)",
            equalizerPresetIndex = eqIdx,
            equalizerPresetLabel = presetLabelForIndex(eqIdx),
            volumeNormalizationEnabled = volNorm == "1",
            audioPath = audioPath,
            providerReachable = reachable
        )
    }

    fun setEqualizerPreset(ctx: Context, audioPath: Int, presetIndex: Int): Boolean {
        val saValues = ContentValues().apply {
            put("AUDIO_PATH", audioPath)
            put("EQUALIZER_PRESET_INDEX", presetIndex)
        }
        return insertWithRetry(ctx, SA_URI, saValues, null, null, null)
    }

    @Synchronized
    private fun insertWithRetry(
        ctx: Context,
        uri: Uri,
        values: ContentValues,
        verifyUri: Uri?,
        verifyCol: String?,
        expectedValue: String?
    ): Boolean {
        for (attempt in 0..RETRY_DELAYS_MS.size) {
            try {
                val res = ctx.contentResolver.insert(uri, values)
                if (res != null) {
                    if (verifyUri == null || verifyCol == null || expectedValue == null) return true
                    val readBack = queryColumn(ctx, verifyUri, verifyCol)
                    if (readBack == expectedValue) return true
                    Log.w(TAG, "verify $verifyCol expected=$expectedValue got=$readBack (attempt $attempt)")
                } else {
                    Log.w(TAG, "insert $uri returned null (attempt $attempt)")
                }
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "insert $uri unsupported: ${e.message}")
                return false
            } catch (e: SecurityException) {
                Log.w(TAG, "insert $uri denied: ${e.message}")
                return false
            } catch (e: Exception) {
                if (attempt == 0) {
                    Log.d(TAG, "insert $uri cold-start retry (attempt 0): ${e.message}")
                } else {
                    Log.w(TAG, "insert $uri error (attempt $attempt): ${e.message}")
                }
            }
            if (attempt < RETRY_DELAYS_MS.size) {
                try {
                    Thread.sleep(RETRY_DELAYS_MS[attempt])
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }
        return false
    }

    fun setUsbDspClean(ctx: Context): String = setUsbCleanWithoutResettingPreset(ctx, eqPresetIndex = 0)

    fun setUsbCleanWithoutResettingPreset(ctx: Context, eqPresetIndex: Int = 0): String {
        val adaptValues = ContentValues().apply {
            put("ADAPT_SOUND_SWITCH", false)
        }
        val adaptOk = insertWithRetry(ctx, ADAPT_URI, adaptValues, ADAPT_URI, "ADAPT_SOUND_SWITCH", "false")

        val saValues = ContentValues().apply {
            put("AUDIO_PATH", 6)
            put("EQUALIZER_PRESET_INDEX", eqPresetIndex.coerceIn(0, 5))
            put("VOLUME_NORMALIZATION_EFFECT", 0)
            put("K2HD_EFFECT", 0)
            put("SOUND_ALIVE_EFFECT", 0)
            put("CONCERT_HALL_EFFECT", 0)
        }
        val saOk = insertWithRetry(ctx, SA_URI, saValues, null, null, null)
        val presetName = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_PRESET_NAME")
        val msg = "USB_CLEAN adaptOk=$adaptOk saOk=$saOk eqIdx=$eqPresetIndex (${presetLabelForIndex(eqPresetIndex)}) preset=$presetName"
        Log.i(TAG, msg)
        return msg
    }

    fun restoreEverydayDsp(ctx: Context, force: Boolean = false): String =
        restoreEverydayDspWithPreset(ctx, eqPresetIndex = 1, force = force)

    fun restoreEverydayDspWithPreset(ctx: Context, eqPresetIndex: Int = 1, force: Boolean = false): String {
        if (exclusiveActive && !force) {
            Log.i(TAG, "Skip restoreEverydayDsp because exclusiveActive=true")
            return "SKIPPED_EXCLUSIVE_ACTIVE"
        }
        val adaptValues = ContentValues().apply {
            put("ADAPT_SOUND_SWITCH", true)
        }
        val adaptOk = insertWithRetry(ctx, ADAPT_URI, adaptValues, ADAPT_URI, "ADAPT_SOUND_SWITCH", "true")
        val saValues = ContentValues().apply {
            put("AUDIO_PATH", 0)
            put("EQUALIZER_PRESET_INDEX", eqPresetIndex.coerceIn(0, 5))
            put("VOLUME_NORMALIZATION_EFFECT", 1)
        }
        val saOk = insertWithRetry(ctx, SA_URI, saValues, null, null, null)
        val presetName = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_PRESET_NAME")
        val msg = "EVERYDAY_RESTORE adaptOk=$adaptOk saOk=$saOk eqIdx=$eqPresetIndex (${presetLabelForIndex(eqPresetIndex)}) preset=$presetName"
        Log.i(TAG, msg)
        return msg
    }

    fun runGateG1Test(ctx: Context): String {
        val sb = StringBuilder()
        val beforeAdapt = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_SWITCH")
        val beforePreset = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_PRESET_NAME")
        val beforeEq = queryColumn(ctx, SA_URI, "EQUALIZER_PRESET_INDEX")
        val beforeVolNorm = queryColumn(ctx, SA_URI, "VOLUME_NORMALIZATION_EFFECT")
        sb.appendLine("Initial: Adapt=$beforeAdapt ($beforePreset), SA EQ=$beforeEq, VolNorm=$beforeVolNorm")

        val onOk = insertWithRetry(
            ctx,
            ADAPT_URI,
            ContentValues().apply { put("ADAPT_SOUND_SWITCH", true) },
            ADAPT_URI,
            "ADAPT_SOUND_SWITCH",
            "true"
        )
        val midAdapt = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_SWITCH")
        val midPreset = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_PRESET_NAME")

        val offOk = insertWithRetry(
            ctx,
            ADAPT_URI,
            ContentValues().apply { put("ADAPT_SOUND_SWITCH", false) },
            ADAPT_URI,
            "ADAPT_SOUND_SWITCH",
            "false"
        )
        val afterAdapt = queryColumn(ctx, ADAPT_URI, "ADAPT_SOUND_SWITCH")

        val saValues = ContentValues().apply {
            put("AUDIO_PATH", 6)
            put("EQUALIZER_PRESET_INDEX", 0)
            put("VOLUME_NORMALIZATION_EFFECT", 0)
            put("K2HD_EFFECT", 0)
            put("SOUND_ALIVE_EFFECT", 0)
            put("CONCERT_HALL_EFFECT", 0)
        }
        val saOk = insertWithRetry(ctx, SA_URI, saValues, null, null, null)
        val afterEq = queryColumn(ctx, SA_URI, "EQUALIZER_PRESET_INDEX")
        val afterVolNorm = queryColumn(ctx, SA_URI, "VOLUME_NORMALIZATION_EFFECT")

        val pass = onOk && offOk && saOk && midAdapt == "true" && afterAdapt == "false" && afterEq == "0" && afterVolNorm == "0"
        sb.appendLine("Toggle ON: ok=$onOk -> $midAdapt ($midPreset)")
        sb.appendLine("Toggle OFF (USB safe): ok=$offOk -> $afterAdapt")
        sb.appendLine("SA USB (path=6): ok=$saOk -> EQ=$afterEq, VolNorm=$afterVolNorm")
        sb.appendLine("G1_RESULT=${if (pass) "PASS" else "FAIL"}")
        Log.i("NotUappProbe", sb.toString())
        return sb.toString()
    }
}
