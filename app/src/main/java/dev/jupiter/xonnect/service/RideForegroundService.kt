package dev.jupiter.xonnect.service

import android.Manifest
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
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.R
import dev.jupiter.xonnect.ble.ScooterBleTransport
import dev.jupiter.xonnect.ble.SilenceGapDetector
import dev.jupiter.xonnect.bridges.AssistantAndMediaDispatcher
import dev.jupiter.xonnect.bridges.CallAndSmsManager
import dev.jupiter.xonnect.bridges.CallPhase
import dev.jupiter.xonnect.bridges.RideNotificationListener
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import dev.jupiter.xonnect.data.ActiveRideAccumulator
import dev.jupiter.xonnect.data.RefuelJumpDetector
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
    private lateinit var callAndSmsManager: CallAndSmsManager
    private lateinit var dispatcher: AssistantAndMediaDispatcher
    private val silenceGap = SilenceGapDetector()
    private val refuelDetector = RefuelJumpDetector()

    private var wakeLock: PowerManager.WakeLock? = null
    private var collectorJob: Job? = null
    private var keepaliveJob: Job? = null
    private var hudJob: Job? = null
    private var reconnectJob: Job? = null

    private var lastSwitchActionCode: Int = 0
    @Volatile
    private var reconnectAttempt: Int = 0
    @Volatile
    private var manualDisconnect: Boolean = false
    @Volatile
    private var initialGreetSent: Boolean = false
    private var callerBannerShownOnCluster: Boolean = false
    private var musicTickIndex: Int = 0
    private var lastTrackKey: String = ""
    private val csvLock = Any()
    private var csvWriter: FileWriter? = null
    private var currentCsvPath: String = ""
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
        createNotificationChannel()
        scope.launch {
            val imported = dev.jupiter.xonnect.data.FuelioSyncManager.importLegacyRideCsvLogs(applicationContext)
            if (imported > 0) {
                RideStateStore.reloadFromDatabase(applicationContext)
            }
        }

        callAndSmsManager = CallAndSmsManager(applicationContext)
        callAndSmsManager.start()
        RideStateStore.setDialerObserver(object : DialerNotificationObserver {
            override fun onPosted(
                title: String?,
                text: String?,
                subText: String?,
                isExplicitCategoryCall: Boolean,
                hasCallActions: Boolean,
                actions: dev.jupiter.xonnect.bridges.CallNotificationActions?,
            ) {
                callAndSmsManager.onDialerNotificationPosted(
                    title = title,
                    text = text,
                    subText = subText,
                    isExplicitCategoryCall = isExplicitCategoryCall,
                    hasCallActions = hasCallActions,
                    actions = actions,
                )
            }

            override fun onRemoved() {
                callAndSmsManager.onDialerNotificationRemoved()
            }
        })

        dispatcher = AssistantAndMediaDispatcher(applicationContext, callAndSmsManager)
        transport = ScooterBleTransport(applicationContext) { status ->
            onUnexpectedDisconnect(status)
        }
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
        callAndSmsManager.start()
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
                    transport.startScan()
                }
            }
            ACTION_DISCONNECT -> {
                manualDisconnect = true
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
                    val titleFrame = JupiterFrameBuilder.musicTitle0x62(row1Text)
                    val artistFrame = JupiterFrameBuilder.musicArtist0x63(row2Text)
                    val playFrame = JupiterFrameBuilder.playPauseState0x60(
                        isPlaying = existing?.isPlaying == true,
                        volumePercent = readMediaVolumePercent(),
                    )
                    if (transport.isReadyToWrite()) {
                        transport.write(titleFrame, "Test Music Title 0x62")
                        delay(120)
                        transport.write(artistFrame, "Test Music Artist 0x63")
                        delay(120)
                        transport.write(playFrame, "Test Music State 0x60")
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
            ACTION_SIMULATE_CALL -> callAndSmsManager.triggerSimulatedCall()
            ACTION_ACCEPT_CALL -> dispatcher.handleSwitchAction(ClusterSwitchAction.CALL_ACCEPT, false)
            ACTION_REJECT_CALL_SMS -> dispatcher.handleSwitchAction(ClusterSwitchAction.CALL_REJECT_SMS, false)
            ACTION_CLEAR_CALL -> callAndSmsManager.clearCallState()
            ACTION_REFRESH_CALL_LISTENER -> {
                callAndSmsManager.start()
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
        reconnectAttempt = 0
        reconnectJob?.cancel()
        initialGreetSent = false
        callerBannerShownOnCluster = false
        lastSwitchActionCode = 0
        silenceGap.reset()
        // Keep ONE trip session across scooter key-off/on cycles until user hits Disconnect or switches scooter.
        val staleRide = activeRide?.let { it.scooterAddress != address } ?: false
        if (staleRide) {
            finalizeAndPersistActiveRideSync()
        }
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
                runCatching {
                    val cur = RideStateStore.state.value.telemetry
                    when (val event = JupiterTelemetryDecoder.decode(raw, cur)) {
                        is InboundEvent.TelemetryUpdated -> {
                            lastInboundFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
                            rxWatchdogNudged = false
                            reconnectAttempt = 0
                            RideStateStore.updateTelemetry(event.state)
                            appendRideCsv(event.state)
                            recordTelemetryIntoActiveRide(event.state, event.dataId)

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
                                    dispatcher.handleVoiceAssistOrCallGesture(
                                        source = gesture.label,
                                        triggerAssistantOnVoice = RideStateStore.state.value.settings.voiceAssistToGoogleAssistant,
                                    )
                                }
                                val swRaw = raw[12].toInt() and 0xFF
                                val swCode = swRaw and 0x0F
                                if (swCode != lastSwitchActionCode) {
                                    if (event.switchAction != null) {
                                        RideStateStore.log(
                                            "RX",
                                            "Cluster switch 0x${"%02X".format(swRaw)} -> ${event.switchAction.label}",
                                        )
                                        dispatcher.handleSwitchAction(
                                            event.switchAction,
                                            RideStateStore.state.value.settings.voiceAssistToGoogleAssistant,
                                        )
                                    } else if (swCode != 0) {
                                        RideStateStore.log(
                                            "RX",
                                            "Cluster switch unmapped byte 0x${"%02X".format(swRaw)} (low=$swCode)",
                                        )
                                    }
                                }
                                lastSwitchActionCode = swCode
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
                }.onFailure { err ->
                    RideStateStore.log("ERR", "Inbound frame error: ${err.message}")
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
                        reconnectAttempt = 0
                        lastInboundFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
                        rxWatchdogNudged = false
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
                    } else {
                        val silenceMs = android.os.SystemClock.elapsedRealtime() - lastInboundFrameElapsedMs
                        if (lastInboundFrameElapsedMs > 0L && silenceMs >= 16_000L) {
                            RideStateStore.log("SYS", "Telemetry RX silent for ${silenceMs / 1000}s -> forcing BLE reconnect")
                            transport.forceReconnectDrop("rx-silence-${silenceMs}ms")
                        } else if (lastInboundFrameElapsedMs > 0L && silenceMs >= 10_000L && !rxWatchdogNudged) {
                            rxWatchdogNudged = true
                            val ok = transport.reEnableNotifications()
                            RideStateStore.log("SYS", "Telemetry RX silent for ${silenceMs / 1000}s -> re-enabled CCCD=$ok")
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

        // Change-driven + throttled HUD loop: prevents cluster nav flicker while keeping Calls instantaneous.
        hudJob = scope.launch {
            var navTickIndex = 0
            var navLoopCount = 0
            var lastNavStepKey = ""
            var lastNavSentSignature = ""
            var lastNavSentAtMs = 0L
            var navBannerShownOnCluster = false
            while (isActive) {
                if (transport.isReadyToWrite() && initialGreetSent) {
                    val state = RideStateStore.state.value
                    val callInfo = state.incomingCall
                    val nav = state.activeNav
                    val music = state.nowPlaying

                    if (state.settings.handlebarCallControlEnabled && callInfo.phase == CallPhase.RINGING) {
                        val callerLabel = callInfo.clusterDisplayLabel()
                        transport.write(JupiterFrameBuilder.jupiterCaller0x43(callerLabel), "Caller ID: $callerLabel")
                        callerBannerShownOnCluster = true
                        delay(500L)
                    } else {
                        if (callerBannerShownOnCluster) {
                            transport.write(JupiterFrameBuilder.clearCaller0x43(), "Clear Caller ID")
                            callerBannerShownOnCluster = false
                            delay(120)
                        }

                        if (state.settings.mirrorNavigation && nav != null) {
                            val compressed = nav.clusterLine
                            val stepKey = "$compressed|${nav.pictogramId}"
                            if (stepKey != lastNavStepKey) {
                                navTickIndex = 0
                                navLoopCount = 0
                                lastNavStepKey = stepKey
                            }
                            val lineText = JupiterTextSanitizer.rollingWindow(compressed, 17, navTickIndex)
                            val rowCount = if (nav.instructionText.length > 17 || compressed.length > 17) 2 else 1
                            val signature = "$lineText|${nav.distanceToTurnMeters}|${nav.etaMinutes}|${nav.remainingMeters}|${nav.pictogramId}|$rowCount"
                            val now = System.currentTimeMillis()
                            if (signature != lastNavSentSignature || now - lastNavSentAtMs >= 4_200L) {
                                transport.write(JupiterFrameBuilder.navText0x4F(lineText), "Nav Text: $lineText")
                                delay(350)
                                transport.write(
                                    JupiterFrameBuilder.navControl0x5A4E(
                                        distanceToTurnMeters = nav.distanceToTurnMeters,
                                        etaMinutes = nav.etaMinutes,
                                        remainingTripMeters = nav.remainingMeters,
                                        pictogramId = nav.pictogramId,
                                        rowCount = rowCount,
                                        active = true,
                                    ),
                                    "Nav Ctrl (turn=${nav.distanceToTurnMeters}m, rem=${nav.remainingMeters}m, eta=${nav.etaMinutes}m)",
                                )
                                lastNavSentSignature = signature
                                lastNavSentAtMs = System.currentTimeMillis()
                                navBannerShownOnCluster = true
                            }
                            navLoopCount++
                            if (compressed.length > 17 && navLoopCount >= 3 && navLoopCount % 2 == 1) {
                                navTickIndex++
                            }
                            repeat(12) {
                                if (RideStateStore.state.value.incomingCall.phase == CallPhase.RINGING) return@repeat
                                delay(100L)
                            }
                        } else {
                            if (navBannerShownOnCluster) {
                                transport.write(
                                    JupiterFrameBuilder.navControl0x5A4E(
                                        distanceToTurnMeters = 0,
                                        etaMinutes = 0,
                                        remainingTripMeters = 0,
                                        pictogramId = dev.jupiter.xonnect.protocol.ManeuverResolver.STRAIGHT,
                                        rowCount = 1,
                                        active = false,
                                    ),
                                    "Clear Nav HUD",
                                )
                                navBannerShownOnCluster = false
                                lastNavSentSignature = ""
                                lastNavStepKey = ""
                                navTickIndex = 0
                                lastNavSentAtMs = 0L
                                delay(150)
                            }
                            if (state.settings.mirrorMusicTextRows && music != null) {
                                val key = "${music.title}|${music.artist}|${music.isPlaying}"
                                if (key != lastTrackKey) {
                                    musicTickIndex = 0
                                    lastTrackKey = key
                                }
                                val cleanTitle = JupiterTextSanitizer.sanitize(music.title, maxBytes = 64)
                                val row1 = JupiterTextSanitizer.rollingWindow(cleanTitle, 17, musicTickIndex)
                                val cleanArtist = JupiterTextSanitizer.sanitize(music.artist, maxBytes = 64)
                                val row2 = JupiterTextSanitizer.rollingWindow(cleanArtist, 17, musicTickIndex)
                                transport.write(JupiterFrameBuilder.musicTitle0x62(row1), "Music Title 0x62: $row1")
                                delay(120)
                                if (row2.isNotBlank()) {
                                    transport.write(JupiterFrameBuilder.musicArtist0x63(row2), "Music Artist 0x63: $row2")
                                    delay(120)
                                }
                                transport.write(
                                    JupiterFrameBuilder.playPauseState0x60(
                                        isPlaying = music.isPlaying,
                                        volumePercent = readMediaVolumePercent(),
                                    ),
                                    "Music State 0x60 (play=${music.isPlaying})",
                                )
                                if (state.settings.sendExperimentalNativeMedia && music.album.isNotBlank()) {
                                    delay(100)
                                    transport.write(
                                        JupiterFrameBuilder.mediaMeta(OutboundPacketId.MEDIA_ALBUM, music.album),
                                        "Music Album 0x61",
                                    )
                                }
                                musicTickIndex++
                                repeat(22) {
                                    if (RideStateStore.state.value.incomingCall.phase == CallPhase.RINGING) return@repeat
                                    delay(100L)
                                }
                            } else {
                                delay(1_000L)
                            }
                        }
                    }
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
        closeRideCsv(clearPath = false)
        val settings = RideStateStore.state.value.settings
        if (manualDisconnect) {
            finalizeAndPersistActiveRideSync()
            releaseWakeLock()
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Disconnected")
            updateNotification("Disconnected")
            return
        }

        // Persist a live SQLite checkpoint without splitting the trip or CSV across scooter key-off/on cycles.
        checkpointActiveRide(force = true)

        if (!settings.autoReconnect || settings.savedAddress.isBlank()) {
            releaseWakeLock()
            RideStateStore.setConnection(
                ConnectionState.DISCONNECTED,
                note = "Key off / paused (tap Reconnect to continue trip, Disconnect to finish)",
            )
            updateNotification("Ride paused • Scooter off")
            return
        }

        val backoffSec = listOf(2, 4, 8, 15, 20, 30)[reconnectAttempt.coerceAtMost(5)]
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

    private fun readMediaVolumePercent(): Int = runCatching {
        val am = getSystemService(AudioManager::class.java) ?: return@runCatching 80
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        when {
            vol <= 0 -> 0
            vol >= 15 -> 100
            else -> vol * 6
        }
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
                csvWriter = FileWriter(file, true).apply {
                    appendLine(
                        "timestamp_ms,speed_kph,rpm,odo_km,tripf_km,fuel_bars,dte_km,afe_kmpl,ife_kmpl," +
                            "battery_v,throttle_pct,engine_load,inj_time_us,accum_inj,engine_temp_c,engine_temp_raw," +
                            "intake_temp_c,intake_temp_raw,mil_on,mil_blink,isg_blink,iss_count,capture_ss"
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
            refuelDetector.observe(state.fuelBars, state.speedKph)?.let { jump ->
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

    private fun appendRideCsv(t: JupiterTelemetryState) {
        synchronized(csvLock) {
            if (csvWriter == null && !manualDisconnect) {
                openRideCsv()
            }
            val w = csvWriter ?: return
            val ok = runCatching {
                w.appendLine(
                    "${t.lastFrameAtMs},${t.speedKph ?: ""},${t.engineRpm ?: ""},${t.odometerKm ?: ""}," +
                        "${t.tripFKm ?: ""},${t.fuelBars ?: ""},${t.distanceToEmptyKm ?: ""}," +
                        "${t.averageFuelEconomyKmpl ?: ""},${t.instantFuelEconomyKmpl ?: ""}," +
                        "${t.batteryVoltage?.let { "%.1f".format(Locale.US, it) } ?: ""},${t.throttlePercent ?: ""},${t.engineLoad ?: ""}," +
                        "${t.fuelInjectionTimeUs ?: ""},${t.accumulatedFuelInjectionTime ?: ""},${t.engineTempC ?: ""},${t.engineTempRaw ?: ""}," +
                        "${t.intakeAirTempC ?: ""},${t.intakeAirTempRaw ?: ""},${t.milCheckEngineOn}," +
                        "${t.milBlinkCode ?: ""},${t.isgBlinkCode ?: ""},${t.issCount ?: ""},${t.captureScreenshotFlag ?: ""}"
                )
                w.flush()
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
        callAndSmsManager.stop()
        RideStateStore.setDialerObserver(null)
        stopLoops()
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
        const val ACTION_TRIGGER_ASSISTANT = "dev.jupiter.xonnect.ASSISTANT"
        const val ACTION_SEND_TEST_NAV = "dev.jupiter.xonnect.TEST_NAV"
        const val ACTION_SEND_TEST_MUSIC = "dev.jupiter.xonnect.TEST_MUSIC"
        const val ACTION_RESUME_LAST = "dev.jupiter.xonnect.RESUME_LAST"
        const val ACTION_SAMPLE_ECU = "dev.jupiter.xonnect.SAMPLE_ECU"
        const val ACTION_SIMULATE_CALL = "dev.jupiter.xonnect.SIMULATE_CALL"
        const val ACTION_ACCEPT_CALL = "dev.jupiter.xonnect.ACCEPT_CALL"
        const val ACTION_REJECT_CALL_SMS = "dev.jupiter.xonnect.REJECT_CALL_SMS"
        const val ACTION_CLEAR_CALL = "dev.jupiter.xonnect.CLEAR_CALL"
        const val ACTION_REFRESH_CALL_LISTENER = "dev.jupiter.xonnect.REFRESH_CALL_LISTENER"

        const val EXTRA_ADDRESS = "address"
        const val EXTRA_NAME = "name"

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
