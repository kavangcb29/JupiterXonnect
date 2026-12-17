package dev.jupiter.xonnect.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jupiter.xonnect.backup.GoogleDriveSyncScheduler
import dev.jupiter.xonnect.ble.ScooterButtonMode
import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import dev.jupiter.xonnect.service.RideForegroundService
import dev.jupiter.xonnect.state.AppUiState
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.voice.VoiceAssistantTarget
import java.util.Locale
import kotlin.math.roundToInt

private enum class BleLogFilter(val label: String) {
    ALL("All"),
    TX("TX"),
    RX("RX"),
    SYS("SYS"),
}

/**
 * Unified Settings hub hosting Bluetooth Scooter Connection, Phone Readiness (Anti-Disconnect),
 * Cockpit & Bridge Controls, Call/Auto-SMS & Fuel settings, and a dedicated inner Live BLE Frame Logs page.
 */
@Composable
fun SettingsTab(
    state: AppUiState,
    permissionsGranted: Boolean,
    showBleLogsSubpage: Boolean,
    onShowBleLogsSubpage: (Boolean) -> Unit,
    onRequestPermissions: () -> Unit,
    onRequestCallPermissions: () -> Unit,
    onRequestSmsPermission: () -> Unit,
    onRequestLocationPermission: () -> Unit = {},
    onRequestCompanionAssociate: (String) -> Unit = {},
    onBackupToDriveNow: () -> Unit = {},
    onRestoreFromDrive: () -> Unit = {},
    onToggleDriveAutoBackup: (Boolean) -> Unit = {},
) {
    if (showBleLogsSubpage) {
        BleLogsInnerPage(
            state = state,
            onBack = { onShowBleLogsSubpage(false) },
        )
        return
    }

    val context = LocalContext.current
    var riderNameInput by remember(state.settings.riderName) { mutableStateOf(state.settings.riderName) }
    var autoSmsInput by remember(state.settings.quickAutoSmsMessage) { mutableStateOf(state.settings.quickAutoSmsMessage) }
    var fuelPriceInput by remember(state.settings.fuelPricePerLiter) {
        mutableStateOf("%.2f".format(Locale.US, state.settings.fuelPricePerLiter))
    }

    val readinessChecks = listOf(
        permissionsGranted,
        state.notificationAccessEnabled,
        state.callControlPermissionGranted,
        state.sendSmsPermissionGranted,
        state.batteryUnrestricted,
        state.overlayPermissionGranted,
    )
    val readyCount = readinessChecks.count { it }
    val totalChecks = readinessChecks.size
    var readinessExpanded by remember(readyCount == totalChecks) { mutableStateOf(readyCount < totalChecks) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Bluetooth Connection & Saved Scooter Section
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bluetooth & Scooter", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(state.statusNote, style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted)
                    }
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
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(if (state.connectionState == ConnectionState.SCANNING) "Stop Scan" else "Scan Scooter")
                    }
                }

                if (state.settings.savedAddress.isNotBlank()) {
                    Surface(
                        color = CockpitPalette.TileSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (state.connectionState == ConnectionState.CONNECTED) CockpitPalette.Emerald.copy(alpha = 0.5f)
                            else CockpitPalette.CyanPrimary.copy(alpha = 0.45f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = state.settings.savedName.ifBlank { "Saved Scooter" },
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = state.settings.savedAddress,
                                    style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextMuted),
                                )
                            }
                            if (state.connectionState != ConnectionState.CONNECTED) {
                                Button(
                                    onClick = {
                                        if (!permissionsGranted) {
                                            onRequestPermissions()
                                        } else {
                                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_CONNECT_NOW)
                                        }
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Connect")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        RideForegroundService.sendAction(context, RideForegroundService.ACTION_DISCONNECT)
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Disconnect")
                                }
                            }
                        }
                    }
                }

                if (state.scannedScooters.isEmpty()) {
                    Text(
                        text = "Turn ignition ON and tap 'Scan Scooter'. Unfiltered BLE scan detects TVSNT0FHB1790 / SmartXonnect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CockpitPalette.TextMuted,
                    )
                } else {
                    Text(
                        text = "Nearby BLE Devices (${state.scannedScooters.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = CockpitPalette.TextMuted,
                    )
                    state.scannedScooters.forEach { dev ->
                        val isMatch = dev.matchScore >= 50
                        Surface(
                            color = CockpitPalette.TileSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isMatch) CockpitPalette.CyanPrimary.copy(alpha = 0.65f) else CockpitPalette.BorderSubtle,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(
                                            imageVector = if (isMatch) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                                            contentDescription = null,
                                            tint = if (isMatch) CockpitPalette.CyanPrimary else CockpitPalette.TextMuted,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(dev.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                        if (isMatch) {
                                            StatusPillBadge("Match", CockpitPalette.CyanPrimary, CockpitPalette.CyanContainer)
                                        }
                                    }
                                    Text(
                                        text = "${dev.address} • ${dev.rssi} dBm",
                                        style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.TextMuted),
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
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text("Connect", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Phone Readiness (Anti-Disconnect) Section inside Settings
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { readinessExpanded = !readinessExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Phone Readiness (Anti-Disconnect)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (readyCount == totalChecks) "All bridge permissions granted" else "Tap to grant remaining permissions",
                            style = MaterialTheme.typography.labelSmall,
                            color = CockpitPalette.TextMuted,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPillBadge(
                            text = "$readyCount/$totalChecks Ready",
                            accentColor = if (readyCount == totalChecks) CockpitPalette.Emerald else CockpitPalette.Amber,
                            containerColor = if (readyCount == totalChecks) CockpitPalette.EmeraldContainer else CockpitPalette.AmberContainer,
                        )
                        Icon(
                            imageVector = if (readinessExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = CockpitPalette.TextMuted,
                        )
                    }
                }

                if (readinessExpanded) {
                    HorizontalDivider(color = CockpitPalette.BorderSubtle)
                    SettingsPermissionRow(
                        title = "Bluetooth & Notifications",
                        granted = permissionsGranted,
                        actionLabel = "Grant",
                        onAction = onRequestPermissions,
                    )
                    SettingsPermissionRow(
                        title = "Notification Access (Maps, Music, Calls)",
                        granted = state.notificationAccessEnabled,
                        actionLabel = "Open",
                        onAction = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                    )
                    SettingsPermissionRow(
                        title = "Handlebar Call Control & Caller ID",
                        granted = state.callControlPermissionGranted,
                        actionLabel = "Grant",
                        onAction = onRequestCallPermissions,
                    )
                    SettingsPermissionRow(
                        title = "Quick Auto-SMS on Call Reject",
                        granted = state.sendSmsPermissionGranted,
                        actionLabel = "Grant",
                        onAction = onRequestSmsPermission,
                    )
                    SettingsPermissionRow(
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
                    SettingsPermissionRow(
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
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        SettingsPermissionRow(
                            title = "Full-Screen Alerts (Optional Screen-Off Wake)",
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
                    if (state.companionSupported) {
                        SettingsPermissionRow(
                            title = "Zero-Drain Companion Wake (Optional • Auto-pairs on ride)",
                            granted = state.companionAssociated,
                            actionLabel = if (state.settings.savedAddress.isNotBlank()) "Pair" else "Scan",
                            onAction = {
                                val addr = state.settings.savedAddress
                                if (addr.isNotBlank()) {
                                    onRequestCompanionAssociate(addr)
                                } else {
                                    RideForegroundService.sendAction(context, RideForegroundService.ACTION_SCAN)
                                }
                            },
                        )
                    }
                    if (state.settings.mirrorWeatherAndCityToCluster) {
                        SettingsPermissionRow(
                            title = "Coarse Location (Opt-In Cluster Weather)",
                            granted = state.coarseLocationGranted,
                            actionLabel = "Allow",
                            onAction = onRequestLocationPermission,
                        )
                    }
                }
            }
        }

        // 3. Cockpit, Cluster & Handlebar Button Controls
        item {
            CockpitCard {
                Text("Cluster & Bridge Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                SettingsToggleRow("Auto-reconnect on drop / boot", state.settings.autoReconnect) { v ->
                    RideStateStore.updateSettings(context) { it.copy(autoReconnect = v) }
                }
                SettingsToggleRow("Mirror Music to Cluster (0x60/0x62/0x63)", state.settings.mirrorMusicTextRows) { v ->
                    RideStateStore.updateSettings(context) { it.copy(mirrorMusicTextRows = v) }
                }
                SettingsToggleRow("Send Album Metadata (0x61)", state.settings.sendExperimentalNativeMedia) { v ->
                    RideStateStore.updateSettings(context) { it.copy(sendExperimentalNativeMedia = v) }
                }
                SettingsToggleRow("Include App Source in Cluster Artist (0x63)", state.settings.appendAppSourceToClusterMusic) { v ->
                    RideStateStore.updateSettings(context) { it.copy(appendAppSourceToClusterMusic = v) }
                }
                SettingsToggleRow("Send Track mm:ss in 0x60 (Exp. U577 Time)", state.settings.sendTrackTimeIn0x60) { v ->
                    RideStateStore.updateSettings(context) { it.copy(sendTrackTimeIn0x60 = v) }
                }
                SettingsToggleRow("Mirror Location & Weather (0x5C/0x5D)", state.settings.mirrorWeatherAndCityToCluster) { v ->
                    RideStateStore.updateSettings(context) { it.copy(mirrorWeatherAndCityToCluster = v) }
                    if (v) {
                        if (!state.coarseLocationGranted) {
                            onRequestLocationPermission()
                        } else {
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_REFRESH_WEATHER)
                        }
                    }
                }
                if (state.settings.mirrorWeatherAndCityToCluster) {
                    val weatherSummary = when {
                        !state.coarseLocationGranted -> "Coarse Location needed for local city & weather"
                        state.weatherTempC != null -> buildString {
                            if (state.weatherCity.isNotBlank()) append(state.weatherCity).append(" • ")
                            append("${state.weatherTempC}°C")
                            if (state.weatherLabel.isNotBlank()) append(" (${state.weatherLabel})")
                        }
                        else -> "Waiting for weather fix (cached every 30 min)"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = weatherSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.coarseLocationGranted) CockpitPalette.TextMuted else CockpitPalette.Amber,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        OutlinedButton(
                            onClick = {
                                if (!state.coarseLocationGranted) {
                                    onRequestLocationPermission()
                                } else {
                                    RideForegroundService.sendAction(context, RideForegroundService.ACTION_REFRESH_WEATHER)
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(if (state.coarseLocationGranted) "Refresh" else "Grant", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                SettingsToggleRow("Find My Scooter (Buzzer / Flash on 0x4A)", state.settings.findMyScooter) { v ->
                    RideStateStore.updateSettings(context) { it.copy(findMyScooter = v) }
                }

                HorizontalDivider(color = CockpitPalette.BorderSubtle)
                var brightnessDraft by remember(state.settings.brightnessLevel) {
                    mutableStateOf(state.settings.brightnessLevel)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Cluster Brightness", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "$brightnessDraft / 5",
                        style = tabularMonoStyle(MaterialTheme.typography.labelLarge, CockpitPalette.CyanPrimary),
                    )
                }
                Slider(
                    value = brightnessDraft.toFloat(),
                    onValueChange = { raw ->
                        brightnessDraft = raw.roundToInt().coerceIn(1, 5)
                    },
                    onValueChangeFinished = {
                        val committed = brightnessDraft.coerceIn(1, 5)
                        RideStateStore.updateSettings(context) { it.copy(brightnessLevel = committed) }
                        RideForegroundService.sendAction(context, RideForegroundService.ACTION_APPLY_BRIGHTNESS)
                    },
                    valueRange = 1f..5f,
                    steps = 3,
                )

                var overspeedDraft by remember(state.settings.overspeedLimitKph) {
                    mutableStateOf(state.settings.overspeedLimitKph)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Overspeed Alert (0x4A[3])", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (overspeedDraft >= 120) "120 km/h (Off)" else "$overspeedDraft km/h",
                        style = tabularMonoStyle(MaterialTheme.typography.labelLarge, CockpitPalette.CyanPrimary),
                    )
                }
                Slider(
                    value = overspeedDraft.toFloat(),
                    onValueChange = { raw ->
                        overspeedDraft = ((raw / 5f).roundToInt() * 5).coerceIn(40, 120)
                    },
                    onValueChangeFinished = {
                        val committed = overspeedDraft
                        RideStateStore.updateSettings(context) { it.copy(overspeedLimitKph = committed) }
                    },
                    valueRange = 40f..120f,
                    steps = 15,
                )

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = riderNameInput,
                        onValueChange = { if (it.length <= 17) riderNameInput = it },
                        label = { Text("Cluster Greeting (<=17 chars)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            RideStateStore.updateSettings(context) { it.copy(riderName = riderNameInput) }
                            RideForegroundService.sendAction(context, RideForegroundService.ACTION_APPLY_GREETING)
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Save")
                    }
                }
            }
        }

        // 3b. Cluster Calibration Panel (0x5B 0x73 — manual-only, never auto-sent)
        item {
            ClusterCalibrationCard(state = state)
        }

        // Section 1 Settings: Navigation HUD
        item {
            CockpitCard {
                Text("1. Navigation HUD Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SettingsToggleRow("Mirror Google Maps / Waze / OsmAnd", state.settings.mirrorNavigation) { v ->
                    RideStateStore.updateSettings(context) { it.copy(mirrorNavigation = v) }
                }
                Text(
                    text = "Uses notification turn icon recognition + text parsing and refreshes 0x5B 0x4F / 0x5A 0x4E every 1.5s to stay under the cluster watchdog.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_SEND_TEST_NAV) },
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("Test Nav Frames") }
                    OutlinedButton(
                        onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_CLEAR_NAV) },
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("Clear Nav") }
                }
            }
        }

        // Section 2 Settings: Calling, Caller ID, Profile Photo & Auto-SMS
        item {
            CockpitCard {
                Text("2. Calling, Caller ID & Auto-SMS Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                SettingsToggleRow("Handlebar Call Accept / Reject (0x10[12])", state.settings.handlebarCallControlEnabled) { v ->
                    RideStateStore.updateSettings(context) { it.copy(handlebarCallControlEnabled = v) }
                }
                SettingsToggleRow("Quick Auto-SMS on Switch 3 (Reject + SMS)", state.settings.quickAutoSmsEnabled) { v ->
                    RideStateStore.updateSettings(context) { it.copy(quickAutoSmsEnabled = v) }
                }
                SettingsToggleRow("Auto-SMS on Missed Call (if unanswered)", state.settings.autoSmsOnMissedCall) { v ->
                    RideStateStore.updateSettings(context) { it.copy(autoSmsOnMissedCall = v) }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = autoSmsInput,
                        onValueChange = { if (it.length <= 140) autoSmsInput = it },
                        label = { Text("Quick Auto-SMS Reply") },
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            RideStateStore.updateSettings(context) { it.copy(quickAutoSmsMessage = autoSmsInput.trim()) }
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Save")
                    }
                }
            }
        }

        // Section 3 Settings: Voice Assistant & Handlebar Switch
        item {
            CockpitCard {
                Text("3. Voice Assistant & Handlebar Switch", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SettingsToggleRow("Enable Handlebar Voice Assistant (0x10[12]=4)", state.settings.voiceAssistToGoogleAssistant) { v ->
                    RideStateStore.updateSettings(context) { it.copy(voiceAssistToGoogleAssistant = v) }
                }
                Text("Assistant App Target", style = MaterialTheme.typography.labelMedium, color = CockpitPalette.TextMuted)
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
                Text("Handlebar Button Mode", style = MaterialTheme.typography.labelMedium, color = CockpitPalette.TextMuted)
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
                Text(
                    text = "Calls always isolate the switch to Accept/Reject. When Idle in Songs Primary: 1x/2x/3x control music cleanly; Hold (~2.4s sustained 0x10[12]=4) triggers Gemini.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )
                OutlinedButton(
                    onClick = { RideForegroundService.sendAction(context, RideForegroundService.ACTION_TRIGGER_ASSISTANT) },
                    shape = RoundedCornerShape(999.dp),
                ) { Text("Test Gemini / Assistant Now") }
            }
        }

        // 4. Fuel Price Settings
        item {
            CockpitCard {
                Text("Fuel Price Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fuelPriceInput,
                        onValueChange = { fuelPriceInput = it },
                        label = { Text("Default Petrol Price (Rs/L)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            fuelPriceInput.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { price ->
                                RideStateStore.updateSettings(context) { it.copy(fuelPricePerLiter = price) }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Save")
                    }
                }
            }
        }

        // 5. Cloud Backup (Google Drive)
        item {
            CockpitCard {
                GoogleDriveBackupSection(
                    state = state,
                    onBackupToDriveNow = onBackupToDriveNow,
                    onRestoreFromDrive = onRestoreFromDrive,
                    onToggleDriveAutoBackup = onToggleDriveAutoBackup,
                )
            }
        }

        // 6. Inner Page Entry for Live BLE Frame Logs
        item {
            CockpitCard(
                modifier = Modifier.clickable { onShowBleLogsSubpage(true) },
                borderColor = CockpitPalette.CyanPrimary.copy(alpha = 0.35f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, tint = CockpitPalette.CyanPrimary)
                        Column {
                            Text("Live BLE Frame Logs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Inspect [TX], [RX] & [SYS] hex packets (${state.logs.size} buffered)",
                                style = MaterialTheme.typography.labelSmall,
                                color = CockpitPalette.TextMuted,
                            )
                        }
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open logs", tint = CockpitPalette.CyanPrimary)
                }
            }
        }
    }
}

@Composable
private fun ClusterCalibrationCard(state: AppUiState) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val issOptionsMs = listOf(3000, 5000, 8000, 10000)

    CockpitCard(borderColor = CockpitPalette.Amber.copy(alpha = 0.35f)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Cluster Calibration (0x5B 0x73)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Headlamp, iSS wait & turn-signal timers (manual-only)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CockpitPalette.TextMuted,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPillBadge("Manual", CockpitPalette.Amber, CockpitPalette.AmberContainer)
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = CockpitPalette.TextMuted,
                )
            }
        }

        if (expanded) {
            Text(
                text = "Never auto-sent on connect. Use Read (0x05) while connected to inspect your scooter's 0x5A 0x37 response before writing.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFFDE68A),
            )

            state.lastCalibrationReply?.let { reply ->
                Surface(
                    color = CockpitPalette.OledBlack,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CockpitPalette.CyanPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = reply,
                        style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.Emerald),
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            HorizontalDivider(color = CockpitPalette.BorderSubtle)
            Text("Follow-Me Headlamp Timer (id=18)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            PillSegmentedSelector(
                options = listOf(10, 20, 30),
                selected = state.settings.followMeHeadlampSec,
                labelOf = { "${it}s" },
                onSelect = { sec ->
                    RideStateStore.updateSettings(context) { it.copy(followMeHeadlampSec = sec) }
                },
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        RideForegroundService.sendCalibration(
                            context,
                            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_FOLLOW_ME_HEADLAMP,
                            readOnly = true,
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Read") }
                Button(
                    onClick = {
                        RideForegroundService.sendCalibration(
                            context,
                            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_FOLLOW_ME_HEADLAMP,
                            value = state.settings.followMeHeadlampSec,
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Apply ${state.settings.followMeHeadlampSec}s") }
            }

            HorizontalDivider(color = CockpitPalette.BorderSubtle)
            Text("iSS Wait Timer (id=9 • Experimental)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            PillSegmentedSelector(
                options = issOptionsMs,
                selected = state.settings.issWaitMs,
                labelOf = { "${it / 1000}s" },
                onSelect = { ms ->
                    RideStateStore.updateSettings(context) { it.copy(issWaitMs = ms) }
                },
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        RideForegroundService.sendCalibration(
                            context,
                            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_ISS_WAIT,
                            readOnly = true,
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Read") }
                Button(
                    onClick = {
                        RideForegroundService.sendCalibration(
                            context,
                            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_ISS_WAIT,
                            value = state.settings.issWaitMs,
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Apply ${state.settings.issWaitMs / 1000}s") }
            }

            HorizontalDivider(color = CockpitPalette.BorderSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Turn-Signal Auto-Cancel (id=23 • Exp.)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(
                    checked = state.settings.tslAutoCancelEnabled,
                    onCheckedChange = { enabled ->
                        RideStateStore.updateSettings(context) { it.copy(tslAutoCancelEnabled = enabled) }
                    },
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        RideForegroundService.sendCalibration(
                            context,
                            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_TSL_AUTO_CANCEL,
                            readOnly = true,
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Read") }
                Button(
                    onClick = {
                        RideForegroundService.sendCalibration(
                            context,
                            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_TSL_AUTO_CANCEL,
                            value = if (state.settings.tslAutoCancelEnabled) 1 else 0,
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(if (state.settings.tslAutoCancelEnabled) "Apply ON" else "Apply OFF") }
            }
        }
    }
}

@Composable
private fun BleLogsInnerPage(
    state: AppUiState,
    onBack: () -> Unit,
) {
    var filter by remember { mutableStateOf(BleLogFilter.ALL) }
    val filtered = remember(state.logs, filter) {
        if (filter == BleLogFilter.ALL) state.logs else state.logs.filter { it.direction == filter.label }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CockpitCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Settings", tint = CockpitPalette.CyanPrimary)
                    }
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text("Live BLE Frame Logs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Settings > Developer Log (${filtered.size} entries)",
                            style = MaterialTheme.typography.labelSmall,
                            color = CockpitPalette.TextMuted,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BleLogFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            CockpitCard {
                Text(
                    text = "No ${if (filter == BleLogFilter.ALL) "" else "${filter.label} "}BLE frames logged yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CockpitPalette.TextMuted,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered) { entry ->
                    Surface(
                        color = CockpitPalette.OledBlack,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "${entry.formattedTime()} [${entry.direction}] ${entry.summary}",
                                style = MaterialTheme.typography.labelSmall,
                                color = when (entry.direction) {
                                    "TX" -> CockpitPalette.CyanPrimary
                                    "RX" -> CockpitPalette.Emerald
                                    else -> CockpitPalette.Amber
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
        }
    }
}

@Composable
private fun SettingsPermissionRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        color = CockpitPalette.TileSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, style = MaterialTheme.typography.bodySmall, color = CockpitPalette.TextPrimary)
                Text(
                    text = if (granted) "Ready" else "Required",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (granted) CockpitPalette.Emerald else CockpitPalette.Amber,
                )
            }
            if (granted) {
                StatusPillBadge("Ready", CockpitPalette.Emerald, CockpitPalette.EmeraldContainer)
            } else {
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CockpitPalette.Amber, contentColor = Color(0xFF2A1700)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun GoogleDriveBackupSection(
    state: AppUiState,
    onBackupToDriveNow: () -> Unit,
    onRestoreFromDrive: () -> Unit,
    onToggleDriveAutoBackup: (Boolean) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var showSetupHint by remember { mutableStateOf(false) }
    var copiedSha1 by remember { mutableStateOf(false) }
    val statusLine = state.driveBackupNote.ifBlank {
        state.settings.lastDriveBackupSummary.ifBlank {
            "Saves full-to-full logs, ECU CSVs, photos & settings to Drive/JupiterXonnect Backups"
        }
    }
    val hasOAuthError = statusLine.contains("OAuth", ignoreCase = true) ||
        statusLine.contains("code 10", ignoreCase = true) ||
        statusLine.contains("code 12500", ignoreCase = true)
    val isWarning = hasOAuthError || statusLine.contains("failed", ignoreCase = true) ||
        statusLine.contains("expired", ignoreCase = true) ||
        statusLine.contains("canceled", ignoreCase = true)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = if (state.settings.driveAutoBackupEnabled) Icons.Default.CloudDone else Icons.Default.CloudSync,
                    contentDescription = null,
                    tint = if (state.settings.driveAutoBackupEnabled) CockpitPalette.Emerald else CockpitPalette.CyanPrimary,
                )
                Column {
                    Text(
                        "Google Drive Auto-Backup",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Uploads after every ride + 24h sync",
                        style = MaterialTheme.typography.labelSmall,
                        color = CockpitPalette.TextMuted,
                    )
                }
            }
            Switch(
                checked = state.settings.driveAutoBackupEnabled,
                onCheckedChange = onToggleDriveAutoBackup,
            )
        }

        Text(
            text = statusLine,
            style = MaterialTheme.typography.bodySmall,
            color = when {
                isWarning -> CockpitPalette.Amber
                state.driveBackupInProgress -> CockpitPalette.CyanPrimary
                state.settings.lastDriveBackupAtMs > 0L -> CockpitPalette.Emerald
                else -> CockpitPalette.TextMuted
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onBackupToDriveNow,
                enabled = !state.driveBackupInProgress,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (state.driveBackupInProgress) "Working..." else "Back Up Now",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onRestoreFromDrive,
                enabled = !state.driveBackupInProgress,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Restore Drive",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showSetupHint = !showSetupHint },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "OAuth setup details (Package & SHA-1)",
                style = MaterialTheme.typography.labelSmall,
                color = CockpitPalette.CyanPrimary,
            )
            Icon(
                imageVector = if (showSetupHint || hasOAuthError) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = CockpitPalette.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }

        if (showSetupHint || hasOAuthError) {
            Surface(
                color = CockpitPalette.TileSurface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "1-time Google Cloud Console Android OAuth Client:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Package: dev.jupiter.xonnect\nSHA-1: ${GoogleDriveSyncScheduler.DEBUG_SHA1}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = CockpitPalette.TextMuted,
                    )
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(GoogleDriveSyncScheduler.DEBUG_SHA1))
                            copiedSha1 = true
                        },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (copiedSha1) "Copied SHA-1" else "Copy SHA-1",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}
