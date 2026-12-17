package dev.jupiter.xonnect.protocol

import java.util.Calendar
import kotlin.math.ceil

/**
 * Builds 20-byte (and 21-byte caller) outbound BLE frames for the 2025 Jupiter 125 (`JUPITER_U566`).
 *
 * Frame layout matches TVS Connect v8.14.3 `BlePacketsProvider`, `ClusterFrames`,
 * and `JupiterMobileToCluster` bytecode analysis.
 */
object JupiterFrameBuilder {

    const val FRAME_SIZE = SmartXonnectGatt.FRAME_SIZE
    private const val END_BYTE: Byte = 0xFF.toByte()

    /**
     * Standard Jupiter checksum at byte 18: `255 - (sum(bytes[0..17]) % 256)`.
     */
    fun applyChecksum(frame: ByteArray): ByteArray {
        require(frame.size == FRAME_SIZE) { "Expected $FRAME_SIZE-byte frame, got ${frame.size}" }
        var sum = 0
        for (i in 0 until 18) {
            sum += frame[i].toInt() and 0xFF
        }
        frame[18] = ((255 - (sum % 256)) and 0xFF).toByte()
        frame[19] = END_BYTE
        return frame
    }

    /**
     * `0x5B 0x4A` keepalive / mobile-data ping (sent every 2s).
     * Clock fields stay fixed at bytes [6..9] so the cluster clock stays synced.
     */
    fun keepalive0x4A(
        signalLevel: Int = 4,
        batteryPercent: Int = 80,
        ambientTempC: Int? = null,
        missedCalls: Int = 0,
        networkType: Int = 4,
        findMe: Boolean = false,
        overspeedLimitKph: Int = 120,
        voiceAssistEnabled: Boolean = true,
        voiceAssistStatus: Int = 0,
        nowMillis: Long = System.currentTimeMillis(),
    ): ByteArray {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val hour12 = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val amPm = if (cal.get(Calendar.AM_PM) == Calendar.PM) 1 else 0
        // Match TVS BluetoothUtil.getIceBatteryLevel() buckets (0..5)
        val batteryBucket = when {
            batteryPercent < 10 -> 0
            batteryPercent < 20 -> 1
            batteryPercent < 40 -> 2
            batteryPercent < 60 -> 3
            batteryPercent < 80 -> 4
            else -> 5
        }
        val signalNibble = signalLevel.coerceIn(0, 5)
        val tempByte = ((ambientTempC ?: 0) + 40).coerceIn(-128, 127)

        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = OutboundPacketId.MOBILE_DATA_KEEPALIVE.toByte()
        b[2] = (((signalNibble and 0x0F) shl 4) or (batteryBucket and 0x0F)).toByte()
        b[3] = overspeedLimitKph.coerceIn(40, 200).toByte()
        b[4] = tempByte.toByte()
        b[5] = 0x00
        b[6] = hour12.toByte()
        b[7] = cal.get(Calendar.MINUTE).toByte()
        b[8] = cal.get(Calendar.SECOND).toByte()
        b[9] = amPm.toByte()
        b[10] = missedCalls.coerceIn(0, 255).toByte()
        b[11] = networkType.coerceIn(0, 15).toByte()
        b[12] = cal.get(Calendar.DAY_OF_MONTH).toByte()
        b[13] = (cal.get(Calendar.MONTH) + 1).toByte()
        b[14] = (cal.get(Calendar.YEAR) % 100).toByte()
        b[15] = 0x00
        // Bit 0 of byte 16 triggers "Do not disturb turned on" on JUPITER_U566; keep 0x00 (only high nibble for VA state).
        b[16] = ((voiceAssistStatus and 0x0F) shl 4).toByte()
        b[17] = if (findMe) 0x01 else 0x00
        b[18] = 0x00 // JUPITER_U566 uses 0x00 padding at byte 18, no checksum
        b[19] = END_BYTE
        return b
    }

