package com.paylens.app

import android.graphics.Point
import android.graphics.Rect
import kotlin.math.abs

/** Correction is clockwise, relative to the already display-oriented barcode frame. */
internal class SlipRotation(val turn: Int, private val w: Int, private val h: Int) {
    val width = if (turn % 180 == 0) w else h
    val height = if (turn % 180 == 0) h else w

    private fun point(p: Point) = when (turn) {
        90 -> Point(h - p.y, p.x)
        180 -> Point(w - p.x, h - p.y)
        270 -> Point(p.y, w - p.x)
        else -> Point(p)
    }

    fun box(r: Rect?): Rect? {
        r ?: return null
        val a = point(Point(r.left, r.top))
        val b = point(Point(r.right, r.bottom))
        return Rect(minOf(a.x,b.x), minOf(a.y,b.y), maxOf(a.x,b.x), maxOf(a.y,b.y))
    }

    fun corners(points: Array<Point>?): Array<Point>? {
        if (points == null || points.size != 4) return null
        val p = points.map(::point)
        val start = p.indices.minBy { p[it].x + p[it].y }
        val step = if (p[(start+1)%4].x > p[(start+3)%4].x) 1 else 3
        return Array(4) { p[(start + it * step) % 4] }
    }

    companion object {
        fun estimate(corners: Array<Point>?): Int {
            if (corners == null || corners.size != 4) return 0
            val x = corners[1].x - corners[0].x
            val y = corners[1].y - corners[0].y
            return if (abs(x) >= abs(y)) {
                if (x >= 0) 0 else 180
            } else if (y > 0) 270 else 90
        }
    }
}
