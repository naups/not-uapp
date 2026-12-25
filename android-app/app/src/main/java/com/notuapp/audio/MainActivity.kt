package com.notuapp.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        private const val TAG = "NotUappProbe"
    }

    private lateinit var runtime: NotUappRuntime.Instance
    private lateinit var controller: NotUappController
    private var currentImmersiveMode: Boolean = true
    private val permissionRequester: (android.hardware.usb.UsbDevice) -> Unit = { dev ->
        runOnUiThread { runtime.session.requestPermission(dev) }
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

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            controller.playPickedUri(uri, queryFileName(uri))
        }
    }

    private val audioPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.setMediaPermissionState(granted)
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        applySystemBarsMode(immersive = true)

        runtime = NotUappRuntime.get(applicationContext)
        controller = runtime.controller
        runtime.permissionRequester = permissionRequester

        val mediaPermission = requiredAudioPermission()
        val hasPerm = ContextCompat.checkSelfPermission(this, mediaPermission) == PackageManager.PERMISSION_GRANTED
        controller.setMediaPermissionState(hasPerm)
        controller.refreshHardwareStatus()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val permFilter = IntentFilter(UsbAudioSession.ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbPermReceiver, permFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbPermReceiver, permFilter)
        }

        lifecycleScope.launch {
            controller.uiState
                .map { it.settings.fullscreenImmersiveMode }
                .distinctUntilChanged()
                .collect { immersive ->
                    currentImmersiveMode = immersive
                    applySystemBarsMode(immersive)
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

        if (savedInstanceState == null) {
            handleIntent(intent)
        }
    }

    override fun onStart() {
        super.onStart()
        controller.setUiVisible(true)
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
        controller.setUiVisible(false)
        super.onStop()
        if (!isChangingConfigurations) {
            controller.onAppBackgrounded()
        }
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
                setIntent(Intent())
                return
            }
        }
        if (BuildConfig.DEBUG) {
            i.getStringExtra("ytUrl")?.let {
                controller.submitYouTubeInput(it)
                setIntent(Intent())
                return
            }
            i.getStringExtra("localPath")?.let {
                controller.playLocalPath(it)
                setIntent(Intent())
                return
            }
            i.getStringExtra("probe")?.let {
                controller.runDiagnosticProbe(it)
                setIntent(Intent())
            }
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
        if (::runtime.isInitialized && runtime.permissionRequester === permissionRequester) {
            runtime.permissionRequester = null
        }
        runCatching { unregisterReceiver(usbPermReceiver) }
        super.onDestroy()
    }
}
