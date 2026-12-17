package dev.jupiter.xonnect.state

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.backup.GoogleDriveSyncScheduler
import dev.jupiter.xonnect.ble.ScooterButtonMode
import dev.jupiter.xonnect.calls.CallControlManager
import dev.jupiter.xonnect.calls.ExtractedCallNotification
import dev.jupiter.xonnect.calls.IncomingCallInfo
import dev.jupiter.xonnect.nav.ParsedNavStep
import dev.jupiter.xonnect.voice.VoiceAssistantTarget
import dev.jupiter.xonnect.data.FuelFillEntry
import dev.jupiter.xonnect.data.FuelSummaryStats
import dev.jupiter.xonnect.data.FuelioSyncManager
import dev.jupiter.xonnect.data.FuelioSyncReport
import dev.jupiter.xonnect.data.LastScooterSnapshot
import dev.jupiter.xonnect.data.RideDatabaseHelper
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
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
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val positionUpdatedAtMs: Long = System.currentTimeMillis(),
    val artBytes: ByteArray? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun formattedAppLabel(context: Context? = null): String = resolveAppName(sourcePackage, context)

    companion object {
        fun resolveAppName(pkg: String, context: Context? = null): String {
            when (pkg) {
                "com.apple.android.music" -> return "Apple Music"
                "com.spotify.music" -> return "Spotify"
                "com.google.android.apps.youtube.music" -> return "YouTube Music"
                "com.google.android.youtube" -> return "YouTube"
                "com.amazon.mp3" -> return "Amazon Music"
                "com.jio.media.jiobeats" -> return "JioSaavn"
                "com.gaana" -> return "Gaana"
                "com.bsbportal.music" -> return "Wynk Music"
                "com.soundcloud.android" -> return "SoundCloud"
                "com.aspiro.tidal" -> return "TIDAL"
                "deezer.android.app" -> return "Deezer"
                "dev.jupiter.xonnect.test" -> return "Offline Preview"
            }
            if (context != null) {
                runCatching {
                    val pm = context.packageManager
                    val ai = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(ai).toString().takeIf { it.isNotBlank() }
                }.getOrNull()?.let { return it }
            }
            return pkg.substringAfterLast('.').replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
            }.ifBlank { "Media Player" }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NowPlayingTrack) return false
        return title == other.title &&
            artist == other.artist &&
            album == other.album &&
            sourcePackage == other.sourcePackage &&
            isPlaying == other.isPlaying &&
            positionMs == other.positionMs &&
            durationMs == other.durationMs &&
            playbackSpeed == other.playbackSpeed &&
            positionUpdatedAtMs == other.positionUpdatedAtMs &&
            artBytes.contentEquals(other.artBytes) &&
            updatedAtMs == other.updatedAtMs
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + album.hashCode()
        result = 31 * result + sourcePackage.hashCode()
        result = 31 * result + isPlaying.hashCode()
        result = 31 * result + positionMs.hashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + playbackSpeed.hashCode()
        result = 31 * result + positionUpdatedAtMs.hashCode()
        result = 31 * result + (artBytes?.contentHashCode() ?: 0)
        result = 31 * result + updatedAtMs.hashCode()
        return result
    }
}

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
    val appendAppSourceToClusterMusic: Boolean = false,
    val sendTrackTimeIn0x60: Boolean = false,
    val voiceAssistToGoogleAssistant: Boolean = true,
    val voiceAssistantTarget: VoiceAssistantTarget = VoiceAssistantTarget.AUTO,
    val scooterButtonMode: ScooterButtonMode = ScooterButtonMode.MUSIC_PRIMARY,
    val handlebarCallControlEnabled: Boolean = true,
    val quickAutoSmsEnabled: Boolean = true,
    val autoSmsOnMissedCall: Boolean = false,
    val quickAutoSmsMessage: String = CallControlManager.DEFAULT_AUTO_SMS,
    val fuelPricePerLiter: Double = RideRecord.DEFAULT_FUEL_PRICE_INR,
    val riderName: String = "",
    val brightnessLevel: Int = 4,
    val overspeedLimitKph: Int = 120,
    val findMyScooter: Boolean = false,
    val fuelioFolderUri: String = "",
    val fuelioCsvUri: String = "",
    val lastFuelioSyncSummary: String = "",
    val driveAutoBackupEnabled: Boolean = false,
    val lastDriveBackupAtMs: Long = 0L,
    val lastDriveBackupSummary: String = "",
    val driveFolderId: String = "",
    val driveZipFileId: String = "",
    val driveTripsCsvFileId: String = "",
    val driveFuelCsvFileId: String = "",
    val lastServiceOdoKm: Double? = null,
    val serviceIntervalKm: Int = 3000,
    val nextServiceDate: String = "",
    val insuranceExpiry: String = "",
    val pucExpiry: String = "",
    val mirrorWeatherAndCityToCluster: Boolean = false,
    val followMeHeadlampSec: Int = 20,
    val issWaitMs: Int = 5000,
    val tslAutoCancelEnabled: Boolean = true,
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
    val companionSupported: Boolean = false,
    val companionAssociated: Boolean = false,
    val coarseLocationGranted: Boolean = false,
    val weatherCity: String = "",
    val weatherTempC: Int? = null,
    val weatherLabel: String = "",
    val driveBackupInProgress: Boolean = false,
    val driveBackupNote: String = "",
    val authChallengeHex: String? = null,
    val lastCalibrationReply: String? = null,
    val lastGestureLabel: String? = null,
    val lastCaptureScreenshotAtMs: Long? = null,
    val lastSnapshotPath: String? = null,
    val activeRideSummary: RideRecord? = null,
    val lastTelemetrySnapshot: LastScooterSnapshot? = null,
    val rideHistory: List<RideRecord> = emptyList(),
    val fuelLogs: List<FuelFillEntry> = emptyList(),
    val fuelSummary: FuelSummaryStats = FuelSummaryStats(),
    val detectedRefuelJump: Pair<Int, Int>? = null,
    val logs: List<FrameLogEntry> = emptyList(),
    val settings: BridgeSettings = BridgeSettings(),
)

