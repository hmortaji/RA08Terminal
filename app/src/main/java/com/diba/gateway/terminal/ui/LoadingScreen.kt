package com.diba.gateway.terminal.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.diba.gateway.terminal.core.TerminalCore
import com.diba.gateway.terminal.data.BootStep
import com.diba.gateway.terminal.data.StepState
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun LoadingScreen(core: TerminalCore) {
    val steps by core.steps.collectAsState()
    val title by core.bootTitle.collectAsState()
    val sub by core.bootSub.collectAsState()
    val progress by core.bootProgress.collectAsState()
    val linking = steps[3].state == StepState.RUNNING || steps[3].state == StepState.DONE || steps[4].state == StepState.RUNNING

    BoxWithConstraints(Modifier.fillMaxSize().background(T.bg).drawBehind {
        drawRect(Brush.radialGradient(listOf(Color(0xFF12394A), T.bg), center = Offset(size.width / 2, 0f), radius = size.height * 0.75f))
    }) {
        val wide = maxWidth > maxHeight * 1.15f
        val compact = !wide && maxHeight < 580.dp
        BackdropMotion()

        @Composable fun brand() = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            DibaWordmark(Modifier.width(150.dp), color = Color.White.copy(alpha = 0.9f))
            Box(Modifier.height(if (compact) 4.dp else 8.dp))
            Txt(title, size = 21, weight = FontWeight.SemiBold)
            Txt(sub, size = 13, color = T.mute)
        }
        @Composable fun stepsAndBar() {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 7.dp)) { steps.forEach { StepRow(it) } }
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(T.panel)) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(8.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(T.brand, T.ok))))
            }
        }

        if (wide) {
            // landscape monitor: the brand and the network drawing on the left, the checks on the right
            Row(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                    Hero(116.dp); brand(); NetIllustration(linking)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) { stepsAndBar() }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = if (compact) 12.dp else 22.dp, bottom = if (compact) 28.dp else 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                Hero(if (compact) 112.dp else 156.dp); brand(); NetIllustration(linking); stepsAndBar()
            }
        }
        Txt("Gateway Terminal 0.2 \u00b7 SDK ${core.engine.version.ifBlank { "3.14" }}", Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).fillMaxWidth(), size = 11, color = T.mute, mono = true, align = TextAlign.Center)
    }
}

/** Dot grid that drifts, plus small squares that rise through the screen. */
@Composable
private fun BackdropMotion() {
    val t = rememberInfiniteTransition(label = "backdrop")
    val grid by t.animateFloat(0f, 22f, infiniteRepeatable(tween(12000, easing = LinearEasing)), label = "grid")
    val bits = (0 until 6).map { i -> t.animateFloat(0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing), initialStartOffset = StartOffset(i * 1150)), label = "bit$i") }
    Canvas(Modifier.fillMaxSize()) {
        val step = 22.dp.toPx(); val off = grid.dp.toPx()
        val cx = size.width / 2; val cy = size.height * 0.3f; val reach = size.height * 0.55f
        var y = -step + off % step
        while (y < size.height) {
            var x = -step + off % step
            while (x < size.width) {
                val d = kotlin.math.hypot(x - cx, y - cy) / reach
                val a = (1f - d).coerceIn(0f, 1f) * 0.22f
                if (a > 0.01f) drawCircle(T.brand.copy(alpha = a), 1.2.dp.toPx(), Offset(x, y))
                x += step
            }
            y += step
        }
        val xs = listOf(0.12f, 0.28f, 0.46f, 0.63f, 0.78f, 0.90f)
        bits.forEachIndexed { i, st ->
            val p = st.value
            val a = if (p < 0.15f) p / 0.15f * 0.7f else (1f - p) * 0.8f
            withTransform({ translate(size.width * xs[i], size.height - p * size.height); rotate(p * 240f, Offset.Zero) }) {
                drawRect((if (i % 2 == 1) T.purple else T.brand).copy(alpha = a.coerceIn(0f, 1f)), Offset(-3.dp.toPx(), -3.dp.toPx()), Size(6.dp.toPx(), 6.dp.toPx()))
            }
        }
    }
}

