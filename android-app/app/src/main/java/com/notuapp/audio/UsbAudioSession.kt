package com.notuapp.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import kotlin.math.roundToInt

class UsbAudioSession(private val context: Context) {
    companion object {
        private const val TAG = "NotUappUsb"
        const val ACTION_USB_PERMISSION = "com.notuapp.audio.USB_PERMISSION"
        const val RUYI_VID = 3034
        const val RUYI_PID = 19426

        fun isSupportedUsbAudioDevice(dev: UsbDevice): Boolean {
            if (dev.vendorId == RUYI_VID && dev.productId == RUYI_PID) return true
            for (i in 0 until dev.interfaceCount) {
                val iface = dev.getInterface(i)
                if (iface.interfaceClass != UsbConstants.USB_CLASS_AUDIO || iface.interfaceSubclass != 2) continue
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_OUT) {
                        return true
                    }
                }
            }
            return false
        }
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    @Volatile
    private var device: UsbDevice? = null
    @Volatile
    private var conn: UsbDeviceConnection? = null
    private var controlIface: UsbInterface? = null
    private var playbackIface: UsbInterface? = null
    private var lastAppliedVolPercent: Int = -1
    @Volatile
    var topology: Uac2Topology? = null
        private set
    @Volatile
    var currentSampleRate: Int = 0
        private set
    @Volatile
    var currentAlt: AltFormatInfo? = null
        private set
    @Volatile
    var currentVolumePercent: Int = 30
        private set
    @Volatile
    var currentVolumeDb: Double? = -46.1
        private set

    val isExclusiveClaimed: Boolean
        @Synchronized get() = conn != null
    val connectedDeviceName: String?
        @Synchronized get() = device?.productName ?: findRuyiDevice()?.productName

    fun findRuyiDevice(): UsbDevice? {
        return usbManager.deviceList.values.firstOrNull {
            it.vendorId == RUYI_VID && it.productId == RUYI_PID
        } ?: usbManager.deviceList.values.firstOrNull { isSupportedUsbAudioDevice(it) }
    }

    fun hasPermission(dev: UsbDevice): Boolean = usbManager.hasPermission(dev)

    fun requestPermission(dev: UsbDevice) {
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags)
        usbManager.requestPermission(dev, pi)
    }

    @Synchronized
    fun <T> withClaimedSession(block: (fd: Int, top: Uac2Topology) -> T): T? {
        val c = conn ?: return null
        val top = topology ?: return null
        val fd = c.fileDescriptor
        if (fd < 0) return null
        return block(fd, top)
    }

    @Synchronized
    fun matchesActiveDevice(detached: UsbDevice): Boolean {
        val active = device ?: return false
        return active.deviceName == detached.deviceName ||
            (active.vendorId == detached.vendorId && active.productId == detached.productId && active.deviceId == detached.deviceId)
    }

    @Synchronized
    fun openAndInspect(initialVolumeCap: Int = 30): Uac2Topology? {
        val dev = findRuyiDevice() ?: return null
        if (!usbManager.hasPermission(dev)) return null
        if (conn != null && device?.deviceName == dev.deviceName && topology != null) {
            return topology
        }
        close(tryRebind = false)

        val c = usbManager.openDevice(dev) ?: return null
        val speed = if (NativeUsbEngine.isNativeLoaded) {
            NativeUsbEngine.nativeGetUsbSpeed(c.fileDescriptor).let { if (it > 0) it else 3 }
        } else 3
        val parsed = Uac2DescriptorParser.parseAndProbe(c, dev, speed)

        val ifaces = (0 until dev.interfaceCount).map { dev.getInterface(it) }
        val ctlIf = ifaces.firstOrNull { it.id == parsed.controlIfaceId && it.alternateSetting == 0 }
        val pbIf = ifaces.firstOrNull { it.id == parsed.playbackIfaceId && it.alternateSetting == 0 }

        fun releaseAndRebindOnFailure(claimedCtl: UsbInterface?, claimedPb: UsbInterface?) {
            val fd = c.fileDescriptor
            claimedPb?.let {
                runCatching { c.releaseInterface(it) }
                if (NativeUsbEngine.isNativeLoaded) NativeUsbEngine.nativeConnectKernelDriver(fd, it.id)
            }
            val ctlId = claimedCtl?.id ?: parsed.controlIfaceId
            claimedCtl?.let { runCatching { c.releaseInterface(it) } }
            if (ctlId >= 0 && NativeUsbEngine.isNativeLoaded) {
                NativeUsbEngine.nativeConnectKernelDriver(fd, ctlId)
            }
            c.close()
        }

        if (ctlIf == null || pbIf == null) {
            Log.e(TAG, "Missing ctlIf(${parsed.controlIfaceId}) or pbIf(${parsed.playbackIfaceId})")
            c.close()
            return null
        }

        val okCtl = c.claimInterface(ctlIf, true)
        val okPb = c.claimInterface(pbIf, true)
        Log.i(TAG, "Claimed iface0=$okCtl iface${pbIf.id}=$okPb")
        if (!okCtl || !okPb) {
            releaseAndRebindOnFailure(if (okCtl) ctlIf else null, if (okPb) pbIf else null)
            return null
        }

        device = dev
        conn = c
        controlIface = ctlIf
        playbackIface = pbIf
        topology = parsed
        lastAppliedVolPercent = -1
        SamsungDspController.exclusiveActive = true

        if (parsed.featureUnitVolWritable) {
            setVolumePercent(initialVolumeCap.coerceIn(5, 100), force = true)
        }
        return parsed
    }

    @Synchronized
    fun configureFormat(targetRate: Int, desiredBits: Int): AltFormatInfo? {
        val c = conn ?: return null
        val dev = device ?: return null
        val top = topology ?: return null
        val pbBase = playbackIface ?: return null
        if (top.playbackClockSourceId <= 0) return null

        val chosen = top.altFormats.firstOrNull { it.bitResolution == desiredBits }
            ?: top.altFormats.minByOrNull { kotlin.math.abs(it.bitResolution - desiredBits) }
            ?: return null

        val pbZero = findAltInterface(dev, chosen.ifaceId, 0) ?: pbBase
        val pbTarget = findAltInterface(dev, chosen.ifaceId, chosen.altSetting) ?: return null

        c.setInterface(pbZero)

        val rateBytes = byteArrayOf(
            (targetRate and 0xFF).toByte(),
            ((targetRate shr 8) and 0xFF).toByte(),
            ((targetRate shr 16) and 0xFF).toByte(),
            ((targetRate shr 24) and 0xFF).toByte()
        )
        val setRet = c.controlTransfer(
            0x21, 0x01,
            0x0100,
            (top.playbackClockSourceId shl 8) or top.controlIfaceId,
            rateBytes, 4, 1000
        )

        val validBuf = ByteArray(1)
        val validRet = c.controlTransfer(
            0xA1, 0x01,
            0x0200,
            (top.playbackClockSourceId shl 8) or top.controlIfaceId,
            validBuf, 1, 1000
        )

        val getBuf = ByteArray(4)
        val getRet = c.controlTransfer(
            0xA1, 0x01,
            0x0100,
            (top.playbackClockSourceId shl 8) or top.controlIfaceId,
            getBuf, 4, 1000
        )
        val actualRate = if (getRet == 4) {
            (getBuf[0].toInt() and 0xFF) or
                ((getBuf[1].toInt() and 0xFF) shl 8) or
                ((getBuf[2].toInt() and 0xFF) shl 16) or
                ((getBuf[3].toInt() and 0xFF) shl 24)
        } else -1

        Log.i(TAG, "Clock SET_CUR($targetRate)=$setRet GET_CUR=$actualRate (ret=$getRet) valid=${validBuf[0].toInt() and 0xFF} (ret=$validRet)")

        c.setInterface(pbZero)
        if (actualRate != targetRate) {
            return null
        }
        val altOk = c.setInterface(pbTarget)
        Log.i(TAG, "Java setInterface(iface=${chosen.ifaceId}, alt=${chosen.altSetting}) -> $altOk")
        if (!altOk) {
            c.setInterface(pbZero)
            return null
        }
        currentSampleRate = actualRate
        currentAlt = chosen
        return chosen
    }

    private fun writeFeatureUnitVolumeAndMute(
        c: UsbDeviceConnection,
        top: Uac2Topology,
        targetRaw: Int,
        muted: Boolean
    ): Boolean {
        val bytes = byteArrayOf((targetRaw and 0xFF).toByte(), ((targetRaw shr 8) and 0xFF).toByte())
        val index = (top.playbackFeatureUnitId shl 8) or top.controlIfaceId
        val ch1 = c.controlTransfer(0x21, 0x01, 0x0201, index, bytes, 2, 500)
        val ch2 = c.controlTransfer(0x21, 0x01, 0x0202, index, bytes, 2, 500)
        val ch0 = c.controlTransfer(0x21, 0x01, 0x0200, index, bytes, 2, 500)
        if (top.featureUnitMuteWritable) {
            val muteBytes = byteArrayOf(if (muted) 1 else 0)
            c.controlTransfer(0x21, 0x01, 0x0101, index, muteBytes, 1, 500)
            c.controlTransfer(0x21, 0x01, 0x0102, index, muteBytes, 1, 500)
            c.controlTransfer(0x21, 0x01, 0x0100, index, muteBytes, 1, 500)
        }
        Log.i(TAG, "HW FU vol=$targetRaw (${targetRaw / 256.0} dB) muted=$muted ret=[ch0=$ch0,ch1=$ch1,ch2=$ch2]")
        return ch0 >= 0 || ch1 >= 0 || ch2 >= 0
    }

    @Synchronized
    fun setVolumePercent(percent: Int, force: Boolean = false): Double? {
        val clamped = percent.coerceIn(0, 100)
        val c = conn ?: run {
            currentVolumePercent = clamped
            return null
        }
        val top = topology ?: return null
        if (!top.featureUnitVolWritable || top.playbackFeatureUnitId <= 0) return null
        if (!force && clamped == lastAppliedVolPercent && currentVolumeDb != null) {
            return currentVolumeDb
        }

        val minRaw = top.volumeMinRaw
        val maxRaw = top.volumeMaxRaw
        val resRaw = if (top.volumeResRaw > 0) top.volumeResRaw else 1
        var targetRaw = (minRaw + ((maxRaw - minRaw) * (clamped / 100.0))).roundToInt()
        targetRaw = ((targetRaw - minRaw) / resRaw) * resRaw + minRaw
        targetRaw = targetRaw.coerceIn(minRaw, maxRaw)

        if (!writeFeatureUnitVolumeAndMute(c, top, targetRaw, muted = clamped == 0)) {
            return currentVolumeDb
        }
        currentVolumePercent = clamped
        lastAppliedVolPercent = clamped
        currentVolumeDb = targetRaw / 256.0
        return currentVolumeDb
    }

    private fun restoreHardwareVolumeForAlsa(c: UsbDeviceConnection, top: Uac2Topology) {
        if (!top.featureUnitVolWritable || top.playbackFeatureUnitId <= 0) return
        val ok = writeFeatureUnitVolumeAndMute(c, top, top.volumeMaxRaw, muted = false)
        Log.i(TAG, "HW Volume restore 100% (${top.volumeMaxRaw / 256.0} dB, unmuted) ok=$ok")
    }

    @Synchronized
    fun getHardwareInfo(): DacHardwareInfo {
        val dev = device ?: findRuyiDevice()
        val top = topology
        val connected = dev != null || conn != null
        val speedLabel = if (!connected) {
            "--"
        } else when (top?.busSpeed) {
            5 -> "5G SuperSpeed"
            3 -> "480M High-Speed"
            2 -> "12M Full-Speed"
            else -> "USB 2.0"
        }
        return DacHardwareInfo(
            connected = connected,
            deviceName = dev?.productName?.takeIf { it.isNotBlank() } ?: if (connected) "USB Audio DAC" else "No USB DAC",
            vid = dev?.vendorId ?: 0,
            pid = dev?.productId ?: 0,
            busSpeedLabel = speedLabel,
            isExclusiveClaimed = conn != null,
            ifaceId = currentAlt?.ifaceId ?: top?.playbackIfaceId ?: -1,
            altSetting = currentAlt?.altSetting ?: -1,
            clockSourceId = top?.playbackClockSourceId ?: -1,
            supportedRates = top?.supportedRates ?: emptyList(),
            featureUnitId = top?.playbackFeatureUnitId ?: -1,
            volMinDb = top?.takeIf { it.featureUnitVolWritable }?.let { it.volumeMinRaw / 256.0 },
            volMaxDb = top?.takeIf { it.featureUnitVolWritable }?.let { it.volumeMaxRaw / 256.0 },
            currentSampleRate = currentSampleRate,
            currentBitDepth = currentAlt?.bitResolution ?: 0
        )
    }

    @Synchronized
    fun getFd(): Int = conn?.fileDescriptor ?: -1

    @Synchronized
    fun close(tryRebind: Boolean): String {
        if (NativeUsbEngine.isNativeLoaded) {
            NativeUsbEngine.nativeStop()
        }
        val c = conn
        val pb = playbackIface
        val ctl = controlIface
        val top = topology
        val rebindMsg = StringBuilder()

        if (c != null) {
            if (tryRebind && top != null) {
                runCatching { restoreHardwareVolumeForAlsa(c, top) }
            }
            val fd = c.fileDescriptor
            pb?.let {
                runCatching {
                    val zero = device?.let { d -> findAltInterface(d, it.id, 0) } ?: it
                    c.setInterface(zero)
                }
                c.releaseInterface(it)
                if (tryRebind && NativeUsbEngine.isNativeLoaded) {
                    val rc = NativeUsbEngine.nativeConnectKernelDriver(fd, it.id)
                    rebindMsg.append("connect(iface${it.id})=$rc ")
                }
            }
            ctl?.let {
                c.releaseInterface(it)
                if (tryRebind && NativeUsbEngine.isNativeLoaded) {
                    val rc = NativeUsbEngine.nativeConnectKernelDriver(fd, it.id)
                    rebindMsg.append("connect(iface${it.id})=$rc ")
                }
            }
            c.close()
        }

        conn = null
        device = null
        controlIface = null
        playbackIface = null
        topology = null
        lastAppliedVolPercent = -1
        currentSampleRate = 0
        currentAlt = null
        SamsungDspController.exclusiveActive = false
        val out = rebindMsg.toString().trim()
        if (out.isNotEmpty()) Log.i(TAG, "Release/Rebind: $out")
        return out
    }

    private fun findAltInterface(dev: UsbDevice, ifaceId: Int, altSetting: Int): UsbInterface? {
        for (i in 0 until dev.interfaceCount) {
            val f = dev.getInterface(i)
            if (f.id == ifaceId && f.alternateSetting == altSetting) return f
        }
        return null
    }
}

fun Intent.usbDeviceExtra(): UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
    getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
} else {
    @Suppress("DEPRECATION")
    getParcelableExtra(UsbManager.EXTRA_DEVICE)
}
