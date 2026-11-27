package dev.jupiter.xonnect.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jupiter.xonnect.bridges.RideNotificationListener
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.ManeuverResolver
import dev.jupiter.xonnect.service.RideForegroundService
import dev.jupiter.xonnect.state.AppUiState
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.RideStateStore
import kotlin.math.roundToInt

private val AppColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    secondary = Color(0xFF34D399),
    tertiary = Color(0xFFF59E0B),
    background = Color(0xFF0B1220),
    surface = Color(0xFF131D31),
    surfaceVariant = Color(0xFF1C2942),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RideStateStore.loadPrefs(this)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                JupiterXonnectApp()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        RideStateStore.refreshSystemReadiness(
            context = this,
            notificationAccessEnabled = RideNotificationListener.isAccessEnabled(this),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JupiterXonnectApp() {
    val context = LocalContext.current
    val state by RideStateStore.state.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    var permissionsGranted by remember {
        mutableStateOf(
            requiredPermissions.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionsGranted = requiredPermissions.all { result[it] == true ||
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    LaunchedEffect(Unit) {
        if (!permissionsGranted) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("JupiterXonnect", fontWeight = FontWeight.Bold)
                        Text(
                            text = state.statusNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor(state.connectionState),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF0E1726),
                ),
                actions = {
                    val isConn = state.connectionState == ConnectionState.CONNECTED ||
                        state.connectionState == ConnectionState.CONNECTING ||
                        state.connectionState == ConnectionState.RECONNECTING
                    if (isConn) {
                        OutlinedButton(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_DISCONNECT) },
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text("Disconnect")
                        }
                    } else if (state.settings.savedAddress.isNotBlank()) {
                        Button(
                            onClick = {
                                if (!permissionsGranted) {
                                    permissionLauncher.launch(requiredPermissions)
                                } else {
                                    RideForegroundService.sendAction(
                                        context,
                                        RideForegroundService.ACTION_CONNECT,
                                        state.settings.savedAddress,
                                        state.settings.savedName,
                                    )
                                }
                            },
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text("Reconnect")
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0E1726)) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Speed, contentDescription = null) },
                    label = { Text("Ride") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("ECU") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Bluetooth, contentDescription = null) },
                    label = { Text("Connect") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = null) },
                    label = { Text("Controls") },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> RideDashboardTab(state)
                1 -> EcuDiagnosticsTab(state)
                2 -> ConnectAndPermissionsTab(
                    state = state,
                    permissionsGranted = permissionsGranted,
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                )
                3 -> ControlsAndLogsTab(state)
            }
        }
    }
}

