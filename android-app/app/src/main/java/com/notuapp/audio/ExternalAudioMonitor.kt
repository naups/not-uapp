package com.notuapp.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log

enum class DriverOwner(val badgeLabel: String) {
    NOT_UAPP_DIRECT("not-uapp Direct (usbdevfs)"),
    ANDROID_ALSA("Android System (ALSA)"),
    NONE("No USB DAC")
}

data class DacHardwareInfo(
    val connected: Boolean = false,
    val deviceName: String = "No USB DAC",
    val vid: Int = 0,
    val pid: Int = 0,
    val busSpeedLabel: String = "--",
    val isExclusiveClaimed: Boolean = false,
    val ifaceId: Int = -1,
    val altSetting: Int = -1,
    val clockSourceId: Int = -1,
    val supportedRates: List<Int> = emptyList(),
    val featureUnitId: Int = -1,
    val volMinDb: Double? = null,
    val volMaxDb: Double? = null,
    val currentSampleRate: Int = 0,
    val currentBitDepth: Int = 0
) {
    val vidPidLabel: String
        get() = if (vid > 0 || pid > 0) {
            "VID 0x%04X · PID 0x%04X".format(vid, pid)
        } else {
            "USB Audio Class 2.0"
        }

    val supportedRatesLabel: String
        get() {
            if (supportedRates.isEmpty()) return "--"
            val sorted = supportedRates.distinct().sorted()
            return if (sorted.size >= 2) {
                "${formatCompactKhz(sorted.first())}–${formatCompactKhz(sorted.last())} kHz"
            } else {
                "${formatCompactKhz(sorted.first())} kHz"
            }
        }

    val volRangeLabel: String
        get() = if (volMinDb != null && volMaxDb != null) {
            "%.1f..%.1f dB".format(volMinDb, volMaxDb)
        } else {
            "Direct"
        }

    private fun formatCompactKhz(hz: Int): String =
        if (hz % 1000 == 0) "${hz / 1000}" else "%.1f".format(hz / 1000.0)
}

data class ExternalMediaState(
    val isMusicActive: Boolean = false,
    val activeAppPackage: String? = null,
    val activeAppLabel: String? = null,
    val trackTitle: String? = null,
    val trackArtist: String? = null,
    val systemOutputSampleRateHz: Int = 48000,
    val usbCapabilityRates: List<Int> = emptyList(),
    val usbAlsaDevicePresent: Boolean = false,
    val usbAlsaDeviceName: String? = null,
    val notificationListenerGranted: Boolean = false
)

class NotUappMediaMonitorService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "NotUappMediaMonitorService connected")
    }

    companion object {
        private const val TAG = "NotUappMediaMon"
    }
}

object ExternalAudioMonitor {
    private const val TAG = "NotUappExtAudio"

    private val KNOWN_APP_LABELS = mapOf(
        "app.morphe.android.apps.youtube.music" to "YouTube Music Morphe",
        "app.morphe.android.youtube" to "YouTube Morphe",
        "app.revanced.android.apps.youtube.music" to "YouTube Music ReVanced",
        "app.revanced.android.youtube" to "YouTube ReVanced",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.youtube" to "YouTube",
        "com.spotify.music" to "Spotify",
        "com.apple.android.music" to "Apple Music",
        "com.aspiro.tidal" to "TIDAL",
        "com.qobuz.music" to "Qobuz",
        "com.sec.android.app.music" to "Samsung Music",
        "com.extreamsd.usbaudioplayerpro" to "UAPP",
        "com.neutroncode.mp" to "Neutron Player"
    )

    fun isNotificationListenerEnabled(context: Context): Boolean {
        return runCatching {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, NotUappMediaMonitorService::class.java).flattenToString()
            val shortTarget = "${context.packageName}/${NotUappMediaMonitorService::class.java.name}"
            enabled.split(':').any { entry ->
                entry.equals(target, ignoreCase = true) ||
                    entry.equals(shortTarget, ignoreCase = true) ||
                    entry.contains(NotUappMediaMonitorService::class.java.simpleName)
            }
        }.getOrDefault(false)
    }

    fun openNotificationListenerSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            Log.w(TAG, "Unable to open notification listener settings: ${it.message}")
        }
    }

    fun snapshot(context: Context, isNotUappClaimed: Boolean): ExternalMediaState {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val systemRate = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val musicActive = am?.isMusicActive ?: false

        var usbAlsaPresent = false
        var usbAlsaName: String? = null
        var usbCaps: List<Int> = emptyList()

        if (am != null) {
            runCatching {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                val usbOut = outputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
                }
                if (usbOut != null) {
                    usbAlsaPresent = true
                    usbAlsaName = usbOut.productName?.toString()?.takeIf { it.isNotBlank() }
                    usbCaps = usbOut.sampleRates.toList().distinct().sorted()
                }
            }
        }

        val listenerGranted = isNotificationListenerEnabled(context)
        var activePkg: String? = null
        var activeLabel: String? = null
        var trackTitle: String? = null
        var trackArtist: String? = null

        if (listenerGranted && !isNotUappClaimed) {
            runCatching {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                val comp = ComponentName(context, NotUappMediaMonitorService::class.java)
                val controllers = msm?.getActiveSessions(comp).orEmpty()
                    .filter { it.packageName != context.packageName }

                val chosen = controllers.firstOrNull { ctrl ->
                    val st = ctrl.playbackState?.state
                    st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
                } ?: if (musicActive) controllers.firstOrNull() else null

                if (chosen != null) {
                    activePkg = chosen.packageName
                    activeLabel = resolveFriendlyAppLabel(context, chosen.packageName)
                    val meta = chosen.metadata
                    trackTitle = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                        ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                    trackArtist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                }
            }.onFailure {
                Log.d(TAG, "MediaSession read skipped: ${it.message}")
            }
        }

        return ExternalMediaState(
            isMusicActive = musicActive && !isNotUappClaimed,
            activeAppPackage = activePkg,
            activeAppLabel = activeLabel,
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            systemOutputSampleRateHz = systemRate,
            usbCapabilityRates = usbCaps,
            usbAlsaDevicePresent = usbAlsaPresent,
            usbAlsaDeviceName = usbAlsaName,
            notificationListenerGranted = listenerGranted
        )
    }

    internal fun resolveFriendlyAppLabel(context: Context, packageName: String): String {
        KNOWN_APP_LABELS[packageName]?.let { return it }
        val pmLabel = runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info)?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull()
        if (pmLabel != null) {
            return if (packageName.contains("morphe", ignoreCase = true) && !pmLabel.contains("Morphe", ignoreCase = true)) {
                "$pmLabel Morphe"
            } else {
                pmLabel
            }
        }
        return packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
    }
}