interface DialerNotificationObserver {
    fun onPosted(extracted: ExtractedCallNotification)
    fun onRemoved()
}

interface MediaControlObserver {
    fun dispatchCommand(command: ClusterMediaCommand): Boolean
}

object RideStateStore {
    private const val MAX_LOGS = 250
    private const val SNAPSHOT_SAVE_INTERVAL_MS = 15_000L

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    @Volatile
    private var dbHelper: RideDatabaseHelper? = null

    @Volatile
    private var dialerObserver: DialerNotificationObserver? = null

    @Volatile
    private var mediaControlObserver: MediaControlObserver? = null

    @Volatile
    private var lastSnapshotPersistAtMs: Long = 0L

    @Volatile
    private var lastPersistedSnapshot: LastScooterSnapshot? = null

    @Volatile
    private var manualDisconnectSuppress: Boolean = false

    fun setManualDisconnectSuppress(suppress: Boolean) {
        manualDisconnectSuppress = suppress
    }

    fun isManualDisconnectSuppressed(): Boolean = manualDisconnectSuppress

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
        val snapshot = PrefsStore.loadTelemetrySnapshot(context)
        lastPersistedSnapshot = snapshot
        _state.update {
            it.copy(
                settings = loaded,
                lastTelemetrySnapshot = snapshot ?: it.lastTelemetrySnapshot,
            )
        }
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

    fun dispatchDialerNotificationPosted(extracted: ExtractedCallNotification) {
        dialerObserver?.onPosted(extracted)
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
        GoogleDriveSyncScheduler.enqueuePostRideBackup(context)
    }

    fun deleteRide(context: Context, rideId: Long) {
        val db = ensureDatabase(context)
        db.deleteRide(rideId)
        refreshAnalyticsFromDb(db)
        GoogleDriveSyncScheduler.enqueuePostRideBackup(context)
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
        GoogleDriveSyncScheduler.enqueuePostRideBackup(context)
    }

    fun deleteFuelFill(context: Context, id: Long) {
        val db = ensureDatabase(context)
        val (fuels, summary) = db.deleteFuelEntry(id)
        _state.update { it.copy(fuelLogs = fuels, fuelSummary = summary) }
        GoogleDriveSyncScheduler.enqueuePostRideBackup(context)
    }

    fun attachPhotosToRide(context: Context, rideId: Long, uris: List<android.net.Uri>): Int {
        val copied = FuelioSyncManager.copyUserPhotosToAppStorage(context, uris)
        if (copied.isEmpty()) return 0
        val db = ensureDatabase(context)
        db.addRidePhotos(rideId, copied)
        refreshAnalyticsFromDb(db)
        GoogleDriveSyncScheduler.enqueuePostRideBackup(context)
        return copied.size
    }

