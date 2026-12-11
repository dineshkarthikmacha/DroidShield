package com.droidshield.app

import android.app.Application
import com.droidshield.notifications.AlertNotifier

class DroidShieldApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AlertNotifier.ensureChannels(this)
    }
}
