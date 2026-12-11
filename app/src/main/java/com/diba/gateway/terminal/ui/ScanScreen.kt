package com.diba.gateway.terminal.ui

import com.diba.gateway.terminal.data.LinkState
import com.diba.gateway.terminal.device.Sounds
import android.view.TextureView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.diba.gateway.terminal.core.TerminalCore
import com.diba.gateway.terminal.data.ScanUi
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/** The live camera, cropped to fill the panel. The preview is turned and mirrored by CameraSource. */
@Composable
fun CameraLayer(core: TerminalCore) {
    var aspect by remember { mutableStateOf(core.camera.displayAspect) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val cw = maxWidth; val ch = maxHeight
        val wFromH = ch * aspect
        val (w, h) = if (wFromH >= cw) wFromH to ch else cw to cw / aspect
        AndroidView(
            factory = { ctx -> TextureView(ctx).also { v -> core.camera.attach(v) { _, _ -> aspect = core.camera.displayAspect } } },
            modifier = Modifier.align(Alignment.Center).requiredSize(w, h)
        )
    }
}

@Composable
fun ScanScreen(core: TerminalCore, onOpenSettings: () -> Unit) {
    val scan by core.scan.collectAsState()
    val face by core.faceInView.collectAsState()
    val link by core.link.collectAsState()
    val latency by core.latency.collectAsState()
    val problem by core.engineProblem.collectAsState()
    val (clock, _, _) = rememberClock(core.settings.clock24)
    val shortDate = rememberShortDate()
    val internet by core.network.internet.collectAsState()

    val accent = when (val s = scan) {
        is ScanUi.Granted -> T.ok
        is ScanUi.Denied -> if (s.warning) T.warn else T.bad
        is ScanUi.Repeat -> T.brand
        ScanUi.Idle -> T.brand
    }
    val ring by animateColorAsState(if (scan == ScanUi.Idle) Color.White.copy(alpha = if (face) 0.85f else 0.5f) else accent, label = "ring")
    val t = rememberInfiniteTransition(label = "scan")
    val sweep by t.animateFloat(0.08f, 0.9f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep")
    val meshPhase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1900, easing = LinearEasing)), label = "mesh")
    val meshAlpha by androidx.compose.animation.core.animateFloatAsState(if (face || scan != ScanUi.Idle) 1f else 0f, tween(400), label = "meshAlpha")
    val lock by t.animateFloat(0f, 1f, infiniteRepeatable(keyframes { durationMillis = 2800; 0f at 0; 1f at 1680; 1f at 2800 }), label = "lock")

    // one-shot effects when a decision appears
    val ripple = remember { Animatable(1f) }
    val burst = remember { Animatable(1f) }
    LaunchedEffect(scan) {
        if (scan != ScanUi.Idle) { ripple.snapTo(0f); ripple.animateTo(1f, tween(900)) }
        if (scan is ScanUi.Granted) { burst.snapTo(0f); burst.animateTo(1f, tween(900)) }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth; val h = maxHeight
        val wide = w > h * 1.15f
        val cardW = if (wide) minOf(w * 0.44f, 340.dp) else w
        // the face guide: about 70% of the screen, in a face shape
        val ovW: Dp; val ovH: Dp; val ovCx: Dp; val ovTop: Dp
        if (wide) {
            ovH = h * 0.70f; ovW = minOf(ovH * 0.8f, w * 0.5f); ovCx = (w - cardW - 14.dp) / 2; ovTop = (h - ovH) / 2 + 16.dp
        } else {
            ovW = w * 0.70f; ovH = minOf(h * 0.70f, ovW * 1.65f, h - 190.dp).coerceAtLeast(200.dp); ovCx = w / 2
            ovTop = (64.dp + (h - 194.dp - ovH) / 2).coerceAtLeast(56.dp)
        }
        // dim everything outside the oval
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            // the guide covers 70% of the screen width and 70% of its height
            val ow = ovW.toPx(); val oh = ovH.toPx(); val cxp = ovCx.toPx()
            val left = cxp - ow / 2; val top = ovTop.toPx()
            drawRect(Color(0x85040A0D))
            drawOval(Color.Black, Offset(left, top), Size(ow, oh), blendMode = BlendMode.Clear)
            drawOval(ring, Offset(left, top), Size(ow, oh), style = Stroke(3.dp.toPx()))
            if (scan == ScanUi.Idle) {
                val oval = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(left, top), Size(ow, oh))) }
                clipPath(oval) {
                    val y = top + oh * sweep
                    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, T.brand, Color.Transparent), left + ow * 0.1f, left + ow * 0.9f), Offset(left + ow * 0.1f, y), Offset(left + ow * 0.9f, y), 2.dp.toPx())
                }
            }
            // landmark net over the guide, so people see the terminal is reading their face
            if (meshAlpha > 0.01f) {
                val mc = if (scan == ScanUi.Idle) T.brand else accent
                val cx = cxp; val cy = top + oh / 2
                val kx = ow / 2 * 0.74f * (0.94f + 0.06f * meshAlpha); val ky = oh / 2 * 0.74f * (0.94f + 0.06f * meshAlpha)
                fun pos(i: Int) = Offset(cx + FaceMesh.points[i].x * kx, cy + FaceMesh.points[i].y * ky)
                FaceMesh.edges.forEach { (a, b) -> drawLine(mc.copy(alpha = 0.4f * meshAlpha), pos(a), pos(b), 1.2.dp.toPx()) }
                FaceMesh.points.indices.forEach { i ->
                    val tw = 0.3f + 0.7f * Math.abs(Math.sin(Math.PI * (meshPhase + i * 0.11))).toFloat()
                    drawCircle(mc.copy(alpha = tw * meshAlpha), 2.4.dp.toPx(), pos(i))
                }
            }
            // ripple ring
            if (ripple.value < 1f && scan != ScanUi.Idle) {
                val k = 1f + 0.4f * ripple.value
                drawOval(accent.copy(alpha = 0.9f * (1f - ripple.value)), Offset(cxp - ow * k / 2, top + oh / 2 - oh * k / 2), Size(ow * k, oh * k), style = Stroke(3.dp.toPx()))
            }
            // success burst
            if (scan is ScanUi.Granted && burst.value < 1f) {
                val c = Offset(cxp, top + oh / 2)
                for (i in 0 until 14) {
                    val a = Math.toRadians(i * 360.0 / 14)
                    val r = burst.value
                    drawCircle(T.ok.copy(alpha = 1f - r), (4f * (1f - 0.7f * r)).dp.toPx(), Offset(c.x + (cos(a) * ow * 0.62f * r).toFloat(), c.y + (sin(a) * oh * 0.58f * r).toFloat()))
                }
            }
            // corner brackets around the face guide
            val bw = ow * 0.82f; val bh = oh * 0.80f
            val bl = cxp - bw / 2; val bt = top + oh / 2 - bh / 2
            val settled = scan != ScanUi.Idle || face
            val sc = if (settled) 1f else 1.22f - 0.22f * lock
            val al = if (settled) 1f else (lock * 3f).coerceAtMost(1f) * 0.8f
            scale(sc, sc, Offset(cxp, top + oh / 2)) { brackets(bl, bt, bw, bh, (if (scan == ScanUi.Idle) T.brand else accent).copy(alpha = al)) }
        }

        // top bar
        Box(Modifier.fillMaxWidth().height(90.dp).background(Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent))))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.weight(1f, fill = false)) {
                DibaWordmark(Modifier.width60(), Color.White)
                Box(Modifier.size(width = 1.dp, height = 18.dp).background(Color.White.copy(alpha = 0.38f)))
                Txt(core.settings.doorName, size = 13, color = Color.White, weight = FontWeight.Normal, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnPill(link, 0, dark = true, onlineLabel = null)
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        // reaching the gateway also proves the internet works, for networks where Android cannot run its own check
                        InternetIcon(internet || link == LinkState.ONLINE, Color(0xFF8FA8B0))
                        Txt(shortDate, size = 10, color = Color(0xFF8FA8B0), weight = FontWeight.SemiBold, spacing = 0.8f)
                    }
                    Txt(clock, size = 13, color = Color(0xFFDCEBEF), mono = true)
                }
                SettingsButton(onOpenSettings)
            }
        }

        ResultCard(core, scan, face, problem,
            if (wide) Modifier.align(Alignment.CenterEnd).padding(14.dp).width(cardW) else Modifier.align(Alignment.BottomCenter).padding(14.dp))
    }
}

