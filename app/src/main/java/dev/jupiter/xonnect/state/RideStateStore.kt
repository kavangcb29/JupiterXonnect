package dev.jupiter.xonnect.state

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.bridges.CallAndSmsManager
import dev.jupiter.xonnect.bridges.IncomingCallInfo
import dev.jupiter.xonnect.bridges.ParsedNavStep
import dev.jupiter.xonnect.data.FuelFillEntry
import dev.jupiter.xonnect.data.FuelSummaryStats
import dev.jupiter.xonnect.data.FuelioSyncManager
import dev.jupiter.xonnect.data.FuelioSyncReport
import dev.jupiter.xonnect.data.RideDatabaseHelper
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    SCANNING("Scanning"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting"),
}

data class ScannedScooter(
    val name: String,
    val address: String,
    val rssi: Int,
    val matchScore: Int,
    val hasServiceUuid: Boolean,
)

data class NowPlayingTrack(
    val title: String,
    val artist: String,
    val album: String,
    val sourcePackage: String,
    val isPlaying: Boolean,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class FrameLogEntry(
    val timestampMs: Long,
    val direction: String, // "TX", "RX", "SYS"
    val summary: String,
    val hex: String = "",
) {
    fun formattedTime(): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
}

data class BridgeSettings(
    val savedAddress: String = "",
    val savedName: String = "",
    val autoReconnect: Boolean = true,
    val mirrorNavigation: Boolean = true,
    val mirrorMusicTextRows: Boolean = true,
    val sendExperimentalNativeMedia: Boolean = false,
    val voiceAssistToGoogleAssistant: Boolean = true,
    val handlebarCallControlEnabled: Boolean = true,
    val quickAutoSmsEnabled: Boolean = true,
    val autoSmsOnMissedCall: Boolean = false,
    val quickAutoSmsMessage: String = CallAndSmsManager.DEFAULT_AUTO_SMS,
    val fuelPricePerLiter: Double = RideRecord.DEFAULT_FUEL_PRICE_INR,
    val riderName: String = "",
    val brightnessLevel: Int = 4,
    val findMyScooter: Boolean = false,
    val fuelioFolderUri: String = "",
    val fuelioCsvUri: String = "",
    val lastFuelioSyncSummary: String = "",
)

data class AppUiState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val connectedName: String? = null,
    val connectedAddress: String? = null,
    val linkRssi: Int? = null,
    val linkMtu: Int? = null,
    val statusNote: String = "Ready — connect to TVSNT0FHB1790 or scan",
    val scannedScooters: List<ScannedScooter> = emptyList(),
    val telemetry: JupiterTelemetryState = JupiterTelemetryState(),
    val activeNav: ParsedNavStep? = null,
    val nowPlaying: NowPlayingTrack? = null,
    val incomingCall: IncomingCallInfo = IncomingCallInfo(),
    val notificationAccessEnabled: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
    val fullScreenIntentGranted: Boolean = true,
    val batteryUnrestricted: Boolean = false,
    val callControlPermissionGranted: Boolean = false,
    val sendSmsPermissionGranted: Boolean = false,
    val authChallengeHex: String? = null,
    val lastGestureLabel: String? = null,
    val lastCaptureScreenshotAtMs: Long? = null,
    val lastSnapshotPath: String? = null,
    val activeRideSummary: RideRecord? = null,
    val rideHistory: List<RideRecord> = emptyList(),
    val fuelLogs: List<FuelFillEntry> = emptyList(),
    val fuelSummary: FuelSummaryStats = FuelSummaryStats(),
    val detectedRefuelJump: Pair<Int, Int>? = null,
    val logs: List<FrameLogEntry> = emptyList(),
    val settings: BridgeSettings = BridgeSettings(),
)

interface DialerNotificationObserver {
    fun onPosted(
        title: String?,
        text: String?,
        subText: String?,
        isExplicitCategoryCall: Boolean,
        hasCallActions: Boolean,
        actions: dev.jupiter.xonnect.bridges.CallNotificationActions? = null,
    )
    fun onRemoved()
}

