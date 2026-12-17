package dev.jupiter.xonnect.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.ForkLeft
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RampLeft
import androidx.compose.material.icons.filled.RampRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RoundaboutLeft
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.UTurnRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import dev.jupiter.xonnect.backup.GoogleDriveSyncScheduler
import dev.jupiter.xonnect.ble.ScooterButtonMode
import dev.jupiter.xonnect.ble.ScooterCompanionHelper
import dev.jupiter.xonnect.bridges.RideNotificationListener
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import dev.jupiter.xonnect.calls.CallPhase
import dev.jupiter.xonnect.calls.IncomingCallInfo
import dev.jupiter.xonnect.data.EngineHealthSeverity
import dev.jupiter.xonnect.data.FuelFillEntry
import dev.jupiter.xonnect.data.FuelioSyncManager
import dev.jupiter.xonnect.data.HomeScooterStats
import dev.jupiter.xonnect.data.MaintenanceItemStatus
import dev.jupiter.xonnect.data.MaintenanceReminderScheduler
import dev.jupiter.xonnect.data.ReminderUrgency
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.ManeuverResolver
import dev.jupiter.xonnect.service.RideForegroundService
import dev.jupiter.xonnect.state.AppUiState
import dev.jupiter.xonnect.state.BridgeSettings
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.voice.VoiceAssistantTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AppColors = darkColorScheme(
    primary = CockpitPalette.CyanPrimary,
    onPrimary = Color(0xFF001E2C),
    primaryContainer = CockpitPalette.CyanContainer,
    secondary = CockpitPalette.Emerald,
    onSecondary = Color(0xFF002114),
    secondaryContainer = CockpitPalette.EmeraldContainer,
    tertiary = CockpitPalette.Amber,
    background = CockpitPalette.OledBlack,
    surface = CockpitPalette.CardSurface,
    surfaceVariant = CockpitPalette.TileSurface,
    onBackground = CockpitPalette.TextPrimary,
    onSurface = CockpitPalette.TextPrimary,
)

class MainActivity : ComponentActivity() {
    private val companionHelper = ScooterCompanionHelper(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RideStateStore.loadPrefs(this)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                JupiterXonnectApp(companionHelper = companionHelper)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        RideNotificationListener.requestRebind(this)
        MaintenanceReminderScheduler.evaluateAndSchedule(this)
        GoogleDriveSyncScheduler.syncPeriodicBackup(this, RideStateStore.state.value.settings.driveAutoBackupEnabled)
        RideStateStore.refreshSystemReadiness(this, RideNotificationListener.isAccessEnabled(this))
        tryAutoConnectOnOpen()
    }

    override fun onResume() {
        super.onResume()
        RideStateStore.refreshSystemReadiness(
            context = this,
            notificationAccessEnabled = RideNotificationListener.isAccessEnabled(this),
        )
    }

    override fun onStop() {
        super.onStop()
    }

