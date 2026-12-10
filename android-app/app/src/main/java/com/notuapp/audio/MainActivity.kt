package com.notuapp.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.notuapp.audio.ui.NotUappApp
import com.notuapp.audio.ui.NotUappController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        private const val TAG = "NotUappProbe"
    }

    private lateinit var session: UsbAudioSession
    private lateinit var controller: NotUappController
    private val streamDecoder = MediaCodecStreamDecoder()

    private var svc: BitPerfectPlaybackService? = null
    private var svcBound = false
    private var currentImmersiveMode: Boolean = true

    private val svcConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            svc = (service as BitPerfectPlaybackService.LocalBinder).getService()
            svcBound = true
            svc?.onVolumeKeyAdjust = { pct -> controller.setHardwareVolume(pct) }
            svc?.onTogglePlayPause = { controller.togglePlayPause() }
            svc?.onSkipNext = { controller.skipNext() }
            svc?.onSkipPrevious = { controller.skipPrevious() }
            svc?.onStopRequested = { controller.stopAndRebind() }
            svc?.onAudioFocusLost = { permanent -> controller.onAudioFocusLost(permanent) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            svc = null
            svcBound = false
        }
    }

    private val usbPermReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbAudioSession.ACTION_USB_PERMISSION) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                Log.i(TAG, "USB_PERMISSION_RESULT=$granted")
                controller.appendLog("USB_PERMISSION_RESULT=$granted")
                if (granted) controller.refreshHardwareStatus()
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                val st = controller.uiState.value
                if (st.isPlaying) {
                    Log.i(TAG, "ACTION_AUDIO_BECOMING_NOISY -> pausing/releasing safely")
                    controller.onAudioFocusLost(permanent = false)
                }
            }
        }
    }

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            controller.playPickedUri(uri, queryFileName(uri))
        }
    }

    private val audioPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.setMediaPermissionState(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        applySystemBarsMode(immersive = true)

        session = UsbAudioSession(this)
        val prefs = AppPreferencesRepository(this)
        val gateway = AndroidAudioBackendGateway(
            context = applicationContext,
            session = session,
            streamDecoder = streamDecoder,
            onRequestUsbPermission = { dev -> runOnUiThread { session.requestPermission(dev) } },
            onForegroundStarted = { statusLine, initialPct ->
                runOnUiThread {
                    startForegroundService(Intent(this, BitPerfectPlaybackService::class.java))
                    svc?.startForegroundPlayback(statusLine, initialPct)
                }
            },
            onForegroundStopped = {
                runOnUiThread { svc?.stopForegroundPlayback() }
            },
            onLog = { msg -> controller.appendLog(msg) }
        )

        controller = NotUappController(
            preferences = prefs,
            backend = gateway,
            scope = lifecycleScope
        )

        val mediaPermission = requiredAudioPermission()
        val hasPerm = ContextCompat.checkSelfPermission(this, mediaPermission) == PackageManager.PERMISSION_GRANTED
        controller.setMediaPermissionState(hasPerm)
        controller.refreshHardwareStatus()

        val permFilter = IntentFilter(UsbAudioSession.ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbPermReceiver, permFilter, Context.RECEIVER_NOT_EXPORTED)
            registerReceiver(becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbPermReceiver, permFilter)
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        }

        bindService(Intent(this, BitPerfectPlaybackService::class.java), svcConn, Context.BIND_AUTO_CREATE)

        lifecycleScope.launch {
            controller.uiState
                .map { it.settings.fullscreenImmersiveMode }
                .distinctUntilChanged()
                .collect { immersive ->
                    currentImmersiveMode = immersive
                    applySystemBarsMode(immersive)
                }
        }

        lifecycleScope.launch {
            while (isActive) {
                delay(1000L)
                controller.pollTelemetryOnce()
                val st = controller.uiState.value
                if (st.isPlaying || st.isPaused) {
                    val rateInfo = if (st.sampleRateHz > 0) "${st.sampleRateHz}Hz/${st.bitDepth}b" else "USB"
                    svc?.updatePlaybackState(st.isPlaying, st.positionMs, "${st.trackTitle} ($rateInfo)")
                }
            }
        }

        setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = { filePicker.launch(arrayOf("audio/*")) },
                onRequestMediaPermissionOrScan = {
                    val perm = requiredAudioPermission()
                    if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
                        controller.setMediaPermissionState(true)
                    } else {
                        audioPermLauncher.launch(perm)
                    }
                },
                onOpenNotificationListenerSettings = {
                    ExternalAudioMonitor.openNotificationListenerSettings(this)
                }
            )
        }

        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        applySystemBarsMode(currentImmersiveMode)
        controller.refreshHardwareStatus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applySystemBarsMode(currentImmersiveMode)
        }
    }

    override fun onStop() {
        super.onStop()
        controller.onAppBackgrounded()
    }

    private fun applySystemBarsMode(immersive: Boolean) {
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) {
            insetsController.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            insetsController.show(WindowInsetsCompat.Type.navigationBars())
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun requiredAudioPermission(): String {
        return if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            val text = i.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                controller.submitYouTubeInput(text)
                return
            }
        }
        i.getStringExtra("ytUrl")?.let {
            controller.submitYouTubeInput(it)
            return
        }
        i.getStringExtra("localPath")?.let {
            controller.playLocalPath(it)
            return
        }
        i.getStringExtra("probe")?.let {
            controller.runDiagnosticProbe(it)
        }
    }

    private fun queryFileName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
        }
        return uri.lastPathSegment ?: "audio"
    }

    override fun onDestroy() {
        streamDecoder.stop()
        runCatching { unregisterReceiver(usbPermReceiver) }
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
        if (svcBound) {
            unbindService(svcConn)
            svcBound = false
        }
        super.onDestroy()
    }
}
