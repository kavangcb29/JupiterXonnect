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
        val rem = if (remainingTripMeters > 0) remainingTripMeters.coerceAtMost(0xFFFFFF) else dist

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
     * `0x5B 0x52` cluster greeting / rider name (up to 17 bytes).
     */
    fun riderName0x52(name: String): ByteArray = textFrame20(OutboundPacketId.RIDER_NAME, name)

    /**
     * `0x5B 0x62` Jupiter 125 track title frame (matches `BleMusicDataSourceImpl` + `returnMusicPacket(..., 98)`).
     */
    fun musicTitle0x62(title: String): ByteArray = textFrame20(OutboundPacketId.MEDIA_TRACK_TITLE, title)

    /**
     * `0x5B 0x63` Jupiter 125 artist name frame (matches `BleMusicDataSourceImpl` + `returnMusicPacket(..., 99)`).
     */
    fun musicArtist0x63(artist: String): ByteArray = textFrame20(OutboundPacketId.MEDIA_ARTIST, artist)

    /**
     * Music metadata frame (`0x61` album, `0x62` title, `0x63` Jupiter artist, `0x65` Raider artist).
     * Matches `BlePacketsProvider.returnMusicPacket`: `[5B, dataId] + 17 bytes 0x00-padded + [FF]`.
     */
    fun mediaMeta(dataId: Int, text: String): ByteArray = textFrame20(dataId, text)

    /**
     * `0x5B 0x60` play/pause/stop state + media volume frame for `JUPITER_U566`.
     * Matches TVS `BlePacketsProvider.returnPlayPauseState` + `getCurrentState` + `addMusicVolume`:
     * `b[3]`: `0` = Playing, `1` = Paused, `4` = Stopped; `b[7]`: stream volume percentage (`0..100`); `b[19] = 0xFF`.
     */
    fun playPauseState0x60(
        isPlaying: Boolean,
        volumePercent: Int = 80,
        isStopped: Boolean = false,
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
        b[7] = volumePercent.coerceIn(0, 100).toByte()
        b[19] = END_BYTE
        return b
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

    private fun textFrame20(dataId: Int, text: String): ByteArray {
        val clean = JupiterTextSanitizer.sanitize(text, maxBytes = 17)
        val bytes = JupiterTextSanitizer.truncateUtf8Bytes(clean, 17)
        val b = ByteArray(FRAME_SIZE)
        b[0] = OutboundPacketId.START_PHONE.toByte()
        b[1] = dataId.toByte()
        bytes.copyInto(b, destinationOffset = 2)
        b[19] = END_BYTE
        return b
    }
}
