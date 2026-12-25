package com.notuapp.audio

enum class DspProfileMode(val label: String) {
    USB_DAC("USB DAC"),
    PHONE_SPEAKER("Phone Speaker")
}

/**
 * Samsung SoundAlive indices verified live on One UI 8.5 (SM-M156B):
 *   0=Balanced, 1=Bass Boost, 2=Smooth, 3=Dynamic, 4=Clear (Vocal), 5=Custom.
 * Native C++ 5-band PEQ frequencies: 60 Hz (LS), 230 Hz, 1 kHz, 3.6 kHz, 14 kHz (HS).
 */
enum class DspEqPreset(
    val label: String,
    val samsungPresetIndex: Int,
    val gainsDb: List<Float>,
    val isBitPerfectBypass: Boolean = false
) {
    OFF_BIT_PERFECT("Off (Bit-Perfect)", 0, listOf(0f, 0f, 0f, 0f, 0f), isBitPerfectBypass = true),
    FLAT("Flat", 0, listOf(0f, 0f, 0f, 0f, 0f)),
    HARMAN("Harman", 2, listOf(2.5f, 0.5f, 0.0f, 1.5f, 2.0f)),
    VOCAL("Vocal", 4, listOf(-1.5f, 0.5f, 2.5f, 3.0f, 1.0f)),
    BASS_PLUS("Bass+", 1, listOf(4.5f, 2.5f, 0.0f, 0.5f, 1.0f)),
    CUSTOM("Custom", 5, listOf(0f, 0f, 0f, 0f, 0f));

    companion object {
        val PEQ_BAND_LABELS = listOf("60Hz", "230Hz", "1kHz", "3.6kHz", "14kHz")

        fun fromKey(key: String?, fallback: DspEqPreset): DspEqPreset {
            return entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: fallback
        }
    }
}
