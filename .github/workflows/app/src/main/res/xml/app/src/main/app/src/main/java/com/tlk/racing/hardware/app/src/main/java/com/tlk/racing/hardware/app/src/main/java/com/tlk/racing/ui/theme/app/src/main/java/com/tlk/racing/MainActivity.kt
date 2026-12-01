package com.tlk.racing

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.tlk.racing.hardware.ConnectionManager
import com.tlk.racing.hardware.ConnectionState
import com.tlk.racing.hardware.ConnectionType
import com.tlk.racing.hardware.EcuTelemetryData
import com.tlk.racing.ui.theme.*

enum class TlkTab(val title: String, val icon: ImageVector) {
    HOME("หน้าแรก", Icons.Rounded.Home),
    LIVE("ค่าสด", Icons.Rounded.MonitorHeart),
    DTC("โค้ดปัญหา", Icons.Rounded.ManageSearch),
    TUNE("จูน", Icons.Rounded.GridOn),
    FILES("ไฟล์", Icons.Rounded.FolderOpen),
    RECOVERY("กู้กล่อง", Icons.Rounded.BuildCircle)
}

class MainActivity : ComponentActivity() {

    private lateinit var connectionManager: ConnectionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        connectionManager = ConnectionManager(this)
        connectionManager.register()

        setContent {
            TlkRacingTheme {
                TlkRacingApp(connectionManager = connectionManager)
            }
        }
    }

    override fun onDestroy() {
        connectionManager.unregister()
        super.onDestroy()
    }
}

