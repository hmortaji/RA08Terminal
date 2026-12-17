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
import com.diba.gateway.terminal.face.OvalGate
import com.diba.gateway.terminal.data.ScanUi
import com.diba.gateway.terminal.data.VoiceEvent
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
    // a face in view and no decision yet: the card says "Verifying face…" and a ring fills around the guide
    val verifying = scan == ScanUi.Idle && face && problem == null
    val ring by animateColorAsState(when {
        verifying -> T.brand.copy(alpha = 0.28f)
        scan == ScanUi.Idle || scan is ScanUi.Repeat -> Color.White.copy(alpha = 0.55f)
        else -> accent
    }, label = "ring")
    val t = rememberInfiniteTransition(label = "scan")
    val sweep by t.animateFloat(0.08f, 0.9f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep")
    val meshPhase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1900, easing = LinearEasing)), label = "mesh")
    val meshAlpha by androidx.compose.animation.core.animateFloatAsState(if (face || scan != ScanUi.Idle) 1f else 0f, tween(400), label = "meshAlpha")
    val lock by t.animateFloat(0f, 1f, infiniteRepeatable(keyframes { durationMillis = 2800; 0f at 0; 1f at 1680; 1f at 2800 }), label = "lock")
    val verify by t.animateFloat(0f, 1f, infiniteRepeatable(tween(VERIFY_MS, easing = LinearEasing)), label = "verify")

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
        // the face guide, sized as in the sketch: 307 x 385 on a 400 x 711 screen. In portrait it is centred between the
        // link pill and the top of the "Verifying face" card, so the card does not cover its lower edge
        val ovW: Dp; val ovH: Dp; val ovCx: Dp; val ovTop: Dp
        if (wide) {
            ovH = h * 0.80f; ovW = minOf(ovH * OVAL_RATIO, w - cardW - 42.dp); ovCx = (w - cardW - 14.dp) / 2; ovTop = (h - ovH) / 2
        } else {
            ovW = minOf(w * 0.767f, h * 0.541f * OVAL_RATIO); ovH = ovW / OVAL_RATIO; ovCx = w / 2
            ovTop = ((OVAL_AREA_TOP + h - OVAL_AREA_BOTTOM - ovH) / 2).coerceAtLeast(OVAL_AREA_TOP - 4.dp)
        }
        // tell the recognizer where the guide is in the camera picture, which fills this box cropped to cover it
        val aspect = core.camera.displayAspect
        LaunchedEffect(w, h, ovW, ovH, ovCx, ovTop, aspect) {
            val (dw, dh) = if (h * aspect >= w) (h * aspect) to h else w to (w / aspect)
            core.setOval(OvalGate.Oval((ovCx + (dw - w) / 2) / dw, (ovTop + ovH / 2 + (dh - h) / 2) / dh, ovW / 2 / dw, ovH / 2 / dh))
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
            // verifying: a brand ring fills around the guide, starting at the right
            if (verifying) drawArc(T.brand, 0f, 360f * verify, false, Offset(left, top), Size(ow, oh), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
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
            val bw = ow * 0.805f; val bh = oh * 0.797f
            val bl = cxp - bw / 2; val bt = top + oh / 2 - bh / 2
            // they keep closing in while looking and verifying, and stay still once there is an answer
            val settled = scan != ScanUi.Idle
            val sc = if (settled) 1f else 1.22f - 0.22f * lock
            val al = if (settled) 1f else (lock * 2f).coerceAtMost(1f)
            scale(sc, sc, Offset(cxp, top + oh / 2)) { brackets(bl, bt, bw, bh, (if (scan == ScanUi.Idle) T.brand else accent).copy(alpha = al)) }
        }

        // top bar: wordmark | door name on the left, date over the clock and the gear on the right
        Box(Modifier.fillMaxWidth().height(120.dp).background(Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent))))
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.weight(1f)) {
                DibaWordmark(Modifier.size(width = 88.dp, height = 28.dp), Color.White)
                Box(Modifier.size(width = 1.5.dp, height = 24.dp).clip(RoundedCornerShape(1.dp)).background(Color.White.copy(alpha = 0.45f)))
                Txt(core.settings.doorName, size = 15, color = Color.White, weight = FontWeight.Medium, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // reaching the gateway also proves the internet works, for networks where Android cannot run its own check
                        InternetIcon(internet || link == LinkState.ONLINE, DATE_COLOR, Modifier.size(14.dp))
                        Txt(shortDate, size = 11, color = DATE_COLOR, weight = FontWeight.SemiBold, spacing = 1.1f, maxLines = 1)
                    }
                    Txt(clock, size = 21, color = Color.White, weight = FontWeight.Medium, mono = true, maxLines = 1)
                }
                SettingsButton(onOpenSettings)
            }
        }
        // the gateway link sits centred under the top bar: a green dot alone when online
        Box(Modifier.fillMaxWidth().padding(top = 56.dp), contentAlignment = Alignment.TopCenter) {
            ConnPill(link, 0, large = true, onlineLabel = null)
        }

        ResultCard(core, scan, face, problem, if (verifying) verify else null,
            if (wide) Modifier.align(Alignment.CenterEnd).padding(14.dp).width(cardW) else Modifier.align(Alignment.BottomCenter).padding(14.dp))
    }
}

