package com.paylens.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

enum class ScanBoxState { IDLE, VALID, WARN, ERROR }

data class TrackedQrBox(
    val rect: RectF,
    val state: ScanBoxState,
    val label: String
)

private fun zoomPresets(limit: Float): List<Float> {
    val max = limit.coerceAtLeast(1f)
    val steps = if (max > 4f) listOf(1f, 1.5f, 2f, 3f, 4f) else listOf(1f, 1.5f, 2f, 3f)
    return steps.filter { it < max - .1f } + max
}

@Suppress("DEPRECATION")
private fun vibrate(context: Context, doublePulse: Boolean = false) {
    try {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (doublePulse) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 70, 50, 70), -1))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } else {
            vibrator.vibrate(if (doublePulse) 140 else 40)
        }
    } catch (_: Exception) {
    }
}

/**
 * Maps ML Kit barcode boundingBox (in rotated image space) into PreviewView pixel coordinates
 * matching FILL_CENTER scaling and mirroring for front camera.
 */
private fun mapBoundingBoxToView(
    box: android.graphics.Rect,
    imageWidth: Int,
    imageHeight: Int,
    rotationDegrees: Int,
    viewWidth: Int,
    viewHeight: Int,
    isFrontCamera: Boolean
): RectF {
    val rotated = rotationDegrees == 90 || rotationDegrees == 270
    val srcW = (if (rotated) imageHeight else imageWidth).toFloat()
    val srcH = (if (rotated) imageWidth else imageHeight).toFloat()
    if (srcW <= 0f || srcH <= 0f || viewWidth <= 0 || viewHeight <= 0) return RectF()

    val scale = max(viewWidth / srcW, viewHeight / srcH)
    val offsetX = (viewWidth - srcW * scale) / 2f
    val offsetY = (viewHeight - srcH * scale) / 2f

    var left = box.left * scale + offsetX
    var right = box.right * scale + offsetX
    val top = box.top * scale + offsetY
    val bottom = box.bottom * scale + offsetY

    if (isFrontCamera) {
        val ml = viewWidth - right
        val mr = viewWidth - left
        left = ml
        right = mr
    }

    // Add a slight breathing pad around the QR code so corner brackets look crisp
    val pad = min(right - left, bottom - top) * 0.14f
    return RectF(
        (left - pad).coerceIn(0f, viewWidth.toFloat()),
        (top - pad).coerceIn(0f, viewHeight.toFloat()),
        (right + pad).coerceIn(0f, viewWidth.toFloat()),
        (bottom + pad).coerceIn(0f, viewHeight.toFloat())
    )
}

