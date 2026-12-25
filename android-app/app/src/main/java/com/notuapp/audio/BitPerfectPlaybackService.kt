package com.notuapp.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media.VolumeProviderCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class BitPerfectPlaybackService : Service() {
    inner class LocalBinder : Binder() {
        fun getService(): BitPerfectPlaybackService = this@BitPerfectPlaybackService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var runtime: NotUappRuntime.Instance
    private var mediaSession: MediaSessionCompat? = null
    private var volumeProvider: VolumeProviderCompat? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var observerJob: Job? = null
    private var currentTitle: String = "Bit-Perfect USB Direct"
    private var lastNotifPlaying: Boolean? = null
    private var lastNotifTitle: String? = null
    @Volatile
    private var isForegroundActive: Boolean = false
    private var receiversRegistered: Boolean = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (runtime.controller.uiState.value.isPlaying) {
                    Log.i(TAG, "ACTION_AUDIO_BECOMING_NOISY -> pausing/releasing safely")
                    runtime.controller.onAudioFocusLost(permanent = false)
                }
            }
        }
    }

    private val usbDetachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
            val detached = intent.usbDeviceExtra() ?: return
            if (!UsbAudioSession.isSupportedUsbAudioDevice(detached)) return
            if (runtime.session.matchesActiveDevice(detached) || runtime.controller.uiState.value.driverOwner == DriverOwner.NOT_UAPP_DIRECT) {
                Log.i(TAG, "USB DAC detached during session -> stopping and cleaning up")
                runtime.controller.onUsbDeviceDetached()
            } else {
                runtime.controller.refreshHardwareStatus()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        runtime = NotUappRuntime.get(applicationContext)

        val ch = NotificationChannel(CHANNEL_ID, "Bit-Perfect USB Playback", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notuapp:usb_audio").apply {
            setReferenceCounted(false)
        }

        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        val detachFilter = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(becomingNoisyReceiver, noisyFilter, Context.RECEIVER_EXPORTED)
            registerReceiver(usbDetachReceiver, detachFilter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(becomingNoisyReceiver, noisyFilter)
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbDetachReceiver, detachFilter)
        }
        receiversRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_FOREGROUND -> {
                val title = intent.getStringExtra(EXTRA_STATUS_LINE) ?: currentTitle
                val pct = intent.getIntExtra(EXTRA_INITIAL_VOLUME, runtime.controller.uiState.value.hardwareVolumePercent)
                if (!runtime.foregroundDesired) {
                    // Satisfy startForegroundService() contract even if stop raced ahead.
                    startForeground(NOTIF_ID, buildNotification(title, isPlaying = false))
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    startForegroundPlayback(title, pct)
                }
            }
            ACTION_TOGGLE_PAUSE -> runtime.controller.togglePlayPause()
            ACTION_NEXT -> runtime.controller.skipNext()
            ACTION_PREV -> runtime.controller.skipPrevious()
            ACTION_STOP -> runtime.controller.stopAndRebind()
        }
        return START_NOT_STICKY
    }

    fun startForegroundPlayback(statusLine: String, initialPercent: Int) {
        currentTitle = statusLine
        lastNotifPlaying = true
        lastNotifTitle = statusLine

        val focusGranted = requestAudioFocus()
        if (!focusGranted) {
            Log.w(TAG, "AudioFocus denied when starting playback")
            startForeground(NOTIF_ID, buildNotification(statusLine, isPlaying = false))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            runtime.controller.onAudioFocusLost(permanent = false)
            return
        }

        wakeLock?.acquire(4 * 60 * 60 * 1000L)
        setupMediaSession(initialPercent.coerceIn(0, 100))
        isForegroundActive = true
        startForeground(NOTIF_ID, buildNotification(statusLine, isPlaying = true))
        startStateObserver()
    }

    private fun startStateObserver() {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            launch {
                runtime.controller.uiState
                    .map { it.hardwareVolumePercent }
                    .distinctUntilChanged()
                    .collect { pct ->
                        volumeProvider?.currentVolume = pct.coerceIn(0, 100)
                    }
            }
            launch {
                runtime.controller.uiState
                    .map { st ->
                        val rateInfo = if (st.sampleRateHz > 0) "${st.sampleRateHz}Hz/${st.bitDepth}b" else "USB"
                        Triple(st.isPlaying, st.isPaused, "${st.trackTitle} ($rateInfo)")
                    }
                    .distinctUntilChanged()
                    .collect { (playing, paused, label) ->
                        if (isForegroundActive && (playing || paused)) {
                            updatePlaybackState(playing, runtime.controller.uiState.value.positionMs, label)
                        }
                    }
            }
        }
    }

    private fun updatePlaybackState(isPlaying: Boolean, positionMs: Long, statusLine: String = currentTitle) {
        if (!isForegroundActive) return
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
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { stopForegroundPlayback() }
            return
        }
        isForegroundActive = false
        observerJob?.cancel()
        observerJob = null
        abandonAudioFocus()
        lastNotifPlaying = null
        lastNotifTitle = null
        volumeProvider = null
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
            override fun onPlay() = runtime.controller.play()
            override fun onPause() = runtime.controller.pause()
            override fun onSkipToNext() = runtime.controller.skipNext()
            override fun onSkipToPrevious() = runtime.controller.skipPrevious()
            override fun onStop() = runtime.controller.stopAndRebind()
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
        val vp = object : VolumeProviderCompat(VOLUME_CONTROL_ABSOLUTE, 100, initialPercent) {
            override fun onSetVolumeTo(volume: Int) {
                val next = volume.coerceIn(0, 100)
                currentVolume = next
                runtime.controller.setHardwareVolume(next)
            }

            override fun onAdjustVolume(direction: Int) {
                when (direction) {
                    AudioManager.ADJUST_RAISE -> {
                        val next = (currentVolume + 5).coerceIn(0, 100)
                        currentVolume = next
                        runtime.controller.setHardwareVolume(next)
                    }
                    AudioManager.ADJUST_LOWER -> {
                        val next = (currentVolume - 5).coerceIn(0, 100)
                        currentVolume = next
                        runtime.controller.setHardwareVolume(next)
                    }
                    AudioManager.ADJUST_MUTE -> {
                        currentVolume = 0
                        runtime.controller.setHardwareVolume(0)
                    }
                    AudioManager.ADJUST_UNMUTE -> runtime.controller.unmute()
                    AudioManager.ADJUST_TOGGLE_MUTE -> runtime.controller.toggleMute()
                    else -> Unit
                }
            }
        }
        volumeProvider = vp
        session.setPlaybackToRemote(vp)
        session.isActive = true
        mediaSession = session
    }

    private fun requestAudioFocus(): Boolean {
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
                    AudioManager.AUDIOFOCUS_LOSS -> runtime.controller.onAudioFocusLost(permanent = true)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> runtime.controller.onAudioFocusLost(permanent = false)
                }
            }
            .build()
        val res = am.requestAudioFocus(req)
        return if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focusRequest = req
            true
        } else {
            false
        }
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
        isForegroundActive = false
        observerJob?.cancel()
        serviceScope.cancel()
        if (receiversRegistered) {
            runCatching { unregisterReceiver(becomingNoisyReceiver) }
            runCatching { unregisterReceiver(usbDetachReceiver) }
            receiversRegistered = false
        }
        abandonAudioFocus()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        volumeProvider = null
        wakeLock?.let { if (it.isHeld) it.release() }
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NotUappSvc"
        private const val CHANNEL_ID = "notuapp_usb_playback"
        private const val NOTIF_ID = 101
        const val ACTION_START_FOREGROUND = "com.notuapp.audio.ACTION_START_FOREGROUND"
        private const val ACTION_TOGGLE_PAUSE = "com.notuapp.audio.ACTION_TOGGLE_PAUSE"
        private const val ACTION_NEXT = "com.notuapp.audio.ACTION_NEXT"
        private const val ACTION_PREV = "com.notuapp.audio.ACTION_PREV"
        private const val ACTION_STOP = "com.notuapp.audio.ACTION_STOP"
        const val EXTRA_STATUS_LINE = "status_line"
        const val EXTRA_INITIAL_VOLUME = "initial_volume"

        @Volatile
        var activeInstance: BitPerfectPlaybackService? = null

        fun startForegroundIntent(context: Context, statusLine: String, initialPercent: Int): Intent {
            return Intent(context, BitPerfectPlaybackService::class.java)
                .setAction(ACTION_START_FOREGROUND)
                .putExtra(EXTRA_STATUS_LINE, statusLine)
                .putExtra(EXTRA_INITIAL_VOLUME, initialPercent)
        }
    }
}
