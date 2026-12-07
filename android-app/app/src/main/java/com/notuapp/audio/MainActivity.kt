package com.notuapp.audio

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    companion object {
        private const val TAG = "NotUappProbe"
    }

    private lateinit var session: UsbAudioSession
    private lateinit var statusTv: TextView
    private lateinit var logTv: TextView
    private lateinit var volLabelTv: TextView
    private lateinit var volSeek: SeekBar
    private lateinit var ytUrlEt: EditText
    private val bg = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val streamDecoder = MediaCodecStreamDecoder()

    private var svc: BitPerfectPlaybackService? = null
    private var svcBound = false
    private var pendingStatsUpdate = false

    private val svcConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            svc = (service as BitPerfectPlaybackService.LocalBinder).getService()
            svcBound = true
            svc?.onVolumeKeyAdjust = { pct ->
                uiHandler.post {
                    volSeek.progress = pct
                    applyHwVol(pct)
                }
            }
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
                appendLog("USB_PERMISSION_RESULT=$granted")
                Log.i(TAG, "USB_PERMISSION_RESULT=$granted")
            }
        }
    }

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) playLocalUri(uri)
    }

    private val statsTicker = object : Runnable {
        override fun run() {
            if (pendingStatsUpdate) {
                val st = NativeUsbEngine.nativeGetStats()
                val top = session.topology
                val bp = if (session.currentSampleRate > 0 && (top?.featureUnitVolWritable == true || session.currentVolumePercent == 100)) "ON" else "OFF"
                statusTv.text = "DAC: ${if (top != null) "Ruyi Open" else "Idle"} | Rate: ${session.currentSampleRate} Hz | Bit-Perfect: $bp | Vol: ${session.currentVolumePercent}%\n$st"
                uiHandler.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = UsbAudioSession(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        statusTv = TextView(this).apply {
            text = "Status: Ready"
            textSize = 14f
        }
        volLabelTv = TextView(this).apply { text = "DAC HW Volume: 30%" }
        volSeek = SeekBar(this).apply {
            max = 100
            progress = 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) applyHwVol(progress)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val btnRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow1.addView(Button(this).apply { text = "Pick FLAC/WAV"; setOnClickListener { filePicker.launch(arrayOf("audio/*")) } })
        btnRow1.addView(Button(this).apply { text = "Stop + Rebind"; setOnClickListener { stopAndRebind() } })

        val btnRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow2.addView(Button(this).apply { text = "G1 DSP"; setOnClickListener { runProbe("g1") } })
        btnRow2.addView(Button(this).apply { text = "G3 Desc"; setOnClickListener { runProbe("g3") } })
        btnRow2.addView(Button(this).apply { text = "G4 44.1k"; setOnClickListener { runProbe("g4") } })
        btnRow2.addView(Button(this).apply { text = "G5 Rebind"; setOnClickListener { runProbe("g5") } })

        ytUrlEt = EditText(this).apply {
            hint = "Paste YouTube URL or Share..."
            setSingleLine(true)
        }
        val ytRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ytRow.addView(ytUrlEt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        ytRow.addView(Button(this).apply {
            text = "Play YT"
            setOnClickListener { playYouTubeUrl(ytUrlEt.text?.toString().orEmpty()) }
        })

        logTv = TextView(this).apply {
            textSize = 11f
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(logTv) }

        root.addView(statusTv)
        root.addView(volLabelTv)
        root.addView(volSeek)
        root.addView(btnRow1)
        root.addView(btnRow2)
        root.addView(ytRow)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        val permFilter = IntentFilter(UsbAudioSession.ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbPermReceiver, permFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbPermReceiver, permFilter)
        }

        bindService(Intent(this, BitPerfectPlaybackService::class.java), svcConn, Context.BIND_AUTO_CREATE)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            val text = i.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                uiHandler.post { ytUrlEt.setText(text) }
                playYouTubeUrl(text)
                return
            }
        }
        i.getStringExtra("ytUrl")?.let {
            uiHandler.post { ytUrlEt.setText(it) }
            playYouTubeUrl(it)
            return
        }
        i.getStringExtra("localPath")?.let {
            playLocalPath(it)
            return
        }
        val probe = i.getStringExtra("probe") ?: return
        runProbe(probe)
    }

    private fun runProbe(name: String) {
        bg.execute {
            when (name.lowercase()) {
                "g1" -> {
                    val res = SamsungDspController.runGateG1Test(applicationContext)
                    appendLog("=== GATE G1 ===\n$res")
                }
                "g3" -> {
                    val top = ensureOpenWithPermission() ?: return@execute
                    File(filesDir, "ruyi-descriptors.txt").writeText(top.reportText)
                    top.reportText.lines().forEach { Log.i(TAG, "G3: $it") }
                    Log.i(TAG, "G3_RESULT=PASS file=${File(filesDir, "ruyi-descriptors.txt").absolutePath}")
                    appendLog("=== GATE G3 ===\n${top.reportText}")
                }
                "g4" -> {
                    val top = ensureOpenWithPermission() ?: return@execute
                    val alt = session.configureFormat(44100, 16)
                    if (alt == null) {
                        Log.i(TAG, "G4_RESULT=FAIL configureFormat(44100,16)")
                        appendLog("G4_RESULT=FAIL configureFormat(44100,16)")
                        return@execute
                    }
                    val res = NativeUsbEngine.nativeRunSineProbe(
                        session.getFd(), alt.endpointAddress, 44100, alt.subslotSize,
                        alt.maxPacketSize, top.packetsPerSecond, 3000
                    )
                    Log.i(TAG, "G4_OUTPUT: $res")
                    Log.i(TAG, "G4_RESULT=PASS")
                    appendLog("=== GATE G4 (44.1kHz/16b) ===\n$res\nG4_RESULT=PASS")
                }
                "g5" -> {
                    val rebind = session.close(tryRebind = true)
                    Log.i(TAG, "G5_REBIND=$rebind")
                    Log.i(TAG, "G5_RESULT=DONE")
                    appendLog("=== GATE G5 REBIND ===\n$rebind")
                }
                "g6" -> {
                    val top = ensureOpenWithPermission() ?: return@execute
                    val sb = StringBuilder()
                    var allOk = true
                    val tests = listOf(Pair(48000, 16), Pair(96000, 24), Pair(192000, 24))
                    for ((rate, bits) in tests) {
                        val alt = session.configureFormat(rate, bits)
                        if (alt == null) {
                            allOk = false
                            val line = "rate=$rate bits=$bits -> FAIL configureFormat"
                            Log.i(TAG, "G6: $line")
                            sb.appendLine(line)
                            continue
                        }
                        val res = NativeUsbEngine.nativeRunSineProbe(
                            session.getFd(), alt.endpointAddress, rate, alt.subslotSize,
                            alt.maxPacketSize, top.packetsPerSecond, 1500
                        )
                        Log.i(TAG, "G6 ($rate/${bits}b): $res")
                        sb.appendLine("rate=$rate bits=$bits -> $res")
                    }
                    Log.i(TAG, "G6_RESULT=${if (allOk) "PASS" else "PARTIAL"}")
                    appendLog("=== GATE G6 ===\n$sb\nG6_RESULT=${if (allOk) "PASS" else "PARTIAL"}")
                }
                "stats" -> {
                    val st = NativeUsbEngine.nativeGetStats()
                    Log.i(TAG, "STATS: $st")
                    appendLog("STATS: $st")
                }
                "stop" -> {
                    stopAndRebind()
                }
            }
        }
    }

    private fun ensureOpenWithPermission(): Uac2Topology? {
        val dev = session.findRuyiDevice()
        if (dev == null) {
            Log.i(TAG, "USB_NO_DEVICE")
            appendLog("USB_NO_DEVICE: Kinera Celest Ruyi not found.")
            return null
        }
        if (!session.hasPermission(dev)) {
            Log.i(TAG, "USB_PERMISSION_REQUIRED")
            appendLog("USB_PERMISSION_REQUIRED: Asking user on screen...")
            uiHandler.post { session.requestPermission(dev) }
            return null
        }
        val top = session.openAndInspect()
        if (top == null) {
            Log.i(TAG, "USB_OPEN_FAILED")
            appendLog("USB_OPEN_FAILED")
        }
        return top
    }

    private fun playLocalUri(uri: Uri) {
        bg.execute {
            streamDecoder.stop()
            val top = ensureOpenWithPermission() ?: return@execute
            val name = queryFileName(uri)
            val isWav = name.endsWith(".wav", ignoreCase = true)
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                startPfdPlayback(name, isWav, pfd, top)
            }
        }
    }

    private fun playLocalPath(path: String) {
        bg.execute {
            streamDecoder.stop()
            val top = ensureOpenWithPermission() ?: return@execute
            val f = File(path)
            if (!f.exists()) {
                Log.e(TAG, "LOCAL_PLAY_FAIL missing file $path")
                appendLog("Missing file: $path")
                return@execute
            }
            val isWav = f.name.endsWith(".wav", ignoreCase = true)
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                startPfdPlayback(f.name, isWav, pfd, top)
            }
        }
    }

    private fun startPfdPlayback(name: String, isWav: Boolean, pfd: ParcelFileDescriptor, top: Uac2Topology) {
        NativeUsbEngine.nativeStop()
        val fd = pfd.fd
        val info = NativeUsbEngine.nativeProbeAudioFile(fd, isWav)
        val rate = info[0]
        val ch = info[1]
        val bits = info[2]
        if (rate <= 0 || ch != 2) {
            Log.e(TAG, "LOCAL_PLAY_FAIL $name rate=$rate ch=$ch bits=$bits")
            appendLog("Unsupported file $name: rate=$rate ch=$ch bits=$bits")
            return
        }
        val alt = session.configureFormat(rate, bits)
        if (alt == null) {
            Log.e(TAG, "LOCAL_PLAY_FAIL configureFormat($rate, $bits)")
            appendLog("Unsupported DAC config for $rate Hz / $bits-bit")
            return
        }
        uiHandler.post {
            startForegroundService(Intent(this, BitPerfectPlaybackService::class.java))
            svc?.startForegroundPlayback("$name ($rate Hz / $bits-bit)", session.currentVolumePercent)
            pendingStatsUpdate = true
            uiHandler.post(statsTicker)
        }
        NativeUsbEngine.nativeStartFilePlayback(
            fd, isWav, session.getFd(), alt.endpointAddress, rate, bits,
            alt.subslotSize, alt.maxPacketSize, top.packetsPerSecond
        )
        Log.i(
            TAG,
            "LOCAL_PLAY_START name=$name rate=$rate bits=$bits iface=${alt.ifaceId} alt=${alt.altSetting} usbBits=${alt.bitResolution} subslot=${alt.subslotSize}"
        )
        appendLog("Playing $name: $rate Hz / $bits-bit via iface=${alt.ifaceId} alt=${alt.altSetting} (USB=${alt.bitResolution}-bit)")
    }

    private fun playYouTubeUrl(sharedText: String) {
        bg.execute {
            streamDecoder.stop()
            ensureOpenWithPermission() ?: return@execute
            appendLog("Resolving YouTube audio...")
            try {
                val resolved = YouTubeResolver.resolve(sharedText)
                appendLog("Resolved itag=${resolved.itag} (${resolved.codec}, ${resolved.bitrateKbps}kbps): ${resolved.title}")
                streamDecoder.start(
                    streamUrl = resolved.streamUrl,
                    session = session,
                    onStarted = { rate, bits, alt ->
                        uiHandler.post {
                            startForegroundService(Intent(this, BitPerfectPlaybackService::class.java))
                            svc?.startForegroundPlayback("${resolved.title} (itag=${resolved.itag} ${rate}Hz/${bits}b)", session.currentVolumePercent)
                            pendingStatsUpdate = true
                            uiHandler.post(statsTicker)
                        }
                        appendLog("YT playing via iface=${alt.ifaceId} alt=${alt.altSetting} ($rate Hz / $bits-bit)")
                    },
                    onLog = { appendLog(it) },
                    onError = { err ->
                        Log.e(TAG, "YT_PLAY_ERROR: $err")
                        appendLog("YT error: $err")
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "YT_RESOLVE_ERROR: ${e.message}", e)
                appendLog("YouTube extract failed: ${e.message}")
            }
        }
    }

    private fun applyHwVol(percent: Int) {
        bg.execute {
            val db = session.setVolumePercent(percent)
            uiHandler.post {
                volLabelTv.text = if (db != null) "DAC HW Volume: $percent% (${"%.1f".format(db)} dB)" else "DAC HW Volume: $percent% (No FU)"
            }
        }
    }

    private fun stopAndRebind() {
        pendingStatsUpdate = false
        bg.execute {
            streamDecoder.stop()
            val rebind = session.close(tryRebind = true)
            uiHandler.post { svc?.stopForegroundPlayback() }
            Log.i(TAG, "STOP_REBIND=$rebind")
            appendLog("Stopped & rebound: $rebind")
        }
    }

    private fun queryFileName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
        }
        return uri.lastPathSegment ?: "audio"
    }

    private fun appendLog(msg: String) {
        uiHandler.post {
            logTv.append("$msg\n\n")
        }
    }

    override fun onDestroy() {
        pendingStatsUpdate = false
        uiHandler.removeCallbacks(statsTicker)
        streamDecoder.stop()
        runCatching { unregisterReceiver(usbPermReceiver) }
        if (svcBound) {
            unbindService(svcConn)
            svcBound = false
        }
        bg.shutdownNow()
        super.onDestroy()
    }
}
