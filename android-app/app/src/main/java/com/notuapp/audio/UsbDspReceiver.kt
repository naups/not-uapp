package com.notuapp.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log

class UsbDspReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

        if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED || action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
            if (device == null || device.vendorId != UsbAudioSession.RUYI_VID || device.productId != UsbAudioSession.RUYI_PID) return
        }

        val pending = goAsync()
        Thread {
            try {
                when (action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        Log.i(TAG, "USB_DEVICE_ATTACHED -> USB clean DSP")
                        SamsungDspController.setUsbDspClean(context)
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        Log.i(TAG, "USB_DEVICE_DETACHED -> restore everyday DSP")
                        SamsungDspController.restoreEverydayDsp(context)
                    }
                    Intent.ACTION_BOOT_COMPLETED -> {
                        val usbMgr = context.getSystemService(Context.USB_SERVICE) as UsbManager
                        val hasRuyi = usbMgr.deviceList.values.any {
                            it.vendorId == UsbAudioSession.RUYI_VID && it.productId == UsbAudioSession.RUYI_PID
                        }
                        if (hasRuyi) {
                            SamsungDspController.setUsbDspClean(context)
                        } else {
                            SamsungDspController.restoreEverydayDsp(context)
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