object RideStateStore {
    private const val MAX_LOGS = 250

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    @Volatile
    private var dbHelper: RideDatabaseHelper? = null

    @Volatile
    private var dialerObserver: DialerNotificationObserver? = null

    fun ensureDatabase(context: Context): RideDatabaseHelper {
        val existing = dbHelper
        if (existing != null) return existing
        return synchronized(this) {
            dbHelper ?: RideDatabaseHelper(context.applicationContext).also {
                dbHelper = it
                refreshAnalyticsFromDb(it)
            }
        }
    }

    fun loadPrefs(context: Context) {
        val loaded = PrefsStore.load(context)
        _state.update { it.copy(settings = loaded) }
        ensureDatabase(context)
    }

    private fun refreshAnalyticsFromDb(db: RideDatabaseHelper) {
        val rides = db.listRides()
        val (fuels, summary) = db.listFuelEntries()
        _state.update { cur ->
            cur.copy(
                rideHistory = rides,
                fuelLogs = fuels,
                fuelSummary = summary,
            )
        }
    }

    fun setDialerObserver(observer: DialerNotificationObserver?) {
        dialerObserver = observer
    }

    fun dispatchDialerNotificationPosted(
        title: String?,
        text: String?,
        subText: String?,
        isExplicitCategoryCall: Boolean = true,
        hasCallActions: Boolean = false,
        actions: dev.jupiter.xonnect.bridges.CallNotificationActions? = null,
    ) {
        dialerObserver?.onPosted(title, text, subText, isExplicitCategoryCall, hasCallActions, actions)
    }

    fun dispatchDialerNotificationRemoved() {
        dialerObserver?.onRemoved()
    }

    fun updateIncomingCall(info: IncomingCallInfo) {
        _state.update { it.copy(incomingCall = info) }
    }

    fun updateActiveRideSummary(summary: RideRecord?) {
        _state.update { it.copy(activeRideSummary = summary) }
    }

    fun saveRideRecord(context: Context, record: RideRecord): Long {
        val db = ensureDatabase(context)
        val savedId = db.upsertRide(record)
        refreshAnalyticsFromDb(db)
        return savedId
    }

    fun toggleRideStar(context: Context, rideId: Long) {
        val db = ensureDatabase(context)
        db.toggleStar(rideId)
        refreshAnalyticsFromDb(db)
    }

    fun renameRide(context: Context, rideId: Long, title: String) {
        val db = ensureDatabase(context)
        db.renameRide(rideId, title)
        refreshAnalyticsFromDb(db)
    }

    fun deleteRide(context: Context, rideId: Long) {
        val db = ensureDatabase(context)
        db.deleteRide(rideId)
        refreshAnalyticsFromDb(db)
    }

    fun addFuelFill(context: Context, entry: FuelFillEntry) {
        val db = ensureDatabase(context)
        val (fuels, summary) = db.insertFuelEntry(entry)
        _state.update { cur ->
            val nextSettings = cur.settings.copy(fuelPricePerLiter = entry.pricePerLiter)
            PrefsStore.save(context, nextSettings)
            cur.copy(
                fuelLogs = fuels,
                fuelSummary = summary,
                detectedRefuelJump = null,
                settings = nextSettings,
            )
        }
    }

    fun deleteFuelFill(context: Context, id: Long) {
        val db = ensureDatabase(context)
        val (fuels, summary) = db.deleteFuelEntry(id)
        _state.update { it.copy(fuelLogs = fuels, fuelSummary = summary) }
    }

    fun attachPhotosToRide(context: Context, rideId: Long, uris: List<android.net.Uri>): Int {
        val copied = FuelioSyncManager.copyUserPhotosToAppStorage(context, uris)
        if (copied.isEmpty()) return 0
        val db = ensureDatabase(context)
        db.addRidePhotos(rideId, copied)
        refreshAnalyticsFromDb(db)
        return copied.size
    }