/** Width over height of the face guide in the sketch (307 x 385). */
private const val OVAL_RATIO = 236f / 296f
/** In portrait the face guide sits between the link pill (this far from the top) and the "Verifying face" card (this far from the bottom). */
private val OVAL_AREA_TOP = 92.dp
private val OVAL_AREA_BOTTOM = 186.dp
/** One pass of the "Verifying face" ring and bar, as in the sketch. */
private const val VERIFY_MS = 2400
private val DATE_COLOR = Color(0xFF9FB6BD)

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
    Box(Modifier.size(36.dp).clip(CircleShape).pointerInput(Unit) {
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
        // dimmed until it is held, so it does not draw the eye away from the face guide
        LineIcon(Svg.GEAR, Color.White.copy(alpha = if (progress.value > 0f) 1f else 0.48f), 18.dp)
        if (progress.value > 0f) Canvas(Modifier.size(32.dp)) {
            drawArc(T.brand, -90f, 360f * progress.value, false, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun ResultCard(core: TerminalCore, scan: ScanUi, face: Boolean, problem: String?, verify: Float?, modifier: Modifier) {
    val accent = when (scan) { is ScanUi.Granted -> T.ok; is ScanUi.Denied -> if (scan.warning) T.warn else T.bad; is ScanUi.Repeat -> T.brand; else -> if (verify != null) T.brand else T.line }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(scan, verify != null) { enter.snapTo(0f); enter.animateTo(1f, tween(350)) }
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
            } else if (verify != null) VerifyBadge() else Badge(scan, face)
            Column(Modifier.weight(1f)) {
                when (scan) {
                    is ScanUi.Granted -> {
                        Txt(if (scan.showName) "Welcome, ${scan.name}" else "Access granted", size = 21, weight = FontWeight.SemiBold, maxLines = 2)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt("${core.settings.doorName} \u00b7 ", Modifier.weight(1f, fill = false), size = 13, color = T.mute, maxLines = 1)
                            Txt(fmtTime(scan.at, core.settings.clock24), size = 13, color = T.mute, mono = true, maxLines = 1)
                        }
                    }
                    is ScanUi.Denied -> { Txt(scan.title, size = 21, weight = FontWeight.SemiBold, maxLines = 2); Txt(scan.detail, size = 13, color = T.mute) }
                    is ScanUi.Repeat -> {
                        val left by produceState(secondsLeft(scan.until), scan.until) { while (value > 0) { kotlinx.coroutines.delay(250); value = secondsLeft(scan.until) } }
                        Txt(if (scan.showName) "Already recognised, ${scan.name}" else "Already recognised", size = 21, weight = FontWeight.SemiBold, maxLines = 2)
                        Txt(if (left > 0) "You can scan again in $left s" else "You can scan again now", size = 13, color = T.brand, maxLines = 2)
                    }
                    ScanUi.Idle -> when {
                        problem != null -> { Txt("Face recognition is not available", size = 19, weight = FontWeight.SemiBold); Txt(problem, size = 13, color = T.mute) }
                        verify != null -> { Txt("Verifying face\u2026", size = 21, weight = FontWeight.SemiBold); Txt(VERIFY_STEPS[verifyStep(verify)].second, size = 13, color = T.mute) }
                        !configured -> { Txt("Looking for a face", size = 21, weight = FontWeight.SemiBold); Txt("Not set up yet. Hold the gear to open settings", size = 13, color = T.warn) }
                        else -> { Txt("Looking for a face", size = 21, weight = FontWeight.SemiBold); Txt("Stand about an arm's length away", size = 13, color = T.mute) }
                    }
                }
            }
        }
        if (scan is ScanUi.Idle && verify != null) {
            val step = verifyStep(verify); val pct = (verify * 100).toInt().coerceIn(0, 100)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VERIFY_STEPS.forEachIndexed { i, (chip, _) -> Chip(chip, if (i < step) ChipKind.OK else if (i == step) ChipKind.ON else ChipKind.PLAIN) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt("Step ${step + 1} of ${VERIFY_STEPS.size}", size = 12, color = T.mute)
                Txt("$pct%", size = 12, color = T.mute, mono = true)
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(T.panel)) {
                Box(Modifier.fillMaxWidth(verify.coerceIn(0f, 1f)).height(6.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(T.brand, Color(0xFF6DE0FF)))))
            }
        }
        if (scan is ScanUi.Denied && scan.event == VoiceEvent.INACTIVE) Row { Chip("Door locked", ChipKind.BAD) }
        if (scan is ScanUi.Granted) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Door open (${scan.seconds} s)", ChipKind.OK)
                Chip("match ${scan.score}", ChipKind.PLAIN, mono = true)
            }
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

