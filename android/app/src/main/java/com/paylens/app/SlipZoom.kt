package com.paylens.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Positions and sizes are fractions of the upright camera frame. */
internal class SlipZoom {
    private var previous = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var lastChange = 0L
    private var missingSince = 0L
    private var backedOff = false

    fun target(now: Long, current: Float, limit: Float, x: Float, y: Float,
               w: Float, h: Float, decoded: Boolean, bankLayout: Boolean): Float {
        if (w <= 0f || h <= 0f || limit <= 1f) return current
        val stable = previous != 0L && now - previous in 1..1200 &&
            abs(lastX - x) < .10f && abs(lastY - y) < .10f
        if (!stable) {
            missingSince = 0L
            if (now - previous > 2000) backedOff = false
        }
        previous = now
        lastX = x
        lastY = y
        if (!decoded) missingSince = 0L else if (missingSince == 0L) missingSince = now
        if (!stable || now - lastChange < 560) return current

        // CameraX zoom crops around the optical centre. Keep all four QR edges visible.
        val extent = max(abs(x - .5f) + w / 2, abs(y - .5f) + h / 2)
        val side = max(w, h)
        var factor = min(1.5f, min(.46f / extent, .30f / side))
        if (decoded) {
            // Leave room on the left for the MAKE or K PLUS amount in sensor coordinates.
            val left = if (bankLayout) x - 4.45f * w else x - w / 2
            val room = .47f / max(.01f, .5f - left)
            factor = min(factor, min(room, .17f / side))
            if (now - missingSince >= 950 && current > 1f && (room < .98f || side >= .17f)) {
                backedOff = true
                lastChange = now
                return max(1f, current / 1.3f)
            }
        }
        if (side > .56f || extent > .495f && side > .24f) {
            lastChange = now
            return max(1f, current / 1.3f)
        }
        if (backedOff || factor < 1.10f || current >= limit) return current
        lastChange = now
        return min(limit, current * factor)
    }
}
