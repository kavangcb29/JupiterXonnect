package dev.jupiter.xonnect.nav

import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.ManeuverResolver
import java.util.Locale

data class ParsedNavStep(
    val sourcePackage: String,
    val distanceToTurnMeters: Int,
    val etaMinutes: Int,
    val remainingMeters: Int,
    val pictogramId: Int,
    val instructionText: String,
    val streetText: String,
    val thenHint: String = "",
    val maneuverSource: String = "",
    val isRerouting: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val clusterLine: String
        get() = if (isRerouting) {
            "Rerouting"
        } else {
            formatClusterCue(
                pictogramId = pictogramId,
                instructionText = instructionText,
                streetText = streetText,
                thenHint = thenHint,
            )
        }

    companion object {
        fun formatClusterCue(
            pictogramId: Int,
            instructionText: String,
            streetText: String,
            thenHint: String = "",
        ): String {
            val tag = ManeuverResolver.shortActionTag(pictogramId, instructionText)
            val instRoad = stripActionPrefix(instructionText)
                .replace(Regex("""^(?:towards?|onto|on)\s+""", RegexOption.IGNORE_CASE), "twd ")
                .trim()
            val subRoad = stripActionPrefix(streetText)
                .replace(Regex("""^(?:towards?|onto|on)\s+""", RegexOption.IGNORE_CASE), "twd ")
                .trim()
            val cleanedRoad = when {
                instRoad.isNotBlank() &&
                    subRoad.startsWith("twd ", ignoreCase = true) &&
                    !instRoad.equals(subRoad, ignoreCase = true) -> "$instRoad $subRoad"
                else -> subRoad.ifBlank { instRoad }
            }
            val sanitizedRoad = JupiterTextSanitizer.compressNavigation(cleanedRoad)
            val rawCue = listOfNotNull(
                tag.takeIf { it.isNotBlank() },
                sanitizedRoad.takeIf { it.isNotBlank() },
                thenHint.takeIf { it.isNotBlank() }?.let { "nx $it" },
            ).joinToString(" ")
            return JupiterTextSanitizer.sanitize(rawCue, maxBytes = 64)
                .ifBlank { JupiterTextSanitizer.sanitize(tag, maxBytes = 17) }
        }

        private fun stripActionPrefix(raw: String): String {
            var s = raw.trim()
            if (s.isBlank()) return ""
            s = s.replace(
                Regex("""^(?:make\s+a\s+u[- ]turn|u[- ]turn|enter\s+(?:the\s+)?roundabout|at\s+(?:the\s+)?roundabout,?\s*(?:take\s+(?:the\s+)?)?(?:\d+(?:st|nd|rd|th)?|first|second|third|fourth|fifth|sixth)?\s*exit|turn\s+sharp\s+(?:left|right)|turn\s+slight(?:ly)?\s+(?:left|right)|turn\s+(?:left|right)|sharp\s+(?:left|right)|slight(?:ly)?\s+(?:left|right)|keep\s+(?:left|right)|stay\s+(?:left|right)|bear\s+(?:left|right)|take\s+exit|exit|fork\s+(?:left|right)|merge\s+(?:left|right)|continue\s+straight|go\s+straight|continue|head\s+[a-z-]+)\s*""", RegexOption.IGNORE_CASE),
                "",
            ).trim()
            s = s.replace(Regex("""^(?:onto|on to|into|on|at)\s+""", RegexOption.IGNORE_CASE), "").trim()
            return s
        }

        fun formatDistanceLabel(meters: Int): String = when {
            meters <= 0 -> "0 m"
            meters < 1000 -> "$meters m"
            else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
        }
    }
}