    fun attachPhotosToFuel(context: Context, fuelId: Long, uris: List<android.net.Uri>): Int {
        val copied = FuelioSyncManager.copyUserPhotosToAppStorage(context, uris)
        if (copied.isEmpty()) return 0
        val db = ensureDatabase(context)
        val (fuels, summary) = db.addFuelPhotos(fuelId, copied)
        _state.update { it.copy(fuelLogs = fuels, fuelSummary = summary) }
        return copied.size
    }

    fun recordFuelioSyncReport(context: Context, report: FuelioSyncReport) {
        val db = ensureDatabase(context)
        refreshAnalyticsFromDb(db)
        updateSettings(context) { it.copy(lastFuelioSyncSummary = report.summaryLine()) }
    }

    fun reloadFromDatabase(context: Context) {
        val db = ensureDatabase(context)
        refreshAnalyticsFromDb(db)
    }

    fun setDetectedRefuelJump(jump: Pair<Int, Int>?) {
        _state.update { it.copy(detectedRefuelJump = jump) }
    }

    fun updateSettings(context: Context, transform: (BridgeSettings) -> BridgeSettings) {
        _state.update { cur ->
            val updated = transform(cur.settings)
            PrefsStore.save(context, updated)
            cur.copy(settings = updated)
        }
    }

    fun setConnection(
        connState: ConnectionState,
        name: String? = _state.value.connectedName,
        address: String? = _state.value.connectedAddress,
        note: String? = null,
    ) {
        _state.update {
            it.copy(
                connectionState = connState,
                connectedName = name,
                connectedAddress = address,
                statusNote = note ?: connState.label,
            )
        }
    }

    fun setLinkMetrics(mtu: Int? = null, rssi: Int? = null) {
        _state.update {
            it.copy(
                linkMtu = mtu ?: it.linkMtu,
                linkRssi = rssi ?: it.linkRssi,
            )
        }
    }

    fun addOrUpdateScanResult(item: ScannedScooter) {
        _state.update { cur ->
            val map = cur.scannedScooters.associateBy { it.address }.toMutableMap()
            map[item.address] = item
            val sorted = map.values.sortedWith(
                compareByDescending<ScannedScooter> { it.matchScore }.thenByDescending { it.rssi }
            )
            cur.copy(scannedScooters = sorted)
        }
    }

    fun clearScanResults() {
        _state.update { it.copy(scannedScooters = emptyList()) }
    }

    fun updateTelemetry(telemetry: JupiterTelemetryState) {
        _state.update { it.copy(telemetry = telemetry) }
    }

    fun setActiveNav(nav: ParsedNavStep?) {
        _state.update { it.copy(activeNav = nav) }
    }

    fun setNowPlaying(track: NowPlayingTrack?) {
        _state.update { it.copy(nowPlaying = track) }
    }

    fun setNotificationAccessEnabled(enabled: Boolean) {
        _state.update { it.copy(notificationAccessEnabled = enabled) }
    }

    fun refreshSystemReadiness(context: Context, notificationAccessEnabled: Boolean) {
        val overlay = Settings.canDrawOverlays(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val fullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm?.canUseFullScreenIntent() ?: true
        } else {
            true
        }
        val pm = context.getSystemService(PowerManager::class.java)
        val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val hasPhone = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val hasAnswer = ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        val hasSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        _state.update {
            it.copy(
                notificationAccessEnabled = notificationAccessEnabled,
                overlayPermissionGranted = overlay,
                fullScreenIntentGranted = fullScreen,
                batteryUnrestricted = unrestricted,
                callControlPermissionGranted = hasPhone && hasAnswer,
                sendSmsPermissionGranted = hasSms,
            )
        }
    }

    fun setAuthChallengeHex(hex: String?) {
        _state.update { it.copy(authChallengeHex = hex) }
    }

