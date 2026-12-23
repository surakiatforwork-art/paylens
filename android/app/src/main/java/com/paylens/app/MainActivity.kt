package com.paylens.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToLong

private val PayGreen = Color(0xFF176D56)
private val PayGreenDark = Color(0xFF124E3F)
private val PayMint = Color(0xFFE1F3E9)
private val PayBg = Color(0xFFF3F6F4)
private val PayLine = Color(0xFFDCE5DF)
private val PayMuted = Color(0xFF65776F)

private val PayLensColors = lightColorScheme(
    primary = PayGreen,
    onPrimary = Color.White,
    primaryContainer = PayMint,
    onPrimaryContainer = PayGreenDark,
    background = PayBg,
    surface = Color.White,
    onSurface = Color(0xFF20332E),
    outline = PayLine
)

private fun formatBaht(satang: Long): String {
    val nf = NumberFormat.getNumberInstance(Locale("th", "TH")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return nf.format(satang / 100.0)
}

private fun formatDateTime(millis: Long): String {
    val sdf = SimpleDateFormat("d MMM yy HH:mm", Locale("th", "TH")).apply {
        timeZone = TimeZone.getTimeZone("Asia/Bangkok")
    }
    return sdf.format(Date(millis))
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeSlipEngine.warmUpMlKit()
        val store = PaymentStore(applicationContext)
        setContent {
            MaterialTheme(colorScheme = PayLensColors) {
                PayLensApp(store = store)
            }
        }
    }
}

