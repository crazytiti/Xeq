package com.xeq.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.xeq.app.ui.MainScreen
import com.xeq.app.ui.XeqTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as XeqApp
        setContent {
            XeqTheme { MainScreen(app) }
        }
    }
}
