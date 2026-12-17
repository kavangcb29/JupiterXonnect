package dev.jupiter.xonnect.nav

import dev.jupiter.xonnect.protocol.ManeuverResolver
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Clean, deterministic parser for turn-by-turn navigation notifications (Google Maps,
 * Waze, Organic Maps, OsmAnd, Mappls, and Android `Live Update` / `ProgressStyle` notices).
 *
 * Built from the ground up combining:
 * - Initial `ec71e9f` clear field-separation structure
 * - `aiyu-ayaan/RideLink` `MapsNotificationParser` + icon-first maneuver precedence
 * - `athulkrishna2015/TVSRideCompanion` `NavParsing` (thousands vs decimal comma, unit longest-first,
 *   street-road false-unit guard, multi-unit duration sums, and trip-metrics isolation)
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

    private val ODD_SPACES = Regex("[\\u00A0\\u2007\\u2009\\u202F]")
    private val BIDI_AND_ZW = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    // Longest-first unit alternation (`km|mi|ft|yd|m`) with negative lookahead so "1 min" never matches "1 mi",
    // and negative lookahead after whitespace so "100 Ft Rd" / "80 Feet Road" does not parse as turn distance.
    private val DISTANCE_REGEX = Regex(
        """(?<![\w.,])(\d+(?:[.,]\d+)?)\s*(km|mi|ft|yd|m)(?![A-Za-z])(?!\s+(?:rd|road|st|street|ave|avenue|ln|lane)\b)""",
        RegexOption.IGNORE_CASE,
    )

    private val PURE_DISTANCE_REGEX = Regex(
        """^\s*(\d+(?:[.,]\d+)?)\s*(km|kms|mi|ft|yd|m)\b(?:\s+(?:left|remaining))?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val DURATION_PART_REGEX = Regex(
        """(\d+)\s*(hours?|hrs?|h|minutes?|mins?|min)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )

    private val COMPACT_MIN_REGEX = Regex(
        """(?<!:)\b(\d{1,3})m(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )

    private val CLOCK_12H_REGEX = Regex(
        """\b(\d{1,2}):(\d{2})\s*([ap])\.?\s*m?\.?(?![A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )

    private val CLOCK_24H_REGEX = Regex(
        """\b([01]?\d|2[0-3]):([0-5]\d)\b(?![:.]\d|\s*(?:am|pm))""",
        RegexOption.IGNORE_CASE,
    )

    private val THEN_CLAUSE_REGEX = Regex(
        """\b(?:then|and then|next)\s+([^·•|]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val EXPLICIT_NON_STRAIGHT_KEYWORDS = listOf(
        "arrive", "destination", "reached",
        "u-turn", "u turn", "uturn",
        "roundabout", "rotary", "traffic circle",
        "left", "right",
        "fork", "exit", "off-ramp", "off ramp", "ramp", "merge",
    )

    private val NAV_VALIDATION_KEYWORDS = listOf(
        "turn", "left", "right", "straight", "continue", "head ",
        "roundabout", "rotary", "u-turn", "u turn", "fork", "merge",
        "exit", "ramp", "arrive", "destination", "drive", "rerouting", "eta",
    )

    fun normalizeText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return BIDI_AND_ZW.replace(raw, "")
            .let { ODD_SPACES.replace(it, " ") }
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun parse(
        packageName: String,
        title: String?,
        text: String?,
        bigText: String?,
        subText: String?,
        extraLines: List<String> = emptyList(),
        previousStep: ParsedNavStep? = null,
        countdownWhenMs: Long? = null,
        iconPictogramId: Int? = null,
        iconSource: String = "",
        progress: Int = -1,
        progressMax: Int = -1,
        nowMs: Long = System.currentTimeMillis(),
    ): ParsedNavStep? {
        if (packageName !in DEFAULT_NAV_PACKAGES) return null

        val t = normalizeText(title)
        val body = normalizeText(text)
        val big = normalizeText(bigText)
        val sub = normalizeText(subText)
        val extras = extraLines.map(::normalizeText).filter { it.isNotBlank() && !isSameText(it, t) }

        val combinedValidation = listOf(t, body, big, sub).plus(extras).joinToString(" ").lowercase()
        val hasProgress = progressMax > 0
        val hasDistance = DISTANCE_REGEX.containsMatchIn(combinedValidation)
        val hasNavKeyword = NAV_VALIDATION_KEYWORDS.any { it in combinedValidation }
        if (!hasDistance && !hasNavKeyword && iconPictogramId == null && !hasProgress) {
            return null
        }

        val isRerouting = "rerouting" in combinedValidation || "re-routing" in combinedValidation

        // 1. Identify then-clause ("Then turn left in 150 m") before distance/maneuver parsing
        val thenHint = extractThenHint(body.ifBlank { big })
        val bodyWithoutThen = stripThenClause(body)
        val bigWithoutThen = stripThenClause(big)

        // 2. Determine turn distance (strictly separated from trip-metrics footer)
        val titlePureDist = parsePureDistance(t)
        val titlePrefixDist = extractLeadingPrefixDistance(t)
        val bodyTurnDist = if (!looksLikeTripMetrics(bodyWithoutThen)) extractFirstDistanceMeters(bodyWithoutThen) else null
        val bigTurnDist = if (!looksLikeTripMetrics(bigWithoutThen)) extractFirstDistanceMeters(bigWithoutThen) else null
        val extraTurnDist = extras.firstNotNullOfOrNull { line ->
            // A pure distance chip in extras (not preceded by clock/ETA context and different from sub summary)
            if (isPureDistanceChip(line) && !looksLikeTripMetrics(line)) {
                val dist = parsePureDistance(line)
                // Only treat a pure extra line as turn distance when turn distance is missing from title/body
                // AND it sits BEFORE any ETA line in split notifications, OR is in meters <= 1000m when no km indicator claims summary.
                val etaIdx = findSummaryStartIndex(extras)
                val idx = extras.indexOf(line)
                if (etaIdx < 0 || idx < etaIdx) dist else null
            } else {
                extractLeadingPrefixDistance(line)
            }
        }

        val distToTurn = when {
            titlePureDist != null -> titlePureDist
            titlePrefixDist != null -> titlePrefixDist
            bodyTurnDist != null -> bodyTurnDist
            bigTurnDist != null -> bigTurnDist
            extraTurnDist != null -> extraTurnDist
            else -> 0
        }

        // 3. Determine ETA (minutes) & Total Remaining Trip Distance (meters)
        val etaMinutes = resolveEtaMinutes(
            candidates = listOf(sub) + listOf(body, big).filter { looksLikeTripMetrics(it) } + findSummaryLines(extras),
            allowClockOnFirst = true,
            nowMs = nowMs,
            previousStep = previousStep,
            countdownWhenMs = countdownWhenMs,
            isRerouting = isRerouting,
        )

        val summaryCandidate = buildSummaryText(sub, extras, titlePureDist, t, body, big)
        val subDistances = extractAllDistancesMeters(summaryCandidate)
        val explicitRemaining = when {
            subDistances.isNotEmpty() -> subDistances.last()
            progressMax > 0 && progress >= 0 -> (progressMax - progress).coerceAtLeast(0)
            else -> null
        }

        val remainingMeters = when {
            explicitRemaining != null && explicitRemaining > 0 -> explicitRemaining
            explicitRemaining == 0 && progressMax > 0 -> 0
            previousStep != null && previousStep.remainingMeters > 0 -> previousStep.remainingMeters
            else -> 0
        }

        // 4. Separate clean instruction & street text
        val titleRest = stripLeadingPrefixDistance(t)
        val instructionSource = when {
            isRerouting -> "Rerouting"
            titlePureDist == null && titleRest.isNotBlank() -> titleRest
            bigWithoutThen.isNotBlank() -> bigWithoutThen
            bodyWithoutThen.isNotBlank() && !looksLikeTripMetrics(bodyWithoutThen) -> bodyWithoutThen
            body.isNotBlank() -> body
            else -> "Straight"
        }

        val streetSource = when {
            isRerouting -> ""
            titlePureDist != null && bodyWithoutThen.isNotBlank() && !looksLikeTripMetrics(bodyWithoutThen) -> bodyWithoutThen
            bodyWithoutThen.isNotBlank() && !looksLikeTripMetrics(bodyWithoutThen) && bodyWithoutThen != instructionSource -> bodyWithoutThen
            bigWithoutThen.isNotBlank() && !looksLikeTripMetrics(bigWithoutThen) && bigWithoutThen != instructionSource -> bigWithoutThen
            else -> instructionSource
        }

        // 5. Resolve maneuver pictogram:
        //    - Explicit non-straight text (arrival, U-turn, roundabout exit count, Turn left/right) resolves first
        //      so "At the roundabout, take 2nd exit" or "Turn left onto X" gets exact exit/text accuracy.
        //    - When text only names the road (e.g. "MG Road", "Outer Ring Rd") or has generic straight cue,
        //      the notification bitmap icon classifier (`iconPictogramId`) ALWAYS wins over default Straight!
        val textCombinedForAction = listOf(instructionSource, bodyWithoutThen, bigWithoutThen)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val textHasExplicitManeuver = EXPLICIT_NON_STRAIGHT_KEYWORDS.any { it in textCombinedForAction.lowercase() }
        val resolvedTextPicto = ManeuverResolver.resolvePictogram(
            instruction = instructionSource,
            fallbackHint = textCombinedForAction,
        )

        val (picto, chosenSource) = when {
            isRerouting -> ManeuverResolver.STRAIGHT to "rerouting"
            textHasExplicitManeuver && (resolvedTextPicto !in 65..71 || iconPictogramId == null) ->
                resolvedTextPicto to "text"
            // If both text AND icon say roundabout, prefer roundabout exit count from text if explicit, else icon
            resolvedTextPicto in 65..71 && "exit" in textCombinedForAction.lowercase() ->
                resolvedTextPicto to "text"
            iconPictogramId != null ->
                iconPictogramId to iconSource.ifBlank { "icon" }
            else ->
                resolvedTextPicto to "text"
        }

        val finalInstruction = if (
            instructionSource == streetSource &&
            iconPictogramId != null &&
            !textHasExplicitManeuver &&
            picto != ManeuverResolver.STRAIGHT
        ) {
            ManeuverResolver.labelFor(picto)
        } else {
            instructionSource
        }

        return ParsedNavStep(
            sourcePackage = packageName,
            distanceToTurnMeters = distToTurn,
            etaMinutes = etaMinutes,
            remainingMeters = remainingMeters,
            pictogramId = picto,
            instructionText = finalInstruction,
            streetText = streetSource,
            thenHint = thenHint,
            maneuverSource = chosenSource,
            isRerouting = isRerouting,
            updatedAtMs = nowMs,
        )
    }

    private fun extractLeadingPrefixDistance(raw: String): Int? {
        if (raw.isBlank()) return null
        val beforeSep = raw.substringBefore("·").substringBefore("•").trim()
        parsePureDistance(beforeSep)?.let { return it }
        val leadMatch = Regex("""^(?:in\s+)?(\d+(?:[.,]\d+)?)\s*(km|mi|ft|yd|m)(?![A-Za-z])""", RegexOption.IGNORE_CASE)
            .find(raw.trim()) ?: return null
        val v = parseNumber(leadMatch.groupValues[1]) ?: return null
        return toMeters(v, leadMatch.groupValues[2])
    }

    private fun stripLeadingPrefixDistance(raw: String): String {
        val parts = raw.split("·", "•")
        if (parts.size >= 2 && parsePureDistance(parts[0]) != null) {
            return parts.drop(1).joinToString(" · ").trim()
        }
        return raw.trim()
    }

    private fun buildSummaryText(
        sub: String,
        extras: List<String>,
        titlePureDist: Int?,
        title: String,
        body: String,
        big: String,
    ): String {
        val chunks = mutableListOf<String>()
        if (sub.isNotBlank()) chunks += sub
        val bodyMetrics = listOf(body, big).filter { looksLikeTripMetrics(it) }
        chunks += bodyMetrics

        val summaryStartIdx = findSummaryStartIndex(extras)
        if (summaryStartIdx >= 0) {
            chunks += extras.subList(summaryStartIdx, extras.size)
        } else if (sub.isNotBlank()) {
            // If subText only had ETA ("22 min") while total distance sits at end of RemoteViews extras ("9.6 km"), append it.
            val titlePrefixNorm = normalizeText(title.substringBefore("·"))
            val footerDistances = extras.filter { line ->
                isPureDistanceChip(line) &&
                    line != title &&
                    !line.equals(titlePrefixNorm, ignoreCase = true) &&
                    !looksLikeTurnOnlyDistMatch(line, titlePureDist)
            }
            if (footerDistances.isNotEmpty()) {
                chunks += footerDistances.last()
            }
        } else {
            // Check extras that themselves are combined summary strings like "14 mins · 4.6 km"
            chunks += extras.filter { looksLikeTripMetrics(it) }
        }
        return chunks.distinct().joinToString(" · ")
    }

    private fun looksLikeTurnOnlyDistMatch(line: String, titlePureDist: Int?): Boolean {
        if (titlePureDist == null) return false
        val d = parsePureDistance(line) ?: return false
        return d == titlePureDist
    }

    private fun findSummaryStartIndex(extras: List<String>): Int {
        for (i in extras.indices) {
            val l = extras[i].lowercase()
            val isDur = DURATION_PART_REGEX.containsMatchIn(l) ||
                Regex("""^\s*\d{1,3}m\s*[·•]""").containsMatchIn(l)
            val isClockEta = CLOCK_12H_REGEX.containsMatchIn(l) || "eta" in l || "arriv" in l
            if (isDur || isClockEta) return i
        }
        return -1
    }

    private fun isPureDistanceChip(raw: String): Boolean =
        PURE_DISTANCE_REGEX.matches(raw.trim())

    private fun parsePureDistance(raw: String): Int? {
        val m = PURE_DISTANCE_REGEX.matchEntire(raw.trim()) ?: return null
        val v = parseNumber(m.groupValues[1]) ?: return null
        return toMeters(v, m.groupValues[2])
    }

    private fun resolveEtaMinutes(
        candidates: List<String>,
        allowClockOnFirst: Boolean,
        nowMs: Long,
        previousStep: ParsedNavStep?,
        countdownWhenMs: Long?,
        isRerouting: Boolean,
    ): Int {
        for (raw in candidates) {
            if (raw.isBlank()) continue
            extractEtaMinutes(
                raw,
                nowMs = nowMs,
                allowClockContext = allowClockOnFirst,
                allowSummaryCompactMin = true,
            )?.let { return it }
        }
        if (countdownWhenMs != null && countdownWhenMs > nowMs) {
            return ceil((countdownWhenMs - nowMs) / 60_000.0).toInt().coerceAtLeast(1)
        }
        if (!isRerouting && previousStep != null && previousStep.etaMinutes > 0) {
            return previousStep.etaMinutes
        }
        return 0
    }

    private fun findSummaryLines(extras: List<String>): List<String> {
        val idx = findSummaryStartIndex(extras)
        return if (idx >= 0) extras.subList(idx, extras.size) else extras.filter { looksLikeTripMetrics(it) }
    }

    private fun looksLikeTripMetrics(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return false
        // Genuine action sentences like "Drive 1 min (450 m) to Home" or "Turn left, then turn right in 80 m"
        // start with action verbs, not a leading metric digit or ETA marker.
        val startsWithMetricOrEta = trimmed[0].isDigit() ||
            trimmed.startsWith("about ", ignoreCase = true) ||
            trimmed.startsWith("eta", ignoreCase = true) ||
            trimmed.startsWith("arrive", ignoreCase = true)
        if (!startsWithMetricOrEta) return false

        val lower = trimmed.lowercase()
        val hasLongDistUnit = Regex("""\d+(?:[.,]\d+)?\s*(?:km|kms|mi)\b""").containsMatchIn(lower)
        val hasDuration = DURATION_PART_REGEX.containsMatchIn(lower) ||
            (Regex("""(?<!:)\b\d{1,3}m(?![A-Za-z])""").containsMatchIn(lower) && hasLongDistUnit)
        val hasClockEta = CLOCK_12H_REGEX.containsMatchIn(lower) || "eta" in lower
        val hasLeftDist = Regex("""\b(?:km|mi|m)\s+(?:left|remaining)\b""").containsMatchIn(lower)
        val hasDist = DISTANCE_REGEX.containsMatchIn(trimmed)
        return (hasDuration && hasDist) || (hasClockEta && hasDist) || hasLeftDist
    }

    private fun extractFirstDistanceMeters(raw: String): Int? {
        if (raw.isBlank()) return null
        val sanitized = DURATION_PART_REGEX.replace(raw, " ")
        val m = DISTANCE_REGEX.find(sanitized) ?: return null
        val v = parseNumber(m.groupValues[1]) ?: return null
        return toMeters(v, m.groupValues[2])
    }

    private fun extractAllDistancesMeters(raw: String): List<Int> {
        if (raw.isBlank()) return emptyList()
        var sanitized = CLOCK_12H_REGEX.replace(raw, " ")
        sanitized = CLOCK_24H_REGEX.replace(sanitized, " ")
        sanitized = DURATION_PART_REGEX.replace(sanitized, " ")
        if (Regex("""\d+(?:[.,]\d+)?\s*(?:km|kms|mi)\b""", RegexOption.IGNORE_CASE).containsMatchIn(sanitized)) {
            sanitized = Regex("""(?<!\.)\b\d{1,3}\s*m(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE).replace(sanitized, " ")
        }
        return DISTANCE_REGEX.findAll(sanitized).mapNotNull { m ->
            val v = parseNumber(m.groupValues[1]) ?: return@mapNotNull null
            toMeters(v, m.groupValues[2])
        }.toList()
    }

    internal fun extractEtaMinutes(
        raw: String,
        nowMs: Long = System.currentTimeMillis(),
        allowClockContext: Boolean = false,
        allowSummaryCompactMin: Boolean = false,
    ): Int? {
        if (raw.isBlank()) return null
        val norm = normalizeText(raw)
        val parts = DURATION_PART_REGEX.findAll(norm).toList()
        if (parts.isNotEmpty()) {
            var total = 0
            for (m in parts) {
                val n = m.groupValues[1].toIntOrNull() ?: continue
                val u = m.groupValues[2].lowercase()
                total += if (u.startsWith("h")) n * 60 else n
            }
            if (total > 0) return total
        }
        val lower = norm.lowercase()
        if ("less than a min" in lower || "< 1 min" in lower || "<1 min" in lower) {
            return 1
        }
        val hasLongDistUnit = Regex("""\d+(?:[.,]\d+)?\s*(?:km|kms|mi)\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)
        if (allowSummaryCompactMin &&
            (hasLongDistUnit || CLOCK_12H_REGEX.containsMatchIn(norm) || CLOCK_24H_REGEX.containsMatchIn(norm) || "eta" in lower)
        ) {
            COMPACT_MIN_REGEX.find(norm)?.let { m ->
                val mins = m.groupValues[1].toIntOrNull()
                if (mins != null && mins in 1..600) return mins
            }
        }
        return extractClockEtaMinutes(norm, nowMs = nowMs, allowBare24h = allowClockContext)
    }

    internal fun extractClockEtaMinutes(
        raw: String,
        nowMs: Long = System.currentTimeMillis(),
        allowBare24h: Boolean = false,
    ): Int? {
        if (raw.isBlank()) return null
        val norm = normalizeText(raw)
        val lower = norm.lowercase()
        val hasEtaCue = allowBare24h || "eta" in lower || "arriv" in lower || "·" in norm || "•" in norm

        CLOCK_12H_REGEX.find(norm)?.let { m ->
            if (!hasEtaCue && !lower.trim().matches(Regex("""^\d{1,2}:\d{2}\s*(?:am|pm)$"""))) return@let
            val h12 = m.groupValues[1].toIntOrNull() ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: return@let
            val isPm = m.groupValues[3].equals("p", ignoreCase = true)
            val hour24 = when {
                isPm && h12 != 12 -> h12 + 12
                !isPm && h12 == 12 -> 0
                else -> h12
            }
            return minutesUntilClock(hour24, min, hasAmPm = true, nowMs = nowMs)
        }

        if (hasEtaCue) {
            CLOCK_24H_REGEX.find(norm)?.let { m ->
                val hour24 = m.groupValues[1].toIntOrNull() ?: return@let
                val min = m.groupValues[2].toIntOrNull() ?: return@let
                return minutesUntilClock(hour24, min, hasAmPm = false, nowMs = nowMs)
            }
        }
        return null
    }

    private fun minutesUntilClock(
        hour24: Int,
        minute: Int,
        hasAmPm: Boolean,
        nowMs: Long,
    ): Int? {
        if (hour24 !in 0..23 || minute !in 0..59) return null
        val target = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour24)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        var diffMs = target.timeInMillis - nowMs
        if (diffMs < -2 * 3_600_000L) {
            if (!hasAmPm && hour24 in 1..11) {
                val plus12 = diffMs + 12 * 3_600_000L
                diffMs = if (plus12 in -300_000L..(12 * 3_600_000L)) plus12 else diffMs + 24 * 3_600_000L
            } else {
                diffMs += 24 * 3_600_000L
            }
        }
        return when {
            diffMs in -300_000L..0L -> 1
            diffMs in 1L..(18 * 3_600_000L) -> ceil(diffMs / 60_000.0).toInt().coerceAtLeast(1)
            else -> null
        }
    }

    private fun extractThenHint(raw: String): String {
        val m = THEN_CLAUSE_REGEX.find(raw) ?: return ""
        val clause = m.groupValues[1]
            .replace(Regex("""\bin\s+\d+(?:[.,]\d+)?\s*(?:km|mi|ft|yd|m)\b""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (clause.isBlank()) return ""
        val picto = ManeuverResolver.resolvePictogram(clause)
        val tag = ManeuverResolver.shortActionTag(picto, clause)
        return if (tag == "STRT" && "straight" !in clause.lowercase() && "continue" !in clause.lowercase()) "" else tag
    }

    private fun stripThenClause(raw: String): String =
        THEN_CLAUSE_REGEX.replace(raw, "").replace(Regex("""[,\s]+$"""), "").trim()

    private fun parseNumber(raw: String): Double? {
        val normalized = if (',' in raw && '.' !in raw && raw.substringAfter(',').length == 3) {
            raw.replace(",", "")
        } else {
            raw.replace(',', '.')
        }
        return normalized.toDoubleOrNull()
    }

    private fun toMeters(value: Double, unit: String): Int = when (unit.lowercase(Locale.ROOT)) {
        "km", "kms" -> (value * 1000.0).roundToInt()
        "m" -> value.roundToInt()
        "mi" -> (value * 1609.34).roundToInt()
        "ft" -> (value * 0.3048).roundToInt()
        "yd" -> (value * 0.9144).roundToInt()
        else -> value.roundToInt()
    }

    private fun isSameText(a: String, b: String): Boolean =
        normalizeText(a).equals(normalizeText(b), ignoreCase = true)
}
