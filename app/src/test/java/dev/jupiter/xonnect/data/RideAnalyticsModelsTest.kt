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
        assertEquals(90, record.bestIfeKmpl)
        assertEquals(42.0, record.fuelEfficiencyKmplUsed, 0.01)
        // 21 km / 42.0 km/L = 0.5 L -> Rs 50.0
        assertEquals(0.5, record.estimatedFuelLiters, 0.001)
        assertEquals(50.0, record.estimatedCostInr, 0.01)
        assertEquals(50.0 / 21.0, record.costPerKmInr!!, 0.001)
    }
}
