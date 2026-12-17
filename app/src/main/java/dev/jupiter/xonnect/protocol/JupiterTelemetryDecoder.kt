package dev.jupiter.xonnect.protocol

/**
 * Decodes 20-byte inbound frames from the 2025 Jupiter 125 (`JUPITER_U566`, `vehicleModel=163`).
 *
 * Frame layout and field scaling are cross-checked against TVS Connect v8.14.3
 * (`JupiterSpeedOMeter1..4`, `JupiterClusterDataReceiver`) and real ride telemetry.
 * Multi-byte fields are big-endian. Inbound validation is structural only
 * (20 bytes, accepted start byte, 0xFF terminator) because byte 18 on `0x10`
 * carries the RPM low byte rather than a checksum.
 */
data class JupiterTelemetryState(
    // 0x10 Primary Telemetry
    val speedKph: Int? = null,
    val odometerKm: Double? = null,
    val tripFKm: Double? = null,
    val fuelBars: Int? = null,
    val fuelReserve: Boolean = false,
    val averageSpeedKph: Int? = null,
    val topSpeedKph: Int? = null,
    val throttlePercent: Double? = null,
    val isPowerMode: Boolean = false,
    val ignitionOn: Boolean? = null,
    val engineRpm: Int? = null,
    val time0To60Raw: Int? = null,
    val backlightIllumination: Int? = null,
    val btPairMode: Int? = null,
    val switchStatusRaw: Int? = null,

    // 0x11 Service & Cluster Diagnostics
    val fuelSensorFailure: Boolean = false,
    val vehicleState1: Int? = null,
    val serviceReminderDue: Boolean = false,
    val vehicleState2: Int? = null,
    val issActive: Boolean = false,
    val speedoSwVersion: Int? = null,
    val milBlinkCode: Int? = null,
    val vehicleModelId: Int? = null,
    val vehicleDiagnosticsRaw: Int? = null,
    val milCheckEngineOn: Boolean = false,
    val isgBlinkCode: Int? = null,
    val turnIndicatorStatus: Int? = null,
    val connectorStatus: Int? = null,
    val clusterTheme: Int? = null,
    val captureScreenshotFlag: Int? = null,

    // 0x18 Engine & Injection ECU Telemetry
    val engineLoad: Int? = null,
    val accumulatedFuelInjectionTime: Int? = null,
    val manifoldAirPressure: Int? = null,
    val barometricPressureRaw: Int? = null,
    val intakeAirTempRaw: Int? = null,
    val intakeAirTempC: Int? = null,
    val engineTempRaw: Int? = null,
    val engineTempC: Int? = null,
    val fuelInjectionTimeUs: Int? = null,
    val fuelInjectionTimeMs: Double? = null,
    val batteryVoltage: Double? = null,
    val engineRunningTime: Int? = null,
    val ecuDistanceTraveled: Int? = null,
    val fuelInjectionVolume: Int? = null,

    // 0x19 Economy & Idle Start-Stop
    val issDurationRaw: Int? = null,
    val otaStatus: Int? = null,
    val averageFuelEconomyKmpl: Int? = null,
    val instantFuelEconomyKmpl: Int? = null,
    val distanceToEmptyKm: Int? = null,
    val issCount: Int? = null,

    val lastFrameAtMs: Long = 0L,
)

enum class ClusterMediaCommand(val code: Int, val label: String) {
    PLAY(0, "Play"),
    PAUSE(1, "Pause"),
    TOGGLE(2, "Play/Pause"),
    NEXT(3, "Next"),
    PREVIOUS(4, "Previous"),
    VOLUME_UP(5, "Volume Up"),
    VOLUME_DOWN(6, "Volume Down");

    companion object {
        fun fromCode(code: Int): ClusterMediaCommand? = entries.firstOrNull { it.code == code }
    }
}

enum class ClusterSwitchAction(val code: Int, val label: String) {
    CALL_ACCEPT(1, "Call Accept"),
    CALL_REJECT(2, "Call Reject"),
    CALL_REJECT_SMS(3, "Call Reject + SMS"),
    VOICE_ASSIST(4, "Voice Assist");

    companion object {
        fun fromCode(code: Int): ClusterSwitchAction? = entries.firstOrNull { it.code == code }
    }
}

sealed interface InboundEvent {
    data class TelemetryUpdated(
        val dataId: Int,
        val state: JupiterTelemetryState,
        val switchAction: ClusterSwitchAction? = null,
        val screenshotRequested: Boolean = false,
    ) : InboundEvent

