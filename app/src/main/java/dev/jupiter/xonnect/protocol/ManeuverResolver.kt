package dev.jupiter.xonnect.protocol

/**
 * Maps navigation instruction strings to Jupiter 125 (`JUPITER_U566`, `speedoSWVersion < 7`)
 * pictogram IDs verified against TVS Connect v8.14.3 `ManeuverUtils` & `BleNavigationDataSourceImp`.
 */
object ManeuverResolver {
    const val LEFT = 0
    const val SHARP_LEFT = 1
    const val SLIGHT_LEFT = 2
    const val RIGHT = 3
    const val SHARP_RIGHT = 4
    const val SLIGHT_RIGHT = 5
    const val U_TURN_LEFT = 6
    const val STRAIGHT = 7
    const val ARRIVED = 8
    const val T_JUNCTION_LEFT = 11
    const val T_JUNCTION_RIGHT = 12
    const val FORK_LEFT = 15
    const val FORK_RIGHT = 16
    const val MERGE_LEFT = 17
    const val MERGE_RIGHT = 18
    const val EXIT_LEFT = 19
    const val EXIT_RIGHT = 20
    const val CROSSROAD = 21
    const val U_TURN_RIGHT = 41
    const val ROUNDABOUT_SLIGHT_LEFT = 65
    const val ROUNDABOUT_SHARP_LEFT = 66
    const val ROUNDABOUT_SLIGHT_RIGHT = 67
    const val ROUNDABOUT_STRAIGHT = 68
    const val ROUNDABOUT_RIGHT = 69
    const val ROUNDABOUT_SHARP_RIGHT = 70
    const val ROUNDABOUT_U_TURN = 71

    private val DURATION_OR_DIST_LEFT_REGEX = Regex("""\b\d+(?:\.\d+)?\s*(?:km|kms|m|mi|ft|min|mins|hr|hrs|h)\s+left\b""")
    private val ROUNDABOUT_EXIT_REGEX = Regex("""\b(\d+)(?:st|nd|rd|th)?\s+exit\b""")

    fun resolvePictogram(instruction: String, fallbackHint: String = ""): Int {
        resolveFromText(instruction)?.let { return it }
        if (fallbackHint.isNotBlank()) {
            resolveFromText(fallbackHint)?.let { return it }
        }
        return STRAIGHT
    }

    fun shortActionTag(pictogramId: Int, rawInstruction: String = ""): String {
        val exitMatch = ROUNDABOUT_EXIT_REGEX.find(rawInstruction.lowercase())
        if (pictogramId in 65..71 && exitMatch != null) {
            return "RDBT Ex${exitMatch.groupValues[1]}"
        }
        return when (pictogramId) {
            LEFT -> "LFT"
            SHARP_LEFT -> "SH LFT"
            SLIGHT_LEFT -> if ("keep" in rawInstruction.lowercase()) "KP LFT" else "SL LFT"
            RIGHT -> "RGT"
            SHARP_RIGHT -> "SH RGT"
            SLIGHT_RIGHT -> if ("keep" in rawInstruction.lowercase()) "KP RGT" else "SL RGT"
            U_TURN_LEFT, U_TURN_RIGHT -> "UTURN"
            STRAIGHT -> "STRT"
            ARRIVED -> "ARRIV"
            T_JUNCTION_LEFT -> "T LFT"
            T_JUNCTION_RIGHT -> "T RGT"
            FORK_LEFT -> "FRK LFT"
            FORK_RIGHT -> "FRK RGT"
            MERGE_LEFT -> "MRG LFT"
            MERGE_RIGHT -> "MRG RGT"
            EXIT_LEFT -> "EXT LFT"
            EXIT_RIGHT -> "EXT RGT"
            CROSSROAD -> "XROAD"
            ROUNDABOUT_SHARP_LEFT -> "RDBT SHL"
            ROUNDABOUT_SLIGHT_LEFT -> "RDBT SLL"
            ROUNDABOUT_SHARP_RIGHT -> "RDBT SHR"
            ROUNDABOUT_SLIGHT_RIGHT -> "RDBT SLR"
            ROUNDABOUT_RIGHT -> "RDBT RGT"
            ROUNDABOUT_U_TURN -> "RDBT UTN"
            ROUNDABOUT_STRAIGHT -> "RDBT"
            else -> "GO"
        }
    }

    private fun resolveFromText(raw: String): Int? {
        val cleaned = DURATION_OR_DIST_LEFT_REGEX.replace(raw.lowercase().trim(), " ")
        val text = cleaned.trim()
        if (text.isBlank()) return null

        return when {
            "arrive" in text || "destination" in text || "reached" in text -> ARRIVED
            "roundabout" in text || "rotary" in text || "traffic circle" in text -> when {
                "u-turn" in text || "u turn" in text -> ROUNDABOUT_U_TURN
                "sharp left" in text -> ROUNDABOUT_SHARP_LEFT
                "slight left" in text -> ROUNDABOUT_SLIGHT_LEFT
                "sharp right" in text -> ROUNDABOUT_SHARP_RIGHT
                "slight right" in text -> ROUNDABOUT_SLIGHT_RIGHT
                "right" in text -> ROUNDABOUT_RIGHT
                "left" in text -> ROUNDABOUT_SLIGHT_LEFT
                else -> ROUNDABOUT_STRAIGHT
            }
            "u-turn" in text || "u turn" in text || "uturn" in text ->
                if ("right" in text) U_TURN_RIGHT else U_TURN_LEFT
            "fork" in text -> if ("right" in text) FORK_RIGHT else FORK_LEFT
            "merge" in text -> if ("right" in text) MERGE_RIGHT else MERGE_LEFT
            "exit" in text || "off ramp" in text || "off-ramp" in text || "ramp" in text ->
                if ("left" in text) EXIT_LEFT else EXIT_RIGHT
            "sharp left" in text -> SHARP_LEFT
            "sharp right" in text -> SHARP_RIGHT
            "slight left" in text || "keep left" in text || "stay left" in text || "bear left" in text -> SLIGHT_LEFT
            "slight right" in text || "keep right" in text || "stay right" in text || "bear right" in text -> SLIGHT_RIGHT
            "left" in text -> LEFT
            "right" in text -> RIGHT
            "straight" in text || "continue" in text || "head " in text -> STRAIGHT
            else -> null
        }
    }

    fun labelFor(pictogramId: Int): String = when (pictogramId) {
        LEFT -> "Left"
        SHARP_LEFT -> "Sharp Left"
        SLIGHT_LEFT -> "Slight Left"
        RIGHT -> "Right"
        SHARP_RIGHT -> "Sharp Right"
        SLIGHT_RIGHT -> "Slight Right"
        U_TURN_LEFT -> "U-Turn Left"
        STRAIGHT -> "Straight"
        ARRIVED -> "Arrived"
        FORK_LEFT -> "Fork Left"
        FORK_RIGHT -> "Fork Right"
        MERGE_LEFT -> "Merge Left"
        MERGE_RIGHT -> "Merge Right"
        EXIT_LEFT -> "Exit Left"
        EXIT_RIGHT -> "Exit Right"
        U_TURN_RIGHT -> "U-Turn Right"
        in 65..71 -> "Roundabout"
        else -> "Nav #$pictogramId"
    }
}