    private fun tryAutoConnectOnOpen() {
        val hasBlePerms = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasBlePerms || RideStateStore.isManualDisconnectSuppressed()) return
        val cur = RideStateStore.state.value
        if (cur.settings.savedAddress.isBlank()) return
        if (cur.connectionState == ConnectionState.DISCONNECTED ||
            cur.connectionState == ConnectionState.RECONNECTING
        ) {
            RideForegroundService.sendAction(this, RideForegroundService.ACTION_CONNECT_NOW)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JupiterXonnectApp(companionHelper: ScooterCompanionHelper) {
    val context = LocalContext.current
    val state by RideStateStore.state.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) }
    var showBleLogsSubpage by remember { mutableStateOf(false) }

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
        permissionsGranted = requiredPermissions.all {
            result[it] == true || ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        RideStateStore.refreshSystemReadiness(context, RideNotificationListener.isAccessEnabled(context))
        if (permissionsGranted && !RideStateStore.isManualDisconnectSuppressed()) {
            val cur = RideStateStore.state.value
            if (cur.settings.savedAddress.isNotBlank() &&
                (cur.connectionState == ConnectionState.DISCONNECTED || cur.connectionState == ConnectionState.RECONNECTING)
            ) {
                RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW)
            }
        }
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
        if (permissionsGranted && !RideStateStore.isManualDisconnectSuppressed()) {
            val cur = RideStateStore.state.value
            if (cur.settings.savedAddress.isNotBlank() &&
                (cur.connectionState == ConnectionState.DISCONNECTED || cur.connectionState == ConnectionState.RECONNECTING)
            ) {
                RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW)
            }
        }
    }

    val coarseLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        RideStateStore.refreshSystemReadiness(context, RideNotificationListener.isAccessEnabled(context))
        if (granted && RideStateStore.state.value.settings.mirrorWeatherAndCityToCluster) {
            RideForegroundService.sendAction(context, RideForegroundService.ACTION_REFRESH_WEATHER)
        }
    }

    val appScope = rememberCoroutineScope()
    var pendingDriveAction by remember { mutableStateOf<DrivePendingAction?>(null) }

    fun executeDriveWithToken(action: DrivePendingAction, accessToken: String) {
        when (action) {
            DrivePendingAction.BACKUP, DrivePendingAction.ENABLE_AUTO -> {
                RideStateStore.updateSettings(context) { it.copy(driveAutoBackupEnabled = true) }
                GoogleDriveSyncScheduler.syncPeriodicBackup(context, true)
                GoogleDriveSyncScheduler.enqueuePostRideBackup(context, accessToken = accessToken, force = true)
            }
            DrivePendingAction.RESTORE -> {
                RideStateStore.setDriveBackupState(inProgress = true, note = "Downloading latest backup from Google Drive...")
                appScope.launch {
                    val msg = withContext(Dispatchers.IO) {
                        runCatching {
                            val rep = GoogleDriveSyncScheduler.restoreLatestFromDrive(context, accessToken)
                            GoogleDriveSyncScheduler.syncPeriodicBackup(context, true)
                            "Restored ${rep.summaryLine()}"
                        }.getOrElse { "Drive restore failed: ${it.message ?: "unknown"}" }
                    }
                    RideStateStore.setDriveBackupState(inProgress = false, note = msg)
                }
            }
        }
    }

    val driveAuthLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val action = pendingDriveAction ?: DrivePendingAction.BACKUP
        pendingDriveAction = null
        val data = res.data
        if (res.resultCode != android.app.Activity.RESULT_OK || data == null) {
            RideStateStore.setDriveBackupState(inProgress = false, note = "Google Drive sign-in canceled")
            return@rememberLauncherForActivityResult
        }
        try {
            val authResult = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (token.isNullOrBlank()) {
                RideStateStore.setDriveBackupState(inProgress = false, note = "Drive auth returned no access token")
            } else {
                executeDriveWithToken(action, token)
            }
        } catch (api: ApiException) {
            val msg = GoogleDriveSyncScheduler.formatAuthError(api.statusCode, api.message)
            RideStateStore.setDriveBackupState(inProgress = false, note = msg)
            RideStateStore.log("SYS", msg)
        } catch (t: Throwable) {
            RideStateStore.setDriveBackupState(
                inProgress = false,
                note = "Drive sign-in failed: ${t.message ?: "unknown"}",
            )
        }
    }

    fun startDriveAction(action: DrivePendingAction) {
        RideStateStore.setDriveBackupState(inProgress = true, note = "Checking Google Drive authorization...")
        Identity.getAuthorizationClient(context)
            .authorize(GoogleDriveSyncScheduler.buildAuthorizationRequest())
            .addOnSuccessListener { result ->
                val pi = result.pendingIntent
                val token = result.accessToken
                if (result.hasResolution() && pi != null) {
                    pendingDriveAction = action
                    driveAuthLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                } else if (!token.isNullOrBlank()) {
                    executeDriveWithToken(action, token)
                } else {
                    RideStateStore.setDriveBackupState(inProgress = false, note = "Drive auth returned empty result")
                }
            }
            .addOnFailureListener { e ->
                val msg = if (e is ApiException) {
                    GoogleDriveSyncScheduler.formatAuthError(e.statusCode, e.message)
                } else {
                    "Google Drive auth unavailable: ${e.message ?: "error"}"
                }
                RideStateStore.setDriveBackupState(inProgress = false, note = msg)
                RideStateStore.log("SYS", msg)
            }
    }

    fun handleToggleDriveAutoBackup(enabled: Boolean) {
        if (enabled) {
            startDriveAction(DrivePendingAction.ENABLE_AUTO)
        } else {
            RideStateStore.updateSettings(context) { it.copy(driveAutoBackupEnabled = false) }
            GoogleDriveSyncScheduler.syncPeriodicBackup(context, false)
            RideStateStore.setDriveBackupState(inProgress = false, note = "Google Drive auto-backup paused")
        }
    }

    var showFuelDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!permissionsGranted) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    LaunchedEffect(state.connectionState, state.settings.savedAddress) {
        val addr = state.settings.savedAddress
        if (state.connectionState == ConnectionState.CONNECTED && addr.isNotBlank()) {
            companionHelper.associateIfNeeded(addr, forcePrompt = false)
        }
    }

    BackHandler(enabled = selectedTab == 4 && showBleLogsSubpage) {
        showBleLogsSubpage = false
    }

    Scaffold(
        containerColor = CockpitPalette.OledBlack,
        topBar = {
            Column(modifier = Modifier.background(CockpitPalette.OledBlack)) {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("JupiterXonnect", fontWeight = FontWeight.Bold, maxLines = 1)
                            val pillText = when (state.connectionState) {
                                ConnectionState.CONNECTED -> state.linkRssi?.let { "$it dBm • Live" } ?: "Live"
                                ConnectionState.CONNECTING -> "Connecting"
                                ConnectionState.RECONNECTING -> "Reconnecting"
                                ConnectionState.SCANNING -> "Scanning"
                                ConnectionState.DISCONNECTED -> "Offline"
                            }
                            val pillColor = statusColor(state.connectionState)
                            StatusPillBadge(
                                text = pillText,
                                accentColor = pillColor,
                                containerColor = pillColor.copy(alpha = 0.14f),
                                showDot = true,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CockpitPalette.OledBlack),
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
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.padding(end = 6.dp),
                            ) {
                                Text("Connect Now", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (isConn) {
                            OutlinedButton(
                                onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_DISCONNECT) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Text(if (isReconnecting) "Stop" else "Disconnect", style = MaterialTheme.typography.labelSmall)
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
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Text("Reconnect", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    },
                )
                HorizontalDivider(color = CockpitPalette.BorderSubtle)
            }
        },
        bottomBar = {
            Column(modifier = Modifier.background(CockpitPalette.NavSurface)) {
                HorizontalDivider(color = CockpitPalette.BorderSubtle)
                NavigationBar(containerColor = CockpitPalette.NavSurface) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = CockpitPalette.CyanPrimary,
                        selectedTextColor = CockpitPalette.CyanPrimary,
                        indicatorColor = CockpitPalette.CyanContainer,
                        unselectedIconColor = CockpitPalette.TextMuted,
                        unselectedTextColor = CockpitPalette.TextMuted,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                        label = { Text("Home", maxLines = 1) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = null) },
                        label = { Text("Trips", maxLines = 1) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Default.Timeline, contentDescription = null) },
                        label = { Text("Analytics", maxLines = 1) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Default.Build, contentDescription = null) },
                        label = { Text("ECU", maxLines = 1) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = {
                            if (selectedTab == 4) showBleLogsSubpage = false
                            selectedTab = 4
                        },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Settings", maxLines = 1) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> HomeDashboardTab(
                    state = state,
                    permissionsGranted = permissionsGranted,
                    onOpenFuelLog = { showFuelDialog = true },
                    onOpenTrips = { selectedTab = 1 },
                    onOpenAnalytics = { selectedTab = 2 },
                    onOpenSettings = {
                        showBleLogsSubpage = false
                        selectedTab = 4
                    },
                )
                1 -> TripsAndFuelTab(
                    state = state,
                    onOpenFuelLog = { showFuelDialog = true },
                    onBackupToDriveNow = { startDriveAction(DrivePendingAction.BACKUP) },
                    onRestoreFromDrive = { startDriveAction(DrivePendingAction.RESTORE) },
                    onToggleDriveAutoBackup = ::handleToggleDriveAutoBackup,
                )
                2 -> AnalyticsTab(state = state)
                3 -> EcuDiagnosticsTab(state = state)
                4 -> SettingsTab(
                    state = state,
                    permissionsGranted = permissionsGranted,
                    showBleLogsSubpage = showBleLogsSubpage,
                    onShowBleLogsSubpage = { showBleLogsSubpage = it },
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                    onRequestCallPermissions = { callPermissionLauncher.launch(callPermissions) },
                    onRequestSmsPermission = { smsPermissionLauncher.launch(arrayOf(Manifest.permission.SEND_SMS)) },
                    onRequestLocationPermission = { coarseLocationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
                    onRequestCompanionAssociate = { addr ->
                        companionHelper.associateIfNeeded(addr, forcePrompt = true)
                    },
                    onBackupToDriveNow = { startDriveAction(DrivePendingAction.BACKUP) },
                    onRestoreFromDrive = { startDriveAction(DrivePendingAction.RESTORE) },
                    onToggleDriveAutoBackup = ::handleToggleDriveAutoBackup,
                )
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
private fun HomeDashboardTab(
    state: AppUiState,
    permissionsGranted: Boolean,
    onOpenFuelLog: () -> Unit,
    onOpenTrips: () -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var latestRideGraphTarget by remember { mutableStateOf<RideRecord?>(null) }
    val homeStats = remember(
        state.telemetry,
        state.connectionState,
        state.lastTelemetrySnapshot,
        state.rideHistory,
        state.fuelLogs,
        state.fuelSummary,
    ) {
        HomeScooterStats.resolve(
            live = state.telemetry,
            isLiveConnected = state.connectionState == ConnectionState.CONNECTED,
            cachedSnapshot = state.lastTelemetrySnapshot,
            rideHistory = state.rideHistory,
            fuelLogs = state.fuelLogs,
            fuelSummary = state.fuelSummary,
        )
    }
    val call = state.incomingCall
    val nav = state.activeNav
    val music = state.nowPlaying

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!permissionsGranted || !state.notificationAccessEnabled) {
            item {
                CockpitCard(
                    modifier = Modifier.clickable { onOpenSettings() },
                    containerColor = CockpitPalette.AmberContainer,
                    borderColor = CockpitPalette.Amber.copy(alpha = 0.6f),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Setup Incomplete for Live Bridge",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = CockpitPalette.Amber,
                            )
                            Text(
                                text = if (!permissionsGranted) {
                                    "Grant Bluetooth permissions in Settings to connect."
                                } else {
                                    "Enable Notification Access in Settings for Maps & Music mirroring."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFDE68A),
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = CockpitPalette.Amber)
                    }
                }
            }
        }

        if (state.connectionState == ConnectionState.RECONNECTING) {
            item {
                CockpitCard(
                    containerColor = Color(0xFF241A08),
                    borderColor = CockpitPalette.Amber.copy(alpha = 0.6f),
                ) {
                    Text("Reconnect Backoff Active", fontWeight = FontWeight.SemiBold, color = CockpitPalette.Amber)
                    Text(state.statusNote, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFDE68A))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW) },
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("Connect Now") }
                        OutlinedButton(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_DISCONNECT) },
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("Cancel") }
                    }
                }
            }
        }

        // Urgent Active/Ringing Call Banner at top with Caller Photo, Contact Name, Number & Controls
        if (call.phase != CallPhase.IDLE) {
            item {
                ActiveCallBannerCard(call = call, context = context)
            }
        }

        state.detectedRefuelJump?.let { (beforeBars, afterBars) ->
            item {
                CockpitCard(
                    containerColor = CockpitPalette.AmberContainer,
                    borderColor = CockpitPalette.Amber.copy(alpha = 0.65f),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.LocalGasStation, contentDescription = null, tint = CockpitPalette.Amber)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Refuel Detected ($beforeBars -> $afterBars bars)", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Log this fill-up to compute exact full-to-full km/L and Rs/km.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFDE68A),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenFuelLog, shape = RoundedCornerShape(999.dp)) { Text("Log Fill-Up") }
                        OutlinedButton(
                            onClick = { RideStateStore.setDetectedRefuelJump(null) },
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("Dismiss") }
                    }
                }
            }
        }

        // 1. Hero Digital Instrument Cluster Card (Odometer preserved + OLED speed/RPM/Fuel/Battery polish)
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(statusColor(state.connectionState)))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = state.connectedName ?: state.settings.savedName.ifBlank { "2025 Jupiter 125 (U566)" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        homeStats.rideModeLabel?.let { mode ->
                            val mc = if (mode == "PWR") CockpitPalette.Amber else CockpitPalette.Emerald
                            val mb = if (mode == "PWR") CockpitPalette.AmberContainer else CockpitPalette.EmeraldContainer
                            StatusPillBadge(mode, mc, mb)
                        }
                        if (state.telemetry.issActive) {
                            StatusPillBadge("iSS STOP", CockpitPalette.CyanPrimary, CockpitPalette.CyanContainer)
                        }
                        val liveColor = if (homeStats.isLive) CockpitPalette.Emerald else CockpitPalette.CyanPrimary
                        val liveBg = if (homeStats.isLive) CockpitPalette.EmeraldContainer else CockpitPalette.CyanContainer
                        StatusPillBadge(if (homeStats.isLive) "LIVE" else "LAST SYNC", liveColor, liveBg)
                    }
                }

                // Prominent Odometer & Health Banner (kept intact & always retains latest Odo even offline)
                Surface(
                    color = CockpitPalette.TileSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("ODOMETER", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                            Text(
                                text = homeStats.odometerKm?.let { "%.1f km".format(Locale.US, it) } ?: "—",
                                style = tabularMonoStyle(MaterialTheme.typography.headlineSmall, CockpitPalette.TextPrimary, FontWeight.Bold),
                            )
                            val sub = buildList {
                                homeStats.odometerSourceLabel?.let { add(it) }
                                homeStats.lastUpdatedAtMs?.let { add(formatHomeTimestamp(it)) }
                            }.joinToString(" • ")
                            if (sub.isNotBlank()) {
                                Text(sub, style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                            }
                        }
                        EngineHealthBadge(homeStats.healthSeverity, homeStats.healthHeadline)
                    }
                }

                // Speed & 10-Segment RPM Cluster Well
                Surface(
                    color = CockpitPalette.WellSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = homeStats.speedKph?.toString() ?: "—",
                                    fontSize = 36.sp,
                                    style = tabularMonoStyle(MaterialTheme.typography.displaySmall, CockpitPalette.TextPrimary, FontWeight.Bold),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "km/h",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CockpitPalette.CyanPrimary,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("ENGINE RPM", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                                Text(
                                    text = homeStats.engineRpm?.let { "$it RPM" } ?: "—",
                                    style = tabularMonoStyle(MaterialTheme.typography.titleMedium, CockpitPalette.CyanPrimary, FontWeight.Bold),
                                )
                            }
                        }
                        SegmentedRpmBar(homeStats.engineRpm)
                    }
                }

                // Fuel Gauge + Battery Voltage Split Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = CockpitPalette.TileSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                        modifier = Modifier.weight(1.4f),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("FUEL", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                                Text(
                                    text = buildString {
                                        append(homeStats.fuelBars?.let { "$it/6" } ?: "—")
                                        if (homeStats.fuelReserve) append(" RES")
                                        homeStats.distanceToEmptyKm?.let { append(" • DTE ${it}km") }
                                    },
                                    style = tabularMonoStyle(MaterialTheme.typography.labelSmall),
                                )
                            }
                            SegmentedFuelBar(homeStats.fuelBars, homeStats.fuelReserve, maxBars = 6)
                        }
                    }

                    Surface(
                        color = CockpitPalette.TileSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("BATTERY", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                                Text(
                                    text = homeStats.batteryVoltage?.let { "%.1f V".format(Locale.US, it) } ?: "—",
                                    style = tabularMonoStyle(
                                        MaterialTheme.typography.labelLarge,
                                        if ((homeStats.batteryVoltage ?: 12.6) >= 12.2) CockpitPalette.Emerald else CockpitPalette.Amber,
                                        FontWeight.Bold,
                                    ),
                                )
                            }
                            Icon(
                                Icons.Default.BatteryChargingFull,
                                contentDescription = null,
                                tint = CockpitPalette.Emerald,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CockpitMetricTile(
                        label = "Trip F",
                        value = homeStats.tripFKm?.let { "%.1f km".format(Locale.US, it) } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                    CockpitMetricTile(
                        label = "Trip IFE",
                        value = homeStats.latestRideIfeKmpl?.let { "%.1f km/L".format(Locale.US, it) } ?: "—",
                        modifier = Modifier.weight(1f),
                        valueColor = CockpitPalette.Emerald,
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CockpitMetricTile(
                        label = "Cluster AFE",
                        value = homeStats.clusterAfeKmpl?.let { "$it km/L" } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                    CockpitMetricTile(
                        label = "Engine Temp",
                        value = homeStats.engineTempC?.let { "$it°C" } ?: "—",
                        modifier = Modifier.weight(1f),
                        valueColor = if ((homeStats.engineTempC ?: 0) >= 115) CockpitPalette.Amber else CockpitPalette.TextPrimary,
                    )
                }

                if (homeStats.intakeAirTempC != null || homeStats.issCount != null || (state.activeRideSummary?.issStopCountDelta ?: 0) > 0) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitMetricTile(
                            label = "Intake Temp",
                            value = homeStats.intakeAirTempC?.let { "$it°C" } ?: "—",
                            modifier = Modifier.weight(1f),
                        )
                        CockpitMetricTile(
                            label = "iSS Stops",
                            value = (state.activeRideSummary?.issStopCountDelta?.takeIf { it > 0 } ?: homeStats.issCount)?.let { "$it stops" } ?: "—",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 1b. Quick Actions Strip (Find Scooter, Fill-Up, ECU Card, Analytics)
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val findActive = state.settings.findMyScooter
                FilterChip(
                    selected = findActive,
                    onClick = {
                        RideStateStore.updateSettings(context) { it.copy(findMyScooter = !findActive) }
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (findActive) CockpitPalette.Amber else CockpitPalette.CyanPrimary,
                        )
                    },
                    label = { Text(if (findActive) "Buzzing..." else "Find Scooter", style = MaterialTheme.typography.labelSmall) },
                )
                FilterChip(
                    selected = false,
                    onClick = onOpenFuelLog,
                    leadingIcon = {
                        Icon(Icons.Default.LocalGasStation, contentDescription = null, modifier = Modifier.size(16.dp), tint = CockpitPalette.Emerald)
                    },
                    label = { Text("+ Fill-Up", style = MaterialTheme.typography.labelSmall) },
                )
                FilterChip(
                    selected = false,
                    onClick = {
                        val scooterName = state.connectedName ?: state.settings.savedName.ifBlank { "2025 Jupiter 125" }
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                RideSnapshotExporter.saveSnapshot(context, state.telemetry, scooterName)
                            }
                            if (saved != null) {
                                RideSnapshotExporter.shareSnapshot(context, saved.second)
                            }
                        }
                    },
                    leadingIcon = {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp), tint = CockpitPalette.CyanPrimary)
                    },
                    label = { Text("ECU Card", style = MaterialTheme.typography.labelSmall) },
                )
                FilterChip(
                    selected = false,
                    onClick = onOpenTrips,
                    leadingIcon = {
                        Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = null, modifier = Modifier.size(16.dp), tint = CockpitPalette.TextMuted)
                    },
                    label = { Text("Trips (${homeStats.totalRides})", style = MaterialTheme.typography.labelSmall) },
                )
                FilterChip(
                    selected = false,
                    onClick = onOpenAnalytics,
                    leadingIcon = {
                        Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(16.dp), tint = CockpitPalette.TextMuted)
                    },
                    label = { Text("Analytics", style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        // 2. Active Ride Telemetry OR Scooter Stats & Latest Ride Card
        state.activeRideSummary?.let { ride ->
            item {
                CockpitCard(borderColor = CockpitPalette.CyanPrimary.copy(alpha = 0.5f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Active Ride Telemetry & Cost", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        EngineHealthBadge(ride.engineConditionSeverity, ride.engineConditionHeadline)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitMetricTile("Distance", "%.2f km".format(Locale.US, ride.distanceKm), Modifier.weight(1f), CockpitPalette.CyanPrimary)
                        CockpitMetricTile("Est. Cost", "Rs %.2f".format(Locale.US, ride.estimatedCostInr), Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitMetricTile("Max Throttle", "%.1f%%".format(Locale.US, ride.maxThrottlePct), Modifier.weight(1f), CockpitPalette.Amber)
                        CockpitMetricTile("Engine Temp", "${ride.maxEngineTempC ?: "—"}°C", Modifier.weight(1f))
                    }
                    Text(
                        text = "Saving to history (${ride.sampleCount} samples • ${"%.1f".format(Locale.US, ride.fuelEfficiencyKmplUsed)} km/L @ Rs ${"%.2f".format(Locale.US, ride.fuelPricePerLiter)}/L)",
                        style = MaterialTheme.typography.labelSmall,
                        color = CockpitPalette.TextMuted,
                    )
                }
            }
        }

        if (homeStats.totalRides > 0 || homeStats.latestFuel != null) {
            item {
                CockpitCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Timeline, contentDescription = null, tint = CockpitPalette.CyanPrimary)
                            Text("Scooter Stats & Latest Ride", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        StatusPillBadge("${homeStats.totalRides} rides", CockpitPalette.CyanPrimary, CockpitPalette.CyanContainer)
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitMetricTile("Logged Distance", "%.1f km".format(Locale.US, homeStats.totalLoggedDistanceKm), Modifier.weight(1f), CockpitPalette.CyanPrimary)
                        CockpitMetricTile("Est. Fuel Spend", "Rs %.2f".format(Locale.US, homeStats.totalEstimatedCostInr), Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitMetricTile(
                            "Tank Avg Mileage",
                            homeStats.realMileageKmpl?.let { "%.1f km/L".format(Locale.US, it) } ?: "—",
                            Modifier.weight(1f),
                            CockpitPalette.Emerald,
                        )
                        CockpitMetricTile(
                            "Last Fill-Up",
                            homeStats.latestFuel?.let { "%.2f L".format(Locale.US, it.liters) } ?: "—",
                            Modifier.weight(1f),
                        )
                    }

                    val lastRide = homeStats.latestRide
                    if (lastRide != null && state.activeRideSummary == null) {
                        HorizontalDivider(color = CockpitPalette.BorderSubtle)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Latest Ride: ${lastRide.title}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = CockpitPalette.CyanPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            if (lastRide.csvLogPath.isNotBlank() || lastRide.sampleCount > 0) {
                                OutlinedButton(
                                    onClick = { latestRideGraphTarget = lastRide },
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(13.dp), tint = CockpitPalette.CyanPrimary)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Graphs", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.CyanPrimary)
                                }
                            }
                        }
                        val mileageDisplay = lastRide.avgIfeKmpl?.let { "%.1f km/L".format(Locale.US, it) }
                            ?: lastRide.avgAfeKmpl?.let { "%.1f km/L".format(Locale.US, it) }
                            ?: "%.1f km/L".format(Locale.US, lastRide.fuelEfficiencyKmplUsed)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CockpitMetricTile("Ride Distance", "%.2f km".format(Locale.US, lastRide.distanceKm), Modifier.weight(1f), CockpitPalette.CyanPrimary)
                            CockpitMetricTile("Ride Cost", "Rs %.2f".format(Locale.US, lastRide.estimatedCostInr), Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CockpitMetricTile("Mileage", mileageDisplay, Modifier.weight(1f), CockpitPalette.Emerald)
                            CockpitMetricTile("Top Speed", if (lastRide.maxSpeedKph > 0) "${lastRide.maxSpeedKph} km/h" else "—", Modifier.weight(1f))
                        }
                    }

                    val maintOverview = remember(
                        state.settings.lastServiceOdoKm,
                        state.settings.serviceIntervalKm,
                        state.settings.nextServiceDate,
                        state.settings.insuranceExpiry,
                        state.settings.pucExpiry,
                        homeStats.odometerKm,
                        state.telemetry.serviceReminderDue,
                    ) {
                        MaintenanceReminderScheduler.computeOverview(
                            settings = state.settings,
                            currentOdoKm = homeStats.odometerKm,
                            ecuServiceDue = state.telemetry.serviceReminderDue,
                        )
                    }
                    val homeMaintParts = buildList {
                        add(maintOverview.serviceKmStatus)
                        maintOverview.serviceDateStatus?.let { add(it) }
                        if (state.settings.insuranceExpiry.isNotBlank()) add(maintOverview.insuranceStatus)
                        if (state.settings.pucExpiry.isNotBlank()) add(maintOverview.pucStatus)
                    }
                    if (homeMaintParts.isNotEmpty()) {
                        HorizontalDivider(color = CockpitPalette.BorderSubtle)
                        Column(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenTrips() },
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            homeMaintParts.forEach { itemStatus ->
                                val itemColor = when (itemStatus.urgency) {
                                    ReminderUrgency.OVERDUE -> CockpitPalette.Coral
                                    ReminderUrgency.DUE_SOON -> CockpitPalette.Amber
                                    ReminderUrgency.NORMAL -> CockpitPalette.TextMuted
                                }
                                Text(
                                    text = "${itemStatus.title}: ${itemStatus.subtitle}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = itemColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        // =========================================================================
        // SECTION 1 (INDEPENDENT): NAVIGATION HUD BRIDGE
        // =========================================================================
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Directions, contentDescription = null, tint = CockpitPalette.Emerald)
                        Column {
                            Text("1. Navigation HUD", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (nav != null) {
                                    "${nav.sourcePackage.substringAfterLast('.').uppercase()} • ${nav.maneuverSource.ifBlank { "live" }}"
                                } else {
                                    "Google Maps • Waze • OsmAnd (1.5s Watchdog)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = CockpitPalette.TextMuted,
                            )
                        }
                    }
                    StatusPillBadge(
                        text = when {
                            nav?.isRerouting == true -> "REROUTING"
                            nav != null -> "ACTIVE"
                            else -> "STANDBY"
                        },
                        accentColor = if (nav != null) CockpitPalette.Emerald else CockpitPalette.TextMuted,
                        containerColor = if (nav != null) CockpitPalette.EmeraldContainer else CockpitPalette.TileSurface,
                    )
                }

                if (nav != null) {
                    val arrivalClock = remember(nav.etaMinutes, nav.updatedAtMs) {
                        if (nav.etaMinutes > 0) {
                            SimpleDateFormat("HH:mm", Locale.US).format(Date(nav.updatedAtMs + nav.etaMinutes * 60_000L))
                        } else {
                            "—"
                        }
                    }
                    Surface(
                        color = CockpitPalette.WellSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CockpitPalette.CyanPrimary.copy(alpha = 0.4f)),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    modifier = Modifier.size(52.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = CockpitPalette.EmeraldContainer,
                                    border = BorderStroke(1.dp, CockpitPalette.Emerald.copy(alpha = 0.65f)),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = maneuverIconFor(nav.pictogramId),
                                            contentDescription = ManeuverResolver.labelFor(nav.pictogramId),
                                            tint = CockpitPalette.Emerald,
                                            modifier = Modifier.size(30.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (nav.isRerouting) {
                                            "Rerouting..."
                                        } else {
                                            "${ManeuverResolver.labelFor(nav.pictogramId)} • in ${formatMetersLabel(nav.distanceToTurnMeters)}"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = CockpitPalette.CyanPrimary,
                                    )
                                    val routeLine = listOfNotNull(
                                        nav.instructionText.takeIf { it.isNotBlank() },
                                        nav.streetText.takeIf { it.isNotBlank() && it != nav.instructionText },
                                    ).joinToString(" • ")
                                    if (routeLine.isNotBlank()) {
                                        Text(routeLine, style = MaterialTheme.typography.bodySmall, color = CockpitPalette.TextPrimary)
                                    }
                                    if (nav.thenHint.isNotBlank()) {
                                        Text("Then: ${nav.thenHint}", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.Amber)
                                    }
                                }
                            }

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CockpitMetricTile("Next Turn", formatMetersLabel(nav.distanceToTurnMeters), Modifier.weight(1f), CockpitPalette.CyanPrimary)
                                CockpitMetricTile(
                                    "Total Distance",
                                    if (nav.remainingMeters > 0) formatMetersLabel(nav.remainingMeters) else "—",
                                    Modifier.weight(1f),
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CockpitMetricTile(
                                    "Time Left",
                                    if (nav.etaMinutes > 0) "${nav.etaMinutes} min" else "—",
                                    Modifier.weight(1f),
                                    CockpitPalette.Emerald,
                                )
                                CockpitMetricTile("ETA", arrivalClock, Modifier.weight(1f), CockpitPalette.Emerald)
                            }

                            Surface(
                                color = CockpitPalette.OledBlack,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "0x5B 0x4F: [${JupiterTextSanitizer.sanitize(nav.clusterLine, 17)}] • 0x5A 0x4E: Picto #${nav.pictogramId}",
                                    style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.Emerald),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_SEND_TEST_NAV) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Send Turn", maxLines = 1) }
                        TextButton(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_CLEAR_NAV) },
                        ) { Text("Clear Nav") }
                    }
                } else {
                    Text(
                        text = "Start a route in Google Maps, Waze, or OsmAnd to mirror turn arrows (from notification icon + text), next turn distance, total remaining distance, and ETA.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CockpitPalette.TextMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_SEND_TEST_NAV) },
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("Test Nav HUD") }
                        if (!state.notificationAccessEnabled) {
                            OutlinedButton(
                                onClick = onOpenSettings,
                                shape = RoundedCornerShape(999.dp),
                            ) { Text("Enable Listener") }
                        }
                    }
                }
            }
        }

        // =========================================================================
        // SECTION 2 (INDEPENDENT): CALLING, CALLER ID & PROFILE PHOTO BRIDGE
        // =========================================================================
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = CockpitPalette.CyanPrimary)
                        Column {
                            Text("2. Calling & Caller ID", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Phone + WhatsApp • Profile Photo • 0x5B 0x43",
                                style = MaterialTheme.typography.labelSmall,
                                color = CockpitPalette.TextMuted,
                            )
                        }
                    }
                    StatusPillBadge(
                        text = when {
                            call.phase == CallPhase.RINGING -> "RINGING"
                            call.phase == CallPhase.ACTIVE -> "ON CALL"
                            state.callControlPermissionGranted -> "READY"
                            else -> "SETUP"
                        },
                        accentColor = when {
                            call.phase != CallPhase.IDLE -> CockpitPalette.Emerald
                            state.callControlPermissionGranted -> CockpitPalette.CyanPrimary
                            else -> CockpitPalette.Amber
                        },
                        containerColor = if (call.phase != CallPhase.IDLE) CockpitPalette.EmeraldContainer else CockpitPalette.TileSurface,
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CockpitMetricTile(
                        label = "Caller ID & Photo",
                        value = if (state.callControlPermissionGranted) "Enabled" else "Missing Perms",
                        modifier = Modifier.weight(1f),
                        valueColor = if (state.callControlPermissionGranted) CockpitPalette.Emerald else CockpitPalette.Amber,
                    )
                    CockpitMetricTile(
                        label = "Quick Auto-SMS",
                        value = if (state.settings.quickAutoSmsEnabled && state.sendSmsPermissionGranted) "Armed" else if (state.settings.quickAutoSmsEnabled) "No SMS Perm" else "Off",
                        modifier = Modifier.weight(1f),
                        valueColor = if (state.settings.quickAutoSmsEnabled && state.sendSmsPermissionGranted) CockpitPalette.Emerald else CockpitPalette.TextMuted,
                    )
                }

                Text(
                    text = "Handlebar during call: Accept (1) / Decline (2) / Decline+SMS (3) • Voice Switch (4) picks up or ends call.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )

                call.lastAutoSmsText?.let { sms ->
                    Text(
                        text = "Last Auto-SMS -> ${call.lastAutoSmsNumber ?: ""}: \"$sms\"",
                        style = MaterialTheme.typography.labelSmall,
                        color = CockpitPalette.Amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_SIMULATE_CALL) },
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("Test Incoming Call") }
                    OutlinedButton(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("Call Permissions") }
                }
            }
        }

        // =========================================================================
        // SECTION 3 (INDEPENDENT): VOICE ASSISTANT & HANDLEBAR SWITCH
        // =========================================================================
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = CockpitPalette.Amber)
                        Column {
                            Text("3. Voice Assistant & Switch", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = state.lastGestureLabel?.let { "Last: $it" }
                                    ?: "Handlebar switch (0x10[12]=4) -> Gemini / Assistant",
                                style = MaterialTheme.typography.labelSmall,
                                color = CockpitPalette.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Switch(
                        checked = state.settings.voiceAssistToGoogleAssistant,
                        onCheckedChange = { enabled ->
                            RideStateStore.updateSettings(context) { it.copy(voiceAssistToGoogleAssistant = enabled) }
                        },
                    )
                }

                if (!state.overlayPermissionGranted) {
                    Surface(
                        color = CockpitPalette.AmberContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CockpitPalette.Amber.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenSettings() },
                    ) {
                        Text(
                            text = "Tap to grant 'Appear on Top' in Settings so the handlebar button opens Gemini over Google Maps.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFDE68A),
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                Text("Assistant App Target", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                PillSegmentedSelector(
                    options = VoiceAssistantTarget.entries,
                    selected = state.settings.voiceAssistantTarget,
                    labelOf = {
                        when (it) {
                            VoiceAssistantTarget.AUTO -> "Auto"
                            VoiceAssistantTarget.GEMINI_APP -> "Gemini"
                            VoiceAssistantTarget.GOOGLE_ASSISTANT -> "Google"
                            VoiceAssistantTarget.SYSTEM_COMMAND -> "System"
                        }
                    },
                    onSelect = { target ->
                        RideStateStore.updateSettings(context) { it.copy(voiceAssistantTarget = target) }
                    },
                )

                Text("Handlebar Voice Switch Mode", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                PillSegmentedSelector(
                    options = ScooterButtonMode.entries,
                    selected = state.settings.scooterButtonMode,
                    labelOf = { it.label },
                    onSelect = { mode ->
                        RideStateStore.updateSettings(context) { it.copy(scooterButtonMode = mode) }
                    },
                )
                Text(
                    text = state.settings.scooterButtonMode.legend,
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.CyanPrimary,
                )
                if (state.settings.scooterButtonMode == ScooterButtonMode.MUSIC_PRIMARY) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("1x Play/Pause", "2x Next", "3x Prev", "Hold Gemini").forEach { tag ->
                            Surface(
                                color = CockpitPalette.TileSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CockpitPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = "Calls always stay isolated on priority 1. Multi-tap waits 1.2s after release; Hold needs ~2.4s sustained 0x10[12]=4.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_TRIGGER_ASSISTANT) },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test Gemini / Voice")
                    }
                }
            }
        }

        // 4. Now Playing & Audio Controls (Album Art, Track/Album/App Source, Animated mm:ss, Nav/Call-Safe Cluster Mirror)
        item {
            var nowTickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(music?.title, music?.isPlaying, music?.positionUpdatedAtMs) {
                nowTickMs = System.currentTimeMillis()
                while (music != null && music.isPlaying) {
                    delay(1_000L)
                    nowTickMs = System.currentTimeMillis()
                }
            }
            val albumBitmap = remember(music?.artBytes) {
                music?.artBytes?.let { bytes ->
                    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                }
            }
            val appSourceName = remember(music?.sourcePackage) {
                music?.formattedAppLabel(context) ?: ""
            }
            val clusterSuppressedByNav = state.settings.mirrorNavigation && nav != null
            val clusterSuppressedByCall = state.incomingCall.phase != CallPhase.IDLE
            val livePosMs = if (music != null) {
                val elapsedExtra = if (music.isPlaying) {
                    ((nowTickMs - music.positionUpdatedAtMs).coerceAtLeast(0L) * music.playbackSpeed).toLong()
                } else 0L
                val raw = music.positionMs + elapsedExtra
                if (music.durationMs > 0L) raw.coerceIn(0L, music.durationMs) else raw.coerceAtLeast(0L)
            } else 0L

            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = CockpitPalette.CyanPrimary)
                        Text("4. Now Playing & Audio", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    StatusPillBadge(
                        text = when {
                            music == null -> "IDLE"
                            music.isPlaying -> "PLAYING"
                            else -> "PAUSED"
                        },
                        accentColor = if (music?.isPlaying == true) CockpitPalette.Emerald else CockpitPalette.TextMuted,
                        containerColor = if (music?.isPlaying == true) CockpitPalette.EmeraldContainer else CockpitPalette.TileSurface,
                        showDot = music?.isPlaying == true,
                    )
                }

                // Rich Phone Player Card (Album Art, Track Name, Artist, Album/Track Source, App Source, Live mm:ss Bar)
                Surface(
                    color = CockpitPalette.TileSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = CockpitPalette.OledBlack,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                                modifier = Modifier.size(60.dp),
                            ) {
                                if (albumBitmap != null) {
                                    Image(
                                        bitmap = albumBitmap,
                                        contentDescription = "Album art",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
                                    )
                                } else {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = CockpitPalette.CyanPrimary, modifier = Modifier.size(26.dp))
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                if (music != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = music.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Surface(
                                            color = CockpitPalette.CyanContainer,
                                            shape = RoundedCornerShape(999.dp),
                                        ) {
                                            Text(
                                                text = appSourceName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CockpitPalette.CyanPrimary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = music.artist.ifBlank { "Unknown Artist" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CockpitPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (music.album.isNotBlank()) "Album: ${music.album}" else "Track Source: $appSourceName",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CockpitPalette.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                } else {
                                    Text(
                                        text = if (state.notificationAccessEnabled) "No active track" else "Grant Notification Access",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CockpitPalette.TextMuted,
                                    )
                                    Text(
                                        text = "Start playing music in Apple Music, Spotify, or YT Music to see track details here.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CockpitPalette.TextMuted,
                                    )
                                }
                            }
                        }

                        if (music != null) {
                            if (music.durationMs > 0L) {
                                val fraction = (livePosMs.toFloat() / music.durationMs.toFloat()).coerceIn(0f, 1f)
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                                    color = CockpitPalette.CyanPrimary,
                                    trackColor = CockpitPalette.OledBlack,
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(formatMediaDuration(livePosMs), style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.CyanPrimary))
                                    Text(formatMediaDuration(music.durationMs), style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextMuted))
                                }
                            } else {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = if (livePosMs > 0L) "Elapsed: ${formatMediaDuration(livePosMs)}" else "Playback active",
                                        style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.CyanPrimary),
                                    )
                                    Text("Duration n/a", style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextMuted))
                                }
                            }
                        }
                    }
                }

                // Scooter Cluster Telemetry Preview
                Surface(
                    color = CockpitPalette.OledBlack,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val row1 = JupiterTextSanitizer.sanitize(music?.title.orEmpty(), maxBytes = 16).ifBlank { "—" }
                        val row2Raw = if (music != null && state.settings.appendAppSourceToClusterMusic) {
                            listOf(music.artist, appSourceName).filter { it.isNotBlank() }.joinToString(" ")
                        } else {
                            music?.artist.orEmpty()
                        }
                        val row2 = JupiterTextSanitizer.sanitize(row2Raw, maxBytes = 16).ifBlank { "—" }
                        val rowAlbum = JupiterTextSanitizer.sanitize(music?.album.orEmpty(), maxBytes = 16)
                        val stateText = when {
                            clusterSuppressedByCall -> "HELD (CALL ACTIVE)"
                            clusterSuppressedByNav -> "HELD (NAV ACTIVE)"
                            !state.settings.mirrorMusicTextRows || music == null -> "0x04 Stopped"
                            music.isPlaying -> "0x00 Playing"
                            else -> "0x01 Paused"
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SCOOTER CLUSTER FEED (BLE)", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.CyanPrimary)
                            Text(
                                text = stateText,
                                style = tabularMonoStyle(
                                    MaterialTheme.typography.labelSmall,
                                    if (clusterSuppressedByCall || clusterSuppressedByNav) CockpitPalette.Amber else CockpitPalette.Emerald,
                                ),
                            )
                        }
                        Text(
                            text = "0x62 Track: [$row1]   0x63 Artist: [$row2]",
                            style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextPrimary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.settings.sendExperimentalNativeMedia && rowAlbum.isNotBlank()) {
                            Text(
                                text = "0x61 Album: [$rowAlbum]",
                                style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextMuted),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (state.settings.sendTrackTimeIn0x60 && music != null && music.durationMs > 0L) {
                            Text(
                                text = "0x60 U577 Time: ${formatMediaDuration(livePosMs)} / ${formatMediaDuration(music.durationMs)}",
                                style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.CyanPrimary),
                            )
                        }
                        Text(
                            text = "Cluster renders text + play state only (Jupiter 125 BLE has no album-art/image opcode; animated progress shows here in app).",
                            style = MaterialTheme.typography.labelSmall,
                            color = CockpitPalette.TextMuted,
                        )
                    }
                }

                // Intuitive Large Pill Transport Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { RideForegroundService.sendMediaCommand(context, ClusterMediaCommand.PREVIOUS) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous track")
                        Spacer(Modifier.width(4.dp))
                        Text("Prev", maxLines = 1)
                    }
                    Button(
                        onClick = { RideForegroundService.sendMediaCommand(context, ClusterMediaCommand.TOGGLE) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1.25f),
                    ) {
                        Icon(
                            imageVector = if (music?.isPlaying == true) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play or Pause",
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (music?.isPlaying == true) "Pause" else "Play", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { RideForegroundService.sendMediaCommand(context, ClusterMediaCommand.NEXT) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Next", maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.SkipNext, contentDescription = "Next track")
                    }
                }
            }
        }
    }

    latestRideGraphTarget?.let { target ->
        RideGraphsDialog(ride = target, onDismiss = { latestRideGraphTarget = null })
    }
}