    data class MediaCommand(val command: ClusterMediaCommand) : InboundEvent
    data class AuthChallengeDetected(val challengeHex: String) : InboundEvent
    data class DocTransferRequest(val picNo: Int, val frameNo: Int) : InboundEvent
    data class CalibrationResponse(
        val command: Int,
        val calibrationId: Int,
        val length: Int,
        val dataBytes: List<Int>,
        val valueBe16: Int,
        val valueLe32: Int,
        val rawHex: String,
    ) : InboundEvent
    data class UnmappedFrame(val startByte: Int, val dataId: Int, val raw: ByteArray) : InboundEvent
}

object JupiterTelemetryDecoder {

    fun decode(raw: ByteArray, current: JupiterTelemetryState, nowMs: Long = System.currentTimeMillis()): InboundEvent? {
        if (raw.size < 2) return null
        val b0 = raw[0].toInt() and 0xFF
        val b1 = raw[1].toInt() and 0xFF

        // Check non-20-byte auth challenge before size gate (detect-only safety boundary).
        if (b0 == InboundPacketId.START_CHALLENGE && b1 == InboundPacketId.AUTH_CHALLENGE && raw.size >= 18) {
            val hex = raw.joinToString(" ") { "%02X".format(it) }
            return InboundEvent.AuthChallengeDetected(hex)
        }

        if (raw.size != SmartXonnectGatt.FRAME_SIZE) return null
        if (b0 != InboundPacketId.START_PRIMARY &&
            b0 != InboundPacketId.START_ALT_9B &&
            b0 != InboundPacketId.START_ALT_5B
        ) {
            return null
        }
        if ((raw[19].toInt() and 0xFF) != 0xFF) return null

        return when (b1) {
            InboundPacketId.PRIMARY_TELEMETRY -> decode0x10(raw, current, nowMs)
            InboundPacketId.SERVICE_DIAGNOSTICS -> decode0x11(raw, current, nowMs)
            InboundPacketId.ENGINE_TELEMETRY -> decode0x18(raw, current, nowMs)
            InboundPacketId.ECONOMY_TELEMETRY -> decode0x19(raw, current, nowMs)
            InboundPacketId.MUSIC_COMMAND -> {
                val cmd = ClusterMediaCommand.fromCode(u8(raw, 2))
                if (cmd != null) InboundEvent.MediaCommand(cmd) else InboundEvent.UnmappedFrame(b0, b1, raw)
            }
            InboundPacketId.DOC_TRANSFER_REQ -> InboundEvent.DocTransferRequest(
                picNo = u8(raw, 2),
                frameNo = u16BE(raw, 5),
            )
            InboundPacketId.CALIBRATION_RESPONSE -> InboundEvent.CalibrationResponse(
                command = u8(raw, 2),
                calibrationId = u8(raw, 3),
                length = u8(raw, 4),
                dataBytes = (5..8).map { u8(raw, it) },
                valueBe16 = u16BE(raw, 7),
                valueLe32 = u8(raw, 5) or (u8(raw, 6) shl 8) or (u8(raw, 7) shl 16) or (u8(raw, 8) shl 24),
                rawHex = raw.joinToString(" ") { "%02X".format(it) },
            )
            else -> InboundEvent.UnmappedFrame(b0, b1, raw)
        }
    }

    private fun decode0x10(raw: ByteArray, cur: JupiterTelemetryState, nowMs: Long): InboundEvent.TelemetryUpdated {
        val speed = u8(raw, 2)
        val odoRaw = u24BE(raw, 3)
        // Jupiter 125 (`JUPITER_U566`): low nibble holds bars (observed 2/3, 0x82/0x83 with reserve bit in upper nibble).
        val fuelByte = u8(raw, 6)
        val fuelBars = (fuelByte and 0x0F).coerceIn(0, 15)
        val reserve = (fuelByte and 0xF0) != 0
        val avgSpeed = u8(raw, 7)
        val ecoPower = u8(raw, 8) == 1
        val topSpeed = u8(raw, 9)
        // TVS Connect `JupiterSpeedOMeter1.getThrottlePosition()` divides raw byte by 2.0 (0.5% steps).
        val throttlePct = u8(raw, 10) * 0.5
        val byte11 = u8(raw, 11)
        val switchByte = u8(raw, 12)
        val ignitionOn = when (switchByte and 0xF0) {
            0x80, 0x20 -> true
            0x40 -> false
            else -> cur.ignitionOn
        }
        // TVS BleEngine masks byte 12 with `& 0x0F` so ignition bits (0x20/0x80) don't hide 1..4 switch codes.
        val switchAction = ClusterSwitchAction.fromCode(switchByte and 0x0F)
        val time0To60Raw = u8(raw, 13)
        val tripFRaw = u24BE(raw, 14)
        val rpm = u16BE(raw, 17)

        val next = cur.copy(
            speedKph = speed,
            odometerKm = odoRaw / 10.0,
            tripFKm = tripFRaw / 10.0,
            fuelBars = fuelBars,
            fuelReserve = reserve,
            averageSpeedKph = avgSpeed,
            topSpeedKph = topSpeed,
            throttlePercent = throttlePct,
            isPowerMode = ecoPower,
            ignitionOn = ignitionOn,
            engineRpm = rpm,
            time0To60Raw = time0To60Raw,
            backlightIllumination = (byte11 ushr 4) and 0x0F,
            btPairMode = byte11 and 0x0F,
            switchStatusRaw = switchByte,
            lastFrameAtMs = nowMs,
        )
        return InboundEvent.TelemetryUpdated(InboundPacketId.PRIMARY_TELEMETRY, next, switchAction)
    }

