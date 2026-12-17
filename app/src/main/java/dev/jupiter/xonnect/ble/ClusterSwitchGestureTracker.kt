package dev.jupiter.xonnect.ble

import dev.jupiter.xonnect.protocol.ClusterMediaCommand

enum class ScooterButtonMode(
    val id: String,
    val label: String,
    val legend: String,
) {
    VOICE_PLUS_MUSIC(
        id = "voice_plus_music",
        label = "Voice + Songs",
        legend = "1x Press = Gemini • 2x = Next Song • 3x = Play/Pause • Hold = Prev",
    ),
    MUSIC_PRIMARY(
        id = "music_primary",
        label = "Songs Primary",
        legend = "1x Press = Play/Pause • 2x = Next Song • 3x = Prev Song • Hold = Gemini",
    ),
    VOICE_ONLY(
        id = "voice_only",
        label = "Voice Only",
        legend = "1x Press = Instant Gemini (no multi-tap wait)",
    );

    companion object {
        fun fromId(id: String?): ScooterButtonMode =
            entries.firstOrNull { it.id == id } ?: MUSIC_PRIMARY
    }
}

enum class SwitchPressGesture(val label: String) {
    SINGLE_PRESS("1x Press"),
    DOUBLE_PRESS("2x Press"),
    TRIPLE_PRESS("3x Press"),
    LONG_HOLD("Long Hold"),
}

sealed interface ScooterButtonOutcome {
    data object TriggerAssistant : ScooterButtonOutcome
    data class MediaCommand(val command: ClusterMediaCommand) : ScooterButtonOutcome
    data object None : ScooterButtonOutcome
}

/**
 * Recognizes single/double/triple presses and long holds from the Jupiter 125 (`JUPITER_U566`)
 * handlebar Voice Assist / Call switch (`0x10[12] & 0x0F == 4`) so a single physical button
 * can control music playback without sacrificing Voice Assistant or call handling.
 *
 * Works across both ~1 Hz periodic `0x10` telemetry streams and instant edge-triggered updates.
 */
