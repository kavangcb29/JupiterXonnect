package dev.jupiter.xonnect.data

import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class EngineHealthSeverity(val label: String) {
    OK("Healthy"),
    CAUTION("Caution"),
    FAULT("Fault"),
}

data class EngineHealthReport(
    val severity: EngineHealthSeverity,
    val headline: String,
    val details: String,
)

data class FuelFillEntry(
    val id: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
    val odometerKm: Double,
    val liters: Double,
    val pricePerLiter: Double,
    val totalCost: Double,
    val isFullTank: Boolean = true,
    val fuelBarsBefore: Int? = null,
    val fuelBarsAfter: Int? = null,
    val notes: String = "",
    val source: String = "manual",
    val photoPaths: List<String> = emptyList(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val city: String = "",
    val externalId: String = "",
    val computedMileageKmpl: Double? = null,
    val computedCostPerKm: Double? = null,
)

data class FuelSummaryStats(
    val totalLiters: Double = 0.0,
    val totalSpentInr: Double = 0.0,
    val totalTrackedKm: Double = 0.0,
    val latestFullToFullKmpl: Double? = null,
    val averageFullToFullKmpl: Double? = null,
    val overallCostPerKm: Double? = null,
    val latestPricePerLiter: Double? = null,
    val fillCount: Int = 0,
    val fullFillCount: Int = 0,
)

data class RideRecord(
    val id: Long = 0L,
    val title: String,
    val scooterName: String,
    val scooterAddress: String,
    val starred: Boolean = false,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationSec: Long,
    val startOdoKm: Double? = null,
    val endOdoKm: Double? = null,
    val distanceKm: Double = 0.0,
    val avgSpeedKph: Double = 0.0,
    val maxSpeedKph: Int = 0,
    val avgRpm: Int = 0,
    val maxRpm: Int = 0,
    val maxThrottlePct: Double = 0.0,
    val avgThrottlePct: Double = 0.0,
    val maxEngineLoad: Int? = null,
    val avgEngineLoad: Double? = null,
    val startEngineTempC: Int? = null,
    val minEngineTempC: Int? = null,
    val avgEngineTempC: Double? = null,
    val maxEngineTempC: Int? = null,
    val maxEngineTempRaw: Int? = null,
    val minIntakeTempC: Int? = null,
    val avgIntakeTempC: Double? = null,
    val maxIntakeTempC: Int? = null,
    val maxIntakeTempRaw: Int? = null,
    val minMapRaw: Int? = null,
    val maxMapRaw: Int? = null,
    val baroRaw: Int? = null,
    val maxInjTimeUs: Int? = null,
    val avgInjTimeUs: Int? = null,
    val accumInjDelta: Int? = null,
    val maxInjVolume: Int? = null,
    val minBatteryV: Double? = null,
    val maxBatteryV: Double? = null,
    val avgBatteryV: Double? = null,
    val startFuelBars: Int? = null,
    val endFuelBars: Int? = null,
    val startDteKm: Int? = null,
    val endDteKm: Int? = null,
    val avgAfeKmpl: Double? = null,
    val avgIfeKmpl: Double? = null,
    val bestIfeKmpl: Int? = null,
    val issStopCountDelta: Int = 0,
    val issDurationDelta: Int = 0,
    val ecoFrames: Int = 0,
    val powerFrames: Int = 0,
    val engineConditionSeverity: EngineHealthSeverity = EngineHealthSeverity.OK,
    val engineConditionHeadline: String = "Healthy",
    val engineConditionDetails: String = "",
    val milOnAny: Boolean = false,
    val milBlinkCodes: String = "",
    val isgBlinkCodes: String = "",
    val fuelSensorFaultAny: Boolean = false,
    val serviceDueAny: Boolean = false,
    val fuelPricePerLiter: Double = DEFAULT_FUEL_PRICE_INR,
    val fuelEfficiencyKmplUsed: Double = DEFAULT_FALLBACK_KMPL,
    val estimatedFuelLiters: Double = 0.0,
    val estimatedCostInr: Double = 0.0,
    val costPerKmInr: Double? = null,
    val sampleCount: Int = 0,
    val csvLogPath: String = "",
    val photoPaths: List<String> = emptyList(),
) {
    companion object {
        const val DEFAULT_FUEL_PRICE_INR = 111.68 // Bangalore retail petrol price (Rs/L)
        const val DEFAULT_FALLBACK_KMPL = 48.0
    }
}

object EngineHealthEvaluator {
    fun evaluate(
        maxEngineTempC: Int?,
        minBatteryV: Double?,
        milOn: Boolean,
        milBlinkCodes: Set<Int>,
        isgBlinkCodes: Set<Int>,
        fuelSensorFault: Boolean,
        serviceDue: Boolean,
    ): EngineHealthReport {
        val issues = mutableListOf<String>()
        var severity = EngineHealthSeverity.OK

        if (milOn || milBlinkCodes.isNotEmpty() || isgBlinkCodes.isNotEmpty()) {
            severity = EngineHealthSeverity.FAULT
            val codes = buildList {
                if (milBlinkCodes.isNotEmpty()) add("MIL ${milBlinkCodes.sorted().joinToString("/")}")
                if (isgBlinkCodes.isNotEmpty()) add("ISG ${isgBlinkCodes.sorted().joinToString("/")}")
            }.joinToString(", ")
            issues += if (codes.isNotBlank()) "Check Engine ($codes)" else "Check Engine Light ON"
        }
        if (fuelSensorFault) {
            severity = EngineHealthSeverity.FAULT
            issues += "Fuel Sensor Fault"
        }
        if (maxEngineTempC != null && maxEngineTempC >= 115) {
            if (severity == EngineHealthSeverity.OK) severity = EngineHealthSeverity.CAUTION
            issues += "High Engine Temp (${maxEngineTempC}°C)"
        }
        if (minBatteryV != null && minBatteryV in 0.1..11.9) {
            if (severity == EngineHealthSeverity.OK) severity = EngineHealthSeverity.CAUTION
            issues += "Low Battery (%.1fV)".format(minBatteryV)
        }
        if (serviceDue) {
            if (severity == EngineHealthSeverity.OK) severity = EngineHealthSeverity.CAUTION
            issues += "Service Due"
        }

        val headline = when {
            issues.isEmpty() -> "Healthy"
            else -> issues.first()
        }
        val details = if (issues.isEmpty()) {
            "No MIL/ISG fault codes; temperatures & charging normal"
        } else {
            issues.joinToString(" • ")
        }
        return EngineHealthReport(severity, headline, details)
    }
}

/**
 * Full-to-full real mileage & cost-per-km calculator.
 * Sums any intermediate partial fill-ups into the next full-tank leg so mileage
 * stays accurate even if riders do partial top-ups between full tanks.
 */
object FuelAnalyticsCalculator {
    fun recomputeChain(entries: List<FuelFillEntry>): Pair<List<FuelFillEntry>, FuelSummaryStats> {
        if (entries.isEmpty()) return emptyList<FuelFillEntry>() to FuelSummaryStats()

        val sortedAsc = entries.sortedWith(compareBy<FuelFillEntry> { it.timestampMs }.thenBy { it.odometerKm })
        val updated = ArrayList<FuelFillEntry>(sortedAsc.size)

        var lastFullOdo: Double? = null
        var pendingLiters = 0.0
        var pendingCost = 0.0
        var totalFullLegKm = 0.0
        var totalFullLegLiters = 0.0
        var totalFullLegCost = 0.0
        var latestFullKmpl: Double? = null

        for (entry in sortedAsc) {
            var legKmpl: Double? = null
            var legCostPerKm: Double? = null

            if (lastFullOdo == null) {
                if (entry.isFullTank) {
                    lastFullOdo = entry.odometerKm
                    pendingLiters = 0.0
                    pendingCost = 0.0
                }
            } else {
                pendingLiters += entry.liters
                pendingCost += entry.totalCost
                val deltaKm = entry.odometerKm - lastFullOdo
                if (entry.isFullTank && deltaKm > 0.5 && pendingLiters > 0.05) {
                    legKmpl = deltaKm / pendingLiters
                    legCostPerKm = pendingCost / deltaKm
                    latestFullKmpl = legKmpl
                    totalFullLegKm += deltaKm
                    totalFullLegLiters += pendingLiters
                    totalFullLegCost += pendingCost
                    lastFullOdo = entry.odometerKm
                    pendingLiters = 0.0
                    pendingCost = 0.0
                } else if (entry.isFullTank && entry.odometerKm >= lastFullOdo) {
                    lastFullOdo = entry.odometerKm
                    pendingLiters = 0.0
                    pendingCost = 0.0
                }
            }

            updated += entry.copy(
                computedMileageKmpl = legKmpl,
                computedCostPerKm = legCostPerKm,
            )
        }

        val overallAvgKmpl = if (totalFullLegLiters > 0.05 && totalFullLegKm > 0.5) {
            totalFullLegKm / totalFullLegLiters
        } else {
            null
        }
        val overallCostPerKm = if (totalFullLegKm > 0.5) {
            totalFullLegCost / totalFullLegKm
        } else {
            null
        }
        val totalLitersAll = updated.sumOf { it.liters }
        val totalSpentAll = updated.sumOf { it.totalCost }
        val desc = updated.sortedByDescending { it.timestampMs }

        return desc to FuelSummaryStats(
            totalLiters = totalLitersAll,
            totalSpentInr = totalSpentAll,
            totalTrackedKm = totalFullLegKm,
            latestFullToFullKmpl = latestFullKmpl,
            averageFullToFullKmpl = overallAvgKmpl,
            overallCostPerKm = overallCostPerKm,
            latestPricePerLiter = desc.firstOrNull()?.pricePerLiter,
            fillCount = desc.size,
            fullFillCount = desc.count { it.isFullTank },
        )
    }
}

/**
 * Detects sudden upward fuel bar jumps (+2 bars sustained while stationary/slow) to offer quick fill logging.
 */
class RefuelJumpDetector {
    private var baselineBars: Int? = null
    private var lastPromptedBars: Int? = null
    private var highConfirmCount = 0

    fun observe(fuelBars: Int?, speedKph: Int?, isKeyOff: Boolean = false): Pair<Int, Int>? {
        if (isKeyOff) {
            highConfirmCount = 0
            return null
        }
        val bars = fuelBars ?: return null
        val curBase = baselineBars
        if (curBase == null) {
            if (bars > 0) baselineBars = bars
            return null
        }
        if (bars < curBase) {
            if (bars > 0) baselineBars = bars
            highConfirmCount = 0
            return null
        }
        val stationary = (speedKph ?: 0) <= 6
        if (bars - curBase >= 2 && stationary && bars != lastPromptedBars) {
            highConfirmCount++
            if (highConfirmCount >= 3) {
                lastPromptedBars = bars
                baselineBars = bars
                highConfirmCount = 0
                return curBase to bars
            }
        } else {
            highConfirmCount = 0
        }
        return null
    }

    fun reset() {
        baselineBars = null
        lastPromptedBars = null
        highConfirmCount = 0
    }
}

/**
 * Accumulates live telemetry frames for a single riding session and produces a complete [RideRecord].
 */
class ActiveRideAccumulator(
    val scooterName: String,
    val scooterAddress: String,
    val startTimeMs: Long = System.currentTimeMillis(),
    var persistedId: Long = 0L,
    val csvLogPath: String = "",
) {
    private var lastFrameAtMs: Long = startTimeMs
    private var lastSpeedTimeMs: Long? = null
    private var prevSpeedKph: Int? = null
    private var integratedDistanceKm: Double = 0.0

    private var startOdoKm: Double? = null
    private var endOdoKm: Double? = null
    private var startTripFKm: Double? = null
    private var endTripFKm: Double? = null

    private var speedSum: Long = 0L
    private var speedCount: Int = 0
    private var maxSpeedKph: Int = 0

    private var rpmSum: Long = 0L
    private var rpmCount: Int = 0
    private var maxRpm: Int = 0

    private var throttleSum: Double = 0.0
    private var throttleCount: Int = 0
    var maxThrottlePct: Double = 0.0
        private set

    private var engineLoadSum: Long = 0L
    private var engineLoadCount: Int = 0
    private var maxEngineLoad: Int? = null

    private var startEngineTempC: Int? = null
    private var minEngineTempC: Int? = null
    private var engineTempSum: Long = 0L
    private var engineTempCount: Int = 0
    var maxEngineTempC: Int? = null
        private set
    private var maxEngineTempRaw: Int? = null

    private var minIntakeTempC: Int? = null
    private var intakeTempSum: Long = 0L
    private var intakeTempCount: Int = 0
    var maxIntakeTempC: Int? = null
        private set
    private var maxIntakeTempRaw: Int? = null

    private var minMapRaw: Int? = null
    private var maxMapRaw: Int? = null
    private var baroRaw: Int? = null

    private var maxInjTimeUs: Int? = null
    private var injTimeSum: Long = 0L
    private var injTimeCount: Int = 0
    private var startAccumInj: Int? = null
    private var endAccumInj: Int? = null
    private var maxInjVolume: Int? = null

    private var minBatteryV: Double? = null
    private var maxBatteryV: Double? = null
    private var batterySum: Double = 0.0
    private var batteryCount: Int = 0

    private var startFuelBars: Int? = null
    private var endFuelBars: Int? = null
    private var startDteKm: Int? = null
    private var endDteKm: Int? = null
    private var afeSum: Long = 0L
    private var afeCount: Int = 0
    private var ifeSum: Long = 0L
    private var ifeCount: Int = 0
    private var bestIfeKmpl: Int? = null

    private var startIssCount: Int? = null
    private var endIssCount: Int? = null
    private var startIssDur: Int? = null
    private var endIssDur: Int? = null
    private var prevIssActive: Boolean = false
    private var issActiveStartedAtMs: Long? = null
    private var issActiveStopCount: Int = 0
    private var issActiveDurationMs: Long = 0L
    private var seenRunningEngine: Boolean = false
    private var inEcuIdleStop: Boolean = false
    private var ecuIdleStopStartMs: Long = 0L
    private var lastEcuIdleStopFrameMs: Long = 0L
    private var ecuIdleStopCount: Int = 0
    private var ecuIdleStopDurationMs: Long = 0L

    private var ecoFrames: Int = 0
    private var powerFrames: Int = 0

    private var milOnAny: Boolean = false
    private val milBlinkCodes = linkedSetOf<Int>()
    private val isgBlinkCodes = linkedSetOf<Int>()
    private var fuelSensorFaultAny: Boolean = false
    private var serviceDueAny: Boolean = false

    var sampleCount: Int = 0
        private set

    fun onTelemetry(state: JupiterTelemetryState, dataId: Int, nowMs: Long = System.currentTimeMillis()) {
        val batt = state.batteryVoltage
        val isKeyOffDecay = (batt != null && batt < 9.0 && (state.engineRpm ?: 0) == 0 && (state.speedKph ?: 0) == 0) ||
            (state.ignitionOn == false && (state.engineRpm ?: 0) == 0 && (state.speedKph ?: 0) == 0)
        if (!isKeyOffDecay) {
            sampleCount++
            lastFrameAtMs = nowMs
        }

        if (dataId == 0x10) {
            if (!isKeyOffDecay) {
                state.odometerKm?.takeIf { it > 0.0 }?.let { odo ->
                    val curEnd = endOdoKm
                    val plausibleJump = curEnd == null || kotlin.math.abs(odo - curEnd) <= 25.0
                    if (plausibleJump) {
                        if (startOdoKm == null) startOdoKm = odo
                        endOdoKm = odo
                    }
                }
                state.tripFKm?.takeIf { it >= 0.0 }?.let { tf ->
                    val curEndTf = endTripFKm
                    val plausibleTf = curEndTf == null || kotlin.math.abs(tf - curEndTf) <= 25.0
                    if (plausibleTf) {
                        if (startTripFKm == null) startTripFKm = tf
                        endTripFKm = tf
                    }
                }
                state.fuelBars?.takeIf { it in 0..15 }?.let { fb ->
                    if (fb > 0 || startFuelBars != null) {
                        if (startFuelBars == null) startFuelBars = fb
                        endFuelBars = fb
                    }
                }
            }
            if (!isKeyOffDecay) {
                state.speedKph?.let { spd ->
                    speedSum += spd
                    speedCount++
                    if (spd > maxSpeedKph) maxSpeedKph = spd
                    val prevT = lastSpeedTimeMs
                    val prevS = prevSpeedKph
                    if (prevT != null && prevS != null && nowMs > prevT && spd in 0..160 && prevS in 0..160) {
                        val dtHours = ((nowMs - prevT).coerceAtMost(15_000L)) / 3_600_000.0
                        integratedDistanceKm += ((prevS + spd) * 0.5) * dtHours
                    }
                    lastSpeedTimeMs = nowMs
                    prevSpeedKph = spd
                }
                state.engineRpm?.let { rpm ->
                    rpmSum += rpm
                    rpmCount++
                    if (rpm > maxRpm) maxRpm = rpm
                }
                val spdVal = state.speedKph
                val rpmVal = state.engineRpm
                val battVal = state.batteryVoltage
                if (state.ignitionOn == false) {
                    inEcuIdleStop = false
                } else if (rpmVal != null && rpmVal >= 500) {
                    if (inEcuIdleStop) {
                        val stopDur = nowMs - ecuIdleStopStartMs
                        if (stopDur >= 2_000L && (nowMs - lastEcuIdleStopFrameMs) <= 15_000L) {
                            ecuIdleStopCount++
                            ecuIdleStopDurationMs += stopDur
                        }
                        inEcuIdleStop = false
                    }
                    seenRunningEngine = true
                } else if (
                    seenRunningEngine &&
                    rpmVal == 0 &&
                    spdVal != null &&
                    spdVal <= 2 &&
                    (battVal == null || battVal >= 10.5)
                ) {
                    if (inEcuIdleStop && (nowMs - lastEcuIdleStopFrameMs) > 15_000L) {
                        inEcuIdleStop = false
                    }
                    if (!inEcuIdleStop) {
                        inEcuIdleStop = true
                        ecuIdleStopStartMs = nowMs
                    }
                    lastEcuIdleStopFrameMs = nowMs
                } else if (spdVal != null && spdVal > 2) {
                    inEcuIdleStop = false
                }
                state.throttlePercent?.let { thr ->
                    throttleSum += thr
                    throttleCount++
                    if (thr > maxThrottlePct) maxThrottlePct = thr
                }
                if (state.isPowerMode) powerFrames++ else ecoFrames++
            } else {
                inEcuIdleStop = false
            }
        }

        if (dataId == 0x11) {
            if (isKeyOffDecay) {
                inEcuIdleStop = false
                issActiveStartedAtMs = null
                prevIssActive = false
            }
            if (state.milCheckEngineOn) milOnAny = true
            state.milBlinkCode?.takeIf { it > 0 }?.let { milBlinkCodes.add(it) }
            state.isgBlinkCode?.takeIf { it > 0 }?.let { isgBlinkCodes.add(it) }
            if (state.fuelSensorFailure) fuelSensorFaultAny = true
            if (state.serviceReminderDue) serviceDueAny = true
            if (!isKeyOffDecay) {
                if (state.issActive) {
                    if (!prevIssActive) {
                        issActiveStopCount++
                        issActiveStartedAtMs = nowMs
                    }
                } else if (prevIssActive) {
                    issActiveStartedAtMs?.let { started ->
                        if (nowMs > started) issActiveDurationMs += (nowMs - started)
                    }
                    issActiveStartedAtMs = null
                }
                prevIssActive = state.issActive
            }
        }

        if (dataId == 0x18) {
            state.engineLoad?.let { load ->
                engineLoadSum += load
                engineLoadCount++
                if (maxEngineLoad == null || load > maxEngineLoad!!) maxEngineLoad = load
            }
            val engRawValid = (state.engineTempRaw ?: -1) in 1..254
            if (engRawValid) {
                state.engineTempC?.let { c ->
                    if (startEngineTempC == null) startEngineTempC = c
                    if (minEngineTempC == null || c < minEngineTempC!!) minEngineTempC = c
                    engineTempSum += c
                    engineTempCount++
                    if (maxEngineTempC == null || c > maxEngineTempC!!) maxEngineTempC = c
                }
                state.engineTempRaw?.let { raw ->
                    if (maxEngineTempRaw == null || raw > maxEngineTempRaw!!) maxEngineTempRaw = raw
                }
            }
            val intakeRawValid = (state.intakeAirTempRaw ?: -1) in 1..254
            if (intakeRawValid) {
                state.intakeAirTempC?.let { c ->
                    if (minIntakeTempC == null || c < minIntakeTempC!!) minIntakeTempC = c
                    intakeTempSum += c
                    intakeTempCount++
                    if (maxIntakeTempC == null || c > maxIntakeTempC!!) maxIntakeTempC = c
                }
                state.intakeAirTempRaw?.let { raw ->
                    if (maxIntakeTempRaw == null || raw > maxIntakeTempRaw!!) maxIntakeTempRaw = raw
                }
            }
            state.manifoldAirPressure?.let { m ->
                if (minMapRaw == null || m < minMapRaw!!) minMapRaw = m
                if (maxMapRaw == null || m > maxMapRaw!!) maxMapRaw = m
            }
            state.barometricPressureRaw?.let { baroRaw = it }
            state.fuelInjectionTimeUs?.let { us ->
                injTimeSum += us
                injTimeCount++
                if (maxInjTimeUs == null || us > maxInjTimeUs!!) maxInjTimeUs = us
            }
            state.accumulatedFuelInjectionTime?.let { acc ->
                if (startAccumInj == null) startAccumInj = acc
                endAccumInj = acc
            }
            state.fuelInjectionVolume?.let { v ->
                if (maxInjVolume == null || v > maxInjVolume!!) maxInjVolume = v
            }
            state.batteryVoltage?.takeIf { it >= 9.0 }?.let { bv ->
                if (minBatteryV == null || bv < minBatteryV!!) minBatteryV = bv
                if (maxBatteryV == null || bv > maxBatteryV!!) maxBatteryV = bv
                batterySum += bv
                batteryCount++
            }
        }

        if (dataId == 0x19 && !isKeyOffDecay) {
            state.distanceToEmptyKm?.let { dte ->
                if (startDteKm == null) startDteKm = dte
                endDteKm = dte
            }
            state.averageFuelEconomyKmpl?.takeIf { it in 10..120 }?.let { afe ->
                afeSum += afe
                afeCount++
            }
            state.instantFuelEconomyKmpl?.takeIf { it in 1..150 }?.let { ife ->
                if (!isKeyOffDecay) {
                    ifeSum += ife
                    ifeCount++
                }
                if (bestIfeKmpl == null || ife > bestIfeKmpl!!) bestIfeKmpl = ife
            }
            state.issCount?.let { cnt ->
                if (startIssCount == null) startIssCount = cnt
                endIssCount = cnt
            }
            state.issDurationRaw?.let { dur ->
                if (startIssDur == null) startIssDur = dur
                endIssDur = dur
            }
        }
    }

    fun resolvedDistanceKm(): Double {
        val odoDelta = if (startOdoKm != null && endOdoKm != null) {
            (endOdoKm!! - startOdoKm!!).takeIf { it >= 0.1 }
        } else null
        if (odoDelta != null) return odoDelta

        val tripDelta = if (startTripFKm != null && endTripFKm != null) {
            (endTripFKm!! - startTripFKm!!).takeIf { it >= 0.1 }
        } else null
        return tripDelta ?: integratedDistanceKm
    }

    fun buildRecord(
        id: Long = persistedId,
        titleOverride: String? = null,
        fullToFullKmpl: Double?,
        fuelPricePerLiter: Double,
        endTimeMs: Long = maxOf(lastFrameAtMs, startTimeMs),
    ): RideRecord {
        val dist = resolvedDistanceKm()
        val avgAfe = if (afeCount > 0) afeSum.toDouble() / afeCount else null
        val avgIfe = if (ifeCount > 0) ifeSum.toDouble() / ifeCount else null
        // Prefer the average of live trip IFE readings from the ECU (`0x19` byte 9) for this ride's
        // mileage & cost, rather than the scooter cluster's older cumulative AFE (`0x19` byte 8).
        val effectiveKmpl = (avgIfe ?: fullToFullKmpl ?: avgAfe ?: RideRecord.DEFAULT_FALLBACK_KMPL).coerceAtLeast(5.0)
        val price = fuelPricePerLiter.coerceAtLeast(0.0)
        val estFuel = dist / effectiveKmpl
        val estCost = estFuel * price
        val costPerKm = if (dist >= 0.05) estCost / dist else price / effectiveKmpl

        val health = EngineHealthEvaluator.evaluate(
            maxEngineTempC = maxEngineTempC,
            minBatteryV = minBatteryV,
            milOn = milOnAny,
            milBlinkCodes = milBlinkCodes,
            isgBlinkCodes = isgBlinkCodes,
            fuelSensorFault = fuelSensorFaultAny,
            serviceDue = serviceDueAny,
        )

        val autoTitle = titleOverride ?: defaultTitleFor(startTimeMs)
        val durationSec = ((endTimeMs - startTimeMs) / 1000L).coerceAtLeast(1L)

        return RideRecord(
            id = id,
            title = autoTitle,
            scooterName = scooterName,
            scooterAddress = scooterAddress,
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            durationSec = durationSec,
            startOdoKm = startOdoKm,
            endOdoKm = endOdoKm,
            distanceKm = dist,
            avgSpeedKph = if (speedCount > 0) speedSum.toDouble() / speedCount else 0.0,
            maxSpeedKph = maxSpeedKph,
            avgRpm = if (rpmCount > 0) (rpmSum / rpmCount).toInt() else 0,
            maxRpm = maxRpm,
            maxThrottlePct = maxThrottlePct,
            avgThrottlePct = if (throttleCount > 0) throttleSum / throttleCount else 0.0,
            maxEngineLoad = maxEngineLoad,
            avgEngineLoad = if (engineLoadCount > 0) engineLoadSum.toDouble() / engineLoadCount else null,
            startEngineTempC = startEngineTempC,
            minEngineTempC = minEngineTempC,
            avgEngineTempC = if (engineTempCount > 0) engineTempSum.toDouble() / engineTempCount else null,
            maxEngineTempC = maxEngineTempC,
            maxEngineTempRaw = maxEngineTempRaw,
            minIntakeTempC = minIntakeTempC,
            avgIntakeTempC = if (intakeTempCount > 0) intakeTempSum.toDouble() / intakeTempCount else null,
            maxIntakeTempC = maxIntakeTempC,
            maxIntakeTempRaw = maxIntakeTempRaw,
            minMapRaw = minMapRaw,
            maxMapRaw = maxMapRaw,
            baroRaw = baroRaw,
            maxInjTimeUs = maxInjTimeUs,
            avgInjTimeUs = if (injTimeCount > 0) (injTimeSum / injTimeCount).toInt() else null,
            accumInjDelta = if (startAccumInj != null && endAccumInj != null) {
                abs(endAccumInj!! - startAccumInj!!)
            } else null,
            maxInjVolume = maxInjVolume,
            minBatteryV = minBatteryV,
            maxBatteryV = maxBatteryV,
            avgBatteryV = if (batteryCount > 0) batterySum / batteryCount else null,
            startFuelBars = startFuelBars,
            endFuelBars = endFuelBars,
            startDteKm = startDteKm,
            endDteKm = endDteKm,
            avgAfeKmpl = avgAfe,
            avgIfeKmpl = avgIfe,
            bestIfeKmpl = bestIfeKmpl,
            issStopCountDelta = run {
                val hwStops = if (startIssCount != null && endIssCount != null) {
                    (endIssCount!! - startIssCount!!).coerceAtLeast(0)
                } else 0
                when {
                    hwStops > 0 -> hwStops
                    issActiveStopCount > 0 -> issActiveStopCount
                    else -> ecuIdleStopCount
                }
            },
            issDurationDelta = run {
                val hwDur = if (startIssDur != null && endIssDur != null) {
                    (endIssDur!! - startIssDur!!).coerceAtLeast(0)
                } else 0
                val activeDurSec = ((issActiveDurationMs + (issActiveStartedAtMs?.let { (endTimeMs - it).coerceAtLeast(0L) } ?: 0L)) / 1000L).toInt()
                val ecuDurSec = (ecuIdleStopDurationMs / 1000L).toInt()
                when {
                    hwDur > 0 -> hwDur
                    activeDurSec > 0 -> activeDurSec
                    else -> ecuDurSec
                }
            },
            ecoFrames = ecoFrames,
            powerFrames = powerFrames,
            engineConditionSeverity = health.severity,
            engineConditionHeadline = health.headline,
            engineConditionDetails = health.details,
            milOnAny = milOnAny,
            milBlinkCodes = milBlinkCodes.sorted().joinToString(","),
            isgBlinkCodes = isgBlinkCodes.sorted().joinToString(","),
            fuelSensorFaultAny = fuelSensorFaultAny,
            serviceDueAny = serviceDueAny,
            fuelPricePerLiter = price,
            fuelEfficiencyKmplUsed = effectiveKmpl,
            estimatedFuelLiters = estFuel,
            estimatedCostInr = estCost,
            costPerKmInr = costPerKm,
            sampleCount = sampleCount,
            csvLogPath = csvLogPath,
        )
    }

    companion object {
        fun defaultTitleFor(startTimeMs: Long): String {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = startTimeMs }
            val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
            val period = when {
                hour < 5 -> "Night Ride"
                hour < 12 -> "Morning Ride"
                hour < 17 -> "Afternoon Ride"
                hour < 21 -> "Evening Ride"
                else -> "Night Ride"
            }
            val stamp = SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(startTimeMs))
            return "$period • $stamp"
        }
    }
}

