package com.diba.gateway.terminal.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.diba.gateway.terminal.core.TerminalCore
import com.diba.gateway.terminal.data.Screen

/** Design size of the short side of the screen, in dp. The RA08 panel (800 x 1280 at 320 dpi) is exactly this. */
private const val DESIGN_SHORT_SIDE = 400f

/**
 * Scales every dp and sp so the screen looks the same on any panel or monitor. A 1024 x 720 monitor at 160 dpi is 720 dp
 * on its short side, so everything is drawn 1.8 times bigger. The layouts then adapt to the shape that is left over.
 */
@Composable
fun TerminalRoot(core: TerminalCore) {
    val base = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(T.bg)) {
        val scale = (minOf(maxWidth, maxHeight).value / DESIGN_SHORT_SIDE).coerceIn(0.75f, 4f)
        CompositionLocalProvider(LocalDensity provides Density(base.density * scale, base.fontScale)) { Screens(core) }
    }
}

@Composable
private fun Screens(core: TerminalCore) {
    val screen by core.screen.collectAsState()
    var pinOpen by remember { mutableStateOf(false) }
    val pinRequest by core.pinRequest.collectAsState()
    // not set up yet: the PIN pad opens by itself at start, and the correct PIN leads to Connection
    val showPin = pinOpen || (pinRequest && screen == Screen.SCAN)
    LaunchedEffect(showPin) { core.setPinOpen(showPin) }
    BoxWithConstraints(Modifier.fillMaxSize().background(T.bg)) {
        val wide = maxWidth > maxHeight * 1.15f
        val density = LocalDensity.current
        if (screen != Screen.LOADING) CameraLayer(core)
        Crossfade(screen, animationSpec = tween(350), label = "screens") { s ->
            when (s) {
                Screen.LOADING -> LoadingScreen(core)
                Screen.SCAN -> ScanScreen(core) { pinOpen = true }
                Screen.SAVER -> SaverScreen(core)
                // settings hold a lot of text, so on a wide, short screen they are drawn smaller to keep more rows in view
                Screen.SETTINGS -> CompositionLocalProvider(LocalDensity provides if (wide) Density(density.density * 0.78f, density.fontScale) else density) {
                    // not set up yet: open straight on Connection
                    SettingsScreen(core, if (core.settings.isConfigured) null else "conn") { core.setScreen(Screen.SCAN) }
                }
            }
        }
        if (showPin) PinScreen({ core.settings.pin },
            onSuccess = { pinOpen = false; core.pinRequestHandled(); core.setScreen(Screen.SETTINGS) },
            onCancel = { pinOpen = false; core.pinRequestHandled() })
    }
}
