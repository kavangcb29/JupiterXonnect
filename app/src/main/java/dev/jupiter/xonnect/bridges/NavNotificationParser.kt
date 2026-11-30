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
    val towardText: String = "",
    val thenHint: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val clusterLine: String
        get() = NavNotificationParser.formatClusterCue(this)
}

/**
 * Parses Android turn-by-turn navigation notifications from Google Maps, Waze,
 * Organic Maps, OsmAnd, and Mappls without needing any cloud SDK or API key.
 *
 * Normalizes Android ICU non-breaking spaces (`\u00A0`, `\u202F`) and bidi markers,
 * handles both standard notification extras and `RemoteViews` text lines, and
 * separates next-turn distance, total remaining distance, and ETA cleanly.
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

    private val UNICODE_WS_REGEX = Regex("[\\u00A0\\u2007\\u2009\\u202F\\s]+")
    private val BIDI_AND_ZERO_WIDTH_REGEX = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val THOUSANDS_COMMA_REGEX = Regex("""(\d),(\d{3})(?!\d)""")
    private val DECIMAL_COMMA_REGEX = Regex("""(\d),(\d{1,2})(?=\s*(?:km|kms|m|mi|ft|yd)\b)""", RegexOption.IGNORE_CASE)

    // Require a non-letter after unit so "1 min" never matches "1 mi",
    // and ignore street names such as "100 Feet Road" / "80 ft Rd".
    private val DISTANCE_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*(km|kms|kilometers?|kilometres?|m|meters?|metres?|mi|miles?|ft|feet|yd|yds)(?![A-Za-z])(?!\s*(?:rd|road|ring|cross|main|st|street|ave|avenue|lane|ln|blvd|phase|sector|block|stage)\b)""",
        RegexOption.IGNORE_CASE,
    )

    // Supports "1 hr 12 min", "1 h 5 mins", "2 hrs", "12 min", "12 mins", "< 1 min".
    private val DURATION_HR_MIN_REGEX = Regex(
        """(?:(\d+)\s*(?:hrs?|hours?|h)\s*)?(\d+)\s*(?:mins?|minutes?)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )
    private val DURATION_HR_ONLY_REGEX = Regex(
        """(\d+)\s*(?:hrs?|hours?|h)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )
    private val DURATION_COMPACT_H_M_REGEX = Regex(
        """(\d+)\s*h\s*(\d+)\s*m(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val noBidi = BIDI_AND_ZERO_WIDTH_REGEX.replace(raw, "")
        val asciiSpaces = UNICODE_WS_REGEX.replace(noBidi, " ").trim()
        val noThousands = THOUSANDS_COMMA_REGEX.replace(asciiSpaces, "$1$2")
        return DECIMAL_COMMA_REGEX.replace(noThousands, "$1.$2")
    }

    fun parse(
        packageName: String,
        title: String?,
        text: String?,
        bigText: String?,
        subText: String?,
        extraLines: List<String> = emptyList(),
        previousStep: ParsedNavStep? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ParsedNavStep? {
        if (packageName !in DEFAULT_NAV_PACKAGES) return null

        val t = normalizeText(title)
        val body = normalizeText(text)
        val big = normalizeText(bigText)
        val sub = normalizeText(subText)
        val cleanExtras = extraLines.map { normalizeText(it) }.filter { it.isNotBlank() }.distinct()

        val allSegments = buildList {
            if (t.isNotBlank()) add(t)
            if (body.isNotBlank()) add(body)
            if (big.isNotBlank()) add(big)
            if (sub.isNotBlank()) add(sub)
            addAll(cleanExtras)
        }
        val combinedForValidation = allSegments.joinToString(" ")
        if (combinedForValidation.isBlank()) return null

        // Ignore non-navigation status notifications (e.g. "Maps - Downloading offline area")
        val hasDistance = DISTANCE_REGEX.containsMatchIn(combinedForValidation)
        val hasEta = extractEtaMinutes(combinedForValidation) != null
        val lowerCombined = combinedForValidation.lowercase()
        val hasNavKeyword = listOf(
            "turn", "left", "right", "straight", "roundabout", "rotary",
            "arrive", "destination", "reached", "drive", "eta", "head ",
            "merge", "fork", "exit", "ramp", "u-turn", "u turn", "continue",
        ).any { it in lowerCombined }
        if (!hasDistance && !hasNavKeyword) return null
        if ("downloading" in lowerCombined && !hasEta && !("turn" in lowerCombined || "arrive" in lowerCombined)) {
            return null
        }

        // Next-turn distance: prioritize title (pure or prefixed like "550 m · Turn left"),
        // then body/bigText/RemoteViews lines, excluding summary lines and lookahead ("Then ...") lines.
        val titleDistances = extractAllDistancesMeters(t)
        val bodyDistances = extractAllDistancesMeters(body)
        val bigDistances = extractAllDistancesMeters(big)
        val subDistances = extractAllDistancesMeters(sub)
        val extraTurnDist = cleanExtras
            .filter { !looksLikeSummaryLine(it) && !looksLikeFollowUpLine(it) }
            .sortedByDescending { if (parseDistanceIfPure(it) != null) 1 else 0 }
            .flatMap { extractAllDistancesMeters(it) }
            .firstOrNull()

        val rawDistToTurn = parseDistanceIfPure(t)
            ?: titleDistances.firstOrNull()
            ?: parseDistanceIfPure(body)
            ?: extraTurnDist
            ?: bodyDistances.firstOrNull()
            ?: bigDistances.firstOrNull()
            ?: subDistances.firstOrNull()

        // Total remaining distance & ETA: prefer explicit summary lines ("12 min · 4.2 km · 6:45 PM ETA")
        // across subText, RemoteViews lines, bigText, body, and title.
        val summaryCandidates = buildList {
            if (sub.isNotBlank()) add(sub)
            addAll(cleanExtras.filter { looksLikeSummaryLine(it) })
            if (big.isNotBlank() && looksLikeSummaryLine(big)) add(big)
            if (body.isNotBlank() && looksLikeSummaryLine(body)) add(body)
        }

        val etaFromSummary = summaryCandidates.firstNotNullOfOrNull { extractEtaMinutes(it) }
        val etaMinutes = etaFromSummary
            ?: allSegments.firstNotNullOfOrNull { extractEtaMinutes(it) }
            ?: previousStep?.takeIf { nowMs - it.updatedAtMs < 20_000L }?.etaMinutes
            ?: 0

        val remainingFromSummary = summaryCandidates
            .flatMap { extractAllDistancesMeters(it) }
            .lastOrNull()

        val allDistances = allSegments.flatMap { extractAllDistancesMeters(it) }
        val distToTurn = rawDistToTurn
            ?: previousStep?.takeIf {
                nowMs - it.updatedAtMs < 15_000L && it.instructionText == t.ifBlank { body }
            }?.distanceToTurnMeters
            ?: 0

        val remainingMeters = when {
            remainingFromSummary != null -> maxOf(remainingFromSummary, distToTurn)
            allDistances.size >= 2 -> maxOf(allDistances.last(), distToTurn)
            previousStep != null && nowMs - previousStep.updatedAtMs < 20_000L && previousStep.remainingMeters >= distToTurn ->
                previousStep.remainingMeters
            else -> distToTurn
        }

        val titleIsPureDist = parseDistanceIfPure(t) != null
        val nonSummaryExtras = cleanExtras.filter {
            !looksLikeSummaryLine(it) &&
                !looksLikeFollowUpLine(it) &&
                parseDistanceIfPure(it) == null &&
                extractEtaMinutes(it) == null
        }

        val instructionSource = when {
            !titleIsPureDist && t.isNotBlank() -> t
            big.isNotBlank() && parseDistanceIfPure(big) == null -> big
            body.isNotBlank() && parseDistanceIfPure(body) == null -> body
            nonSummaryExtras.isNotEmpty() -> nonSummaryExtras.first()
            t.isNotBlank() -> t
            else -> "Straight"
        }

        val streetSource = when {
            titleIsPureDist && body.isNotBlank() && !looksLikeFollowUpLine(body) -> body
            body.isNotBlank() &&
                body != instructionSource &&
                !looksLikeSummaryLine(body) &&
                !looksLikeFollowUpLine(body) &&
                !isTowardOnlyPhrase(body) -> body
            nonSummaryExtras.isNotEmpty() -> nonSummaryExtras.last()
            else -> instructionSource
        }

        val allNavText = listOfNotNull(
            instructionSource.takeIf { it.isNotBlank() },
            streetSource.takeIf { it.isNotBlank() },
            t.takeIf { it.isNotBlank() },
            body.takeIf { it.isNotBlank() },
            big.takeIf { it.isNotBlank() },
            *cleanExtras.toTypedArray(),
        )
        val towardText = extractTowardLandmark(allNavText)
        val thenHint = extractThenHint(allNavText)

        val picto = ManeuverResolver.resolvePictogram(
            instruction = instructionSource,
            fallbackHint = "$t $body $big ${cleanExtras.joinToString(" ")}",
        )

        return ParsedNavStep(
            sourcePackage = packageName,
            distanceToTurnMeters = distToTurn,
            etaMinutes = etaMinutes,
            remainingMeters = remainingMeters,
            pictogramId = picto,
            instructionText = instructionSource,
            streetText = streetSource,
            towardText = towardText,
            thenHint = thenHint,
            updatedAtMs = nowMs,
        )
    }

    internal fun formatClusterCue(step: ParsedNavStep): String {
        val actionTag = ManeuverResolver.shortActionTag(
            step.pictogramId,
            "${step.instructionText} ${step.streetText}",
        )
        val roadFromStreet = stripLeadingTurnVerbs(step.streetText)
        val roadFromInstruction = stripLeadingTurnVerbs(step.instructionText)
        val rawRoad = when {
            roadFromStreet.isNotBlank() &&
                !isPureDirectionVerb(step.streetText) &&
                !looksLikeFollowUpLine(step.streetText) &&
                !isTowardOnlyPhrase(step.streetText) -> roadFromStreet
            roadFromInstruction.isNotBlank() -> roadFromInstruction
            else -> roadFromStreet
        }
        val cleanRoad = JupiterTextSanitizer.compressNavigation(rawRoad)
        val parts = buildList {
            add(actionTag)
            if (cleanRoad.isNotBlank() && !cleanRoad.equals(actionTag, ignoreCase = true)) {
                add(cleanRoad)
            }
            if (step.towardText.isNotBlank()) {
                val twd = JupiterTextSanitizer.compressNavigation(step.towardText)
                if (twd.isNotBlank() && (cleanRoad.isBlank() || !cleanRoad.equals(twd, ignoreCase = true))) {
                    add("twd $twd")
                }
            }
            if (step.thenHint.isNotBlank()) {
                add("nx ${step.thenHint}")
            }
        }
        return JupiterTextSanitizer.sanitize(parts.joinToString(" "), maxBytes = 64)
    }

    private fun isTowardOnlyPhrase(raw: String): Boolean {
        val lower = raw.lowercase().trim()
        return lower.startsWith("toward ") ||
            lower.startsWith("towards ") ||
            (("keep left toward" in lower || "keep right toward" in lower) && " onto " !in lower)
    }

    private fun looksLikeFollowUpLine(raw: String): Boolean {
        val lower = raw.lowercase().trim()
        return lower.startsWith("then ") || lower.startsWith("after ")
    }

    private fun extractTowardLandmark(lines: List<String>): String {
        val towardRegex = Regex("""\btowards?\s+(.+?)(?:\s*[·|•]|$)""", RegexOption.IGNORE_CASE)
        for (line in lines) {
            towardRegex.find(line)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank()) return target
            }
        }
        return ""
    }

    private fun extractThenHint(lines: List<String>): String {
        val thenLine = lines.firstOrNull { line ->
            val lower = line.lowercase()
            "then " in lower
        } ?: return ""
        val fragment = thenLine.substringAfter("then ", missingDelimiterValue = "")
            .ifBlank { thenLine.substringAfter("Then ", missingDelimiterValue = "") }
            .trim()
        if (fragment.isBlank()) return ""
        val nextPicto = ManeuverResolver.resolvePictogram(fragment)
        return ManeuverResolver.shortActionTag(nextPicto, fragment)
    }

    private fun stripLeadingTurnVerbs(raw: String): String {
        var text = raw.trim()
        text = Regex("""^\d+(?:\.\d+)?\s*(?:km|kms|m|mi|ft|yd)\s*[·•-]?\s*""", RegexOption.IGNORE_CASE)
            .replace(text, "")
        text = Regex(
            """^(?:at\s+the\s+roundabout,?\s*)?(?:take\s+(?:the\s+)?\d+(?:st|nd|rd|th)?\s+exit\s+(?:onto|to)\s+|turn\s+(?:sharp|slight)?\s*(?:left|right)\s+(?:onto|on|to)\s+|keep\s+(?:left|right)\s+(?:onto|to\s+stay\s+on|at\s+the\s+fork|toward)?\s*|continue\s+(?:straight\s+)?(?:onto|on|toward)\s+|head\s+(?:north|south|east|west|straight)\s+(?:on|toward)\s+|make\s+a\s+u-?turn\s+(?:onto|on|at)?\s*)""",
            RegexOption.IGNORE_CASE,
        ).replace(text, "")
        text = Regex("""\btowards?\s+.+$""", RegexOption.IGNORE_CASE).replace(text, "")
        return text.trim()
    }

    private fun isPureDirectionVerb(raw: String): Boolean {
        val stripped = stripLeadingTurnVerbs(raw)
        return stripped.isBlank() || stripped.lowercase() in setOf(
            "turn left", "turn right", "sharp left", "sharp right",
            "slight left", "slight right", "keep left", "keep right",
            "continue", "continue straight", "make a u-turn", "u-turn", "roundabout",
        )
    }

    private fun looksLikeSummaryLine(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase()
        return extractEtaMinutes(raw) != null ||
            "eta" in lower ||
            "remaining" in lower ||
            "to destination" in lower ||
            "km left" in lower ||
            "mi left" in lower ||
            "arriving" in lower ||
            ("·" in raw && DISTANCE_REGEX.containsMatchIn(raw))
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
        "km", "kms", "kilometer", "kilometers", "kilometre", "kilometres" -> (value * 1000.0).roundToInt()
        "m", "meter", "meters", "metre", "metres" -> value.roundToInt()
        "mi", "mile", "miles" -> (value * 1609.34).roundToInt()
        "ft", "feet" -> (value * 0.3048).roundToInt()
        "yd", "yds" -> (value * 0.9144).roundToInt()
        else -> value.roundToInt()
    }

    internal fun extractEtaMinutes(raw: String): Int? {
        if (raw.isBlank()) return null
        val norm = normalizeText(raw)
        DURATION_HR_MIN_REGEX.find(norm)?.let { m ->
            val hrs = m.groupValues[1].toIntOrNull() ?: 0
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            return (hrs * 60 + mins).coerceAtLeast(1)
        }
        DURATION_COMPACT_H_M_REGEX.find(norm)?.let { m ->
            val hrs = m.groupValues[1].toIntOrNull() ?: 0
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            return (hrs * 60 + mins).coerceAtLeast(1)
        }
        DURATION_HR_ONLY_REGEX.find(norm)?.let { m ->
            val hrs = m.groupValues[1].toIntOrNull() ?: return@let
            return (hrs * 60).coerceAtLeast(1)
        }
        return null
    }
}
