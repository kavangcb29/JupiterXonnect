package dev.jupiter.xonnect.calls

import dev.jupiter.xonnect.ble.ScooterBleTransport
import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Dedicated cluster caller-ID controller for `JUPITER_U566` (`0x5B 0x43`).
 *
 * Mirrors TVS Connect / `RideLink` behaviour:
 * - Writes `jupiterCaller0x43(callerLabel)` every 500 ms while [CallPhase.RINGING].
 * - Immediately clears (`clearCaller0x43` + fresh `0x5B 0x4A` keepalive ping) as soon as
 *   the call is answered (`ACTIVE`) or ends (`IDLE`), so the cluster leaves the incoming-call
 *   overlay cleanly and navigation resumes immediately.
 */
class CallClusterSender(
    private val transport: ScooterBleTransport,
    private val frameMutex: Mutex,
) {
    private var callerBannerOnCluster = false
    private var lastSentLabel = ""

    fun isShowingCaller(): Boolean = callerBannerOnCluster

    suspend fun sendRingingCaller(callInfo: IncomingCallInfo) {
        val label = callInfo.clusterDisplayLabel()
        frameMutex.withLock {
            if (!transport.isReadyToWrite()) return@withLock
            transport.write(JupiterFrameBuilder.jupiterCaller0x43(label), "Caller ID 0x43: $label")
            callerBannerOnCluster = true
            lastSentLabel = label
        }
    }

    suspend fun clearIfNeeded(keepaliveBuilder: () -> ByteArray) {
        if (!callerBannerOnCluster) return
        frameMutex.withLock {
            if (transport.isReadyToWrite()) {
                transport.write(JupiterFrameBuilder.clearCaller0x43(), "Clear Caller ID 0x43")
                delay(100)
                if (transport.isReadyToWrite()) {
                    transport.write(keepaliveBuilder(), "Keepalive 0x4A (post-call resume)")
                }
            }
            callerBannerOnCluster = false
            lastSentLabel = ""
        }
    }

    fun resetOnDisconnect() {
        callerBannerOnCluster = false
        lastSentLabel = ""
    }

    companion object {
        const val CALLER_REFRESH_MS = 500L
    }
}
