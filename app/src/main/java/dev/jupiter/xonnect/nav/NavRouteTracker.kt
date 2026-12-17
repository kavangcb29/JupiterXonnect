package dev.jupiter.xonnect.nav

/**
 * Stateful route tracker modeled after `aiyu-ayaan/RideLink`'s `MapsRoute`:
 * - Follows Android 16/17 Google Maps `ProgressStyle` (`EXTRA_PROGRESS` / `EXTRA_PROGRESS_MAX`).
 * - Anchors `turnAtProgress = progress + distanceToTurnMeters` so when Maps drops the distance
 *   prefix in the final ~50 m before a maneuver ("Turn right onto X"), turn distance smoothly
 *   counts down (`turnAtProgress - progress`) instead of dropping to `0 m` early.
 * - Preserves `remainingMeters` when computed from `progressMax - progress`, or carries forward
 *   valid route remaining distance across distance-less reposts.
 */
class NavRouteTracker {
    private var routeLengthMeters: Int = -1
    private var anchoredInstruction: String? = null
    private var turnAtProgressMeters: Int = -1
    private var lastStep: ParsedNavStep? = null

    fun update(
        parsed: ParsedNavStep?,
        progress: Int = -1,
        progressMax: Int = -1,
        hasTurnIcon: Boolean = true,
    ): ParsedNavStep? {
        if (progressMax > 0 && progressMax != routeLengthMeters) {
            routeLengthMeters = progressMax
            anchoredInstruction = null
            turnAtProgressMeters = -1
        }

        if (parsed == null) {
            val prev = lastStep ?: return null
            if (progressMax > 0 && !hasTurnIcon && progress == 0) {
                anchoredInstruction = null
                turnAtProgressMeters = -1
                return prev.copy(
                    distanceToTurnMeters = 0,
                    isRerouting = true,
                    maneuverSource = "rerouting",
                )
            }
            return null
        }

        if (parsed.isRerouting) {
            anchoredInstruction = null
            turnAtProgressMeters = -1
            lastStep = parsed
            return parsed
        }

        val refined = if (progressMax > 0 && progress >= 0) {
            val progressLeft = (progressMax - progress).coerceAtLeast(0)
            val remaining = if (parsed.remainingMeters > 0) parsed.remainingMeters else progressLeft
            if (parsed.distanceToTurnMeters > 0) {
                anchoredInstruction = parsed.instructionText
                turnAtProgressMeters = progress + parsed.distanceToTurnMeters
                parsed.copy(remainingMeters = remaining)
            } else if (parsed.instructionText.equals(anchoredInstruction, ignoreCase = true) && turnAtProgressMeters >= 0) {
                val anchoredDist = (turnAtProgressMeters - progress).coerceAtLeast(0)
                parsed.copy(distanceToTurnMeters = anchoredDist, remainingMeters = remaining)
            } else {
                parsed.copy(remainingMeters = remaining)
            }
        } else {
            parsed
        }

        lastStep = refined
        return refined
    }

    fun reset() {
        routeLengthMeters = -1
        anchoredInstruction = null
        turnAtProgressMeters = -1
        lastStep = null
    }
}
