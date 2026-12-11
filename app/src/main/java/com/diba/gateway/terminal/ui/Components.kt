package com.diba.gateway.terminal.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.diba.gateway.terminal.device.Sounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.remember
import com.diba.gateway.terminal.data.LinkState

@Composable
fun Txt(text: String, modifier: Modifier = Modifier, size: Int = 14, color: Color = T.fg, weight: FontWeight = FontWeight.Normal,
        mono: Boolean = false, maxLines: Int = Int.MAX_VALUE, spacing: Float = 0f, align: androidx.compose.ui.text.style.TextAlign = androidx.compose.ui.text.style.TextAlign.Start) {
    BasicText(
        text, modifier,
        style = TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = if (mono) T.mono else null, letterSpacing = spacing.sp, textAlign = align),
        maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
    )
}

/**
 * The gateway link pill, always shown on the screensaver and scanning screens. With [onlineLabel] null, an online
 * link shows the green dot alone; reconnecting and offline always say so in words.
 */
@Composable
fun ConnPill(state: LinkState, latency: Int, modifier: Modifier = Modifier, large: Boolean = false, onlineLabel: String? = "Online") {
    val (color, label) = when (state) {
        LinkState.ONLINE -> T.ok to (onlineLabel ?: "")
        LinkState.RECONNECTING -> T.warn to "Reconnecting"
        LinkState.OFFLINE -> T.bad to "Offline"
        LinkState.NOT_SET_UP -> T.mute to "Not set up"
    }
    val fill = color.copy(alpha = 0.12f)
    val transition = rememberInfiniteTransition(label = "conn")
    val ping by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "ping")
    val spin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    val dotOnly = label.isEmpty()
    Row(
        modifier.clip(RoundedCornerShape(99.dp)).background(fill).border(1.dp, color.copy(alpha = 0.34f), RoundedCornerShape(99.dp))
            .then(if (dotOnly) Modifier.semantics { contentDescription = "Gateway online" } else Modifier)
            // the scanning screen uses the sketch's larger pill: a 27 dp green dot alone when online
            .then(if (dotOnly) Modifier.size(if (large) 27.dp else 26.dp) else Modifier.padding(start = if (large) 10.dp else 9.dp, end = if (large) 12.dp else 10.dp, top = if (large) 5.dp else 4.dp, bottom = if (large) 5.dp else 4.dp)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (dotOnly) Arrangement.Center else Arrangement.spacedBy(if (large) 8.dp else 7.dp)
    ) {
        Canvas(Modifier.size(if (large) 9.dp else 8.dp)) {
            val r = size.minDimension / 2
            when (state) {
                LinkState.ONLINE -> { drawCircle(color.copy(alpha = 0.6f * (1 - ping)), r * (1f + 1.6f * ping)); drawCircle(color, r) }
                LinkState.RECONNECTING -> drawArc(color, spin, 270f, false, style = Stroke(2.5f, cap = StrokeCap.Round), topLeft = Offset(1f, 1f), size = Size(size.width - 2f, size.height - 2f))
                else -> drawCircle(color, r)
            }
        }
        if (!dotOnly) Txt(label, size = if (large) 14 else 12, color = color, weight = FontWeight.SemiBold)
        if (state == LinkState.ONLINE && latency > 0) Txt("${latency} ms", size = 11, color = color.copy(alpha = 0.8f), mono = true)
    }
}

/** A plain Wi-Fi icon in the same colour as the date and clock: crossed out when the terminal cannot reach the internet. */
@Composable
fun InternetIcon(online: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(12.dp).semantics { contentDescription = if (online) "Internet connected" else "No internet" }) {
        val s = size.width / 24f
        val st = Stroke(2.6f * s, cap = StrokeCap.Round)
        // three arcs and a dot, the usual Wi-Fi sign
        for (r in listOf(9.5f, 6.2f, 2.9f)) {
            drawArc(color, 225f, 90f, false, topLeft = Offset((12f - r * 1.414f) * s, (19.6f - r * 1.414f) * s),
                size = Size(2 * r * 1.414f * s, 2 * r * 1.414f * s), style = st)
        }
        drawCircle(color, 1.3f * s, Offset(12f * s, 19.6f * s))
        if (!online) drawLine(color, Offset(3.5f * s, 3.5f * s), Offset(20.5f * s, 20.5f * s), 2.6f * s, StrokeCap.Round)
    }
}

