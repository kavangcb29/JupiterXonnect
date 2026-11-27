package dev.jupiter.xonnect.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import dev.jupiter.xonnect.R
import dev.jupiter.xonnect.ble.ScooterBleTransport
import dev.jupiter.xonnect.ble.SilenceGapDetector
import dev.jupiter.xonnect.bridges.AssistantAndMediaDispatcher
import dev.jupiter.xonnect.bridges.RideNotificationListener
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import dev.jupiter.xonnect.protocol.ClusterSwitchAction
import dev.jupiter.xonnect.protocol.InboundEvent
import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import dev.jupiter.xonnect.protocol.JupiterTelemetryDecoder
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.OutboundPacketId
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.ui.MainActivity
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RideForegroundService : Service() {

    private val scopeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        RideStateStore.log(
            "ERR",
            "Service worker error: ${throwable.javaClass.simpleName}: ${throwable.message ?: "unknown"}",
        )
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + scopeExceptionHandler)
    private lateinit var transport: ScooterBleTransport
    private lateinit var dispatcher: AssistantAndMediaDispatcher
    private val silenceGap = SilenceGapDetector()

    private var wakeLock: PowerManager.WakeLock? = null
    private var collectorJob: Job? = null
    private var keepaliveJob: Job? = null
    private var hudJob: Job? = null
    private var reconnectJob: Job? = null

    private var lastSwitchByte: Int = 0
    private var reconnectAttempt: Int = 0
    private var manualDisconnect: Boolean = false
    private var initialGreetSent: Boolean = false
    private var musicTickIndex: Int = 0
    private var lastTrackKey: String = ""
    private var csvWriter: FileWriter? = null

    override fun onCreate() {
        super.onCreate()
        RideStateStore.loadPrefs(this)
        RideStateStore.setNotificationAccessEnabled(RideNotificationListener.isAccessEnabled(this))
        createNotificationChannel()
        try {
            startForeground(NOTIF_ID, buildNotification("JupiterXonnect idle"))
        } catch (se: SecurityException) {
            RideStateStore.log("SYS", "Missing BLE permission for foreground service: ${se.message}")
            stopSelf()
            return
        }

        dispatcher = AssistantAndMediaDispatcher(applicationContext)
        transport = ScooterBleTransport(applicationContext) { status ->
            onUnexpectedDisconnect(status)
        }
        startInboundCollector()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SCAN -> transport.startScan()
            ACTION_STOP_SCAN -> transport.stopScan()
            ACTION_CONNECT -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                val name = intent.getStringExtra(EXTRA_NAME)
                if (!address.isNullOrBlank()) {
                    connectToScooter(address, name)
                }
            }
            ACTION_DISCONNECT -> {
                manualDisconnect = true
                reconnectJob?.cancel()
                scope.launch {
                    stopLoops()
                    transport.disconnect()
                    releaseWakeLock()
                    closeRideCsv()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_APPLY_GREETING -> {
                val name = RideStateStore.state.value.settings.riderName
                if (name.isNotBlank() && transport.isReadyToWrite()) {
                    scope.launch {
                        transport.write(JupiterFrameBuilder.riderName0x52(name), "Rider Name ($name)")
                    }
                }
            }
            ACTION_APPLY_BRIGHTNESS -> {
                val lvl = RideStateStore.state.value.settings.brightnessLevel
                if (transport.isReadyToWrite()) {
                    scope.launch {
                        transport.write(JupiterFrameBuilder.brightness0x5AF1(lvl), "Brightness ($lvl)")
                    }
                }
            }
            ACTION_TRIGGER_ASSISTANT -> dispatcher.triggerGoogleAssistant("In-App Trigger")
            ACTION_SEND_TEST_NAV -> {
                scope.launch {
                    val navText = JupiterFrameBuilder.navText0x4F("MG Road Test")
                    val navCtrl = JupiterFrameBuilder.navControl0x5A4E(350, 8, 2400, 0)
                    if (transport.isReadyToWrite()) {
                        transport.write(navText, "Test Nav Text")
                        delay(150)
                        transport.write(navCtrl, "Test Nav Control")
                    } else {
                        if (RideStateStore.state.value.activeNav == null) {
                            RideStateStore.setActiveNav(
                                dev.jupiter.xonnect.bridges.ParsedNavStep(
                                    sourcePackage = "dev.jupiter.xonnect.test",
                                    distanceToTurnMeters = 350,
                                    etaMinutes = 40,
                                    remainingMeters = 2400,
                                    pictogramId = 8,
                                    instructionText = "Slight right onto MG Road Test",
                                    streetText = "MG Road Test",
                                )
                            )
                        }
                        RideStateStore.log("TX", "Offline preview Nav 0x4F (connect scooter to send)", navText)
                        RideStateStore.log("TX", "Offline preview Nav 0x5A4E", navCtrl)
                    }
                }
            }
            ACTION_SEND_TEST_MUSIC -> {
                scope.launch {
                    val existing = RideStateStore.state.value.nowPlaying
                    val row1Text = existing?.title?.takeIf { it.isNotBlank() } ?: "Now Playing"
                    val row2Text = existing?.artist?.takeIf { it.isNotBlank() } ?: "Apple Music OK"
                    val row1 = JupiterFrameBuilder.textRow1_0x4C(row1Text)
                    val row2 = JupiterFrameBuilder.textRow2_0x63(row2Text)
                    if (transport.isReadyToWrite()) {
                        transport.write(row1, "Test Music Row 1")
                        delay(120)
                        transport.write(row2, "Test Music Row 2")
                    } else {
                        if (existing == null) {
                            RideStateStore.setNowPlaying(
                                dev.jupiter.xonnect.state.NowPlayingTrack(
                                    title = row1Text,
                                    artist = row2Text,
                                    album = "Preview",
                                    sourcePackage = "dev.jupiter.xonnect.test",
                                    isPlaying = false,
                                )
                            )
                        }
                        RideStateStore.log("TX", "Offline preview Music 0x4C (connect scooter to send)", row1)
                        RideStateStore.log("TX", "Offline preview Music 0x63", row2)
                    }
                }
            }
            ACTION_RESUME_LAST -> {
                val s = RideStateStore.state.value.settings
                if (s.savedAddress.isNotBlank() && s.autoReconnect) {
                    connectToScooter(s.savedAddress, s.savedName)
                }
            }
            ACTION_SAMPLE_ECU -> loadSampleEcuFrames()
        }
        return START_STICKY
    }

    private fun loadSampleEcuFrames() {
        val sampleFrames = listOf(
            // 0x10 Primary: 24 kph, Odo 8542.4 km (0x014DB0), Fuel 3 bars, Avg 22, Eco, Top 58, Throttle 15 (7.5%), IG On (128), TripF 3.8 km, 3521 RPM
            byteArrayOf(
                0x5A, 0x10, 24, 0x01, 0x4D, 0xB0.toByte(), 0x03, 22, 0x00, 58, 15,
                0x31, 0x80.toByte(), 0x00, 0x00, 0x00, 38, 0x0D, 0xC1.toByte(), 0xFF.toByte(),
            ),
            // 0x11 Diagnostics: Service=0, SW=1, Model=163, Theme=2, CaptureSS=1
            byteArrayOf(
                0x5A, 0x11, 0x00, 0x00, 0x00, 0x00, 0x08, 1, 0x00, 163.toByte(), 0x00,
                0x00, 0x00, 0x00, 2, 0x00, 0x00, 0x01, 0x00, 0xFF.toByte(),
            ),
            // 0x18 ECU Engine: Load 18, AccumInj 412, MAP 42, BaroU714 101, Intake 95 (55C), Eng 131 (91C), InjTime 1280 us (0x0500), Batt 139 (13.9V), Run 420s, Dist 11, Vol 320
            byteArrayOf(
                0x5A, 0x18, 18, 0x01, 0x9C.toByte(), 42, 101, 95, 131.toByte(), 0x05, 0x00,
                139.toByte(), 0x01, 0xA4.toByte(), 0x00, 11, 0x01, 0x40, 0x00, 0xFF.toByte(),
            ),
            // 0x19 Economy & iSS: ISS dur 92, OTA 2, AFE 52 km/L, IFE 58 km/L, DTE 165 km, ISS count 4
            byteArrayOf(
                0x5A, 0x19, 0x00, 0x00, 92, 2, 0x00, 0x00, 52, 58, 0x00,
                0x00, 165.toByte(), 0x00, 0x00, 0x00, 0x00, 4, 0x00, 0xFF.toByte(),
            ),
        )
        var state = RideStateStore.state.value.telemetry
        sampleFrames.forEach { raw ->
            val evt = JupiterTelemetryDecoder.decode(raw, state)
            if (evt is InboundEvent.TelemetryUpdated) {
                state = evt.state
                RideStateStore.log("RX", "Sample ECU frame 0x${"%02X".format(evt.dataId)}", raw)
                if (evt.screenshotRequested) {
                    val name = RideStateStore.state.value.connectedName ?: "2025 Jupiter 125 (Sample)"
                    RideSnapshotExporter.saveSnapshot(applicationContext, state, name)
                }
            }
        }
        RideStateStore.updateTelemetry(state)
    }

    private fun connectToScooter(address: String, name: String?) {
        manualDisconnect = false
        reconnectAttempt = 0
        reconnectJob?.cancel()
        initialGreetSent = false
        silenceGap.reset()
        transport.stopScan()
        acquireWakeLock()

        RideStateStore.updateSettings(this) {
            it.copy(savedAddress = address, savedName = name ?: it.savedName)
        }

        if (!transport.connect(address, name)) {
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Bluetooth off or bad address")
            return
        }
        updateNotification("Connecting to ${name ?: address}...")
        startLoops()
    }

    private fun startInboundCollector() {
        collectorJob?.cancel()
        collectorJob = scope.launch {
            transport.inboundFrames.collect { raw ->
                val cur = RideStateStore.state.value.telemetry
                when (val event = JupiterTelemetryDecoder.decode(raw, cur)) {
                    is InboundEvent.TelemetryUpdated -> {
                        RideStateStore.updateTelemetry(event.state)
                        appendRideCsv(event.state)

                        if (event.screenshotRequested) {
                            RideStateStore.log("RX", "Cluster Capture Screenshot triggered (0x11[17])", raw)
                            val name = RideStateStore.state.value.connectedName ?: "2025 Jupiter 125"
                            RideSnapshotExporter.saveSnapshot(applicationContext, event.state, name)
                        }

                        if (event.dataId == 0x10) {
                            val gesture = silenceGap.onTelemetryFrame()
                            if (gesture == SilenceGapDetector.Gesture.DOUBLE_TAP ||
                                gesture == SilenceGapDetector.Gesture.LONG_HOLD
                            ) {
                                if (RideStateStore.state.value.settings.voiceAssistToGoogleAssistant) {
                                    dispatcher.triggerGoogleAssistant(gesture.label)
                                }
                            }
                            val sw = raw[12].toInt() and 0xFF
                            if (event.switchAction != null && sw != lastSwitchByte) {
                                dispatcher.handleSwitchAction(
                                    event.switchAction,
                                    RideStateStore.state.value.settings.voiceAssistToGoogleAssistant,
                                )
                            }
                            lastSwitchByte = sw
                        }
                    }
                    is InboundEvent.MediaCommand -> dispatcher.handleMediaCommand(event.command)
                    is InboundEvent.AuthChallengeDetected -> {
                        RideStateStore.setAuthChallengeHex(event.challengeHex)
                        RideStateStore.log("RX", "Auth challenge 0x9AF2 detected (logged only)", raw)
                    }
                    is InboundEvent.DocTransferRequest -> {
                        RideStateStore.log("RX", "Doc request pic=${event.picNo} frame=${event.frameNo}", raw)
                    }
                    is InboundEvent.UnmappedFrame -> {
                        RideStateStore.log(
                            "RX",
                            "Frame 0x${"%02X".format(event.startByte)} 0x${"%02X".format(event.dataId)}",
                            raw,
                        )
                    }
                    null -> Unit
                }
            }
        }
    }

    private fun startLoops() {
        keepaliveJob?.cancel()
        hudJob?.cancel()

        // 2.0s keepalive ping loop + RSSI & single-tap gesture checks
        keepaliveJob = scope.launch {
            var ticks = 0
            while (isActive) {
                if (transport.isReadyToWrite()) {
                    if (!initialGreetSent) {
                        openRideCsv()
                        updateNotification("Connected to ${RideStateStore.state.value.connectedName ?: "Jupiter 125"}")
                    }

                    val ping = JupiterFrameBuilder.keepalive0x4A(
                        signalLevel = readSignalBucket(),
                        batteryPercent = readBatteryPercent(),
                        findMe = RideStateStore.state.value.settings.findMyScooter,
                    )
                    val pingOk = transport.write(ping, "Keepalive 0x4A")
                    if (!pingOk) {
                        RideStateStore.log("SYS", "Keepalive 0x4A write rejected by GATT")
                    }

                    if (!initialGreetSent) {
                        initialGreetSent = true
                        val s = RideStateStore.state.value.settings
                        if (s.riderName.isNotBlank()) {
                            delay(150)
                            transport.write(JupiterFrameBuilder.riderName0x52(s.riderName), "Greeting")
                        }
                    }

                    if (ticks % 7 == 0) transport.readRssi()
                    ticks++
                }

                silenceGap.checkCoalescedSingleTap()?.let { g ->
                    RideStateStore.setLastGesture(g.label)
                }
                delay(if (transport.isReadyToWrite()) 2_000L else 120L)
            }
        }

        // 1.2s HUD loop: prioritizes Navigation when active, otherwise mirrors Now Playing music.
        hudJob = scope.launch {
            var tick = 0
            while (isActive) {
                if (transport.isReadyToWrite() && initialGreetSent) {
                    val state = RideStateStore.state.value
                    val nav = state.activeNav
                    val music = state.nowPlaying

                    if (state.settings.mirrorNavigation && nav != null) {
                        val compressed = nav.clusterLine
                        val lineText = JupiterTextSanitizer.rollingWindow(compressed, 17, tick)
                        transport.write(JupiterFrameBuilder.navText0x4F(lineText), "Nav Text: $lineText")
                        delay(150)
                        transport.write(
                            JupiterFrameBuilder.navControl0x5A4E(
                                distanceToTurnMeters = nav.distanceToTurnMeters,
                                etaMinutes = nav.etaMinutes,
                                remainingTripMeters = nav.remainingMeters,
                                pictogramId = nav.pictogramId,
                            ),
                            "Nav Control (${nav.distanceToTurnMeters}m)",
                        )
                        delay(1_050L)
                    } else if (state.settings.mirrorMusicTextRows && music != null) {
                        val key = "${music.title}|${music.artist}|${music.isPlaying}"
                        if (key != lastTrackKey) {
                            musicTickIndex = 0
                            lastTrackKey = key
                        }
                        val cleanTitle = JupiterTextSanitizer.sanitize(music.title, maxBytes = 64)
                        val prefix = if (music.isPlaying) "" else "PAUSED "
                        val row1 = JupiterTextSanitizer.rollingWindow("$prefix$cleanTitle", 17, musicTickIndex)
                        val row2 = JupiterTextSanitizer.rollingWindow(
                            JupiterTextSanitizer.sanitize(music.artist, maxBytes = 64),
                            17,
                            musicTickIndex,
                        )
                        transport.write(JupiterFrameBuilder.textRow1_0x4C(row1), "Music R1: $row1")
                        delay(120)
                        if (row2.isNotBlank()) {
                            transport.write(JupiterFrameBuilder.textRow2_0x63(row2), "Music R2: $row2")
                        }
                        if (state.settings.sendExperimentalNativeMedia) {
                            delay(100)
                            transport.write(
                                JupiterFrameBuilder.playPauseState0x60(music.isPlaying),
                                "Native PlayState",
                            )
                            delay(100)
                            transport.write(
                                JupiterFrameBuilder.mediaMeta(OutboundPacketId.MEDIA_TITLE_OR_ALBUM, cleanTitle),
                                "Native Title 0x61",
                            )
                            if (music.artist.isNotBlank()) {
                                delay(100)
                                transport.write(
                                    JupiterFrameBuilder.mediaMeta(OutboundPacketId.MEDIA_ARTIST_NEW, music.artist),
                                    "Native Artist 0x65",
                                )
                            }
                        }
                        musicTickIndex++
                        delay(2_200L)
                    } else {
                        delay(1_000L)
                    }
                    tick++
                } else {
                    delay(800L)
                }
            }
        }
    }

    private fun stopLoops() {
        keepaliveJob?.cancel()
        hudJob?.cancel()
        keepaliveJob = null
        hudJob = null
    }

    private fun onUnexpectedDisconnect(status: Int) {
        stopLoops()
        closeRideCsv()
        val settings = RideStateStore.state.value.settings
        if (manualDisconnect || !settings.autoReconnect || settings.savedAddress.isBlank()) {
            releaseWakeLock()
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Link dropped (status $status)")
            updateNotification("Disconnected")
            return
        }

        val backoffSec = listOf(2, 5, 10, 20, 30, 60)[reconnectAttempt.coerceAtMost(5)]
        reconnectAttempt++
        RideStateStore.setConnection(
            ConnectionState.RECONNECTING,
            note = "Dropped (status=$status). Reconnecting in ${backoffSec}s...",
        )
        updateNotification("Reconnecting in ${backoffSec}s...")

        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(backoffSec * 1000L)
            if (!manualDisconnect) {
                initialGreetSent = false
                if (transport.connect(settings.savedAddress, settings.savedName)) {
                    startLoops()
                } else {
                    onUnexpectedDisconnect(-1)
                }
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JupiterXonnect:BleLink").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun readBatteryPercent(): Int {
        val bm = getSystemService(BatteryManager::class.java) ?: return 80
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (pct in 1..100) pct else 80
    }

    private fun readSignalBucket(): Int = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return@runCatching 3
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching 0
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) 4 else 2
    }.getOrDefault(3)

    private fun openRideCsv() {
        runCatching {
            closeRideCsv()
            val dir = File(getExternalFilesDir(null), "logs").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(dir, "ride_$stamp.csv")
            csvWriter = FileWriter(file, true).apply {
                appendLine(
                    "timestamp_ms,speed_kph,rpm,odo_km,tripf_km,fuel_bars,dte_km,afe_kmpl,ife_kmpl," +
                        "battery_v,throttle_pct,engine_load,inj_time_us,engine_temp_c,engine_temp_raw," +
                        "intake_temp_c,intake_temp_raw,mil_on,mil_blink,isg_blink,iss_count,capture_ss"
                )
                flush()
            }
        }
    }

    private fun appendRideCsv(t: JupiterTelemetryState) {
        val w = csvWriter ?: return
        runCatching {
            w.appendLine(
                "${t.lastFrameAtMs},${t.speedKph ?: ""},${t.engineRpm ?: ""},${t.odometerKm ?: ""}," +
                    "${t.tripFKm ?: ""},${t.fuelBars ?: ""},${t.distanceToEmptyKm ?: ""}," +
                    "${t.averageFuelEconomyKmpl ?: ""},${t.instantFuelEconomyKmpl ?: ""}," +
                    "${t.batteryVoltage ?: ""},${t.throttlePercent ?: ""},${t.engineLoad ?: ""}," +
                    "${t.fuelInjectionTimeUs ?: ""},${t.engineTempC ?: ""},${t.engineTempRaw ?: ""}," +
                    "${t.intakeAirTempC ?: ""},${t.intakeAirTempRaw ?: ""},${t.milCheckEngineOn}," +
                    "${t.milBlinkCode ?: ""},${t.isgBlinkCode ?: ""},${t.issCount ?: ""},${t.captureScreenshotFlag ?: ""}"
            )
            w.flush()
        }
    }

    private fun closeRideCsv() {
        runCatching { csvWriter?.close() }
        csvWriter = null
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "JupiterXonnect BLE Bridge",
            NotificationManager.IMPORTANCE_LOW,
        )
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("JupiterXonnect")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        stopLoops()
        closeRideCsv()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "jupiter_xonnect_ble"
        private const val NOTIF_ID = 12501

        const val ACTION_SCAN = "dev.jupiter.xonnect.SCAN"
        const val ACTION_STOP_SCAN = "dev.jupiter.xonnect.STOP_SCAN"
        const val ACTION_CONNECT = "dev.jupiter.xonnect.CONNECT"
        const val ACTION_DISCONNECT = "dev.jupiter.xonnect.DISCONNECT"
        const val ACTION_APPLY_GREETING = "dev.jupiter.xonnect.GREETING"
        const val ACTION_APPLY_BRIGHTNESS = "dev.jupiter.xonnect.BRIGHTNESS"
        const val ACTION_TRIGGER_ASSISTANT = "dev.jupiter.xonnect.ASSISTANT"
        const val ACTION_SEND_TEST_NAV = "dev.jupiter.xonnect.TEST_NAV"
        const val ACTION_SEND_TEST_MUSIC = "dev.jupiter.xonnect.TEST_MUSIC"
        const val ACTION_RESUME_LAST = "dev.jupiter.xonnect.RESUME_LAST"
        const val ACTION_SAMPLE_ECU = "dev.jupiter.xonnect.SAMPLE_ECU"

        const val EXTRA_ADDRESS = "address"
        const val EXTRA_NAME = "name"

        fun sendAction(context: Context, action: String, address: String? = null, name: String? = null) {
            val intent = Intent(context, RideForegroundService::class.java).apply {
                this.action = action
                if (address != null) putExtra(EXTRA_ADDRESS, address)
                if (name != null) putExtra(EXTRA_NAME, name)
            }
            context.startForegroundService(intent)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = dev.jupiter.xonnect.state.PrefsStore.load(context)
        if (prefs.autoReconnect && prefs.savedAddress.isNotBlank()) {
            RideForegroundService.sendAction(context, RideForegroundService.ACTION_RESUME_LAST)
        }
    }
}
