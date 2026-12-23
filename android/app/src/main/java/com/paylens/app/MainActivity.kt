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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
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
    val screen = androidx.compose.ui.platform.LocalConfiguration.current
    val landscape = screen.screenWidthDp > screen.screenHeightDp
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }

    var selectedTab by remember { mutableIntStateOf(0) }
    var proxy by remember { mutableStateOf(store.getProxy() ?: "") }
    var accountLast4 by remember { mutableStateOf(store.getAccountLast4() ?: "") }
    var demoMode by remember { mutableStateOf(store.isDemo()) }
    var useFrontCamera by remember { mutableStateOf(store.isUseFrontCamera()) }
    var payments by remember { mutableStateOf(store.listPayments()) }

    var calculator by remember { mutableStateOf(PayCalculator()) }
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

    fun pressKey(k: String) {
        calculator = calculator.key(k)
    }

    fun openPayment(existing: PaymentRecord? = null) {
        try {
            val record = if (existing == null) {
                val satang = requireNotNull(calculator.amount) { "กรุณาคำนวณยอดเงินให้ถูกต้อง" }
                store.createPayment(satang, demoMode)
            } else {
                store.listPayments().firstOrNull { it.id == existing.id && it.status == "pending" }
                    ?: error("รายการนี้ปิดแล้ว")
            }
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
            if (!landscape || selectedTab == 2) Surface(color = Color.White, tonalElevation = 0.dp) {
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
                    calculator = calculator,
                    onKey = ::pressKey,
                    onCreatePayment = { openPayment() }
                )
                1 -> HistoryTab(payments, onResume = { openPayment(it) }, onCancel = {
                    store.cancelPayment(it.id)
                    refreshPayments()
                })
                2 -> SettingsTab(
                    proxy = proxy,
                    demoMode = demoMode,
                    accountLast4 = accountLast4,
                    updateStatusText = updateStatusText,
                    checkingUpdate = checkingUpdate,
                    downloadProgress = downloadProgress,
                    onSave = { newProxy, newDemo, newLast4 ->
                        try {
                            val saved = store.saveSettings(newProxy, newDemo)
                            accountLast4 = store.saveAccountLast4(newLast4) ?: ""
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
                activePayment = null
                activeQrBitmap = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .padding(if (landscape) 4.dp else 12.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .padding(if (landscape) 4.dp else 12.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            if (!landscape) Text(
                                "PAYMENT REQUEST",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = PayGreen,
                                letterSpacing = 1.4.sp
                            )
                            Text(
                                "แสดงยอดและ QR บนสลิป",
                                fontSize = if (landscape) 15.sp else 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF20332E)
                            )
                        }
                        IconButton(
                            onClick = {
                                activePayment = null
                                activeQrBitmap = null
                            }
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "ปิด", modifier = Modifier.size(24.dp))
                        }
                    }

                    Spacer(Modifier.height(if (landscape) 0.dp else 10.dp))

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val isWide = landscape || maxWidth >= 600.dp
                        val qrBlock: @Composable (Modifier) -> Unit = { mod ->
                            Column(
                                modifier = mod
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFFF6F9F6))
                                    .border(1.dp, PayLine, RoundedCornerShape(18.dp))
                                    .padding(if (landscape) 5.dp else 14.dp),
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
                                if (!payment.demo && payment.proxy != proxy) {
                                    Text("พร้อมเพย์เดิมลงท้าย ${payment.proxy?.takeLast(4)}", color = Color(0xFF983B20))
                                }
                                activeQrBitmap?.let { bmp ->
                                    Box(
                                        modifier = Modifier
                                            .size(if (landscape) (screen.screenHeightDp - 174).coerceIn(110, 185).dp else 165.dp)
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
                                    .padding(if (landscape) 4.dp else 12.dp),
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
                                        Spacer(Modifier.height(if (landscape) 0.dp else 10.dp))
                                        Button(
                                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                                        ) {
                                            Text("อนุญาตการใช้กล้อง")
                                        }
                                    }
                                } else {
                                    CameraScannerPanel(
                                        isDemo = payment.demo,
                                        requireAccount = accountLast4.isNotBlank(),
                                        useFrontCamera = useFrontCamera,
                                        onToggleCamera = {
                                            val next = !useFrontCamera
                                            useFrontCamera = next
                                        },
                                        onCameraReady = { front ->
                                            useFrontCamera = front
                                            store.setUseFrontCamera(front)
                                        },
                                        onScanCode = { code, observed, observedAccount ->
                                            runCatching { store.scanSlip(payment.id, code, observed, observedAccount) }
                                        },
                                        onPaymentSuccess = { paid ->
                                            activePayment = null
                                            activeQrBitmap = null
                                            android.widget.Toast.makeText(
                                                context,
                                                "บันทึกชำระแล้ว ${formatBaht(paid.amount)} บาท · ตรงกับภาพสลิป",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                            calculator = PayCalculator()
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
                                                calculator = PayCalculator()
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
                                qrBlock(Modifier.weight(if (landscape) .75f else 1f))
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
    calculator: PayCalculator,
    onKey: (String) -> Unit,
    onCreatePayment: () -> Unit
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val result = calculator.display
    val amount = calculator.amount
    val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(result) {
        pulse.snapTo(.965f)
        pulse.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow))
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
        val wide = maxWidth > maxHeight
        val compact = maxHeight < 450.dp
        val gap = if (compact) 4.dp else 8.dp
        val digitSize = when {
            maxHeight < 225.dp -> 19.sp
            compact -> 24.sp
            maxHeight < 580.dp -> 28.sp
            else -> 32.sp
        }
        val panelWidth = if (wide) (maxWidth - 12.dp) / 2.3f else maxWidth
        val amountSize = with(androidx.compose.ui.platform.LocalDensity.current) {
            ((panelWidth - 32.dp) / 6.5f).toSp().value.coerceIn(16f, 46f).sp
        }
        val summary: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PayMint)
                    .padding(horizontal = 14.dp, vertical = if (compact) 5.dp else 10.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text("ยอดรับชำระ (บาท)", fontSize = 12.sp, color = PayMuted)
                Text(
                    calculator.expression.ifEmpty { "0" }.let { if (it.length > 42) "… " + it.takeLast(40) else it },
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = if (compact) 13.sp else 16.sp,
                    color = PayMuted, textAlign = TextAlign.End, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                val display = amount?.let(::formatBaht) ?: result.let { if (it.length > 14) "เกินวงเงิน" else it }
                Text(display, modifier = Modifier.scale(pulse.value), maxLines = 1,
                    fontSize = if (calculator.error || calculator.outOfRange) minOf(amountSize.value, 23f).sp else amountSize,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (calculator.error || calculator.outOfRange) Color(0xFFAD3535) else PayGreenDark,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (calculator.outOfRange) Text("ยอดต้องอยู่ระหว่าง 0.01–999,999.99 บาท", fontSize = 10.sp, color = Color(0xFFAD3535))
            }
        }
        val keypad: @Composable (Modifier) -> Unit = { bounds ->
            Column(bounds, verticalArrangement = Arrangement.spacedBy(gap)) {
                val rows = listOf(
                    listOf("clear", "back", "÷"),
                    listOf("7", "8", "9", "×"),
                    listOf("4", "5", "6", "−"),
                    listOf("1", "2", "3", "+"),
                    listOf("0", ".", "=")
                )
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { key ->
                            val operator = key in setOf("+", "−", "×", "÷")
                            val selected = operator && calculator.incomplete && calculator.terms.lastOrNull() == key
                            val primary = key == "=" || selected
                            val utility = key == "clear" || key == "back"
                            val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                            val pressed by interactions.collectIsPressedAsState()
                            val scale by animateFloatAsState(if (pressed) .94f else 1f,
                                spring(stiffness = Spring.StiffnessMedium), label = "keyScale")
                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    onKey(key)
                                },
                                interactionSource = interactions,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = when {
                                        primary -> PayGreen
                                        operator -> PayMint
                                        utility -> Color(0xFFEDF2EF)
                                        else -> Color.White
                                    },
                                    contentColor = if (primary) Color.White else if (operator) PayGreenDark else Color(0xFF20332E)
                                ),
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.weight(if (key == "clear" || key == "0") 2f else 1f)
                                    .fillMaxHeight().scale(scale)
                                    .then(if (key == "back") Modifier.semantics { contentDescription = "ลบตัวเลข" } else Modifier)
                            ) {
                                Text(when (key) { "clear" -> "AC"; "back" -> "⌫"; else -> key },
                                    fontSize = if (utility) minOf(digitSize.value, 22f).sp else digitSize,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        val submit: @Composable () -> Unit = {
            Button(
                onClick = {
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    onCreatePayment()
                },
                enabled = amount != null,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(if (compact) 46.dp else 54.dp)
            ) {
                Icon(Icons.Rounded.QrCode2, null)
                Spacer(Modifier.width(8.dp))
                Text("สร้าง QR", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.ArrowForward, null, modifier = Modifier.size(18.dp))
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                    summary()
                    submit()
                }
                keypad(Modifier.weight(1.3f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                summary()
                keypad(Modifier.weight(1f).fillMaxWidth())
                submit()
            }
        }
    }
}

@Composable
private fun HistoryTab(
    payments: List<PaymentRecord>,
    onResume: (PaymentRecord) -> Unit,
    onCancel: (PaymentRecord) -> Unit
) {
    var cancelling by remember { mutableStateOf<PaymentRecord?>(null) }
    cancelling?.let { p ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text("ยกเลิกรายการ ${formatBaht(p.amount)} บาท?") },
            text = { Text(formatDateTime(p.created) + "\n" +
                if (p.status == "paid") "เปลี่ยนสถานะใน PayLens เท่านั้น ไม่มีการคืนเงินผ่านธนาคาร"
                else "รายการนี้จะยังอยู่ในประวัติ แต่จะเปิดรับชำระต่อไม่ได้") },
            confirmButton = {
                TextButton(onClick = { cancelling = null; onCancel(p) }) {
                    Text("ยืนยันยกเลิก", color = Color(0xFFAD3535))
                }
            },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text("กลับ") } }
        )
    }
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
                PaymentRowCard(p, { onResume(p) }, { cancelling = p })
            }
        }
    }
}

