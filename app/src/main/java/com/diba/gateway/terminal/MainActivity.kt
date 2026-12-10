package com.diba.gateway.terminal

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.diba.gateway.terminal.core.TerminalCore
import com.diba.gateway.terminal.ui.TerminalRoot

class MainActivity : ComponentActivity() {
    private val core: TerminalCore get() = (application as TerminalApp).core
    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) core.camera.start() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (!hasCamera()) askCamera.launch(Manifest.permission.CAMERA)
        setContent {
            val brightness by core.brightness.collectAsState()
            LaunchedEffect(brightness) { window.attributes = window.attributes.also { it.screenBrightness = brightness / 100f } }
            TerminalRoot(core)
        }
    }

    private fun hasCamera() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hideBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() { super.onResume(); hideBars(); core.applyKiosk(); if (hasCamera()) core.camera.start() }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); core.camera.restart() }
    override fun onPause() { core.camera.stop(); core.lightsOff(); super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideBars() }
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { core.touch(); return super.dispatchTouchEvent(ev) }
}
