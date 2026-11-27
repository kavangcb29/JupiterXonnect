package dev.jupiter.xonnect.bridges

import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.ManeuverResolver
import kotlin.math.roundToInt

data class ParsedNavStep(
    val sourcePackage: String,
    val distanceToTurnMeters: Int,
    val etaMinutes: Int,
    val remainingMeters: Int,
    val pictogramId: Int,
    val instructionText: String,
    val streetText: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val clusterLine: String
        get() = JupiterTextSanitizer.compressNavigation(
            if (streetText.isNotBlank()) streetText else instructionText
        )
}

/**
 * Parses Android turn-by-turn navigation notifications from Google Maps, Waze,
 * Organic Maps, OsmAnd, and Mappls without needing any cloud SDK or API key.
 *
 * Handles both observed Google Maps Android layouts:
 * 1. `title = "550 m"`, `text = "MG Road"`, `subText = "12 min · 4.2 km · 6:45 PM ETA"`
 * 2. `title = "Arrive at 11:41 AM"`, `text = "Drive 1 min (450 m) to Home"`
 * 3. Standard `"Turn left onto MG Road"` + `"550 m · 12 min"`
 */
object NavNotificationParser {

    val DEFAULT_NAV_PACKAGES = setOf(
        "com.google.android.apps.maps",
        "com.waze",
        "app.organicmaps",
        "net.osmand",
        "net.osmand.plus",
        "com.mappls.sdk.maps",
        "com.mmi.maps",
    )

    // Require a non-letter after unit so "1 min" never matches "1 mi".
    private val DISTANCE_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*(km|m|mi|ft)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )

    private val DURATION_HR_MIN_REGEX = Regex(
        """(?:(\d+)\s*hr?\s*)?(\d+)\s*min(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(
        packageName: String,
        title: String?,
        text: String?,
        bigText: String?,
        subText: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): ParsedNavStep? {
        if (packageName !in DEFAULT_NAV_PACKAGES) return null

        val t = title?.trim().orEmpty()
        val body = text?.trim().orEmpty()
        val big = bigText?.trim().orEmpty()
        val sub = subText?.trim().orEmpty()

        val combinedForValidation = "$t $body $big $sub"
        // Ignore non-navigation status notifications (e.g. "Maps - Downloading offline area")
        val hasDistance = DISTANCE_REGEX.containsMatchIn(combinedForValidation)
        val hasNavKeyword = listOf("turn", "left", "right", "straight", "roundabout", "arrive", "drive", "eta", "head ")
            .any { it in combinedForValidation.lowercase() }
        if (!hasDistance && !hasNavKeyword) return null

        val titleOnlyDist = parseDistanceIfPure(t)
        val bodyDist = extractAllDistancesMeters(body).firstOrNull()
        val bigDist = extractAllDistancesMeters(big).firstOrNull()

        val distToTurn = titleOnlyDist ?: bodyDist ?: bigDist ?: 0
        val subDistances = extractAllDistancesMeters(sub)
        val remainingMeters = subDistances.lastOrNull() ?: distToTurn

        val etaMinutes = extractEtaMinutes("$sub $body $big") ?: 0

        val instructionSource = when {
            titleOnlyDist == null && t.isNotBlank() -> t
            big.isNotBlank() -> big
            body.isNotBlank() -> body
            else -> "Straight"
        }

        val streetSource = when {
            titleOnlyDist != null && body.isNotBlank() -> body
            body.isNotBlank() && body != instructionSource -> body
            else -> instructionSource
        }

        val picto = ManeuverResolver.resolvePictogram(
            instruction = instructionSource,
            fallbackHint = "$t $body $big",
        )

        return ParsedNavStep(
            sourcePackage = packageName,
            distanceToTurnMeters = distToTurn,
            etaMinutes = etaMinutes,
            remainingMeters = remainingMeters,
            pictogramId = picto,
            instructionText = instructionSource,
            streetText = streetSource,
            updatedAtMs = nowMs,
        )
    }

    private fun parseDistanceIfPure(raw: String): Int? {
        val m = DISTANCE_REGEX.matchEntire(raw.trim()) ?: return null
        return toMeters(m.groupValues[1].toDoubleOrNull() ?: return null, m.groupValues[2])
    }

    private fun extractAllDistancesMeters(raw: String): List<Int> {
        if (raw.isBlank()) return emptyList()
        return DISTANCE_REGEX.findAll(raw).mapNotNull { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            toMeters(v, m.groupValues[2])
        }.toList()
    }

    private fun toMeters(value: Double, unit: String): Int = when (unit.lowercase()) {
        "km" -> (value * 1000.0).roundToInt()
        "m" -> value.roundToInt()
        "mi" -> (value * 1609.34).roundToInt()
        "ft" -> (value * 0.3048).roundToInt()
        else -> value.roundToInt()
    }

    private fun extractEtaMinutes(raw: String): Int? {
        val m = DURATION_HR_MIN_REGEX.find(raw) ?: return null
        val hrs = m.groupValues[1].toIntOrNull() ?: 0
        val mins = m.groupValues[2].toIntOrNull() ?: 0
        return hrs * 60 + mins
    }
}
