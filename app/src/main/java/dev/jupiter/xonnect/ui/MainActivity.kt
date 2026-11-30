package dev.jupiter.xonnect.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jupiter.xonnect.bridges.CallPhase
import dev.jupiter.xonnect.bridges.RideNotificationListener
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import dev.jupiter.xonnect.data.EngineHealthSeverity
import dev.jupiter.xonnect.data.FuelFillEntry
import dev.jupiter.xonnect.data.FuelioSyncManager
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.ManeuverResolver
import dev.jupiter.xonnect.service.RideForegroundService
import dev.jupiter.xonnect.state.AppUiState
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.RideStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
        RideStateStore.refreshSystemReadiness(context, RideNotificationListener.isAccessEnabled(context))
    }

    val callPermissions = remember {
        arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
        )
    }
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        RideStateStore.refreshSystemReadiness(context, RideNotificationListener.isAccessEnabled(context))
        RideForegroundService.sendAction(context, RideForegroundService.ACTION_REFRESH_CALL_LISTENER)
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        RideStateStore.refreshSystemReadiness(context, RideNotificationListener.isAccessEnabled(context))
    }

    var showFuelDialog by remember { mutableStateOf(false) }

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
                    val isReconnecting = state.connectionState == ConnectionState.RECONNECTING
                    val isConn = state.connectionState == ConnectionState.CONNECTED ||
                        state.connectionState == ConnectionState.CONNECTING ||
                        isReconnecting
                    if (isReconnecting) {
                        Button(
                            onClick = {
                                if (!permissionsGranted) {
                                    permissionLauncher.launch(requiredPermissions)
                                } else {
                                    RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW)
                                }
                            },
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Text("Connect Now")
                        }
                    }
                    if (isConn) {
                        OutlinedButton(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_DISCONNECT) },
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text(if (isReconnecting) "Stop" else "Disconnect")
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
                    icon = { Icon(Icons.Default.Timeline, contentDescription = null) },
                    label = { Text("Trips") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("ECU") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Bluetooth, contentDescription = null) },
                    label = { Text("Connect") },
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = null) },
                    label = { Text("Controls") },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> RideDashboardTab(state = state, onOpenFuelLog = { showFuelDialog = true })
                1 -> TripsAndFuelTab(state = state, onOpenFuelLog = { showFuelDialog = true })
                2 -> EcuDiagnosticsTab(state)
                3 -> ConnectAndPermissionsTab(
                    state = state,
                    permissionsGranted = permissionsGranted,
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                    onRequestCallPermissions = { callPermissionLauncher.launch(callPermissions) },
                    onRequestSmsPermission = { smsPermissionLauncher.launch(arrayOf(Manifest.permission.SEND_SMS)) },
                )
                4 -> ControlsAndLogsTab(state)
            }
        }
        if (showFuelDialog) {
            FuelFillDialog(
                state = state,
                onDismiss = { showFuelDialog = false },
            )
        }
    }
}

