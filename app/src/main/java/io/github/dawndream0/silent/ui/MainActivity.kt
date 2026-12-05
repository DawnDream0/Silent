package io.github.dawndream0.silent.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

private val SilentCyan = Color(0xFF66CCFF)
private val OnSilentCyan = Color(0xFF06283D)

class MainActivity : ComponentActivity() {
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
                val viewModel: MainViewModel = viewModel()
                AppRoot(viewModel)
            }
        }
    }
}
