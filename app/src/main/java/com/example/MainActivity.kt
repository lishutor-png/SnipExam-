package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.di.DefaultAppContainer
import com.example.ui.navigation.ExamGuardNavHost
import com.example.ui.theme.ExamGuardTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
            )
        }

        val appContainer = (application as? ExamGuardApp)?.container
            ?: DefaultAppContainer(applicationContext)

        setContent {
            ExamGuardTheme {
                ExamGuardNavHost(appContainer = appContainer)
            }
        }
    }
}