/** The three steps the sketch shows while a face is being verified: chip label, then the line under the title. */
private val VERIFY_STEPS = listOf("Align" to "Aligning face", "Liveness" to "Checking liveness", "Match" to "Matching template")
private fun verifyStep(p: Float): Int = when { p < 0.35f -> 0; p < 0.70f -> 1; else -> 2 }

private fun fmtTime(ts: Long, clock24: Boolean): String =
    java.text.SimpleDateFormat(if (clock24) "HH:mm" else "h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(ts))

private enum class ChipKind { PLAIN, ON, OK, BAD }

@Composable
private fun Chip(text: String, kind: ChipKind, mono: Boolean = false) {
    val (bg, fg) = when (kind) {
        ChipKind.PLAIN -> T.panel to T.fg
        ChipKind.ON -> T.brand.copy(alpha = 0.16f) to T.brand
        ChipKind.OK -> T.ok.copy(alpha = 0.16f) to T.ok
        ChipKind.BAD -> T.bad.copy(alpha = 0.16f) to T.bad
    }
    Box(Modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp)) { Txt(text, size = 12, color = fg, mono = mono, maxLines = 1) }
}

/** A spinning three-quarter ring on a light brand disc: the face is being checked. */
@Composable
private fun VerifyBadge() {
    val t = rememberInfiniteTransition(label = "verifyBadge")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    Box(Modifier.size(48.dp).clip(CircleShape).background(T.brand.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp).graphicsLayer { rotationZ = spin }) {
            val s = size.width / 24f
            drawArc(T.brand, 90f, 270f, false, Offset(3 * s, 3 * s), Size(18 * s, 18 * s), style = Stroke(2.4f * s, cap = StrokeCap.Round))
        }
    }
}