@Composable
private fun RideDashboardTab(state: AppUiState) {
    val context = LocalContext.current
    val t = state.telemetry

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(10.dp).clip(CircleShape)
                                .background(statusColor(state.connectionState))
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = state.connectedName ?: state.settings.savedName.ifBlank { "2025 Jupiter 125 (U566)" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MetricTile("Speed", t.speedKph?.let { "$it km/h" } ?: "—")
                        MetricTile("RPM", t.engineRpm?.toString() ?: "—")
                        MetricTile("Fuel", t.fuelBars?.let { "$it/6" + if (t.fuelReserve) " RES" else "" } ?: "—")
                        MetricTile("Battery", t.batteryVoltage?.let { "%.1fV".format(it) } ?: "—")
                    }
                    HorizontalDivider(color = Color(0xFF23324D))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MetricTile("Odometer", t.odometerKm?.let { "%.1f km".format(it) } ?: "—")
                        MetricTile("Trip F", t.tripFKm?.let { "%.1f km".format(it) } ?: "—")
                        MetricTile("DTE", t.distanceToEmptyKm?.let { "$it km" } ?: "—")
                        MetricTile("AFE", t.averageFuelEconomyKmpl?.let { "$it km/L" } ?: "—")
                    }
                }
            }
        }

        // Now Playing Music Bridge Card (Apple Music / Spotify / YouTube Music)
        item {
            val music = state.nowPlaying
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Now Playing Music Bridge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    if (music != null) {
                        Text(
                            text = "${if (music.isPlaying) "PLAYING" else "PAUSED"} • ${music.sourcePackage}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(music.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        if (music.artist.isNotBlank()) {
                            Text(music.artist, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                        }
                        val preview1 = JupiterTextSanitizer.sanitize(music.title, 17)
                        val preview2 = JupiterTextSanitizer.sanitize(music.artist, 17)
                        Text(
                            text = "Cluster rows: [$preview1] / [$preview2]",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF7DD3FC),
                        )
                    } else {
                        Text(
                            text = if (state.notificationAccessEnabled) {
                                "Play music in Apple Music, Spotify, or YT Music to mirror track info onto your cluster."
                            } else {
                                "Enable Notification Access in the Connect tab so MediaSessionManager can read Apple Music / Spotify."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_SEND_TEST_MUSIC)
                        }) {
                            Text("Test Music on Cluster")
                        }
                    }
                }
            }
        }

        // Google Maps / Waze Navigation HUD Bridge Card
        item {
            val nav = state.activeNav
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Directions, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(8.dp))
                        Text("Navigation HUD Bridge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    if (nav != null) {
                        Text(
                            text = "${ManeuverResolver.labelFor(nav.pictogramId)} in ${nav.distanceToTurnMeters}m • ETA ${nav.etaMinutes}m",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Cluster line: [${nav.clusterLine.take(17)}]",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF6EE7B7),
                        )
                    } else {
                        Text(
                            text = "Start a route in Google Maps, Waze, or OsmAnd to mirror turn arrows & distance automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                    OutlinedButton(onClick = {
                        RideForegroundService.sendAction(context, RideForegroundService.ACTION_SEND_TEST_NAV)
                    }) {
                        Text("Send Test Turn")
                    }
                }
            }
        }

        // Gemini Voice Overlay Bridge Card (Power-Button Mode)
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(8.dp))
                        Text("Gemini Voice Assistant (Power-Button Mode)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "Pressing Voice Assist on the cluster (0x10 switch=4 or double-tap/hold gap) wakes the phone if needed and opens Gemini's hands-free overlay over Maps or the lockscreen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                    state.lastGestureLabel?.let {
                        Text("Last trigger: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                    OutlinedButton(onClick = {
                        RideForegroundService.sendAction(context, RideForegroundService.ACTION_TRIGGER_ASSISTANT)
                    }) {
                        Text("Test Gemini Overlay Now")
                    }
                }
            }
        }
    }
}

