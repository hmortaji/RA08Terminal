package com.diba.gateway.terminal.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.sqrt

/*
 * The Diba Technology lockup assembling in five seconds, as in the loading screen of docs/ui-sketch.html:
 *   0.6 s  two small pieces glide in from the upper left, with fading trails and sparkles
 *   1.4 s  the two chevron halves lock together and a light sweeps across them
 *   2.6 s  the chevron slides from the centre to its place on the left
 *   2.8 s  DIBA, then TECHNOLOGY, rise into place
 *   4.0 s  a halo ring pulses out and fades
 * All of the logo is white on the dark loading screen. Times and distances are the sketch's own, in logo units
 * (the lockup is 501 x 159). Keep the two in step.
 */

private val GLIDE = CubicBezierEasing(.16f, 1f, .3f, 1f)
private val LUX = CubicBezierEasing(.22f, 1f, .36f, 1f)
private val EASE_OUT = CubicBezierEasing(0f, 0f, .58f, 1f)
private val EASE_IN_OUT = CubicBezierEasing(.42f, 0f, .58f, 1f)

/** Length of the whole choreography, in seconds. */
const val LOGO_ASSEMBLY_SECONDS = 5.4f

/**
 * A CSS-style keyframe track: [stops] are 0..1 offsets within [dur] seconds after [delay], [vals] the values there,
 * and [ease] applies to each stretch between two stops. Before the delay it holds the first value, after the end the last.
 */
internal fun track(time: Float, delay: Float, dur: Float, ease: Easing, stops: FloatArray, vals: FloatArray): Float {
    val p = (time - delay) / dur
    if (p <= 0f) return vals[0]
    if (p >= 1f) return vals[vals.size - 1]
    var i = 0
    while (i < stops.size - 2 && p > stops[i + 1]) i++
    val local = (p - stops[i]) / (stops[i + 1] - stops[i])
    return vals[i] + (vals[i + 1] - vals[i]) * ease.transform(local.coerceIn(0f, 1f))
}

private fun f(vararg v: Float) = v

/** Whether [time] falls inside an animation, so a shape that is hidden before it starts stays hidden. */
private fun started(time: Float, delay: Float) = time > delay

private class Piece(val path: Path) {
    val centre: Offset = path.getBounds().center
}

private class Sparkle(val x: Float, val y: Float, val r: Float, val color: Color, val at: Float, val path: Path)

private fun sparklePath(r: Float) = Path().apply {
    moveTo(0f, -r); quadraticBezierTo(0f, 0f, r, 0f); quadraticBezierTo(0f, 0f, 0f, r); quadraticBezierTo(0f, 0f, -r, 0f); quadraticBezierTo(0f, 0f, 0f, -r); close()
}

/** Draws [p] moved by (dx, dy) and scaled by [s] around its own centre, as CSS transform-box: fill-box does. */
private fun DrawScope.piece(p: Piece, color: Color, alpha: Float, dx: Float = 0f, dy: Float = 0f, s: Float = 1f) {
    if (alpha <= 0.001f) return
    withTransform({
        translate(dx, dy)
        scale(s, s, p.centre)
    }) { drawPath(p.path, color.copy(alpha = color.alpha * alpha.coerceIn(0f, 1f))) }
}

/**
 * The animated lockup. It plays once each time it enters the screen and then rests on the finished logo.
 * The halo and the chevron's start position reach outside the box; nothing is clipped.
 */