@Composable
private fun PayLensApp(store: PaymentStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }

    var selectedTab by remember { mutableIntStateOf(0) }
    var proxy by remember { mutableStateOf(store.getProxy() ?: "") }
    var demoMode by remember { mutableStateOf(store.isDemo()) }
    var useFrontCamera by remember { mutableStateOf(store.isUseFrontCamera()) }
    var payments by remember { mutableStateOf(store.listPayments()) }

    var digits by remember { mutableStateOf("") }
    var activePayment by remember { mutableStateOf<PaymentRecord?>(null) }
    var activeQrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var successPayment by remember { mutableStateOf<PaymentRecord?>(null) }

    // Camera permission state
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    // GitHub Release Updater state
    var checkingUpdate by remember { mutableStateOf(false) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var updateStatusText by remember { mutableStateOf("เวอร์ชันปัจจุบัน: ${BuildConfig.VERSION_NAME}") }
    var downloadProgress by remember { mutableIntStateOf(-1) }

    fun refreshPayments() {
        payments = store.listPayments()
    }

    fun showToast(msg: String) {
        scope.launch { snackbarHost.showSnackbar(msg) }
    }

    fun checkUpdate(silent: Boolean = false) {
        if (checkingUpdate) return
        checkingUpdate = true
        if (!silent) updateStatusText = "กำลังตรวจสอบอัปเดตจาก GitHub Releases…"
        scope.launch {
            val res = AppUpdater.fetchLatestRelease()
            checkingUpdate = false
            res.onSuccess { info ->
                if (info == null) {
                    updateStatusText = "ยังไม่มี Release บน GitHub (เวอร์ชัน ${BuildConfig.VERSION_NAME})"
                    if (!silent) showToast("ยังไม่มีเวอร์ชันใหม่บน GitHub Releases")
                } else if (AppUpdater.isNewerVersion(info.versionName, BuildConfig.VERSION_NAME)) {
                    updateStatusText = "พบเวอร์ชันใหม่: ${info.tagName}"
                    availableRelease = info
                } else {
                    updateStatusText = "คุณใช้เวอร์ชันล่าสุดแล้ว (${BuildConfig.VERSION_NAME})"
                    if (!silent) showToast("ใช้เวอร์ชันล่าสุดแล้ว")
                }
            }.onFailure { err ->
                updateStatusText = "เช็คอัปเดตไม่สำเร็จ: ${err.message}"
                if (!silent) showToast(err.message ?: "เช็คอัปเดตไม่สำเร็จ")
            }
        }
    }

    // Silent update check on startup
    LaunchedEffect(Unit) {
        checkUpdate(silent = true)
    }

    fun currentAmountSatang(): Long {
        val value = digits.toDoubleOrNull() ?: 0.0
        return (value * 100.0).roundToLong()
    }

    fun pressKey(k: String) {
        when (k) {
            "clear" -> digits = ""
            "back" -> if (digits.isNotEmpty()) digits = digits.dropLast(1)
            "." -> if (!digits.contains(".")) digits = (digits.ifEmpty { "0" }) + "."
            else -> {
                if (digits.contains(".") && digits.substringAfter(".").length >= 2) return
                val next = (if (digits == "0") "" else digits) + k
                if ((next.toDoubleOrNull() ?: 0.0) > 999999.99 || next.length > 9) return
                digits = next
            }
        }
    }

    fun startPayment() {
        val satang = currentAmountSatang()
        if (satang < 1L) {
            showToast("กรุณาระบุยอดเงิน")
            return
        }
        try {
            val record = store.createPayment(satang, demoMode)
            val payload = if (record.demo) {
                "PAYLENS-DEMO:${record.id}"
            } else {
                PromptPayQr.makeQrPayload(record.proxy!!, record.amount)
            }
            activeQrBitmap = PromptPayQr.generateBitmap(payload, 640)
            activePayment = record
            successPayment = null
            refreshPayments()
            if (!hasCameraPermission) {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        } catch (e: Exception) {
            showToast(e.message ?: "ไม่สามารถสร้าง QR ได้")
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        containerColor = PayBg,
        bottomBar = {
            NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = PayGreenDark,
                    selectedTextColor = PayGreenDark,
                    indicatorColor = PayMint,
                    unselectedIconColor = PayMuted,
                    unselectedTextColor = PayMuted
                )
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0; refreshPayments() },
                    icon = { Icon(Icons.Rounded.QrCodeScanner, null) },
                    label = { Text("รับชำระเงิน", fontWeight = FontWeight.SemiBold) },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1; refreshPayments() },
                    icon = { Icon(Icons.Rounded.History, null) },
                    label = { Text("รายการทั้งหมด", fontWeight = FontWeight.SemiBold) },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Settings, null) },
                    label = { Text("ตั้งค่า", fontWeight = FontWeight.SemiBold) },
                    colors = navColors
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Top bar
            Surface(color = Color.White, tonalElevation = 0.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(PayGreen),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.QrCodeScanner,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("PayLens", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = PayGreenDark)
                            Text(
                                "v${BuildConfig.VERSION_NAME}",
                                fontSize = 11.sp,
                                color = PayMuted
                            )
                        }
                    }

                    val modeText = when {
                        demoMode -> "โหมดทดลอง"
                        proxy.isNotBlank() -> "พร้อมรับเงินจริง"
                        else -> "ยังไม่ตั้งพร้อมเพย์"
                    }
                    val pillBg = if (demoMode) Color(0xFFFFF4D6) else PayMint
                    val pillFg = if (demoMode) Color(0xFF8A540E) else PayGreenDark
                    Surface(color = pillBg, shape = CircleShape) {
                        Text(
                            text = modeText,
                            color = pillFg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            when (selectedTab) {
                0 -> PayTab(
                    amountSatang = currentAmountSatang(),
                    recentPayments = payments.take(4),
                    onKey = ::pressKey,
                    onCreatePayment = ::startPayment,
                    onViewAll = { selectedTab = 1 }
                )
                1 -> HistoryTab(payments = payments)
                2 -> SettingsTab(
                    proxy = proxy,
                    demoMode = demoMode,
                    updateStatusText = updateStatusText,
                    checkingUpdate = checkingUpdate,
                    downloadProgress = downloadProgress,
                    onSave = { newProxy, newDemo ->
                        try {
                            val saved = store.saveSettings(newProxy, newDemo)
                            proxy = saved
                            demoMode = newDemo
                            showToast("บันทึกการตั้งค่าแล้ว")
                        } catch (e: Exception) {
                            showToast(e.message ?: "ข้อมูลไม่ถูกต้อง")
                        }
                    },
                    onTestVoice = {
                        scope.launch {
                            ThaiSpeech.announcePayment(context, 2500L, demo = false)
                        }
                    },
                    onCheckUpdate = { checkUpdate(silent = false) }
                )
            }
        }
    }

    // Active Payment Modal (QR + CameraX + ML Kit real-time box)
    activePayment?.let { payment ->
        Dialog(
            onDismissRequest = {
                if (payment.status == "pending") {
                    store.cancelPayment(payment.id)
                    refreshPayments()
                }
                activePayment = null
                activeQrBitmap = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .padding(12.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                "PAYMENT REQUEST",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = PayGreen,
                                letterSpacing = 1.4.sp
                            )
                            Text(
                                "แสดงยอดและ QR บนสลิป",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF20332E)
                            )
                        }
                        IconButton(
                            onClick = {
                                if (payment.status == "pending") {
                                    store.cancelPayment(payment.id)
                                    refreshPayments()
                                }
                                activePayment = null
                                activeQrBitmap = null
                            }
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "ปิด")
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val isWide = maxWidth >= 600.dp
                        val qrBlock: @Composable (Modifier) -> Unit = { mod ->
                            Column(
                                modifier = mod
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFFF6F9F6))
                                    .border(1.dp, PayLine, RoundedCornerShape(18.dp))
                                    .padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (payment.demo) {
                                    Surface(
                                        color = Color(0xFFFFF0CD),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    ) {
                                        Text(
                                            "QR ทดลอง · ห้ามใช้โอนจริง",
                                            color = Color(0xFF805014),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                activeQrBitmap?.let { bmp ->
                                    Box(
                                        modifier = Modifier
                                            .size(165.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White)
                                            .border(1.dp, PayLine, RoundedCornerShape(12.dp))
                                            .padding(6.dp)
                                    ) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "QR ชำระเงิน",
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "${formatBaht(payment.amount)} บาท",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = PayGreenDark
                                )
                                Text(
                                    text = "ให้ลูกค้าสแกนและตรวจชื่อผู้รับก่อนโอน",
                                    fontSize = 11.sp,
                                    color = PayMuted,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        val camBlock: @Composable (Modifier) -> Unit = { mod ->
                            Column(
                                modifier = mod
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFFF6F9F6))
                                    .border(1.dp, PayLine, RoundedCornerShape(18.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!hasCameraPermission) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(220.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text("ต้องอนุญาตสิทธิ์กล้องเพื่อสแกนสลิป", color = PayMuted)
                                        Spacer(Modifier.height(10.dp))
                                        Button(
                                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                                        ) {
                                            Text("อนุญาตการใช้กล้อง")
                                        }
                                    }
                                } else {
                                    CameraScannerPanel(
                                        isDemo = payment.demo,
                                        useFrontCamera = useFrontCamera,
                                        onToggleCamera = {
                                            val next = !useFrontCamera
                                            useFrontCamera = next
                                        },
                                        onCameraReady = { front ->
                                            useFrontCamera = front
                                            store.setUseFrontCamera(front)
                                        },
                                        onScanCode = { code, observed ->
                                            runCatching { store.scanSlip(payment.id, code, observed) }
                                        },
                                        onPaymentSuccess = { paid ->
                                            activePayment = null
                                            activeQrBitmap = null
                                            android.widget.Toast.makeText(
                                                context,
                                                "บันทึกชำระแล้ว ${formatBaht(paid.amount)} บาท · ตรงกับภาพสลิป",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                            digits = ""
                                            refreshPayments()
                                            scope.launch {
                                                ThaiSpeech.announcePayment(context, paid.amount, paid.demo)
                                            }
                                        }
                                    )
                                }

                                if (payment.demo) {
                                    Button(
                                        onClick = {
                                            try {
                                                val paid = store.simulatePayment(payment.id)
                                                activePayment = null
                                                activeQrBitmap = null
                                                successPayment = paid
                                                digits = ""
                                                refreshPayments()
                                                scope.launch {
                                                    ThaiSpeech.announcePayment(context, paid.amount, true)
                                                }
                                            } catch (e: Exception) {
                                                showToast(e.message ?: "เกิดข้อผิดพลาด")
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("จำลองการสแกนสลิป", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        if (isWide) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                qrBlock(Modifier.weight(1f))
                                camBlock(Modifier.weight(1f))
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                qrBlock(Modifier.fillMaxWidth())
                                camBlock(Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }

    // Success Dialog
    successPayment?.let { paid ->
        var popped by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { popped = true }
        val scale by animateFloatAsState(
            targetValue = if (popped) 1f else 0.5f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
            label = "successPop"
        )
        Dialog(onDismissRequest = { successPayment = null }) {
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .scale(scale)
                            .clip(CircleShape)
                            .background(Color(0xFFDFF6E7)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = PayGreen,
                            modifier = Modifier.size(46.dp)
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (paid.demo) "จำลองการชำระสำเร็จ" else "รับชำระเงินเรียบร้อย",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF20332E)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${formatBaht(paid.amount)} บาท",
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = PayGreen
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { successPayment = null },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Text("เสร็จสิ้น", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    // Update Available Dialog (GitHub Releases)
    availableRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { if (downloadProgress < 0) availableRelease = null },
            icon = { Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = PayGreen) },
            title = { Text("พบอัปเดตใหม่ ${release.tagName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("เวอร์ชันปัจจุบัน: ${BuildConfig.VERSION_NAME} → เวอร์ชันใหม่: ${release.versionName}")
                    if (release.notes.isNotBlank()) {
                        Text(release.notes.take(400), fontSize = 13.sp, color = PayMuted)
                    }
                    if (downloadProgress >= 0) {
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("กำลังดาวน์โหลด… $downloadProgress%", fontSize = 12.sp, color = PayMuted)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = downloadProgress < 0,
                    onClick = {
                        if (release.apkUrl == null) {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))
                            context.startActivity(intent)
                            availableRelease = null
                        } else {
                            downloadProgress = 0
                            scope.launch {
                                val res = AppUpdater.downloadAndInstallApk(context, release) { pct ->
                                    downloadProgress = pct
                                }
                                downloadProgress = -1
                                res.onSuccess {
                                    availableRelease = null
                                }.onFailure { err ->
                                    showToast(err.message ?: "ดาวน์โหลดไม่สำเร็จ")
                                }
                            }
                        }
                    }
                ) {
                    Text(if (release.apkUrl != null) "ดาวน์โหลดและติดตั้ง" else "เปิดหน้า Release")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = downloadProgress < 0,
                    onClick = { availableRelease = null }
                ) {
                    Text("ไว้ทีหลัง")
                }
            }
        )
    }
}

@Composable
private fun PayTab(
    amountSatang: Long,
    recentPayments: List<PaymentRecord>,
    onKey: (String) -> Unit,
    onCreatePayment: () -> Unit,
    onViewAll: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PayLine, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFF2F7F3))
                        .border(1.dp, Color(0xFFD9E9DD), RoundedCornerShape(16.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    Column {
                        Text("ยอดรับชำระ", fontSize = 12.sp, color = PayMuted, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatBaht(amountSatang),
                                fontSize = 42.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = PayGreenDark
                            )
                            Surface(color = Color(0xFFDCEEE2), shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    "THB",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PayGreen,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("clear", "0", ".")
                )
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { key ->
                            val isUtil = key == "clear" || key == "."
                            OutlinedButton(
                                onClick = { onKey(key) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (isUtil) Color(0xFFF1F5F2) else Color.White,
                                    contentColor = if (isUtil) Color(0xFF52685B) else Color(0xFF20332E)
                                ),
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                            ) {
                                Text(
                                    text = if (key == "clear") "ล้าง" else key,
                                    fontSize = if (key == "clear") 16.sp else 23.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onCreatePayment,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    Icon(Icons.Rounded.QrCode2, null)
                    Spacer(Modifier.width(8.dp))
                    Text("ยืนยันยอดและสร้าง QR", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.ArrowForward, null, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Recent items
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("รายการล่าสุด", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF20332E))
            TextButton(onClick = onViewAll) {
                Text("ดูทั้งหมด", color = PayGreen, fontWeight = FontWeight.Bold)
            }
        }
        PaymentListCard(recentPayments)
    }
}

@Composable
private fun HistoryTab(payments: List<PaymentRecord>) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("รายการทั้งหมด (100 ล่าสุด)", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
        }
        if (payments.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "ยังไม่มีรายการรับชำระ",
                        color = PayMuted,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(payments, key = { it.id }) { p ->
                PaymentRowCard(p)
            }
        }
    }
}

@Composable
private fun PaymentListCard(items: List<PaymentRecord>) {
    if (items.isEmpty()) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PayLine, RoundedCornerShape(18.dp))
        ) {
            Text("ยังไม่มีรายการรับชำระ", color = PayMuted, modifier = Modifier.padding(18.dp))
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { p -> PaymentRowCard(p) }
    }
}

@Composable
private fun PaymentRowCard(p: PaymentRecord) {
    val (label, bg, fg) = when (p.status) {
        "paid" -> Triple("สำเร็จ", Color(0xFFDCF4E4), Color(0xFF176D45))
        "cancelled" -> Triple("ยกเลิก", Color(0xFFEDF2EE), Color(0xFF5D7066))
        else -> Triple("รอชำระ", Color(0xFFFFF4D6), Color(0xFF8A540E))
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, PayLine, RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFE5F3E9)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (p.status == "paid") Icons.Rounded.Check else Icons.Rounded.QrCode2,
                    contentDescription = null,
                    tint = PayGreen,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("${formatBaht(p.amount)} บาท", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    formatDateTime(p.created) + if (p.demo) " · ทดลอง" else "",
                    fontSize = 12.sp,
                    color = PayMuted
                )
            }
            Surface(color = bg, shape = CircleShape) {
                Text(
                    label,
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsTab(
    proxy: String,
    demoMode: Boolean,
    updateStatusText: String,
    checkingUpdate: Boolean,
    downloadProgress: Int,
    onSave: (String, Boolean) -> Unit,
    onTestVoice: () -> Unit,
    onCheckUpdate: () -> Unit
) {
    val settingsContext = androidx.compose.ui.platform.LocalContext.current
    val voiceStore = remember(settingsContext) { PaymentStore(settingsContext) }
    var voiceSpeed by remember { mutableStateOf(voiceStore.speechSpeed()) }
    var proxyInput by remember(proxy) { mutableStateOf(proxy) }
    var demoChecked by remember(demoMode) { mutableStateOf(demoMode) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PayLine, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("พร้อมเพย์รับเงิน", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = proxyInput,
                    onValueChange = { proxyInput = it },
                    label = { Text("หมายเลขพร้อมเพย์") },
                    placeholder = { Text("เบอร์มือถือ / เลข 13 หรือ 15 หลัก") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ใช้โหมดทดลอง", fontWeight = FontWeight.SemiBold)
                        Text(
                            "เปิดเพื่อซ้อมใช้งานและทดสอบเสียง",
                            fontSize = 12.sp,
                            color = PayMuted
                        )
                    }
                    Switch(
                        checked = demoChecked,
                        onCheckedChange = { demoChecked = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = PayGreen)
                    )
                }
                Button(
                    onClick = { onSave(proxyInput, demoChecked) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Rounded.Check, null)
                    Spacer(Modifier.width(8.dp))
                    Text("บันทึกการตั้งค่า", fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ความเร็วเสียงพูด", fontWeight = FontWeight.SemiBold)
                    Text(java.lang.String.format(java.util.Locale.US, "%.2f×", voiceSpeed),
                        color = PayGreen, fontWeight = FontWeight.Bold)
                }
                androidx.compose.material3.Slider(
                    value = voiceSpeed,
                    onValueChange = { speed ->
                        val value = kotlin.math.round(speed * 20f) / 20f
                        if (value != voiceSpeed) {
                            voiceSpeed = value
                            voiceStore.setSpeechSpeed(value)
                        }
                    },
                    valueRange = .75f..2f,
                    steps = 24,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = PayGreen, activeTrackColor = PayGreen
                    )
                )
                Text("0.75× – 2× · บันทึกความเร็วอัตโนมัติ", color = PayMuted, fontSize = 12.sp)
                OutlinedButton(
                    onClick = onTestVoice,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Icon(Icons.Rounded.VolumeUp, null)
                    Spacer(Modifier.width(8.dp))
                    Text("ทดสอบเสียงเหรียญและเสียงพูดไทย")
                }
            }
        }

        // GitHub Release Auto-Updater Card
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PayLine, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("อัปเดตแอป (GitHub Releases)", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(updateStatusText, fontSize = 13.sp, color = PayMuted)
                if (downloadProgress >= 0) {
                    LinearProgressIndicator(
                        progress = { downloadProgress / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedButton(
                    onClick = onCheckUpdate,
                    enabled = !checkingUpdate,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    if (checkingUpdate) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.SystemUpdate, null)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("เช็คอัปเดตเวอร์ชันใหม่", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
