package dev.jupiter.xonnect.nav

import dev.jupiter.xonnect.ble.ScooterBleTransport
import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import dev.jupiter.xonnect.protocol.JupiterTextSanitizer
import dev.jupiter.xonnect.protocol.ManeuverResolver
import dev.jupiter.xonnect.state.RideStateStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Dedicated navigation cluster HUD controller for `JUPITER_U566`.
 *
 * Key reliability rules verified against real Jupiter/Ntorq cluster captures:
 * 1. Always serialize the `0x5B 0x4F` (text) -> `180 ms` -> `0x5A 0x4E` (control) pair
 *    under [frameMutex] so cyclic `0x5B 0x4A` keepalive frames never land in between.
 * 2. Refresh at <= 1.5s (`NAV_KEEPALIVE_MS`), strictly below the cluster firmware's 3.5-4.0s
 *    navigation watchdog timeout (fixing the 4.2s timeout bug where navigation disappeared).
 */
class NavClusterSender(
    private val transport: ScooterBleTransport,
    private val frameMutex: Mutex,
) {
    private var navBannerActive = false
    private var lastStepKey = ""
    private var navTickIndex = 0
    private var loopCount = 0
    private var lastSentAtMs = 0L
    private var lastSentSignature = ""

    fun markInvalidate() {
        lastSentAtMs = 0L
        lastSentSignature = ""
    }

    suspend fun sendStepIfDue(step: ParsedNavStep, forceImmediate: Boolean = false) {
        val compressed = step.clusterLine
        val stepKey = "$compressed|${step.pictogramId}|${step.isRerouting}"
        if (stepKey != lastStepKey) {
            navTickIndex = 0
            loopCount = 0
            lastStepKey = stepKey
        }

        val lineText = JupiterTextSanitizer.rollingWindow(compressed, 17, navTickIndex)
        // Lock rows=1 (proven on TVSRideCompanion / ntorq-console captures to prevent page-flip fight & 0x50 confusion).
        val rowCount = 1
        val effectiveRemaining = if (step.remainingMeters > 0) step.remainingMeters else step.distanceToTurnMeters
        val signature = "$lineText|${step.distanceToTurnMeters}|${step.etaMinutes}|$effectiveRemaining|${step.pictogramId}|$rowCount"

        val now = System.currentTimeMillis()
        if (!forceImmediate && signature == lastSentSignature && now - lastSentAtMs < NAV_KEEPALIVE_MS) {
            return
        }

        frameMutex.withLock {
            if (!transport.isReadyToWrite()) return@withLock
            transport.write(
                JupiterFrameBuilder.navText0x4F(lineText),
                "Nav Text 0x4F: $lineText",
            )
            delay(NAV_TEXT_CONTROL_GAP_MS)
            if (!transport.isReadyToWrite()) return@withLock
            transport.write(
                JupiterFrameBuilder.navControl0x5A4E(
                    distanceToTurnMeters = step.distanceToTurnMeters,
                    etaMinutes = step.etaMinutes,
                    remainingTripMeters = effectiveRemaining,
                    pictogramId = step.pictogramId,
                    rowCount = rowCount,
                    active = true,
                ),
                "Nav Ctrl 0x5A4E (turn=${step.distanceToTurnMeters}m, total=${effectiveRemaining}m, eta=${step.etaMinutes}m, picto=${step.pictogramId})",
            )
            navBannerActive = true
            lastSentSignature = signature
            lastSentAtMs = System.currentTimeMillis()
        }

        loopCount++
        if (compressed.length > 17 && loopCount >= 3 && loopCount % 2 == 1) {
            navTickIndex++
        }
    }

    suspend fun clearIfNeeded() {
        if (!navBannerActive) {
            resetInternalState()
            return
        }
        frameMutex.withLock {
            if (transport.isReadyToWrite()) {
                transport.write(
                    JupiterFrameBuilder.navControl0x5A4E(
                        distanceToTurnMeters = 0,
                        etaMinutes = 0,
                        remainingTripMeters = 0,
                        pictogramId = ManeuverResolver.STRAIGHT,
                        rowCount = 1,
                        active = false,
                    ),
                    "Clear Nav HUD (0x5A 0x4E active=0)",
                )
            }
        }
        resetInternalState()
    }

    fun resetOnDisconnect() {
        navBannerActive = false
        resetInternalState()
    }

    private fun resetInternalState() {
        navBannerActive = false
        lastStepKey = ""
        navTickIndex = 0
        loopCount = 0
        lastSentAtMs = 0L
        lastSentSignature = ""
    }

    suspend fun sendTestStep() {
        val sample = ParsedNavStep(
            sourcePackage = "dev.jupiter.xonnect.test",
            distanceToTurnMeters = 350,
            etaMinutes = 14,
            remainingMeters = 4200,
            pictogramId = ManeuverResolver.LEFT,
            instructionText = "Turn left onto MG Road",
            streetText = "MG Road",
            maneuverSource = "test",
        )
        if (transport.isReadyToWrite()) {
            sendStepIfDue(sample, forceImmediate = true)
        } else {
            RideStateStore.setActiveNav(sample)
            val navText = JupiterFrameBuilder.navText0x4F(JupiterTextSanitizer.rollingWindow(sample.clusterLine, 17, 0))
            val navCtrl = JupiterFrameBuilder.navControl0x5A4E(
                distanceToTurnMeters = sample.distanceToTurnMeters,
                etaMinutes = sample.etaMinutes,
                remainingTripMeters = sample.remainingMeters,
                pictogramId = sample.pictogramId,
            )
            RideStateStore.log("TX", "Offline preview Nav 0x4F", navText)
            RideStateStore.log("TX", "Offline preview Nav 0x5A4E", navCtrl)
        }
    }

    companion object {
        const val NAV_KEEPALIVE_MS = 1_500L
        const val NAV_TEXT_CONTROL_GAP_MS = 180L
    }
}