@Composable
fun LogoAssembly(modifier: Modifier = Modifier, color: Color = Color.White) {
    // logo units: the source drawing sits at 2814, 854
    val paths = remember { Svg.WORDMARK.map { parse(it, evenOdd = true).apply { translate(Offset(-2814f, -854f)) } } }
    val diba = remember { paths.subList(0, 4).map { Piece(it) } }
    val tech = remember { paths.subList(4, 14).map { Piece(it) } }
    val wingBlue = remember { Piece(paths[14]) }
    val wingPurple = remember { Piece(paths[15]) }
    val frag1 = remember { Piece(paths[16]) }
    val frag2 = remember { Piece(paths[17]) }
    val chevron = remember { Path().apply { addPath(paths[14]); addPath(paths[15]) } }
    val sparkles = remember {
        listOf(
            Sparkle(2f, 5f, 6.5f, Color(0xFFE0F2FE), .62f, sparklePath(6.5f)),
            Sparkle(59f, -2f, 6f, Color(0xFFD8B4FE), .94f, sparklePath(6f)),
            Sparkle(129f, 74f, 6.5f, Color(0xFF7DD3FC), 1.24f, sparklePath(6.5f)),
            Sparkle(87f, 156f, 5.5f, Color(0xFF38BDF8), 2.52f, sparklePath(5.5f)),
            Sparkle(465f, 26f, 6.5f, Color(0xFFC084FC), 3.98f, sparklePath(6.5f))
        )
    }
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) { clock.animateTo(LOGO_ASSEMBLY_SECONDS, tween((LOGO_ASSEMBLY_SECONDS * 1000).toInt(), easing = LinearEasing)) }

    Canvas(modifier.aspectRatio(501f / 159f)) {
        val time = clock.value
        val u = size.width / 501f
        withTransform({ scale(u, u, Offset.Zero) }) {
            // the aura that swells behind the logo as it wakes
            val auraA = track(time, 0f, 5.2f, LUX, f(0f, .24f, .74f, 1f), f(0f, .6f, .51f, .29f))
            val auraS = track(time, 0f, 5.2f, LUX, f(0f, .24f, .74f, 1f), f(.68f, 1.06f, 1.14f, 1f))
            if (auraA > 0.01f) {
                val c = Offset(250.5f, 79.5f); val r = 217f * auraS
                drawCircle(Brush.radialGradient(0f to Color(0x7A8A45BD), .48f to Color(0x38009FE3), .74f to Color.Transparent, center = c, radius = r), r, c, alpha = auraA)
            }

            // the halo ring at the end
            if (started(time, 3.98f)) {
                val a = track(time, 3.98f, 1.45f, GLIDE, f(0f, .28f, 1f), f(0f, .78f, 0f))
                if (a > 0.001f) {
                    val s = track(time, 3.98f, 1.45f, GLIDE, f(0f, 1f), f(.76f, 1.24f))
                    val w = track(time, 3.98f, 1.45f, GLIDE, f(0f, 1f), f(3f, .6f))
                    val rx = 213f * s; val ry = 77f * s
                    drawOval(
                        Brush.linearGradient(listOf(Color(0xE68A45BD), Color(0xCC009FE3), Color(0x337DD3FC)), Offset(250.5f - rx, 79.5f - ry), Offset(250.5f + rx, 79.5f + ry)),
                        Offset(250.5f - rx, 79.5f - ry), Size(rx * 2, ry * 2), alpha = a, style = Stroke(w)
                    )
                }
            }

            // the chevron and its pieces, starting at the centre and sliding left into place
            val shift = track(time, 2.6f, 1.15f, LUX, f(0f, 1f), f(189f, 0f))
            withTransform({ translate(shift, 0f) }) {
                // fading trails behind the two pieces
                for ((p, d) in listOf(frag1 to .62f, frag2 to .94f)) {
                    if (!started(time, d)) continue
                    val a = track(time, d, .95f, EASE_OUT, f(0f, .35f, 1f), f(0f, .55f, 0f))
                    val k = track(time, d, .95f, EASE_OUT, f(0f, 1f), f(1f, 0f))
                    piece(p, color, a * .45f, -45f * k, -34f * k)
                }
                // the two pieces glide in
                for ((p, m) in listOf(frag1 to Triple(.6f, f(-72f, 3f, 0f), f(-54f, 2f, 0f)), frag2 to Triple(.92f, f(-64f, 2f, 0f), f(-48f, 1.5f, 0f)))) {
                    val (d, xs, ys) = m
                    if (!started(time, d)) continue
                    val st = f(0f, .65f, 1f)
                    val s0 = if (p === frag1) .76f else .78f
                    piece(p, color, track(time, d, 1.15f, GLIDE, st, f(0f, 1f, 1f)), track(time, d, 1.15f, GLIDE, st, xs), track(time, d, 1.15f, GLIDE, st, ys),
                        track(time, d, 1.15f, GLIDE, st, f(s0, 1.03f, 1f)))
                }
                // the chevron halves lock together
                val ws = f(0f, .7f, 1f)
                if (started(time, 1.4f)) piece(wingPurple, color, track(time, 1.4f, 1.15f, LUX, ws, f(0f, 1f, 1f)), track(time, 1.4f, 1.15f, LUX, ws, f(-34f, 2f, 0f)),
                    track(time, 1.4f, 1.15f, LUX, ws, f(-24f, 1f, 0f)), track(time, 1.4f, 1.15f, LUX, ws, f(.95f, 1.01f, 1f)))
                if (started(time, 1.58f)) piece(wingBlue, color, track(time, 1.58f, 1.15f, LUX, ws, f(0f, 1f, 1f)), track(time, 1.58f, 1.15f, LUX, ws, f(-36f, 2f, 0f)),
                    track(time, 1.58f, 1.15f, LUX, ws, f(28f, -1f, 0f)), track(time, 1.58f, 1.15f, LUX, ws, f(.95f, 1.01f, 1f)))
                // a slanted light sweeps across the chevron
                if (started(time, 2.15f)) {
                    val a = track(time, 2.15f, .95f, EASE_IN_OUT, f(0f, .3f, .75f, 1f), f(0f, .78f, .35f, 0f))
                    if (a > 0.001f) {
                        val x = track(time, 2.15f, .95f, EASE_IN_OUT, f(0f, 1f), f(-100f, 170f))
                        val lean = 0.404f * 79.5f // skewX(-22deg) about the band's centre
                        val band = Path().apply { moveTo(x + lean, 0f); lineTo(x + 40f + lean, 0f); lineTo(x + 40f - lean, 159f); lineTo(x - lean, 159f); close() }
                        val n = 1f / sqrt(1f + 0.404f * 0.404f); val w = 40f * n
                        val start = Offset(x, 79.5f)
                        clipPath(chevron) {
                            drawPath(band, Brush.linearGradient(listOf(Color(0x00FFFFFF), Color(0xB8E0F2FE), Color(0x00FFFFFF)), start, Offset(start.x + w * n, start.y + w * n * 0.404f)), alpha = a)
                        }
                    }
                }
                sparkles.take(4).forEach { ping(it, time) }
            }

            // the wordmark rises into place
            if (started(time, 2.82f)) {
                val a = track(time, 2.82f, 1.05f, LUX, f(0f, 1f), f(0f, 1f))
                val dx = track(time, 2.82f, 1.05f, LUX, f(0f, 1f), f(-18f, 0f))
                val dy = track(time, 2.82f, 1.05f, LUX, f(0f, 1f), f(12f, 0f))
                diba.forEach { piece(it, color, a, dx, dy) }
            }
            if (started(time, 3.1f)) {
                val a = track(time, 3.1f, 1.05f, LUX, f(0f, 1f), f(0f, 1f))
                val dy = track(time, 3.1f, 1.05f, LUX, f(0f, 1f), f(10f, 0f))
                tech.forEach { piece(it, color, a, 0f, dy) }
            }
            ping(sparkles[4], time)
        }
    }
}

