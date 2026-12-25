package com.notuapp.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MediaCodecStreamDecoder {
    companion object {
        private const val TAG = "NotUappYt"
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36"
        private const val WINDOW_BYTES = 256 * 1024
        private const val MAX_DRAIN_WAIT_MS = 6000L
        private const val ENCODING_PCM_24BIT_PACKED_COMPAT = 21
        private const val ENCODING_PCM_32BIT_COMPAT = 22
    }

    @Volatile
    private var activeCancelToken: AtomicBoolean? = null

    @Volatile
    private var activeSource: HttpRangeDataSource? = null

    @Volatile
    private var paused = false

    @Volatile
    var isActive: Boolean = false
        private set

    @Volatile
    var isDraining: Boolean = false
        private set

    private val pendingSeekMs = AtomicLong(-1L)
    private var worker: Thread? = null

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
        if (NativeUsbEngine.isNativeLoaded) {
            NativeUsbEngine.nativeSetPaused(isPaused)
        }
    }

    fun seekToMs(positionMs: Long) {
        pendingSeekMs.set(positionMs.coerceAtLeast(0L))
    }

    @Synchronized
    fun stop() {
        activeCancelToken?.set(true)
        activeSource?.cancelActiveCall()
        paused = false
        isActive = false
        isDraining = false
        pendingSeekMs.set(-1L)
        if (NativeUsbEngine.isNativeLoaded) {
            NativeUsbEngine.nativeStop()
        }
        val t = worker
        worker = null
        t?.interrupt()
        if (t != null && t !== Thread.currentThread()) {
            t.join(2000)
        }
    }

    @Synchronized
    fun start(
        streamUrl: String,
        session: UsbAudioSession,
        onStarted: (rate: Int, bits: Int, alt: AltFormatInfo, durationMs: Long) -> Unit,
        onProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
        onCompleted: () -> Unit = {},
        onCancelled: () -> Unit = {},
        onLog: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        stop()
        val cancelToken = AtomicBoolean(false)
        activeCancelToken = cancelToken
        paused = false
        isActive = true
        pendingSeekMs.set(-1L)

        worker = thread(start = true, name = "NotUappYtDec") {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            var source: HttpRangeDataSource? = null
            var nativeStarted = false
            var completedNaturally = false
            var errorReported = false

            fun reportError(msg: String) {
                if (!errorReported && !cancelToken.get()) {
                    errorReported = true
                    onError(msg)
                }
            }

            try {
                val top = session.topology ?: session.openAndInspect()
                if (top == null) {
                    reportError("USB DAC session open failed")
                    return@thread
                }

                source = HttpRangeDataSource(YouTubeResolver.httpClient, streamUrl)
                activeSource = source
                extractor = MediaExtractor().apply { setDataSource(source) }

                var audioTrack = -1
                var trackFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("audio/")) {
                        audioTrack = i
                        trackFormat = fmt
                        break
                    }
                }
                if (audioTrack < 0 || trackFormat == null) {
                    reportError("No audio track found in stream")
                    return@thread
                }

                extractor.selectTrack(audioTrack)
                val durationMs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    trackFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
                } else 0L

                val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: "audio/mp4a-latm"
                if (mime.contains("mp4a", ignoreCase = true) || mime.contains("aac", ignoreCase = true)) {
                    trackFormat.setInteger(MediaFormat.KEY_AAC_DRC_EFFECT_TYPE, -1)
                    trackFormat.setInteger(MediaFormat.KEY_AAC_DRC_BOOST_FACTOR, 0)
                    trackFormat.setInteger(MediaFormat.KEY_AAC_DRC_ATTENUATION_FACTOR, 0)
                }
                trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

                var curRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else if (mime.contains("opus", ignoreCase = true)) {
                    48000
                } else {
                    44100
                }
                var curChannels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else 2
                var curPcmEnc = AudioFormat.ENCODING_PCM_16BIT

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(trackFormat, null, null, 0)
                    start()
                }

                fun ensureUsbStarted(outRate: Int, outCh: Int, outEnc: Int) {
                    if (nativeStarted || cancelToken.get()) return
                    NativeUsbEngine.nativeStop()
                    val alt = session.withClaimedSession { fd, _ ->
                        if (cancelToken.get()) return@withClaimedSession null
                        val chosen = session.configureFormat(outRate, 16)
                            ?: throw IOException("Unsupported DAC format for ${outRate}Hz/16-bit")
                        val ok = NativeUsbEngine.nativeStartPcmStream(
                            fd,
                            chosen.endpointAddress,
                            outRate,
                            chosen.subslotSize,
                            chosen.maxPacketSize,
                            chosen.packetsPerSecond
                        )
                        if (!ok) throw IOException("nativeStartPcmStream returned false")
                        chosen
                    } ?: run {
                        if (cancelToken.get()) return
                        throw IOException("USB DAC session closed before stream start")
                    }
                    if (cancelToken.get()) return
                    nativeStarted = true
                    Log.i(
                        TAG,
                        "YT_STREAM_STARTED mime=$mime rate=$outRate ch=$outCh enc=$outEnc alt=${alt.altSetting} subslot=${alt.subslotSize}"
                    )
                    onLog("YT stream started: $mime @ ${outRate}Hz/16b via iface=${alt.ifaceId} alt=${alt.altSetting} subslot=${alt.subslotSize}B")
                    onStarted(outRate, 16, alt, durationMs)
                }

                val info = MediaCodec.BufferInfo()
                var sawInputEof = false
                var sawOutputEof = false
                var lastProgressEmitMs = 0L

                while (!cancelToken.get() && !sawOutputEof) {
                    val seekTarget = pendingSeekMs.getAndSet(-1L)
                    if (seekTarget >= 0L) {
                        extractor.seekTo(seekTarget * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        codec.flush()
                        if (nativeStarted && NativeUsbEngine.isNativeLoaded) {
                            NativeUsbEngine.nativeFlushPcmStream()
                        }
                        sawInputEof = false
                        sawOutputEof = false
                        onProgress(seekTarget, durationMs)
                    }

                    if (paused) {
                        try {
                            Thread.sleep(40)
                        } catch (_: InterruptedException) {
                            break
                        }
                        continue
                    }

                    if (!sawInputEof) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(buf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEof = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) curRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) curChannels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                curPcmEnc = of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                            ensureUsbStarted(curRate, curChannels, curPcmEnc)
                        }
                        outIdx >= 0 -> {
                            ensureUsbStarted(curRate, curChannels, curPcmEnc)
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)!!
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val raw = ByteArray(info.size)
                                outBuf.get(raw)
                                val stereo16 = normalizeToStereo16Le(raw, curChannels, curPcmEnc)
                                val w = NativeUsbEngine.nativeWritePcmBytes(stereo16, 0, stereo16.size)
                                if (w < 0) {
                                    reportError("USB audio stream interrupted")
                                    codec.releaseOutputBuffer(outIdx, false)
                                    break
                                }
                                val posMs = info.presentationTimeUs / 1000L
                                if (posMs - lastProgressEmitMs >= 300L || posMs < lastProgressEmitMs) {
                                    lastProgressEmitMs = posMs
                                    onProgress(posMs, durationMs)
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEof = true
                                completedNaturally = true
                            }
                        }
                    }
                }

                if (completedNaturally && nativeStarted && !cancelToken.get() && NativeUsbEngine.isNativeLoaded) {
                    isDraining = true
                    NativeUsbEngine.nativeMarkPcmEof()
                    val deadline = System.currentTimeMillis() + MAX_DRAIN_WAIT_MS
                    while (!cancelToken.get() && System.currentTimeMillis() < deadline) {
                        val prog = NativeUsbEngine.nativeGetPlaybackProgress()
                        if (prog.size < 4 || prog[3] == 0L) break
                        try {
                            Thread.sleep(25)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                if (!cancelToken.get()) {
                    Log.e(TAG, "YT_STREAM_ERROR: ${e.message}", e)
                    reportError("${e.javaClass.simpleName}: ${e.message}")
                }
            } finally {
                if (activeSource === source) activeSource = null
                if (activeCancelToken === cancelToken) {
                    isActive = false
                    isDraining = false
                }
                if (completedNaturally && nativeStarted && !cancelToken.get() && NativeUsbEngine.isNativeLoaded) {
                    NativeUsbEngine.nativeMarkPcmEof()
                }
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor?.release() }
                runCatching { source?.close() }
                if (cancelToken.get()) {
                    if (!nativeStarted && !errorReported) {
                        onCancelled()
                    }
                } else if (!nativeStarted && !errorReported) {
                    onError("Playback aborted")
                } else if (completedNaturally && !errorReported) {
                    onCompleted()
                }
            }
        }
    }

    internal fun normalizeToStereo16Le(raw: ByteArray, channels: Int, pcmEncoding: Int): ByteArray {
        val safeCh = channels.coerceAtLeast(1)
        if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT && safeCh == 2) return raw
        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val floatSamples = raw.size / 4
            val frames = floatSamples / safeCh
            val out = ByteArray(frames * 4)
            var outOff = 0
            for (f in 0 until frames) {
                for (ch in 0 until 2) {
                    val srcCh = if (safeCh == 1) 0 else ch
                    val idx = (f * safeCh + srcCh) * 4
                    val bits = (raw[idx].toInt() and 0xFF) or
                        ((raw[idx + 1].toInt() and 0xFF) shl 8) or
                        ((raw[idx + 2].toInt() and 0xFF) shl 16) or
                        ((raw[idx + 3].toInt() and 0xFF) shl 24)
                    val decoded = Float.fromBits(bits)
                    val fl = if (decoded.isFinite()) decoded.coerceIn(-1f, 1f) else 0f
                    val s16 = (fl * 32767f).roundToInt().coerceIn(-32768, 32767)
                    out[outOff++] = (s16 and 0xFF).toByte()
                    out[outOff++] = ((s16 shr 8) and 0xFF).toByte()
                }
            }
            return out
        }
        if (pcmEncoding == AudioFormat.ENCODING_PCM_8BIT) {
            val frames = raw.size / safeCh
            val out = ByteArray(frames * 4)
            var outOff = 0
            for (f in 0 until frames) {
                for (ch in 0 until 2) {
                    val srcCh = if (safeCh == 1) 0 else ch
                    val s16 = ((raw[f * safeCh + srcCh].toInt() and 0xFF) - 128) shl 8
                    out[outOff++] = (s16 and 0xFF).toByte()
                    out[outOff++] = ((s16 shr 8) and 0xFF).toByte()
                }
            }
            return out
        }
        if (pcmEncoding == ENCODING_PCM_24BIT_PACKED_COMPAT) {
            val frames = raw.size / (3 * safeCh)
            val out = ByteArray(frames * 4)
            var outOff = 0
            for (f in 0 until frames) {
                for (ch in 0 until 2) {
                    val srcCh = if (safeCh == 1) 0 else ch
                    val idx = (f * safeCh + srcCh) * 3
                    out[outOff++] = raw[idx + 1]
                    out[outOff++] = raw[idx + 2]
                }
            }
            return out
        }
        if (pcmEncoding == ENCODING_PCM_32BIT_COMPAT) {
            val frames = raw.size / (4 * safeCh)
            val out = ByteArray(frames * 4)
            var outOff = 0
            for (f in 0 until frames) {
                for (ch in 0 until 2) {
                    val srcCh = if (safeCh == 1) 0 else ch
                    val idx = (f * safeCh + srcCh) * 4
                    out[outOff++] = raw[idx + 2]
                    out[outOff++] = raw[idx + 3]
                }
            }
            return out
        }
        val frames = raw.size / (2 * safeCh)
        val out = ByteArray(frames * 4)
        for (f in 0 until frames) {
            val l0 = raw[f * 2 * safeCh]
            val l1 = raw[f * 2 * safeCh + 1]
            val rIdx = if (safeCh >= 2) f * 2 * safeCh + 2 else f * 2 * safeCh
            out[f * 4] = l0
            out[f * 4 + 1] = l1
            out[f * 4 + 2] = raw[rIdx]
            out[f * 4 + 3] = raw[rIdx + 1]
        }
        return out
    }

    private class HttpRangeDataSource(
        private val client: OkHttpClient,
        private val url: String
    ) : MediaDataSource() {
        @Volatile
        private var totalSize: Long = -1L
        @Volatile
        private var activeCall: Call? = null
        private var windowStart: Long = -1L
        private var windowLen: Int = 0
        private var windowBuf: ByteArray = ByteArray(WINDOW_BYTES)

        fun cancelActiveCall() {
            activeCall?.cancel()
        }

        private fun readUpTo(stream: java.io.InputStream, dst: ByteArray, limit: Int): Int {
            var total = 0
            while (total < limit) {
                val n = stream.read(dst, total, limit - total)
                if (n <= 0) break
                total += n
            }
            return total
        }

        @Synchronized
        override fun getSize(): Long {
            if (totalSize >= 0) return totalSize
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-0")
                .build()
            val call = client.newCall(req)
            activeCall = call
            try {
                call.execute().use { resp ->
                    val cr = resp.header("Content-Range")
                    if (cr != null && cr.contains('/')) {
                        totalSize = cr.substringAfter('/').trim().toLongOrNull() ?: -1L
                    }
                    if (totalSize < 0 && resp.code == 200) {
                        totalSize = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    }
                    if (resp.isSuccessful && windowLen == 0) {
                        val bodyStream = resp.body?.byteStream()
                        if (bodyStream != null) {
                            if (windowBuf.size < WINDOW_BYTES) windowBuf = ByteArray(WINDOW_BYTES)
                            val readCount = readUpTo(bodyStream, windowBuf, WINDOW_BYTES)
                            if (readCount > 0) {
                                windowStart = 0L
                                windowLen = readCount
                            }
                        }
                    }
                }
            } finally {
                if (activeCall === call) activeCall = null
            }
            return totalSize
        }

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            val total = getSize()
            if (total in 0..position) return -1

            if (windowStart < 0 || position < windowStart || position >= windowStart + windowLen) {
                val endPos = if (total > 0) minOf(total - 1, position + WINDOW_BYTES - 1) else position + WINDOW_BYTES - 1
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Range", "bytes=$position-$endPos")
                    .build()
                val call = client.newCall(req)
                activeCall = call
                try {
                    call.execute().use { resp ->
                        if (resp.code == 200 && position > 0L) {
                            throw IOException("Server ignored Range header (HTTP 200 at offset $position)")
                        }
                        if (!resp.isSuccessful && resp.code != 206) {
                            throw IOException("HTTP ${resp.code} reading range $position-$endPos")
                        }
                        val bodyStream = resp.body?.byteStream() ?: return -1
                        if (windowBuf.size < WINDOW_BYTES) windowBuf = ByteArray(WINDOW_BYTES)
                        val readCount = readUpTo(bodyStream, windowBuf, WINDOW_BYTES)
                        if (readCount <= 0) return -1
                        windowStart = if (resp.code == 200) 0L else position
                        windowLen = readCount
                    }
                } finally {
                    if (activeCall === call) activeCall = null
                }
            }

            val rel = (position - windowStart).toInt()
            val avail = windowLen - rel
            if (avail <= 0) return -1
            val toCopy = minOf(size, avail)
            System.arraycopy(windowBuf, rel, buffer, offset, toCopy)
            return toCopy
        }

        @Synchronized
        override fun close() {
            activeCall?.cancel()
            activeCall = null
            windowBuf = ByteArray(0)
            windowLen = 0
        }
    }
}
