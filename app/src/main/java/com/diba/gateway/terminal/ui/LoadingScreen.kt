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

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0B0814))) {
        val wide = maxWidth > maxHeight * 1.15f
        val compact = !wide && maxHeight < 580.dp
        val logoW = if (compact) 230.dp else minOf(300.dp, maxWidth * 0.75f)
        LoadingBackdrop()

        @Composable fun brand() = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                    LogoAssembly(Modifier.width(260.dp)); Box(Modifier.height(4.dp)); brand(); NetIllustration(linking)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) { stepsAndBar() }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = if (compact) 12.dp else 22.dp, bottom = if (compact) 28.dp else 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                // the Diba Technology logo assembles while the checks run
                LogoAssembly(Modifier.padding(top = if (compact) 12.dp else 40.dp, bottom = if (compact) 4.dp else 10.dp).width(logoW))
                brand(); NetIllustration(linking); stepsAndBar()
            }
        }
        Txt("Gateway Terminal 0.2 \u00b7 SDK ${core.engine.version.ifBlank { "3.14" }}", Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).fillMaxWidth(), size = 11, color = T.mute, mono = true, align = TextAlign.Center)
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

