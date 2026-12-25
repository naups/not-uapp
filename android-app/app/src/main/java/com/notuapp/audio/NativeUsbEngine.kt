package com.notuapp.audio

object NativeUsbEngine {
    val isNativeLoaded: Boolean = runCatching {
        System.loadLibrary("notuapp_usb")
        true
    }.getOrDefault(false)

    external fun nativeGetUsbSpeed(fd: Int): Int
    external fun nativeConnectKernelDriver(fd: Int, ifno: Int): Int
    external fun nativeStop()
    external fun nativeSetPaused(paused: Boolean)
    external fun nativeSeekMs(positionMs: Long)
    external fun nativeSetPeq(enabled: Boolean, gainsDb: FloatArray)
    external fun nativeGetPlaybackProgress(): LongArray

    external fun nativeRunSineProbe(
        fd: Int,
        endpoint: Int,
        sampleRate: Int,
        subslotBytes: Int,
        maxPacketSize: Int,
        packetsPerSec: Int,
        durationMs: Int
    ): String

    external fun nativeProbeAudioFile(fileFd: Int, isWav: Boolean): IntArray
    external fun nativeStartFilePlayback(
        fileFd: Int,
        isWav: Boolean,
        usbFd: Int,
        endpoint: Int,
        sampleRate: Int,
        srcBits: Int,
        usbSubslotBytes: Int,
        maxPacketSize: Int,
        packetsPerSec: Int
    ): Boolean

    external fun nativeStartPcmStream(
        usbFd: Int,
        endpoint: Int,
        sampleRate: Int,
        usbSubslotBytes: Int,
        maxPacketSize: Int,
        packetsPerSec: Int
    ): Boolean

    external fun nativeWritePcmBytes(data: ByteArray, offset: Int, length: Int): Int
    external fun nativeMarkPcmEof()
    external fun nativeFlushPcmStream()
    external fun nativeGetStats(): String
}
