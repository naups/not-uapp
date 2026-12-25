package com.notuapp.audio

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection

data class AltFormatInfo(
    val ifaceId: Int,
    val altSetting: Int,
    val endpointAddress: Int,
    val maxPacketSize: Int,
    val bmAttributes: Int,
    val bInterval: Int,
    val bFormatType: Int,
    val nrChannels: Int,
    val subslotSize: Int,
    val bitResolution: Int,
    val packetsPerSecond: Int = 8000
)

data class Uac2Topology(
    val controlIfaceId: Int,
    val playbackIfaceId: Int,
    val playbackEndpointAddr: Int,
    val playbackClockSourceId: Int,
    val playbackFeatureUnitId: Int,
    val featureUnitVolWritable: Boolean,
    val featureUnitMuteWritable: Boolean,
    val supportedRates: List<Int>,
    val altFormats: List<AltFormatInfo>,
    val busSpeed: Int,
    val packetsPerSecond: Int,
    val volumeMinRaw: Int,
    val volumeMaxRaw: Int,
    val volumeResRaw: Int,
    val volumeCurRaw: Int,
    val reportText: String
)

object Uac2DescriptorParser {
    private const val USB_DT_INTERFACE = 0x04
    private const val USB_DT_ENDPOINT = 0x05
    private const val USB_DT_CS_INTERFACE = 0x24

    private const val AC_INPUT_TERMINAL = 0x02
    private const val AC_OUTPUT_TERMINAL = 0x03
    private const val AC_MIXER_UNIT = 0x04
    private const val AC_SELECTOR_UNIT = 0x05
    private const val AC_FEATURE_UNIT = 0x06
    private const val AC_CLOCK_SOURCE = 0x0A
    private const val AC_CLOCK_SELECTOR = 0x0B

    private const val AS_GENERAL = 0x01
    private const val AS_FORMAT_TYPE = 0x02

    private data class InputTerm(val id: Int, val termType: Int, val clockId: Int)
    private data class OutputTerm(val id: Int, val termType: Int, val sourceId: Int, val clockId: Int)
    private data class FeatureUnit(
        val id: Int,
        val sourceId: Int,
        val ch0Ctrl: Int,
        val ch1Ctrl: Int
    )
    private data class ClockSource(val id: Int, val attributes: Int, val controls: Int)
    private data class ClockSelector(val id: Int, val pinClockIds: List<Int>)

