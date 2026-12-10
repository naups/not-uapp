package com.notuapp.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.VolumeProviderCompat

class BitPerfectPlaybackService : Service() {
    inner class LocalBinder : Binder() {
        fun getService(): BitPerfectPlaybackService = this@BitPerfectPlaybackService
    }

    private val binder = LocalBinder()
    private var mediaSession: MediaSessionCompat? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var currentTitle: String = "Bit-Perfect USB Direct"
    private var lastNotifPlaying: Boolean? = null
    private var lastNotifTitle: String? = null

    var onVolumeKeyAdjust: ((Int) -> Unit)? = null
    var onTogglePlayPause: (() -> Unit)? = null
    var onSkipNext: (() -> Unit)? = null
    var onSkipPrevious: (() -> Unit)? = null
    var onStopRequested: (() -> Unit)? = null
    var onAudioFocusLost: ((permanent: Boolean) -> Unit)? = null

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        val ch = NotificationChannel(CHANNEL_ID, "Bit-Perfect USB Playback", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notuapp:usb_audio")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> onTogglePlayPause?.invoke()
            ACTION_NEXT -> onSkipNext?.invoke()
            ACTION_PREV -> onSkipPrevious?.invoke()
            ACTION_STOP -> onStopRequested?.invoke()
        }
        return START_NOT_STICKY
    }

    fun startForegroundPlayback(statusLine: String, initialPercent: Int) {
        currentTitle = statusLine
        lastNotifPlaying = true
        lastNotifTitle = statusLine
        wakeLock?.let { if (!it.isHeld) it.acquire(4 * 60 * 60 * 1000L) }
        requestAudioFocus()
        setupMediaSession(initialPercent)
        startForeground(NOTIF_ID, buildNotification(statusLine, isPlaying = true))
    }

    fun updatePlaybackState(isPlaying: Boolean, positionMs: Long, statusLine: String = currentTitle) {
        val stateChanged = isPlaying != lastNotifPlaying || statusLine != lastNotifTitle
        currentTitle = statusLine
        if (isPlaying || stateChanged) {
            val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
            mediaSession?.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(
                        PlaybackStateCompat.ACTION_STOP or
                            PlaybackStateCompat.ACTION_PLAY_PAUSE or
                            PlaybackStateCompat.ACTION_PLAY or
                            PlaybackStateCompat.ACTION_PAUSE or
                            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                    )
                    .setState(state, positionMs, if (isPlaying) 1f else 0f)
                    .build()
            )
        }
        if (stateChanged) {
            lastNotifPlaying = isPlaying
            lastNotifTitle = statusLine
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(statusLine, isPlaying))
        }
    }

    fun stopForegroundPlayback() {
        abandonAudioFocus()
        lastNotifPlaying = null
        lastNotifTitle = null
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        wakeLock?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun setupMediaSession(initialPercent: Int) {
        mediaSession?.release()
        val session = MediaSessionCompat(this, "NotUappUsbSession")
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() {
                onTogglePlayPause?.invoke()
            }

            override fun onPause() {
                onTogglePlayPause?.invoke()
            }

            override fun onSkipToNext() {
                onSkipNext?.invoke()
            }

            override fun onSkipToPrevious() {
                onSkipPrevious?.invoke()
            }

            override fun onStop() {
                onStopRequested?.invoke()
            }
        })
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_STOP or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(PlaybackStateCompat.STATE_PLAYING, 0L, 1f)
                .build()
        )
        session.setPlaybackToRemote(object : VolumeProviderCompat(VOLUME_CONTROL_ABSOLUTE, 100, initialPercent) {
            override fun onSetVolumeTo(volume: Int) {
                currentVolume = volume.coerceIn(0, 100)
                onVolumeKeyAdjust?.invoke(currentVolume)
            }

            override fun onAdjustVolume(direction: Int) {
                val next = (currentVolume + direction * 5).coerceIn(0, 100)
                currentVolume = next
                onVolumeKeyAdjust?.invoke(next)
            }
        })
        session.isActive = true
        mediaSession = session
    }

    private fun requestAudioFocus() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        abandonAudioFocus()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener { focusChange ->
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS -> onAudioFocusLost?.invoke(true)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onAudioFocusLost?.invoke(false)
                }
            }
            .build()
        am.requestAudioFocus(req)
        focusRequest = req
    }

    private fun abandonAudioFocus() {
        focusRequest?.let {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it)
            focusRequest = null
        }
    }

    private fun serviceActionPendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, BitPerfectPlaybackService::class.java).setAction(action)
        val flags = if (Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getService(this, reqCode, intent, flags)
    }

    private fun buildNotification(text: String, isPlaying: Boolean): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_IMMUTABLE else 0
        )
        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (isPlaying) "Pause" else "Play"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("not-uapp Direct USB")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_notuapp)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_media_previous, "Prev", serviceActionPendingIntent(ACTION_PREV, 1))
            .addAction(playPauseIcon, playPauseLabel, serviceActionPendingIntent(ACTION_TOGGLE_PAUSE, 2))
            .addAction(android.R.drawable.ic_media_next, "Next", serviceActionPendingIntent(ACTION_NEXT, 3))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", serviceActionPendingIntent(ACTION_STOP, 4))
            .setOngoing(isPlaying)
            .build()
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        mediaSession?.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "notuapp_usb_playback"
        private const val NOTIF_ID = 101
        private const val ACTION_TOGGLE_PAUSE = "com.notuapp.audio.ACTION_TOGGLE_PAUSE"
        private const val ACTION_NEXT = "com.notuapp.audio.ACTION_NEXT"
        private const val ACTION_PREV = "com.notuapp.audio.ACTION_PREV"
        private const val ACTION_STOP = "com.notuapp.audio.ACTION_STOP"
    }
}