    fun attachPhotosToFuel(context: Context, fuelId: Long, uris: List<android.net.Uri>): Int {
        val copied = FuelioSyncManager.copyUserPhotosToAppStorage(context, uris)
        if (copied.isEmpty()) return 0
        val db = ensureDatabase(context)
        val (fuels, summary) = db.addFuelPhotos(fuelId, copied)
        _state.update { it.copy(fuelLogs = fuels, fuelSummary = summary) }
        GoogleDriveSyncScheduler.enqueuePostRideBackup(context)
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

    fun updateTelemetry(telemetry: JupiterTelemetryState, context: Context? = null) {
        val now = System.currentTimeMillis()
        var snapshotToPersist: LastScooterSnapshot? = null
        _state.update { cur ->
            val merged = (cur.lastTelemetrySnapshot ?: LastScooterSnapshot()).mergeFrom(telemetry, now)
            if (context != null && merged.hasAnyMetric()) {
                val prev = lastPersistedSnapshot
                val odoChanged = merged.odometerKm != null &&
                    (prev?.odometerKm == null || kotlin.math.abs(merged.odometerKm - prev.odometerKm) >= 0.2)
                val fuelChanged = merged.fuelBars != null && merged.fuelBars != prev?.fuelBars
                val stale = now - lastSnapshotPersistAtMs >= SNAPSHOT_SAVE_INTERVAL_MS
                if (prev == null || odoChanged || fuelChanged || stale) {
                    snapshotToPersist = merged
                    lastPersistedSnapshot = merged
                    lastSnapshotPersistAtMs = now
                }
            }
            cur.copy(
                telemetry = telemetry,
                lastTelemetrySnapshot = if (merged.hasAnyMetric()) merged else cur.lastTelemetrySnapshot,
            )
        }
        if (context != null && snapshotToPersist != null) {
            PrefsStore.saveTelemetrySnapshot(context, snapshotToPersist!!)
        }
    }

    fun flushTelemetrySnapshot(context: Context) {
        val snap = _state.value.lastTelemetrySnapshot ?: return
        if (!snap.hasAnyMetric()) return
        lastPersistedSnapshot = snap
        lastSnapshotPersistAtMs = System.currentTimeMillis()
        PrefsStore.saveTelemetrySnapshot(context, snap)
    }

    fun setDriveBackupState(inProgress: Boolean, note: String) {
        _state.update {
            it.copy(
                driveBackupInProgress = inProgress,
                driveBackupNote = note,
            )
        }
    }

    fun setActiveNav(nav: ParsedNavStep?) {
        _state.update { it.copy(activeNav = nav) }
    }

    fun setNowPlaying(track: NowPlayingTrack?) {
        _state.update { it.copy(nowPlaying = track) }
    }

    fun setMediaControlObserver(observer: MediaControlObserver?) {
        mediaControlObserver = observer
    }

    fun getMediaControlObserver(): MediaControlObserver? = mediaControlObserver

    fun dispatchMediaControl(command: ClusterMediaCommand): Boolean =
        mediaControlObserver?.dispatchCommand(command) == true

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
        val hasCallLog = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED
        val hasContacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val hasSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarseLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val cdmSupported = dev.jupiter.xonnect.ble.ScooterCompanionSupport.isHardwareSupported(context)
        val cdmAssoc = dev.jupiter.xonnect.ble.ScooterCompanionSupport.isAssociated(
            context,
            _state.value.settings.savedAddress,
        )
        _state.update {
            it.copy(
                notificationAccessEnabled = notificationAccessEnabled,
                overlayPermissionGranted = overlay,
                fullScreenIntentGranted = fullScreen,
                batteryUnrestricted = unrestricted,
                callControlPermissionGranted = hasPhone && hasAnswer && hasCallLog && hasContacts,
                sendSmsPermissionGranted = hasSms,
                companionSupported = cdmSupported,
                companionAssociated = cdmAssoc,
                coarseLocationGranted = hasCoarseLoc,
            )
        }
    }

    fun updateWeatherPreview(city: String, tempC: Int, label: String) {
        _state.update {
            it.copy(
                weatherCity = city,
                weatherTempC = tempC,
                weatherLabel = label,
            )
        }
    }

    fun setAuthChallengeHex(hex: String?) {
        _state.update { it.copy(authChallengeHex = hex) }
    }