@Composable
private fun PaymentRowCard(p: PaymentRecord, onResume: () -> Unit, onCancel: () -> Unit) {
    val pending = p.status == "pending"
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
            .then(if (pending) Modifier.clickable(onClick = onResume) else Modifier)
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
        if (pending || p.status == "paid") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel) { Text("ยกเลิกรายการ", color = Color(0xFFAD3535)) }
                if (pending) TextButton(onClick = onResume) {
                    Icon(Icons.Rounded.QrCode2, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("เปิด QR และกล้อง", color = PayGreen)
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    proxy: String,
    demoMode: Boolean,
    accountLast4: String,
    updateStatusText: String,
    checkingUpdate: Boolean,
    downloadProgress: Int,
    onSave: (String, Boolean, String) -> Unit,
    onTestVoice: () -> Unit,
    onCheckUpdate: () -> Unit
) {
    val settingsContext = androidx.compose.ui.platform.LocalContext.current
    val voiceStore = remember(settingsContext) { PaymentStore(settingsContext) }
    var voiceSpeed by remember { mutableStateOf(voiceStore.speechSpeed()) }
    var proxyInput by remember(proxy) { mutableStateOf(proxy) }
    var last4Input by remember(accountLast4) { mutableStateOf(accountLast4) }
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
                OutlinedTextField(
                    value = last4Input,
                    onValueChange = { last4Input = it.filter(Char::isDigit).take(4) },
                    label = { Text("เลขท้ายบัญชีรับเงิน 4 หลัก") },
                    placeholder = { Text("เช่น 7399") },
                    supportingText = { Text("ตรวจเลขบัญชีผู้รับบนสลิปด้วย · เว้นว่าง = ไม่ตรวจ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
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
                    onClick = { onSave(proxyInput, demoChecked, last4Input) },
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