@OptIn(ExperimentalCamera2Interop::class)
@SuppressLint("ClickableViewAccessibility", "UnsafeOptInUsageError")
@Composable
fun CameraScannerPanel(
    isDemo: Boolean,
    useFrontCamera: Boolean,
    onToggleCamera: () -> Unit,
    onCameraReady: (Boolean) -> Unit,
    onScanCode: (String, Long) -> Result<PaymentRecord>,
    onPaymentSuccess: (PaymentRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var hasAutofocus by remember { mutableStateOf(true) }
    var isResolved by remember { mutableStateOf(false) }

    var trackedBox by remember { mutableStateOf<TrackedQrBox?>(null) }
    var lastBoxSeenAt by remember { mutableLongStateOf(0L) }
    val mismatched = remember { mutableMapOf<String, String>() }
    var lastRejectedCode by remember { mutableStateOf("") }
    var lastRejectedAt by remember { mutableLongStateOf(0L) }
    var feedbackText by remember {
        mutableStateOf(
            if (isDemo) "โหมดทดลอง · กดปุ่มจำลองด้านล่าง"
            else "จ่อ QR บนสลิปเข้ากรอบ · แตะเพื่อโฟกัส"
        )
    }
    var feedbackState by remember { mutableStateOf(ScanBoxState.IDLE) }

    // Animated tap-to-focus ring
    var focusTap by remember { mutableStateOf<Offset?>(null) }
    var focusTapKey by remember { mutableLongStateOf(0L) }

    var manualZoom by remember(useFrontCamera) { mutableStateOf(false) }
    var lastAssist by remember(useFrontCamera) { mutableLongStateOf(0L) }
    var lastSeen by remember(useFrontCamera) { mutableLongStateOf(0L) }
    var lastPoint by remember(useFrontCamera) { mutableStateOf<Offset?>(null) }
    var generation by remember { mutableStateOf(0) }

    var distanceHint by remember(useFrontCamera) { mutableStateOf<String?>(null) }
    var lightHint by remember(useFrontCamera) { mutableStateOf<String?>(null) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val workerExecutor = remember { Executors.newFixedThreadPool(2) }
    val textReader = remember {
        com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
        )
    }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAllPotentialBarcodes()
                .build()
        )
    }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    var autoZoom by remember(useFrontCamera) { mutableStateOf(SlipZoom()) }

    fun changeZoom(value: Float) {
        val camera = activeCamera ?: return
        val next = value.coerceIn(1f, maxZoom)
        if (kotlin.math.abs(next - zoomRatio) < .01f) return
        zoomRatio = next
        camera.cameraControl.setZoomRatio(next)
    }

    // A modest first step helps fixed-focus front cameras find a distant slip.
    LaunchedEffect(activeCamera, manualZoom, isResolved) {
        if (activeCamera == null || manualZoom || isResolved || isDemo) return@LaunchedEffect
        delay(850)
        if (useFrontCamera && lastBoxSeenAt == 0L && zoomRatio == 1f) changeZoom(1.5f)
    }

    LaunchedEffect(lastBoxSeenAt, manualZoom, activeCamera, isResolved) {
        if (lastBoxSeenAt == 0L || isResolved || manualZoom || isDemo) return@LaunchedEffect
        delay(2500)
        autoZoom = SlipZoom()
        changeZoom(1f)
    }

    // Clear stale bounding box after QR leaves frame
    LaunchedEffect(lastBoxSeenAt, isResolved) {
        if (lastBoxSeenAt == 0L || isResolved) return@LaunchedEffect
        delay(550)
        if (!isResolved && System.currentTimeMillis() - lastBoxSeenAt >= 520) {
            trackedBox = null
            distanceHint = null
            if (feedbackState != ScanBoxState.IDLE) {
                feedbackState = ScanBoxState.IDLE
                feedbackText = when {
                    isDemo -> "โหมดทดลอง · กดปุ่มจำลองด้านล่าง"
                    hasAutofocus -> "AF พร้อม · ให้เห็น QR และยอดเงินพร้อมกัน"
                    else -> "ยื่นสลิปให้เห็น QR และยอดเงินพร้อมกัน"
                }
            }
        }
    }

    // Clear focus ring animation after 650ms
    LaunchedEffect(focusTapKey) {
        if (focusTapKey == 0L) return@LaunchedEffect
        delay(650)
        focusTap = null
    }

    // Bind CameraX whenever camera facing changes
    LaunchedEffect(useFrontCamera) {
        val token = ++generation
        activeCamera = null
        lastBoxSeenAt = 0L
        autoZoom = SlipZoom()
        trackedBox = null
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                if (token != generation) return@addListener
                val provider = providerFuture.get()
                val preferred = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val other = if (useFrontCamera) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                val selector = if (provider.hasCamera(preferred)) preferred else other
                provider.unbindAll()

                fun resolution(width: Int, height: Int) = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(width, height),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val previewBuilder = Preview.Builder().setResolutionSelector(resolution(1920, 1440))
                val preview = previewBuilder.build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }

                val analysisBuilder = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution(1280, 960))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                val fallback = CenterQrReader()
                var previousLight = 0
                var stableSamples = 0
                var lastCorrection = 0L
                var lastDirection = ""
                var directionCount = 0
                val votes = SlipFrames()
                val timing = ScannerTiming()
                val analysis = analysisBuilder.build().also { imageAnalysis ->
                    imageAnalysis.setAnalyzer(executor) { imageProxy ->
                        val mediaImage = imageProxy.image
                        if (mediaImage == null || isDemo || isResolved || token != generation) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        val rotation = imageProxy.imageInfo.rotationDegrees
                        val imgW = imageProxy.width
                        val imgH = imageProxy.height
                        val startNs = System.nanoTime()

                        // Item 3: Fast Rust zero-copy blur gate (<0.2ms) drops motion-blurred frames early
                        val nativeMetrics = NativeSlipEngine.sharpnessAndLight(imageProxy)
                        if (nativeMetrics != null && nativeMetrics.first < 12f) {
                            imageProxy.close()
                            return@setAnalyzer
                        }

                        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
                        val task = try {
                            scanner.process(inputImage)
                        } catch (_: Exception) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        task.continueWith(workerExecutor) { result ->
                            val mlDoneNs = System.nanoTime()
                            val codes = if (result.isSuccessful) result.result else emptyList()
                            val missed = codes.none { !it.rawValue.isNullOrBlank() }
                            val backup = if (missed) fallback.read(imageProxy) else null
                            timing.record(startNs, mlDoneNs, System.nanoTime(), backup != null || codes.any { !it.rawValue.isNullOrBlank() })
                            val raws = codes.mapNotNull { it.rawValue?.trim()?.takeIf(String::isNotEmpty) }
                            val rawQr = backup?.trim() ?: raws.singleOrNull()
                            val uprightW = if (rotation % 180 == 0) imgW else imgH
                            val uprightH = if (rotation % 180 == 0) imgH else imgW
                            // Item 1: QR-anchored ROI OCR (3-6x faster) with full-frame fallback
                            val amount = if (rawQr != null && SlipCheck.validQr(rawQr)) {
                                runCatching {
                                    val anchor = codes.singleOrNull { it.rawValue?.trim() == rawQr }
                                    val corners = if (backup != null) fallback.qrCorners else anchor?.cornerPoints
                                    val region = anchor?.boundingBox ?: corners?.let { pts ->
                                        android.graphics.Rect(pts.minOf { it.x }, pts.minOf { it.y },
                                            pts.maxOf { it.x }, pts.maxOf { it.y })
                                    }
                                    val roi = SlipLayout.computeAmountRoi(rawQr, region, uprightW, uprightH)
                                    val roiBmp = roi?.let { NativeSlipEngine.cropUprightRoiBitmap(imageProxy, it) }
                                    val fromRoi = if (roi != null && roiBmp != null) {
                                        try {
                                            val roiText = com.google.android.gms.tasks.Tasks.await(
                                                textReader.process(InputImage.fromBitmap(roiBmp, 0))
                                            )
                                            SlipLayout.read(rawQr, roiText, region, corners, uprightW, roi.left, roi.top)
                                        } finally {
                                            roiBmp.recycle()
                                        }
                                    } else null
                                    fromRoi ?: run {
                                        val fullText = com.google.android.gms.tasks.Tasks.await(textReader.process(inputImage))
                                        SlipLayout.read(rawQr, fullText, region, corners, uprightW)
                                    }
                                }.getOrNull()
                            } else null
                            val stableAmount = votes.accept(rawQr.orEmpty(), amount, android.os.SystemClock.elapsedRealtime())
                            val evidence = if (stableAmount) amount else null
                            val lightReading = if (missed && backup == null) (fallback.light ?: nativeMetrics?.second) else null
                            Triple(codes, backup, Triple(lightReading, evidence, amount))
                        }.addOnSuccessListener { (barcodes, backup, readings) ->
                                val (light, observed, candidate) = readings
                                if (token != generation || isResolved) return@addOnSuccessListener
                                if (light != null) {
                                    stableSamples = if (previousLight == light) stableSamples + 1 else 1
                                    previousLight = light
                                    if (stableSamples >= 2) {
                                        lightHint = when (light) {
                                            1 -> "ภาพมืด · เพิ่มความสว่างจอที่แสดงสลิป"
                                            -1 -> "ภาพสว่างจ้า · เอียงจอหลบแสงสะท้อน"
                                            else -> null
                                        }
                                        val now = android.os.SystemClock.elapsedRealtime()
                                        val camera = activeCamera
                                        val exp = camera?.cameraInfo?.exposureState
                                        if (camera != null && exp != null && exp.isExposureCompensationSupported &&
                                            now - lastCorrection >= 1200 && (light != 0 || stableSamples >= 6)) {
                                            val range = exp.exposureCompensationRange
                                            val current = exp.exposureCompensationIndex
                                            val step = if (light == 0) -current.compareTo(0) else light
                                            val target = (current + step).coerceIn(-2, 2).coerceIn(range.lower, range.upper)
                                            if (target != current) {
                                                camera.cameraControl.setExposureCompensationIndex(target)
                                                lastCorrection = now
                                                stableSamples = 0
                                            }
                                        }
                                    }
                                }
                                val qr = barcodes.filter { it.boundingBox != null }.maxByOrNull {
                                    val b = it.boundingBox!!
                                    val distance = kotlin.math.hypot(b.exactCenterX() - (if (rotation % 180 == 0) imgW else imgH) / 2f,
                                        b.exactCenterY() - (if (rotation % 180 == 0) imgH else imgW) / 2f)
                                    (if (it.rawValue.isNullOrBlank()) 0f else 10000f) - distance
                                }
                                val raw = backup ?: qr?.rawValue
                                val box = if (backup == null) qr?.boundingBox else {
                                    val w = if (rotation % 180 == 0) imgW else imgH
                                    val h = if (rotation % 180 == 0) imgH else imgW
                                    android.graphics.Rect(0, 0, w, h)
                                }
                                if (box != null && !isResolved) {
                                    val mapped = mapBoundingBoxToView(
                                        box = box,
                                        imageWidth = imgW,
                                        imageHeight = imgH,
                                        rotationDegrees = rotation,
                                        viewWidth = previewView.width,
                                        viewHeight = previewView.height,
                                        isFrontCamera = useFrontCamera
                                    )
                                    val now = System.currentTimeMillis()
                                    lastBoxSeenAt = now

                                    if (mapped.isEmpty) return@addOnSuccessListener
                                    val searching = raw.isNullOrBlank()
                                    val needsAmount = !searching && candidate == null && SlipCheck.validQr(raw.orEmpty().trim())
                                    if (!manualZoom && backup == null && barcodes.size == 1 && (searching || needsAmount)
                                        && now >= lastAssist - 200L && !mismatched.containsKey(raw.orEmpty().trim())) {
                                        val fw = (if (rotation % 180 == 0) imgW else imgH).toFloat()
                                        val fh = (if (rotation % 180 == 0) imgH else imgW).toFloat()
                                        val next = autoZoom.target(android.os.SystemClock.elapsedRealtime(), zoomRatio,
                                            maxZoom, box.exactCenterX() / fw, box.exactCenterY() / fh,
                                            box.width() / fw, box.height() / fh, needsAmount,
                                            needsAmount && SlipLayout.isKBank(raw.orEmpty().trim()))
                                        changeZoom(next)
                                    }
                                    if (raw.isNullOrBlank()) {
                                        val cam = activeCamera ?: return@addOnSuccessListener
                                        val point = Offset(mapped.centerX(), mapped.centerY())
                                        val span = min(previewView.width, previewView.height)
                                        val stable = now - lastSeen < 450 && lastPoint?.let { (it - point).getDistance() < span * .09f } == true
                                        val rotated = rotation == 90 || rotation == 270
                                        val scale = max(previewView.width.toFloat() / (if (rotated) imgH else imgW),
                                            previewView.height.toFloat() / (if (rotated) imgW else imgH))
                                        val guide = span * .66f
                                        val ratio = max(box.width(), box.height()) * scale / guide
                                        val offset = (point - Offset(previewView.width / 2f, previewView.height / 2f)).getDistance()
                                        val direction = when {
                                            ratio > .93f -> "ถอยสลิปออกอีกนิด ให้เห็น QR ครบ"
                                            offset > guide * .26f -> "ให้เห็นทั้งยอดและ QR ในภาพ"
                                            ratio < .18f -> "ขยับเข้าใกล้ · ให้เห็นยอดและ QR"
                                            else -> "ระยะพอดี · ถือสลิปให้นิ่ง"
                                        }
                                        directionCount = if (stable && lastDirection == direction) directionCount + 1 else 1
                                        lastDirection = direction
                                        if (directionCount >= 2) distanceHint = direction
                                        lastSeen = now
                                        lastPoint = point
                                        trackedBox = TrackedQrBox(mapped, ScanBoxState.IDLE, "กำลังอ่าน QR")
                                        if (stable && now - lastAssist > 1300) {
                                            lastAssist = now
                                            if (hasAutofocus) {
                                                val target = previewView.meteringPointFactory.createPoint(point.x, point.y)
                                                cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(target,
                                                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                                    .setAutoCancelDuration(2, TimeUnit.SECONDS).build())
                                            }
                                        }
                                        return@addOnSuccessListener
                                    }
                                    val rejected = mismatched[raw.trim()]
                                    if (rejected != null) {
                                        feedbackState = ScanBoxState.ERROR
                                        feedbackText = rejected
                                        trackedBox = TrackedQrBox(mapped, feedbackState, "ยอดไม่ตรง")
                                        return@addOnSuccessListener
                                    }
                                    // Cooldown only for repeated same rejected code
                                    if (raw == lastRejectedCode && now - lastRejectedAt < 2000) {
                                        trackedBox = TrackedQrBox(mapped, feedbackState, feedbackText)
                                        return@addOnSuccessListener
                                    }

                                    if (SlipCheck.validQr(raw.trim()) && observed == null) {
                                        feedbackState = ScanBoxState.WARN
                                        feedbackText = when {
                                            barcodes.count { !it.rawValue.isNullOrBlank() } > 1 -> "แสดงสลิปครั้งละใบ"
                                            candidate != null -> "กำลังเทียบยอด · ถือสลิปให้นิ่ง"
                                            else -> "ให้เห็นยอดครบทุกหลักและ QR ในภาพเดียว"
                                        }
                                        trackedBox = TrackedQrBox(mapped, feedbackState, "ตรวจยอด")
                                        return@addOnSuccessListener
                                    }
                                    onScanCode(raw, observed ?: 0L).onSuccess { paid ->
                                        isResolved = true
                                        onPaymentSuccess(paid)
                                        trackedBox = null
                                        vibrate(context, doublePulse = false)
                                    }.onFailure { err ->
                                        lastRejectedCode = raw
                                        lastRejectedAt = now
                                        val isDup = err is DuplicateSlipException
                                        val state = if (isDup || err is AmountMismatch) ScanBoxState.ERROR else ScanBoxState.WARN
                                        val msg = if (isDup) "สลิปซ้ำ!" else if (err is AmountMismatch) "ยอดไม่ตรง" else "ไม่ใช่สลิปโอนเงิน"
                                        feedbackState = state
                                        feedbackText = err.message ?: msg
                                        if (err is AmountMismatch) mismatched[raw.trim()] = feedbackText
                                        trackedBox = TrackedQrBox(mapped, state, msg)
                                        vibrate(context, doublePulse = isDup)
                                        scope.launch { ThaiSpeech.playErrorTone() }
                                    }
                                }
                            }
                            .addOnCompleteListener {
                                imageProxy.close()
                            }
                    }
                }

                var bound = selector
                val cam = try {
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                } catch (error: IllegalArgumentException) {
                    if (selector == other || !provider.hasCamera(other)) throw error
                    bound = other
                    provider.bindToLifecycle(lifecycleOwner, other, preview, analysis)
                }
                activeCamera = cam
                val front = bound == CameraSelector.DEFAULT_FRONT_CAMERA
                if (front != useFrontCamera) {
                    onToggleCamera()
                    return@addListener
                }
                hasFlash = cam.cameraInfo.hasFlashUnit()
                torchOn = false
                maxZoom = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f

                // Detect real hardware autofocus via Camera2 characteristics
                val cam2Info = Camera2CameraInfo.from(cam.cameraInfo)
                val afModes = cam2Info.getCameraCharacteristic(
                    CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES
                ) ?: intArrayOf()
                val minFocusDist = cam2Info.getCameraCharacteristic(
                    CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE
                ) ?: 0f
                val canFocus = afModes.any {
                    it == CaptureRequest.CONTROL_AF_MODE_AUTO ||
                        it == CaptureRequest.CONTROL_AF_MODE_MACRO ||
                        it == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                } && minFocusDist > 0f
                hasAutofocus = canFocus

                if (!isDemo) {
                    feedbackState = ScanBoxState.IDLE
                    feedbackText = if (canFocus) {
                        val cm = (100f / minFocusDist).toInt().coerceIn(5, 40)
                        "ให้เห็น QR และยอดพร้อมกัน · ห่างอย่างน้อย ~$cm ซม."
                    } else {
                        "ยื่นสลิปให้เห็น QR และยอดเงินพร้อมกัน"
                    }
                }

                // Start from the full frame before auto acquisition.
                val initialZoom = 1f
                zoomRatio = initialZoom
                cam.cameraControl.setZoomRatio(initialZoom)

                // Begin with the camera's normal automatic exposure.
                if (cam.cameraInfo.exposureState.isExposureCompensationSupported) {
                    cam.cameraControl.setExposureCompensationIndex(0)
                }
            } catch (_: Exception) {
                feedbackState = ScanBoxState.ERROR
                feedbackText = "ไม่สามารถเปิดกล้องได้"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    DisposableEffect(activeCamera, hasAutofocus) {
        val cam = activeCamera
        val observer = androidx.lifecycle.Observer<PreviewView.StreamState> { state ->
            if (state == PreviewView.StreamState.STREAMING && cam != null && cam === activeCamera) {
                onCameraReady(useFrontCamera)
            }
            if (state == PreviewView.StreamState.STREAMING && cam != null && hasAutofocus &&
                previewView.width > 0 && previewView.height > 0) {
                val center = previewView.meteringPointFactory.createPoint(previewView.width / 2f, previewView.height / 2f)
                cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(center,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                    .setAutoCancelDuration(2, TimeUnit.SECONDS).build())
            }
        }
        previewView.previewStreamState.observe(lifecycleOwner, observer)
        onDispose { previewView.previewStreamState.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                ProcessCameraProvider.getInstance(context).get().unbindAll()
            } catch (_: Exception) {
            }
            generation++
            textReader.close()
            scanner.close()
            executor.shutdown()
            workerExecutor.shutdown()
        }
    }

    // Pinch-to-zoom + tap-to-focus gesture handling on PreviewView
    DisposableEffect(activeCamera) {
        val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val cam = activeCamera ?: return false
                    manualZoom = true
                    val next = (zoomRatio * detector.scaleFactor).coerceIn(1f, maxZoom)
                    zoomRatio = next
                    cam.cameraControl.setZoomRatio(next)
                    return true
                }
            }
        )
        previewView.setOnTouchListener { v, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress) {
                val cam = activeCamera
                if (cam != null) {
                    lastAssist = System.currentTimeMillis() + 1500
                    val factory = previewView.meteringPointFactory
                    val point = factory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(
                        point,
                        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                    cam.cameraControl.startFocusAndMetering(action)
                    focusTap = Offset(event.x, event.y)
                    focusTapKey = System.currentTimeMillis()
                }
                v.performClick()
            }
            true
        }
        onDispose {}
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Status pill placed ABOVE the camera so it NEVER covers the slip QR!
        val pillColor = when (feedbackState) {
            ScanBoxState.VALID -> Color(0xFF15803D)
            ScanBoxState.WARN -> Color(0xFFB45309)
            ScanBoxState.ERROR -> Color(0xFFB91C1C)
            ScanBoxState.IDLE -> Color(0xFFE5F3E9)
        }
        val pillTextColor = if (feedbackState == ScanBoxState.IDLE) Color(0xFF124E3F) else Color.White
        Surface(
            color = pillColor,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = if (feedbackState == ScanBoxState.IDLE) lightHint ?: distanceHint ?: feedbackText else feedbackText,
                color = pillTextColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(235.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF10251E))
        ) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize()
            )

            // QR overlay
            RealtimeQrOverlay(
                trackedBox = trackedBox,
                focusTap = focusTap,
                modifier = Modifier.fillMaxSize()
            )
            if (!isDemo && maxZoom > 1f) {
                FilledTonalButton(
                    onClick = {
                        manualZoom = !manualZoom
                        if (!manualZoom) {
                            autoZoom = SlipZoom()
                            lastBoxSeenAt = 0L
                            lastAssist = 0L
                            changeZoom(1f)
                        }
                    },
                    modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (manualZoom) Color(0xBB25302F) else Color(0xCC125C48),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    val mode = if (manualZoom) "AUTO ปิด" else "AUTO"
                    Text(java.lang.String.format(java.util.Locale.US, "%s  %.1f×", mode, zoomRatio),
                        fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Camera Controls: Zoom presets + Flash + Switch Camera
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            zoomPresets(maxZoom).forEach { preset ->
                val active = kotlin.math.abs(zoomRatio - preset) < 0.05f
                FilledTonalButton(
                    onClick = {
                        val clamped = preset.coerceIn(1f, maxZoom)
                        manualZoom = true
                        zoomRatio = clamped
                        activeCamera?.cameraControl?.setZoomRatio(clamped)
                    },
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (active) Color(0xFF176D56) else Color(0xFFECF3EF),
                        contentColor = if (active) Color.White else Color(0xFF124E3F)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Text(
                        text = if (preset == preset.toInt().toFloat()) "${preset.toInt()}x" else java.lang.String.format(java.util.Locale.US, "%.1fx", preset),
                        maxLines = 1,
                        softWrap = false,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (hasFlash) {
                FilledTonalButton(
                    onClick = {
                        val next = !torchOn
                        torchOn = next
                        activeCamera?.cameraControl?.enableTorch(next)
                    },
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (torchOn) Color(0xFFFEF3C7) else Color(0xFFECF3EF),
                        contentColor = if (torchOn) Color(0xFFB45309) else Color(0xFF124E3F)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .size(40.dp)
                ) {
                    Icon(
                        imageVector = if (torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                        contentDescription = "ไฟฉาย",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            FilledTonalButton(
                onClick = onToggleCamera,
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = Color(0xFFECF3EF),
                    contentColor = Color(0xFF124E3F)
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cameraswitch,
                    contentDescription = "สลับกล้อง",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun RealtimeQrOverlay(
    trackedBox: TrackedQrBox?,
    focusTap: Offset?,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "scan")
    val scanLineProgress by infiniteTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scanLine"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    // Smoothly interpolate target box coordinates with snappy spring
    val animLeft by animateFloatAsState(
        targetValue = trackedBox?.rect?.left ?: -1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "qrLeft"
    )
    val animTop by animateFloatAsState(
        targetValue = trackedBox?.rect?.top ?: -1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "qrTop"
    )
    val animRight by animateFloatAsState(
        targetValue = trackedBox?.rect?.right ?: -1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "qrRight"
    )
    val animBottom by animateFloatAsState(
        targetValue = trackedBox?.rect?.bottom ?: -1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "qrBottom"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // 1. Draw real-time tracking bounding box if a QR is detected
        if (trackedBox != null && animRight > animLeft && animBottom > animTop) {
            val l = animLeft.coerceIn(0f, w)
            val t = animTop.coerceIn(0f, h)
            val r = animRight.coerceIn(l + 10f, w)
            val b = animBottom.coerceIn(t + 10f, h)
            val bw = r - l
            val bh = b - t

            val boxColor = when (trackedBox.state) {
                ScanBoxState.VALID -> Color(0xFF22C55E)
                ScanBoxState.WARN -> Color(0xFFF59E0B)
                ScanBoxState.ERROR -> Color(0xFFEF4444)
                ScanBoxState.IDLE -> Color(0xFF6EF2B4)
            }

            // Soft glowing fill
            drawRoundRect(
                color = boxColor.copy(alpha = 0.16f * pulseAlpha),
                topLeft = Offset(l, t),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(24f, 24f)
            )
            // Outer border
            drawRoundRect(
                color = boxColor.copy(alpha = pulseAlpha),
                topLeft = Offset(l, t),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(24f, 24f),
                style = Stroke(width = 6f)
            )
            // Bold corner brackets
            val cornerLen = min(bw, bh).coerceAtMost(84f) * 0.28f
            val sw = 11f
            // TL
            drawLine(boxColor, Offset(l, t), Offset(l + cornerLen, t), sw, StrokeCap.Round)
            drawLine(boxColor, Offset(l, t), Offset(l, t + cornerLen), sw, StrokeCap.Round)
            // TR
            drawLine(boxColor, Offset(r - cornerLen, t), Offset(r, t), sw, StrokeCap.Round)
            drawLine(boxColor, Offset(r, t), Offset(r, t + cornerLen), sw, StrokeCap.Round)
            // BL
            drawLine(boxColor, Offset(l, b), Offset(l + cornerLen, b), sw, StrokeCap.Round)
            drawLine(boxColor, Offset(l, b - cornerLen), Offset(l, b), sw, StrokeCap.Round)
            // BR
            drawLine(boxColor, Offset(r - cornerLen, b), Offset(r, b), sw, StrokeCap.Round)
            drawLine(boxColor, Offset(r, b - cornerLen), Offset(r, b), sw, StrokeCap.Round)
        } else {
            // 2. Idle guide reticle in center + smooth animated scan line
            val side = min(w, h) * 0.66f
            val l = (w - side) / 2f
            val t = (h - side) / 2f
            val r = l + side
            val b = t + side
            val cornerLen = side * 0.16f
            val guideColor = Color(0xFF6EF2B4)
            val sw = 8f

            drawLine(guideColor, Offset(l, t), Offset(l + cornerLen, t), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(l, t), Offset(l, t + cornerLen), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(r - cornerLen, t), Offset(r, t), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(r, t), Offset(r, t + cornerLen), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(l, b), Offset(l + cornerLen, b), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(l, b - cornerLen), Offset(l, b), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(r - cornerLen, b), Offset(r, b), sw, StrokeCap.Round)
            drawLine(guideColor, Offset(r, b - cornerLen), Offset(r, b), sw, StrokeCap.Round)

            val lineY = t + side * scanLineProgress
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, guideColor, Color.Transparent),
                    startX = l + 12f,
                    endX = r - 12f
                ),
                start = Offset(l + 12f, lineY),
                end = Offset(r - 12f, lineY),
                strokeWidth = 5f,
                cap = StrokeCap.Round
            )
        }

        // 3. Tap-to-focus yellow ring
        focusTap?.let { pt ->
            drawCircle(
                color = Color(0xFFFFE58F),
                radius = 52f,
                center = pt,
                style = Stroke(width = 4f)
            )
        }
    }
}