private fun Modifier.width60(): Modifier = this.size(width = 60.dp, height = 19.dp)

private fun DrawScope.brackets(l: Float, t: Float, w: Float, h: Float, c: Color) {
    val len = 44.dp.toPx(); val r = 12.dp.toPx(); val st = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun corner(x: Float, y: Float, sx: Float, sy: Float) {
        val p = Path().apply { moveTo(x, y + sy * len); lineTo(x, y + sy * r); quadraticBezierTo(x, y, x + sx * r, y); lineTo(x + sx * len, y) }
        drawPath(p, c, style = st)
    }
    corner(l, t, 1f, 1f); corner(l + w, t, -1f, 1f); corner(l + w, t + h, -1f, -1f); corner(l, t + h, 1f, -1f)
}

/** How long the gear must be held before the PIN pad opens. A brush past it does nothing. */
private const val HOLD_TO_OPEN_MS = 1000

/**
 * Opens the PIN pad after the gear is held for a second; a ring fills around it while it is held.
 * The PIN, not hiding the button, is what protects the settings; the hold only stops accidental taps.
 */
@Composable
private fun SettingsButton(onOpen: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(Modifier.size(48.dp).clip(CircleShape).pointerInput(Unit) {
        detectTapGestures(onPress = {
            val hold = scope.launch {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(HOLD_TO_OPEN_MS, easing = LinearEasing))
                Sounds.tap()
                onOpen()
            }
            tryAwaitRelease()
            hold.cancel()
            scope.launch { progress.snapTo(0f) }
        })
    }, contentAlignment = Alignment.Center) {
        LineIcon(Svg.GEAR, Color(0xFFDCEBEF), 22.dp)
        if (progress.value > 0f) Canvas(Modifier.size(40.dp)) {
            drawArc(T.brand, -90f, 360f * progress.value, false, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun ResultCard(core: TerminalCore, scan: ScanUi, face: Boolean, problem: String?, modifier: Modifier) {
    val accent = when (scan) { is ScanUi.Granted -> T.ok; is ScanUi.Denied -> if (scan.warning) T.warn else T.bad; is ScanUi.Repeat -> T.brand; else -> T.line }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(scan) { enter.snapTo(0f); enter.animateTo(1f, tween(350)) }
    val configured = core.settings.isConfigured
    Column(
        modifier.fillMaxWidth().graphicsLayer { translationY = (1f - enter.value) * 18.dp.toPx(); alpha = 0.4f + 0.6f * enter.value }
            .clip(RoundedCornerShape(18.dp)).background(Color(0xEB0A151A)).border(1.dp, accent, RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (scan is ScanUi.Granted && scan.showName && scan.personId.isNotEmpty()) {
                // the person's own photo, with the green check badge until it has loaded or when there is none
                StoredPicture(core.photos, { core.photos.personFile(scan.personId) }, scan.at, 160,
                    Modifier.size(56.dp).clip(CircleShape).border(2.dp, T.ok, CircleShape)) { Badge(scan, face) }
            } else Badge(scan, face)
            Column(Modifier.weight(1f)) {
                when (scan) {
                    is ScanUi.Granted -> {
                        Txt(if (scan.showName) "Welcome, ${scan.name}" else "Access granted", size = 21, weight = FontWeight.SemiBold, maxLines = 2)
                        Txt("Door open \u00b7 ${core.settings.doorName} \u00b7 match ${scan.score}", size = 13, color = T.ok, maxLines = 2)
                    }
                    is ScanUi.Denied -> { Txt(scan.title, size = 21, weight = FontWeight.SemiBold, maxLines = 2); Txt(scan.detail, size = 13, color = T.mute) }
                    is ScanUi.Repeat -> {
                        val left by produceState(secondsLeft(scan.until), scan.until) { while (value > 0) { kotlinx.coroutines.delay(250); value = secondsLeft(scan.until) } }
                        Txt(if (scan.showName) "Already recognised, ${scan.name}" else "Already recognised", size = 21, weight = FontWeight.SemiBold, maxLines = 2)
                        Txt(if (left > 0) "You can scan again in $left s" else "You can scan again now", size = 13, color = T.brand, maxLines = 2)
                    }
                    ScanUi.Idle -> when {
                        problem != null -> { Txt("Face recognition is not available", size = 19, weight = FontWeight.SemiBold); Txt(problem, size = 13, color = T.mute) }
                        face -> { Txt("Checking…", size = 21, weight = FontWeight.SemiBold); Txt("Hold still for a moment", size = 13, color = T.mute) }
                        !configured -> { Txt("Looking for a face", size = 21, weight = FontWeight.SemiBold); Txt("Not set up yet. Hold the gear to open settings", size = 13, color = T.warn) }
                        else -> { Txt("Looking for a face", size = 21, weight = FontWeight.SemiBold); Txt("Stand about an arm's length away", size = 13, color = T.mute) }
                    }
                }
            }
        }
        if (scan is ScanUi.Granted) {
            val left = remember(scan.at) { Animatable(1f) }
            LaunchedEffect(scan.at) { left.snapTo(1f); left.animateTo(0f, tween(scan.seconds * 1000, easing = LinearEasing)) }
            Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(T.panel)) { Box(Modifier.fillMaxWidth(left.value).height(5.dp).background(T.ok)) }
        }
    }
}

@Composable
private fun Badge(scan: ScanUi, face: Boolean) {
    val pop = remember { Animatable(0f) }
    val draw = remember { Animatable(0f) }
    LaunchedEffect(scan) {
        pop.snapTo(0f); draw.snapTo(0f)
        kotlinx.coroutines.coroutineScope {
            launch { pop.animateTo(1f, tween(400)) }
            launch { kotlinx.coroutines.delay(150); draw.animateTo(1f, tween(400)) }
        }
    }
    val t = rememberInfiniteTransition(label = "badge")
    val pulse by t.animateFloat(1f, 0.35f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "pulse")
    val (bg, fg) = when (scan) { is ScanUi.Granted -> T.ok to Color(0xFF06241A); is ScanUi.Denied -> (if (scan.warning) T.warn else T.bad) to Color(0xFF2A0A05); is ScanUi.Repeat -> T.brand to Color(0xFF04232D); else -> T.panel to T.brand }
    Box(Modifier.size(48.dp).graphicsLayer { scaleX = 0.3f + 0.7f * pop.value; scaleY = scaleX; alpha = if (scan == ScanUi.Idle) pulse else pop.value }.clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp)) {
            val s = size.width / 24f
            val st = Stroke(3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun trimmed(p: Path): Path { val pm = PathMeasure(); pm.setPath(p, false); return Path().also { pm.getSegment(0f, pm.length * draw.value, it, true) } }
            when (scan) {
                is ScanUi.Granted -> drawPath(trimmed(Path().apply { moveTo(5f * s, 12.5f * s); lineTo(9.5f * s, 17f * s); lineTo(19f * s, 7.5f * s) }), fg, style = st)
                is ScanUi.Denied -> if (scan.warning) { drawLine(fg, Offset(12 * s, 6 * s), Offset(12 * s, 14 * s), 3f * s, StrokeCap.Round); drawCircle(fg, 1.6f * s, Offset(12 * s, 18.5f * s)) }
                    else { drawPath(trimmed(Path().apply { moveTo(6f * s, 6f * s); lineTo(18f * s, 18f * s) }), fg, style = st); drawPath(trimmed(Path().apply { moveTo(18f * s, 6f * s); lineTo(6f * s, 18f * s) }), fg, style = st) }
                is ScanUi.Repeat -> {
                    // a clock: the time is not up yet
                    drawCircle(fg, 8.5f * s, Offset(12 * s, 12 * s), style = Stroke(2.4f * s))
                    drawPath(trimmed(Path().apply { moveTo(12f * s, 7.5f * s); lineTo(12f * s, 12f * s); lineTo(15.5f * s, 14f * s) }), fg, style = Stroke(2.4f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                ScanUi.Idle -> { drawCircle(fg, 4f * s, Offset(12 * s, 9 * s), style = Stroke(2.2f * s)); drawPath(Path().apply { moveTo(5f * s, 21f * s); cubicTo(6.2f * s, 17f * s, 9f * s, 15f * s, 12f * s, 15f * s); cubicTo(15f * s, 15f * s, 17.8f * s, 17f * s, 19f * s, 21f * s) }, fg, style = Stroke(2.2f * s, cap = StrokeCap.Round)) }
            }
        }
    }
}

private fun secondsLeft(until: Long): Int = ((until - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)