@Composable
private fun RideDashboardTab(
    state: AppUiState,
    onOpenFuelLog: () -> Unit,
) {
    val context = LocalContext.current
    val t = state.telemetry

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.connectionState == ConnectionState.RECONNECTING) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2110))) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Reconnect Backoff Active", fontWeight = FontWeight.SemiBold, color = Color(0xFFFBBF24))
                        Text(
                            text = state.statusNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFDE68A),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW)
                            }) {
                                Text("Connect Now")
                            }
                            OutlinedButton(onClick = {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_DISCONNECT)
                            }) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }
        }

        state.detectedRefuelJump?.let { (beforeBars, afterBars) ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF172B24))) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocalGasStation, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(8.dp))
                            Text("Refuel Detected ($beforeBars -> $afterBars bars)", fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = "Log this fill-up to compute exact full-to-full km/L and Rs/km across every ride.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onOpenFuelLog) { Text("Log Fill-Up") }
                            OutlinedButton(onClick = { RideStateStore.setDetectedRefuelJump(null) }) { Text("Dismiss") }
                        }
                    }
                }
            }
        }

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

        state.activeRideSummary?.let { ride ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Active Ride Telemetry & Cost", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            EngineHealthBadge(ride.engineConditionSeverity, ride.engineConditionHeadline)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            MetricTile("Distance", "%.2f km".format(Locale.US, ride.distanceKm))
                            MetricTile("Est. Cost", "Rs %.2f".format(Locale.US, ride.estimatedCostInr))
                            MetricTile("Max Thr", "%.1f%%".format(Locale.US, ride.maxThrottlePct))
                            MetricTile("Eng / Intake", "${ride.maxEngineTempC ?: "—"} / ${ride.maxIntakeTempC ?: "—"}°C")
                        }
                        Text(
                            text = "Saving automatically to local ride history (${ride.sampleCount} ECU samples • ${"%.1f".format(Locale.US, ride.fuelEfficiencyKmplUsed)} km/L @ Rs ${"%.0f".format(Locale.US, ride.fuelPricePerLiter)}/L)",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                }
            }
        }

        // Handlebar Call Control & Quick Auto-SMS Card
        item {
            val call = state.incomingCall
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (call.phase == CallPhase.RINGING) Icons.Default.Call else Icons.Default.CallEnd,
                            contentDescription = null,
                            tint = if (call.phase == CallPhase.RINGING) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Handlebar Call & Quick Auto-SMS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    when (call.phase) {
                        CallPhase.RINGING -> {
                            Text(
                                text = "RINGING: ${call.clusterDisplayLabel()}" +
                                    (if (call.phoneNumber.isNotBlank()) " (${call.phoneNumber})" else ""),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Text(
                                text = "Cluster 0x5B 0x43 mirrored • Switch 1=Accept, 2=Reject, 3=Reject+SMS",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF7DD3FC),
                            )
                        }
                        CallPhase.ACTIVE -> {
                            Text(
                                text = "CALL ACTIVE: ${call.clusterDisplayLabel()}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        CallPhase.IDLE -> {
                            Text(
                                text = "Cluster switch codes 1/2/3 accept, reject, or reject with instant Auto-SMS (inspired by RideLink).",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8),
                            )
                        }
                    }
                    call.lastAutoSmsText?.let { smsText ->
                        Text(
                            text = "Last Auto-SMS -> ${call.lastAutoSmsNumber ?: ""}: \"$smsText\"",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFBBF24),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (call.phase == CallPhase.IDLE) {
                            OutlinedButton(onClick = {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_SIMULATE_CALL)
                            }) {
                                Text("Simulate Call")
                            }
                        } else {
                            Button(onClick = {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_ACCEPT_CALL)
                            }) {
                                Text("Accept")
                            }
                            OutlinedButton(onClick = {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_REJECT_CALL_SMS)
                            }) {
                                Text("Reject + SMS")
                            }
                            TextButton(onClick = {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_CLEAR_CALL)
                            }) {
                                Text("Clear")
                            }
                        }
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
                            text = "${ManeuverResolver.labelFor(nav.pictogramId)} in ${formatMetersLabel(nav.distanceToTurnMeters)} • Total ${formatMetersLabel(nav.remainingMeters)} • ETA ${nav.etaMinutes}m",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        val routeLine = listOfNotNull(
                            nav.instructionText.takeIf { it.isNotBlank() },
                            nav.streetText.takeIf { it.isNotBlank() && it != nav.instructionText },
                            nav.thenHint.takeIf { it.isNotBlank() }?.let { "Then: $it" },
                        ).joinToString(" • ")
                        if (routeLine.isNotBlank()) {
                            Text(
                                text = routeLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1),
                            )
                        }
                        Text(
                            text = "Cluster: [${nav.clusterLine}]",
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
private fun TripsAndFuelTab(
    state: AppUiState,
    onOpenFuelLog: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fuelStats = state.fuelSummary
    var expandedRideId by remember { mutableStateOf<Long?>(null) }
    var renameTarget by remember { mutableStateOf<RideRecord?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var syncStatusNote by remember { mutableStateOf<String?>(null) }
    var photoTargetRideId by remember { mutableStateOf<Long?>(null) }
    var photoTargetFuelId by remember { mutableStateOf<Long?>(null) }
    var previewPhotoPath by remember { mutableStateOf<String?>(null) }

    val fuelioFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            RideStateStore.updateSettings(context) { it.copy(fuelioFolderUri = treeUri.toString()) }
            syncStatusNote = "Syncing Fuelio folder & photos..."
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val rep = FuelioSyncManager.importFromFolderTreeUri(context, treeUri)
                        RideStateStore.recordFuelioSyncReport(context, rep)
                        rep.summaryLine()
                    }.getOrElse { "Folder sync failed: ${it.message}" }
                }
                syncStatusNote = msg
            }
        }
    }

    val fuelioCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { csvUri ->
        if (csvUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    csvUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            RideStateStore.updateSettings(context) { it.copy(fuelioCsvUri = csvUri.toString()) }
            syncStatusNote = "Importing Fuelio CSV..."
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val rep = FuelioSyncManager.importFromCsvUri(context, csvUri)
                        RideStateStore.recordFuelioSyncReport(context, rep)
                        rep.summaryLine()
                    }.getOrElse { "CSV import failed: ${it.message}" }
                }
                syncStatusNote = msg
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            syncStatusNote = "Saving combined trips + Fuelio + photos ZIP..."
            scope.launch {
                val ok = withContext(Dispatchers.IO) { FuelioSyncManager.exportCombinedBackupZip(context, uri) }
                syncStatusNote = if (ok) "Saved combined backup ZIP (trips, Fuelio CSV & photos)" else "Failed saving ZIP"
            }
        }
    }

    val restoreZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            syncStatusNote = "Restoring combined backup ZIP..."
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val rep = FuelioSyncManager.importCombinedBackupZip(context, uri)
                        RideStateStore.recordFuelioSyncReport(context, rep)
                        rep.summaryLine()
                    }.getOrElse { "ZIP restore failed: ${it.message}" }
                }
                syncStatusNote = msg
            }
        }
    }

    val exportFuelioCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { FuelioSyncManager.exportFuelioCsv(context, uri) }
                syncStatusNote = if (ok) "Saved Fuelio-compatible CSV" else "Failed saving Fuelio CSV"
            }
        }
    }

    val attachPhotoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val rId = photoTargetRideId
            val fId = photoTargetFuelId
            scope.launch {
                val added = withContext(Dispatchers.IO) {
                    when {
                        rId != null -> RideStateStore.attachPhotosToRide(context, rId, uris)
                        fId != null -> RideStateStore.attachPhotosToFuel(context, fId, uris)
                        else -> 0
                    }
                }
                syncStatusNote = "Attached $added photo(s)"
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Fuelio & Google Drive Sync Card
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Fuelio & Google Drive Sync (CSV + Photos)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "Pick your Fuelio backup folder or CSV from local phone storage or Google Drive to merge fill-ups + receipt photos, or save combined Trips + ECU + Photos backups back to Drive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                    val note = syncStatusNote ?: state.settings.lastFuelioSyncSummary.takeIf { it.isNotBlank() }
                    if (!note.isNullOrBlank()) {
                        Text(note, style = MaterialTheme.typography.labelSmall, color = Color(0xFF6EE7B7))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fuelioFolderLauncher.launch(null) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Folder")
                        }
                        OutlinedButton(
                            onClick = { fuelioCsvLauncher.launch(arrayOf("text/*", "application/csv", "text/csv", "*/*")) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Import CSV")
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                exportZipLauncher.launch("jupiter_fuelio_backup_$stamp.zip")
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save Combined .zip")
                        }
                        OutlinedButton(
                            onClick = {
                                restoreZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Restore .zip")
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                exportFuelioCsvLauncher.launch("vehicle-1-sync-$stamp.csv")
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save Fuelio CSV")
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val msg = withContext(Dispatchers.IO) {
                                        val importedRides = FuelioSyncManager.importLegacyRideCsvLogs(context)
                                        val rep = FuelioSyncManager.scanLocalFuelioFolderIfReadable(context)
                                        when {
                                            rep != null -> {
                                                val combined = rep.copy(ridesImported = importedRides)
                                                RideStateStore.recordFuelioSyncReport(context, combined)
                                                combined.summaryLine()
                                            }
                                            importedRides > 0 -> {
                                                RideStateStore.reloadFromDatabase(context)
                                                "Imported $importedRides old ride CSV log(s)"
                                            }
                                            else -> "No local /Fuelio CSV found; tap 'Sync Folder' or 'Import CSV' to pick Drive/Fuelio export."
                                        }
                                    }
                                    syncStatusNote = msg
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Scan Local Logs")
                        }
                    }
                    if (state.settings.fuelioFolderUri.isNotBlank() || state.settings.fuelioCsvUri.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                syncStatusNote = "Re-syncing linked Fuelio source..."
                                scope.launch {
                                    val msg = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val rep = if (state.settings.fuelioFolderUri.isNotBlank()) {
                                                FuelioSyncManager.importFromFolderTreeUri(context, Uri.parse(state.settings.fuelioFolderUri))
                                            } else {
                                                FuelioSyncManager.importFromCsvUri(context, Uri.parse(state.settings.fuelioCsvUri))
                                            }
                                            RideStateStore.recordFuelioSyncReport(context, rep)
                                            rep.summaryLine()
                                        }.getOrElse { "Re-sync failed: ${it.message}" }
                                    }
                                    syncStatusNote = msg
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Re-sync Linked Fuelio")
                        }
                    }
                }
            }
        }

        // Full-to-Full Fuel Economy & Cost/km Tracker
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.LocalGasStation, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(8.dp))
                            Text("Full-to-Full Fuel & Cost/km", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Button(onClick = onOpenFuelLog) { Text("+ Fill-Up") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MetricTile(
                            "Latest Tank",
                            fuelStats.latestFullToFullKmpl?.let { "%.1f km/L".format(Locale.US, it) } ?: "Need 2 full",
                        )
                        MetricTile(
                            "Overall Avg",
                            fuelStats.averageFullToFullKmpl?.let { "%.1f km/L".format(Locale.US, it) } ?: "—",
                        )
                        MetricTile(
                            "Cost / km",
                            fuelStats.overallCostPerKm?.let { "Rs %.2f".format(Locale.US, it) } ?: "—",
                        )
                        MetricTile(
                            "Petrol Price",
                            "Rs %.1f/L".format(Locale.US, fuelStats.latestPricePerLiter ?: state.settings.fuelPricePerLiter),
                        )
                    }
                    Text(
                        text = "${fuelStats.fillCount} fill-ups (${fuelStats.fullFillCount} full-tank) • ${"%.2f".format(Locale.US, fuelStats.totalLiters)} L • Rs ${"%.0f".format(Locale.US, fuelStats.totalSpentInr)} spent • ${"%.1f".format(Locale.US, fuelStats.totalTrackedKm)} tracked km",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                    )
                    if (state.fuelLogs.isNotEmpty()) {
                        HorizontalDivider(color = Color(0xFF23324D))
                        state.fuelLogs.take(10).forEach { fill ->
                            FuelFillRow(
                                entry = fill,
                                onAttachPhoto = {
                                    photoTargetRideId = null
                                    photoTargetFuelId = fill.id
                                    attachPhotoLauncher.launch(arrayOf("image/*"))
                                },
                                onViewPhoto = { path -> previewPhotoPath = path },
                                onDelete = { RideStateStore.deleteFuelFill(context, fill.id) },
                            )
                        }
                    }
                }
            }
        }

        // Saved Ride History Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Saved Ride History (${state.rideHistory.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Cost, Max Throttle, Engine Condition, Engine & Intake Temps",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                    )
                }
                OutlinedButton(
                    onClick = {
                        val exported = RideStateStore.ensureDatabase(context).exportHistoryCsv(context)
                        if (exported != null) {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_STREAM, exported.second)
                                putExtra(Intent.EXTRA_SUBJECT, "JupiterXonnect Rides & Fuel Export")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share Rides & Fuel CSV"))
                        }
                    },
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export CSV")
                }
            }
        }

        if (state.rideHistory.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No rides recorded yet", fontWeight = FontWeight.Medium)
                        Text(
                            text = "Every ride connected to your Jupiter 125 automatically saves distance, cost (based on full-to-full km/L), max throttle %, engine & intake temperatures, MIL/ISG condition, and full ECU telemetry into local SQLite storage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                }
            }
        } else {
            items(state.rideHistory, key = { it.id }) { ride ->
                val expanded = expandedRideId == ride.id
                RideHistoryCard(
                    ride = ride,
                    expanded = expanded,
                    onToggleExpand = { expandedRideId = if (expanded) null else ride.id },
                    onToggleStar = { RideStateStore.toggleRideStar(context, ride.id) },
                    onRename = {
                        renameTarget = ride
                        renameInput = ride.title
                    },
                    onAttachPhoto = {
                        photoTargetFuelId = null
                        photoTargetRideId = ride.id
                        attachPhotoLauncher.launch(arrayOf("image/*"))
                    },
                    onViewPhoto = { path -> previewPhotoPath = path },
                    onDelete = { RideStateStore.deleteRide(context, ride.id) },
                )
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Ride") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("Ride Title") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(onClick = {
                    RideStateStore.renameRide(context, target.id, renameInput)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    previewPhotoPath?.let { path ->
        PhotoViewerDialog(
            photoPath = path,
            onDismiss = { previewPhotoPath = null },
        )
    }
}

@Composable
private fun PhotoThumbnailStrip(
    photoPaths: List<String>,
    onViewPhoto: (String) -> Unit,
) {
    if (photoPaths.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(photoPaths) { path ->
            val bmp = remember(path) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
                }.getOrNull()
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "Receipt or trip photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onViewPhoto(path) },
                )
            } else {
                Surface(
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable { onViewPhoto(path) },
                ) {
                    Text(
                        text = File(path).name.take(12),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoViewerDialog(
    photoPath: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val bmp = remember(photoPath) {
        runCatching { BitmapFactory.decodeFile(photoPath)?.asImageBitmap() }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(File(photoPath).name) },
        text = {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                )
            } else {
                Text("Photo file: $photoPath")
            }
        },
        confirmButton = {
            Button(onClick = {
                val f = File(photoPath)
                if (f.exists()) {
                    val uri = runCatching {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                    }.getOrNull()
                    if (uri != null) {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Share Photo"))
                    }
                }
            }) { Text("Share") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun FuelFillRow(
    entry: FuelFillEntry,
    onAttachPhoto: () -> Unit,
    onViewPhoto: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val dateStr = SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(entry.timestampMs))
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val tag = if (entry.isFullTank) "FULL" else "PARTIAL"
                val srcTag = if (entry.source == "fuelio") " • Fuelio" else ""
                val legText = entry.computedMileageKmpl?.let { kmpl ->
                    val cpk = entry.computedCostPerKm?.let { " • Rs %.2f/km".format(Locale.US, it) } ?: ""
                    " • %.1f km/L%s".format(Locale.US, kmpl, cpk)
                } ?: ""
                Text(
                    text = "Odo %.1f km • %.2f L • Rs %.0f [%s%s]".format(Locale.US, entry.odometerKm, entry.liters, entry.totalCost, tag, srcTag),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "$dateStr @ Rs %.1f/L%s".format(Locale.US, entry.pricePerLiter, legText) +
                        (if (entry.city.isNotBlank()) " • ${entry.city}" else "") +
                        if (entry.notes.isNotBlank()) " • ${entry.notes}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.computedMileageKmpl != null) Color(0xFF34D399) else Color(0xFF94A3B8),
                )
            }
            Row {
                IconButton(onClick = onAttachPhoto, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.AddAPhoto, contentDescription = "Attach receipt photo", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete fuel log", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                }
            }
        }
        PhotoThumbnailStrip(entry.photoPaths, onViewPhoto)
    }
}

@Composable
private fun RideHistoryCard(
    ride: RideRecord,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleStar: () -> Unit,
    onRename: () -> Unit,
    onAttachPhoto: () -> Unit,
    onViewPhoto: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val durMin = ride.durationSec / 60L
    val durSec = ride.durationSec % 60L
    val durLabel = if (durMin > 0) "${durMin}m ${durSec}s" else "${durSec}s"
    val dateLabel = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.US).format(Date(ride.startTimeMs))

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable { onToggleExpand() },
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(ride.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("$dateLabel • $durLabel • ${ride.scooterName}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleStar, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = if (ride.starred) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = "Star ride",
                            tint = if (ride.starred) Color(0xFFFBBF24) else Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onAttachPhoto, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = "Attach photo", tint = Color(0xFF94A3B8), modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onRename, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Rename", tint = Color(0xFF94A3B8), modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFF94A3B8), modifier = Modifier.size(17.dp))
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = Color(0xFF94A3B8),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricTile("Distance", "%.2f km".format(Locale.US, ride.distanceKm))
                MetricTile("Cost", "Rs %.2f".format(Locale.US, ride.estimatedCostInr))
                MetricTile("Max Thr", "%.1f%%".format(Locale.US, ride.maxThrottlePct))
                MetricTile("Max Spd", "${ride.maxSpeedKph} km/h")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Eng Temp: max ${ride.maxEngineTempC ?: "—"}°C (avg ${ride.avgEngineTempC?.let { "%.0f°C".format(Locale.US, it) } ?: "—"}) • Intake: ${ride.minIntakeTempC ?: "—"}..${ride.maxIntakeTempC ?: "—"}°C",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFCBD5E1),
                    )
                    Text(
                        text = ride.engineConditionDetails,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                    )
                }
                EngineHealthBadge(ride.engineConditionSeverity, ride.engineConditionHeadline)
            }

            PhotoThumbnailStrip(ride.photoPaths, onViewPhoto)

            if (expanded) {
                HorizontalDivider(color = Color(0xFF23324D))
                val detailRows = listOf(
                    "Odometer (Start -> End)" to "${ride.startOdoKm?.let { "%.1f".format(Locale.US, it) } ?: "—"} -> ${ride.endOdoKm?.let { "%.1f".format(Locale.US, it) } ?: "—"} km",
                    "Fuel Used / Efficiency" to "%.3f L @ %.1f km/L (Rs %.2f/km)".format(Locale.US, ride.estimatedFuelLiters, ride.fuelEfficiencyKmplUsed, ride.costPerKmInr ?: 0.0),
                    "Throttle (Avg / Max)" to "%.1f%% / %.1f%%".format(Locale.US, ride.avgThrottlePct, ride.maxThrottlePct),
                    "Speed (Avg / Max)" to "%.1f / %d km/h".format(Locale.US, ride.avgSpeedKph, ride.maxSpeedKph),
                    "RPM (Avg / Max)" to "${ride.avgRpm} / ${ride.maxRpm}",
                    "Engine Load (Avg / Max)" to "${ride.avgEngineLoad?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.maxEngineLoad ?: "—"}",
                    "Engine Temp (Start/Avg/Max)" to "${ride.startEngineTempC ?: "—"} / ${ride.avgEngineTempC?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.maxEngineTempC ?: "—"}°C (raw ${ride.maxEngineTempRaw ?: "—"})",
                    "Intake Temp (Min/Avg/Max)" to "${ride.minIntakeTempC ?: "—"} / ${ride.avgIntakeTempC?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.maxIntakeTempC ?: "—"}°C (raw ${ride.maxIntakeTempRaw ?: "—"})",
                    "MAP (Min..Max) / Baro" to "${ride.minMapRaw ?: "—"}..${ride.maxMapRaw ?: "—"} / ${ride.baroRaw ?: "—"}",
                    "Inj Time (Avg / Max)" to "${ride.avgInjTimeUs ?: "—"} / ${ride.maxInjTimeUs ?: "—"} us",
                    "Accum Inj Delta / Max Vol" to "${ride.accumInjDelta ?: "—"} / ${ride.maxInjVolume ?: "—"}",
                    "Battery V (Min/Avg/Max)" to "${ride.minBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.avgBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.maxBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"} V",
                    "Fuel Bars / DTE (Start->End)" to "${ride.startFuelBars ?: "—"}->${ride.endFuelBars ?: "—"} bars • ${ride.startDteKm ?: "—"}->${ride.endDteKm ?: "—"} km",
                    "ECU Trip IFE (Avg / Best)" to "${ride.avgIfeKmpl?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.bestIfeKmpl ?: "—"} km/L",
                    "ECU Cluster AFE (Older Avg)" to "${ride.avgAfeKmpl?.let { "%.1f".format(Locale.US, it) } ?: "—"} km/L",
                    "iSS Stops / Duration Delta" to "${ride.issStopCountDelta} stops / ${ride.issDurationDelta} raw",
                    "Eco vs Power Frames" to "${ride.ecoFrames} Eco / ${ride.powerFrames} Power",
                    "Faults (MIL / ISG / Sensor / Svc)" to "MIL=${ride.milBlinkCodes.ifBlank { if (ride.milOnAny) "ON" else "OK" }} • ISG=${ride.isgBlinkCodes.ifBlank { "OK" }} • Fuel=${if (ride.fuelSensorFaultAny) "FAULT" else "OK"} • Svc=${if (ride.serviceDueAny) "DUE" else "OK"}",
                    "Photos Attached / Samples" to "${ride.photoPaths.size} photos • ${ride.sampleCount} samples",
                )
                detailRows.forEach { (k, v) ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(k, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8), modifier = Modifier.weight(1f).padding(end = 8.dp))
                        Text(v, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineHealthBadge(severity: EngineHealthSeverity, label: String) {
    val bg = when (severity) {
        EngineHealthSeverity.OK -> Color(0xFF14532D)
        EngineHealthSeverity.CAUTION -> Color(0xFF78350F)
        EngineHealthSeverity.FAULT -> Color(0xFF7F1D1D)
    }
    val fg = when (severity) {
        EngineHealthSeverity.OK -> Color(0xFF86EFAC)
        EngineHealthSeverity.CAUTION -> Color(0xFFFDE68A)
        EngineHealthSeverity.FAULT -> Color(0xFFFCA5A5)
    }
    Surface(color = bg, shape = RoundedCornerShape(999.dp)) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun FuelFillDialog(
    state: AppUiState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var odoInput by remember {
        mutableStateOf(state.telemetry.odometerKm?.let { "%.1f".format(Locale.US, it) } ?: "")
    }
    var litersInput by remember { mutableStateOf("") }
    var priceInput by remember {
        mutableStateOf("%.2f".format(Locale.US, state.settings.fuelPricePerLiter))
    }
    var isFullTank by remember { mutableStateOf(true) }
    var notesInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val parsedLiters = litersInput.toDoubleOrNull()
    val parsedPrice = priceInput.toDoubleOrNull()
    val computedTotal = if (parsedLiters != null && parsedPrice != null) parsedLiters * parsedPrice else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Fuel Fill-Up") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = odoInput,
                    onValueChange = { odoInput = it },
                    label = { Text("Odometer (km)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = litersInput,
                    onValueChange = { litersInput = it },
                    label = { Text("Fuel Added (Liters)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = { priceInput = it },
                    label = { Text("Petrol Price (Rs/L)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (computedTotal != null) {
                    Text(
                        text = "Total Paid: Rs %.2f".format(Locale.US, computedTotal),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                ToggleRow("Full Tank (for exact full-to-full km/L)", isFullTank) { isFullTank = it }
                OutlinedTextField(
                    value = notesInput,
                    onValueChange = { notesInput = it },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFCA5A5))
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val odo = odoInput.toDoubleOrNull()
                val liters = litersInput.toDoubleOrNull()
                val price = priceInput.toDoubleOrNull()
                if (odo == null || odo <= 0.0 || liters == null || liters <= 0.0 || price == null || price < 0.0) {
                    errorMsg = "Enter valid odometer (>0), liters (>0), and price."
                    return@Button
                }
                RideStateStore.addFuelFill(
                    context,
                    FuelFillEntry(
                        odometerKm = odo,
                        liters = liters,
                        pricePerLiter = price,
                        totalCost = liters * price,
                        isFullTank = isFullTank,
                        fuelBarsBefore = state.detectedRefuelJump?.first,
                        fuelBarsAfter = state.detectedRefuelJump?.second ?: state.telemetry.fuelBars,
                        notes = notesInput.trim(),
                    ),
                )
                onDismiss()
            }) {
                Text("Save Fill-Up")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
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
    onRequestCallPermissions: () -> Unit,
    onRequestSmsPermission: () -> Unit,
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
                        title = "Notification Access (Maps, Music, Calls)",
                        granted = state.notificationAccessEnabled,
                        actionLabel = "Open Settings",
                        onAction = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                    )
                    PermissionRow(
                        title = "Handlebar Call Control & Caller ID",
                        granted = state.callControlPermissionGranted,
                        actionLabel = "Grant",
                        onAction = onRequestCallPermissions,
                    )
                    PermissionRow(
                        title = "Quick Auto-SMS on Call Reject",
                        granted = state.sendSmsPermissionGranted,
                        actionLabel = "Grant",
                        onAction = onRequestSmsPermission,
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
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        PermissionRow(
                            title = "Full-Screen Alerts (Screen-Off Gemini Wake)",
                            granted = state.fullScreenIntentGranted,
                            actionLabel = "Allow",
                            onAction = {
                                val i = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                runCatching { context.startActivity(i) }
                            },
                        )
                    }
                }
            }
        }

        if (state.settings.savedAddress.isNotBlank() && state.connectionState != ConnectionState.CONNECTED) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = state.settings.savedName.ifBlank { "Saved Scooter" },
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${state.settings.savedAddress} • ${state.statusNote}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF94A3B8),
                            )
                        }
                        Button(onClick = {
                            if (!permissionsGranted) {
                                onRequestPermissions()
                            } else {
                                RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW)
                            }
                        }) {
                            Text("Connect Now")
                        }
                    }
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
    var autoSmsInput by remember(state.settings.quickAutoSmsMessage) { mutableStateOf(state.settings.quickAutoSmsMessage) }
    var fuelPriceInput by remember(state.settings.fuelPricePerLiter) {
        mutableStateOf("%.2f".format(Locale.US, state.settings.fuelPricePerLiter))
    }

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
                    ToggleRow("Mirror Music to Cluster (0x60/0x62/0x63)", state.settings.mirrorMusicTextRows) { v ->
                        RideStateStore.updateSettings(context) { it.copy(mirrorMusicTextRows = v) }
                    }
                    ToggleRow("Also Send Album Metadata (0x61)", state.settings.sendExperimentalNativeMedia) { v ->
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
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Call Control, Quick Auto-SMS & Fuel Cost", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                    ToggleRow("Handlebar Call Accept / Reject (0x10[12])", state.settings.handlebarCallControlEnabled) { v ->
                        RideStateStore.updateSettings(context) { it.copy(handlebarCallControlEnabled = v) }
                    }
                    ToggleRow("Quick Auto-SMS on Switch 3 (Reject + SMS)", state.settings.quickAutoSmsEnabled) { v ->
                        RideStateStore.updateSettings(context) { it.copy(quickAutoSmsEnabled = v) }
                    }
                    ToggleRow("Auto-SMS on Missed Call (if unanswered)", state.settings.autoSmsOnMissedCall) { v ->
                        RideStateStore.updateSettings(context) { it.copy(autoSmsOnMissedCall = v) }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = autoSmsInput,
                            onValueChange = { if (it.length <= 140) autoSmsInput = it },
                            label = { Text("Quick Auto-SMS Reply") },
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            RideStateStore.updateSettings(context) { it.copy(quickAutoSmsMessage = autoSmsInput.trim()) }
                        }) {
                            Text("Save")
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = fuelPriceInput,
                            onValueChange = { fuelPriceInput = it },
                            label = { Text("Default Petrol Price (Rs/L)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            fuelPriceInput.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { price ->
                                RideStateStore.updateSettings(context) { it.copy(fuelPricePerLiter = price) }
                            }
                        }) {
                            Text("Save")
                        }
                    }

                    Text(
                        text = "Credits: Handlebar Call Accept/Reject, Quick Auto-SMS, Full-to-Full Fuel Cost/km & Ride Analytics UX inspired by aiyu-ayaan/RideLink (clean-room implementation adapted for JUPITER_U566 with full ECU diagnostics).",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                    )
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

private fun formatMetersLabel(meters: Int): String = if (meters >= 1000) {
    "%.1f km".format(Locale.US, meters / 1000.0)
} else {
    "$meters m"
}