/** A four-point sparkle that flashes, grows and turns once. */
private fun DrawScope.ping(s: Sparkle, time: Float) {
    if (!started(time, s.at)) return
    val st = f(0f, .3f, 1f)
    val a = track(time, s.at, .9f, GLIDE, st, f(0f, 1f, 0f))
    if (a <= 0.001f) return
    val k = track(time, s.at, .9f, GLIDE, st, f(.4f, 1.35f, .8f))
    val r = track(time, s.at, .9f, GLIDE, st, f(0f, 45f, 90f))
    withTransform({ translate(s.x, s.y); rotate(r, Offset.Zero); scale(k, k, Offset.Zero) }) { drawPath(s.path, s.color, alpha = a) }
}

/** The loading screen's dark purple ground with two slow glows, purple at the upper left and blue at the lower right. */
@Composable
fun LoadingBackdrop() {
    val t = rememberInfiniteTransition(label = "backdrop")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(18000, easing = EASE_IN_OUT), RepeatMode.Reverse), label = "purple")
    val c by t.animateFloat(0f, 1f, infiniteRepeatable(tween(20000, easing = EASE_IN_OUT), RepeatMode.Reverse), label = "blue")
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val far = sqrt(w * w * .25f + h * h * .49f)
        drawRect(Brush.radialGradient(listOf(Color(0xFF120D22), Color(0xFF0B0814)), Offset(w / 2, h * .3f), far * .78f))
        // sizes and drift as in the sketch on a 400 x 711 screen
        val pr = w * .375f * (1f + .1f * p); val pc = Offset(w * .155f + 2 * pr * .1f * p, h * .09f + 2 * pr * .12f * p)
        drawCircle(Brush.radialGradient(0f to Color(0xD95C2483), .7f to Color(0x005C2483), center = pc, radius = pr), pr, pc, alpha = .44f)
        val cr = w * .35f * (1f + .14f * c); val cc = Offset(w * .85f - 2 * cr * .1f * c, h * .9f - 2 * cr * .1f * c)
        drawCircle(Brush.radialGradient(0f to Color(0xAD009FE3), .7f to Color(0x00009FE3), center = cc, radius = cr), cr, cc, alpha = .44f)
    }
}