class ClusterSwitchGestureTracker(
    private val multiTapWindowMs: Long = DEFAULT_MULTI_TAP_WINDOW_MS,
    private val holdThresholdMs: Long = DEFAULT_HOLD_THRESHOLD_MS,
) {
    private var lastSwCode: Int = 0
    private var pressStartAtMs: Long = 0L
    private var sustainedHoldSamples: Int = 0
    private var holdFiredForCurrentPress: Boolean = false
    private var tapCount: Int = 0
    private var pendingDeadlineMs: Long = 0L

    fun hasPendingTaps(): Boolean = tapCount > 0 && pendingDeadlineMs > 0L

    fun onSwitchSample(
        swCode: Int,
        mode: ScooterButtonMode,
        nowMs: Long = System.currentTimeMillis(),
    ): SwitchPressGesture? {
        val prev = lastSwCode
        lastSwCode = swCode

        // In Voice Only mode, every rising edge triggers immediately without a multi-tap wait window.
        if (mode == ScooterButtonMode.VOICE_ONLY) {
            resetPending()
            sustainedHoldSamples = 0
            return if (swCode == VOICE_ASSIST_CODE && prev != VOICE_ASSIST_CODE) {
                SwitchPressGesture.SINGLE_PRESS
            } else {
                null
            }
        }

        if (swCode == VOICE_ASSIST_CODE) {
            if (prev != VOICE_ASSIST_CODE) {
                // Rising edge: new button press.
                pressStartAtMs = nowMs
                sustainedHoldSamples = 1
                holdFiredForCurrentPress = false
                tapCount++
                if (tapCount >= 3) {
                    resetPending()
                    return SwitchPressGesture.TRIPLE_PRESS
                }
                // Keep a bounded max deadline while held; exact tap quiet-gap starts on release.
                pendingDeadlineMs = nowMs + holdThresholdMs + multiTapWindowMs
            } else {
                sustainedHoldSamples++
                if (!holdFiredForCurrentPress &&
                    pressStartAtMs > 0L &&
                    sustainedHoldSamples >= 2 &&
                    (nowMs - pressStartAtMs) >= holdThresholdMs
                ) {
                    // Continuous active switch held past threshold across >=2 telemetry frames -> Long Hold.
                    holdFiredForCurrentPress = true
                    resetPending()
                    return SwitchPressGesture.LONG_HOLD
                }
            }
        } else {
            if (prev == VOICE_ASSIST_CODE && tapCount > 0 && !holdFiredForCurrentPress) {
                // Anchor the inter-tap quiet gap on RELEASE so 1 Hz latched cluster frames
                // do not consume the double-tap window before the rider even releases the switch.
                pendingDeadlineMs = nowMs + multiTapWindowMs
            }
            pressStartAtMs = 0L
            sustainedHoldSamples = 0
            holdFiredForCurrentPress = false
        }

        return null
    }

    fun pollTimeout(nowMs: Long = System.currentTimeMillis()): SwitchPressGesture? {
        if (tapCount <= 0 || pendingDeadlineMs <= 0L) return null
        // Wait while button is actively held down so Long Hold can trigger once confirmed across frames,
        // unless even the bounded max deadline expired without follow-up telemetry (prevents infinite poll hang).
        if (lastSwCode == VOICE_ASSIST_CODE && pressStartAtMs > 0L && !holdFiredForCurrentPress) {
            if (sustainedHoldSamples >= 2 && (nowMs - pressStartAtMs) >= holdThresholdMs) {
                holdFiredForCurrentPress = true
                resetPending()
                return SwitchPressGesture.LONG_HOLD
            }
            if (nowMs < pendingDeadlineMs) return null
        }
        if (nowMs < pendingDeadlineMs) return null

        val resolved = when (tapCount) {
            1 -> SwitchPressGesture.SINGLE_PRESS
            2 -> SwitchPressGesture.DOUBLE_PRESS
            else -> SwitchPressGesture.TRIPLE_PRESS
        }
        resetPending()
        return resolved
    }

    private fun resetPending() {
        tapCount = 0
        pendingDeadlineMs = 0L
    }

    fun reset() {
        lastSwCode = 0
        pressStartAtMs = 0L
        sustainedHoldSamples = 0
        holdFiredForCurrentPress = false
        resetPending()
    }

    companion object {
        const val VOICE_ASSIST_CODE = 4
        const val DEFAULT_MULTI_TAP_WINDOW_MS = 1_450L
        const val DEFAULT_HOLD_THRESHOLD_MS = 2_400L

        fun resolveOutcome(
            gesture: SwitchPressGesture,
            mode: ScooterButtonMode,
            voiceAssistEnabled: Boolean,
        ): ScooterButtonOutcome = when (mode) {
            ScooterButtonMode.VOICE_ONLY -> when (gesture) {
                SwitchPressGesture.SINGLE_PRESS ->
                    if (voiceAssistEnabled) ScooterButtonOutcome.TriggerAssistant else ScooterButtonOutcome.None
                else -> ScooterButtonOutcome.None
            }
            ScooterButtonMode.VOICE_PLUS_MUSIC -> when (gesture) {
                SwitchPressGesture.SINGLE_PRESS -> if (voiceAssistEnabled) {
                    ScooterButtonOutcome.TriggerAssistant
                } else {
                    ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE)
                }
                SwitchPressGesture.DOUBLE_PRESS -> ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.NEXT)
                SwitchPressGesture.TRIPLE_PRESS -> ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE)
                SwitchPressGesture.LONG_HOLD -> ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.PREVIOUS)
            }
            ScooterButtonMode.MUSIC_PRIMARY -> when (gesture) {
                SwitchPressGesture.SINGLE_PRESS -> ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE)
                SwitchPressGesture.DOUBLE_PRESS -> ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.NEXT)
                SwitchPressGesture.TRIPLE_PRESS -> ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.PREVIOUS)
                SwitchPressGesture.LONG_HOLD -> if (voiceAssistEnabled) {
                    ScooterButtonOutcome.TriggerAssistant
                } else {
                    ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE)
                }
            }
        }
    }
}
