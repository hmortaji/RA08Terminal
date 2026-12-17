package com.diba.gateway.terminal.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.diba.gateway.terminal.core.SaverBackground
import com.diba.gateway.terminal.core.TerminalCore
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

/** Short date for the scanning screen, such as THU 10 DEC. */
@Composable
fun rememberShortDate(): String {
    var now by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = LocalDate.now() } }
    return now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)).uppercase()
}

@Composable
fun rememberClock(clock24: Boolean = true): Triple<String, String, String> {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(5000) } }
    val time = LocalTime.now().format(DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", Locale.ENGLISH))
    val date = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH))
    val day = LocalDate.now().format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH))
    return if (now > 0) Triple(time, date, day) else Triple(time, date, day)
}

/** How often the logo and clock move to a new place on the screensaver. */
private const val MOVE_EVERY_MS = 10_000L

/**
 * Near black, with the logo and clock moved to a new random place every 10 seconds so no pixel stays lit.
 * They fade out, move and fade back in, and always stay clear of the status row and the hint at the bottom.
 * The wordmark is as wide as the clock.
 */
@Composable
fun SaverScreen(core: TerminalCore) {
    val link by core.link.collectAsState()
    val bg by core.saverBackground.state.collectAsState()
    val (time, date) = rememberClock(core.settings.clock24)
    val t = rememberInfiniteTransition(label = "saver")
    val breathe by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(2000), RepeatMode.Reverse), label = "breathe")

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF050A0D)).pointerInput(Unit) { detectTapGestures { core.touch() } }) {
        val density = LocalDensity.current
        val area = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
        val top = with(density) { 56.dp.roundToPx() }      // below the status row
        val bottom = with(density) { 72.dp.roundToPx() }   // above "Step in front of the camera"
        var block by remember { mutableStateOf(IntSize.Zero) }
        var pos by remember { mutableStateOf<IntOffset?>(null) }
        val fade = remember { Animatable(1f) }

        // With a background, the picture shows for the set time with a small logo, time, date and door strip on top,
        // then the plain clock screen (black, drifting logo and clock) for a few seconds, cross-faded.
        // [clockShown] is 1 on the clock screen and 0 on the picture; without a background it stays 1.
        val ready = bg as? SaverBackground.State.Ready
        val clockShown = remember { Animatable(if (ready == null) 1f else 0f) }
        LaunchedEffect(ready != null) {
            if (ready == null) { clockShown.animateTo(1f, tween(CROSSFADE_MS)); return@LaunchedEffect }
            clockShown.animateTo(0f, tween(CROSSFADE_MS))
            while (true) {
                delay(core.settings.saverPictureSeconds * 1000L)
                if (block != IntSize.Zero) pos = randomSpot(area, block, top, bottom)
                clockShown.animateTo(1f, tween(CROSSFADE_MS))
                delay(SAVER_CLOCK_SECONDS * 1000L)
                clockShown.animateTo(0f, tween(CROSSFADE_MS))
            }
        }
        ready?.let { r ->
            StoredPicture(core.photos, { r.file }, r.version, 1280, Modifier.fillMaxSize()) {}
            Box(Modifier.fillMaxSize().background(Color(0x33030709)))
            // the clock screen's black covers the picture as it fades in
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = clockShown.value }.background(Color(0xFF050A0D)))
            PictureStrip(core, time, date, Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = 1f - clockShown.value })
        }

        // first place once the block has been measured, then a new one every 5 seconds
        LaunchedEffect(block, area) {
            if (block == IntSize.Zero) return@LaunchedEffect
            if (pos == null) pos = randomSpot(area, block, top, bottom)
            while (true) {
                delay(MOVE_EVERY_MS)
                fade.animateTo(0f, tween(350))
                pos = randomSpot(area, block, top, bottom)
                fade.animateTo(1f, tween(450))
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            // no round trip time here, as on the scanning screen; settings still show it
            ConnPill(link, 0, Modifier.alpha(0.8f))
        }
        Column(Modifier.offset { pos ?: IntOffset.Zero }.onSizeChanged { block = it }
            .graphicsLayer { alpha = if (pos == null) 0f else fade.value * clockShown.value }.width(IntrinsicSize.Max),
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

private fun randomSpot(area: IntSize, block: IntSize, top: Int, bottom: Int): IntOffset {
    val freeX = (area.width - block.width).coerceAtLeast(0)
    val freeY = (area.height - top - bottom - block.height).coerceAtLeast(0)
    return IntOffset(Random.nextInt(freeX + 1), top + Random.nextInt(freeY + 1))
}

/** Logo on the left; time, date and door on the right, over a soft dark fade so they read on any picture. */
@Composable
private fun PictureStrip(core: TerminalCore, time: String, date: String, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color(0xC7030709), 0.65f to Color(0x73030709), 1f to Color.Transparent))
            .padding(start = 18.dp, end = 18.dp, top = 48.dp, bottom = 30.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        DibaWordmark(Modifier.width(92.dp).alpha(0.92f))
        Column(horizontalAlignment = Alignment.End) {
            if (core.settings.showClock) {
                Txt(time, size = 26, color = Color(0xFFEAF4F6), mono = true)
                Txt(date, size = 12, color = Color(0xFFDBE7EA))
            }
            Txt("${core.settings.doorName} \u00b7 ${core.settings.doorLabel}", size = 12, color = Color(0xFFB5C7CC))
        }
    }
}

/** How long the plain clock screen shows between pictures. */
const val SAVER_CLOCK_SECONDS = 8
private const val CROSSFADE_MS = 1200
