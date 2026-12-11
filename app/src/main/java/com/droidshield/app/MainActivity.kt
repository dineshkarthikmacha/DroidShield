package com.droidshield.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<TextView>(R.id.welcomeMessage).text = WelcomeMessage.text
    }
}

internal object WelcomeMessage {
    const val text = "DroidShield is ready."
}