private enum class DrivePendingAction {
    BACKUP,
    RESTORE,
    ENABLE_AUTO,
}

private enum class RideHistoryFilter(val label: String) {
    ALL("All"),
    STARRED("Starred"),
    ALERTS("Alerts"),
    ISS("iSS Stops"),
}

@Composable
private fun TripsAndFuelTab(
    state: AppUiState,
    onOpenFuelLog: () -> Unit,
    onBackupToDriveNow: () -> Unit,
    onRestoreFromDrive: () -> Unit,
    onToggleDriveAutoBackup: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fuelStats = state.fuelSummary
    var expandedRideId by remember { mutableStateOf<Long?>(null) }
    var renameTarget by remember { mutableStateOf<RideRecord?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteRideTarget by remember { mutableStateOf<RideRecord?>(null) }
    var deleteFuelTarget by remember { mutableStateOf<FuelFillEntry?>(null) }
    var syncStatusNote by remember { mutableStateOf<String?>(null) }
    var photoTargetRideId by remember { mutableStateOf<Long?>(null) }
    var photoTargetFuelId by remember { mutableStateOf<Long?>(null) }
    var previewPhotoPath by remember { mutableStateOf<String?>(null) }
    var graphTargetRide by remember { mutableStateOf<RideRecord?>(null) }
    var showAllFuelLogs by remember { mutableStateOf(false) }
    var rideSearchQuery by remember { mutableStateOf("") }
    var rideFilter by remember { mutableStateOf(RideHistoryFilter.ALL) }
    var showServiceDialog by remember { mutableStateOf(false) }
    var syncExpanded by remember(state.settings.fuelioFolderUri, state.settings.fuelioCsvUri) {
        mutableStateOf(state.settings.fuelioFolderUri.isBlank() && state.settings.fuelioCsvUri.isBlank())
    }
    val currentOdoKm = remember(state.telemetry.odometerKm, state.lastTelemetrySnapshot, state.rideHistory, state.fuelLogs) {
        HomeScooterStats.resolve(
            live = state.telemetry,
            isLiveConnected = state.connectionState == ConnectionState.CONNECTED,
            cachedSnapshot = state.lastTelemetrySnapshot,
            rideHistory = state.rideHistory,
            fuelLogs = state.fuelLogs,
            fuelSummary = state.fuelSummary,
        ).odometerKm
    }
    val filteredRides = remember(state.rideHistory, rideSearchQuery, rideFilter) {
        val q = rideSearchQuery.trim()
        state.rideHistory.filter { ride ->
            val matchesFilter = when (rideFilter) {
                RideHistoryFilter.ALL -> true
                RideHistoryFilter.STARRED -> ride.starred
                RideHistoryFilter.ALERTS -> ride.engineConditionSeverity != EngineHealthSeverity.OK
                RideHistoryFilter.ISS -> ride.issStopCountDelta > 0
            }
            val matchesQuery = q.isBlank() ||
                ride.title.contains(q, ignoreCase = true) ||
                ride.engineConditionDetails.contains(q, ignoreCase = true) ||
                ride.engineConditionHeadline.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val fuelioFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            RideStateStore.updateSettings(context) { it.copy(fuelioFolderUri = treeUri.toString()) }
            syncStatusNote = "Syncing Jupiter Fuelio CSV logs..."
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
                context.contentResolver.takePersistableUriPermission(csvUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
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

    val fuelioMultiFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            syncStatusNote = "Importing ${uris.size} Drive/local file(s)..."
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val rep = FuelioSyncManager.importFromMultipleUris(context, uris)
                        RideStateStore.recordFuelioSyncReport(context, rep)
                        rep.summaryLine()
                    }.getOrElse { "Multi-file import failed: ${it.message}" }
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
        // Collapsible Fuelio & Google Drive Sync Card
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { syncExpanded = !syncExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = if (state.settings.fuelioFolderUri.isNotBlank() ||
                                state.settings.fuelioCsvUri.isNotBlank() ||
                                state.settings.driveAutoBackupEnabled
                            ) {
                                Icons.Default.CloudDone
                            } else {
                                Icons.Default.CloudSync
                            },
                            contentDescription = null,
                            tint = if (state.settings.driveAutoBackupEnabled) CockpitPalette.Emerald else CockpitPalette.CyanPrimary,
                        )
                        Column {
                            Text("Fuelio & Drive Sync", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            val note = syncStatusNote
                                ?: state.driveBackupNote.takeIf { it.isNotBlank() }
                                ?: state.settings.lastDriveBackupSummary.takeIf { it.isNotBlank() }
                                ?: state.settings.lastFuelioSyncSummary.takeIf { it.isNotBlank() }
                                ?: "Auto-backup to Drive, folder, CSV, or ZIP"
                            Text(note, style = MaterialTheme.typography.labelSmall, color = CockpitPalette.Emerald, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Icon(
                        imageVector = if (syncExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = CockpitPalette.TextMuted,
                    )
                }

                if (syncExpanded) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { fuelioFolderLauncher.launch(null) }, shape = RoundedCornerShape(999.dp), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Folder")
                        }
                        OutlinedButton(
                            onClick = { fuelioCsvLauncher.launch(arrayOf("text/*", "application/csv", "text/csv", "*/*")) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Import CSV") }
                        OutlinedButton(
                            onClick = { fuelioMultiFileLauncher.launch(arrayOf("text/*", "application/csv", "text/csv", "*/*")) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Pick CSVs") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                exportZipLauncher.launch("jupiter_fuelio_backup_$stamp.zip")
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Backup .zip") }
                        OutlinedButton(
                            onClick = { restoreZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Restore .zip") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                exportFuelioCsvLauncher.launch("vehicle-1-sync-$stamp.csv")
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Export CSV") }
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
                                            else -> "No local /Fuelio CSV found; use Sync Folder or Import CSV."
                                        }
                                    }
                                    syncStatusNote = msg
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Scan Logs") }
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
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Re-sync Linked Fuelio")
                        }
                    }
                    HorizontalDivider(color = CockpitPalette.BorderSubtle)
                    GoogleDriveBackupSection(
                        state = state,
                        onBackupToDriveNow = onBackupToDriveNow,
                        onRestoreFromDrive = onRestoreFromDrive,
                        onToggleDriveAutoBackup = onToggleDriveAutoBackup,
                    )
                }
            }
        }

        // Service & Maintenance Countdown Card
        item {
            ServiceCountdownCard(
                currentOdoKm = currentOdoKm,
                settings = state.settings,
                ecuServiceDue = state.telemetry.serviceReminderDue,
                onMarkServiced = {
                    val stampOdo = currentOdoKm ?: return@ServiceCountdownCard
                    RideStateStore.updateSettings(context) { it.copy(lastServiceOdoKm = stampOdo) }
                    MaintenanceReminderScheduler.evaluateAndSchedule(context, overrideOdoKm = stampOdo)
                    syncStatusNote = "Marked serviced at %.1f km".format(Locale.US, stampOdo)
                },
                onConfigure = { showServiceDialog = true },
            )
        }

        // Full-to-Full Fuel Economy & Fill-Up Card
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocalGasStation, contentDescription = null, tint = CockpitPalette.Emerald)
                        Spacer(Modifier.width(8.dp))
                        Text("Full-to-Full Fuel & Cost/km", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Button(onClick = onOpenFuelLog, shape = RoundedCornerShape(999.dp)) { Text("+ Fill-Up") }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CockpitMetricTile(
                        label = "Tank Avg Mileage",
                        value = (fuelStats.latestFullToFullKmpl ?: fuelStats.averageFullToFullKmpl)?.let { "%.1f km/L".format(Locale.US, it) } ?: "Need 2 Fills",
                        modifier = Modifier.weight(1f),
                        valueColor = CockpitPalette.Emerald,
                    )
                    CockpitMetricTile(
                        label = "Petrol Rate",
                        value = "Rs %.2f/L".format(Locale.US, fuelStats.latestPricePerLiter ?: state.settings.fuelPricePerLiter),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CockpitMetricTile(
                        label = "Cost / km",
                        value = fuelStats.overallCostPerKm?.let { "Rs %.2f/km".format(Locale.US, it) } ?: "—",
                        modifier = Modifier.weight(1f),
                        valueColor = CockpitPalette.CyanPrimary,
                    )
                    CockpitMetricTile(
                        label = "Total Spent",
                        value = "Rs %.2f".format(Locale.US, fuelStats.totalSpentInr),
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    text = "${fuelStats.fillCount} fill-ups (${fuelStats.fullFillCount} full-tank) • ${"%.2f".format(Locale.US, fuelStats.totalLiters)} L • ${"%.1f".format(Locale.US, fuelStats.totalTrackedKm)} tracked km",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )

                if (state.fuelLogs.isNotEmpty()) {
                    HorizontalDivider(color = CockpitPalette.BorderSubtle)
                    val shownFuelLogs = if (showAllFuelLogs) state.fuelLogs else state.fuelLogs.take(10)
                    shownFuelLogs.forEach { fill ->
                        FuelFillRow(
                            entry = fill,
                            onAttachPhoto = {
                                photoTargetRideId = null
                                photoTargetFuelId = fill.id
                                attachPhotoLauncher.launch(arrayOf("image/*"))
                            },
                            onViewPhoto = { path -> previewPhotoPath = path },
                            onDelete = { deleteFuelTarget = fill },
                        )
                    }
                    if (state.fuelLogs.size > 10) {
                        TextButton(
                            onClick = { showAllFuelLogs = !showAllFuelLogs },
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Text(
                                text = if (showAllFuelLogs) "Show recent 10" else "Show all ${state.fuelLogs.size} fill-ups",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }

        // Saved Ride History Header + Search & Filters
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Saved Ride History (${filteredRides.size}/${state.rideHistory.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Tap any ride for ECU summary or 1 Hz graphs",
                            style = MaterialTheme.typography.labelSmall,
                            color = CockpitPalette.TextMuted,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val exported = withContext(Dispatchers.IO) {
                                    RideStateStore.ensureDatabase(context).exportHistoryCsv(context)
                                }
                                if (exported != null) {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/csv"
                                        putExtra(Intent.EXTRA_STREAM, exported.second)
                                        putExtra(Intent.EXTRA_SUBJECT, "JupiterXonnect Rides & Fuel Export")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, "Share Rides & Fuel CSV"))
                                }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export CSV")
                    }
                }
                if (state.rideHistory.isNotEmpty()) {
                    OutlinedTextField(
                        value = rideSearchQuery,
                        onValueChange = { rideSearchQuery = it },
                        placeholder = { Text("Search rides or health notes...", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (rideSearchQuery.isNotBlank()) {
                            {
                                IconButton(onClick = { rideSearchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                                }
                            }
                        } else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RideHistoryFilter.entries.forEach { f ->
                            FilterChip(
                                selected = rideFilter == f,
                                onClick = { rideFilter = f },
                                label = { Text(f.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }
        }

        if (filteredRides.isEmpty()) {
            item {
                CockpitCard {
                    Text(
                        text = if (state.rideHistory.isEmpty()) "No rides recorded yet" else "No rides match current filter",
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (state.rideHistory.isEmpty()) {
                            "Every connected ride automatically records distance, cost, max throttle, temperatures, and 1 Hz ECU samples."
                        } else {
                            "Try clearing the search box or switching filter chips."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = CockpitPalette.TextMuted,
                    )
                }
            }
        } else {
            items(filteredRides, key = { it.id }) { ride ->
                val expanded = expandedRideId == ride.id
                RideHistoryCard(
                    ride = ride,
                    expanded = expanded,
                    onToggleExpand = { expandedRideId = if (expanded) null else ride.id },
                    onViewGraphs = { graphTargetRide = ride },
                    onShareCard = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                RideSnapshotExporter.saveRideSummaryCard(context, ride)
                            }
                            if (saved != null) {
                                RideSnapshotExporter.shareSnapshot(context, saved.second)
                            }
                        }
                    },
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
                    onDelete = { deleteRideTarget = ride },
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
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }

    previewPhotoPath?.let { path ->
        PhotoViewerDialog(photoPath = path, onDismiss = { previewPhotoPath = null })
    }

    graphTargetRide?.let { target ->
        RideGraphsDialog(ride = target, onDismiss = { graphTargetRide = null })
    }

    deleteRideTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteRideTarget = null },
            title = { Text("Delete Ride?") },
            text = { Text("Remove \"${target.title}\" (${"%.2f".format(Locale.US, target.distanceKm)} km) from Ride History? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        RideStateStore.deleteRide(context, target.id)
                        deleteRideTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CockpitPalette.Coral),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteRideTarget = null }) { Text("Cancel") } },
        )
    }

    deleteFuelTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteFuelTarget = null },
            title = { Text("Delete Fuel Fill-Up?") },
            text = { Text("Remove %.2f L at Odo %.1f km (Rs %.2f)?".format(Locale.US, target.liters, target.odometerKm, target.totalCost)) },
            confirmButton = {
                Button(
                    onClick = {
                        RideStateStore.deleteFuelFill(context, target.id)
                        deleteFuelTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CockpitPalette.Coral),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteFuelTarget = null }) { Text("Cancel") } },
        )
    }

    if (showServiceDialog) {
        ServiceSettingsDialog(
            state = state,
            currentOdoKm = currentOdoKm,
            onDismiss = { showServiceDialog = false },
        )
    }
}

@Composable
private fun EcuDiagnosticsTab(state: AppUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = state.telemetry
    val scooterName = state.connectedName ?: state.settings.savedName.ifBlank { "2025 Jupiter 125 (U566)" }
    val faultCount = listOf(
        t.milCheckEngineOn,
        (t.milBlinkCode ?: 0) > 0,
        (t.isgBlinkCode ?: 0) > 0,
        t.fuelSensorFailure,
    ).count { it }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = CockpitPalette.CyanPrimary)
                        Column {
                            Text("ECU Snapshot (0x11[17])", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Capture bit: ${t.captureScreenshotFlag ?: "—"} • ${if (state.lastSnapshotPath != null) "Saved" else "Ready"}",
                                style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextMuted),
                            )
                        }
                    }
                    StatusPillBadge(
                        text = if (state.connectionState == ConnectionState.CONNECTED) "LIVE" else "OFFLINE",
                        accentColor = if (state.connectionState == ConnectionState.CONNECTED) CockpitPalette.Emerald else CockpitPalette.TextMuted,
                        containerColor = if (state.connectionState == ConnectionState.CONNECTED) CockpitPalette.EmeraldContainer else CockpitPalette.TileSurface,
                        showDot = state.connectionState == ConnectionState.CONNECTED,
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_SAMPLE_ECU) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Load Sample ECU") }
                    Button(
                        onClick = {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    RideSnapshotExporter.saveSnapshot(context, t, scooterName)
                                }
                                if (saved != null) {
                                    RideSnapshotExporter.shareSnapshot(context, saved.second)
                                }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Capture & Share") }
                }
            }
        }

        item {
            EcuSensorGridCard(
                title = "Engine & Fuel Injection (0x10 / 0x18)",
                badgeText = if ((t.engineTempC ?: 0) >= 115) "Warm ${t.engineTempC}°C" else "Nominal",
                badgeAccent = if ((t.engineTempC ?: 0) >= 115) CockpitPalette.Amber else CockpitPalette.Emerald,
                badgeContainer = if ((t.engineTempC ?: 0) >= 115) CockpitPalette.AmberContainer else CockpitPalette.EmeraldContainer,
                sensors = listOf(
                    "Throttle Grip" to (t.throttlePercent?.let { "%.1f %%".format(it) } ?: "—"),
                    "Engine Load" to (t.engineLoad?.toString() ?: "—"),
                    "Injection Time" to (t.fuelInjectionTimeUs?.let { "$it us" } ?: "—"),
                    "Accum Inj Time" to (t.accumulatedFuelInjectionTime?.toString() ?: "—"),
                    "Injection Vol" to (t.fuelInjectionVolume?.toString() ?: "—"),
                    "Engine Temp" to (t.engineTempC?.let { "$it°C (raw ${t.engineTempRaw})" } ?: "—"),
                    "Intake Temp" to (t.intakeAirTempC?.let { "$it°C (raw ${t.intakeAirTempRaw})" } ?: "—"),
                    "MAP / Baro" to "${t.manifoldAirPressure ?: "—"} / ${t.barometricPressureRaw ?: "—"}",
                    "Run Time" to (t.engineRunningTime?.let { "${it}s" } ?: "—"),
                    "Engine RPM" to (t.engineRpm?.toString() ?: "—"),
                ),
            )
        }

        item {
            EcuSensorGridCard(
                title = "Electrical & Economy (0x18 / 0x19)",
                badgeText = t.batteryVoltage?.let { "%.1f V".format(Locale.US, it) } ?: "— V",
                badgeAccent = CockpitPalette.CyanPrimary,
                badgeContainer = CockpitPalette.CyanContainer,
                sensors = listOf(
                    "Battery Voltage" to (t.batteryVoltage?.let { "%.1f V".format(Locale.US, it) } ?: "—"),
                    "Ride Mode" to if (t.isPowerMode) "Power" else "Eco",
                    "Avg / Top Spd" to "${t.averageSpeedKph ?: "—"} / ${t.topSpeedKph ?: "—"} km/h",
                    "IFE / AFE" to "${t.instantFuelEconomyKmpl ?: "—"} / ${t.averageFuelEconomyKmpl ?: "—"} km/L",
                    "DTE Range" to (t.distanceToEmptyKm?.let { "$it km" } ?: "—"),
                    "iSS State" to if (t.issActive) "Active (Stopped)" else "Ready",
                    "iSS Count" to (t.issCount?.toString() ?: "—"),
                    "iSS Duration" to (t.issDurationRaw?.toString() ?: "—"),
                    "0–60 Raw" to (t.time0To60Raw?.toString() ?: "—"),
                    "ECU Distance" to (t.ecuDistanceTraveled?.toString() ?: "—"),
                ),
            )
        }

        item {
            EcuSensorGridCard(
                title = "Faults & Cluster State (0x11)",
                badgeText = "$faultCount Fault(s)",
                badgeAccent = if (faultCount == 0) CockpitPalette.Emerald else CockpitPalette.Coral,
                badgeContainer = if (faultCount == 0) CockpitPalette.EmeraldContainer else CockpitPalette.CoralContainer,
                sensors = listOf(
                    "MIL Check Eng" to if (t.milCheckEngineOn) "ON" else "OFF",
                    "MIL Blink" to (t.milBlinkCode?.toString() ?: "0"),
                    "ISG Blink" to (t.isgBlinkCode?.toString() ?: "0"),
                    "Fuel Sensor" to if (t.fuelSensorFailure) "FAILURE" else "OK",
                    "Service Due" to if (t.serviceReminderDue) "DUE" else "OK",
                    "Diag Byte" to (t.vehicleDiagnosticsRaw?.let { "0x%02X".format(it) } ?: "—"),
                    "SW / Model" to "v${t.speedoSwVersion ?: 1} / ${t.vehicleModelId ?: 163}",
                    "Theme / Backlt" to "T${t.clusterTheme ?: 2} / ${t.backlightIllumination ?: "—"}",
                    "Switch State" to (t.vehicleState1?.let { "0x%02X".format(it) } ?: "—"),
                    "BT / OTA" to "${t.btPairMode ?: "—"} / OTA ${t.otaStatus ?: "—"}",
                ),
            )
        }
    }
}