@SuppressLint("MissingPermission")
@Composable
fun TlkRacingApp(connectionManager: ConnectionManager) {
    val context = LocalContext.current
    val connState by connectionManager.state.collectAsState()
    val telemetry by connectionManager.telemetry.collectAsState()

    var currentTab by remember { mutableStateOf(TlkTab.HOME) }
    var showBtDialog by remember { mutableStateOf(false) }
    var importedBinName by remember { mutableStateOf<String?>(null) }
    var importedBinBytes by remember { mutableStateOf<Int?>(null) }
    var isRecordingTrip by remember { mutableStateOf(false) }
    var gpsSpeedKmh by remember { mutableStateOf<Int?>(null) }

    // ขอสิทธิ์ Bluetooth / GPS / กล้อง / ไมค์ แบบเรียลไทม์
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val btGranted = grants[Manifest.permission.BLUETOOTH_CONNECT] == true || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        if (btGranted && !connState.isUsbAttached) {
            showBtDialog = true
        }
    }

    // ตัวเลือกไฟล์ .bin จริงจากเครื่อง
    val binPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            importedBinName = uri.lastPathSegment ?: "ECU_MAP.bin"
            importedBinBytes = bytes?.size
        }
    }

    // ดึงความเร็ว GPS จริงเมื่อเปิดบันทึกทริป
    LaunchedEffect(isRecordingTrip) {
        if (isRecordingTrip) {
            val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasLoc) {
                val fusedClient = LocationServices.getFusedLocationProviderClient(context)
                fusedClient.lastLocation.addOnSuccessListener { loc ->
                    if (loc != null && loc.hasSpeed()) {
                        gpsSpeedKmh = (loc.speed * 3.6f).toInt()
                    }
                }
            }
        } else {
            gpsSpeedKmh = null
        }
    }

    fun requestConnectAction() {
        if (connState.isUsbAttached) {
            connectionManager.scanAndConnectUsb()
            return
        }
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            showBtDialog = true
        }
    }

    Scaffold(
        containerColor = TlkVoidBlack,
        bottomBar = {
            NavigationBar(
                containerColor = TlkDeepNavy,
                tonalElevation = 0.dp,
                modifier = Modifier.border(1.dp, TlkSteelBorder)
            ) {
                TlkTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentTab = tab },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.title,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = {
                            Text(
                                text = tab.title,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = TlkCyanGlow,
                            selectedTextColor = TlkCyanGlow,
                            indicatorColor = TlkBlueElectric.copy(alpha = 0.22f),
                            unselectedIconColor = TlkTextMuted,
                            unselectedTextColor = TlkTextMuted
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        listOf(TlkVoidBlack, TlkDeepNavy.copy(alpha = 0.65f), TlkVoidBlack)
                    )
                )
        ) {
            when (currentTab) {
                TlkTab.HOME -> HomeTabView(
                    connState = connState,
                    telemetry = telemetry,
                    onConnectClick = { requestConnectAction() },
                    onNavigate = { currentTab = it }
                )
                TlkTab.LIVE -> LiveTabView(
                    connState = connState,
                    telemetry = telemetry,
                    gpsSpeedKmh = gpsSpeedKmh,
                    isRecording = isRecordingTrip,
                    onToggleRecord = { isRecordingTrip = !isRecordingTrip },
                    onConnectClick = { requestConnectAction() }
                )
                TlkTab.DTC -> DtcTabView(
                    connState = connState,
                    codes = telemetry.dtcCodes,
                    onConnectClick = { requestConnectAction() },
                    onScanClick = { connectionManager.scanDtcCodes() },
                    onClearClick = { connectionManager.clearDtcCodes() }
                )
                TlkTab.TUNE -> TuneTabView(
                    connState = connState,
                    telemetry = telemetry,
                    importedBinName = importedBinName,
                    onConnectClick = { requestConnectAction() },
                    onPickBin = { binPickerLauncher.launch("*/*") }
                )
                TlkTab.FILES -> FilesTabView(
                    connState = connState,
                    importedBinName = importedBinName,
                    importedBinBytes = importedBinBytes,
                    onPickBin = { binPickerLauncher.launch("*/*") },
                    onConnectClick = { requestConnectAction() }
                )
                TlkTab.RECOVERY -> RecoveryTabView(
                    connState = connState,
                    onConnectClick = { requestConnectAction() },
                    onRecoveryPing = { connectionManager.sendRecoveryPing() }
                )
            }
        }
    }

    if (showBtDialog) {
        val devices: List<BluetoothDevice> = remember(showBtDialog, connState.isUsbAttached) {
            connectionManager.getPairedBluetoothDevices()
        }
        AlertDialog(
            onDismissRequest = { showBtDialog = false },
            containerColor = TlkSlateCard,
            titleContentColor = TlkTextLight,
            textContentColor = TlkTextMuted,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = TlkCyanGlow)
                    Spacer(Modifier.width(8.dp))
                    Text("เลือกอุปกรณ์ Bluetooth", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                if (devices.isEmpty()) {
                    Text("ไม่พบอุปกรณ์ Bluetooth ที่จับคู่ไว้ในเครื่อง ไปที่ตั้งค่า Bluetooth ของมือถือเพื่อจับคู่บอร์ดสมองรถก่อน")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(devices) { dev ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(TlkDeepNavy)
                                    .border(1.dp, TlkSteelBorder, RoundedCornerShape(10.dp))
                                    .clickable {
                                        showBtDialog = false
                                        connectionManager.connectBluetooth(dev)
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Memory, contentDescription = null, tint = TlkCyanGlow)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(dev.name ?: "Unknown Device", color = TlkTextLight, fontWeight = FontWeight.SemiBold)
                                    Text(dev.address, color = TlkTextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBtDialog = false }) {
                    Text("ปิด", color = TlkCyanGlow)
                }
            }
        )
    }
}

