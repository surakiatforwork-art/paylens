package com.paylens.app

import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

// Keep the image open until this synchronous fallback returns. Only read the Y plane.
internal class CenterQrReader {
    private var lastAttempt = 0L
    private var bytes = ByteArray(0)
    private val histogram = IntArray(256)
    private val lut = ByteArray(256)
    var light: Int? = null
        private set
    var qrCorners: Array<android.graphics.Point>? = null
        private set
    private var resultPoints: Array<com.google.zxing.ResultPoint>? = null
    // Finder patterns only guide metering and zoom. Never use them as a decoded slip.
    private val finders = ArrayList<com.google.zxing.ResultPoint>(8)
    private val hints = mapOf(com.google.zxing.DecodeHintType.NEED_RESULT_POINT_CALLBACK to
        com.google.zxing.ResultPointCallback { point ->
            if (point is com.google.zxing.qrcode.detector.FinderPattern && finders.size < 8)
                finders.add(point)
        })

    private fun triangle(): Array<com.google.zxing.ResultPoint>? {
        for (a in finders) for (b in finders) for (c in finders) {
            if (a === b || b === c || c === a) continue
            val ab = com.google.zxing.ResultPoint.distance(a, b)
            val bc = com.google.zxing.ResultPoint.distance(b, c)
            if (ab < 24f || bc / ab !in .78f..1.28f) continue
            val dot = (a.x-b.x)*(c.x-b.x) + (a.y-b.y)*(c.y-b.y)
            if (kotlin.math.abs(dot) <= .22f * ab * bc) return arrayOf(a,b,c)
        }
        return null
    }

    private val reader = QRCodeReader()

    @Synchronized fun read(frame: ImageProxy): String? {
        light = null
        qrCorners = null
        resultPoints = null
        val now = SystemClock.elapsedRealtime()
        if (now - lastAttempt < 180) return null
        lastAttempt = now
        return try {
            val y = frame.planes.first()
            if (y.pixelStride != 1) return null
            val side = minOf(frame.width, frame.height) * 3 / 4
            if (bytes.size != side * side) bytes = ByteArray(side * side)
            val decoded = if (NativeSlipEngine.isLoaded) {
                val stats = IntArray(3)
                if (!NativeSlipEngine.prepareCenterLuma(frame, false, bytes, stats)) return null
                light = stats[0]
                val low = stats[1]
                val high = stats[2]
                decode(side) ?: if (high - low in 8..115 &&
                    NativeSlipEngine.prepareCenterLuma(frame, true, bytes, stats)
                ) {
                    decode(side)
                } else null
            } else {
                val buffer = y.buffer.duplicate()
                val start = (frame.height - side) / 2 * y.rowStride + (frame.width - side) / 2
                for (row in 0 until side) {
                    buffer.position(start + row * y.rowStride)
                    buffer.get(bytes, row * side, side)
                }
                // Sample the inner half of the crop to avoid metering the background.
                histogram.fill(0)
                var samples = 0
                for (row in side / 4 until side * 3 / 4 step 4) {
                    for (col in side / 4 until side * 3 / 4 step 4) {
                        histogram[bytes[row * side + col].toInt() and 255]++
                        samples++
                    }
                }
                fun percentile(percent: Int): Int {
                    var n = 0
                    for (i in histogram.indices) {
                        n += histogram[i]
                        if (n * 100 >= samples * percent) return i
                    }
                    return 255
                }
                val low = percentile(3)
                val high = percentile(97)
                light = when {
                    high < 95 -> 1
                    low > 165 && high >= 230 -> -1
                    else -> 0
                }
                decode(side) ?: if (high - low in 8..100) {
                    // Limited gain avoids turning noise in almost flat frames into edges.
                    val gain = minOf(12f, 220f / (high - low))
                    val mid = (high + low) / 2f
                    for (i in lut.indices) lut[i] = (128 + (i - mid) * gain).toInt().coerceIn(0, 255).toByte()
                    for (i in bytes.indices) bytes[i] = lut[bytes[i].toInt() and 255]
                    decode(side)
                } else null
            }
            // ZXing returns bottom-left, top-left and top-right finder centres.
            // The 33-module Mini QR has 26 modules between finder centres.
            val pts = resultPoints
            if (pts != null && pts.size >= 3) {
                val a = pts[1]
                val b = pts[2]
                val c = pts[0]
                fun corner(u: Float, v: Float): android.graphics.Point {
                    val x = a.x + u * (b.x - a.x) + v * (c.x - a.x) + (frame.width - side) / 2
                    val y = a.y + u * (b.y - a.y) + v * (c.y - a.y) + (frame.height - side) / 2
                    val (rx, ry) = when (frame.imageInfo.rotationDegrees) {
                        90 -> frame.height - y to x
                        180 -> frame.width - x to frame.height - y
                        270 -> y to frame.width - x
                        else -> x to y
                    }
                    return android.graphics.Point(rx.toInt(), ry.toInt())
                }
                val pad = 3.5f / 26f
                qrCorners = arrayOf(corner(-pad, -pad), corner(1+pad, -pad),
                    corner(1+pad, 1+pad), corner(-pad, 1+pad))
            }
            decoded
        } catch (_: Exception) {
            null
        }
    }

    private fun decode(side: Int): String? {
        return try {
            val src = PlanarYUVLuminanceSource(bytes, side, side, 0, 0, side, side, false)
            finders.clear()
            reader.decode(BinaryBitmap(HybridBinarizer(src)), hints).also { resultPoints = it.resultPoints }.text?.takeIf { it.isNotBlank() }
        } catch (_: com.google.zxing.ReaderException) {
            if (resultPoints == null) resultPoints = triangle()
            null
        } finally {
            reader.reset()
        }
    }
}
