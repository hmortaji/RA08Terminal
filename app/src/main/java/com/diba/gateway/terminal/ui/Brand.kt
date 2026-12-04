package com.diba.gateway.terminal.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun parse(d: String, evenOdd: Boolean = false): Path =
    PathParser().parsePathString(d).toPath().also { if (evenOdd) it.fillType = PathFillType.EvenOdd }

val LogoBlue = Color(0xFF009FE3)
val LogoPurple = Color(0xFF5C2483)

/** The Diba mark: one blue and three purple shapes. 36 x 47 design units. */
@Composable
fun DibaMark(modifier: Modifier = Modifier, purple: Color = T.purple) {
    val blue = remember { parse(Svg.LOGO_BLUE) }
    val violet = remember { Svg.LOGO_PURPLE.map { parse(it) } }
    Canvas(modifier.aspectRatio(36f / 47f)) {
        val s = size.width / 36f
        withTransform({ scale(s, s, Offset.Zero) }) {
            drawPath(blue, LogoBlue)
            violet.forEach { drawPath(it, purple) }
        }
    }
}

/** The Diba Technology wordmark, drawn in one colour (white on the dark panel). 501 x 160 design units. */
@Composable
fun DibaWordmark(modifier: Modifier = Modifier, color: Color = Color.White) {
    val paths = remember { Svg.WORDMARK.map { parse(it, evenOdd = true) } }
    Canvas(modifier.aspectRatio(501f / 160f)) {
        val s = size.width / 501f
        withTransform({ scale(s, s, Offset.Zero); translate(-2814f, -854f) }) { paths.forEach { drawPath(it, color) } }
    }
}

/** Line icons from the sketch, drawn on a 24 unit grid. */
@Composable
fun LineIcon(d: String, tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val path = remember(d) { parse(d) }
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24f
        withTransform({ scale(s, s, Offset.Zero) }) {
            drawPath(path, tint, style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