    fun setCalibrationReply(summary: String?) {
        _state.update { it.copy(lastCalibrationReply = summary) }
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
            appendAppSourceToClusterMusic = p.getBoolean("music_append_app_src", false),
            sendTrackTimeIn0x60 = p.getBoolean("music_track_time_0x60", false),
            voiceAssistToGoogleAssistant = p.getBoolean("voice_google_assistant", true),
            voiceAssistantTarget = VoiceAssistantTarget.fromId(p.getString("voice_target_id", null)),
            scooterButtonMode = ScooterButtonMode.fromId(
                p.getString("scooter_button_mode", ScooterButtonMode.MUSIC_PRIMARY.id),
            ),
            handlebarCallControlEnabled = p.getBoolean("handlebar_call_control", true),
            quickAutoSmsEnabled = p.getBoolean("quick_auto_sms", true),
            autoSmsOnMissedCall = p.getBoolean("auto_sms_missed", false),
            quickAutoSmsMessage = p.getString("quick_auto_sms_msg", CallControlManager.DEFAULT_AUTO_SMS)
                ?: CallControlManager.DEFAULT_AUTO_SMS,
            fuelPricePerLiter = Double.fromBits(
                p.getLong("fuel_price_bits", java.lang.Double.doubleToRawLongBits(RideRecord.DEFAULT_FUEL_PRICE_INR))
            ),
            riderName = p.getString("rider_name", "") ?: "",
            brightnessLevel = p.getInt("brightness", 4).coerceIn(1, 5),
            overspeedLimitKph = p.getInt("overspeed_limit_kph", 120).coerceIn(40, 120),
            findMyScooter = false,
            fuelioFolderUri = p.getString("fuelio_folder_uri", "") ?: "",
            fuelioCsvUri = p.getString("fuelio_csv_uri", "") ?: "",
            lastFuelioSyncSummary = p.getString("fuelio_sync_summary", "") ?: "",
            driveAutoBackupEnabled = p.getBoolean("drive_auto_backup", false),
            lastDriveBackupAtMs = p.getLong("drive_last_backup_ms", 0L),
            lastDriveBackupSummary = p.getString("drive_last_summary", "") ?: "",
            driveFolderId = p.getString("drive_folder_id", "") ?: "",
            driveZipFileId = p.getString("drive_zip_id", "") ?: "",
            driveTripsCsvFileId = p.getString("drive_trips_csv_id", "") ?: "",
            driveFuelCsvFileId = p.getString("drive_fuel_csv_id", "") ?: "",
            lastServiceOdoKm = if (p.contains("last_service_odo_bits")) {
                Double.fromBits(p.getLong("last_service_odo_bits", 0L))
            } else null,
            serviceIntervalKm = p.getInt("service_interval_km", 3000).coerceIn(500, 10_000),
            nextServiceDate = p.getString("next_service_date", "") ?: "",
            insuranceExpiry = p.getString("insurance_expiry", "") ?: "",
            pucExpiry = p.getString("puc_expiry", "") ?: "",
            mirrorWeatherAndCityToCluster = p.getBoolean("mirror_weather_city", false),
            followMeHeadlampSec = p.getInt("follow_me_sec", 20).coerceIn(10, 30),
            issWaitMs = p.getInt("iss_wait_ms", 5000).coerceIn(1000, 30_000),
            tslAutoCancelEnabled = p.getBoolean("tsl_auto_cancel", true),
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
            .putBoolean("music_append_app_src", s.appendAppSourceToClusterMusic)
            .putBoolean("music_track_time_0x60", s.sendTrackTimeIn0x60)
            .putBoolean("voice_google_assistant", s.voiceAssistToGoogleAssistant)
            .putString("voice_target_id", s.voiceAssistantTarget.id)
            .putString("scooter_button_mode", s.scooterButtonMode.id)
            .putBoolean("handlebar_call_control", s.handlebarCallControlEnabled)
            .putBoolean("quick_auto_sms", s.quickAutoSmsEnabled)
            .putBoolean("auto_sms_missed", s.autoSmsOnMissedCall)
            .putString("quick_auto_sms_msg", s.quickAutoSmsMessage)
            .putLong("fuel_price_bits", java.lang.Double.doubleToRawLongBits(s.fuelPricePerLiter))
            .putString("rider_name", s.riderName)
            .putInt("brightness", s.brightnessLevel)
            .putInt("overspeed_limit_kph", s.overspeedLimitKph)
            .putString("fuelio_folder_uri", s.fuelioFolderUri)
            .putString("fuelio_csv_uri", s.fuelioCsvUri)
            .putString("fuelio_sync_summary", s.lastFuelioSyncSummary)
            .putBoolean("drive_auto_backup", s.driveAutoBackupEnabled)
            .putLong("drive_last_backup_ms", s.lastDriveBackupAtMs)
            .putString("drive_last_summary", s.lastDriveBackupSummary)
            .putString("drive_folder_id", s.driveFolderId)
            .putString("drive_zip_id", s.driveZipFileId)
            .putString("drive_trips_csv_id", s.driveTripsCsvFileId)
            .putString("drive_fuel_csv_id", s.driveFuelCsvFileId)
            .apply {
                if (s.lastServiceOdoKm != null) {
                    putLong("last_service_odo_bits", java.lang.Double.doubleToRawLongBits(s.lastServiceOdoKm))
                } else {
                    remove("last_service_odo_bits")
                }
            }
            .putInt("service_interval_km", s.serviceIntervalKm)
            .putString("next_service_date", s.nextServiceDate)
            .putString("insurance_expiry", s.insuranceExpiry)
            .putString("puc_expiry", s.pucExpiry)
            .putBoolean("mirror_weather_city", s.mirrorWeatherAndCityToCluster)
            .putInt("follow_me_sec", s.followMeHeadlampSec)
            .putInt("iss_wait_ms", s.issWaitMs)
            .putBoolean("tsl_auto_cancel", s.tslAutoCancelEnabled)
            .apply()
    }

