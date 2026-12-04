package com.diba.gateway.terminal.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.diba.gateway.terminal.core.TerminalCore
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun rememberClock(): Triple<String, String, String> {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(5000) } }
    val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
    val date = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH))
    val day = LocalDate.now().format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH))
    return if (now > 0) Triple(time, date, day) else Triple(time, date, day)
}

/** Near black, with a clock that drifts slowly so no pixel stays lit. The wordmark is as wide as the clock. */
@Composable
fun SaverScreen(core: TerminalCore) {
    val link by core.link.collectAsState()
    val latency by core.latency.collectAsState()
    val info by core.sync.info.collectAsState()
    val (time, date) = rememberClock()
    val t = rememberInfiniteTransition(label = "saver")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(38000, easing = LinearEasing), RepeatMode.Reverse), label = "drift")
    val breathe by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(2000), RepeatMode.Reverse), label = "breathe")

    // path through three resting points, in dp
    val (dx, dy) = if (drift < 0.5f) {
        val k = drift / 0.5f; (-26f + 48f * k) to (-34f + 52f * k)
    } else {
        val k = (drift - 0.5f) / 0.5f; (22f - 30f * k) to (18f + 28f * k)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF050A0D)).pointerInput(Unit) { detectTapGestures { core.touch() } }) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ConnPill(link, latency, Modifier.alpha(0.8f))
            Txt("${info.enrolled} faces", size = 11, color = Color(0xFF4F666E), mono = true)
        }
        Column(Modifier.align(Alignment.Center).graphicsLayer { translationX = dx.dp.toPx(); translationY = dy.dp.toPx() }.width(IntrinsicSize.Max),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DibaWordmark(Modifier.fillMaxWidth().alpha(0.88f))
            Box(Modifier.height(14.dp))
            if (core.settings.showClock) {
                Txt(time, size = 92, color = Color(0xFFDCEBEF), weight = FontWeight.Light, mono = true, spacing = -2.5f)
                Txt(date, size = 15, color = T.mute, spacing = 0.6f)
            }
            Row(Modifier.padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.size(18.dp)) {
                    val s = size.width / 24f
                    drawRoundRect(T.mute, androidx.compose.ui.geometry.Offset(5 * s, 3 * s), androidx.compose.ui.geometry.Size(14 * s, 18 * s), androidx.compose.ui.geometry.CornerRadius(2 * s), style = Stroke(2 * s))
                    drawCircle(T.mute, s, androidx.compose.ui.geometry.Offset(15 * s, 12 * s))
                }
                Txt(core.settings.doorName, size = 14, color = T.fg, weight = FontWeight.SemiBold)
                Txt("· ${core.settings.doorLabel}", size = 14, color = T.mute)
            }
        }
        Txt("Step in front of the camera", Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp).fillMaxWidth().alpha(breathe), size = 13, color = T.mute, align = TextAlign.Center)
    }
}