@Composable
private fun HeaderBar(title: String, subtitle: String, connState: ConnectionState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = subtitle,
                color = TlkCyanGlow,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp
            )
            Text(
                text = title,
                color = TlkTextLight,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        val badgeColor = if (connState.isConnected) TlkSuccess else TlkTextMuted
        val badgeIcon = when (connState.type) {
            ConnectionType.USB -> Icons.Rounded.Usb
            ConnectionType.BLUETOOTH -> Icons.Rounded.BluetoothConnected
            ConnectionType.NONE -> Icons.Rounded.LinkOff
        }
        val badgeLabel = when (connState.type) {
            ConnectionType.USB -> "USB"
            ConnectionType.BLUETOOTH -> "BT"
            ConnectionType.NONE -> "OFFLINE"
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(badgeColor.copy(alpha = 0.14f))
                .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(badgeIcon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(badgeLabel, color = badgeColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HomeTabView(
    connState: ConnectionState,
    telemetry: EcuTelemetryData,
    onConnectClick: () -> Unit,
    onNavigate: (TlkTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HeaderBar(title = "TLK RACING", subtitle = "ECU DIAGNOSTIC & TUNING", connState = connState)

        PremiumGlowCard(
            modifier = Modifier.fillMaxWidth(),
            glowActive = connState.isConnected
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.DirectionsCar,
                        contentDescription = null,
                        tint = if (connState.isConnected) TlkSuccess else TlkCyanGlow,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = telemetry.ecuModel ?: "ยังไม่ได้ต่อรถ",
                        color = TlkTextLight,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = connState.statusMessage,
                    color = TlkTextMuted,
                    fontSize = 13.sp
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onConnectClick,
                        modifier = Modifier.weight(1f).height(46.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Cable, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ต่อบอร์ด", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onNavigate(TlkTab.LIVE) },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, TlkSteelBorder)
                    ) {
                        Text("ดูค่าสด", color = TlkTextLight, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        ShortcutCard("ค่าสด", "รอบเครื่อง ความเร็ว คันเร่ง หัวฉีด องศาไฟ อุณหภูมิ แบต", Icons.Rounded.Speed) { onNavigate(TlkTab.LIVE) }
        ShortcutCard("จูน", "ตารางน้ำมันและไฟจุดระเบิด อ่านค่าจริงจากกล่อง", Icons.Rounded.Tune) { onNavigate(TlkTab.TUNE) }
        ShortcutCard("ไฟล์ของฉัน", "นำเข้าและจัดการไฟล์ .bin จริงในเครื่อง", Icons.Rounded.Folder) { onNavigate(TlkTab.FILES) }
        ShortcutCard("โค้ดปัญหา", "สแกนและลบโค้ดความผิดปกติจากกล่อง ECU", Icons.Rounded.BugReport) { onNavigate(TlkTab.DTC) }
    }
}

@Composable
private fun ShortcutCard(title: String, desc: String, icon: ImageVector, onClick: () -> Unit) {
    PremiumGlowCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        cornerRadius = 14.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(TlkBlueElectric.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = TlkCyanGlow, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(title, color = TlkTextLight, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(desc, color = TlkTextMuted, fontSize = 12.sp)
                }
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TlkTextMuted)
        }
    }
}

@Composable
private fun LiveTabView(
    connState: ConnectionState,
    telemetry: EcuTelemetryData,
    gpsSpeedKmh: Int?,
    isRecording: Boolean,
    onToggleRecord: () -> Unit,
    onConnectClick: () -> Unit
) {
    val displaySpeed = telemetry.speedKmh ?: gpsSpeedKmh
    val rpmRatio = ((telemetry.rpm ?: 0) / 12000f).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("REAL-TIME TELEMETRY", color = TlkCyanGlow, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                Text("ค่าสด", color = TlkTextLight, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            }
            Button(
                onClick = onToggleRecord,
                colors = ButtonDefaults.buttonColors(containerColor = if (isRecording) TlkDanger else TlkBlueElectric),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    if (isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (isRecording) "หยุดอัด" else "บันทึก", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        PremiumGlowCard(modifier = Modifier.fillMaxWidth(), glowActive = connState.isConnected) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = telemetry.rpm?.toString() ?: "-",
                            color = TlkTextLight,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("รอบ/นาที", color = TlkTextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 5.dp))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = displaySpeed?.toString() ?: "-",
                            color = TlkCyanGlow,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text("กม./ชม.", color = TlkTextMuted, fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { rpmRatio },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = TlkCyanGlow,
                    trackColor = TlkSteelBorder
                )
            }
        }

        if (!connState.isConnected) {
            PremiumGlowCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(connState.deviceName, color = TlkTextLight, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(connState.statusMessage, color = TlkTextMuted, fontSize = 13.sp)
                    Button(
                        onClick = onConnectClick,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("เชื่อมต่อรถ", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricBox("คันเร่ง", telemetry.tpsPercent?.let { "%.1f".format(it) } ?: "-", "%", Icons.Rounded.Speed, Modifier.weight(1f))
            MetricBox("หัวฉีด", telemetry.injectorMs?.let { "%.2f".format(it) } ?: "-", "ms", Icons.Rounded.WaterDrop, Modifier.weight(1f))
            MetricBox("องศาไฟ", telemetry.ignitionDeg?.let { "%.1f".format(it) } ?: "-", "°", Icons.Rounded.Bolt, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricBox("อุณหภูมิ", telemetry.coolantTempC?.let { "%.0f".format(it) } ?: "-", "°C", Icons.Rounded.DeviceThermostat, Modifier.weight(1f))
            MetricBox("แบตเตอรี่", telemetry.batteryVolt?.let { "%.1f".format(it) } ?: "-", "V", Icons.Rounded.BatteryChargingFull, Modifier.weight(1f))
            MetricBox(
                "ตัดน้ำมัน",
                when (telemetry.fuelCutActive) { true -> "ON"; false -> "OFF"; null -> "-" },
                "",
                Icons.Rounded.Block,
                Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, unit: String, icon: ImageVector, modifier: Modifier = Modifier) {
    PremiumGlowCard(modifier = modifier, cornerRadius = 14.dp) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = TlkCyanGlow, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(label, color = TlkTextMuted, fontSize = 11.sp, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, color = TlkTextLight, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (unit.isNotEmpty()) {
                    Spacer(Modifier.width(3.dp))
                    Text(unit, color = TlkTextMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun DtcTabView(
    connState: ConnectionState,
    codes: List<String>,
    onConnectClick: () -> Unit,
    onScanClick: () -> Unit,
    onClearClick: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HeaderBar(title = "โค้ดปัญหา", subtitle = "DIAGNOSTIC TROUBLE CODES", connState = connState)

        PremiumGlowCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (connState.isConnected) "พร้อมสแกนโค้ดจาก ${connState.deviceName}" else "ยังไม่ได้ต่อรถ",
                    color = TlkTextLight,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Text("1. เสียบสาย USB หรือเชื่อมต่อ Bluetooth", color = TlkTextMuted, fontSize = 13.sp)
                Text("2. บิดสวิตช์กุญแจ ON (ไม่ต้องสตาร์ท)", color = TlkTextMuted, fontSize = 13.sp)
                Text("3. กดสแกนโค้ดเพื่ออ่านรหัสจริงจากกล่อง", color = TlkTextMuted, fontSize = 13.sp)
            }
        }

        if (codes.isNotEmpty()) {
            PremiumGlowCard(modifier = Modifier.fillMaxWidth(), glowActive = true) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("รหัสโค้ดที่พบ:", color = TlkDanger, fontWeight = FontWeight.Bold)
                    codes.forEach { code ->
                        Text("• $code", color = TlkTextLight, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        if (!connState.isConnected) {
            Button(
                onClick = onConnectClick,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Bluetooth, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("เชื่อมต่อรถ", fontWeight = FontWeight.Bold)
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onScanClick,
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("สแกนโค้ด", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onClearClick,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = TlkCyanGlow)
                    Spacer(Modifier.width(6.dp))
                    Text("ลบโค้ด", color = TlkTextLight, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun TuneTabView(
    connState: ConnectionState,
    telemetry: EcuTelemetryData,
    importedBinName: String?,
    onConnectClick: () -> Unit,
    onPickBin: () -> Unit
) {
    val rpmColumns = listOf("1k", "3k", "5k", "7k", "9k", "11k")
    val tpsRows = listOf("100%", "75%", "50%", "25%", "0%")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HeaderBar(title = "จูนตาราง", subtitle = "FUEL & IGNITION MAP", connState = connState)

        Button(
            onClick = onConnectClick,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.Cable, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (connState.isConnected) "เชื่อมต่อแล้ว (${connState.deviceName})" else "ต่อกล่องสมองรถ", fontWeight = FontWeight.Bold)
        }

        OutlinedButton(
            onClick = onPickBin,
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.FileOpen, contentDescription = null, tint = TlkCyanGlow)
            Spacer(Modifier.width(8.dp))
            Text(importedBinName ?: "เลือกไฟล์ .bin เพื่อเปิดดูตาราง", color = TlkTextLight)
        }

        PremiumGlowCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (telemetry.rpm != null && telemetry.tpsPercent != null) {
                        "จุดทำงานจริง: ${telemetry.rpm} RPM • ${telemetry.tpsPercent}%"
                    } else {
                        "รอข้อมูลสดจากกล่อง ECU เพื่อแสดงจุดวิ่งบนตาราง"
                    },
                    color = TlkCyanGlow,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Column(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.width(54.dp))
                        rpmColumns.forEach { rpm ->
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(TlkBlueElectric.copy(alpha = 0.25f))
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(rpm, color = TlkCyanGlow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    tpsRows.forEach { tps ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .width(54.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(TlkVoidBlack)
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(tps, color = TlkTextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            rpmColumns.forEach { _ ->
                                Box(
                                    modifier = Modifier
                                        .width(52.dp)
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(TlkVoidBlack.copy(alpha = 0.75f))
                                        .border(1.dp, TlkSteelBorder, RoundedCornerShape(6.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("-", color = TlkTextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesTabView(
    connState: ConnectionState,
    importedBinName: String?,
    importedBinBytes: Int?,
    onPickBin: () -> Unit,
    onConnectClick: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HeaderBar(title = "ไฟล์ของฉัน", subtitle = "ECU BINARY STORAGE", connState = connState)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = onPickBin,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = TlkCyanGlow)
                Spacer(Modifier.width(4.dp))
                Text("นำเข้า .bin", color = TlkTextLight)
            }
            Button(
                onClick = onConnectClick,
                modifier = Modifier.weight(1f).height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("เชื่อมต่อรถ", fontWeight = FontWeight.Bold)
            }
        }

        PremiumGlowCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = TlkCyanGlow, modifier = Modifier.size(36.dp))
                if (importedBinName != null) {
                    Text(importedBinName, color = TlkTextLight, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("ขนาดไฟล์: ${importedBinBytes ?: 0} ไบต์", color = TlkCyanGlow, fontSize = 13.sp)
                } else {
                    Text("ยังไม่มีไฟล์ที่นำเข้าในรายการนี้", color = TlkTextLight, fontWeight = FontWeight.Bold)
                    Text(
                        "เชื่อมต่อกล่องเพื่ออ่านไฟล์เดิมเก็บไว้ หรือกดนำเข้าไฟล์ .bin จากหน่วยความจำเครื่อง",
                        color = TlkTextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun RecoveryTabView(
    connState: ConnectionState,
    onConnectClick: () -> Unit,
    onRecoveryPing: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HeaderBar(title = "กู้กล่อง", subtitle = "BOOTLOADER RECOVERY", connState = connState)

        PremiumGlowCard(modifier = Modifier.fillMaxWidth(), glowActive = connState.recoveryResponse != null) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = TlkWarning)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (connState.isConnected) "พร้อมส่งคำสั่งกู้กล่อง (${connState.deviceName})" else "ยังไม่ได้ต่อกล่อง",
                        color = TlkTextLight,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    "ใช้สำหรับส่งสัญญาณปลุกโหมด Bootloader กรณีเขียนไฟล์ค้าง เสียบสายหรือต่อบอร์ดให้พร้อมแล้วกดปุ่มด้านล่าง",
                    color = TlkTextMuted,
                    fontSize = 13.sp
                )
                connState.recoveryResponse?.let { resp ->
                    Text(resp, color = TlkCyanGlow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Button(
            onClick = if (connState.isConnected) onRecoveryPing else onConnectClick,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = TlkBlueElectric),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.Build, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (connState.isConnected) "ส่งสัญญาณกู้กล่อง" else "เชื่อมต่อกล่องก่อน", fontWeight = FontWeight.Bold)
        }
    }
}
