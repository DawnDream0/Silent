package io.github.dawndream0.silent.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

private val SilentCyan = Color(0xFF66CCFF)
private val OnSilentCyan = Color(0xFF06283D)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MiuixTheme(
                colors = if (isSystemInDarkTheme()) {
                    darkColorScheme(
                        primary = SilentCyan,
                        onPrimary = Color(0xFF00131F),
                        primaryVariant = SilentCyan,
                        onPrimaryVariant = Color(0xFF00131F),
                        primaryContainer = Color(0xFF00384D),
                        onPrimaryContainer = Color(0xFFB9EBFF),
                    )
                } else {
                    lightColorScheme(
                        primary = SilentCyan,
                        onPrimary = OnSilentCyan,
                        primaryVariant = SilentCyan,
                        onPrimaryVariant = OnSilentCyan,
                        primaryContainer = Color(0xFFD9F3FF),
                        onPrimaryContainer = OnSilentCyan,
                    )
                },
            ) {
                AppRoot(viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setForeground(true)
    }

    override fun onStop() {
        viewModel.setForeground(false)
        super.onStop()
    }
}