@Composable
fun Card(title: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(T.bg2).border(1.dp, T.line, RoundedCornerShape(14.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (title != null) Txt(title.uppercase(), size = 11, color = T.mute, weight = FontWeight.Bold, spacing = 1.2f)
        content()
    }
}

@Composable
fun DButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, danger: Boolean = false, small: Boolean = false) {
    val bg = if (primary) T.brand else T.panel
    val fg = if (primary) T.onBrand else if (danger) T.bad else T.fg
    Box(
        modifier.height(if (small) 36.dp else 46.dp).clip(RoundedCornerShape(if (small) 10.dp else 12.dp)).background(bg)
            .border(1.dp, if (primary) Color.Transparent else T.line, RoundedCornerShape(if (small) 10.dp else 12.dp))
            .clickable { Sounds.tap(); onClick() }.padding(horizontal = if (small) 12.dp else 16.dp),
        contentAlignment = Alignment.Center
    ) { Txt(text, size = if (small) 13 else 14, color = fg, weight = FontWeight.SemiBold) }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(99.dp)).background(if (selected) T.brand else T.panel).clickable { Sounds.tap(); onClick() }.padding(horizontal = 12.dp, vertical = 7.dp)) {
        Txt(text, size = 12, color = if (selected) T.onBrand else T.fg, weight = FontWeight.SemiBold)
    }
}

@Composable
fun Tag(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(99.dp)).background(color.copy(alpha = 0.15f)).padding(horizontal = 9.dp, vertical = 3.dp)) {
        Txt(text, size = 11, color = color, weight = FontWeight.SemiBold)
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, mono: Boolean = false, readOnly: Boolean = false,
          password: Boolean = false, numeric: Boolean = false, hint: String = "") {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label.isNotEmpty()) Txt(label, size = 12, color = T.mute)
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).background(T.bg).border(1.dp, T.line, RoundedCornerShape(10.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (!readOnly) focus.requestFocus() }.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value, onChange, Modifier.fillMaxWidth().androidx_focus(focus), readOnly = readOnly, singleLine = true,
                textStyle = TextStyle(color = if (readOnly) T.mute else T.fg, fontSize = if (mono) 14.sp else 15.sp, fontFamily = if (mono) T.mono else null),
                cursorBrush = SolidColor(T.brand),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Text)
            )
            if (value.isEmpty() && hint.isNotEmpty()) Txt(hint, size = 14, color = T.mute.copy(alpha = 0.6f))
        }
    }
}

private fun Modifier.androidx_focus(f: androidx.compose.ui.focus.FocusRequester): Modifier = this.then(Modifier.focusRequester(f))

@Composable
fun ToggleRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(if (sub == null) 44.dp else 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Txt(title, size = 14)
            if (sub != null) Txt(sub, size = 12, color = T.mute)
        }
        Switch(checked, onChange)
    }
}

@Composable
fun Switch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val x by animateDpAsState(if (checked) 23.dp else 3.dp, label = "sw")
    val bg by animateColorAsState(if (checked) T.ok else T.line, label = "swbg")
    Box(Modifier.size(width = 50.dp, height = 30.dp).clip(CircleShape).background(bg).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { Sounds.tap(); onChange(!checked) }) {
        Box(Modifier.offset(x = x, y = 3.dp).size(24.dp).clip(CircleShape).background(Color.White))
    }
}

@Composable
fun SliderRow(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit, format: (Int) -> String = { it.toString() }, step: Int = 1) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Txt(label, size = 12, color = T.mute)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Slider(value, range, onChange, step, Modifier.weight(1f))
            Txt(format(value), Modifier.width(56.dp), size = 13, mono = true, align = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}


@Composable
fun Slider(value: Int, range: IntRange, onChange: (Int) -> Unit, step: Int, modifier: Modifier = Modifier) {
    val span = (range.last - range.first).coerceAtLeast(1)
    Box(modifier.height(36.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(36.dp).pointerInput(range, step) {
                fun set(x: Float) {
                    val f = (x / size.width).coerceIn(0f, 1f)
                    val snapped = (Math.round((range.first + f * span) / step) * step).coerceIn(range.first, range.last)
                    onChange(snapped)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    set(down.position.x)
                    drag(down.id) { change -> set(change.position.x); change.consume() }
                }
            }
        ) {
            val f = (value - range.first).toFloat() / span
            val cy = size.height / 2
            drawLine(T.line, Offset(0f, cy), Offset(size.width, cy), strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Brush.horizontalGradient(listOf(T.brand, T.ok)), Offset(0f, cy), Offset(size.width * f, cy), strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Color.White, 10.dp.toPx(), Offset((size.width * f).coerceIn(10.dp.toPx(), size.width - 10.dp.toPx()), cy))
        }
    }
}

@Composable
fun Kv(rows: List<Pair<String, String>>, valueColors: Map<String, Color> = emptyMap()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(k, size = 13, color = T.mute)
                Txt(v, size = 12, mono = true, color = valueColors[k] ?: T.fg, modifier = Modifier.padding(start = 12.dp), align = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}
