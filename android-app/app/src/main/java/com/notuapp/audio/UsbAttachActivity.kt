package com.notuapp.audio

import android.app.Activity
import android.os.Bundle

class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread {
            SamsungDspController.setUsbDspClean(applicationContext)
        }.start()
        finish()
    }
}
