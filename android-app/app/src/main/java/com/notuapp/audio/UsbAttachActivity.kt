package com.notuapp.audio

import android.app.Activity
import android.hardware.usb.UsbManager
import android.os.Bundle

class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device = intent?.usbDeviceExtra()
            if (device != null && UsbAudioSession.isSupportedUsbAudioDevice(device)) {
                runCatching {
                    NotUappRuntime.get(applicationContext).controller.refreshHardwareStatus()
                }
            }
        }
        finish()
    }
}
