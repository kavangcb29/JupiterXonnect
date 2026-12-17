package dev.jupiter.xonnect.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

enum class AnalyticsPeriod(val label: String) {
    DAILY("Per Day"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
}

data class PeriodBucketSummary(
    val label: String,
    val rideCount: Int,
    val distanceKm: Double,
    val durationSec: Long,
    val costInr: Double,
    val avgSpeedKph: Float,
    val topSpeedKph: Float,
    val movingSpeedEstimateKph: Float,
    val avgIfeKmpl: Float,
    val avgAfeKmpl: Float,
    val maxThrottlePct: Float,
    val avgThrottlePct: Float,
    val issStops: Int,
    val maxEngineTempC: Float,
)

data class PeriodAnalyticsReport(
    val period: AnalyticsPeriod,
    val buckets: List<PeriodBucketSummary>,
    val totalRides: Int,
    val totalDistanceKm: Double,
    val totalDurationSec: Long,
    val totalCostInr: Double,
    val weightedAvgSpeedKph: Float,
    val overallTopSpeedKph: Float,
    val avgEconomyKmpl: Float,
    val totalIssStops: Int,
)

/**
 * Downsampled 1 Hz ride telemetry series extracted from a recorded CSV ride log.
 */
data class RideTelemetryChartData(
    val sampleCount: Int,
    val validDurationSec: Long,
    val bucketLabels: List<String>,
    val speedKph: List<Float>,
    val runningAvgSpeedKph: List<Float>,
    val movingAvgSpeedKph: Float,
    val overallAvgSpeedKph: Float,
    val topSpeedKph: Int,
    val topSpeedEnvelopeKph: List<Float>,
    val standingSharePerBucket: List<Float>, // 0f..100f % of bucket stationary
    val standingSeconds: Long,
    val movingSeconds: Long,
    val standingPct: Float,
    val crawlingPct: Float,     // 1..15 km/h
    val ecoCruisePct: Float,    // 16..45 km/h
    val fastPct: Float,         // >45 km/h
    val ifeKmpl: List<Float>,
    val afeKmpl: List<Float>,
    val avgIfeKmpl: Float,
    val bestIfeKmpl: Float,
    val latestAfeKmpl: Float,
    val throttlePct: List<Float>,
    val avgThrottlePct: Float,
    val maxThrottlePct: Float,
    val coastingMovingPct: Float, // moving (>2 km/h) with throttle == 0%
    val speedBandLabels: List<String>,
    val speedBandIfeKmpl: List<Float>,
    val engineTempC: List<Float>,
    val intakeTempC: List<Float>,
    val batteryV: List<Float>,
    val rpmSeries: List<Float>,
)

/**
 * Cross-ride trend series computed directly from persisted [RideRecord] history.
 */
data class MultiRideChartData(
    val rideLabels: List<String>,
    val avgSpeedsKph: List<Float>,
    val topSpeedsKph: List<Float>,
    val movingSpeedIndexKph: List<Float>, // avg speed adjusted where available; idle stops proxy shown separately
    val issStopsPerRide: List<Float>,
    val ifeKmpl: List<Float>,
    val afeKmpl: List<Float>,
    val maxThrottlePct: List<Float>,
    val avgThrottlePct: List<Float>,
    val maxEngineTempC: List<Float>,
)

object RideChartAnalyzer {

    private data class RawPoint(
        val tsMs: Long,
        val speedKph: Float,
        val rpm: Float?,
        val afeKmpl: Float?,
        val ifeKmpl: Float?,
        val batteryV: Float?,
        val throttlePct: Float?,
        val engineTempC: Float?,
        val intakeTempC: Float?,
    )

