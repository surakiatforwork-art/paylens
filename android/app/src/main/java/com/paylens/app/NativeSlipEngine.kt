package com.paylens.app

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

internal object NativeSlipEngine {
    val isLoaded: Boolean = try {
        System.loadLibrary("paylens_native")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private val warmedUp = AtomicBoolean(false)

    @JvmStatic
    private external fun nativeSharpnessAndLight(
        yBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        outLight: IntArray
    ): Float

    @JvmStatic
    private external fun nativePrepareCenterLuma(
        yBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        enhance: Boolean,
        outLuma: ByteArray,
        outStats: IntArray
    ): Boolean

    @JvmStatic
    private external fun nativeCropUprightGrayToArgb(
        yBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        rotation: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        outArgb: IntArray
    ): Boolean

    /** Returns Pair(sharpnessLaplacianVariance, lightHint: -1 bright / 0 ok / +1 dark). */
    fun sharpnessAndLight(frame: ImageProxy): Pair<Float, Int>? {
        if (!isLoaded) return null
        val y = frame.planes.firstOrNull() ?: return null
        if (y.pixelStride != 1 || !y.buffer.isDirect) return null
        val outLight = IntArray(1)
        val sharpness = nativeSharpnessAndLight(
            y.buffer,
            frame.width,
            frame.height,
            y.rowStride,
            outLight
        )
        return sharpness to outLight[0]
    }

    fun prepareCenterLuma(
        frame: ImageProxy,
        enhance: Boolean,
        outLuma: ByteArray,
        outStats: IntArray
    ): Boolean {
        if (!isLoaded) return false
        val y = frame.planes.firstOrNull() ?: return false
        if (y.pixelStride != 1 || !y.buffer.isDirect) return false
        return nativePrepareCenterLuma(
            y.buffer,
            frame.width,
            frame.height,
            y.rowStride,
            enhance,
            outLuma,
            outStats
        )
    }

    /** Zero-copy upright ROI crop directly from rotated camera Y-plane into a small ARGB Bitmap. */
    fun cropUprightRoiBitmap(frame: ImageProxy, roi: Rect, rotation: Int = frame.imageInfo.rotationDegrees): Bitmap? {
        if (!isLoaded) return null
        val y = frame.planes.firstOrNull() ?: return null
        if (y.pixelStride != 1 || !y.buffer.isDirect) return null
        val rw = roi.width()
        val rh = roi.height()
        if (rw < 32 || rh < 24 || rw * rh > 1_200_000) return null
        val pixels = IntArray(rw * rh)
        val ok = nativeCropUprightGrayToArgb(
            y.buffer,
            frame.width,
            frame.height,
            y.rowStride,
            rotation,
            roi.left,
            roi.top,
            roi.right,
            roi.bottom,
            pixels
        )
        if (!ok) return null
        return Bitmap.createBitmap(pixels, rw, rh, Bitmap.Config.ARGB_8888)
    }

    /** Pre-warms ML Kit Barcode & TextRecognizer models once on startup to eliminate first-scan lag. */
    fun warmUpMlKit() {
        if (!warmedUp.compareAndSet(false, true)) return
        try {
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val input = InputImage.fromBitmap(bmp, 0)
            val qr = BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build()
            )
            val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            qr.process(input).addOnCompleteListener { qr.close() }
            ocr.process(input).addOnCompleteListener { ocr.close() }
        } catch (_: Exception) {
        }
    }
}
