package com.kotekompotek.osbus

import android.app.Application
import org.osmdroid.config.Configuration

class OnayBusApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().apply {
            load(applicationContext, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = "com.kotekompotek.osbus/1.0"
        }
    }
}