/**
 * Last valid scooter dashboard readings persisted across app restarts and key-off disconnects.
 * Key-off capacitor decay (< 9.0V) and zero-placeholder odometers are filtered out so the
 * Home screen retains trustworthy last-known values until the next live BLE session.
 */
data class LastScooterSnapshot(
    val odometerKm: Double? = null,
    val tripFKm: Double? = null,
    val fuelBars: Int? = null,
    val fuelReserve: Boolean = false,
    val batteryVoltage: Double? = null,
    val distanceToEmptyKm: Int? = null,
    val averageFuelEconomyKmpl: Int? = null,
    val engineTempC: Int? = null,
    val intakeAirTempC: Int? = null,
    val issCount: Int? = null,
    val isPowerMode: Boolean = false,
    val serviceReminderDue: Boolean = false,
    val milCheckEngineOn: Boolean = false,
    val fuelSensorFailure: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    fun mergeFrom(t: JupiterTelemetryState, nowMs: Long = System.currentTimeMillis()): LastScooterSnapshot {
        val nextOdo = t.odometerKm?.takeIf { it > 0.0 } ?: odometerKm
        val nextTripF = t.tripFKm?.takeIf { it >= 0.0 } ?: tripFKm
        val nextFuelBars = t.fuelBars ?: fuelBars
        val nextFuelReserve = if (t.fuelBars != null) t.fuelReserve else fuelReserve
        val nextBattery = t.batteryVoltage?.takeIf { it >= MIN_VALID_BATTERY_V } ?: batteryVoltage
        val nextDte = t.distanceToEmptyKm ?: distanceToEmptyKm
        val nextAfe = t.averageFuelEconomyKmpl?.takeIf { it > 0 } ?: averageFuelEconomyKmpl
        val nextEngTemp = t.engineTempC ?: engineTempC
        val nextIntakeTemp = t.intakeAirTempC ?: intakeAirTempC
        val nextIssCount = t.issCount ?: issCount
        val isLikelyKeyOffFrame = (t.batteryVoltage != null && t.batteryVoltage < MIN_VALID_BATTERY_V) ||
            t.ignitionOn == false ||
            (t.odometerKm != null && t.odometerKm <= 0.0)
        val hasModeSample = !isLikelyKeyOffFrame && (
            t.isPowerMode || (t.engineRpm ?: 0) > 0 || (t.speedKph ?: 0) > 0
        )
        val nextMode = if (hasModeSample) t.isPowerMode else isPowerMode
        val nextServiceDue = if (!isLikelyKeyOffFrame && (t.vehicleState1 != null || t.vehicleDiagnosticsRaw != null)) {
            t.serviceReminderDue
        } else {
            serviceReminderDue
        }
        val nextMilOn = if (!isLikelyKeyOffFrame && t.vehicleDiagnosticsRaw != null) t.milCheckEngineOn else milCheckEngineOn
        val nextFuelFault = if (!isLikelyKeyOffFrame && t.vehicleState1 != null) t.fuelSensorFailure else fuelSensorFailure
        return copy(
            odometerKm = nextOdo,
            tripFKm = nextTripF,
            fuelBars = nextFuelBars,
            fuelReserve = nextFuelReserve,
            batteryVoltage = nextBattery,
            distanceToEmptyKm = nextDte,
            averageFuelEconomyKmpl = nextAfe,
            engineTempC = nextEngTemp,
            intakeAirTempC = nextIntakeTemp,
            issCount = nextIssCount,
            isPowerMode = nextMode,
            serviceReminderDue = nextServiceDue,
            milCheckEngineOn = nextMilOn,
            fuelSensorFailure = nextFuelFault,
            updatedAtMs = nowMs,
        )
    }

    fun hasAnyMetric(): Boolean =
        odometerKm != null || tripFKm != null || fuelBars != null || batteryVoltage != null ||
            distanceToEmptyKm != null || averageFuelEconomyKmpl != null || engineTempC != null

    companion object {
        const val MIN_VALID_BATTERY_V = 9.0
    }
}

