package dev.jupiter.xonnect.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.R
import dev.jupiter.xonnect.backup.GoogleDriveSyncScheduler
import dev.jupiter.xonnect.ble.ScooterBleTransport
import dev.jupiter.xonnect.ble.ScooterCompanionSupport
import dev.jupiter.xonnect.bridges.RideNotificationListener
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import dev.jupiter.xonnect.calls.CallClusterSender
import dev.jupiter.xonnect.calls.CallControlManager
import dev.jupiter.xonnect.calls.CallPhase
import dev.jupiter.xonnect.calls.ExtractedCallNotification
import dev.jupiter.xonnect.data.ActiveRideAccumulator
import dev.jupiter.xonnect.data.MaintenanceReminderScheduler
import dev.jupiter.xonnect.data.RefuelJumpDetector
import dev.jupiter.xonnect.nav.NavClusterSender
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.protocol.ClusterSwitchAction
import dev.jupiter.xonnect.protocol.InboundEvent
import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import dev.jupiter.xonnect.protocol.JupiterTelemetryDecoder
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.OutboundPacketId
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.DialerNotificationObserver
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.ui.MainActivity
import dev.jupiter.xonnect.voice.HandlebarSwitchRouter
import dev.jupiter.xonnect.voice.VoiceAssistantLauncher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val clusterFrameLock = Mutex()
    private lateinit var transport: ScooterBleTransport
    private lateinit var navSender: NavClusterSender
    private lateinit var callControlManager: CallControlManager
    private lateinit var callSender: CallClusterSender
    private lateinit var voiceLauncher: VoiceAssistantLauncher
    private lateinit var switchRouter: HandlebarSwitchRouter
    private lateinit var phoneStatusProvider: PhoneStatusTelemetryProvider
    private val refuelDetector = RefuelJumpDetector()

    private var wakeLock: PowerManager.WakeLock? = null
    private var collectorJob: Job? = null
    private var keepaliveJob: Job? = null
    private var hudJob: Job? = null
    private var reconnectJob: Job? = null
    private var fastHandshakeJob: Job? = null

    @Volatile
    private var reconnectAttempt: Int = 0
    @Volatile
    private var manualDisconnect: Boolean = false
    @Volatile
    private var initialGreetSent: Boolean = false
    @Volatile
    private var lastWeatherSentAtMs: Long = 0L
    @Volatile
    private var findMeTicksRemaining: Int = 0
    private var musicTickIndex: Int = 0
    private var lastTrackKey: String = ""
    private val csvLock = Any()
    private var csvWriter: FileWriter? = null
    private var currentCsvPath: String = ""
    private var lastRoutineCsvWriteAtMs: Long = 0L
    @Volatile
    private var lastInboundFrameElapsedMs: Long = 0L
    @Volatile
    private var rxWatchdogNudged: Boolean = false
    private var activeRide: ActiveRideAccumulator? = null
    private var lastRideCheckpointAtMs: Long = 0L
    private var foregroundStarted: Boolean = false

    override fun onCreate() {
        super.onCreate()
        RideStateStore.loadPrefs(this)
        RideStateStore.refreshSystemReadiness(this, RideNotificationListener.isAccessEnabled(this))
        RideNotificationListener.requestRebind(applicationContext)
        MaintenanceReminderScheduler.evaluateAndSchedule(applicationContext)
        createNotificationChannel()
        scope.launch {
            val imported = dev.jupiter.xonnect.data.FuelioSyncManager.importLegacyRideCsvLogs(applicationContext)
            if (imported > 0) {
                RideStateStore.reloadFromDatabase(applicationContext)
            }
        }

        phoneStatusProvider = PhoneStatusTelemetryProvider(applicationContext)
        callControlManager = CallControlManager(applicationContext)
        callControlManager.start()
        RideStateStore.setDialerObserver(object : DialerNotificationObserver {
            override fun onPosted(extracted: ExtractedCallNotification) {
                callControlManager.onCallNotificationPosted(extracted)
            }

            override fun onRemoved() {
                callControlManager.onCallNotificationRemoved()
            }
        })

        voiceLauncher = VoiceAssistantLauncher(applicationContext)
        switchRouter = HandlebarSwitchRouter(scope, callControlManager, voiceLauncher)
        transport = ScooterBleTransport(applicationContext) { status ->
            onUnexpectedDisconnect(status)
        }.also { ble ->
            ble.onGattReady = {
                triggerFastConnectHandshake()
            }
        }
        navSender = NavClusterSender(transport, clusterFrameLock)
        callSender = CallClusterSender(transport, clusterFrameLock)
        startInboundCollector()

        val hasBleConnect = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (hasBleConnect) {
            try {
                startForeground(NOTIF_ID, buildNotification("JupiterXonnect idle"))
                foregroundStarted = true
            } catch (se: SecurityException) {
                foregroundStarted = false
                RideStateStore.log("SYS", "Foreground service deferred until BLE permission granted: ${se.message}")
            }
        } else {
            RideStateStore.log("SYS", "Running in preview mode until Bluetooth permission is granted")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                startForeground(NOTIF_ID, buildNotification("JupiterXonnect idle"))
                foregroundStarted = true
            }
        }
        callControlManager.start()
        when (intent?.action) {
            ACTION_CONNECT -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                val name = intent.getStringExtra(EXTRA_NAME)
                if (!address.isNullOrBlank()) {
                    connectToScooter(address, name)
                }
            }
            ACTION_CONNECT_NOW -> {
                val s = RideStateStore.state.value.settings
                val targetAddr = s.savedAddress.takeIf { it.isNotBlank() }
                    ?: RideStateStore.state.value.connectedAddress
                val targetName = s.savedName.takeIf { it.isNotBlank() }
                    ?: RideStateStore.state.value.connectedName
                if (!targetAddr.isNullOrBlank()) {
                    RideStateStore.log("SYS", "Manual Connect Now requested (cancelling reconnect backoff)")
                    connectToScooter(targetAddr, targetName)
                } else {
                    RideStateStore.setManualDisconnectSuppress(false)
                    transport.startScan()
                }
            }
            ACTION_SCAN -> {
                RideStateStore.setManualDisconnectSuppress(false)
                transport.startScan()
            }
            ACTION_STOP_SCAN -> transport.stopScan()
            ACTION_DISCONNECT -> {
                manualDisconnect = true
                RideStateStore.setManualDisconnectSuppress(true)
                reconnectJob?.cancel()
                scope.launch {
                    finalizeAndPersistActiveRide()
                    stopLoops()
                    transport.disconnect()
                    releaseWakeLock()
                    closeRideCsv(clearPath = true)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    foregroundStarted = false
                    stopSelf()
                }
            }
            ACTION_APPLY_GREETING -> {
                val name = RideStateStore.state.value.settings.riderName
                if (name.isNotBlank() && transport.isReadyToWrite()) {
                    scope.launch {
                        clusterFrameLock.withLock {
                            transport.write(JupiterFrameBuilder.riderName0x52(name), "Rider Name ($name)")
                        }
                    }
                }
            }
            ACTION_APPLY_BRIGHTNESS -> {
                val lvl = RideStateStore.state.value.settings.brightnessLevel
                if (transport.isReadyToWrite()) {
                    scope.launch {
                        clusterFrameLock.withLock {
                            transport.write(JupiterFrameBuilder.brightness0x5AF1(lvl), "Brightness ($lvl)")
                        }
                    }
                }
            }
            ACTION_READ_CALIBRATION -> {
                val id = intent.getIntExtra(EXTRA_CALIB_ID, JupiterFrameBuilder.CALIBRATION_ID_FOLLOW_ME_HEADLAMP)
                if (transport.isReadyToWrite()) {
                    scope.launch {
                        val frame = JupiterFrameBuilder.calibrationRead0x73(id)
                        clusterFrameLock.withLock {
                            transport.write(frame, "Calibration Read id=$id")
                        }
                    }
                } else {
                    RideStateStore.setCalibrationReply("Not connected — connect to scooter to read id=$id")
                    RideStateStore.log("SYS", "Calibration Read skipped (offline, id=$id)")
                }
            }
            ACTION_SEND_CALIBRATION -> {
                val id = intent.getIntExtra(EXTRA_CALIB_ID, JupiterFrameBuilder.CALIBRATION_ID_FOLLOW_ME_HEADLAMP)
                val value = intent.getIntExtra(EXTRA_CALIB_VALUE, 20)
                if (transport.isReadyToWrite()) {
                    scope.launch {
                        val frame = if (id == JupiterFrameBuilder.CALIBRATION_ID_FOLLOW_ME_HEADLAMP) {
                            JupiterFrameBuilder.followMeHeadlamp0x73(value)
                        } else {
                            JupiterFrameBuilder.calibrationUpdate0x73(id, value)
                        }
                        clusterFrameLock.withLock {
                            transport.write(frame, "Calibration Write id=$id val=$value")
                        }
                    }
                } else {
                    RideStateStore.setCalibrationReply("Not connected — connect to scooter to write id=$id")
                    RideStateStore.log("SYS", "Calibration Write skipped (offline, id=$id val=$value)")
                }
            }
            ACTION_REFRESH_WEATHER -> {
                scope.launch {
                    val optIn = RideStateStore.state.value.settings.mirrorWeatherAndCityToCluster
                    val w = phoneStatusProvider.refreshWeatherIfNeeded(optIn, force = true)
                    if (w != null && transport.isReadyToWrite()) {
                        sendWeatherFramesToCluster(w)
                    }
                }
            }
            ACTION_TRIGGER_ASSISTANT -> voiceLauncher.launchAssistant(
                source = "In-App Voice Button",
                target = RideStateStore.state.value.settings.voiceAssistantTarget,
                bypassCooldown = true,
            )
            ACTION_SEND_TEST_NAV -> scope.launch { navSender.sendTestStep() }
            ACTION_CLEAR_NAV -> scope.launch {
                RideStateStore.setActiveNav(null)
                navSender.clearIfNeeded()
                RideStateStore.log("SYS", "Cleared Navigation HUD")
            }
            ACTION_SEND_TEST_MUSIC -> {
                scope.launch {
                    val existing = RideStateStore.state.value.nowPlaying
                    val row1Text = existing?.title?.takeIf { it.isNotBlank() } ?: "Now Playing"
                    val row2Text = existing?.artist?.takeIf { it.isNotBlank() } ?: "Apple Music OK"
                    val vol = readMediaVolumePercent()
                    val isPlaying = existing?.isPlaying == true
                    val curPosMs = existing?.positionMs ?: 0L
                    val durMs = existing?.durationMs ?: 0L
                    val useTime0x60 = RideStateStore.state.value.settings.sendTrackTimeIn0x60
                    val titleFrame = JupiterFrameBuilder.musicTitle0x62(row1Text)
                    val artistFrame = JupiterFrameBuilder.musicArtist0x63(row2Text)
                    val playFrame = JupiterFrameBuilder.playPauseState0x60(
                        isPlaying = isPlaying,
                        volumePercent = vol,
                        positionMs = curPosMs,
                        durationMs = durMs,
                        includeTrackProgress = useTime0x60,
                    )
                    if (transport.isReadyToWrite()) {
                        writeClusterMusicFrames(
                            title = row1Text,
                            artist = row2Text,
                            album = existing?.album.orEmpty(),
                            isPlaying = isPlaying,
                            volumePercent = vol,
                            sendAlbum = RideStateStore.state.value.settings.sendExperimentalNativeMedia,
                            positionMs = curPosMs,
                            durationMs = durMs,
                            includeTrackProgress = useTime0x60,
                        )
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
                        RideStateStore.log("TX", "Offline preview Music 0x62 Title (connect scooter to send)", titleFrame)
                        RideStateStore.log("TX", "Offline preview Music 0x63 Artist", artistFrame)
                        RideStateStore.log("TX", "Offline preview Music 0x60 State", playFrame)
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
            ACTION_SIMULATE_CALL -> callControlManager.triggerSimulatedCall()
            ACTION_ACCEPT_CALL -> switchRouter.handleDirectSwitchAction(ClusterSwitchAction.CALL_ACCEPT, "In-App Accept")
            ACTION_REJECT_CALL -> callControlManager.rejectCall(sendAutoSms = false)
            ACTION_REJECT_CALL_SMS -> callControlManager.rejectCall(sendAutoSms = true)
            ACTION_CLEAR_CALL -> callControlManager.clearCallState()
            ACTION_MEDIA_COMMAND -> {
                val cmdName = intent.getStringExtra(EXTRA_MEDIA_CMD)
                val cmd = runCatching { cmdName?.let { ClusterMediaCommand.valueOf(it) } }.getOrNull()
                if (cmd != null) {
                    voiceLauncher.dispatchMediaCommand(cmd)
                }
            }
            ACTION_REFRESH_CALL_LISTENER -> {
                callControlManager.start()
                RideStateStore.refreshSystemReadiness(this, RideNotificationListener.isAccessEnabled(this))
            }
            null -> {
                // Service restarted by START_STICKY after background memory pressure: resume link if enabled.
                val s = RideStateStore.state.value.settings
                if (s.savedAddress.isNotBlank() && s.autoReconnect &&
                    RideStateStore.state.value.connectionState == ConnectionState.DISCONNECTED
                ) {
                    RideStateStore.log("SYS", "Service restarted -> auto-resuming ${s.savedAddress}")
                    connectToScooter(s.savedAddress, s.savedName)
                }
            }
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
        RideStateStore.setManualDisconnectSuppress(false)
        reconnectAttempt = 0
        reconnectJob?.cancel()
        initialGreetSent = false
        navSender.resetOnDisconnect()
        callSender.resetOnDisconnect()
        switchRouter.reset()
        // Keep ONE trip session across scooter key-off/on cycles until user hits Disconnect or switches scooter.
        val staleRide = activeRide?.let { it.scooterAddress != address } ?: false
        if (staleRide) {
            finalizeAndPersistActiveRideSync()
        }
        // Release any stale wake-lock before starting connect; wake-lock is held ONLY while GATT link is live.
        releaseWakeLock()
        transport.stopScan()
        transport.stopPassiveWakeScan()

        RideStateStore.updateSettings(this) {
            it.copy(savedAddress = address, savedName = name ?: it.savedName)
        }
        ScooterCompanionSupport.startObserving(applicationContext, address)

        if (!transport.connect(address, name)) {
            releaseWakeLock()
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Bluetooth off or bad address")
            return
        }
        updateNotification("Connecting to ${name ?: address}...")
        startLoops()
    }

    /**
     * Immediate post-CCCD handshake (`jupiter-iq` 10.9s silent-drop guard): sends `0x5B 0x4A` + `0x5B 0x52`
     * + optional opt-in weather (`0x5C`/`0x5D`) within ~30ms of CCCD readiness and replays active Maps/Call/Media.
     */
    private fun triggerFastConnectHandshake() {
        fastHandshakeJob?.cancel()
        fastHandshakeJob = scope.launch {
            acquireWakeLock()
            reconnectAttempt = 0
            lastInboundFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
            rxWatchdogNudged = false
            openRideCsv()
            updateNotification("Connected to ${RideStateStore.state.value.connectedName ?: "Jupiter 125"}")

            val settings = RideStateStore.state.value.settings
            if (settings.mirrorWeatherAndCityToCluster) {
                phoneStatusProvider.refreshWeatherIfNeeded(optInEnabled = true, force = false)
            }

            if (!initialGreetSent && transport.isReadyToWrite()) {
                val ping = buildKeepaliveFrame(settings)
                val ok = clusterFrameLock.withLock {
                    if (!transport.isReadyToWrite()) return@withLock false
                    transport.write(ping, "Keepalive 0x4A (Fast Handshake)")
                }
                if (ok) {
                    initialGreetSent = true
                    if (settings.riderName.isNotBlank()) {
                        delay(150)
                        clusterFrameLock.withLock {
                            if (transport.isReadyToWrite()) {
                                transport.write(JupiterFrameBuilder.riderName0x52(settings.riderName), "Greeting")
                            }
                        }
                    }
                    phoneStatusProvider.cachedWeather
                        ?.takeIf { settings.mirrorWeatherAndCityToCluster }
                        ?.let { sendWeatherFramesToCluster(it) }
                }
            }

            RideNotificationListener.replayActiveOnConnect(applicationContext) {
                !manualDisconnect && transport.isReadyToWrite()
            }
        }
    }

    private suspend fun sendWeatherFramesToCluster(w: WeatherLocationSnapshot) {
        clusterFrameLock.withLock {
            if (!transport.isReadyToWrite()) return@withLock
            transport.write(JupiterFrameBuilder.clusterLocation0x5C(w.city), "City 0x5C (${w.city})")
            delay(100)
            if (transport.isReadyToWrite()) {
                transport.write(
                    JupiterFrameBuilder.clusterWeather0x5D(w.tempC, w.conditionLabel),
                    "Weather 0x5D (${w.tempC}C ${w.conditionLabel})",
                )
            }
        }
        lastWeatherSentAtMs = System.currentTimeMillis()
    }

    private fun startInboundCollector() {
        collectorJob?.cancel()
        collectorJob = scope.launch {
            transport.inboundFrames.collect { raw ->
                runCatching {
                    val cur = RideStateStore.state.value.telemetry
                    when (val event = JupiterTelemetryDecoder.decode(raw, cur)) {
                        is InboundEvent.TelemetryUpdated -> {
                            lastInboundFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
                            rxWatchdogNudged = false
                            reconnectAttempt = 0
                            RideStateStore.updateTelemetry(event.state, applicationContext)
                            appendRideCsv(event.state, event.dataId, discreteEvent = event.screenshotRequested)
                            recordTelemetryIntoActiveRide(event.state, event.dataId)

                            if (event.screenshotRequested) {
                                RideStateStore.log("RX", "Cluster Capture Screenshot triggered (0x11[17])", raw)
                                val name = RideStateStore.state.value.connectedName ?: "2025 Jupiter 125"
                                RideSnapshotExporter.saveSnapshot(applicationContext, event.state, name)
                            }

                            if (event.dataId == 0x10) {
                                switchRouter.onTelemetrySwitchByte(raw[12].toInt() and 0xFF)
                            }
                        }
                        is InboundEvent.MediaCommand -> voiceLauncher.dispatchMediaCommand(event.command)
                        is InboundEvent.AuthChallengeDetected -> {
                            RideStateStore.setAuthChallengeHex(event.challengeHex)
                            RideStateStore.log("RX", "Auth challenge 0x9AF2 detected (logged only)", raw)
                        }
                        is InboundEvent.DocTransferRequest -> {
                            RideStateStore.log("RX", "Doc request pic=${event.picNo} frame=${event.frameNo}", raw)
                        }
                        is InboundEvent.CalibrationResponse -> {
                            val label = when (event.calibrationId) {
                                JupiterFrameBuilder.CALIBRATION_ID_FOLLOW_ME_HEADLAMP ->
                                    "Headlamp: cmd=${event.command} ${event.valueBe16 / 1000}s (be16=${event.valueBe16}ms, le32=${event.valueLe32})"
                                JupiterFrameBuilder.CALIBRATION_ID_ISS_WAIT ->
                                    "iSS Wait: cmd=${event.command} le32=${event.valueLe32} be16=${event.valueBe16}"
                                JupiterFrameBuilder.CALIBRATION_ID_TSL_AUTO_CANCEL ->
                                    "TSL Cancel: cmd=${event.command} le32=${event.valueLe32} be16=${event.valueBe16}"
                                else ->
                                    "id=${event.calibrationId} cmd=${event.command} len=${event.length} le32=${event.valueLe32}"
                            }
                            RideStateStore.setCalibrationReply("0x5A 0x37 -> $label")
                            RideStateStore.log("RX", "Calibration 0x37: $label", raw)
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
                }.onFailure { err ->
                    RideStateStore.log("ERR", "Inbound frame error: ${err.message}")
                }
            }
        }
    }

    private fun startLoops() {
        keepaliveJob?.cancel()
        hudJob?.cancel()

        // 2.0s keepalive ping loop + RSSI, Find-Me timer & weather refresh
        keepaliveJob = scope.launch {
            var ticks = 0
            var consecutivePingFailures = 0
            while (isActive) {
                if (transport.isReadyToWrite()) {
                    val settingsSnapshot = RideStateStore.state.value.settings
                    // Auto-clear Find My Scooter flag after ~20s (10 ticks) so buzzer/flash never loops indefinitely.
                    if (settingsSnapshot.findMyScooter) {
                        if (findMeTicksRemaining <= 0) {
                            findMeTicksRemaining = 10
                        } else {
                            findMeTicksRemaining--
                            if (findMeTicksRemaining == 0) {
                                RideStateStore.updateSettings(applicationContext) { it.copy(findMyScooter = false) }
                                RideStateStore.log("SYS", "Find My Scooter pulse ended (20s timeout)")
                            }
                        }
                    } else {
                        findMeTicksRemaining = 0
                    }

                    if (settingsSnapshot.mirrorWeatherAndCityToCluster &&
                        (System.currentTimeMillis() - lastWeatherSentAtMs) >= 15 * 60_000L
                    ) {
                        phoneStatusProvider.refreshWeatherIfNeeded(optInEnabled = true, force = false)?.let { w ->
                            sendWeatherFramesToCluster(w)
                        }
                    }

                    val ping = buildKeepaliveFrame(settingsSnapshot)
                    val pingOk = clusterFrameLock.withLock {
                        transport.write(ping, "Keepalive 0x4A").also { ok ->
                            if (ok && !initialGreetSent) {
                                initialGreetSent = true
                                val s = RideStateStore.state.value.settings
                                if (s.riderName.isNotBlank()) {
                                    delay(150)
                                    transport.write(JupiterFrameBuilder.riderName0x52(s.riderName), "Greeting")
                                }
                            }
                        }
                    }
                    if (!pingOk) {
                        consecutivePingFailures++
                        RideStateStore.log("SYS", "Keepalive 0x4A write rejected ($consecutivePingFailures/3)")
                    } else {
                        consecutivePingFailures = 0
                    }

                    val silenceMs = android.os.SystemClock.elapsedRealtime() - lastInboundFrameElapsedMs
                    if (consecutivePingFailures >= 3) {
                        RideStateStore.log("SYS", "3 consecutive keepalive write failures -> forcing BLE reconnect")
                        transport.forceReconnectDrop("keepalive-write-fail")
                    } else if (lastInboundFrameElapsedMs > 0L && silenceMs >= 16_000L) {
                        RideStateStore.log("SYS", "Telemetry RX silent for ${silenceMs / 1000}s -> forcing BLE reconnect")
                        transport.forceReconnectDrop("rx-silence-${silenceMs}ms")
                    } else if (lastInboundFrameElapsedMs > 0L && silenceMs >= 10_000L && !rxWatchdogNudged) {
                        rxWatchdogNudged = true
                        val ok = transport.reEnableNotifications()
                        RideStateStore.log("SYS", "Telemetry RX silent for ${silenceMs / 1000}s -> re-enabled CCCD=$ok")
                    }

                    if (ticks % 7 == 0) transport.readRssi()
                    ticks++
                }

                delay(if (transport.isReadyToWrite()) 2_000L else 250L)
            }
        }

        // Clean 3-priority HUD loop: Calling (`0x5B 0x43`) > Navigation (`0x5B 0x4F` + `0x5A 0x4E` <= 1.5s) > Music (`0x62/0x63/0x60`)
        hudJob = scope.launch {
            var lastMusicTextSignature = ""
            var lastMusicTimeTickMs = 0L
            var lastScrollAdvanceMs = 0L
            var musicBannerShownOnCluster = false
            while (isActive) {
                if (transport.isReadyToWrite() && initialGreetSent) {
                    val state = RideStateStore.state.value
                    val callInfo = state.incomingCall
                    val nav = state.activeNav
                    val music = state.nowPlaying

                    if (state.settings.handlebarCallControlEnabled && callInfo.phase == CallPhase.RINGING) {
                        callSender.sendRingingCaller(callInfo)
                        delay(CallClusterSender.CALLER_REFRESH_MS)
                    } else if (callInfo.phase == CallPhase.ACTIVE) {
                        // Keep ongoing calls isolated from cluster music banners and restore nav when returning.
                        val wasShowingCaller = callSender.isShowingCaller()
                        callSender.clearIfNeeded { buildKeepaliveFrame(state.settings) }
                        if (wasShowingCaller) navSender.markInvalidate()
                        if (musicBannerShownOnCluster) {
                            musicBannerShownOnCluster = false
                            lastMusicTextSignature = ""
                            lastMusicTimeTickMs = 0L
                            musicTickIndex = 0
                            lastTrackKey = ""
                        }
                        if (state.settings.mirrorNavigation && nav != null) {
                            navSender.sendStepIfDue(nav, forceImmediate = wasShowingCaller)
                        } else {
                            navSender.clearIfNeeded()
                        }
                        delay(600L)
                    } else {
                        val wasShowingCaller = callSender.isShowingCaller()
                        callSender.clearIfNeeded { buildKeepaliveFrame(state.settings) }
                        if (wasShowingCaller) {
                            navSender.markInvalidate()
                        }

                        if (state.settings.mirrorNavigation && nav != null) {
                            navSender.sendStepIfDue(nav, forceImmediate = wasShowingCaller)
                            // Hold cluster music writes while Navigation owns the TFT/HUD so 0x63 / clusterFrameLock
                            // never contend with the cluster's ~3.5-4s navigation watchdog.
                            if (musicBannerShownOnCluster) {
                                musicBannerShownOnCluster = false
                                lastMusicTextSignature = ""
                                lastMusicTimeTickMs = 0L
                                musicTickIndex = 0
                                lastTrackKey = ""
                            }

                            repeat(8) {
                                val cur = RideStateStore.state.value
                                if (cur.incomingCall.phase != CallPhase.IDLE) return@repeat
                                if (cur.activeNav !== nav) return@repeat
                                delay(100L)
                            }
                        } else {
                            navSender.clearIfNeeded()
                            if (state.settings.mirrorMusicTextRows && music != null) {
                                val nowMs = System.currentTimeMillis()
                                val vol = readMediaVolumePercent()
                                val key = "${music.title}|${music.artist}|${music.isPlaying}|${state.settings.appendAppSourceToClusterMusic}"
                                if (key != lastTrackKey) {
                                    musicTickIndex = 0
                                    lastTrackKey = key
                                    lastScrollAdvanceMs = nowMs
                                } else if (music.isPlaying && (nowMs - lastScrollAdvanceMs) >= 2_200L) {
                                    val rawCleanT = JupiterTextSanitizer.sanitize(music.title, maxBytes = 64)
                                    val rawCleanA = JupiterTextSanitizer.sanitize(music.artist, maxBytes = 64)
                                    if (rawCleanT.length > 16 || rawCleanA.length > 16) {
                                        musicTickIndex++
                                        lastScrollAdvanceMs = nowMs
                                    }
                                }
                                val cleanTitle = JupiterTextSanitizer.sanitize(music.title, maxBytes = 64)
                                val row1 = JupiterTextSanitizer.rollingWindow(cleanTitle, 16, musicTickIndex)
                                val artistPlusSource = if (state.settings.appendAppSourceToClusterMusic) {
                                    val src = music.formattedAppLabel(applicationContext)
                                    listOf(music.artist, src).filter { it.isNotBlank() }.joinToString(" ")
                                } else {
                                    music.artist
                                }
                                val cleanArtist = JupiterTextSanitizer.sanitize(artistPlusSource, maxBytes = 64)
                                val row2 = JupiterTextSanitizer.rollingWindow(cleanArtist, 16, musicTickIndex)
                                val livePosMs = if (music.isPlaying && music.durationMs > 0L) {
                                    val extra = ((nowMs - music.positionUpdatedAtMs).coerceAtLeast(0L) * music.playbackSpeed).toLong()
                                    (music.positionMs + extra).coerceIn(0L, music.durationMs)
                                } else {
                                    music.positionMs
                                }
                                val useTime0x60 = state.settings.sendTrackTimeIn0x60
                                val textSignature = "$row1|$row2|${music.isPlaying}|$vol|${music.album}|${state.settings.sendExperimentalNativeMedia}|$useTime0x60"
                                if (textSignature != lastMusicTextSignature) {
                                    writeClusterMusicFrames(
                                        title = row1,
                                        artist = row2,
                                        album = music.album,
                                        isPlaying = music.isPlaying,
                                        volumePercent = vol,
                                        sendAlbum = state.settings.sendExperimentalNativeMedia,
                                        positionMs = livePosMs,
                                        durationMs = music.durationMs,
                                        includeTrackProgress = useTime0x60,
                                    )
                                    lastMusicTextSignature = textSignature
                                    lastMusicTimeTickMs = nowMs
                                    musicBannerShownOnCluster = true
                                } else if (useTime0x60 && music.isPlaying && music.durationMs > 0L && (nowMs - lastMusicTimeTickMs) >= 1_000L) {
                                    // Send standalone 0x60 time packet cleanly instead of re-sending 0x62/0x63 every 1s.
                                    clusterFrameLock.withLock {
                                        if (transport.isReadyToWrite()) {
                                            transport.write(
                                                JupiterFrameBuilder.playPauseState0x60(
                                                    isPlaying = true,
                                                    volumePercent = vol,
                                                    positionMs = livePosMs,
                                                    durationMs = music.durationMs,
                                                    includeTrackProgress = true,
                                                ),
                                                "Music State 0x60 (time ${livePosMs / 1000}s)",
                                            )
                                        }
                                    }
                                    lastMusicTimeTickMs = nowMs
                                }
                                val ticksCount = if (useTime0x60 && music.isPlaying && music.durationMs > 0L) 10 else 22
                                repeat(ticksCount) {
                                    val cur = RideStateStore.state.value
                                    if (cur.incomingCall.phase != CallPhase.IDLE) return@repeat
                                    if (cur.activeNav != null ||
                                        cur.nowPlaying?.title != music.title ||
                                        cur.nowPlaying?.artist != music.artist ||
                                        cur.nowPlaying?.isPlaying != music.isPlaying
                                    ) {
                                        return@repeat
                                    }
                                    delay(100L)
                                }
                            } else {
                                if (musicBannerShownOnCluster) {
                                    clusterFrameLock.withLock {
                                        transport.write(
                                            JupiterFrameBuilder.playPauseState0x60(
                                                isPlaying = false,
                                                volumePercent = readMediaVolumePercent(),
                                                isStopped = true,
                                            ),
                                            "Music State 0x60 (stopped)",
                                        )
                                    }
                                    musicBannerShownOnCluster = false
                                    lastMusicTextSignature = ""
                                    lastMusicTimeTickMs = 0L
                                    musicTickIndex = 0
                                    lastTrackKey = ""
                                }
                                repeat(10) {
                                    val cur = RideStateStore.state.value
                                    if (cur.incomingCall.phase == CallPhase.RINGING ||
                                        cur.activeNav != null ||
                                        cur.nowPlaying != null
                                    ) {
                                        return@repeat
                                    }
                                    delay(100L)
                                }
                            }
                        }
                    }
                } else {
                    navSender.resetOnDisconnect()
                    callSender.resetOnDisconnect()
                    lastMusicTextSignature = ""
                    lastMusicTimeTickMs = 0L
                    delay(800L)
                }
            }
        }
    }

    private fun buildKeepaliveFrame(s: dev.jupiter.xonnect.state.BridgeSettings): ByteArray {
        val status = phoneStatusProvider.readPhoneStatus(allowAmbientTemp = s.mirrorWeatherAndCityToCluster)
        return JupiterFrameBuilder.keepalive0x4A(
            signalLevel = status.signalLevel,
            batteryPercent = readBatteryPercent(),
            ambientTempC = status.ambientTempC,
            missedCalls = 0, // Kept at 0 per user preference
            networkType = status.networkTypeCode,
            findMe = s.findMyScooter,
            overspeedLimitKph = s.overspeedLimitKph,
        )
    }

    private suspend fun writeClusterMusicFrames(
        title: String,
        artist: String,
        album: String,
        isPlaying: Boolean,
        volumePercent: Int,
        sendAlbum: Boolean,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        includeTrackProgress: Boolean = false,
    ) {
        clusterFrameLock.withLock {
            if (!transport.isReadyToWrite()) return@withLock
            transport.write(JupiterFrameBuilder.musicTitle0x62(title), "Music Title 0x62: $title")
            delay(120)
            transport.write(JupiterFrameBuilder.musicArtist0x63(artist), "Music Artist 0x63: $artist")
            delay(120)
            if (sendAlbum) {
                transport.write(JupiterFrameBuilder.mediaMeta(OutboundPacketId.MEDIA_ALBUM, album), "Music Album 0x61")
                delay(100)
            }
            transport.write(
                JupiterFrameBuilder.playPauseState0x60(
                    isPlaying = isPlaying,
                    volumePercent = volumePercent,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    includeTrackProgress = includeTrackProgress,
                ),
                "Music State 0x60 (play=$isPlaying)",
            )
        }
    }

    private fun stopLoops() {
        keepaliveJob?.cancel()
        hudJob?.cancel()
        switchRouter.reset()
        navSender.resetOnDisconnect()
        callSender.resetOnDisconnect()
        keepaliveJob = null
        hudJob = null
    }

    private fun onUnexpectedDisconnect(status: Int) {
        // Never keep PARTIAL_WAKE_LOCK held while disconnected / parked overnight.
        releaseWakeLock()
        fastHandshakeJob?.cancel()
        stopLoops()
        closeRideCsv(clearPath = false)
        RideStateStore.flushTelemetrySnapshot(applicationContext)
        val settings = RideStateStore.state.value.settings
        if (manualDisconnect) {
            finalizeAndPersistActiveRideSync()
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Disconnected")
            updateNotification("Disconnected")
            return
        }

        // Persist a live SQLite checkpoint without splitting the trip or CSV across scooter key-off/on cycles.
        checkpointActiveRide(force = true)

        if (!settings.autoReconnect || settings.savedAddress.isBlank()) {
            RideStateStore.setConnection(
                ConnectionState.DISCONNECTED,
                note = "Key off / paused (tap Reconnect to continue trip, Disconnect to finish)",
            )
            updateNotification("Ride paused • Scooter off")
            return
        }

        val backoffTable = listOf(2, 4, 8, 15, 20, 30)
        val routeOrCallLive = RideStateStore.state.value.let { it.activeNav != null || it.incomingCall.phase != CallPhase.IDLE }

        // After 6 rapid retries (~79s), drop into zero-wakelock parked standby unless a nav route / call is live.
        if (reconnectAttempt >= backoffTable.size && !routeOrCallLive) {
            val cdmActive = ScooterCompanionSupport.startObserving(applicationContext, settings.savedAddress)
            val passiveStarted = transport.startPassiveWakeScan(settings.savedAddress) {
                if (!manualDisconnect) {
                    connectToScooter(settings.savedAddress, settings.savedName)
                }
            }
            val standbyDetail = when {
                cdmActive -> "Parked standby • hardware Companion wake active"
                passiveStarted -> "Parked standby • low-power BLE wake active"
                else -> "Scooter off • tap Connect Now to resume"
            }
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = standbyDetail)
            updateNotification("Standby • Waiting for ignition")
            return
        }

        val backoffSec = backoffTable[reconnectAttempt.coerceAtMost(backoffTable.lastIndex)]
        if (reconnectAttempt < backoffTable.size) {
            reconnectAttempt++
        }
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
            // Safety ceiling (2h) — released immediately in onUnexpectedDisconnect / onDestroy.
            acquire(2 * 60 * 60_000L)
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

    private fun readMediaVolumePercent(): Int = runCatching {
        val am = getSystemService(AudioManager::class.java) ?: return@runCatching 80
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        ((vol * 100.0) / max).toInt().coerceIn(0, 100)
    }.getOrDefault(80)

    private fun openRideCsv() {
        synchronized(csvLock) {
            runCatching {
                closeRideCsv(clearPath = false)
                val existing = currentCsvPath.takeIf { it.isNotBlank() }?.let { File(it) }
                if (existing != null && existing.exists() && existing.length() > 0L) {
                    csvWriter = FileWriter(existing, true)
                    RideStateStore.log("SYS", "Resumed ride CSV: ${existing.name}")
                    return
                }
                val dir = File(getExternalFilesDir(null), "logs").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val file = File(dir, "ride_$stamp.csv")
                currentCsvPath = file.absolutePath
                lastRoutineCsvWriteAtMs = 0L
                csvWriter = FileWriter(file, true).apply {
                    appendLine(
                        "timestamp_ms,speed_kph,rpm,odo_km,tripf_km,fuel_bars,dte_km,afe_kmpl,ife_kmpl," +
                            "battery_v,throttle_pct,engine_load,inj_time_us,accum_inj,engine_temp_c,engine_temp_raw," +
                            "intake_temp_c,intake_temp_raw,mil_on,mil_blink,isg_blink,iss_count,capture_ss," +
                            "iss_active,iss_dur_raw,ignition_on,data_id"
                    )
                    flush()
                }
            }
        }
    }

    @Synchronized
    private fun recordTelemetryIntoActiveRide(state: JupiterTelemetryState, dataId: Int) {
        val now = System.currentTimeMillis()
        val ride = activeRide ?: ActiveRideAccumulator(
            scooterName = RideStateStore.state.value.connectedName
                ?: RideStateStore.state.value.settings.savedName.ifBlank { "2025 Jupiter 125" },
            scooterAddress = RideStateStore.state.value.connectedAddress
                ?: RideStateStore.state.value.settings.savedAddress,
            startTimeMs = now,
            csvLogPath = currentCsvPath,
        ).also {
            activeRide = it
            lastRideCheckpointAtMs = now
            refuelDetector.reset()
        }

        ride.onTelemetry(state, dataId, now)

        if (dataId == 0x10) {
            val isKeyOff = (state.batteryVoltage != null && state.batteryVoltage < 9.0 &&
                (state.engineRpm ?: 0) == 0 && (state.speedKph ?: 0) == 0) || state.ignitionOn == false
            refuelDetector.observe(state.fuelBars, state.speedKph, isKeyOff = isKeyOff)?.let { jump ->
                RideStateStore.setDetectedRefuelJump(jump)
                RideStateStore.log("SYS", "Refuel jump detected (${jump.first} -> ${jump.second} bars)")
            }
        }

        val appState = RideStateStore.state.value
        val fullToFull = appState.fuelSummary.latestFullToFullKmpl ?: appState.fuelSummary.averageFullToFullKmpl
        val price = appState.settings.fuelPricePerLiter
        val liveRecord = ride.buildRecord(
            fullToFullKmpl = fullToFull,
            fuelPricePerLiter = price,
            endTimeMs = now,
        )
        RideStateStore.updateActiveRideSummary(liveRecord)

        if (now - lastRideCheckpointAtMs >= 15_000L && ride.sampleCount > 0) {
            checkpointActiveRide(force = false)
        }
    }

    @Synchronized
    private fun checkpointActiveRide(force: Boolean) {
        val ride = activeRide ?: return
        if (ride.sampleCount == 0) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRideCheckpointAtMs < 15_000L) return

        val appState = RideStateStore.state.value
        val fullToFull = appState.fuelSummary.latestFullToFullKmpl ?: appState.fuelSummary.averageFullToFullKmpl
        val price = appState.settings.fuelPricePerLiter
        val record = ride.buildRecord(
            fullToFullKmpl = fullToFull,
            fuelPricePerLiter = price,
            endTimeMs = now,
        )
        val savedId = RideStateStore.saveRideRecord(applicationContext, record)
        if (savedId > 0L) {
            ride.persistedId = savedId
        }
        lastRideCheckpointAtMs = now
    }

    private fun finalizeAndPersistActiveRide() {
        finalizeAndPersistActiveRideSync()
    }

    @Synchronized
    private fun finalizeAndPersistActiveRideSync() {
        val ride = activeRide ?: return
        if (ride.sampleCount > 0) {
            val appState = RideStateStore.state.value
            val fullToFull = appState.fuelSummary.latestFullToFullKmpl ?: appState.fuelSummary.averageFullToFullKmpl
            val price = appState.settings.fuelPricePerLiter
            val record = ride.buildRecord(
                fullToFullKmpl = fullToFull,
                fuelPricePerLiter = price,
            )
            RideStateStore.saveRideRecord(applicationContext, record)
            MaintenanceReminderScheduler.evaluateAndSchedule(
                context = applicationContext,
                settings = appState.settings,
                overrideOdoKm = record.endOdoKm,
            )
            GoogleDriveSyncScheduler.enqueuePostRideBackup(applicationContext)
            RideStateStore.log(
                "SYS",
                "Ride saved (${"%.2f".format(Locale.US, record.distanceKm)} km, est Rs ${"%.2f".format(Locale.US, record.estimatedCostInr)}, max thr ${"%.1f".format(Locale.US, record.maxThrottlePct)}%)",
            )
        }
        activeRide = null
        lastRideCheckpointAtMs = 0L
        closeRideCsv(clearPath = true)
        RideStateStore.updateActiveRideSummary(null)
        RideStateStore.updateTelemetry(JupiterTelemetryState())
        refuelDetector.reset()
    }

    private fun appendRideCsv(
        t: JupiterTelemetryState,
        dataId: Int = 0,
        discreteEvent: Boolean = false,
    ) {
        val isKeyOff = (t.batteryVoltage != null && t.batteryVoltage < 9.0 &&
            (t.engineRpm ?: 0) == 0 && (t.speedKph ?: 0) == 0) || t.ignitionOn == false
        if (isKeyOff) return

        synchronized(csvLock) {
            val nowMs = t.lastFrameAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            if (!discreteEvent && lastRoutineCsvWriteAtMs > 0L && (nowMs - lastRoutineCsvWriteAtMs) < 950L) {
                return
            }
            if (csvWriter == null && !manualDisconnect) {
                openRideCsv()
            }
            val w = csvWriter ?: return
            val idHex = if (dataId > 0) "0x%02X".format(dataId) else ""
            val ok = runCatching {
                w.appendLine(
                    "$nowMs,${t.speedKph ?: ""},${t.engineRpm ?: ""},${t.odometerKm ?: ""}," +
                        "${t.tripFKm ?: ""},${t.fuelBars ?: ""},${t.distanceToEmptyKm ?: ""}," +
                        "${t.averageFuelEconomyKmpl ?: ""},${t.instantFuelEconomyKmpl ?: ""}," +
                        "${t.batteryVoltage?.let { "%.1f".format(Locale.US, it) } ?: ""},${t.throttlePercent ?: ""},${t.engineLoad ?: ""}," +
                        "${t.fuelInjectionTimeUs ?: ""},${t.accumulatedFuelInjectionTime ?: ""},${t.engineTempC ?: ""},${t.engineTempRaw ?: ""}," +
                        "${t.intakeAirTempC ?: ""},${t.intakeAirTempRaw ?: ""},${t.milCheckEngineOn}," +
                        "${t.milBlinkCode ?: ""},${t.isgBlinkCode ?: ""},${t.issCount ?: ""},${t.captureScreenshotFlag ?: ""}," +
                        "${t.issActive},${t.issDurationRaw ?: ""},${t.ignitionOn ?: ""},$idHex"
                )
                w.flush()
                lastRoutineCsvWriteAtMs = nowMs
                true
            }.getOrDefault(false)
            if (!ok) {
                runCatching { w.close() }
                csvWriter = null
            }
        }
    }

    private fun closeRideCsv(clearPath: Boolean = false) {
        synchronized(csvLock) {
            runCatching { csvWriter?.close() }
            csvWriter = null
            if (clearPath) {
                currentCsvPath = ""
            }
        }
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
        if (!foregroundStarted) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(NOTIF_ID, buildNotification(text)) }
    }

    override fun onDestroy() {
        finalizeAndPersistActiveRideSync()
        RideStateStore.flushTelemetrySnapshot(applicationContext)
        callControlManager.stop()
        RideStateStore.setDialerObserver(null)
        fastHandshakeJob?.cancel()
        reconnectJob?.cancel()
        stopLoops()
        transport.closeImmediate()
        closeRideCsv(clearPath = true)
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
        const val ACTION_CONNECT_NOW = "dev.jupiter.xonnect.CONNECT_NOW"
        const val ACTION_DISCONNECT = "dev.jupiter.xonnect.DISCONNECT"
        const val ACTION_APPLY_GREETING = "dev.jupiter.xonnect.GREETING"
        const val ACTION_APPLY_BRIGHTNESS = "dev.jupiter.xonnect.BRIGHTNESS"
        const val ACTION_READ_CALIBRATION = "dev.jupiter.xonnect.READ_CALIBRATION"
        const val ACTION_SEND_CALIBRATION = "dev.jupiter.xonnect.SEND_CALIBRATION"
        const val ACTION_REFRESH_WEATHER = "dev.jupiter.xonnect.REFRESH_WEATHER"
        const val ACTION_TRIGGER_ASSISTANT = "dev.jupiter.xonnect.ASSISTANT"
        const val ACTION_SEND_TEST_NAV = "dev.jupiter.xonnect.TEST_NAV"
        const val ACTION_CLEAR_NAV = "dev.jupiter.xonnect.CLEAR_NAV"
        const val ACTION_SEND_TEST_MUSIC = "dev.jupiter.xonnect.TEST_MUSIC"
        const val ACTION_RESUME_LAST = "dev.jupiter.xonnect.RESUME_LAST"
        const val ACTION_SAMPLE_ECU = "dev.jupiter.xonnect.SAMPLE_ECU"
        const val ACTION_SIMULATE_CALL = "dev.jupiter.xonnect.SIMULATE_CALL"
        const val ACTION_ACCEPT_CALL = "dev.jupiter.xonnect.ACCEPT_CALL"
        const val ACTION_REJECT_CALL = "dev.jupiter.xonnect.REJECT_CALL"
        const val ACTION_REJECT_CALL_SMS = "dev.jupiter.xonnect.REJECT_CALL_SMS"
        const val ACTION_CLEAR_CALL = "dev.jupiter.xonnect.CLEAR_CALL"
        const val ACTION_REFRESH_CALL_LISTENER = "dev.jupiter.xonnect.REFRESH_CALL_LISTENER"
        const val ACTION_MEDIA_COMMAND = "dev.jupiter.xonnect.MEDIA_COMMAND"

        const val EXTRA_ADDRESS = "address"
        const val EXTRA_NAME = "name"
        const val EXTRA_MEDIA_CMD = "media_cmd"
        const val EXTRA_CALIB_ID = "calib_id"
        const val EXTRA_CALIB_VALUE = "calib_value"

        fun sendCalibration(
            context: Context,
            calibrationId: Int,
            value: Int = 0,
            readOnly: Boolean = false,
        ) {
            val intent = Intent(context, RideForegroundService::class.java).apply {
                action = if (readOnly) ACTION_READ_CALIBRATION else ACTION_SEND_CALIBRATION
                putExtra(EXTRA_CALIB_ID, calibrationId)
                putExtra(EXTRA_CALIB_VALUE, value)
            }
            val hasBleConnect = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
            runCatching {
                if (hasBleConnect) context.startForegroundService(intent) else context.startService(intent)
            }.onFailure { err ->
                RideStateStore.log("SYS", "Calibration action blocked: ${err.message}")
            }
        }

        fun sendMediaCommand(context: Context, command: ClusterMediaCommand) {
            val intent = Intent(context, RideForegroundService::class.java).apply {
                action = ACTION_MEDIA_COMMAND
                putExtra(EXTRA_MEDIA_CMD, command.name)
            }
            val hasBleConnect = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
            runCatching {
                if (hasBleConnect) context.startForegroundService(intent) else context.startService(intent)
            }
        }

        fun sendAction(context: Context, action: String, address: String? = null, name: String? = null) {
            val intent = Intent(context, RideForegroundService::class.java).apply {
                this.action = action
                if (address != null) putExtra(EXTRA_ADDRESS, address)
                if (name != null) putExtra(EXTRA_NAME, name)
            }
            val hasBleConnect = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
            runCatching {
                if (hasBleConnect) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { err ->
                RideStateStore.log("SYS", "Service action $action blocked: ${err.message}")
            }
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