@Composable
private fun EcuDiagnosticsTab(state: AppUiState) {
    val context = LocalContext.current
    val t = state.telemetry
    val scooterName = state.connectedName ?: state.settings.savedName.ifBlank { "2025 Jupiter 125 (U566)" }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("ECU Snapshot & Capture (0x11[17])", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "TVS clusters reserve 0x11 byte 17 (`captureScreenshot`) to trigger a shareable ride snapshot PNG (`screenshot.png`). Export here anytime or automatically when byte 17 triggers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                    Text(
                        text = "Capture bit: ${t.captureScreenshotFlag ?: "—"} • ${if (state.lastSnapshotPath != null) "Snapshot saved" else "No snapshot yet"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF7DD3FC),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_SAMPLE_ECU)
                        }) {
                            Text("Load Sample ECU")
                        }
                        Button(onClick = {
                            val saved = RideSnapshotExporter.saveSnapshot(context, t, scooterName)
                            if (saved != null) {
                                RideSnapshotExporter.shareSnapshot(context, saved.second)
                            }
                        }) {
                            Text("Capture & Share")
                        }
                    }
                }
            }
        }

        item {
            EcuSectionCard(
                title = "Engine & Fuel Injection (0x10 / 0x18)",
                rows = listOf(
                    "Throttle Grip" to (t.throttlePercent?.let { "%.1f %%".format(it) } ?: "—"),
                    "Engine Load" to (t.engineLoad?.toString() ?: "—"),
                    "Injection Time" to (t.fuelInjectionTimeUs?.let { "$it us (%.3f ms)".format(t.fuelInjectionTimeMs ?: (it * 0.001)) } ?: "—"),
                    "Accum. Inj Time" to (t.accumulatedFuelInjectionTime?.toString() ?: "—"),
                    "Injection Volume" to (t.fuelInjectionVolume?.toString() ?: "—"),
                    "Engine Temp" to (t.engineTempRaw?.let { "$it raw (${t.engineTempC} °C SAE)" } ?: "—"),
                    "Intake Air Temp" to (t.intakeAirTempRaw?.let { "$it raw (${t.intakeAirTempC} °C SAE)" } ?: "—"),
                    "Manifold / Baro" to "${t.manifoldAirPressure ?: "—"} / ${t.barometricPressureRaw ?: "—"}",
                    "Engine Run Time" to (t.engineRunningTime?.let { "${it}s" } ?: "—"),
                ),
            )
        }

        item {
            EcuSectionCard(
                title = "Electrical, Economy & i-Touchstart (0x18 / 0x19)",
                rows = listOf(
                    "Battery Voltage" to (t.batteryVoltage?.let { "%.1f V".format(it) } ?: "—"),
                    "Mode (Eco/Power)" to if (t.isPowerMode) "Power" else "Eco",
                    "Avg / Top Speed" to "${t.averageSpeedKph ?: "—"} / ${t.topSpeedKph ?: "—"} km/h",
                    "Avg / Inst FE" to "${t.averageFuelEconomyKmpl ?: "—"} / ${t.instantFuelEconomyKmpl ?: "—"} km/L",
                    "Distance to Empty" to (t.distanceToEmptyKm?.let { "$it km" } ?: "—"),
                    "iSS Active (0x11[6])" to if (t.issActive) "Active (Stopped)" else "Inactive",
                    "iSS Stop Count" to (t.issCount?.toString() ?: "—"),
                    "iSS Duration Raw" to (t.issDurationRaw?.toString() ?: "—"),
                    "0-60 Raw / ECU Dist" to "${t.time0To60Raw ?: "—"} / ${t.ecuDistanceTraveled ?: "—"}",
                ),
            )
        }

        item {
            EcuSectionCard(
                title = "Fault Codes, Diagnostics & Cluster State (0x11)",
                rows = listOf(
                    "MIL Check Engine" to if (t.milCheckEngineOn) "FAULT ON" else "OK (Off)",
                    "MIL Blink Code" to (t.milBlinkCode?.toString() ?: "—"),
                    "ISG Blink Code" to (t.isgBlinkCode?.toString() ?: "—"),
                    "Fuel Sensor Health" to if (t.fuelSensorFailure) "FAILURE" else "OK",
                    "Service Reminder" to if (t.serviceReminderDue) "DUE" else "OK",
                    "Diagnostics Byte" to (t.vehicleDiagnosticsRaw?.let { "0x%02X".format(it) } ?: "—"),
                    "State 1 / State 2" to "${t.vehicleState1 ?: "—"} / ${t.vehicleState2 ?: "—"}",
                    "Turn Signal / Conn" to "${t.turnIndicatorStatus ?: "—"} / ${t.connectorStatus ?: "—"}",
                    "Model / SW / Theme" to "${t.vehicleModelId ?: 163} / v${t.speedoSwVersion ?: 1} / T${t.clusterTheme ?: 2}",
                    "Backlight / BT / OTA" to "${t.backlightIllumination ?: "—"} / ${t.btPairMode ?: "—"} / OTA ${t.otaStatus ?: "—"}",
                ),
            )
        }
    }
}