    fun wasCompanionAsked(context: Context, address: String): Boolean {
        if (address.isBlank()) return false
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val set = p.getStringSet("cdm_asked_addrs", emptySet()).orEmpty()
        return set.any { it.equals(address, ignoreCase = true) }
    }

    fun markCompanionAsked(context: Context, address: String, asked: Boolean) {
        if (address.isBlank()) return
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val next = p.getStringSet("cdm_asked_addrs", emptySet()).orEmpty().toMutableSet()
        if (asked) {
            next += address.uppercase(Locale.US)
        } else {
            next.removeAll { it.equals(address, ignoreCase = true) }
        }
        p.edit().putStringSet("cdm_asked_addrs", next).apply()
    }

    fun loadTelemetrySnapshot(context: Context): LastScooterSnapshot? {
        val p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val updatedAtMs = p.getLong("snap_updated_at_ms", 0L)
        if (updatedAtMs <= 0L) return null
        fun getNullableDouble(key: String): Double? =
            if (p.contains(key)) Double.fromBits(p.getLong(key, 0L)) else null
        fun getNullableInt(key: String): Int? =
            if (p.contains(key)) p.getInt(key, 0) else null
        val snap = LastScooterSnapshot(
            odometerKm = getNullableDouble("snap_odo_bits"),
            tripFKm = getNullableDouble("snap_trip_f_bits"),
            fuelBars = getNullableInt("snap_fuel_bars"),
            fuelReserve = p.getBoolean("snap_fuel_reserve", false),
            batteryVoltage = getNullableDouble("snap_battery_bits"),
            distanceToEmptyKm = getNullableInt("snap_dte_km"),
            averageFuelEconomyKmpl = getNullableInt("snap_afe_kmpl"),
            engineTempC = getNullableInt("snap_eng_temp_c"),
            intakeAirTempC = getNullableInt("snap_intake_temp_c"),
            issCount = getNullableInt("snap_iss_count"),
            isPowerMode = p.getBoolean("snap_power_mode", false),
            serviceReminderDue = p.getBoolean("snap_service_due", false),
            milCheckEngineOn = p.getBoolean("snap_mil_on", false),
            fuelSensorFailure = p.getBoolean("snap_fuel_fault", false),
            updatedAtMs = updatedAtMs,
        )
        return snap.takeIf { it.hasAnyMetric() }
    }

    fun saveTelemetrySnapshot(context: Context, s: LastScooterSnapshot) {
        val editor = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
        fun putNullableDouble(key: String, value: Double?) {
            if (value != null) editor.putLong(key, java.lang.Double.doubleToRawLongBits(value)) else editor.remove(key)
        }
        fun putNullableInt(key: String, value: Int?) {
            if (value != null) editor.putInt(key, value) else editor.remove(key)
        }
        putNullableDouble("snap_odo_bits", s.odometerKm)
        putNullableDouble("snap_trip_f_bits", s.tripFKm)
        putNullableInt("snap_fuel_bars", s.fuelBars)
        editor.putBoolean("snap_fuel_reserve", s.fuelReserve)
        putNullableDouble("snap_battery_bits", s.batteryVoltage)
        putNullableInt("snap_dte_km", s.distanceToEmptyKm)
        putNullableInt("snap_afe_kmpl", s.averageFuelEconomyKmpl)
        putNullableInt("snap_eng_temp_c", s.engineTempC)
        putNullableInt("snap_intake_temp_c", s.intakeAirTempC)
        putNullableInt("snap_iss_count", s.issCount)
        editor.putBoolean("snap_power_mode", s.isPowerMode)
        editor.putBoolean("snap_service_due", s.serviceReminderDue)
        editor.putBoolean("snap_mil_on", s.milCheckEngineOn)
        editor.putBoolean("snap_fuel_fault", s.fuelSensorFailure)
        editor.putLong("snap_updated_at_ms", s.updatedAtMs)
        editor.apply()
    }
}