    fun parseAndProbe(conn: UsbDeviceConnection, device: UsbDevice, speedFromKernel: Int): Uac2Topology {
        val raw = conn.rawDescriptors ?: ByteArray(0)
        val sb = StringBuilder()
        sb.appendLine("=== Raw USB Descriptor Dump (${raw.size} bytes) ===")
        sb.appendLine("Device: ${device.productName} | VID=0x${device.vendorId.toString(16)} PID=0x${device.productId.toString(16)}")
        sb.appendLine("Kernel speed=$speedFromKernel (2=FULL_12M, 3=HIGH_480M)")

        var controlIfaceId = -1
        val inputTerms = mutableMapOf<Int, InputTerm>()
        val outputTerms = mutableListOf<OutputTerm>()
        val featureUnits = mutableMapOf<Int, FeatureUnit>()
        val mixerSources = mutableMapOf<Int, List<Int>>()
        val clockSources = mutableMapOf<Int, ClockSource>()
        val clockSelectors = mutableMapOf<Int, ClockSelector>()

        data class RawAlt(
            val ifaceId: Int,
            val altSetting: Int,
            var terminalLink: Int = -1,
            var formatType: Int = 0,
            var bmFormats: Int = 0,
            var nrChannels: Int = 2,
            var subslotSize: Int = 0,
            var bitResolution: Int = 0,
            var epAddr: Int = -1,
            var epAttr: Int = 0,
            var maxPkt: Int = 0,
            var interval: Int = 1
        )
        val altMap = linkedMapOf<Pair<Int, Int>, RawAlt>()

        var curClass = -1
        var curSubClass = -1
        var curIface = -1
        var curAlt = 0
        var i = 0
        var idx = 0

        while (i + 1 < raw.size) {
            val len = raw[i].toInt() and 0xFF
            if (len < 2 || i + len > raw.size) break
            val type = raw[i + 1].toInt() and 0xFF
            val slice = raw.copyOfRange(i, i + len)
            val hex = slice.joinToString(" ") { "%02X".format(it) }

            when (type) {
                USB_DT_INTERFACE -> if (len >= 9) {
                    curIface = raw[i + 2].toInt() and 0xFF
                    curAlt = raw[i + 3].toInt() and 0xFF
                    curClass = raw[i + 5].toInt() and 0xFF
                    curSubClass = raw[i + 6].toInt() and 0xFF
                    val proto = raw[i + 7].toInt() and 0xFF
                    if (curClass == 1 && curSubClass == 1) controlIfaceId = curIface
                    if (curClass == 1 && curSubClass == 2 && curAlt > 0) {
                        altMap[Pair(curIface, curAlt)] = RawAlt(curIface, curAlt)
                    }
                    sb.appendLine("[$idx] IFACE id=$curIface alt=$curAlt class=$curClass sub=$curSubClass proto=$proto | $hex")
                }
                USB_DT_ENDPOINT -> if (len >= 7 && curClass == 1 && curSubClass == 2 && curAlt > 0) {
                    val epAddr = raw[i + 2].toInt() and 0xFF
                    val epAttr = raw[i + 3].toInt() and 0xFF
                    val rawMaxPkt = (raw[i + 4].toInt() and 0xFF) or ((raw[i + 5].toInt() and 0xFF) shl 8)
                    val maxPkt = if (speedFromKernel >= 3) {
                        (rawMaxPkt and 0x07FF) * (1 + ((rawMaxPkt shr 11) and 0x03))
                    } else {
                        rawMaxPkt and 0x07FF
                    }
                    val interval = raw[i + 6].toInt() and 0xFF
                    altMap[Pair(curIface, curAlt)]?.let {
                        if ((epAddr and 0x80) == 0 && (epAttr and 0x03) == 1) {
                            it.epAddr = epAddr
                            it.epAttr = epAttr
                            it.maxPkt = maxPkt
                            it.interval = interval
                        }
                    }
                    sb.appendLine("[$idx]   EP addr=0x${epAddr.toString(16)} attr=$epAttr maxPkt=$maxPkt (raw=$rawMaxPkt) interval=$interval | $hex")
                }
                USB_DT_CS_INTERFACE -> if (len >= 3) {
                    val subtype = raw[i + 2].toInt() and 0xFF
                    if (curClass == 1 && curSubClass == 1) {
                        when (subtype) {
                            AC_INPUT_TERMINAL -> if (len >= 9) {
                                val id = raw[i + 3].toInt() and 0xFF
                                val ttype = (raw[i + 4].toInt() and 0xFF) or ((raw[i + 5].toInt() and 0xFF) shl 8)
                                val cSrc = raw[i + 7].toInt() and 0xFF
                                inputTerms[id] = InputTerm(id, ttype, cSrc)
                                sb.appendLine("[$idx]   AC_INPUT_TERMINAL id=$id type=0x${ttype.toString(16)} cSourceId=$cSrc | $hex")
                            }
                            AC_OUTPUT_TERMINAL -> if (len >= 9) {
                                val id = raw[i + 3].toInt() and 0xFF
                                val ttype = (raw[i + 4].toInt() and 0xFF) or ((raw[i + 5].toInt() and 0xFF) shl 8)
                                val src = raw[i + 7].toInt() and 0xFF
                                val cSrc = raw[i + 8].toInt() and 0xFF
                                outputTerms.add(OutputTerm(id, ttype, src, cSrc))
                                sb.appendLine("[$idx]   AC_OUTPUT_TERMINAL id=$id type=0x${ttype.toString(16)} srcId=$src cSourceId=$cSrc | $hex")
                            }
                            AC_MIXER_UNIT, AC_SELECTOR_UNIT -> if (len >= 6) {
                                val id = raw[i + 3].toInt() and 0xFF
                                val nrIn = raw[i + 4].toInt() and 0xFF
                                val pins = (0 until nrIn).mapNotNull { k ->
                                    if (5 + k < len) raw[i + 5 + k].toInt() and 0xFF else null
                                }
                                mixerSources[id] = pins
                                sb.appendLine("[$idx]   AC_MIXER/SEL id=$id pins=$pins | $hex")
                            }
                            AC_FEATURE_UNIT -> if (len >= 10) {
                                val id = raw[i + 3].toInt() and 0xFF
                                val src = raw[i + 4].toInt() and 0xFF
                                val ch0 = le32(raw, i + 5)
                                val ch1 = if (len >= 14) le32(raw, i + 9) else 0
                                featureUnits[id] = FeatureUnit(id, src, ch0, ch1)
                                sb.appendLine("[$idx]   AC_FEATURE_UNIT id=$id srcId=$src ch0=0x${ch0.toString(16)} ch1=0x${ch1.toString(16)} | $hex")
                            }
                            AC_CLOCK_SOURCE -> if (len >= 8) {
                                val id = raw[i + 3].toInt() and 0xFF
                                val attr = raw[i + 4].toInt() and 0xFF
                                val ctrl = raw[i + 5].toInt() and 0xFF
                                clockSources[id] = ClockSource(id, attr, ctrl)
                                sb.appendLine("[$idx]   AC_CLOCK_SOURCE bClockID=$id attr=0x${attr.toString(16)} bmControls=0x${ctrl.toString(16)} | $hex")
                            }
                            AC_CLOCK_SELECTOR -> if (len >= 7) {
                                val id = raw[i + 3].toInt() and 0xFF
                                val nrPins = raw[i + 4].toInt() and 0xFF
                                val pins = (0 until nrPins).mapNotNull { k ->
                                    if (5 + k < len) raw[i + 5 + k].toInt() and 0xFF else null
                                }
                                clockSelectors[id] = ClockSelector(id, pins)
                                sb.appendLine("[$idx]   AC_CLOCK_SELECTOR id=$id pins=$pins | $hex")
                            }
                            else -> sb.appendLine("[$idx]   AC_CS subtype=0x${subtype.toString(16)} | $hex")
                        }
                    } else if (curClass == 1 && curSubClass == 2 && curAlt > 0) {
                        altMap[Pair(curIface, curAlt)]?.let { alt ->
                            if (subtype == AS_GENERAL && len >= 16) {
                                alt.terminalLink = raw[i + 3].toInt() and 0xFF
                                alt.formatType = raw[i + 5].toInt() and 0xFF
                                alt.bmFormats = le32(raw, i + 6)
                                alt.nrChannels = raw[i + 10].toInt() and 0xFF
                                sb.appendLine("[$idx]   AS_GENERAL termLink=${alt.terminalLink} fmtType=${alt.formatType} bmFormats=0x${alt.bmFormats.toString(16)} ch=${alt.nrChannels} | $hex")
                            } else if (subtype == AS_FORMAT_TYPE && len >= 6) {
                                alt.formatType = raw[i + 3].toInt() and 0xFF
                                alt.subslotSize = raw[i + 4].toInt() and 0xFF
                                alt.bitResolution = raw[i + 5].toInt() and 0xFF
                                sb.appendLine("[$idx]   AS_FORMAT_TYPE fmt=${alt.formatType} subslot=${alt.subslotSize} bits=${alt.bitResolution} | $hex")
                            } else {
                                sb.appendLine("[$idx]   AS_CS subtype=0x${subtype.toString(16)} | $hex")
                            }
                        }
                    }
                }
            }
            i += len
            idx++
        }

        val pcmCandidates = altMap.values.filter {
            it.epAddr > 0 &&
                it.formatType == 1 &&
                (it.bmFormats and 0x01) != 0 &&
                it.nrChannels == 2 &&
                it.subslotSize in 2..4 &&
                it.maxPkt > 0
        }
        val playbackIfaceId = pcmCandidates.firstOrNull()?.ifaceId ?: -1
        val playbackAlts = pcmCandidates.filter { it.ifaceId == playbackIfaceId }
        val playbackEpAddr = playbackAlts.firstOrNull()?.epAddr ?: -1
        val termLink = playbackAlts.firstOrNull()?.terminalLink ?: -1

        // Resolve Playback Clock Source ID from AS_GENERAL.bTerminalLink -> InputTerminal -> bCSourceID
        val inTerm = inputTerms[termLink]
        var clockSourceId = inTerm?.clockId ?: -1
        if (clockSelectors.containsKey(clockSourceId)) {
            clockSourceId = clockSelectors[clockSourceId]?.pinClockIds?.firstOrNull() ?: clockSourceId
        }
        if (clockSourceId == -1) {
            clockSourceId = clockSources.keys.firstOrNull() ?: -1
        }

        // Resolve Playback Feature Unit reachable between OutputTerminal and termLink
        fun reachableUnitsFrom(src: Int): List<Int> {
            val out = mutableListOf<Int>()
            val visited = mutableSetOf<Int>()
            fun walk(id: Int) {
                if (!visited.add(id)) return
                out.add(id)
                featureUnits[id]?.let { walk(it.sourceId) }
                mixerSources[id]?.forEach { walk(it) }
            }
            walk(src)
            return out
        }

        var featureUnitId = -1
        for (ot in outputTerms) {
            if (ot.termType != 0x0101) { // Not USB Streaming OUT (i.e. headphone/speaker output terminal)
                val chain = reachableUnitsFrom(ot.sourceId)
                if (termLink in chain) {
                    featureUnitId = chain.firstOrNull { featureUnits.containsKey(it) } ?: -1
                    if (featureUnitId != -1) break
                }
            }
        }
        val fu = featureUnits[featureUnitId]
        val chCtrl = if (fu != null) (fu.ch0Ctrl or fu.ch1Ctrl) else 0
        val muteWritable = (chCtrl and 0x03) == 0x03
        var volWritable = ((chCtrl shr 2) and 0x03) == 0x03

        if (controlIfaceId < 0) controlIfaceId = 0

        // Claim iface 0 briefly (if needed) just to read UAC2 GET_RANGE for G3 diagnostics
        val ctlObj = (0 until device.interfaceCount).map { device.getInterface(it) }.firstOrNull { it.id == controlIfaceId }
        ctlObj?.let { conn.claimInterface(it, true) }

        val rates = mutableListOf<Int>()
        if (clockSourceId > 0) {
            val buf = ByteArray(256)
            val len = conn.controlTransfer(
                0xA1, 0x02, // GET_RANGE
                (0x01 shl 8) or 0x00, // CS_SAM_FREQ_CONTROL
                (clockSourceId shl 8) or controlIfaceId,
                buf, buf.size, 1000
            )
            if (len >= 2) {
                val nSub = (buf[0].toInt() and 0xFF) or ((buf[1].toInt() and 0xFF) shl 8)
                val stdRates = intArrayOf(44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000)
                var pos = 2
                for (r in 0 until nSub) {
                    if (pos + 12 <= len) {
                        val rMin = le32(buf, pos)
                        val rMax = le32(buf, pos + 4)
                        val rRes = le32(buf, pos + 8)
                        rates.add(rMin)
                        if (rMax > rMin) {
                            if (rRes > 0) {
                                for (sr in stdRates) {
                                    if (sr in rMin..rMax && (sr - rMin) % rRes == 0) rates.add(sr)
                                }
                            }
                            rates.add(rMax)
                        }
                        pos += 12
                    }
                }
            }
            val uniqueSorted = rates.distinct().sorted()
            rates.clear()
            rates.addAll(uniqueSorted)
            sb.appendLine("ClockSource GET_RANGE (id=$clockSourceId, len=$len): rates=$rates")
        }

        var volMin = 0
        var volMax = 0
        var volRes = 0
        var volCur = 0
        if (featureUnitId > 0 && volWritable) {
            val ch = if (((fu!!.ch0Ctrl shr 2) and 0x03) == 0x03) 0 else 1
            val rBuf = ByteArray(16)
            val rLen = conn.controlTransfer(
                0xA1, 0x02,
                (0x02 shl 8) or ch, // FU_VOLUME_CONTROL
                (featureUnitId shl 8) or controlIfaceId,
                rBuf, rBuf.size, 1000
            )
            if (rLen >= 8) {
                volMin = le16Signed(rBuf, 2)
                volMax = le16Signed(rBuf, 4)
                volRes = (rBuf[6].toInt() and 0xFF) or ((rBuf[7].toInt() and 0xFF) shl 8)
            }
            if (rLen < 8 || volMin >= volMax) {
                volWritable = false
                sb.appendLine("FeatureUnit GET_RANGE Vol invalid (rLen=$rLen min=$volMin max=$volMax); disabling HW vol")
            } else {
                val cBuf = ByteArray(2)
                val cLen = conn.controlTransfer(
                    0xA1, 0x01, // GET_CUR
                    (0x02 shl 8) or ch,
                    (featureUnitId shl 8) or controlIfaceId,
                    cBuf, cBuf.size, 1000
                )
                if (cLen >= 2) {
                    volCur = le16Signed(cBuf, 0)
                }
                sb.appendLine("FeatureUnit GET_RANGE Vol (id=$featureUnitId ch=$ch rLen=$rLen): min=$volMin (${volMin / 256.0} dB) max=$volMax (${volMax / 256.0} dB) res=$volRes cur=$volCur (${volCur / 256.0} dB)")
            }
        }

        fun packetsPerSecForInterval(interval: Int): Int {
            val shift = (interval - 1).coerceIn(0, 7)
            return if (speedFromKernel >= 3) 8000 / (1 shl shift) else 1000 / (1 shl shift)
        }

        val altList = playbackAlts.map {
            AltFormatInfo(
                it.ifaceId, it.altSetting, it.epAddr, it.maxPkt, it.epAttr,
                it.interval, it.formatType, it.nrChannels, it.subslotSize, it.bitResolution,
                packetsPerSecond = packetsPerSecForInterval(it.interval)
            )
        }
        val packetsPerSec = altList.firstOrNull()?.packetsPerSecond ?: if (speedFromKernel >= 3) 8000 else 1000

        sb.appendLine("=== Summary ===")
        sb.appendLine("controlIface=$controlIfaceId playbackIface=$playbackIfaceId epOut=0x${playbackEpAddr.toString(16)}")
        sb.appendLine("playbackClockSourceId=$clockSourceId featureUnitId=$featureUnitId volWritable=$volWritable muteWritable=$muteWritable")
        sb.appendLine("packetsPerSec=$packetsPerSec supportedRates=$rates")
        altList.forEach {
            sb.appendLine("  alt=${it.altSetting} bits=${it.bitResolution} subslot=${it.subslotSize}B maxPkt=${it.maxPacketSize} attr=${it.bmAttributes} int=${it.bInterval}")
        }

        return Uac2Topology(
            controlIfaceId = controlIfaceId,
            playbackIfaceId = playbackIfaceId,
            playbackEndpointAddr = playbackEpAddr,
            playbackClockSourceId = clockSourceId,
            playbackFeatureUnitId = featureUnitId,
            featureUnitVolWritable = volWritable,
            featureUnitMuteWritable = muteWritable,
            supportedRates = rates,
            altFormats = altList,
            busSpeed = speedFromKernel,
            packetsPerSecond = packetsPerSec,
            volumeMinRaw = volMin,
            volumeMaxRaw = volMax,
            volumeResRaw = volRes,
            volumeCurRaw = volCur,
            reportText = sb.toString()
        )
    }

    private fun le32(b: ByteArray, off: Int): Int {
        return (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)
    }

    private fun le16Signed(b: ByteArray, off: Int): Int {
        val u = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
        return u.toShort().toInt()
    }
}
