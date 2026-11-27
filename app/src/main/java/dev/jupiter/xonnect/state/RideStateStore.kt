package dev.jupiter.xonnect.state

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import dev.jupiter.xonnect.bridges.ParsedNavStep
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
    val riderName: String = "",
    val brightnessLevel: Int = 4,
    val findMyScooter: Boolean = false,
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
    val notificationAccessEnabled: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val authChallengeHex: String? = null,
    val lastGestureLabel: String? = null,
    val lastCaptureScreenshotAtMs: Long? = null,
    val lastSnapshotPath: String? = null,
    val logs: List<FrameLogEntry> = emptyList(),
    val settings: BridgeSettings = BridgeSettings(),
)

object RideStateStore {
    private const val MAX_LOGS = 250

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    fun loadPrefs(context: Context) {
        val loaded = PrefsStore.load(context)
        _state.update { it.copy(settings = loaded) }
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
        val pm = context.getSystemService(PowerManager::class.java)
        val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        _state.update {
            it.copy(
                notificationAccessEnabled = notificationAccessEnabled,
                overlayPermissionGranted = overlay,
                batteryUnrestricted = unrestricted,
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
            riderName = p.getString("rider_name", "") ?: "",
            brightnessLevel = p.getInt("brightness", 4).coerceIn(1, 5),
            findMyScooter = false,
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
            .putString("rider_name", s.riderName)
            .putInt("brightness", s.brightnessLevel)
            .apply()
    }
}
