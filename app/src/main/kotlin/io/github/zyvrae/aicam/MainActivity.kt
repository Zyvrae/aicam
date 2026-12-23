package io.github.zyvrae.aicam

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zyvrae.aicam.debug.DebugTools
import io.github.zyvrae.aicam.debug.HasDebugTools
import io.github.zyvrae.aicam.design.LocalHaptics
import io.github.zyvrae.aicam.design.PhoneHaptics
import io.github.zyvrae.aicam.screen.finder.FinderScreen
import io.github.zyvrae.aicam.screen.finder.FinderState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        setContent {
            val haptics = remember { PhoneHaptics(this) }
            val scope = rememberCoroutineScope()
            val finder = remember { FinderState(scope, haptics) }
            var tools by remember { mutableStateOf(false) }
            CompositionLocalProvider(LocalHaptics provides haptics) {
                if (tools) {
                    BackHandler { tools = false }
                    DebugTools(finder) { tools = false }
                } else FinderScreen(finder, if (HasDebugTools) ({ tools = true }) else null)
            }
        }
    }
}
