package dev.jupiter.xonnect.ble

/**
 * Detects cluster button presses via the "silence gap" in the ~50 Hz telemetry stream.
 *
 * When the handlebar switch is held on SmartXonnect clusters, inbound `0x10` notifications
 * pause (>200ms). On resume, gap duration classifies tap vs hold, and multiple taps within
 * 400ms coalesce into double/triple tap actions.
 */
class SilenceGapDetector {

    enum class Gesture(val label: String) {
        SINGLE_TAP("Single Tap"),
        DOUBLE_TAP("Double Tap (Voice Assist)"),
        LONG_HOLD("Long Hold (Voice Assist)"),
    }

    private var lastFrameAtMs: Long = 0L
    private var tapCount: Int = 0
    private var lastTapReleasedAtMs: Long = 0L

    fun onTelemetryFrame(nowMs: Long = System.currentTimeMillis()): Gesture? {
        val prev = lastFrameAtMs
        lastFrameAtMs = nowMs
        if (prev == 0L) return null

        val gap = nowMs - prev
        if (gap in 200L..550L) {
            tapCount = if (nowMs - lastTapReleasedAtMs <= 900L) tapCount + 1 else 1
            lastTapReleasedAtMs = nowMs
            if (tapCount >= 2) {
                tapCount = 0
                return Gesture.DOUBLE_TAP
            }
            return null
        }
        if (gap in 551L..3500L) {
            tapCount = 0
            return Gesture.LONG_HOLD
        }
        return null
    }

    fun checkCoalescedSingleTap(nowMs: Long = System.currentTimeMillis()): Gesture? {
        if (tapCount == 1 && nowMs - lastTapReleasedAtMs > 420L) {
            tapCount = 0
            return Gesture.SINGLE_TAP
        }
        return null
    }

    fun reset() {
        lastFrameAtMs = 0L
        tapCount = 0
        lastTapReleasedAtMs = 0L
    }
}