    private fun decode0x11(raw: ByteArray, cur: JupiterTelemetryState, nowMs: Long): InboundEvent.TelemetryUpdated {
        val state2 = u8(raw, 6)
        val diagByte = u8(raw, 10)
        val captureFlag = u8(raw, 17)
        val screenshotTriggered = captureFlag != 0 && (cur.captureScreenshotFlag ?: 0) == 0

        val next = cur.copy(
            fuelSensorFailure = u8(raw, 2) != 0,
            vehicleState1 = u8(raw, 3),
            // On Jupiter 110 BLE 0x11[4], value 2 is transmitted routinely during healthy rides (and in TVS reference logs).
            serviceReminderDue = u8(raw, 4) == 1,
            vehicleState2 = state2,
            issActive = (state2 and 0x80) != 0,
            speedoSwVersion = u8(raw, 7),
            milBlinkCode = u8(raw, 8),
            vehicleModelId = u8(raw, 9),
            vehicleDiagnosticsRaw = diagByte,
            milCheckEngineOn = (diagByte and 0x04) != 0,
            isgBlinkCode = u8(raw, 11),
            turnIndicatorStatus = u8(raw, 12),
            connectorStatus = u8(raw, 13),
            clusterTheme = u8(raw, 14),
            captureScreenshotFlag = captureFlag,
            lastFrameAtMs = nowMs,
        )
        return InboundEvent.TelemetryUpdated(
            dataId = InboundPacketId.SERVICE_DIAGNOSTICS,
            state = next,
            screenshotRequested = screenshotTriggered,
        )
    }

    private fun decode0x18(raw: ByteArray, cur: JupiterTelemetryState, nowMs: Long): InboundEvent.TelemetryUpdated {
        val intakeRaw = u8(raw, 7)
        val engineRaw = u8(raw, 8)
        val injTimeRaw = u16BE(raw, 9)

        val next = cur.copy(
            engineLoad = u8(raw, 2),
            accumulatedFuelInjectionTime = u16BE(raw, 3),
            manifoldAirPressure = u8(raw, 5),
            barometricPressureRaw = u8(raw, 6),
            intakeAirTempRaw = intakeRaw,
            intakeAirTempC = intakeRaw - 40,
            engineTempRaw = engineRaw,
            engineTempC = engineRaw - 40,
            fuelInjectionTimeUs = injTimeRaw,
            fuelInjectionTimeMs = injTimeRaw * 0.001,
            batteryVoltage = u8(raw, 11) * 0.1,
            engineRunningTime = u16BE(raw, 12),
            ecuDistanceTraveled = u16BE(raw, 14),
            fuelInjectionVolume = u16BE(raw, 16),
            lastFrameAtMs = nowMs,
        )
        return InboundEvent.TelemetryUpdated(InboundPacketId.ENGINE_TELEMETRY, next)
    }

    private fun decode0x19(raw: ByteArray, cur: JupiterTelemetryState, nowMs: Long): InboundEvent.TelemetryUpdated {
        val next = cur.copy(
            issDurationRaw = u24BE(raw, 2),
            otaStatus = u8(raw, 5),
            averageFuelEconomyKmpl = u8(raw, 8),
            instantFuelEconomyKmpl = u8(raw, 9),
            distanceToEmptyKm = u16BE(raw, 11),
            issCount = u24BE(raw, 15),
            lastFrameAtMs = nowMs,
        )
        return InboundEvent.TelemetryUpdated(InboundPacketId.ECONOMY_TELEMETRY, next)
    }

    private fun u8(b: ByteArray, offset: Int): Int = b[offset].toInt() and 0xFF
    private fun u16BE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 8) or (b[offset + 1].toInt() and 0xFF)
    private fun u24BE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 16) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            (b[offset + 2].toInt() and 0xFF)
}
