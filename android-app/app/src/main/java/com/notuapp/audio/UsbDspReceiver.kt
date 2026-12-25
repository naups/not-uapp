package com.notuapp.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.util.Log
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class UsbDspReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val device = intent.usbDeviceExtra()

        if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED || action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
            if (device == null || !UsbAudioSession.isSupportedUsbAudioDevice(device)) return
        }

        val appContext = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val settings = runCatching {
                    runBlocking { AppPreferencesRepository(appContext).settingsFlow.first() }
                }.getOrDefault(UserAppSettings())
                val usbPresetIdx = DspEqPreset.fromKey(settings.usbDacPresetKey, DspEqPreset.OFF_BIT_PERFECT).samsungPresetIndex
                val speakerPresetIdx = DspEqPreset.fromKey(settings.speakerPresetKey, DspEqPreset.BASS_PLUS).samsungPresetIndex

                when (action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        if (settings.autoUsbDspClean) {
                            Log.i(TAG, "USB_DEVICE_ATTACHED -> USB clean DSP (eqIdx=$usbPresetIdx)")
                            SamsungDspController.setUsbCleanWithoutResettingPreset(appContext, usbPresetIdx)
                        }
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        val usbMgr = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
                        val stillAttached = usbMgr.deviceList.values.any {
                            it.deviceName != device?.deviceName && UsbAudioSession.isSupportedUsbAudioDevice(it)
                        }
                        if (!stillAttached && settings.autoRestoreEveryday) {
                            Log.i(TAG, "USB_DEVICE_DETACHED -> restore everyday DSP (eqIdx=$speakerPresetIdx)")
                            SamsungDspController.restoreEverydayDspWithPreset(appContext, speakerPresetIdx, force = true)
                        }
                    }
                    Intent.ACTION_BOOT_COMPLETED -> {
                        val usbMgr = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
                        val hasDac = usbMgr.deviceList.values.any { UsbAudioSession.isSupportedUsbAudioDevice(it) }
                        if (hasDac && settings.autoUsbDspClean) {
                            SamsungDspController.setUsbCleanWithoutResettingPreset(appContext, usbPresetIdx)
                        } else if (!hasDac && settings.autoRestoreEveryday) {
                            SamsungDspController.restoreEverydayDspWithPreset(appContext, speakerPresetIdx)
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "NotUappReceiver"
    }
}
