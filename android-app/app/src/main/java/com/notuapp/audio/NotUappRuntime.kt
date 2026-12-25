package com.notuapp.audio

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.notuapp.audio.ui.NotUappController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

object NotUappRuntime {
    private const val TAG = "NotUappRuntime"

    class Instance(appContext: Context) {
        private val mainHandler = Handler(Looper.getMainLooper())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val session = UsbAudioSession(appContext)
        val streamDecoder = MediaCodecStreamDecoder()
        val preferences = AppPreferencesRepository(appContext)

        @Volatile
        var permissionRequester: ((UsbDevice) -> Unit)? = null

        @Volatile
        var foregroundDesired: Boolean = false

        val gateway = AndroidAudioBackendGateway(
            context = appContext,
            session = session,
            streamDecoder = streamDecoder,
            onRequestUsbPermission = { dev ->
                val requester = permissionRequester
                if (requester != null) requester(dev) else session.requestPermission(dev)
            },
            onForegroundStarted = { statusLine, initialPct ->
                foregroundDesired = true
                try {
                    val intent = BitPerfectPlaybackService.startForegroundIntent(appContext, statusLine, initialPct)
                    appContext.startForegroundService(intent)
                } catch (e: Exception) {
                    if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                        Log.w(TAG, "Foreground service start disallowed from background: ${e.message}")
                    } else {
                        Log.w(TAG, "Unable to start foreground service: ${e.message}")
                    }
                }
            },
            onForegroundStopped = {
                foregroundDesired = false
                mainHandler.post {
                    if (!foregroundDesired) {
                        BitPerfectPlaybackService.activeInstance?.stopForegroundPlayback()
                    }
                }
            },
            onLog = { msg -> controller.appendLog(msg) }
        )

        val controller: NotUappController = NotUappController(
            preferences = preferences,
            backend = gateway,
            scope = scope,
            isStreamDraining = { streamDecoder.isDraining }
        )
    }

    @Volatile
    private var instance: Instance? = null

    fun get(context: Context): Instance {
        return instance ?: synchronized(this) {
            instance ?: Instance(context.applicationContext).also { instance = it }
        }
    }
}