/** Logo that assembles from four pieces, floating on a disc with two orbits and a glow. */
@Composable
private fun Hero(diameter: androidx.compose.ui.unit.Dp) {
    val k = diameter.value / 156f
    val t = rememberInfiniteTransition(label = "hero")
    val glow by t.animateFloat(0.65f, 1f, infiniteRepeatable(tween(3400), RepeatMode.Reverse), label = "glow")
    val spin1 by t.animateFloat(0f, 360f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "o1")
    val spin2 by t.animateFloat(360f, 0f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "o2")
    val float by t.animateFloat(0f, -5f, infiniteRepeatable(tween(2000), RepeatMode.Reverse), label = "float")
    val build = remember { List(4) { Animatable(0f) } }
    LaunchedEffect(Unit) { build.forEachIndexed { i, a -> launch { kotlinx.coroutines.delay(i * 150L + 50); a.animateTo(1f, tween(850, easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f))) } } }
    val blue = remember { parse(Svg.LOGO_BLUE) }
    val violet = remember { Svg.LOGO_PURPLE.map { parse(it) } }
    val shifts = remember { listOf(Triple(-18f, 30f, 0f), Triple(26f, -6f, 20f), Triple(-22f, -16f, -25f), Triple(10f, -26f, 25f)) }

    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            drawCircle(Brush.radialGradient(listOf(T.brand.copy(alpha = 0.5f * glow), T.purple.copy(alpha = 0.22f * glow), Color.Transparent), c, size.minDimension * 0.5f * (0.9f + 0.2f * glow)), size.minDimension * 0.5f)
            val r1 = size.minDimension / 2 - 1.dp.toPx()
            drawCircle(T.brand.copy(alpha = 0.5f), r1, c, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            drawCircle(T.brand, 5.dp.toPx(), Offset(c.x + r1 * cos(Math.toRadians(spin1 - 90.0)).toFloat(), c.y + r1 * sin(Math.toRadians(spin1 - 90.0)).toFloat()))
            val r2 = r1 - 16.dp.toPx() * k
            drawCircle(T.purple.copy(alpha = 0.45f), r2, c, style = Stroke(1.5.dp.toPx()))
            drawCircle(T.purple, 5.dp.toPx(), Offset(c.x + r2 * cos(Math.toRadians(spin2 + 90.0)).toFloat(), c.y + r2 * sin(Math.toRadians(spin2 + 90.0)).toFloat()))
        }
        Box(Modifier.size(96.dp * k).graphicsLayer { translationY = float.dp.toPx() }.clip(CircleShape).background(Color(0xFFF4FBFF)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(width = 40.dp * k, height = 52.dp * k)) {
                val s = size.width / 36f
                val pieces = listOf(blue to LogoBlue) + violet.map { it to LogoPurple }
                pieces.forEachIndexed { i, (path, color) ->
                    val p = build[i].value
                    val b = path.getBounds()
                    val (dx, dy, dr) = shifts[i]
                    withTransform({
                        scale(s, s, Offset.Zero)
                        translate((1 - p) * dx, (1 - p) * dy)
                        rotate((1 - p) * dr, b.center)
                        scale(0.5f + 0.5f * p, 0.5f + 0.5f * p, b.center)
                    }) { drawPath(path, color, alpha = p.coerceIn(0f, 1f)) }
                }
            }
        }
    }
}