    fun setLastGesture(label: String) {
        _state.update { it.copy(lastGestureLabel = label) }
    }

    fun recordSnapshot(path: String?) {
        _state.update {
            it.copy(
                lastCaptureScreenshotAtMs = System.currentTimeMillis(),
                lastSnapshotPath = path,
            )
        }
    }

    fun log(direction: String, summary: String, bytes: ByteArray? = null) {
        val hex = bytes?.joinToString(" ") { "%02X".format(it) }.orEmpty()
        val entry = FrameLogEntry(
            timestampMs = System.currentTimeMillis(),
            direction = direction,
            summary = summary,
            hex = hex,
        )
        _state.update { cur ->
            val next = (listOf(entry) + cur.logs).take(MAX_LOGS)
            cur.copy(logs = next)
        }
    }
}

object PrefsStore {
    private const val PREF_NAME = "jupiter_xonnect_prefs"

    fun load(context: Context): BridgeSettings {
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return BridgeSettings(
            savedAddress = p.getString("saved_address", "") ?: "",
            savedName = p.getString("saved_name", "") ?: "",
            autoReconnect = p.getBoolean("auto_reconnect", true),
            mirrorNavigation = p.getBoolean("mirror_nav", true),
            mirrorMusicTextRows = p.getBoolean("mirror_music_text", true),
            sendExperimentalNativeMedia = p.getBoolean("exp_native_media", false),
            voiceAssistToGoogleAssistant = p.getBoolean("voice_google_assistant", true),
            handlebarCallControlEnabled = p.getBoolean("handlebar_call_control", true),
            quickAutoSmsEnabled = p.getBoolean("quick_auto_sms", true),
            autoSmsOnMissedCall = p.getBoolean("auto_sms_missed", false),
            quickAutoSmsMessage = p.getString("quick_auto_sms_msg", CallAndSmsManager.DEFAULT_AUTO_SMS)
                ?: CallAndSmsManager.DEFAULT_AUTO_SMS,
            fuelPricePerLiter = Double.fromBits(
                p.getLong("fuel_price_bits", java.lang.Double.doubleToRawLongBits(RideRecord.DEFAULT_FUEL_PRICE_INR))
            ),
            riderName = p.getString("rider_name", "") ?: "",
            brightnessLevel = p.getInt("brightness", 4).coerceIn(1, 5),
            findMyScooter = false,
            fuelioFolderUri = p.getString("fuelio_folder_uri", "") ?: "",
            fuelioCsvUri = p.getString("fuelio_csv_uri", "") ?: "",
            lastFuelioSyncSummary = p.getString("fuelio_sync_summary", "") ?: "",
        )
    }

    fun save(context: Context, s: BridgeSettings) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("saved_address", s.savedAddress)
            .putString("saved_name", s.savedName)
            .putBoolean("auto_reconnect", s.autoReconnect)
            .putBoolean("mirror_nav", s.mirrorNavigation)
            .putBoolean("mirror_music_text", s.mirrorMusicTextRows)
            .putBoolean("exp_native_media", s.sendExperimentalNativeMedia)
            .putBoolean("voice_google_assistant", s.voiceAssistToGoogleAssistant)
            .putBoolean("handlebar_call_control", s.handlebarCallControlEnabled)
            .putBoolean("quick_auto_sms", s.quickAutoSmsEnabled)
            .putBoolean("auto_sms_missed", s.autoSmsOnMissedCall)
            .putString("quick_auto_sms_msg", s.quickAutoSmsMessage)
            .putLong("fuel_price_bits", java.lang.Double.doubleToRawLongBits(s.fuelPricePerLiter))
            .putString("rider_name", s.riderName)
            .putInt("brightness", s.brightnessLevel)
            .putString("fuelio_folder_uri", s.fuelioFolderUri)
            .putString("fuelio_csv_uri", s.fuelioCsvUri)
            .putString("fuelio_sync_summary", s.lastFuelioSyncSummary)
            .apply()
    }
}