@Composable
private fun EcuSensorGridCard(
    title: String,
    badgeText: String,
    badgeAccent: Color,
    badgeContainer: Color,
    sensors: List<Pair<String, String>>,
) {
    CockpitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(end = 8.dp))
            StatusPillBadge(badgeText, badgeAccent, badgeContainer)
        }
        sensors.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CockpitMetricTile(label = pair[0].first, value = pair[0].second, modifier = Modifier.weight(1f))
                if (pair.size > 1) {
                    CockpitMetricTile(label = pair[1].first, value = pair[1].second, modifier = Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun RideHistoryCard(
    ride: RideRecord,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onViewGraphs: () -> Unit,
    onShareCard: () -> Unit,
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

    CockpitCard(modifier = Modifier.clickable { onToggleExpand() }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(ride.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("$dateLabel • $durLabel • ${ride.scooterName}", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleStar, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (ride.starred) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = "Star ride",
                        tint = if (ride.starred) CockpitPalette.Amber else CockpitPalette.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = CockpitPalette.TextMuted,
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CockpitMetricTile("Distance", "%.2f km".format(Locale.US, ride.distanceKm), Modifier.weight(1f), CockpitPalette.CyanPrimary)
            CockpitMetricTile("Cost", "Rs %.2f".format(Locale.US, ride.estimatedCostInr), Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CockpitMetricTile("Max Throttle", "%.1f%%".format(Locale.US, ride.maxThrottlePct), Modifier.weight(1f), CockpitPalette.Amber)
            CockpitMetricTile("Max Speed", "${ride.maxSpeedKph} km/h", Modifier.weight(1f), CockpitPalette.CyanPrimary)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onViewGraphs,
                shape = RoundedCornerShape(999.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(14.dp), tint = CockpitPalette.CyanPrimary)
                Spacer(Modifier.width(5.dp))
                Text("1 Hz Graphs", style = MaterialTheme.typography.labelSmall, color = CockpitPalette.CyanPrimary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onShareCard, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Share, contentDescription = "Share ride card", tint = CockpitPalette.CyanPrimary, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onAttachPhoto, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.AddAPhoto, contentDescription = "Attach photo", tint = CockpitPalette.TextMuted, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onRename, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Rename", tint = CockpitPalette.TextMuted, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = CockpitPalette.TextMuted, modifier = Modifier.size(17.dp))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Eng Temp: Min ${ride.minEngineTempC ?: "—"} • Avg ${ride.avgEngineTempC?.let { "%.1f".format(Locale.US, it) } ?: "—"} • Max ${ride.maxEngineTempC ?: "—"}°C (raw ${ride.maxEngineTempRaw ?: "—"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextPrimary,
                )
                Text(
                    text = "Intake Temp: Min ${ride.minIntakeTempC ?: "—"} • Avg ${ride.avgIntakeTempC?.let { "%.1f".format(Locale.US, it) } ?: "—"} • Max ${ride.maxIntakeTempC ?: "—"}°C (raw ${ride.maxIntakeTempRaw ?: "—"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextPrimary,
                )
                Text(
                    text = ride.engineConditionDetails,
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )
            }
            EngineHealthBadge(ride.engineConditionSeverity, ride.engineConditionHeadline)
        }

        PhotoThumbnailStrip(ride.photoPaths, onViewPhoto)

        if (expanded) {
            HorizontalDivider(color = CockpitPalette.BorderSubtle)
            val summaryPairs = listOf(
                "Avg / Max Spd" to "%.1f / %d km/h".format(Locale.US, ride.avgSpeedKph, ride.maxSpeedKph),
                "Avg / Max RPM" to "${ride.avgRpm} / ${ride.maxRpm}",
                "Trip IFE / AFE" to "${ride.avgIfeKmpl?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.avgAfeKmpl?.let { "%.1f".format(Locale.US, it) } ?: "—"} km/L",
                "iSS Stops" to if (ride.issDurationDelta > 0) "${ride.issStopCountDelta} stops (${ride.issDurationDelta}s)" else "${ride.issStopCountDelta} stops",
                "Eng Min / Avg" to "${ride.minEngineTempC ?: "—"} / ${ride.avgEngineTempC?.let { "%.1f".format(Locale.US, it) } ?: "—"} °C",
                "Eng Max / Raw" to "${ride.maxEngineTempC ?: "—"} °C / ${ride.maxEngineTempRaw ?: "—"}",
                "Intake Min / Avg" to "${ride.minIntakeTempC ?: "—"} / ${ride.avgIntakeTempC?.let { "%.1f".format(Locale.US, it) } ?: "—"} °C",
                "Intake Max / Raw" to "${ride.maxIntakeTempC ?: "—"} °C / ${ride.maxIntakeTempRaw ?: "—"}",
                "Avg / Max Thr" to "%.1f / %.1f%%".format(Locale.US, ride.avgThrottlePct, ride.maxThrottlePct),
                "Battery Avg/Max" to "${ride.avgBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.maxBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"} V",
                "Fuel Used" to "%.2f L (%.1f km/L)".format(Locale.US, ride.estimatedFuelLiters, ride.fuelEfficiencyKmplUsed),
                "Samples / Mode" to "${ride.sampleCount} • ${ride.ecoFrames}E/${ride.powerFrames}P",
            )
            summaryPairs.chunked(2).forEach { pair ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CockpitMetricTile(pair[0].first, pair[0].second, Modifier.weight(1f))
                    if (pair.size > 1) {
                        CockpitMetricTile(pair[1].first, pair[1].second, Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            Button(
                onClick = onViewGraphs,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open 1 Hz Telemetry Graphs")
            }
        }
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
            val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, path) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
                    }.getOrNull()
                }
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp!!,
                    contentDescription = "Receipt or trip photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).clickable { onViewPhoto(path) },
                )
            } else {
                Surface(
                    color = CockpitPalette.TileSurface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable { onViewPhoto(path) },
                ) {
                    Text(File(path).name.take(12), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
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
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, photoPath) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(photoPath)?.asImageBitmap() }.getOrNull()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(File(photoPath).name) },
        text = {
            if (bmp != null) {
                Image(bitmap = bmp!!, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(340.dp))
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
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
    Surface(
        color = CockpitPalette.TileSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                        text = "Odo %.1f km • %.2f L • Rs %.2f [%s%s]".format(Locale.US, entry.odometerKm, entry.liters, entry.totalCost, tag, srcTag),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "$dateStr @ Rs %.2f/L%s".format(Locale.US, entry.pricePerLiter, legText) +
                            (if (entry.city.isNotBlank()) " • ${entry.city}" else "") +
                            if (entry.notes.isNotBlank()) " • ${entry.notes}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.computedMileageKmpl != null) CockpitPalette.Emerald else CockpitPalette.TextMuted,
                    )
                }
                Row {
                    IconButton(onClick = onAttachPhoto, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = "Attach receipt photo", tint = CockpitPalette.TextMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete fill-up", tint = CockpitPalette.TextMuted, modifier = Modifier.size(16.dp))
                    }
                }
            }
            PhotoThumbnailStrip(entry.photoPaths, onViewPhoto)
        }
    }
}

