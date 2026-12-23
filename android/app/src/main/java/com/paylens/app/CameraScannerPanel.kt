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
import androidx.camera.camera2.interop.Camera2Interop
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

private val ZoomPresets = listOf(1f, 1.5f, 2f, 3f)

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
    onScanCode: (String) -> Result<PaymentRecord>,
    onPaymentSuccess: (PaymentRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(4f) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var hasAutofocus by remember { mutableStateOf(true) }
    var isResolved by remember { mutableStateOf(false) }

    var trackedBox by remember { mutableStateOf<TrackedQrBox?>(null) }
    var lastBoxSeenAt by remember { mutableLongStateOf(0L) }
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

    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
        )
    }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    // Clear stale bounding box after QR leaves frame
    LaunchedEffect(lastBoxSeenAt, isResolved) {
        if (lastBoxSeenAt == 0L || isResolved) return@LaunchedEffect
        delay(550)
        if (!isResolved && System.currentTimeMillis() - lastBoxSeenAt >= 520) {
            trackedBox = null
            if (feedbackState != ScanBoxState.IDLE) {
                feedbackState = ScanBoxState.IDLE
                feedbackText = when {
                    isDemo -> "โหมดทดลอง · กดปุ่มจำลองด้านล่าง"
                    hasAutofocus -> "AF พร้อม · จ่อ QR เข้ากรอบ · แตะเพื่อโฟกัส"
                    else -> "กล้องนี้โฟกัสคงที่ (Fixed) · ถือห่าง ~30 ซม. + ซูม 2x หรือสลับกล้องหลัง"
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
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                provider.unbindAll()

                val resSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1920, 1440),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val previewBuilder = Preview.Builder().setResolutionSelector(resSelector)
                Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
                val preview = previewBuilder.build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }

                val analysisBuilder = ImageAnalysis.Builder()
                    .setResolutionSelector(resSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
                val analysis = analysisBuilder.build().also { imageAnalysis ->
                    imageAnalysis.setAnalyzer(executor) { imageProxy ->
                        val mediaImage = imageProxy.image
                        if (mediaImage == null || isDemo || isResolved) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        val rotation = imageProxy.imageInfo.rotationDegrees
                        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
                        val imgW = imageProxy.width
                        val imgH = imageProxy.height
                        scanner.process(inputImage)
                            .addOnSuccessListener { barcodes ->
                                val qr = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }
                                val raw = qr?.rawValue
                                val box = qr?.boundingBox
                                if (raw != null && box != null && !isResolved) {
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

                                    // Cooldown only for repeated same rejected code
                                    if (raw == lastRejectedCode && now - lastRejectedAt < 2000) {
                                        trackedBox = TrackedQrBox(mapped, feedbackState, feedbackText)
                                        return@addOnSuccessListener
                                    }

                                    val result = onScanCode(raw)
                                    result.onSuccess { paid ->
                                        isResolved = true
                                        feedbackState = ScanBoxState.VALID
                                        feedbackText = "อ่าน QR สำเร็จ!"
                                        trackedBox = TrackedQrBox(mapped, ScanBoxState.VALID, "สำเร็จ!")
                                        vibrate(context, doublePulse = false)
                                        scope.launch {
                                            delay(260)
                                            onPaymentSuccess(paid)
                                        }
                                    }.onFailure { err ->
                                        lastRejectedCode = raw
                                        lastRejectedAt = now
                                        val isDup = err is DuplicateSlipException
                                        val state = if (isDup) ScanBoxState.ERROR else ScanBoxState.WARN
                                        val msg = if (isDup) "สลิปซ้ำ!" else "ไม่ใช่สลิปโอนเงิน"
                                        feedbackState = state
                                        feedbackText = err.message ?: msg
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

                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                activeCamera = cam
                hasFlash = cam.cameraInfo.hasFlashUnit()
                torchOn = false
                maxZoom = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 4f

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
                        "AF พร้อม · จ่อ QR ห่างอย่างน้อย ~$cm ซม. · แตะเพื่อโฟกัส"
                    } else {
                        "กล้องนี้โฟกัสคงที่ (Fixed) · ถือห่าง ~30 ซม. + ซูม 2x หรือสลับกล้องหลัง"
                    }
                }

                // Auto-enable slight zoom on fixed-focus front camera so distant sharp QR fills frame
                val initialZoom = 1f
                zoomRatio = initialZoom
                cam.cameraControl.setZoomRatio(initialZoom)

                // Mild negative exposure stops bright phone screens from washing out Mini-QRs
                val expState = cam.cameraInfo.exposureState
                if (expState.isExposureCompensationSupported) {
                    val target = (-1).coerceIn(
                        expState.exposureCompensationRange.lower,
                        expState.exposureCompensationRange.upper
                    )
                    cam.cameraControl.setExposureCompensationIndex(target)
                }

                if (canFocus) {
                    val centerPoint = previewView.meteringPointFactory.createPoint(0.5f, 0.5f)
                    val autoAction = FocusMeteringAction.Builder(
                        centerPoint,
                        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    ).disableAutoCancel().build()
                    cam.cameraControl.startFocusAndMetering(autoAction)
                }
            } catch (_: Exception) {
                feedbackState = ScanBoxState.ERROR
                feedbackText = "ไม่สามารถเปิดกล้องได้"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                ProcessCameraProvider.getInstance(context).get().unbindAll()
            } catch (_: Exception) {
            }
            scanner.close()
            executor.shutdown()
        }
    }

    // Pinch-to-zoom + tap-to-focus gesture handling on PreviewView
    DisposableEffect(activeCamera) {
        val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val cam = activeCamera ?: return false
                    val next = (zoomRatio * detector.scaleFactor).coerceIn(1f, min(maxZoom, 6f))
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
                    val factory = previewView.meteringPointFactory
                    val point = factory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(
                        point,
                        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    ).disableAutoCancel().build()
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
                text = feedbackText,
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

            // Real-time animated QR bounding-box overlay (100% unobstructed!)
            RealtimeQrOverlay(
                trackedBox = trackedBox,
                focusTap = focusTap,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Camera Controls: Zoom presets + Flash + Switch Camera
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ZoomPresets.forEach { preset ->
                val active = kotlin.math.abs(zoomRatio - preset) < 0.2f
                FilledTonalButton(
                    onClick = {
                        val clamped = preset.coerceIn(1f, min(maxZoom, 6f))
                        zoomRatio = clamped
                        activeCamera?.cameraControl?.setZoomRatio(clamped)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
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
                        text = if (preset == preset.toInt().toFloat()) "${preset.toInt()}x" else "${preset}x",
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
