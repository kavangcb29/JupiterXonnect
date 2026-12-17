package dev.jupiter.xonnect.protocol

import java.util.UUID

/**
 * GATT identifiers and discovery rules verified from TVS Connect v8.14.3
 * (`JupiterBLEConnectionConfig`) and live S24 FE Bluetooth dumps (`TVSNT0FHB1790`).
 */
object SmartXonnectGatt {
    // ASCII: "TVSM-VGSA-SBEN-TORQ"
    val SERVICE_UUID: UUID = UUID.fromString("5456534d-5647-5341-5342-454e544f5251")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("00005352-0000-1000-8000-00805f9b34fb")
    val NOTIFY_CHAR_UUID: UUID = UUID.fromString("00005354-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val TARGET_MTU = 515
    const val FRAME_SIZE = 20

    private val NAME_PREFIXES = listOf("TVSNT", "TVSBT", "JUPITER", "TVS")

    fun matchScore(name: String?, advertisedUuids: List<UUID>): Int {
        var score = 0
        if (advertisedUuids.any { it == SERVICE_UUID }) score += 100
        val upper = name?.trim()?.uppercase().orEmpty()
        if (upper.startsWith("TVSNT") || upper.startsWith("JUPITER")) {
            score += 50
        } else if (NAME_PREFIXES.any { upper.contains(it) }) {
            score += 25
        }
        return score
    }
}

object OutboundPacketId {
    const val START_PHONE: Int = 0x5B
    const val START_CONTROL: Int = 0x5A

    const val USER_ID: Int = 0x22
    const val CALLER_INFO: Int = 0x43
    const val MOBILE_DATA_KEEPALIVE: Int = 0x4A
    const val TEXT_ROW_1: Int = 0x4C
    const val NAV_CONTROL: Int = 0x4E
    const val NAV_TEXT: Int = 0x4F
    const val PICTOGRAM_NAME: Int = 0x50
    const val RIDER_NAME: Int = 0x52
    const val SMS: Int = 0x53
    const val PLAY_PAUSE_STATE: Int = 0x60
    const val MEDIA_ALBUM: Int = 0x61
    const val MEDIA_TRACK_TITLE: Int = 0x62
    const val MEDIA_ARTIST: Int = 0x63
    const val MEDIA_TITLE_OR_ALBUM: Int = 0x61
    const val MEDIA_ARTIST_ALT: Int = 0x62
    const val TEXT_ROW_2: Int = 0x63
    const val MEDIA_ARTIST_NEW: Int = 0x65
    const val WEATHER_LOCATION: Int = 0x5C
    const val WEATHER_TEXT: Int = 0x5D
    const val CALIBRATION: Int = 0x73
    const val VEHICLE_CONTROL_BRIGHTNESS: Int = 0xF1
}

object InboundPacketId {
    const val START_PRIMARY: Int = 0x5A
    const val START_ALT_9B: Int = 0x9B
    const val START_ALT_5B: Int = 0x5B
    const val START_CHALLENGE: Int = 0x9A

    const val PRIMARY_TELEMETRY: Int = 0x10
    const val SERVICE_DIAGNOSTICS: Int = 0x11
    const val ENGINE_TELEMETRY: Int = 0x18
    const val ECONOMY_TELEMETRY: Int = 0x19
    const val CALIBRATION_RESPONSE: Int = 0x37
    const val DOC_TRANSFER_REQ: Int = 0x54
    const val MUSIC_COMMAND: Int = 0x6B
    const val AUTH_CHALLENGE: Int = 0xF2
}