@Composable
private fun EngineHealthBadge(severity: EngineHealthSeverity, label: String) {
    val bg = when (severity) {
        EngineHealthSeverity.OK -> CockpitPalette.EmeraldContainer
        EngineHealthSeverity.CAUTION -> CockpitPalette.AmberContainer
        EngineHealthSeverity.FAULT -> CockpitPalette.CoralContainer
    }
    val fg = when (severity) {
        EngineHealthSeverity.OK -> CockpitPalette.Emerald
        EngineHealthSeverity.CAUTION -> CockpitPalette.Amber
        EngineHealthSeverity.FAULT -> CockpitPalette.Coral
    }
    StatusPillBadge(label, fg, bg)
}

@Composable
private fun ServiceCountdownCard(
    currentOdoKm: Double?,
    settings: BridgeSettings,
    ecuServiceDue: Boolean,
    onMarkServiced: () -> Unit,
    onConfigure: () -> Unit,
) {
    val overview = remember(
        settings.lastServiceOdoKm,
        settings.serviceIntervalKm,
        settings.nextServiceDate,
        settings.insuranceExpiry,
        settings.pucExpiry,
        currentOdoKm,
        ecuServiceDue,
    ) {
        MaintenanceReminderScheduler.computeOverview(
            settings = settings,
            currentOdoKm = currentOdoKm,
            ecuServiceDue = ecuServiceDue,
        )
    }
    val nextDueOdo = settings.lastServiceOdoKm?.let { it + settings.serviceIntervalKm }
    val progress = if (settings.lastServiceOdoKm != null && currentOdoKm != null && settings.serviceIntervalKm > 0) {
        ((currentOdoKm - settings.lastServiceOdoKm) / settings.serviceIntervalKm.toDouble()).toFloat().coerceIn(0f, 1f)
    } else 0f
    val maxUrgency = listOfNotNull(
        overview.serviceKmStatus.urgency,
        overview.serviceDateStatus?.urgency,
        overview.insuranceStatus.urgency,
        overview.pucStatus.urgency,
    ).maxByOrNull { it.ordinal } ?: ReminderUrgency.NORMAL
    val borderColor = when (maxUrgency) {
        ReminderUrgency.OVERDUE -> CockpitPalette.Coral.copy(alpha = 0.65f)
        ReminderUrgency.DUE_SOON -> CockpitPalette.Amber.copy(alpha = 0.65f)
        ReminderUrgency.NORMAL -> CockpitPalette.BorderSubtle
    }
    val iconColor = when (maxUrgency) {
        ReminderUrgency.OVERDUE -> CockpitPalette.Coral
        ReminderUrgency.DUE_SOON -> CockpitPalette.Amber
        ReminderUrgency.NORMAL -> CockpitPalette.CyanPrimary
    }

    CockpitCard(borderColor = borderColor) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Build, contentDescription = null, tint = iconColor)
                Column {
                    Text("Service & Maintenance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${overview.serviceKmStatus.title} • ${overview.serviceKmStatus.subtitle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = when (overview.serviceKmStatus.urgency) {
                            ReminderUrgency.OVERDUE -> CockpitPalette.Coral
                            ReminderUrgency.DUE_SOON -> CockpitPalette.Amber
                            ReminderUrgency.NORMAL -> CockpitPalette.TextMuted
                        },
                    )
                }
            }
            OutlinedButton(onClick = onConfigure, shape = RoundedCornerShape(999.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                Text("Edit", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (settings.lastServiceOdoKm != null) {
            LinearProgressIndicator(
                progress = { progress },
                color = when (overview.serviceKmStatus.urgency) {
                    ReminderUrgency.OVERDUE -> CockpitPalette.Coral
                    ReminderUrgency.DUE_SOON -> CockpitPalette.Amber
                    ReminderUrgency.NORMAL -> CockpitPalette.CyanPrimary
                },
                trackColor = CockpitPalette.TileSurface,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
            )
        }
        // Proactive Subtext Status Section (Service Odo + Service Date + Insurance + PUC)
        Surface(
            color = CockpitPalette.TileSurface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MaintenanceSubtextRow(
                    status = overview.serviceKmStatus,
                    trailingTarget = nextDueOdo?.let { "${"%.0f".format(Locale.US, it)} km" } ?: "${settings.serviceIntervalKm} km int",
                )
                overview.serviceDateStatus?.let { svcDate ->
                    MaintenanceSubtextRow(
                        status = svcDate,
                        trailingTarget = settings.nextServiceDate,
                    )
                }
                MaintenanceSubtextRow(
                    status = overview.insuranceStatus,
                    trailingTarget = settings.insuranceExpiry.ifBlank { "Unset" },
                )
                MaintenanceSubtextRow(
                    status = overview.pucStatus,
                    trailingTarget = settings.pucExpiry.ifBlank { "Unset" },
                )
            }
        }
        if (currentOdoKm != null) {
            OutlinedButton(onClick = onMarkServiced, shape = RoundedCornerShape(999.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Mark Serviced Now (%.1f km)".format(Locale.US, currentOdoKm))
            }
        }
    }
}

@Composable
private fun MaintenanceSubtextRow(
    status: MaintenanceItemStatus,
    trailingTarget: String,
) {
    val accent = when (status.urgency) {
        ReminderUrgency.OVERDUE -> CockpitPalette.Coral
        ReminderUrgency.DUE_SOON -> CockpitPalette.Amber
        ReminderUrgency.NORMAL -> CockpitPalette.TextMuted
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = status.title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (status.urgency == ReminderUrgency.NORMAL) CockpitPalette.TextPrimary else accent,
            )
            Text(
                text = status.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = trailingTarget,
            style = tabularMonoStyle(MaterialTheme.typography.labelSmall, accent),
        )
    }
}

