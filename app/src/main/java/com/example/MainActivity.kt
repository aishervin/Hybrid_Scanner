package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.example.ui.MainScreen
import com.example.ui.ScannerViewModel
import com.example.ui.theme.HybridScannerTheme

class MainActivity : ComponentActivity() {
    private val viewModel: ScannerViewModel by lazy {
        ViewModelProvider(this)[ScannerViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            HybridScannerTheme {
                MainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        viewModel.persistNow()
    }

    override fun onStop() {
        super.onStop()
        viewModel.persistNow()
    }
}