    /**
     * `0x5A 0x4E` navigation control frame (no checksum, big-endian distances/ETA).
     */
    fun navControl0x5A4E(
        distanceToTurnMeters: Int,
        etaMinutes: Int,
        remainingTripMeters: Int,
        pictogramId: Int,
        rowCount: Int = 1,
        active: Boolean = true,
    ): ByteArray {
        val dist = distanceToTurnMeters.coerceIn(0, 65535)
        val eta = etaMinutes.coerceIn(0, 65535)
        val rem = if (!active) 0 else remainingTripMeters.coerceIn(0, 0xFFFFFF)

        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_CONTROL.toByte()
        b[1] = OutboundPacketId.NAV_CONTROL.toByte()
        b[2] = ((dist shr 8) and 0xFF).toByte()
        b[3] = (dist and 0xFF).toByte()
        b[4] = ((eta shr 8) and 0xFF).toByte()
        b[5] = (eta and 0xFF).toByte()
        b[6] = ((rem shr 16) and 0xFF).toByte()
        b[7] = ((rem shr 8) and 0xFF).toByte()
        b[8] = (rem and 0xFF).toByte()
        b[9] = (pictogramId and 0xFF).toByte()
        b[10] = rowCount.coerceIn(1, 2).toByte()
        b[11] = if (active) 0x01 else 0x00
        b[19] = END_BYTE
        return b
    }

    /**
     * `0x5B 0x4F` navigation street/instruction text (up to 17 bytes, 0x00-padded, no checksum).
     */
    fun navText0x4F(text: String): ByteArray = textFrame20(OutboundPacketId.NAV_TEXT, text)

    /**
     * `0x5B 0x4C` custom text row 1 (up to 17 bytes).
     */
    fun textRow1_0x4C(text: String): ByteArray = textFrame20(OutboundPacketId.TEXT_ROW_1, text)

    /**
     * `0x5B 0x63` custom text row 2 (up to 17 bytes).
     */
    fun textRow2_0x63(text: String): ByteArray = textFrame20(OutboundPacketId.TEXT_ROW_2, text)

    /**
     * `0x5B 0x5C` current city / locality string (opt-in weather/location bridge, verified in `ntorq-console` & `TVS-Ronin-App`).
     */
    fun clusterLocation0x5C(city: String): ByteArray =
        textFrame20(OutboundPacketId.WEATHER_LOCATION, city, maxPayloadBytes = 16, withChecksum = false)

    /**
     * `0x5B 0x5D` weather summary string (e.g. `"26C Clear"`, opt-in weather bridge, verified in `ntorq-console`).
     */
    fun clusterWeather0x5D(tempC: Int, conditionLabel: String): ByteArray {
        val label = "${tempC}C ${conditionLabel.trim()}".trim()
        return textFrame20(OutboundPacketId.WEATHER_TEXT, label, maxPayloadBytes = 16, withChecksum = false)
    }

    /**
     * `0x5B 0x52` cluster greeting / rider name (up to 17 bytes).
     */
    fun riderName0x52(name: String): ByteArray = textFrame20(OutboundPacketId.RIDER_NAME, name)

    /**
     * `0x5B 0x62` Jupiter 125 track title frame (16-byte payload + checksum at `b[18]`).
     */
    fun musicTitle0x62(title: String): ByteArray =
        textFrame20(OutboundPacketId.MEDIA_TRACK_TITLE, title, maxPayloadBytes = 16, withChecksum = true)

    /**
     * `0x5B 0x63` Jupiter 125 artist name frame (16-byte payload + checksum at `b[18]`).
     */
    fun musicArtist0x63(artist: String): ByteArray =
        textFrame20(OutboundPacketId.MEDIA_ARTIST, artist, maxPayloadBytes = 16, withChecksum = true)

    /**
     * Music metadata frame (`0x61` album, `0x62` title, `0x63` Jupiter artist).
     * Uses 16-byte payload + `JUPITER_U566` checksum at `b[18]` + `0xFF` end byte.
     */
    fun mediaMeta(dataId: Int, text: String): ByteArray =
        textFrame20(dataId, text, maxPayloadBytes = 16, withChecksum = true)