@Composable
private fun ServiceSettingsDialog(
    state: AppUiState,
    currentOdoKm: Double?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var lastOdo by remember {
        mutableStateOf(
            (state.settings.lastServiceOdoKm ?: currentOdoKm)?.let { "%.1f".format(Locale.US, it) } ?: ""
        )
    }
    var interval by remember { mutableStateOf(state.settings.serviceIntervalKm.toString()) }
    var nextServiceDate by remember { mutableStateOf(state.settings.nextServiceDate) }
    var insurance by remember { mutableStateOf(state.settings.insuranceExpiry) }
    var puc by remember { mutableStateOf(state.settings.pucExpiry) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Service & Documents") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = lastOdo,
                    onValueChange = { lastOdo = it },
                    label = { Text("Last Service Odo (km)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = interval,
                    onValueChange = { interval = it },
                    label = { Text("Service Interval (km)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = nextServiceDate,
                    onValueChange = { nextServiceDate = it },
                    label = { Text("Next Service Date (YYYY-MM-DD)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = insurance,
                    onValueChange = { insurance = it },
                    label = { Text("Insurance Expiry (YYYY-MM-DD)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = puc,
                    onValueChange = { puc = it },
                    label = { Text("PUC Expiry (YYYY-MM-DD)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                RideStateStore.updateSettings(context) { cur ->
                    cur.copy(
                        lastServiceOdoKm = lastOdo.toDoubleOrNull()?.takeIf { it > 0.0 } ?: cur.lastServiceOdoKm,
                        serviceIntervalKm = interval.toIntOrNull()?.coerceIn(500, 10_000) ?: cur.serviceIntervalKm,
                        nextServiceDate = nextServiceDate.trim(),
                        insuranceExpiry = insurance.trim(),
                        pucExpiry = puc.trim(),
                    )
                }
                MaintenanceReminderScheduler.evaluateAndSchedule(context, overrideOdoKm = currentOdoKm)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FuelFillDialog(
    state: AppUiState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val fallbackOdo = remember(state.telemetry.odometerKm, state.lastTelemetrySnapshot, state.rideHistory, state.fuelLogs) {
        HomeScooterStats.resolve(
            live = state.telemetry,
            isLiveConnected = state.connectionState == ConnectionState.CONNECTED,
            cachedSnapshot = state.lastTelemetrySnapshot,
            rideHistory = state.rideHistory,
            fuelLogs = state.fuelLogs,
            fuelSummary = state.fuelSummary,
        ).odometerKm
    }
    var odoInput by remember {
        mutableStateOf(fallbackOdo?.let { "%.1f".format(Locale.US, it) } ?: "")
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
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        color = CockpitPalette.Emerald,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Full Tank (for exact full-to-full km/L)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = isFullTank, onCheckedChange = { isFullTank = it })
                }
                OutlinedTextField(
                    value = notesInput,
                    onValueChange = { notesInput = it },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorMsg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = CockpitPalette.Coral) }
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
            }) { Text("Save Fill-Up") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun statusColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> CockpitPalette.Emerald
    ConnectionState.CONNECTING, ConnectionState.SCANNING, ConnectionState.RECONNECTING -> CockpitPalette.Amber
    ConnectionState.DISCONNECTED -> CockpitPalette.TextMuted
}

@Composable
private fun ActiveCallBannerCard(
    call: IncomingCallInfo,
    context: android.content.Context,
) {
    val avatarBitmap = remember(call.photoPngBytes) {
        call.photoPngBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    val displayTitle = call.contactName
        ?.takeIf { it.isNotBlank() }
        ?: call.phoneNumber.takeIf { it.isNotBlank() }
        ?: "Incoming Call"
    val secondaryNumber = call.phoneNumber.takeIf { it.isNotBlank() && it != displayTitle }
    val appSource = call.appLabel.ifBlank { call.source.ifBlank { "Phone" } }

    CockpitCard(
        containerColor = if (call.phase == CallPhase.RINGING) CockpitPalette.EmeraldContainer else CockpitPalette.CyanContainer,
        borderColor = if (call.phase == CallPhase.RINGING) CockpitPalette.Emerald else CockpitPalette.CyanPrimary,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (avatarBitmap != null) {
                Image(
                    bitmap = avatarBitmap,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(CockpitPalette.OledBlack),
                )
            } else {
                Surface(
                    modifier = Modifier.size(52.dp),
                    shape = CircleShape,
                    color = CockpitPalette.OledBlack,
                    border = BorderStroke(1.5.dp, CockpitPalette.Emerald),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val initial = displayTitle.firstOrNull { it.isLetter() }?.uppercaseChar()?.toString()
                        if (initial != null) {
                            Text(
                                text = initial,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = CockpitPalette.Emerald,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = CockpitPalette.Emerald,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (call.phase == CallPhase.RINGING) "INCOMING CALL" else "ACTIVE CALL",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (call.phase == CallPhase.RINGING) CockpitPalette.Emerald else CockpitPalette.CyanPrimary,
                )
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = CockpitPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(appSource, secondaryNumber).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (call.phase == CallPhase.RINGING) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_ACCEPT_CALL) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Accept", maxLines = 1) }
                OutlinedButton(
                    onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_REJECT_CALL) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Decline", maxLines = 1) }
                OutlinedButton(
                    onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_REJECT_CALL_SMS) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("SMS", maxLines = 1) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_CLEAR_CALL) },
                    colors = ButtonDefaults.buttonColors(containerColor = CockpitPalette.Coral),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.CallEnd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("End Call")
                }
            }
        }
    }
}

private fun maneuverIconFor(pictogramId: Int): ImageVector = when (pictogramId) {
    ManeuverResolver.LEFT, ManeuverResolver.T_JUNCTION_LEFT -> Icons.Default.TurnLeft
    ManeuverResolver.SHARP_LEFT -> Icons.Default.TurnSharpLeft
    ManeuverResolver.SLIGHT_LEFT -> Icons.Default.TurnSlightLeft
    ManeuverResolver.RIGHT, ManeuverResolver.T_JUNCTION_RIGHT -> Icons.Default.TurnRight
    ManeuverResolver.SHARP_RIGHT -> Icons.Default.TurnSharpRight
    ManeuverResolver.SLIGHT_RIGHT -> Icons.Default.TurnSlightRight
    ManeuverResolver.U_TURN_LEFT -> Icons.Default.UTurnLeft
    ManeuverResolver.U_TURN_RIGHT -> Icons.Default.UTurnRight
    ManeuverResolver.FORK_LEFT -> Icons.Default.ForkLeft
    ManeuverResolver.FORK_RIGHT -> Icons.Default.ForkRight
    ManeuverResolver.MERGE_LEFT, ManeuverResolver.MERGE_RIGHT -> Icons.Default.Merge
    ManeuverResolver.EXIT_LEFT -> Icons.Default.RampLeft
    ManeuverResolver.EXIT_RIGHT -> Icons.Default.RampRight
    ManeuverResolver.ARRIVED -> Icons.Default.Flag
    ManeuverResolver.ROUNDABOUT_RIGHT, ManeuverResolver.ROUNDABOUT_SLIGHT_RIGHT, ManeuverResolver.ROUNDABOUT_SHARP_RIGHT -> Icons.Default.RoundaboutRight
    in 65..71 -> Icons.Default.RoundaboutLeft
    else -> Icons.Default.Straight
}

private fun formatMetersLabel(meters: Int): String = if (meters >= 1000) {
    "%.1f km".format(Locale.US, meters / 1000.0)
} else {
    "$meters m"
}

private fun formatHomeTimestamp(timestampMs: Long): String =
    SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(timestampMs))

private fun formatMediaDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(Locale.US, min, sec)
}