/**
 * Resolved Home-screen dashboard state combining live telemetry, persisted snapshot,
 * ride history, and fuel logs so Odometer and key scooter stats never blank out offline.
 */
data class HomeScooterStats(
    val isLive: Boolean,
    val speedKph: Int? = null,
    val engineRpm: Int? = null,
    val odometerKm: Double? = null,
    val odometerSourceLabel: String? = null,
    val tripFKm: Double? = null,
    val fuelBars: Int? = null,
    val fuelReserve: Boolean = false,
    val batteryVoltage: Double? = null,
    val distanceToEmptyKm: Int? = null,
    val clusterAfeKmpl: Int? = null,
    val latestRideIfeKmpl: Double? = null,
    val engineTempC: Int? = null,
    val intakeAirTempC: Int? = null,
    val issCount: Int? = null,
    val rideModeLabel: String? = null,
    val healthSeverity: EngineHealthSeverity = EngineHealthSeverity.OK,
    val healthHeadline: String = "Ready",
    val lastUpdatedAtMs: Long? = null,
    val totalRides: Int = 0,
    val totalLoggedDistanceKm: Double = 0.0,
    val totalEstimatedCostInr: Double = 0.0,
    val latestRide: RideRecord? = null,
    val latestFuel: FuelFillEntry? = null,
    val realMileageKmpl: Double? = null,
) {
    companion object {
        private data class OdoCandidate(
            val valueKm: Double,
            val sourceLabel: String,
            val timestampMs: Long?,
        )

        fun resolve(
            live: JupiterTelemetryState,
            isLiveConnected: Boolean,
            cachedSnapshot: LastScooterSnapshot?,
            rideHistory: List<RideRecord>,
            fuelLogs: List<FuelFillEntry>,
            fuelSummary: FuelSummaryStats,
        ): HomeScooterStats {
            val latestRide = rideHistory.maxByOrNull { it.startTimeMs }
            val latestFuel = fuelLogs.maxWithOrNull(
                compareBy<FuelFillEntry> { it.timestampMs }.thenBy { it.odometerKm }
            )

            val liveOdo = if (isLiveConnected) live.odometerKm?.takeIf { it > 0.0 } else null
            val chosenOdo: OdoCandidate? = if (liveOdo != null) {
                OdoCandidate(liveOdo, "Live Cluster", live.lastFrameAtMs.takeIf { it > 0L })
            } else {
                buildList {
                    cachedSnapshot?.odometerKm?.takeIf { it > 0.0 }?.let {
                        add(OdoCandidate(it, "Last BLE Sync", cachedSnapshot.updatedAtMs.takeIf { ts -> ts > 0L }))
                    }
                    rideHistory.forEach { ride ->
                        val rideOdo = ride.endOdoKm?.takeIf { it > 0.0 } ?: ride.startOdoKm?.takeIf { it > 0.0 }
                        if (rideOdo != null) {
                            add(OdoCandidate(rideOdo, "Ride Log", ride.endTimeMs.takeIf { ts -> ts > 0L }))
                        }
                    }
                    fuelLogs.forEach { fuel ->
                        if (fuel.odometerKm > 0.0) {
                            add(OdoCandidate(fuel.odometerKm, "Fuel Log", fuel.timestampMs.takeIf { ts -> ts > 0L }))
                        }
                    }
                }.maxWithOrNull(
                    compareBy<OdoCandidate> { it.valueKm }.thenBy { it.timestampMs ?: 0L }
                )
            }

            val fuelBars = (if (isLiveConnected) live.fuelBars else null)
                ?: cachedSnapshot?.fuelBars
                ?: latestRide?.endFuelBars
                ?: latestFuel?.fuelBarsAfter

            val fuelReserve = when {
                isLiveConnected && live.fuelBars != null -> live.fuelReserve
                cachedSnapshot?.fuelBars != null -> cachedSnapshot.fuelReserve
                fuelBars != null -> fuelBars <= 1
                else -> false
            }

            val batteryVoltage = (if (isLiveConnected) live.batteryVoltage?.takeIf { it >= LastScooterSnapshot.MIN_VALID_BATTERY_V } else null)
                ?: cachedSnapshot?.batteryVoltage?.takeIf { it >= LastScooterSnapshot.MIN_VALID_BATTERY_V }
                ?: latestRide?.avgBatteryV?.takeIf { it >= LastScooterSnapshot.MIN_VALID_BATTERY_V }

            val tripFKm = (if (isLiveConnected) live.tripFKm?.takeIf { it >= 0.0 } else null)
                ?: cachedSnapshot?.tripFKm

            val dteKm = (if (isLiveConnected) live.distanceToEmptyKm else null)
                ?: cachedSnapshot?.distanceToEmptyKm
                ?: latestRide?.endDteKm

            val clusterAfe = (if (isLiveConnected) live.averageFuelEconomyKmpl?.takeIf { it > 0 } else null)
                ?: cachedSnapshot?.averageFuelEconomyKmpl?.takeIf { it > 0 }
                ?: latestRide?.avgAfeKmpl?.toInt()?.takeIf { it > 0 }

            val latestRideIfe = (if (isLiveConnected) live.instantFuelEconomyKmpl?.takeIf { it > 0 }?.toDouble() else null)
                ?: latestRide?.avgIfeKmpl

            val engineTempC = (if (isLiveConnected) live.engineTempC else null)
                ?: cachedSnapshot?.engineTempC
                ?: latestRide?.maxEngineTempC

            val intakeAirTempC = (if (isLiveConnected) live.intakeAirTempC else null)
                ?: cachedSnapshot?.intakeAirTempC
                ?: latestRide?.maxIntakeTempC

            val issCount = (if (isLiveConnected) live.issCount?.takeIf { it > 0 } else null)
                ?: cachedSnapshot?.issCount?.takeIf { it > 0 }
                ?: latestRide?.issStopCountDelta?.takeIf { it > 0 }
                ?: if (isLiveConnected) live.issCount else cachedSnapshot?.issCount

            val rideModeLabel = when {
                isLiveConnected && (live.speedKph != null || live.engineRpm != null || live.odometerKm != null) ->
                    if (live.isPowerMode) "PWR" else "ECO"
                cachedSnapshot?.hasAnyMetric() == true ->
                    if (cachedSnapshot.isPowerMode) "PWR" else "ECO"
                latestRide != null && (latestRide.powerFrames > 0 || latestRide.ecoFrames > 0) ->
                    if (latestRide.powerFrames >= latestRide.ecoFrames) "PWR" else "ECO"
                else -> null
            }

            val (healthSeverity, healthHeadline) = when {
                isLiveConnected && (
                    live.vehicleDiagnosticsRaw != null ||
                        live.vehicleState1 != null ||
                        live.engineTempC != null ||
                        batteryVoltage != null
                    ) -> {
                    val report = EngineHealthEvaluator.evaluate(
                        maxEngineTempC = live.engineTempC,
                        minBatteryV = batteryVoltage,
                        milOn = live.milCheckEngineOn,
                        milBlinkCodes = listOfNotNull(live.milBlinkCode?.takeIf { it > 0 }).toSet(),
                        isgBlinkCodes = listOfNotNull(live.isgBlinkCode?.takeIf { it > 0 }).toSet(),
                        fuelSensorFault = live.fuelSensorFailure,
                        serviceDue = live.serviceReminderDue,
                    )
                    report.severity to report.headline
                }
                cachedSnapshot?.hasAnyMetric() == true -> {
                    val report = EngineHealthEvaluator.evaluate(
                        maxEngineTempC = cachedSnapshot.engineTempC,
                        minBatteryV = cachedSnapshot.batteryVoltage,
                        milOn = cachedSnapshot.milCheckEngineOn,
                        milBlinkCodes = emptySet(),
                        isgBlinkCodes = emptySet(),
                        fuelSensorFault = cachedSnapshot.fuelSensorFailure,
                        serviceDue = cachedSnapshot.serviceReminderDue,
                    )
                    report.severity to report.headline
                }
                latestRide != null -> latestRide.engineConditionSeverity to latestRide.engineConditionHeadline
                else -> EngineHealthSeverity.OK to "Ready"
            }

            val latestSyncMs = if (isLiveConnected && live.lastFrameAtMs > 0L) {
                live.lastFrameAtMs
            } else {
                listOfNotNull(
                    cachedSnapshot?.updatedAtMs?.takeIf { it > 0L },
                    latestRide?.endTimeMs?.takeIf { it > 0L },
                    latestFuel?.timestampMs?.takeIf { it > 0L },
                    chosenOdo?.timestampMs,
                ).maxOrNull()
            }

            return HomeScooterStats(
                isLive = isLiveConnected,
                speedKph = if (isLiveConnected) live.speedKph else null,
                engineRpm = if (isLiveConnected) live.engineRpm else null,
                odometerKm = chosenOdo?.valueKm,
                odometerSourceLabel = chosenOdo?.sourceLabel,
                tripFKm = tripFKm,
                fuelBars = fuelBars,
                fuelReserve = fuelReserve,
                batteryVoltage = batteryVoltage,
                distanceToEmptyKm = dteKm,
                clusterAfeKmpl = clusterAfe,
                latestRideIfeKmpl = latestRideIfe,
                engineTempC = engineTempC,
                intakeAirTempC = intakeAirTempC,
                issCount = issCount,
                rideModeLabel = rideModeLabel,
                healthSeverity = healthSeverity,
                healthHeadline = healthHeadline,
                lastUpdatedAtMs = latestSyncMs,
                totalRides = rideHistory.size,
                totalLoggedDistanceKm = rideHistory.sumOf { it.distanceKm },
                totalEstimatedCostInr = rideHistory.sumOf { it.estimatedCostInr },
                latestRide = latestRide,
                latestFuel = latestFuel,
                realMileageKmpl = fuelSummary.latestFullToFullKmpl ?: fuelSummary.averageFullToFullKmpl,
            )
        }
    }
}