    /**
     * `0x5B 0x60` play/pause/stop state + media volume frame for `JUPITER_U566`.
     * Matches TVS `BlePacketsProvider.returnPlayPauseState` & `RideLink` (`0x00` = playing,
     * `0x01` = paused, `0x04` = stopped; `b[7]` = volume %) with checksum at `b[18]`.
     *
     * When [includeTrackProgress] is true and [durationMs] > 0, populates `returnPlayPauseStateU577`
     * elapsed/total time bytes (`b[4]=0x01, b[5]=curMin, b[6]=curSec, b[12]=totMin, b[13]=totSec`).
     */
    fun playPauseState0x60(
        isPlaying: Boolean,
        volumePercent: Int = 80,
        isStopped: Boolean = false,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        includeTrackProgress: Boolean = false,
    ): ByteArray {
        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = OutboundPacketId.PLAY_PAUSE_STATE.toByte()
        b[2] = 0x00
        b[3] = when {
            isStopped -> 0x04
            isPlaying -> 0x00
            else -> 0x01
        }.toByte()
        if (includeTrackProgress && !isStopped && durationMs > 0L) {
            val curTotalSec = (positionMs.coerceIn(0L, durationMs) / 1000L).toInt()
            val durTotalSec = (durationMs / 1000L).toInt()
            b[4] = 0x01
            b[5] = (curTotalSec / 60).coerceIn(0, 255).toByte()
            b[6] = (curTotalSec % 60).coerceIn(0, 59).toByte()
            b[12] = (durTotalSec / 60).coerceIn(0, 255).toByte()
            b[13] = (durTotalSec % 60).coerceIn(0, 59).toByte()
        }
        b[7] = volumePercent.coerceIn(0, 100).toByte()
        b[19] = END_BYTE
        return applyChecksum(b)
    }

    /**
     * `0x5A 0xF1` cluster brightness (level 1..5).
     * Matches TVS `BlePacketsProvider.sendVehicleControl` for `JUPITER_U566` (theme 2).
     */
    fun brightness0x5AF1(level: Int, nowMillis: Long = System.currentTimeMillis()): ByteArray {
        val clamped = level.coerceIn(1, 5)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val illuminationByte = when (clamped) {
            1 -> 0x60
            2 -> 0x70
            3 -> 0x80
            4 -> 0x90
            else -> 0xA0
        }
        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_CONTROL.toByte()
        b[1] = OutboundPacketId.VEHICLE_CONTROL_BRIGHTNESS.toByte()
        b[2] = illuminationByte.toByte()
        b[3] = 0x07 // JUPITER_U566 value
        b[5] = 0x00
        b[9] = cal.get(Calendar.DAY_OF_MONTH).toByte()
        b[10] = cal.get(Calendar.MONTH).toByte() // 0-based
        b[11] = (cal.get(Calendar.YEAR) and 0xFF).toByte()
        b[12] = 0x01
        b[13] = 0x01
        b[19] = END_BYTE
        return b
    }

    /**
     * `0x5B 0x73` Follow-Me headlamp timer for `JUPITER_U566` (10s, 20s, or 30s).
     * Frame: `5B 73 0A 12 02 00 00 <msHi> <msLo> <checksum> 00... FF` (checksums: `0xAB`, `0x74`, `0x3D`).
     */
    fun followMeHeadlamp0x73(seconds: Int): ByteArray {
        val clampedSec = when {
            seconds <= 15 -> 10
            seconds <= 25 -> 20
            else -> 30
        }
        val ms = clampedSec * 1000
        val hi = (ms ushr 8) and 0xFF
        val lo = ms and 0xFF
        val cmd = 0x0A
        val id = 0x12
        val len = 0x02
        val cksum = (-(cmd + id + len + hi + lo)) and 0xFF
        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = OutboundPacketId.CALIBRATION.toByte()
        b[2] = cmd.toByte()
        b[3] = id.toByte()
        b[4] = len.toByte()
        b[5] = 0x00
        b[6] = 0x00
        b[7] = hi.toByte()
        b[8] = lo.toByte()
        b[9] = cksum.toByte()
        b[19] = END_BYTE
        return b
    }