/** A terminal and a gateway server. Dashes run and packets travel once the gateway step starts. */
@Composable
private fun NetIllustration(active: Boolean) {
    val t = rememberInfiniteTransition(label = "net")
    val dash by t.animateFloat(0f, 14f, infiniteRepeatable(tween(700, easing = LinearEasing)), label = "dash")
    val packet by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "pk")
    val blink by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "blink")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            val u = size.width / 352f
            fun d(v: Float) = v * u
            val led: (Float) -> Float = { phase -> if (((blink + phase) % 1f) < 0.5f) 1f else 0.25f }
            // terminal
            drawRoundRect(T.panel, Offset(d(8f), d(14f)), Size(d(46f), d(68f)), CornerRadius(d(8f)))
            drawRoundRect(T.brand, Offset(d(8f), d(14f)), Size(d(46f), d(68f)), CornerRadius(d(8f)), style = Stroke(d(2f)))
            drawRoundRect(T.bg, Offset(d(14f), d(20f)), Size(d(34f), d(46f)), CornerRadius(d(4f)))
            drawCircle(T.fg, d(7f), Offset(d(31f), d(38f)), style = Stroke(d(2f)))
            val body = Path().apply { moveTo(d(20f), d(58f)); cubicTo(d(22f), d(51f), d(26f), d(48f), d(31f), d(48f)); cubicTo(d(36f), d(48f), d(40f), d(51f), d(42f), d(58f)) }
            drawPath(body, T.fg, style = Stroke(d(2f), cap = StrokeCap.Round))
            drawCircle(T.ok.copy(alpha = led(0f)), d(2.4f), Offset(d(31f), d(74f)))
            // link
            val y = d(48f); val x0 = d(64f); val x1 = d(282f)
            if (active) {
                drawLine(T.brand, Offset(x0, y), Offset(x1, y), d(2.5f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(d(6f), d(8f)), -d(dash)), cap = StrokeCap.Round)
                listOf(0f to T.brand, 0.34f to T.purple, 0.68f to T.ok).forEach { (o, c) ->
                    val p = (packet + o) % 1f
                    drawCircle(c, d(4f), Offset(x0 + (x1 - x0) * p, y))
                }
            } else drawLine(T.line, Offset(x0, y), Offset(x1, y), d(2.5f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(d(3f), d(7f))), cap = StrokeCap.Round)
            // server
            listOf(14f, 38f, 62f).forEachIndexed { i, top ->
                drawRoundRect(T.panel, Offset(d(292f), d(top)), Size(d(52f), d(20f)), CornerRadius(d(5f)))
                drawRoundRect(T.purple, Offset(d(292f), d(top)), Size(d(52f), d(20f)), CornerRadius(d(5f)), style = Stroke(d(2f)))
                drawRoundRect(T.line, Offset(d(298f), d(top + 8f)), Size(d(22f), d(4f)), CornerRadius(d(2f)))
                drawCircle((if (i == 1) T.brand else T.ok).copy(alpha = led(i * 0.33f)), d(2.4f), Offset(d(334f), d(top + 10f)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Txt("Terminal", size = 10, color = T.mute, spacing = 0.6f); Txt("Gateway", size = 10, color = T.mute, spacing = 0.6f)
        }
    }
}

@Composable
private fun StepRow(s: BootStep) {
    val t = rememberInfiniteTransition(label = "step")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    val active = s.state == StepState.RUNNING || s.state == StepState.DONE || s.state == StepState.FAILED
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Canvas(Modifier.size(22.dp)) {
            val w = 2.dp.toPx(); val r = size.minDimension / 2 - w / 2
            when (s.state) {
                StepState.WAITING -> drawCircle(T.line, r, style = Stroke(w))
                StepState.RUNNING -> drawArc(T.brand, spin, 270f, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
                StepState.DONE -> {
                    drawCircle(T.ok, size.minDimension / 2)
                    val p = Path().apply { moveTo(size.width * 0.28f, size.height * 0.52f); lineTo(size.width * 0.44f, size.height * 0.68f); lineTo(size.width * 0.74f, size.height * 0.34f) }
                    drawPath(p, Color(0xFF06241A), style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
                }
                StepState.SKIPPED -> { drawCircle(T.mute, r, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))); drawLine(T.mute, Offset(size.width * 0.32f, size.height / 2), Offset(size.width * 0.68f, size.height / 2), w, cap = StrokeCap.Round) }
                StepState.FAILED -> {
                    drawCircle(T.bad, size.minDimension / 2)
                    drawLine(Color(0xFF2A0A05), Offset(size.width * 0.34f, size.height * 0.34f), Offset(size.width * 0.66f, size.height * 0.66f), 2.2.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color(0xFF2A0A05), Offset(size.width * 0.66f, size.height * 0.34f), Offset(size.width * 0.34f, size.height * 0.66f), 2.2.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
        Txt(s.label, Modifier.weight(1f), size = 14, color = if (active) T.fg else T.mute)
        Txt(s.value, size = 12, color = if (s.state == StepState.FAILED) T.bad else T.mute, mono = true)
    }
}

