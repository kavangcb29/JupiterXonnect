package dev.jupiter.xonnect.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.jupiter.xonnect.bridges.RideSnapshotExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RideDatabaseAndFileProviderAndroidTest {

    private fun appContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun rideDatabase_returnsMoreThan200Rides_andCreatesCsvPathIndex() {
        val ctx = appContext()
        val testDbName = "test_rides_limit_${System.currentTimeMillis()}.db"
        val db = RideDatabaseHelper(ctx, dbName = testDbName)
        try {
            val baseTime = 1_795_000_000_000L
            for (idx in 1..250) {
                val r = RideRecord(
                    title = "Ride #$idx",
                    scooterName = "TVSNT0FHB1790",
                    scooterAddress = "4B:26:F7:2D:A3:5C",
                    startTimeMs = baseTime + idx * 60_000L,
                    endTimeMs = baseTime + idx * 60_000L + 30_000L,
                    durationSec = 30L,
                    startOdoKm = 8500.0 + idx,
                    endOdoKm = 8500.5 + idx,
                    distanceKm = 0.5,
                    avgSpeedKph = 32.0,
                    maxSpeedKph = 50,
                    avgRpm = 4200,
                    maxRpm = 5600,
                    maxThrottlePct = 60.0,
                    avgThrottlePct = 24.0,
                    fuelEfficiencyKmplUsed = 50.0,
                    estimatedFuelLiters = 0.01,
                    estimatedCostInr = 1.05,
                    sampleCount = 30,
                    csvLogPath = "/logs/test_ride_$idx.csv",
                )
                assertTrue(db.upsertRide(r) > 0L)
            }

            // P0 fix verification: default listRides() must NOT truncate at 200.
            val all = db.listRides()
            assertEquals(250, all.size)

            // Dedup lookup helper must index all 250 CSV paths & start timestamps.
            val (indexedPaths, indexedStarts) = db.listCsvPathsAndStartTimes()
            assertEquals(250, indexedPaths.size)
            assertEquals(250, indexedStarts.size)
            assertTrue(indexedPaths.contains("/logs/test_ride_250.csv"))

            // Verify idx_rides_csv_path SQLite index exists.
            val hasIndex = db.readableDatabase.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='index' AND name='idx_rides_csv_path'",
                null,
            ).use { c -> c.moveToFirst() }
            assertTrue(hasIndex)
        } finally {
            db.close()
            ctx.deleteDatabase(testDbName)
        }
    }

    @Test
    fun rideDatabase_upgradesFromVersion4To5WithCsvIndex() {
        val ctx = appContext()
        val testDbName = "test_upgrade_v4_${System.currentTimeMillis()}.db"
        try {
            val dbFile = ctx.getDatabasePath(testDbName)
            dbFile.parentFile?.mkdirs()
            val v4 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
            v4.execSQL(
                "CREATE TABLE rides (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, scooter_name TEXT NOT NULL, scooter_address TEXT NOT NULL, starred INTEGER NOT NULL DEFAULT 0, start_time_ms INTEGER NOT NULL, end_time_ms INTEGER NOT NULL, duration_sec INTEGER NOT NULL, start_odo_km REAL, end_odo_km REAL, distance_km REAL NOT NULL, avg_speed_kph REAL NOT NULL, max_speed_kph INTEGER NOT NULL, avg_rpm INTEGER NOT NULL, max_rpm INTEGER NOT NULL, max_throttle_pct REAL NOT NULL, avg_throttle_pct REAL NOT NULL, max_engine_load INTEGER, avg_engine_load REAL, start_engine_temp_c INTEGER, min_engine_temp_c INTEGER, avg_engine_temp_c REAL, max_engine_temp_c INTEGER, max_engine_temp_raw INTEGER, min_intake_temp_c INTEGER, avg_intake_temp_c REAL, max_intake_temp_c INTEGER, max_intake_temp_raw INTEGER, min_map_raw INTEGER, max_map_raw INTEGER, baro_raw INTEGER, max_inj_time_us INTEGER, avg_inj_time_us INTEGER, accum_inj_delta INTEGER, max_inj_volume INTEGER, min_battery_v REAL, max_battery_v REAL, avg_battery_v REAL, start_fuel_bars INTEGER, end_fuel_bars INTEGER, start_dte_km INTEGER, end_dte_km INTEGER, avg_afe_kmpl REAL, avg_ife_kmpl REAL, best_ife_kmpl INTEGER, iss_stop_delta INTEGER NOT NULL DEFAULT 0, iss_duration_delta INTEGER NOT NULL DEFAULT 0, eco_frames INTEGER NOT NULL DEFAULT 0, power_frames INTEGER NOT NULL DEFAULT 0, engine_severity TEXT NOT NULL, engine_headline TEXT NOT NULL, engine_details TEXT NOT NULL, mil_on_any INTEGER NOT NULL DEFAULT 0, mil_blink_codes TEXT NOT NULL DEFAULT '', isg_blink_codes TEXT NOT NULL DEFAULT '', fuel_sensor_fault INTEGER NOT NULL DEFAULT 0, service_due INTEGER NOT NULL DEFAULT 0, fuel_price_per_liter REAL NOT NULL, fuel_kmpl_used REAL NOT NULL, estimated_fuel_liters REAL NOT NULL, estimated_cost_inr REAL NOT NULL, cost_per_km_inr REAL, sample_count INTEGER NOT NULL DEFAULT 0, csv_log_path TEXT NOT NULL DEFAULT '', photo_paths TEXT NOT NULL DEFAULT '')",
            )
            v4.execSQL("CREATE TABLE fuel_logs (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp_ms INTEGER NOT NULL, odometer_km REAL NOT NULL, liters REAL NOT NULL, price_per_liter REAL NOT NULL, total_cost REAL NOT NULL, is_full_tank INTEGER NOT NULL DEFAULT 1, fuel_bars_before INTEGER, fuel_bars_after INTEGER, notes TEXT NOT NULL DEFAULT '', source TEXT NOT NULL DEFAULT 'manual', photo_paths TEXT NOT NULL DEFAULT '', latitude REAL, longitude REAL, city TEXT NOT NULL DEFAULT '', external_id TEXT NOT NULL DEFAULT '')")
            v4.version = 4
            v4.close()

            val helper = RideDatabaseHelper(ctx, dbName = testDbName)
            try {
                val hasIndex = helper.readableDatabase.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='index' AND name='idx_rides_csv_path'",
                    null,
                ).use { c -> c.moveToFirst() }
                assertTrue(hasIndex)
                assertEquals(5, helper.readableDatabase.version)
            } finally {
                helper.close()
            }
        } finally {
            ctx.deleteDatabase(testDbName)
        }
    }

    @Test
    fun fileProvider_servesSyncedPhotos_andRideSummaryCardPngExportsCleanly() {
        val ctx = appContext()
        val photoDir = File(ctx.filesDir, "synced_photos").apply { mkdirs() }
        val tmpPhoto = File(photoDir, ".android_test_receipt_${System.currentTimeMillis()}.jpg")
        var cardFile: File? = null
        try {
            val payload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            tmpPhoto.writeBytes(payload)

            val photoUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", tmpPhoto)
            assertNotNull(photoUri)
            val readBack = ctx.contentResolver.openInputStream(photoUri)?.use { it.readBytes() }
            assertNotNull(readBack)
            assertEquals(payload.size, readBack!!.size)

            val syntheticRide = RideRecord(
                id = 999_999L,
                title = "Instrumentation Check",
                scooterName = "TVSNT0FHB1790",
                scooterAddress = "4B:26:F7:2D:A3:5C",
                startTimeMs = System.currentTimeMillis() - 600_000L,
                endTimeMs = System.currentTimeMillis(),
                durationSec = 600L,
                distanceKm = 5.4,
                avgSpeedKph = 32.4,
                maxSpeedKph = 58,
                avgRpm = 4200,
                maxRpm = 6100,
                maxThrottlePct = 71.5,
                avgThrottlePct = 23.0,
                avgIfeKmpl = 53.2,
                avgAfeKmpl = 51.0,
                fuelEfficiencyKmplUsed = 53.2,
                estimatedFuelLiters = 0.10,
                estimatedCostInr = 10.50,
            )
            val card = RideSnapshotExporter.saveRideSummaryCard(ctx, syntheticRide)
            assertNotNull(card)
            cardFile = card!!.first
            assertTrue(cardFile.exists() && cardFile.length() > 1_000L)
            ctx.contentResolver.openInputStream(card.second)?.use { input ->
                assertTrue(input.read() >= 0)
            }
        } finally {
            tmpPhoto.delete()
            cardFile?.delete()
        }
    }
}
