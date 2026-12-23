package io.github.zyvrae.aicam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.zyvrae.aicam.debug.DebugOverlay
import io.github.zyvrae.aicam.debug.DebugTools
import io.github.zyvrae.aicam.debug.HasDebugTools
import io.github.zyvrae.aicam.design.LocalHaptics
import io.github.zyvrae.aicam.design.PhoneHaptics
import io.github.zyvrae.aicam.engine.live.LiveCamera
import io.github.zyvrae.aicam.screen.finder.FinderScreen
import io.github.zyvrae.aicam.screen.finder.FinderState

class MainActivity : ComponentActivity() {
    private val camera by lazy { LiveCamera(this, this) }

    private fun allowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        setContent {
            val haptics = remember { PhoneHaptics(this) }
            val scope = rememberCoroutineScope()
            val finder = remember { FinderState(scope, haptics, camera = camera) }
            var tools by remember { mutableStateOf(false) }
            var allowed by remember { mutableStateOf(allowed()) }
            var asked by rememberSaveable { mutableStateOf(false) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
                allowed = yes
                if (yes) camera.start()
                // Android no longer shows its question after two refusals. Only settings can help then.
                else if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) openSettings()
                asked = true
            }
            LaunchedEffect(Unit) { if (!allowed && !asked) ask.launch(Manifest.permission.CAMERA) }
            // Runs on every return, so a permission given in settings is noticed.
            LifecycleStartEffect(finder) {
                allowed = allowed()
                if (allowed) camera.start()
                onStopOrDispose { finder.away() }
            }
            CompositionLocalProvider(LocalHaptics provides haptics) {
                Box {
                    FinderScreen(finder, if (allowed) null else ({ ask.launch(Manifest.permission.CAMERA) }), if (HasDebugTools) ({ tools = true }) else null)
                    DebugOverlay(finder)
                    // On top, not instead: a camera view that leaves the screen would have to start again.
                    if (tools) {
                        BackHandler { tools = false }
                        DebugTools(finder) { tools = false }
                    }
                }
            }
        }
    }

    private fun openSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    override fun onDestroy() {
        super.onDestroy()
        camera.close()
    }
}
