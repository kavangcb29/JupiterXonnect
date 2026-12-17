package dev.jupiter.xonnect.data

import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideAnalyticsModelsTest {

    @Test
    fun `fuel calculator computes full-to-full mileage across intermediate partial fills`() {
        val entries = listOf(
            FuelFillEntry(
                id = 1,
                timestampMs = 1_000L,
                odometerKm = 8500.0,
                liters = 4.0,
                pricePerLiter = 100.0,
                totalCost = 400.0,
                isFullTank = true,
            ),
            FuelFillEntry(
                id = 2,
                timestampMs = 2_000L,
                odometerKm = 8600.0,
                liters = 1.5,
                pricePerLiter = 102.0,
                totalCost = 153.0,
                isFullTank = false,
            ),
            FuelFillEntry(
                id = 3,
                timestampMs = 3_000L,
                odometerKm = 8750.0,
                liters = 3.5,
                pricePerLiter = 104.0,
                totalCost = 364.0,
                isFullTank = true,
            ),
        )

        val (sortedDesc, stats) = FuelAnalyticsCalculator.recomputeChain(entries)
        assertEquals(3, sortedDesc.size)
        // Leg distance = 8750 - 8500 = 250 km; liters = 1.5 + 3.5 = 5.0 L -> 50.0 km/L
        val latest = sortedDesc.first()
        assertEquals(50.0, latest.computedMileageKmpl!!, 0.01)
        // Cost = 153 + 364 = 517 / 250 = 2.068 INR/km
        assertEquals(2.068, latest.computedCostPerKm!!, 0.001)

        // Baseline full fill & partial fill shouldn't have standalone leg metrics
        assertNull(sortedDesc[1].computedMileageKmpl)
        assertNull(sortedDesc[2].computedMileageKmpl)

        assertEquals(50.0, stats.latestFullToFullKmpl!!, 0.01)
        assertEquals(50.0, stats.averageFullToFullKmpl!!, 0.01)
        assertEquals(2.068, stats.overallCostPerKm!!, 0.001)
        assertEquals(250.0, stats.totalTrackedKm, 0.01)
        assertEquals(9.0, stats.totalLiters, 0.01)
        assertEquals(2, stats.fullFillCount)
    }

    @Test
    fun `active ride accumulator tracks max throttle, engine and intake temps, cost, and faults`() {
        val acc = ActiveRideAccumulator(
            scooterName = "TVSNT0FHB1790",
            scooterAddress = "AA:BB:CC:DD:EE:FF",
            startTimeMs = 10_000L,
        )

        acc.onTelemetry(
            JupiterTelemetryState(
                speedKph = 20,
                odometerKm = 8540.0,
                engineRpm = 3100,
                throttlePercent = 18.5,
                fuelBars = 4,
                isPowerMode = false,
            ),
            dataId = 0x10,
            nowMs = 11_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(
                speedKph = 58,
                odometerKm = 8552.0,
                engineRpm = 6200,
                throttlePercent = 74.0,
                fuelBars = 3,
                isPowerMode = true,
            ),
            dataId = 0x10,
            nowMs = 600_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(
                engineLoad = 45,
                engineTempC = 88,
                engineTempRaw = 128,
                intakeAirTempC = 42,
                intakeAirTempRaw = 82,
                manifoldAirPressure = 48,
                barometricPressureRaw = 101,
                fuelInjectionTimeUs = 1450,
                accumulatedFuelInjectionTime = 500,
                fuelInjectionVolume = 310,
                batteryVoltage = 14.1,
            ),
            dataId = 0x18,
            nowMs = 601_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(
                engineLoad = 68,
                engineTempC = 96,
                engineTempRaw = 136,
                intakeAirTempC = 49,
                intakeAirTempRaw = 89,
                manifoldAirPressure = 72,
                barometricPressureRaw = 101,
                fuelInjectionTimeUs = 2150,
                accumulatedFuelInjectionTime = 620,
                fuelInjectionVolume = 480,
                batteryVoltage = 13.7,
            ),
            dataId = 0x18,
            nowMs = 602_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(
                milCheckEngineOn = true,
                milBlinkCode = 7,
                serviceReminderDue = true,
            ),
            dataId = 0x11,
            nowMs = 603_000L,
        )

        val record = acc.buildRecord(
            fullToFullKmpl = 48.0,
            fuelPricePerLiter = 104.0,
        )

        assertEquals(12.0, record.distanceKm, 0.01)
        assertEquals(74.0, record.maxThrottlePct, 0.01)
        assertEquals(46.25, record.avgThrottlePct, 0.01)
        assertEquals(58, record.maxSpeedKph)
        assertEquals(6200, record.maxRpm)
        assertEquals(88, record.startEngineTempC)
        assertEquals(92.0, record.avgEngineTempC!!, 0.01)
        assertEquals(96, record.maxEngineTempC)
        assertEquals(42, record.minIntakeTempC)
        assertEquals(49, record.maxIntakeTempC)
        assertEquals(120, record.accumInjDelta)
        assertEquals(13.7, record.minBatteryV!!, 0.01)
        assertEquals(14.1, record.maxBatteryV!!, 0.01)

        // 12 km / 48 kmpl = 0.25 L * 104 INR/L = 26.0 INR
        assertEquals(0.25, record.estimatedFuelLiters, 0.001)
        assertEquals(26.0, record.estimatedCostInr, 0.01)
        assertEquals(EngineHealthSeverity.FAULT, record.engineConditionSeverity)
        assertTrue(record.engineConditionHeadline.contains("MIL 7"))
        assertTrue(record.serviceDueAny)
    }

    @Test
    fun `refuel jump detector triggers only after 3 confirmed frames with +2 bars at low speed`() {
        val detector = RefuelJumpDetector()
        assertNull(detector.observe(fuelBars = 2, speedKph = 0))
        assertNull(detector.observe(fuelBars = 5, speedKph = 0))
        assertNull(detector.observe(fuelBars = 5, speedKph = 2))
        val detected = detector.observe(fuelBars = 5, speedKph = 0)
        assertNotNull(detected)
        assertEquals(2 to 5, detected)
    }

    @Test
    fun `active ride ignores key-off 7V capacitor decay and invalid 0 or 255 temp sentinels`() {
        val acc = ActiveRideAccumulator("TVSNT0FHB1790", "AA:BB:CC:DD:EE:FF", startTimeMs = 1_000L)
        acc.onTelemetry(
            JupiterTelemetryState(
                speedKph = 24,
                engineRpm = 3200,
                throttlePercent = 20.0,
                engineTempRaw = 0,
                engineTempC = -40,
                intakeAirTempRaw = 255,
                intakeAirTempC = 215,
                batteryVoltage = 13.8,
            ),
            dataId = 0x10,
            nowMs = 2_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(
                engineTempRaw = 0,
                engineTempC = -40,
                intakeAirTempRaw = 255,
                intakeAirTempC = 215,
                batteryVoltage = 13.8,
            ),
            dataId = 0x18,
            nowMs = 2_100L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(
                engineTempRaw = 126,
                engineTempC = 86,
                intakeAirTempRaw = 85,
                intakeAirTempC = 45,
                batteryVoltage = 7.0,
            ),
            dataId = 0x18,
            nowMs = 3_000L,
        )
        // Trailing key-off 0x10 frames at 7.0V should not drag down avgSpeed / avgRpm / duration
        repeat(5) { idx ->
            acc.onTelemetry(
                JupiterTelemetryState(
                    speedKph = 0,
                    engineRpm = 0,
                    throttlePercent = 0.0,
                    batteryVoltage = 7.0,
                ),
                dataId = 0x10,
                nowMs = 4_000L + idx * 100L,
            )
        }

        val record = acc.buildRecord(fullToFullKmpl = 48.0, fuelPricePerLiter = 111.68)
        assertEquals(86, record.maxEngineTempC)
        assertEquals(45, record.minIntakeTempC)
        assertEquals(45, record.maxIntakeTempC)
        assertEquals(13.8, record.minBatteryV!!, 0.01)
        assertEquals(24.0, record.avgSpeedKph, 0.01)
        assertEquals(3200, record.avgRpm)
        assertEquals(20.0, record.avgThrottlePct, 0.01)
        assertEquals(1L, record.durationSec)
        assertEquals(EngineHealthSeverity.OK, record.engineConditionSeverity)
    }

    @Test
    fun `single session accumulator combines multiple key-off and key-on segments into one trip`() {
        val acc = ActiveRideAccumulator(
            scooterName = "TVSHD0FHB1790",
            scooterAddress = "4B:26:F7:2D:A3:5C",
            startTimeMs = 1_000_000L,
            csvLogPath = "/logs/ride_20261128_100254.csv",
        )
        // Leg 1 before key off: 8700.0 -> 8703.8 km
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 32, odometerKm = 8700.0, engineRpm = 3500, throttlePercent = 25.0),
            dataId = 0x10,
            nowMs = 1_005_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 45, odometerKm = 8703.8, engineRpm = 4800, throttlePercent = 40.0),
            dataId = 0x10,
            nowMs = 1_500_000L,
        )
        // 5-minute key-off gap, then scooter turns back ON and continues from 8703.8 -> 8715.1 km
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 20, odometerKm = 8703.8, engineRpm = 2800, throttlePercent = 18.0),
            dataId = 0x10,
            nowMs = 1_800_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 60, odometerKm = 8715.1, engineRpm = 5600, throttlePercent = 65.0),
            dataId = 0x10,
            nowMs = 2_400_000L,
        )

        val record = acc.buildRecord(fullToFullKmpl = 48.0, fuelPricePerLiter = 111.68)
        assertEquals(15.1, record.distanceKm, 0.01)
        assertEquals(60, record.maxSpeedKph)
        assertEquals(65.0, record.maxThrottlePct, 0.01)
        assertEquals("/logs/ride_20261128_100254.csv", record.csvLogPath)
    }

    @Test
    fun `trip fuel and cost use average of live ECU trip IFE readings instead of older cumulative AFE`() {
        val acc = ActiveRideAccumulator(
            scooterName = "TVSHD0FHB1790",
            scooterAddress = "4B:26:F7:2D:A3:5C",
            startTimeMs = 10_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 30, odometerKm = 8800.0, batteryVoltage = 14.0),
            dataId = 0x10,
            nowMs = 11_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 35, odometerKm = 8821.0, batteryVoltage = 14.0),
            dataId = 0x10,
            nowMs = 1_800_000L,
        )
        // Older cluster AFE stays ~49 km/L while live trip IFE averages (38 + 42 + 46) / 3 = 42.0 km/L.
        // Zero IFE idling sentinel and key-off 7.0V decay readings must not corrupt avgIfeKmpl.
        listOf(38, 0, 42, 46).forEachIndexed { idx, ife ->
            acc.onTelemetry(
                JupiterTelemetryState(
                    averageFuelEconomyKmpl = 49,
                    instantFuelEconomyKmpl = ife,
                    batteryVoltage = 14.0,
                ),
                dataId = 0x19,
                nowMs = 20_000L + idx * 1_000L,
            )
        }
        acc.onTelemetry(
            JupiterTelemetryState(
                averageFuelEconomyKmpl = 49,
                instantFuelEconomyKmpl = 90,
                batteryVoltage = 7.0,
                speedKph = 0,
                engineRpm = 0,
            ),
            dataId = 0x19,
            nowMs = 1_801_000L,
        )

        val record = acc.buildRecord(fullToFullKmpl = 50.0, fuelPricePerLiter = 100.0)
        assertEquals(21.0, record.distanceKm, 0.01)
        assertEquals(49.0, record.avgAfeKmpl!!, 0.01)
        assertEquals(42.0, record.avgIfeKmpl!!, 0.01)
        // Key-off 7.0V decay frame (90 km/L) must not pollute either avgIfeKmpl or bestIfeKmpl
        assertEquals(46, record.bestIfeKmpl)
        assertEquals(42.0, record.fuelEfficiencyKmplUsed, 0.01)
        // 21 km / 42.0 km/L = 0.5 L -> Rs 50.0
        assertEquals(0.5, record.estimatedFuelLiters, 0.001)
        assertEquals(50.0, record.estimatedCostInr, 0.01)
        assertEquals(50.0 / 21.0, record.costPerKmInr!!, 0.001)
    }

    @Test
    fun `snapshot merge ignores key-off capacitor battery decay and zero odometer placeholders`() {
        val initial = LastScooterSnapshot().mergeFrom(
            JupiterTelemetryState(
                odometerKm = 8842.6,
                tripFKm = 18.4,
                fuelBars = 4,
                batteryVoltage = 14.1,
                distanceToEmptyKm = 132,
                averageFuelEconomyKmpl = 51,
                engineTempC = 86,
                intakeAirTempC = 39,
                issCount = 7,
                isPowerMode = true,
            ),
            nowMs = 100_000L,
        )
        // Simulated key-off decay packet: battery collapses to 6.8V and odo resets to 0.0
        val decayed = initial.mergeFrom(
            JupiterTelemetryState(
                odometerKm = 0.0,
                batteryVoltage = 6.8,
                speedKph = 0,
                engineRpm = 0,
            ),
            nowMs = 105_000L,
        )

        assertEquals(8842.6, decayed.odometerKm!!, 0.01)
        assertEquals(14.1, decayed.batteryVoltage!!, 0.01)
        assertEquals(4, decayed.fuelBars)
        assertEquals(132, decayed.distanceToEmptyKm)
        assertEquals(51, decayed.averageFuelEconomyKmpl)
        assertEquals(86, decayed.engineTempC)
        assertEquals(39, decayed.intakeAirTempC)
        assertEquals(7, decayed.issCount)
        assertTrue(decayed.isPowerMode)
    }

    @Test
    fun `home stats retain latest odometer and scooter metrics from ride and fuel history when disconnected`() {
        val ride = RideRecord(
            id = 12,
            title = "Morning Ride",
            scooterName = "TVSNT0FHB1790",
            scooterAddress = "4B:26:F7:2D:A3:5C",
            startTimeMs = 1_000_000L,
            endTimeMs = 2_000_000L,
            durationSec = 1000,
            startOdoKm = 8810.0,
            endOdoKm = 8824.5,
            distanceKm = 14.5,
            avgSpeedKph = 32.0,
            maxSpeedKph = 61,
            avgRpm = 4200,
            maxRpm = 6100,
            maxThrottlePct = 62.0,
            avgThrottlePct = 28.0,
            maxEngineLoad = 70,
            avgEngineLoad = 45.0,
            startEngineTempC = 45,
            avgEngineTempC = 82.0,
            maxEngineTempC = 91,
            maxEngineTempRaw = 131,
            minIntakeTempC = 31,
            avgIntakeTempC = 36.0,
            maxIntakeTempC = 41,
            maxIntakeTempRaw = 81,
            minMapRaw = 35,
            maxMapRaw = 95,
            baroRaw = 100,
            maxInjTimeUs = 1900,
            avgInjTimeUs = 1200,
            accumInjDelta = 500,
            maxInjVolume = 280,
            minBatteryV = 12.6,
            maxBatteryV = 14.2,
            avgBatteryV = 13.9,
            startFuelBars = 5,
            endFuelBars = 4,
            startDteKm = 150,
            endDteKm = 135,
            avgAfeKmpl = 49.0,
            avgIfeKmpl = 47.4,
            bestIfeKmpl = 82,
            issStopCountDelta = 5,
            issDurationDelta = 40,
            ecoFrames = 400,
            powerFrames = 50,
            engineConditionSeverity = EngineHealthSeverity.OK,
            engineConditionHeadline = "Healthy",
            engineConditionDetails = "Nominal",
            milOnAny = false,
            milBlinkCodes = "",
            isgBlinkCodes = "",
            fuelSensorFaultAny = false,
            serviceDueAny = false,
            fuelPricePerLiter = 110.0,
            fuelEfficiencyKmplUsed = 47.4,
            estimatedFuelLiters = 0.305,
            estimatedCostInr = 33.6,
            costPerKmInr = 2.32,
            sampleCount = 450,
        )
        val fuel = FuelFillEntry(
            id = 4,
            timestampMs = 2_500_000L,
            odometerKm = 8830.2,
            liters = 3.2,
            pricePerLiter = 110.0,
            totalCost = 352.0,
            isFullTank = true,
            fuelBarsAfter = 6,
        )

        val stats = HomeScooterStats.resolve(
            live = JupiterTelemetryState(),
            isLiveConnected = false,
            cachedSnapshot = LastScooterSnapshot(
                odometerKm = 8824.5,
                tripFKm = 12.3,
                fuelBars = 4,
                batteryVoltage = 14.0,
                distanceToEmptyKm = 135,
                averageFuelEconomyKmpl = 49,
                updatedAtMs = 2_000_000L,
            ),
            rideHistory = listOf(ride),
            fuelLogs = listOf(fuel),
            fuelSummary = FuelSummaryStats(latestFullToFullKmpl = 48.2, averageFullToFullKmpl = 46.8),
        )

        assertTrue(!stats.isLive)
        assertNull(stats.speedKph)
        assertNull(stats.engineRpm)
        // Highest valid Odo comes from latest fuel fill (8830.2 > cached 8824.5)
        assertEquals(8830.2, stats.odometerKm!!, 0.01)
        assertEquals("Fuel Log", stats.odometerSourceLabel)
        assertEquals(12.3, stats.tripFKm!!, 0.01)
        assertEquals(14.0, stats.batteryVoltage!!, 0.01)
        assertEquals(47.4, stats.latestRideIfeKmpl!!, 0.01)
        assertEquals(49, stats.clusterAfeKmpl)
        assertEquals(91, stats.engineTempC)
        assertEquals(41, stats.intakeAirTempC)
        assertEquals(48.2, stats.realMileageKmpl!!, 0.01)
        assertEquals(1, stats.totalRides)
        assertEquals(14.5, stats.totalLoggedDistanceKm, 0.01)
    }

    @Test
    fun `home stats prefer live cluster odometer and live speed or rpm when connected`() {
        val stats = HomeScooterStats.resolve(
            live = JupiterTelemetryState(
                speedKph = 44,
                engineRpm = 4850,
                odometerKm = 8851.7,
                fuelBars = 5,
                batteryVoltage = 14.2,
                distanceToEmptyKm = 165,
                averageFuelEconomyKmpl = 52,
                instantFuelEconomyKmpl = 54,
                isPowerMode = false,
                lastFrameAtMs = 3_000_000L,
            ),
            isLiveConnected = true,
            cachedSnapshot = LastScooterSnapshot(odometerKm = 8840.0, updatedAtMs = 2_000_000L),
            rideHistory = emptyList(),
            fuelLogs = emptyList(),
            fuelSummary = FuelSummaryStats(),
        )

        assertTrue(stats.isLive)
        assertEquals(44, stats.speedKph)
        assertEquals(4850, stats.engineRpm)
        assertEquals(8851.7, stats.odometerKm!!, 0.01)
        assertEquals("Live Cluster", stats.odometerSourceLabel)
        assertEquals("ECO", stats.rideModeLabel)
        assertEquals(54.0, stats.latestRideIfeKmpl!!, 0.01)
    }

    @Test
    fun `active ride detects ECU iSS stops when hardware issCount stays zero and tracks min engine temp`() {
        val acc = ActiveRideAccumulator("TVSNT0FHB1790", "AA:BB:CC:DD:EE:FF", startTimeMs = 1_000L)

        // Pre-start key-on (0 RPM before engine has ever started): must NOT count as iSS stop.
        repeat(4) { idx ->
            acc.onTelemetry(
                JupiterTelemetryState(speedKph = 0, engineRpm = 0, batteryVoltage = 12.4),
                dataId = 0x10,
                nowMs = 1_000L + idx * 1_000L,
            )
        }
        // Engine running & riding
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 30, engineRpm = 4200, batteryVoltage = 13.9),
            dataId = 0x10,
            nowMs = 6_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(engineTempRaw = 135, engineTempC = 95, batteryVoltage = 13.9),
            dataId = 0x18,
            nowMs = 6_100L,
        )
        // iSS stop #1: stationary, 0 RPM, key-on battery 12.6V for 10s, then restart
        repeat(10) { idx ->
            acc.onTelemetry(
                JupiterTelemetryState(speedKph = 0, engineRpm = 0, batteryVoltage = 12.6),
                dataId = 0x10,
                nowMs = 10_000L + idx * 1_000L,
            )
        }
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 12, engineRpm = 2800, batteryVoltage = 13.8),
            dataId = 0x10,
            nowMs = 20_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(engineTempRaw = 122, engineTempC = 82, batteryVoltage = 13.8),
            dataId = 0x18,
            nowMs = 20_100L,
        )
        // Hardware issCount stays 0
        acc.onTelemetry(
            JupiterTelemetryState(issCount = 0, issDurationRaw = 0, instantFuelEconomyKmpl = 46),
            dataId = 0x19,
            nowMs = 20_200L,
        )
        // Trailing key-off stop at 7.0V decay: must NOT count as iSS stop
        repeat(4) { idx ->
            acc.onTelemetry(
                JupiterTelemetryState(speedKph = 0, engineRpm = 0, batteryVoltage = 7.0),
                dataId = 0x10,
                nowMs = 25_000L + idx * 1_000L,
            )
        }

        val record = acc.buildRecord(fullToFullKmpl = 48.0, fuelPricePerLiter = 111.68)
        assertEquals(1, record.issStopCountDelta)
        assertEquals(10, record.issDurationDelta)
        assertEquals(95, record.startEngineTempC)
        assertEquals(82, record.minEngineTempC)
        assertEquals(95, record.maxEngineTempC)
    }

    @Test
    fun `active ride counts 0x11 issActive transitions when hardware issCount stays zero`() {
        val acc = ActiveRideAccumulator("TVSNT0FHB1790", "AA:BB:CC:DD:EE:FF", startTimeMs = 1_000L)
        acc.onTelemetry(JupiterTelemetryState(speedKph = 20, engineRpm = 3200, batteryVoltage = 13.8), dataId = 0x10, nowMs = 2_000L)
        acc.onTelemetry(JupiterTelemetryState(issActive = true, batteryVoltage = 12.7), dataId = 0x11, nowMs = 3_000L)
        acc.onTelemetry(JupiterTelemetryState(issActive = false, batteryVoltage = 13.9), dataId = 0x11, nowMs = 9_000L)
        acc.onTelemetry(JupiterTelemetryState(issCount = 0, issDurationRaw = 0), dataId = 0x19, nowMs = 9_100L)

        val record = acc.buildRecord(fullToFullKmpl = 48.0, fuelPricePerLiter = 111.68)
        assertEquals(1, record.issStopCountDelta)
        assertEquals(6, record.issDurationDelta)
    }

    @Test
    fun `active ride ignores zero odometer, key-off voltage decay, ignitionOn false, and impossible odo jumps`() {
        val acc = ActiveRideAccumulator("TVSNT0FHB1790", "AA:BB:CC:DD:EE:FF", startTimeMs = 1_000L)
        // Initial unpopulated 0.0 km odometer frame must NOT set startOdoKm = 0.0
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 0, odometerKm = 0.0, tripFKm = -1.0, batteryVoltage = 12.6, ignitionOn = true),
            dataId = 0x10,
            nowMs = 1_500L,
        )
        // Real riding frames: 8977.0 -> 8978.4 km
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 38, engineRpm = 4200, odometerKm = 8977.0, batteryVoltage = 13.9, ignitionOn = true),
            dataId = 0x10,
            nowMs = 2_000L,
        )
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 44, engineRpm = 4700, odometerKm = 8978.4, batteryVoltage = 14.0, ignitionOn = true),
            dataId = 0x10,
            nowMs = 120_000L,
        )
        // Corrupted jump +500 km in one frame -> ignored
        acc.onTelemetry(
            JupiterTelemetryState(speedKph = 44, engineRpm = 4700, odometerKm = 9478.4, batteryVoltage = 14.0, ignitionOn = true),
            dataId = 0x10,
            nowMs = 121_000L,
        )
        // Trailing ignitionOn == false 0x19 decay -> ignored
        acc.onTelemetry(
            JupiterTelemetryState(instantFuelEconomyKmpl = 99, averageFuelEconomyKmpl = 99, batteryVoltage = 7.4, ignitionOn = false),
            dataId = 0x19,
            nowMs = 122_000L,
        )

        val record = acc.buildRecord(fullToFullKmpl = 50.0, fuelPricePerLiter = 105.0)
        assertEquals(8977.0, record.startOdoKm!!, 0.01)
        assertEquals(8978.4, record.endOdoKm!!, 0.01)
        assertEquals(1.4, record.distanceKm, 0.05)
    }

    @Test
    fun `RefuelJumpDetector ignores false fuel bar jumps while key is off`() {
        val detector = RefuelJumpDetector()
        assertNull(detector.observe(fuelBars = 2, speedKph = 0, isKeyOff = false))
        // Ignition switched off and sensor decays / resets -> must not emit false refuel jump
        assertNull(detector.observe(fuelBars = 5, speedKph = 0, isKeyOff = true))
        assertNull(detector.observe(fuelBars = 5, speedKph = 0, isKeyOff = true))
        // Ignition turns back on with legitimate full-tank bars -> emits once confirmed across 3 samples
        assertNull(detector.observe(fuelBars = 5, speedKph = 0, isKeyOff = false))
        assertNull(detector.observe(fuelBars = 5, speedKph = 0, isKeyOff = false))
        assertEquals(2 to 5, detector.observe(fuelBars = 5, speedKph = 0, isKeyOff = false))
    }
}
