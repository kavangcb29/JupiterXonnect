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

    fun observe(fuelBars: Int?, speedKph: Int?): Pair<Int, Int>? {
        val bars = fuelBars ?: return null
        val curBase = baselineBars
        if (curBase == null) {
            baselineBars = bars
            return null
        }
        if (bars < curBase) {
            baselineBars = bars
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
        val isKeyOffDecay = batt != null && batt < 9.0 && (state.engineRpm ?: 0) == 0 && (state.speedKph ?: 0) == 0
        sampleCount++
        if (!isKeyOffDecay) {
            lastFrameAtMs = nowMs
        }

        if (dataId == 0x10) {
            state.odometerKm?.let { odo ->
                if (startOdoKm == null) startOdoKm = odo
                endOdoKm = odo
            }
            state.tripFKm?.let { tf ->
                if (startTripFKm == null) startTripFKm = tf
                endTripFKm = tf
            }
            state.fuelBars?.let { fb ->
                if (startFuelBars == null) startFuelBars = fb
                endFuelBars = fb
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
                state.throttlePercent?.let { thr ->
                    throttleSum += thr
                    throttleCount++
                    if (thr > maxThrottlePct) maxThrottlePct = thr
                }
                if (state.isPowerMode) powerFrames++ else ecoFrames++
            }
        }

        if (dataId == 0x11) {
            if (state.milCheckEngineOn) milOnAny = true
            state.milBlinkCode?.takeIf { it > 0 }?.let { milBlinkCodes.add(it) }
            state.isgBlinkCode?.takeIf { it > 0 }?.let { isgBlinkCodes.add(it) }
            if (state.fuelSensorFailure) fuelSensorFaultAny = true
            if (state.serviceReminderDue) serviceDueAny = true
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

        if (dataId == 0x19) {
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
            issStopCountDelta = if (startIssCount != null && endIssCount != null) {
                (endIssCount!! - startIssCount!!).coerceAtLeast(0)
            } else 0,
            issDurationDelta = if (startIssDur != null && endIssDur != null) {
                (endIssDur!! - startIssDur!!).coerceAtLeast(0)
            } else 0,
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
