package com.droidshield.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.droidshield.app.ui.DroidShieldApp
import com.droidshield.app.ui.theme.DroidShieldTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DroidShieldViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            DroidShieldTheme(darkTheme = true) {
                DroidShieldApp(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshCompatibility()
    }
}

internal object WelcomeMessage {
    const val text = "DroidShield SOC"
}