    fun loadFromCsvFile(path: String, targetBuckets: Int = 72): RideTelemetryChartData? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.canRead()) return null
        return runCatching {
            file.bufferedReader().useLines { lines ->
                parseCsvLines(lines, targetBuckets = targetBuckets)
            }
        }.getOrNull()
    }

    fun parseCsvLines(lines: Sequence<String>, targetBuckets: Int = 72): RideTelemetryChartData? {
        val iterator = lines.iterator()
        if (!iterator.hasNext()) return null
        val header = iterator.next().split(',').map { it.trim().lowercase() }
        val idxTs = header.indexOf("timestamp_ms")
        val idxSpd = header.indexOf("speed_kph")
        val idxRpm = header.indexOf("rpm")
        val idxAfe = header.indexOf("afe_kmpl")
        val idxIfe = header.indexOf("ife_kmpl")
        val idxBat = header.indexOf("battery_v")
        val idxThr = header.indexOf("throttle_pct")
        val idxEngT = header.indexOf("engine_temp_c")
        val idxIntT = header.indexOf("intake_temp_c")
        if (idxTs < 0 || idxSpd < 0) return null

        val points = ArrayList<RawPoint>(1024)
        var lastTs = -1L
        var lastSpd: Float? = null
        var lastRpm: Float? = null
        var lastAfe: Float? = null
        var lastIfe: Float? = null
        var lastBat: Float? = null
        var lastThr: Float? = null
        var lastEngT: Float? = null
        var lastIntT: Float? = null

        while (iterator.hasNext()) {
            val line = iterator.next()
            if (line.isBlank()) continue
            val cols = line.split(',')
            val ts = cols.getOrNull(idxTs)?.toLongOrNull() ?: continue
            // Deduplicate rapid burst frames (<180ms apart) so weighting stays proportional to elapsed time.
            val rawSpd = cols.getOrNull(idxSpd)?.toFloatOrNull()?.takeIf { it in 0f..160f }
            val rawRpm = cols.getOrNull(idxRpm)?.toFloatOrNull()?.takeIf { it in 0f..14_000f }
            val rawBatExact = cols.getOrNull(idxBat)?.toFloatOrNull()
            // Drop key-off capacitor-decay rows (< 9.0 V while idle) completely so 0-speed noise doesn't bias charts or standing %.
            if (rawBatExact != null && rawBatExact < 9.0f && (rawSpd ?: 0f) == 0f && (rawRpm ?: 0f) == 0f) {
                continue
            }
            val rawAfe = cols.getOrNull(idxAfe)?.toFloatOrNull()?.takeIf { it in 1f..120f }
            val rawIfe = cols.getOrNull(idxIfe)?.toFloatOrNull()?.takeIf { it in 0f..150f }
            val rawBat = rawBatExact?.takeIf { it in 9.0f..16.5f }
            val rawThr = cols.getOrNull(idxThr)?.toFloatOrNull()?.takeIf { it in 0f..100f }
            val rawEngT = cols.getOrNull(idxEngT)?.toFloatOrNull()?.takeIf { it in -20f..180f }
            val rawIntT = cols.getOrNull(idxIntT)?.toFloatOrNull()?.takeIf { it in -20f..140f }

            if (rawSpd != null) lastSpd = rawSpd
            if (rawRpm != null) lastRpm = rawRpm
            if (rawAfe != null) lastAfe = rawAfe
            if (rawIfe != null) lastIfe = rawIfe
            if (rawBat != null) lastBat = rawBat
            if (rawThr != null) lastThr = rawThr
            if (rawEngT != null) lastEngT = rawEngT
            if (rawIntT != null) lastIntT = rawIntT

            val effectiveSpd = lastSpd ?: continue
            if (lastTs >= 0L && ts - lastTs < 200L && points.isNotEmpty()) {
                points[points.lastIndex] = RawPoint(
                    tsMs = ts,
                    speedKph = effectiveSpd,
                    rpm = lastRpm,
                    afeKmpl = lastAfe,
                    ifeKmpl = lastIfe,
                    batteryV = lastBat,
                    throttlePct = lastThr,
                    engineTempC = lastEngT,
                    intakeTempC = lastIntT,
                )
            } else {
                points += RawPoint(
                    tsMs = ts,
                    speedKph = effectiveSpd,
                    rpm = lastRpm,
                    afeKmpl = lastAfe,
                    ifeKmpl = lastIfe,
                    batteryV = lastBat,
                    throttlePct = lastThr,
                    engineTempC = lastEngT,
                    intakeTempC = lastIntT,
                )
                lastTs = ts
            }
        }

        if (points.isEmpty()) return null
        val startMs = points.first().tsMs
        val endMs = points.last().tsMs
        val totalSpanMs = max(1_000L, endMs - startMs)
        val bucketCount = targetBuckets.coerceIn(12, minOf(120, max(12, points.size)))

        val speedSeries = ArrayList<Float>(bucketCount)
        val runningAvgSeries = ArrayList<Float>(bucketCount)
        val topEnvelopeSeries = ArrayList<Float>(bucketCount)
        val standingShareSeries = ArrayList<Float>(bucketCount)
        val ifeSeries = ArrayList<Float>(bucketCount)
        val afeSeries = ArrayList<Float>(bucketCount)
        val thrSeries = ArrayList<Float>(bucketCount)
        val engTSeries = ArrayList<Float>(bucketCount)
        val intTSeries = ArrayList<Float>(bucketCount)
        val batSeries = ArrayList<Float>(bucketCount)
        val rpmSeries = ArrayList<Float>(bucketCount)
        val labels = ArrayList<String>(bucketCount)

        // Accumulators for ride totals & speed-band efficiency
        var totalSamples = 0
        var standingSamples = 0
        var crawlSamples = 0
        var ecoSamples = 0
        var fastSamples = 0
        var sumSpeedAll = 0.0
        var sumSpeedMoving = 0.0
        var movingSamples = 0
        var peakSpeed = 0
        var sumThr = 0.0
        var thrCount = 0
        var maxThr = 0f
        var coastMovingSamples = 0
        var thrMovingSamples = 0
        var sumIfePositive = 0.0
        var countIfePositive = 0
        var bestIfe = 0f
        var latestAfe = 0f

        val bandSumIfe = DoubleArray(5)
        val bandCountIfe = IntArray(5)

        var pIdx = 0
        var cumSpeedSum = 0.0
        var cumSpeedCount = 0
        var cumTopSpeed = 0f
        var prevIfe = 0f
        var prevAfe = 0f
        var prevThr = 0f
        var prevEngT = 0f
        var prevIntT = 0f
        var prevBat = 12.6f
        var prevRpm = 0f

        for (b in 0 until bucketCount) {
            val bucketEndMs = if (b == bucketCount - 1) {
                Long.MAX_VALUE
            } else {
                startMs + ((totalSpanMs * (b + 1)) / bucketCount)
            }
            val bucketPoints = ArrayList<RawPoint>()
            while (pIdx < points.size && points[pIdx].tsMs <= bucketEndMs) {
                bucketPoints += points[pIdx]
                pIdx++
            }
            // Carry last known values across brief empty buckets if any
            if (bucketPoints.isEmpty()) {
                val prevSpd = speedSeries.lastOrNull() ?: 0f
                speedSeries += prevSpd
                runningAvgSeries += (runningAvgSeries.lastOrNull() ?: prevSpd)
                topEnvelopeSeries += cumTopSpeed
                standingShareSeries += if (prevSpd < 1f) 100f else 0f
                ifeSeries += prevIfe
                afeSeries += prevAfe
                thrSeries += prevThr
                engTSeries += prevEngT
                intTSeries += prevIntT
                batSeries += prevBat
                rpmSeries += prevRpm
                val elapsedSec = ((totalSpanMs * (b + 1)) / bucketCount) / 1000L
                labels += formatElapsed(elapsedSec)
                continue
            }

            var bSpdSum = 0.0
            var bStand = 0
            var bIfeSum = 0.0
            var bIfeCnt = 0
            var bAfeSum = 0.0
            var bAfeCnt = 0
            var bThrSum = 0.0
            var bThrCnt = 0
            var bEngSum = 0.0
            var bEngCnt = 0
            var bIntSum = 0.0
            var bIntCnt = 0
            var bBatSum = 0.0
            var bBatCnt = 0
            var bRpmSum = 0.0
            var bRpmCnt = 0

            for (pt in bucketPoints) {
                totalSamples++
                val spd = pt.speedKph
                bSpdSum += spd
                cumSpeedSum += spd
                cumSpeedCount++
                sumSpeedAll += spd
                if (spd > cumTopSpeed) cumTopSpeed = spd
                if (spd.roundToInt() > peakSpeed) peakSpeed = spd.roundToInt()

                when {
                    spd < 1f -> {
                        standingSamples++
                        bStand++
                    }
                    spd <= 15f -> {
                        crawlSamples++
                        movingSamples++
                        sumSpeedMoving += spd
                    }
                    spd <= 45f -> {
                        ecoSamples++
                        movingSamples++
                        sumSpeedMoving += spd
                    }
                    else -> {
                        fastSamples++
                        movingSamples++
                        sumSpeedMoving += spd
                    }
                }

                pt.ifeKmpl?.let { ife ->
                    if (ife > 0f) {
                        bIfeSum += ife
                        bIfeCnt++
                        sumIfePositive += ife
                        countIfePositive++
                        if (ife > bestIfe) bestIfe = ife
                        val band = when {
                            spd < 1f -> -1
                            spd <= 15f -> 0
                            spd <= 25f -> 1
                            spd <= 35f -> 2
                            spd <= 45f -> 3
                            else -> 4
                        }
                        if (band >= 0 && ife in 5f..120f) {
                            bandSumIfe[band] += ife
                            bandCountIfe[band]++
                        }
                    }
                }
                pt.afeKmpl?.let { afe ->
                    bAfeSum += afe
                    bAfeCnt++
                    latestAfe = afe
                }
                pt.throttlePct?.let { thr ->
                    bThrSum += thr
                    bThrCnt++
                    sumThr += thr
                    thrCount++
                    if (thr > maxThr) maxThr = thr
                    if (spd >= 2f) {
                        thrMovingSamples++
                        if (thr <= 0.5f) coastMovingSamples++
                    }
                }
                pt.engineTempC?.let { bEngSum += it; bEngCnt++ }
                pt.intakeTempC?.let { bIntSum += it; bIntCnt++ }
                pt.batteryV?.let { bBatSum += it; bBatCnt++ }
                pt.rpm?.let { bRpmSum += it; bRpmCnt++ }
            }

            val bSpd = (bSpdSum / bucketPoints.size).toFloat()
            val runAvg = (cumSpeedSum / max(1, cumSpeedCount)).toFloat()
            val standShare = ((bStand * 100f) / bucketPoints.size).coerceIn(0f, 100f)
            if (bIfeCnt > 0) prevIfe = (bIfeSum / bIfeCnt).toFloat()
            if (bAfeCnt > 0) prevAfe = (bAfeSum / bAfeCnt).toFloat()
            if (bThrCnt > 0) prevThr = (bThrSum / bThrCnt).toFloat()
            if (bEngCnt > 0) prevEngT = (bEngSum / bEngCnt).toFloat()
            if (bIntCnt > 0) prevIntT = (bIntSum / bIntCnt).toFloat()
            if (bBatCnt > 0) prevBat = (bBatSum / bBatCnt).toFloat()
            if (bRpmCnt > 0) prevRpm = (bRpmSum / bRpmCnt).toFloat()

            speedSeries += bSpd
            runningAvgSeries += runAvg
            topEnvelopeSeries += cumTopSpeed
            standingShareSeries += standShare
            ifeSeries += prevIfe
            afeSeries += prevAfe
            thrSeries += prevThr
            engTSeries += prevEngT
            intTSeries += prevIntT
            batSeries += prevBat
            rpmSeries += prevRpm
            val elapsedSec = ((bucketPoints.last().tsMs - startMs) / 1000L).coerceAtLeast(0L)
            labels += formatElapsed(elapsedSec)
        }

        val durationSec = (totalSpanMs / 1000L).coerceAtLeast(1L)
        val total = max(1, totalSamples)
        val standingPct = (standingSamples * 100f) / total
        val crawlPct = (crawlSamples * 100f) / total
        val ecoPct = (ecoSamples * 100f) / total
        val fastPct = (fastSamples * 100f) / total
        val standingSec = ((durationSec * standingSamples) / total)
        val movingSec = (durationSec - standingSec).coerceAtLeast(0L)

        return RideTelemetryChartData(
            sampleCount = points.size,
            validDurationSec = durationSec,
            bucketLabels = labels,
            speedKph = speedSeries,
            runningAvgSpeedKph = runningAvgSeries,
            movingAvgSpeedKph = if (movingSamples > 0) (sumSpeedMoving / movingSamples).toFloat() else 0f,
            overallAvgSpeedKph = (sumSpeedAll / total).toFloat(),
            topSpeedKph = peakSpeed,
            topSpeedEnvelopeKph = topEnvelopeSeries,
            standingSharePerBucket = standingShareSeries,
            standingSeconds = standingSec,
            movingSeconds = movingSec,
            standingPct = standingPct,
            crawlingPct = crawlPct,
            ecoCruisePct = ecoPct,
            fastPct = fastPct,
            ifeKmpl = ifeSeries,
            afeKmpl = afeSeries,
            avgIfeKmpl = if (countIfePositive > 0) (sumIfePositive / countIfePositive).toFloat() else 0f,
            bestIfeKmpl = bestIfe,
            latestAfeKmpl = latestAfe,
            throttlePct = thrSeries,
            avgThrottlePct = if (thrCount > 0) (sumThr / thrCount).toFloat() else 0f,
            maxThrottlePct = maxThr,
            coastingMovingPct = if (thrMovingSamples > 0) (coastMovingSamples * 100f) / thrMovingSamples else 0f,
            speedBandLabels = listOf("1-15", "16-25", "26-35", "36-45", "46+"),
            speedBandIfeKmpl = (0..4).map { idx ->
                if (bandCountIfe[idx] > 0) (bandSumIfe[idx] / bandCountIfe[idx]).toFloat() else 0f
            },
            engineTempC = engTSeries,
            intakeTempC = intTSeries,
            batteryV = batSeries,
            rpmSeries = rpmSeries,
        )
    }

    fun buildMultiRideTrends(rides: List<RideRecord>, maxRides: Int = 14): MultiRideChartData {
        val chronological = rides
            .filter { it.sampleCount > 0 }
            .sortedBy { it.startTimeMs }
            .takeLast(maxRides.coerceAtLeast(1))
        val labels = chronological.mapIndexed { idx, r ->
            if (r.title.isNotBlank() && r.title.length <= 10) r.title else "#${idx + 1}"
        }
        return MultiRideChartData(
            rideLabels = labels,
            avgSpeedsKph = chronological.map { it.avgSpeedKph.toFloat() },
            topSpeedsKph = chronological.map { it.maxSpeedKph.toFloat() },
            movingSpeedIndexKph = chronological.map { r ->
                val estStandingRatio = ((r.issStopCountDelta * 18.0) / max(30L, r.durationSec).toDouble()).coerceIn(0.0, 0.55)
                (r.avgSpeedKph / max(0.45, 1.0 - estStandingRatio)).toFloat().coerceAtMost(r.maxSpeedKph.toFloat().coerceAtLeast(r.avgSpeedKph.toFloat()))
            },
            issStopsPerRide = chronological.map { it.issStopCountDelta.toFloat() },
            ifeKmpl = chronological.map { (it.avgIfeKmpl ?: it.fuelEfficiencyKmplUsed).toFloat() },
            afeKmpl = chronological.map { (it.avgAfeKmpl ?: it.fuelEfficiencyKmplUsed).toFloat() },
            maxThrottlePct = chronological.map { it.maxThrottlePct.toFloat() },
            avgThrottlePct = chronological.map { it.avgThrottlePct.toFloat() },
            maxEngineTempC = chronological.map { (it.maxEngineTempC ?: 0).toFloat() },
        )
    }

    fun buildPeriodAnalytics(
        rides: List<RideRecord>,
        period: AnalyticsPeriod,
        maxBuckets: Int = 12,
    ): PeriodAnalyticsReport {
        val valid = rides.filter { it.sampleCount > 0 || it.distanceKm > 0.0 }
        if (valid.isEmpty()) {
            return PeriodAnalyticsReport(
                period = period,
                buckets = emptyList(),
                totalRides = 0,
                totalDistanceKm = 0.0,
                totalDurationSec = 0L,
                totalCostInr = 0.0,
                weightedAvgSpeedKph = 0f,
                overallTopSpeedKph = 0f,
                avgEconomyKmpl = 0f,
                totalIssStops = 0,
            )
        }

        val dayFmt = SimpleDateFormat("MMM dd", Locale.US)
        val weekFmt = SimpleDateFormat("MMM d", Locale.US)
        val monthFmt = SimpleDateFormat("MMM yy", Locale.US)

        data class BucketKey(val sortKey: Long, val label: String)

        val grouped = linkedMapOf<BucketKey, MutableList<RideRecord>>()
        val cal = Calendar.getInstance()
        for (ride in valid.sortedBy { it.startTimeMs }) {
            cal.timeInMillis = ride.startTimeMs
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val key = when (period) {
                AnalyticsPeriod.DAILY -> BucketKey(cal.timeInMillis, dayFmt.format(Date(cal.timeInMillis)))
                AnalyticsPeriod.WEEKLY -> {
                    cal.firstDayOfWeek = Calendar.MONDAY
                    val dow = cal.get(Calendar.DAY_OF_WEEK)
                    val delta = (dow - Calendar.MONDAY + 7) % 7
                    cal.add(Calendar.DAY_OF_MONTH, -delta)
                    BucketKey(cal.timeInMillis, "Wk ${weekFmt.format(Date(cal.timeInMillis))}")
                }
                AnalyticsPeriod.MONTHLY -> {
                    cal.set(Calendar.DAY_OF_MONTH, 1)
                    BucketKey(cal.timeInMillis, monthFmt.format(Date(cal.timeInMillis)))
                }
            }
            grouped.getOrPut(key) { mutableListOf() }.add(ride)
        }

        val summaries = grouped.entries
            .sortedBy { it.key.sortKey }
            .takeLast(maxBuckets.coerceAtLeast(1))
            .map { (key, list) ->
                val dist = list.sumOf { it.distanceKm }
                val dur = list.sumOf { max(1L, it.durationSec) }
                val cost = list.sumOf { it.estimatedCostInr }
                val iss = list.sumOf { it.issStopCountDelta }
                val weightedAvgSpd = (list.sumOf { it.avgSpeedKph * max(1L, it.durationSec).toDouble() } / dur).toFloat()
                val topSpd = list.maxOf { it.maxSpeedKph }.toFloat()
                val estStandingRatio = ((iss * 18.0) / max(30L, dur).toDouble()).coerceIn(0.0, 0.55)
                val movingEst = (weightedAvgSpd / max(0.45, 1.0 - estStandingRatio)).toFloat()
                    .coerceAtMost(max(topSpd, weightedAvgSpd))
                val avgIfe = (list.sumOf { (it.avgIfeKmpl ?: it.fuelEfficiencyKmplUsed) * max(1L, it.durationSec).toDouble() } / dur).toFloat()
                val avgAfe = (list.sumOf { (it.avgAfeKmpl ?: it.fuelEfficiencyKmplUsed) * max(1L, it.durationSec).toDouble() } / dur).toFloat()
                val maxThr = list.maxOf { it.maxThrottlePct }.toFloat()
                val avgThr = (list.sumOf { it.avgThrottlePct * max(1L, it.durationSec).toDouble() } / dur).toFloat()
                val maxTemp = list.maxOf { it.maxEngineTempC ?: 0 }.toFloat()

                PeriodBucketSummary(
                    label = key.label,
                    rideCount = list.size,
                    distanceKm = dist,
                    durationSec = dur,
                    costInr = cost,
                    avgSpeedKph = weightedAvgSpd,
                    topSpeedKph = topSpd,
                    movingSpeedEstimateKph = movingEst,
                    avgIfeKmpl = avgIfe,
                    avgAfeKmpl = avgAfe,
                    maxThrottlePct = maxThr,
                    avgThrottlePct = avgThr,
                    issStops = iss,
                    maxEngineTempC = maxTemp,
                )
            }

        val totalDur = summaries.sumOf { max(1L, it.durationSec) }
        val totalDist = summaries.sumOf { it.distanceKm }
        return PeriodAnalyticsReport(
            period = period,
            buckets = summaries,
            totalRides = summaries.sumOf { it.rideCount },
            totalDistanceKm = totalDist,
            totalDurationSec = totalDur,
            totalCostInr = summaries.sumOf { it.costInr },
            weightedAvgSpeedKph = (summaries.sumOf { it.avgSpeedKph.toDouble() * max(1L, it.durationSec) } / totalDur).toFloat(),
            overallTopSpeedKph = summaries.maxOf { it.topSpeedKph },
            avgEconomyKmpl = (summaries.sumOf { it.avgIfeKmpl.toDouble() * max(1L, it.durationSec) } / totalDur).toFloat(),
            totalIssStops = summaries.sumOf { it.issStops },
        )
    }

    fun periodBucketsToChartData(report: PeriodAnalyticsReport): MultiRideChartData = MultiRideChartData(
        rideLabels = report.buckets.map { it.label },
        avgSpeedsKph = report.buckets.map { it.avgSpeedKph },
        topSpeedsKph = report.buckets.map { it.topSpeedKph },
        movingSpeedIndexKph = report.buckets.map { it.movingSpeedEstimateKph },
        issStopsPerRide = report.buckets.map { it.issStops.toFloat() },
        ifeKmpl = report.buckets.map { it.avgIfeKmpl },
        afeKmpl = report.buckets.map { it.avgAfeKmpl },
        maxThrottlePct = report.buckets.map { it.maxThrottlePct },
        avgThrottlePct = report.buckets.map { it.avgThrottlePct },
        maxEngineTempC = report.buckets.map { it.maxEngineTempC },
    )

    private fun formatElapsed(sec: Long): String {
        val m = sec / 60L
        val s = sec % 60L
        return if (m > 0) "${m}m${s}s" else "${s}s"
    }
}