    /**
     * Generic `0x5B 0x73` calibration command (`BlePacketsProvider.sendCalibrationUpdate`):
     * `5B 73 <command> <id> <len> <data4> <checksum> 00... FF`.
     * Commands: `0x05` (Read), `0x08` (Write Request), `0x0A` (Write).
     * IDs: `9` (iSS wait timer), `18` (Follow-Me headlamp), `23` (TSL auto-cancel).
     */
    fun calibrationUpdate0x73(
        calibrationId: Int,
        value: Int,
        command: Int = CALIBRATION_CMD_WRITE,
    ): ByteArray {
        require(value >= 0) { "Calibration value must not be negative" }
        // Encode unsigned big-endian bytes right-aligned inside b[5..8] (matches followMeHeadlamp0x73 & 0x5A 0x37).
        val raw = when {
            value <= 0xFF -> byteArrayOf((value and 0xFF).toByte())
            value <= 0xFFFF -> byteArrayOf(((value ushr 8) and 0xFF).toByte(), (value and 0xFF).toByte())
            value <= 0xFFFFFF -> byteArrayOf(
                ((value ushr 16) and 0xFF).toByte(),
                ((value ushr 8) and 0xFF).toByte(),
                (value and 0xFF).toByte(),
            )
            else -> byteArrayOf(
                ((value ushr 24) and 0xFF).toByte(),
                ((value ushr 16) and 0xFF).toByte(),
                ((value ushr 8) and 0xFF).toByte(),
                (value and 0xFF).toByte(),
            )
        }
        val len = raw.size
        val data4 = ByteArray(4)
        raw.copyInto(data4, destinationOffset = 4 - len)
        val sum = command + calibrationId + len + data4.sumOf { it.toInt() and 0xFF }
        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = OutboundPacketId.CALIBRATION.toByte()
        b[2] = (command and 0xFF).toByte()
        b[3] = (calibrationId and 0xFF).toByte()
        b[4] = len.toByte()
        data4.copyInto(b, destinationOffset = 5)
        b[9] = ((-sum) and 0xFF).toByte()
        b[19] = END_BYTE
        return b
    }

    fun calibrationRead0x73(calibrationId: Int): ByteArray =
        calibrationUpdate0x73(calibrationId = calibrationId, value = 0, command = CALIBRATION_CMD_READ)

    const val CALIBRATION_CMD_READ = 0x05
    const val CALIBRATION_CMD_WRITE_REQUEST = 0x08
    const val CALIBRATION_CMD_WRITE = 0x0A

    const val CALIBRATION_ID_ISS_WAIT = 9
    const val CALIBRATION_ID_FOLLOW_ME_HEADLAMP = 18
    const val CALIBRATION_ID_TSL_AUTO_CANCEL = 23

    /**
     * Single 20-byte `0x5B 0x43` caller packet for `JUPITER_U566`
     * matching TVS `TelephonyUtils.writeJupiterCallerInformationToCluster`.
     */
    fun jupiterCaller0x43(callerDisplay: String): ByteArray =
        textFrame20(OutboundPacketId.CALLER_INFO, callerDisplay.removePrefix("+91").trim())

    /**
     * Clears any ringing caller banner from the cluster (`0x5B 0x43` empty payload).
     */
    fun clearCaller0x43(): ByteArray =
        textFrame20(OutboundPacketId.CALLER_INFO, "")

    /**
     * Three-packet `0x5B 0x43` caller ID sequence (21 bytes each, legacy/NTORQ variant).
     */
    fun callerFrames0x43(
        nationalNumber: String?,
        countryCode: String? = null,
        contactName: String? = null,
    ): List<ByteArray> {
        val list = ArrayList<ByteArray>(3)
        if (!nationalNumber.isNullOrBlank()) list += callerPacket(0x01, nationalNumber)
        if (!countryCode.isNullOrBlank()) list += callerPacket(0x03, countryCode)
        if (!contactName.isNullOrBlank()) list += callerPacket(0x02, JupiterTextSanitizer.sanitize(contactName, 17))
        return list
    }

    private fun callerPacket(subId: Int, text: String): ByteArray {
        val bytes = JupiterTextSanitizer.truncateUtf8Bytes(text, 17)
        val b = ByteArray(21)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = OutboundPacketId.CALLER_INFO.toByte()
        b[2] = subId.toByte()
        bytes.copyInto(b, destinationOffset = 3)
        b[20] = END_BYTE
        return b
    }

    private fun textFrame20(
        dataId: Int,
        text: String,
        maxPayloadBytes: Int = 17,
        withChecksum: Boolean = false,
    ): ByteArray {
        val limit = maxPayloadBytes.coerceIn(1, 17)
        val clean = JupiterTextSanitizer.sanitize(text, maxBytes = limit)
        val bytes = JupiterTextSanitizer.truncateUtf8Bytes(clean, limit)
        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = dataId.toByte()
        bytes.copyInto(b, destinationOffset = 2)
        b[19] = END_BYTE
        return if (withChecksum) applyChecksum(b) else b
    }
}
