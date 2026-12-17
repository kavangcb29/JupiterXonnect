package dev.jupiter.xonnect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideChartAnalyzerTest {

    @Test
    fun `parses 1Hz device CSV into speed, standing, IFE vs AFE, throttle, and top speed series`() {
        val header =
            "timestamp_ms,speed_kph,rpm,odo_km,tripf_km,fuel_bars,dte_km,afe_kmpl,ife_kmpl," +
                "battery_v,throttle_pct,engine_load,inj_time_us,accum_inj,engine_temp_c,engine_temp_raw," +
                "intake_temp_c,intake_temp_raw,mil_on,mil_blink,isg_blink,iss_count,capture_ss"

        val baseTs = 1_796_289_100_000L
        val csvRows = listOf(
            header,
            // Key-off low voltage spike at start with sparse fields -> battery <9V filtered, carries once 13.8V arrives
            "${baseTs + 0},0,0,8976.0,416.0,3,48,48,0,7.1,0.0,0,0,0,85,125,45,85,false,0,0,0,0",
            "${baseTs + 1000},0,1800,8976.0,416.0,3,48,48,0,13.6,0.0,0,0,900,88,128,46,86,false,0,0,0,0",
            // Duplicate sub-200ms frame merged cleanly into time bucket
            "${baseTs + 1050},0,1850,8976.0,416.0,3,48,48,0,13.6,0.0,0,0,900,88,128,46,86,false,0,0,0,0",
            // Acceleration & Eco cruise + coasting
            "${baseTs + 2000},12,3200,8976.0,416.0,3,48,48,26,13.8,35.0,15,0,2200,92,132,48,88,false,0,0,0,0",
            "${baseTs + 3000},32,4300,8976.1,416.1,3,48,48,54,13.9,28.5,18,0,2800,98,138,50,90,false,0,0,0,0",
            "${baseTs + 4000},44,5000,8976.2,416.2,3,48,49,61,14.0,40.0,22,0,3900,105,145,53,93,false,0,0,0,0",
            "${baseTs + 5000},56,5520,8976.3,416.3,3,49,49,38,13.8,82.0,35,0,6976,112,152,58,98,false,0,0,0,0",
            "${baseTs + 6000},48,4400,8976.4,416.4,3,49,49,72,13.9,0.0,0,0,0,114,154,59,99,false,0,0,0,0",
        )

        val data = RideChartAnalyzer.parseCsvLines(csvRows.asSequence(), targetBuckets = 12)
        assertNotNull(data)
        val d = data!!
        assertEquals(6, d.sampleCount)
        assertEquals(56, d.topSpeedKph)
        assertEquals(16.67f, d.standingPct, 0.25f)
        assertTrue(d.movingAvgSpeedKph > d.overallAvgSpeedKph)
        assertEquals(82.0f, d.maxThrottlePct, 0.1f)
        assertTrue(d.coastingMovingPct > 15f)
        assertTrue(d.avgIfeKmpl > 35f)
        assertEquals(49.0f, d.latestAfeKmpl, 0.1f)
        assertTrue(d.batteryV.all { it >= 12.0f })
        assertTrue(d.speedBandIfeKmpl[3] > 0f || d.speedBandIfeKmpl[2] > 0f)
    }

    @Test
    fun `builds multi-ride trend series ordered oldest to newest`() {
        val older = RideRecord(
            id = 1L,
            title = "Morning",
            startTimeMs = 1_000L,
            endTimeMs = 600_000L,
            durationSec = 600L,
            scooterName = "Jupiter 125",
            scooterAddress = "AA:BB",
            distanceKm = 5.0,
            avgSpeedKph = 24.0,
            maxSpeedKph = 52,
            avgThrottlePct = 21.0,
            maxThrottlePct = 68.0,
            avgIfeKmpl = 46.0,
            avgAfeKmpl = 44.0,
            maxEngineTempC = 104,
            issStopCountDelta = 3,
            sampleCount = 500,
        )
        val newer = RideRecord(
            id = 2L,
            title = "Evening",
            startTimeMs = 2_000L,
            endTimeMs = 900_000L,
            durationSec = 900L,
            scooterName = "Jupiter 125",
            scooterAddress = "AA:BB",
            distanceKm = 9.0,
            avgSpeedKph = 31.0,
            maxSpeedKph = 67,
            avgThrottlePct = 26.5,
            maxThrottlePct = 82.0,
            avgIfeKmpl = 51.0,
            avgAfeKmpl = 47.0,
            maxEngineTempC = 117,
            issStopCountDelta = 5,
            sampleCount = 800,
        )

        val trends = RideChartAnalyzer.buildMultiRideTrends(listOf(newer, older))
        assertEquals(2, trends.rideLabels.size)
        assertEquals(24.0f, trends.avgSpeedsKph[0], 0.1f)
        assertEquals(31.0f, trends.avgSpeedsKph[1], 0.1f)
        assertEquals(52f, trends.topSpeedsKph[0], 0.1f)
        assertEquals(67f, trends.topSpeedsKph[1], 0.1f)
        assertEquals(46.0f, trends.ifeKmpl[0], 0.1f)
        assertEquals(47.0f, trends.afeKmpl[1], 0.1f)
        assertEquals(117f, trends.maxEngineTempC[1], 0.1f)
    }

    @Test
    fun `aggregates daily weekly and monthly analytics periods accurately`() {
        val day1Morning = RideRecord(
            id = 1L,
            title = "Morning",
            startTimeMs = 1_796_280_000_000L, // Dec 2026
            endTimeMs = 1_796_280_600_000L,
            durationSec = 600L,
            scooterName = "Jupiter 125",
            scooterAddress = "AA:BB",
            distanceKm = 6.0,
            avgSpeedKph = 24.0,
            maxSpeedKph = 52,
            avgIfeKmpl = 48.0,
            issStopCountDelta = 2,
            estimatedCostInr = 14.0,
            sampleCount = 400,
        )
        val day1Evening = day1Morning.copy(
            id = 2L,
            startTimeMs = 1_796_295_000_000L,
            endTimeMs = 1_796_295_600_000L,
            distanceKm = 8.0,
            avgSpeedKph = 32.0,
            maxSpeedKph = 66,
            avgIfeKmpl = 52.0,
            issStopCountDelta = 4,
            estimatedCostInr = 18.0,
        )
        val week2Ride = day1Morning.copy(
            id = 3L,
            startTimeMs = 1_796_280_000_000L + 9L * 86_400_000L,
            endTimeMs = 1_796_280_600_000L + 9L * 86_400_000L,
            distanceKm = 12.0,
            avgSpeedKph = 36.0,
            maxSpeedKph = 71,
            avgIfeKmpl = 54.0,
            issStopCountDelta = 3,
            estimatedCostInr = 25.0,
        )

        val daily = RideChartAnalyzer.buildPeriodAnalytics(listOf(day1Morning, day1Evening, week2Ride), AnalyticsPeriod.DAILY)
        assertEquals(2, daily.buckets.size)
        assertEquals(2, daily.buckets[0].rideCount)
        assertEquals(14.0, daily.buckets[0].distanceKm, 0.01)
        assertEquals(66f, daily.buckets[0].topSpeedKph, 0.1f)
        assertEquals(6, daily.buckets[0].issStops)

        val weekly = RideChartAnalyzer.buildPeriodAnalytics(listOf(day1Morning, day1Evening, week2Ride), AnalyticsPeriod.WEEKLY)
        assertEquals(2, weekly.buckets.size)
        assertEquals(71f, weekly.overallTopSpeedKph, 0.1f)

        val monthly = RideChartAnalyzer.buildPeriodAnalytics(listOf(day1Morning, day1Evening, week2Ride), AnalyticsPeriod.MONTHLY)
        assertEquals(1, monthly.buckets.size)
        assertEquals(26.0, monthly.totalDistanceKm, 0.01)
        assertEquals(9, monthly.totalIssStops)
    }
}