@Composable
private fun EcuSectionCard(title: String, rows: List<Pair<String, String>>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0) HorizontalDivider(color = Color(0xFF1E293B))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectAndPermissionsTab(
    state: AppUiState,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Phone Readiness (Anti-Disconnect)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    PermissionRow(
                        title = "Bluetooth & Notifications",
                        granted = permissionsGranted,
                        actionLabel = "Grant",
                        onAction = onRequestPermissions,
                    )
                    PermissionRow(
                        title = "Notification Access (Maps + Apple Music)",
                        granted = state.notificationAccessEnabled,
                        actionLabel = "Open Settings",
                        onAction = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                    )
                    PermissionRow(
                        title = "Unrestricted Battery (No Doze Sleep)",
                        granted = state.batteryUnrestricted,
                        actionLabel = "Allow",
                        onAction = {
                            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(i)
                        },
                    )
                    PermissionRow(
                        title = "Appear on Top (Gemini over Maps / Lockscreen)",
                        granted = state.overlayPermissionGranted,
                        actionLabel = "Allow",
                        onAction = {
                            val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(i)
                        },
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Nearby BLE Devices", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = {
                        if (!permissionsGranted) {
                            onRequestPermissions()
                        } else if (state.connectionState == ConnectionState.SCANNING) {
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_STOP_SCAN)
                        } else {
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_SCAN)
                        }
                    },
                ) {
                    Text(if (state.connectionState == ConnectionState.SCANNING) "Stop Scan" else "Scan Scooter")
                }
            }
        }

        if (state.scannedScooters.isEmpty()) {
            item {
                Text(
                    text = "Turn ignition ON and tap 'Scan Scooter'. Scans unfiltered to detect TVSNT0FHB1790 even without advertised service UUIDs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8),
                )
            }
        } else {
            items(state.scannedScooters, key = { it.address }) { dev ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (dev.matchScore >= 50) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                                    contentDescription = null,
                                    tint = if (dev.matchScore >= 50) MaterialTheme.colorScheme.secondary else Color(0xFF94A3B8),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(dev.name, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                text = "${dev.address} • ${dev.rssi} dBm" +
                                    if (dev.matchScore >= 50) " • SmartXonnect Match" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF94A3B8),
                            )
                        }
                        Button(
                            onClick = {
                                RideForegroundService.sendAction(
                                    context,
                                    RideForegroundService.ACTION_CONNECT,
                                    dev.address,
                                    dev.name,
                                )
                            },
                        ) {
                            Text("Connect")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlsAndLogsTab(state: AppUiState) {
    val context = LocalContext.current
    var riderNameInput by remember(state.settings.riderName) { mutableStateOf(state.settings.riderName) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Cluster & Bridge Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                    ToggleRow("Auto-reconnect on drop / boot", state.settings.autoReconnect) { v ->
                        RideStateStore.updateSettings(context) { it.copy(autoReconnect = v) }
                    }
                    ToggleRow("Mirror Google Maps / Waze HUD", state.settings.mirrorNavigation) { v ->
                        RideStateStore.updateSettings(context) { it.copy(mirrorNavigation = v) }
                    }
                    ToggleRow("Mirror Music via Text Rows (0x4C/0x63)", state.settings.mirrorMusicTextRows) { v ->
                        RideStateStore.updateSettings(context) { it.copy(mirrorMusicTextRows = v) }
                    }
                    ToggleRow("Experimental Native Media (0x60/0x61/0x65)", state.settings.sendExperimentalNativeMedia) { v ->
                        RideStateStore.updateSettings(context) { it.copy(sendExperimentalNativeMedia = v) }
                    }
                    ToggleRow("Route Voice Switch to Gemini (incl. Screen-Off)", state.settings.voiceAssistToGoogleAssistant) { v ->
                        RideStateStore.updateSettings(context) { it.copy(voiceAssistToGoogleAssistant = v) }
                    }
                    ToggleRow("Find My Scooter (buzzer/lights on 0x4A)", state.settings.findMyScooter) { v ->
                        RideStateStore.updateSettings(context) { it.copy(findMyScooter = v) }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text("Cluster Brightness: ${state.settings.brightnessLevel}", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = state.settings.brightnessLevel.toFloat(),
                        onValueChange = { raw ->
                            RideStateStore.updateSettings(context) { it.copy(brightnessLevel = raw.roundToInt().coerceIn(1, 5)) }
                        },
                        onValueChangeFinished = {
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_APPLY_BRIGHTNESS)
                        },
                        valueRange = 1f..5f,
                        steps = 3,
                    )

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = riderNameInput,
                            onValueChange = { if (it.length <= 17) riderNameInput = it },
                            label = { Text("Cluster Greeting (<=17 chars)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            RideStateStore.updateSettings(context) { it.copy(riderName = riderNameInput) }
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_APPLY_GREETING)
                        }) {
                            Text("Save")
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Live BLE Frame Log (${state.logs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }

        items(state.logs) { entry ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF10192B), RoundedCornerShape(8.dp))
                    .padding(10.dp),
            ) {
                Text(
                    text = "${entry.formattedTime()} [${entry.direction}] ${entry.summary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = when (entry.direction) {
                        "TX" -> Color(0xFF38BDF8)
                        "RX" -> Color(0xFF34D399)
                        else -> Color(0xFFFBBF24)
                    },
                )
                if (entry.hex.isNotBlank()) {
                    Text(
                        text = entry.hex,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFCBD5E1),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (granted) "Ready" else "Required",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) Color(0xFF34D399) else Color(0xFFF59E0B),
            )
        }
        if (!granted) {
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun statusColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> Color(0xFF34D399)
    ConnectionState.CONNECTING, ConnectionState.SCANNING, ConnectionState.RECONNECTING -> Color(0xFFF59E0B)
    ConnectionState.DISCONNECTED -> Color(0xFF94A3B8)
}
