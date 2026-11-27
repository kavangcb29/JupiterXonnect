package dev.jupiter.xonnect.ble

/**
 * Detects cluster button presses via the "silence gap" in high-rate (~50 Hz) telemetry streams.
 *
 * When the handlebar switch is held on 50 Hz SmartXonnect clusters, inbound `0x10` notifications
 * pause (>200ms). Because 2025 TVS Jupiter 125 (`JUPITER_U566`) streams at ~1 Hz (~1000ms),
 * this detector only arms after observing >= 10 consecutive intervals in 10..120ms spanning at
 * least 300ms so 1 Hz frames and sub-10ms queued BLE bursts never falsely trigger Voice Assist.
 */
class SilenceGapDetector {

    enum class Gesture(val label: String) {
        SINGLE_TAP("Single Tap"),
        DOUBLE_TAP("Double Tap (Voice Assist)"),
        LONG_HOLD("Long Hold (Voice Assist)"),
    }

    private var lastFrameAtMs: Long = 0L
    private var fastStartAtMs: Long = 0L
    private var fastIntervalCount: Int = 0
    private var tapCount: Int = 0
    private var lastTapReleasedAtMs: Long = 0L

    fun onTelemetryFrame(nowMs: Long = System.currentTimeMillis()): Gesture? {
        val prev = lastFrameAtMs
        lastFrameAtMs = nowMs
        if (prev == 0L) return null

        val gap = nowMs - prev
        if (gap <= 0L || gap < MIN_FAST_INTERVAL_MS) return null

        val wasArmed = fastIntervalCount >= MIN_FAST_COUNT &&
            fastStartAtMs > 0L &&
            (prev - fastStartAtMs) >= MIN_FAST_SPAN_MS

        if (gap <= MAX_FAST_INTERVAL_MS) {
            if (fastIntervalCount == 0) {
                fastStartAtMs = prev
            }
            fastIntervalCount++
            return null
        }

        if (!wasArmed) {
            disarm()
            return null
        }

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
            disarm()
            return Gesture.LONG_HOLD
        }

        disarm()
        return null
    }

    fun checkCoalescedSingleTap(nowMs: Long = System.currentTimeMillis()): Gesture? {
        if (tapCount == 1 && nowMs - lastTapReleasedAtMs > 420L) {
            tapCount = 0
            return Gesture.SINGLE_TAP
        }
        return null
    }

    private fun disarm() {
        fastStartAtMs = 0L
        fastIntervalCount = 0
        tapCount = 0
    }

    fun reset() {
        lastFrameAtMs = 0L
        lastTapReleasedAtMs = 0L
        disarm()
    }

    companion object {
        private const val MIN_FAST_INTERVAL_MS = 10L
        private const val MAX_FAST_INTERVAL_MS = 120L
        private const val MIN_FAST_COUNT = 10
        private const val MIN_FAST_SPAN_MS = 300L
    }
}
