package dev.jupiter.xonnect.data

import dev.jupiter.xonnect.ble.ScooterButtonMode
import dev.jupiter.xonnect.state.BridgeSettings
import dev.jupiter.xonnect.voice.VoiceAssistantTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelioSyncManagerTest {

    @Test
    fun `parses Fuelio multi-section CSV with vehicle header, log rows, and receipt hint`() {
        val csv = """
            "## Vehicle"
            "Name","Description","DistUnit","FuelUnit","ConsumptionUnit","ImportCSVDateFormat"
            "Jupiter 125","TVS Jupiter","0","0","0","yyyy-MM-dd"
            "## Log"
            "Data","Odo (km)","Fuel (litres)","Full","Price (optional)","l/100km (optional)","latitude (optional)","longitude (optional)","City (optional)","Notes (optional)","Missed","TankNumber","FuelType","VolumePrice","StationID","ExcludeDistance","UniqueId","Receipt"
            "2026-11-10 08:30","8400.0","4.200","1","469.06","2.1","12.97","77.59","Bengaluru","Shell Indiranagar","0","1","Petrol","111.68","0","0","uid-101","receipt_20261110.jpg"
            "2026-11-20 19:15","8580.0","3.600","0","402.05","0.0","0","0","Bengaluru","Top-up","0","1","Petrol","111.68","0","0","uid-102",""
        """.trimIndent()

        val entries = FuelioSyncManager.parseFuelioCsv(csv, defaultPricePerLiter = 111.68)
        assertEquals(2, entries.size)

        val first = entries[0]
        assertEquals(8400.0, first.odometerKm, 0.01)
        assertEquals(4.2, first.liters, 0.001)
        assertTrue(first.isFullTank)
        assertEquals(469.06, first.totalCost, 0.01)
        assertEquals(111.68, first.pricePerLiter, 0.01)
        assertEquals("Bengaluru", first.city)
        assertEquals("Shell Indiranagar", first.notes)
        assertEquals("uid-101", first.externalId)
        assertEquals(listOf("receipt_20261110.jpg"), first.photoPaths)
        assertEquals("fuelio", first.source)

        val second = entries[1]
        assertFalse(second.isFullTank)
        assertEquals(8580.0, second.odometerKm, 0.01)
    }

    @Test
    fun `round-trips Fuelio CSV export back through parser`() {
        val sample = listOf(
            FuelFillEntry(
                id = 12L,
                timestampMs = 1_764_240_000_000L,
                odometerKm = 8650.5,
                liters = 3.8,
                pricePerLiter = 111.68,
                totalCost = 424.38,
                isFullTank = true,
                notes = "IOCL HSR",
                city = "Bengaluru",
                photoPaths = listOf("/data/user/0/dev.jupiter.xonnect/files/synced_photos/pump.jpg"),
                externalId = "jup-12",
            )
        )
        val sb = StringBuilder()
        FuelioSyncManager.writeFuelioCsv(sb, sample)
        val reparsed = FuelioSyncManager.parseFuelioCsv(sb.toString(), defaultPricePerLiter = 111.68)
        assertEquals(1, reparsed.size)
        assertEquals(8650.5, reparsed[0].odometerKm, 0.1)
        assertEquals(3.8, reparsed[0].liters, 0.01)
        assertEquals(424.38, reparsed[0].totalCost, 0.05)
        assertEquals("IOCL HSR", reparsed[0].notes)
        assertEquals(listOf("pump.jpg"), reparsed[0].photoPaths)
    }

    @Test
    fun `parses legacy raw telemetry CSV while filtering key-off 7V frames`() {
        val header = "timestamp_ms,speed_kph,rpm,odo_km,tripf_km,fuel_bars,dte_km,afe_kmpl,ife_kmpl,battery_v,throttle_pct,engine_load,inj_time_us,engine_temp_c,engine_temp_raw,intake_temp_c,intake_temp_raw,mil_on,mil_blink,isg_blink,iss_count,capture_ss"
        val sb = StringBuilder().appendLine(header)
        val t0 = 1_795_789_000_000L
        // 5 key-off 7.0V rows (should be ignored)
        repeat(5) { idx ->
            sb.appendLine("${t0 + idx * 500},0,0,8696.2,136.5,3,98,51,0,7.0,0.0,0,0,84,124,38,78,false,0,0,0,0")
        }
        // 12 live riding rows spanning 11 seconds (8696.2 -> 8697.4 km)
        repeat(12) { idx ->
            val odo = 8696.2 + (idx * 0.1)
            val spd = 28 + idx
            val rpm = 3600 + idx * 100
            sb.appendLine("${t0 + 5_000L + idx * 1000L},$spd,$rpm,$odo,136.5,3,98,51,49,14.1,12.5,24,1420,86,126,38,78,false,0,0,1,0")
        }
        val rec = FuelioSyncManager.parseRawTelemetryCsv(
            csvText = sb.toString(),
            csvPath = "/sdcard/ride_test.csv",
            scooterName = "TVSHD0FHB1790",
            scooterAddress = "4B:26:F7:2D:A3:5C",
            fullToFullKmpl = 48.0,
            fuelPricePerLiter = 111.68,
        )
        org.junit.Assert.assertNotNull(rec)
        assertEquals(8696.2, rec!!.startOdoKm!!, 0.05)
        assertEquals(8697.3, rec.endOdoKm!!, 0.05)
        assertEquals(1.1, rec.distanceKm, 0.15)
        assertEquals(11L, rec.durationSec)
        assertEquals(39, rec.maxSpeedKph)
        assertEquals(51.0, rec.avgAfeKmpl!!, 0.01)
        assertEquals(49.0, rec.avgIfeKmpl!!, 0.01)
        assertEquals(49.0, rec.fuelEfficiencyKmplUsed, 0.01)
    }

    @Test
    fun `parses combined ZIP exported rides CSV summary`() {
        val sb = StringBuilder()
        sb.appendLine("# RIDES (1)")
        sb.appendLine("id,title,start_ms,duration_s,distance_km,max_speed_kph,max_rpm,max_throttle_pct,avg_throttle_pct,max_engine_load,start_eng_temp_c,avg_eng_temp_c,max_eng_temp_c,max_eng_raw,min_intake_c,avg_intake_c,max_intake_c,max_intake_raw,min_map,max_map,baro,max_inj_us,avg_inj_us,accum_inj_delta,min_batt_v,max_batt_v,est_fuel_l,est_cost_inr,cost_per_km_inr,kmpl_used,engine_condition,mil_codes,isg_codes,iss_stops,samples,photos")
        sb.appendLine("5,Evening Commute,1795789000000,420,8.40,54,5800,32.5,11.2,45,78,86.4,92,132,32,35.0,39,79,31,82,101,2100,1150,412,13.6,14.2,0.18,19.54,2.33,48.0,No engine or sensor alerts,,,2,380,snap.png")
        val rides = FuelioSyncManager.parseExportedRidesCsv(
            csvText = sb.toString(),
            scooterName = "TVSHD0FHB1790",
            scooterAddress = "4B:26:F7:2D:A3:5C",
            copiedPhotosByName = mapOf("snap.png" to "/data/user/0/dev.jupiter.xonnect/files/synced_photos/snap.png"),
        )
        assertEquals(1, rides.size)
        assertEquals("Evening Commute", rides[0].title)
        assertEquals(8.40, rides[0].distanceKm, 0.01)
        assertEquals(listOf("/data/user/0/dev.jupiter.xonnect/files/synced_photos/snap.png"), rides[0].photoPaths)
    }

    @Test
    fun `raw telemetry CSV filters ignition_on false and deduplicates sub-second bursts`() {
        val header = "timestamp_ms,speed_kph,rpm,odo_km,tripf_km,fuel_bars,dte_km,afe_kmpl,ife_kmpl,battery_v,throttle_pct,engine_load,inj_time_us,engine_temp_c,engine_temp_raw,intake_temp_c,intake_temp_raw,mil_on,mil_blink,isg_blink,iss_count,iss_active,iss_dur_raw,ignition_on,capture_ss"
        val sb = StringBuilder().appendLine(header)
        val t0 = 1_795_800_000_000L
        // Ignition off row with normal resting voltage -> ignored
        sb.appendLine("$t0,0,0,8970.0,12.0,3,90,50,0,12.3,0.0,0,0,40,80,32,72,false,0,0,0,false,0,false,0")
        // 10 1 Hz rows (plus a sub-second 250ms burst that must be deduplicated when data_id column is absent)
        repeat(10) { idx ->
            val ts = t0 + 1_000L + idx * 1_000L
            val odo = 8970.0 + idx * 0.1
            val issCnt = if (idx == 9) 1 else 0
            val issActive = idx == 9
            val issDur = if (idx == 9) 4 else 0
            sb.appendLine("$ts,${35 + idx},${4100 + idx * 60},$odo,${12.0 + idx * 0.1},3,90,50,52,14.0,24.0,30,1300,${85 + idx},${125 + idx},36,76,false,0,0,$issCnt,$issActive,$issDur,true,0")
            if (idx < 3) {
                // Burst 250ms later -> deduplicated (< 850ms)
                sb.appendLine("${ts + 250},${35 + idx},${4100 + idx * 60},$odo,${12.0 + idx * 0.1},3,90,50,52,14.0,24.0,30,1300,${85 + idx},${125 + idx},36,76,false,0,0,$issCnt,$issActive,$issDur,true,0")
            }
        }

        val rec = FuelioSyncManager.parseRawTelemetryCsv(
            csvText = sb.toString(),
            csvPath = "/sdcard/ride_v2.csv",
            scooterName = "TVSNT0FHB1790",
            scooterAddress = "4B:26:F7:2D:A3:5C",
            fullToFullKmpl = 50.0,
            fuelPricePerLiter = 105.0,
        )
        org.junit.Assert.assertNotNull(rec)
        // 10 rows replayed across 4 sub-packets each = 40 (3 sub-250ms bursts and ignition_on=false row excluded)
        assertEquals(40, rec!!.sampleCount)
        assertEquals(8970.0, rec.startOdoKm!!, 0.01)
        assertEquals(8970.9, rec.endOdoKm!!, 0.01)
        assertEquals(0.9, rec.distanceKm, 0.05)
        assertEquals(1, rec.issStopCountDelta)
        assertEquals(4, rec.issDurationDelta)
        assertEquals(94, rec.maxEngineTempC)
    }

    @Test
    fun `round-trips jupiter_settings JSON backup while preserving existing values on blank fields`() {
        val original = BridgeSettings(
            savedAddress = "4B:26:F7:2D:A3:5C",
            savedName = "TVSHD0FHB1790",
            riderName = "Kavan",
            fuelPricePerLiter = 111.68,
            lastServiceOdoKm = 8500.0,
            serviceIntervalKm = 3000,
            nextServiceDate = "2027-03-15",
            insuranceExpiry = "2027-10-01",
            pucExpiry = "2027-04-01",
            brightnessLevel = 5,
            overspeedLimitKph = 85,
            scooterButtonMode = ScooterButtonMode.VOICE_PLUS_MUSIC,
            voiceAssistantTarget = VoiceAssistantTarget.GEMINI_APP,
        )
        val json = FuelioSyncManager.buildSettingsBackupJson(original)

        val restoredIntoFresh = FuelioSyncManager.mergeSettingsFromBackupJson(BridgeSettings(), json)
        assertEquals("4B:26:F7:2D:A3:5C", restoredIntoFresh.savedAddress)
        assertEquals("TVSHD0FHB1790", restoredIntoFresh.savedName)
        assertEquals("Kavan", restoredIntoFresh.riderName)
        assertEquals(111.68, restoredIntoFresh.fuelPricePerLiter, 0.001)
        assertEquals(8500.0, restoredIntoFresh.lastServiceOdoKm!!, 0.01)
        assertEquals(3000, restoredIntoFresh.serviceIntervalKm)
        assertEquals("2027-03-15", restoredIntoFresh.nextServiceDate)
        assertEquals("2027-10-01", restoredIntoFresh.insuranceExpiry)
        assertEquals("2027-04-01", restoredIntoFresh.pucExpiry)
        assertEquals(5, restoredIntoFresh.brightnessLevel)
        assertEquals(85, restoredIntoFresh.overspeedLimitKph)
        assertEquals(ScooterButtonMode.VOICE_PLUS_MUSIC, restoredIntoFresh.scooterButtonMode)
        assertEquals(VoiceAssistantTarget.GEMINI_APP, restoredIntoFresh.voiceAssistantTarget)

        // Blank fields inside backup JSON must not erase an already-configured local pairing or expiry
        val partialBackup = """{"savedAddress":"","savedName":"","nextServiceDate":""}"""
        val mergedPreserving = FuelioSyncManager.mergeSettingsFromBackupJson(original, partialBackup)
        assertEquals("4B:26:F7:2D:A3:5C", mergedPreserving.savedAddress)
        assertEquals("TVSHD0FHB1790", mergedPreserving.savedName)
        assertEquals("2027-03-15", mergedPreserving.nextServiceDate)
    }

    @Test
    fun `imports CSV named car-1 when internal Vehicle section says Jupiter 125`() {
        val csv = """
            "## Vehicle"
            "Name","Description","DistUnit","FuelUnit","ConsumptionUnit","ImportCSVDateFormat"
            "Jupiter 125","Daily Scooter","0","0","0","yyyy-MM-dd"
            "## Log"
            "Data","Odo (km)","Fuel (litres)","Full","Price (optional)","l/100km (optional)","latitude (optional)","longitude (optional)","City (optional)","Notes (optional)","Missed","TankNumber","FuelType","VolumePrice","StationID","ExcludeDistance","UniqueId","Receipt"
            "2026-12-01 09:00","8900.0","4.100","1","457.89","2.0","0","0","Bengaluru","Shell","0","1","Petrol","111.68","0","0","jup-1",""
        """.trimIndent()

        val res = FuelioSyncManager.parseFuelioCsvFiltered(
            csvText = csv,
            defaultPricePerLiter = 111.68,
            fileNameHint = "car-1-sync.csv",
            requireJupiterVehicle = true,
        )
        assertTrue(res.matchedJupiterVehicle)
        assertTrue(res.hasFuelLogData)
        assertEquals(1, res.entries.size)
        assertEquals(8900.0, res.entries[0].odometerKm, 0.01)
    }

    @Test
    fun `skips other vehicles like Car 1 or Honda City that do not mention Jupiter`() {
        val csv = """
            "## Vehicle"
            "Name","Description","DistUnit","FuelUnit","ConsumptionUnit","ImportCSVDateFormat"
            "Car 1","Honda City Petrol","0","0","0","yyyy-MM-dd"
            "## Log"
            "Data","Odo (km)","Fuel (litres)","Full","Price (optional)","l/100km (optional)","latitude (optional)","longitude (optional)","City (optional)","Notes (optional)","Missed","TankNumber","FuelType","VolumePrice","StationID","ExcludeDistance","UniqueId","Receipt"
            "2026-12-01 18:00","42100.0","31.500","1","3250.00","6.5","0","0","Bengaluru","Car fill","0","1","Petrol","103.17","0","0","car-99",""
        """.trimIndent()

        val res = FuelioSyncManager.parseFuelioCsvFiltered(
            csvText = csv,
            defaultPricePerLiter = 111.68,
            fileNameHint = "vehicle-2-sync.csv",
            requireJupiterVehicle = true,
        )
        assertFalse(res.matchedJupiterVehicle)
        assertTrue(res.hasFuelLogData)
        assertTrue(res.entries.isEmpty())
        assertEquals("Car 1 / Honda City Petrol", res.detectedVehicleLabel)
    }

    @Test
    fun `matches Jupiter when mentioned in description or filename and filters multi-vehicle sections`() {
        val combinedCsv = """
            "## Vehicle"
            "Name","Description","DistUnit","FuelUnit","ConsumptionUnit","ImportCSVDateFormat"
            "Car 2","Family SUV","0","0","0","yyyy-MM-dd"
            "## Log"
            "Data","Odo (km)","Fuel (litres)","Full","Price (optional)"
            "2026-12-02 10:00","55000.0","40.0","1","4100.0"
            "## Vehicle"
            "Name","Description","DistUnit","FuelUnit","ConsumptionUnit","ImportCSVDateFormat"
            "Scooter","TVS Jupiter 125","0","0","0","yyyy-MM-dd"
            "## Log"
            "Data","Odo (km)","Fuel (litres)","Full","Price (optional)"
            "2026-12-03 11:00","9010.0","3.5","1","390.88"
        """.trimIndent()

        val res = FuelioSyncManager.parseFuelioCsvFiltered(
            csvText = combinedCsv,
            defaultPricePerLiter = 111.68,
            fileNameHint = "backup.csv",
            requireJupiterVehicle = true,
        )
        assertTrue(res.matchedJupiterVehicle)
        assertEquals(1, res.entries.size)
        assertEquals(9010.0, res.entries[0].odometerKm, 0.01)

        // Plain CSV without ## Vehicle still matches if filename contains Jupiter
        val plainNamedCsv = """
            "Data","Odo (km)","Fuel (litres)","Full","Price (optional)"
            "2026-12-04 08:15","9040.0","2.9","1","323.87"
        """.trimIndent()
        val matchedByName = FuelioSyncManager.parseFuelioCsvFiltered(
            csvText = plainNamedCsv,
            defaultPricePerLiter = 111.68,
            fileNameHint = "Jupiter_125_logs.csv",
            requireJupiterVehicle = true,
        )
        assertTrue(matchedByName.matchedJupiterVehicle)
        assertEquals(1, matchedByName.entries.size)
    }

    @Test
    fun `FuelioSyncReport summaryLine clearly states skipped non-Jupiter CSVs`() {
        val skippedOnly = FuelioSyncReport(
            csvFilesParsed = 0,
            rowsFound = 0,
            inserted = 0,
            updated = 0,
            photosCopied = 0,
            photosMatched = 0,
            skippedOtherCsvs = 2,
        )
        assertTrue(skippedOnly.summaryLine().contains("No Jupiter CSV matched"))
        assertTrue(skippedOnly.summaryLine().contains("2"))

        val mixed = FuelioSyncReport(
            csvFilesParsed = 1,
            rowsFound = 8,
            inserted = 8,
            updated = 0,
            photosCopied = 3,
            photosMatched = 3,
            skippedOtherCsvs = 1,
        )
        assertTrue(mixed.summaryLine().contains("Synced 1 CSV"))
        assertTrue(mixed.summaryLine().contains("skipped 1 non-Jupiter"))
        assertTrue(mixed.summaryLine().contains("3 photos"))

        val logsOnly = FuelioSyncReport(
            csvFilesParsed = 1,
            rowsFound = 12,
            inserted = 12,
            updated = 0,
            photosCopied = 0,
            photosMatched = 0,
        )
        assertFalse(logsOnly.summaryLine().contains("photos"))
    }
}
