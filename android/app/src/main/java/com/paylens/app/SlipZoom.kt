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
    private var decodedAt = 0L
    private var backedOff = false

    // One bounded search per acquisition. Pause on a candidate and never hunt continuously.
    private var emptySince = -1L
    private var emptySamples = 0
    fun start(front: Boolean, limit: Float) = min(limit, if (front) 1.55f else 1f)

    private var baseline: IntArray? = null
    private var changed = 0

    fun missing(now: Long, current: Float, limit: Float, front: Boolean, scene: IntArray?): Float {
        if (previous != 0L && now - previous < 1200L) return current
        if (emptySince < 0L) emptySince = now
        emptySamples++
        if (emptySamples < 3) return current
        val elapsed = now - emptySince
        val base = start(front, limit)
        // Ignore motion during camera zoom and exposure settling. Rearm when a new
        // screen enters the view after the cashier has been waiting for payment.
        if (elapsed >= 3500 && scene != null) {
            val old = baseline
            if (old == null) baseline = scene
            else {
                val moved = scene.indices.count { abs(old[it] - scene[it]) > 38 }
                changed = if (moved >= 18) changed + 1 else 0
                if (changed >= 3) {
                    changed = 0
                    emptySince = now
                    baseline = null
                    return base
                }
            }
        } else {
            baseline = null
            changed = 0
        }
        return min(limit, when {
            elapsed < 400 -> base
            elapsed < 1050 -> if (front) 2.15f else 1.6f
            elapsed < 1850 -> if (front) 2.85f else 2.25f
            elapsed < 2650 -> 1f
            else -> base
        })
    }

    fun target(now: Long, current: Float, limit: Float, x: Float, y: Float,
               w: Float, h: Float, decoded: Boolean, bankLayout: Boolean, krungthai: Boolean = false): Float {
        if (w <= 0f || h <= 0f || limit <= 1f) return current
        emptySince = -1L
        emptySamples = 0
        val stable = previous != 0L && now - previous in 1..1200 &&
            abs(lastX - x) < .10f && abs(lastY - y) < .10f
        if (!stable) {
            missingSince = 0L
            if (now - previous > 1100) backedOff = false
        }
        previous = now
        lastX = x
        lastY = y
        if (decoded) {
            decodedAt = now
            if (missingSince == 0L) missingSince = now
        } else if (now - decodedAt > 1500L) {
            missingSince = 0L
        }
        if (!stable || now - lastChange < 260) return current

        // CameraX zoom crops around the optical centre. Keep all four QR edges visible.
        val extent = max(abs(x - .5f) + w / 2, abs(y - .5f) + h / 2)
        val side = max(w, h)
        var factor = min(1.8f, min(.46f / extent, .30f / side))
        if (decoded) {
            // Keep enough slip card room around the QR for ANY bank layout (left, above, or below QR)
            val room = when {
                krungthai && y < .48f -> {
                    val bottom = y + 4.56f * h
                    val leftAmount = x - 1.15f * w
                    val rightAmount = x + .87f * w
                    .47f / max(.01f, max(bottom - .5f, max(.5f - leftAmount, rightAmount - .5f)))
                }
                bankLayout -> {
                    val left = x - 4.45f * w
                    .47f / max(.01f, .5f - left)
                }
                else -> {
                    // Universal slip card room: leave room toward center/opposite side of QR
                    val needLeft = if (x >= .45f) x - 3.6f * w else x - 1.2f * w
                    val needTop = if (y >= .42f) y - 3.8f * h else y - 1.2f * h
                    val needBottom = if (y < .42f) y + 4.2f * h else y + 1.2f * h
                    val maxSpan = max(.5f - needLeft, max(.5f - needTop, needBottom - .5f))
                    .47f / max(.01f, maxSpan)
                }
            }
            factor = min(factor, min(room, .17f / side))
            if (current > 1f && (room < .98f || (now - missingSince >= 380 && side >= .17f))) {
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
