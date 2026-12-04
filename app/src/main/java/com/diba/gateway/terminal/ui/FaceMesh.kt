package com.diba.gateway.terminal.ui

import androidx.compose.ui.geometry.Offset

/** A face landmark net (jaw, brow, eyes, nose, mouth) in face units: x and y run from -1 to 1 across the face. */
object FaceMesh {
    val points = ArrayList<Offset>()
    val edges = ArrayList<Pair<Int, Int>>()

    private fun chain(ps: List<Pair<Float, Float>>, closed: Boolean): Int {
        val start = points.size
        ps.forEach { (x, y) -> points.add(Offset((x - 180f) / 76f, (y - 225f) / 98f)) }
        for (i in 1 until ps.size) edges.add((start + i - 1) to (start + i))
        if (closed) edges.add((start + ps.size - 1) to start)
        return start
    }

    private fun arc(a0: Double, a1: Double, n: Int) = (0 until n).map { i ->
        val a = Math.toRadians(a0 + (a1 - a0) * i / (n - 1))
        (180 + 76 * Math.cos(a)).toFloat() to (225 + 98 * Math.sin(a)).toFloat()
    }

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, n: Int) = (0 until n).map { i ->
        val t = i.toDouble() / n * Math.PI * 2
        (cx + rx * Math.cos(t)).toFloat() to (cy + ry * Math.sin(t)).toFloat()
    }

    init {
        chain(arc(8.0, 172.0, 11), false)
        chain(arc(196.0, 344.0, 9), false)
        chain(listOf(128f to 203f, 140f to 196f, 154f to 194f, 168f to 199f), false)
        chain(listOf(192f to 199f, 206f to 194f, 220f to 196f, 232f to 203f), false)
        val le = chain(ellipse(150f, 223f, 13f, 6f, 6), true)
        val re = chain(ellipse(210f, 223f, 13f, 6f, 6), true)
        val nose = chain(listOf(180f to 205f, 180f to 225f, 180f to 244f, 170f to 262f, 180f to 267f, 190f to 262f), false)
        val mouth = chain(listOf(155f to 289f, 167f to 284f, 180f to 283f, 193f to 284f, 205f to 289f, 193f to 296f, 180f to 298f, 167f to 296f), true)
        edges.add(le to (nose + 2)); edges.add(re to (nose + 2)); edges.add((nose + 4) to (mouth + 2))
    }
}
