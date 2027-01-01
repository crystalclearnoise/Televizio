package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.di.AppContainer
import com.example.firebase.configureAppCheck
import com.example.ui.LumaTvApp
import com.example.ui.LumaTvViewModel
import com.example.ui.theme.LumaTVTheme

class MainActivity : ComponentActivity() {
    private val appContainer by lazy { AppContainer.getInstance(applicationContext) }
    private val viewModel: LumaTvViewModel by viewModels { LumaTvViewModel.factory(appContainer) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            LumaTVTheme(darkTheme = true) {
                LumaTvApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }

    override fun onStop() {
        super.onStop()
        viewModel.playerController.pause()
    }
}
