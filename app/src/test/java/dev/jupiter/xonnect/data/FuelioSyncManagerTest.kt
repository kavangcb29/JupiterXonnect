package dev.jupiter.xonnect.data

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
}
