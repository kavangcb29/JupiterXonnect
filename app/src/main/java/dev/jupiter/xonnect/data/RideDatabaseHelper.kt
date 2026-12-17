package dev.jupiter.xonnect.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.core.content.FileProvider
import dev.jupiter.xonnect.state.RideStateStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Local-only SQLite persistence for every ride's full ECU/cost/throttle/temperature summary,
 * full-to-full fuel fill-ups, synced Fuelio entries, and attached photo paths (`jupiter_xonnect.db`).
 *
 * Zero cloud lock-in. Feature design inspired by `aiyu-ayaan/RideLink`
 * (written cleanly from scratch for JupiterXonnect).
 */
class RideDatabaseHelper(
    context: Context,
    dbName: String = DB_NAME,
) : SQLiteOpenHelper(
    context.applicationContext,
    dbName,
    null,
    DB_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_RIDES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                scooter_name TEXT NOT NULL,
                scooter_address TEXT NOT NULL,
                starred INTEGER NOT NULL DEFAULT 0,
                start_time_ms INTEGER NOT NULL,
                end_time_ms INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL,
                start_odo_km REAL,
                end_odo_km REAL,
                distance_km REAL NOT NULL,
                avg_speed_kph REAL NOT NULL,
                max_speed_kph INTEGER NOT NULL,
                avg_rpm INTEGER NOT NULL,
                max_rpm INTEGER NOT NULL,
                max_throttle_pct REAL NOT NULL,
                avg_throttle_pct REAL NOT NULL,
                max_engine_load INTEGER,
                avg_engine_load REAL,
                start_engine_temp_c INTEGER,
                min_engine_temp_c INTEGER,
                avg_engine_temp_c REAL,
                max_engine_temp_c INTEGER,
                max_engine_temp_raw INTEGER,
                min_intake_temp_c INTEGER,
                avg_intake_temp_c REAL,
                max_intake_temp_c INTEGER,
                max_intake_temp_raw INTEGER,
                min_map_raw INTEGER,
                max_map_raw INTEGER,
                baro_raw INTEGER,
                max_inj_time_us INTEGER,
                avg_inj_time_us INTEGER,
                accum_inj_delta INTEGER,
                max_inj_volume INTEGER,
                min_battery_v REAL,
                max_battery_v REAL,
                avg_battery_v REAL,
                start_fuel_bars INTEGER,
                end_fuel_bars INTEGER,
                start_dte_km INTEGER,
                end_dte_km INTEGER,
                avg_afe_kmpl REAL,
                avg_ife_kmpl REAL,
                best_ife_kmpl INTEGER,
                iss_stop_delta INTEGER NOT NULL DEFAULT 0,
                iss_duration_delta INTEGER NOT NULL DEFAULT 0,
                eco_frames INTEGER NOT NULL DEFAULT 0,
                power_frames INTEGER NOT NULL DEFAULT 0,
                engine_severity TEXT NOT NULL,
                engine_headline TEXT NOT NULL,
                engine_details TEXT NOT NULL,
                mil_on_any INTEGER NOT NULL DEFAULT 0,
                mil_blink_codes TEXT NOT NULL DEFAULT '',
                isg_blink_codes TEXT NOT NULL DEFAULT '',
                fuel_sensor_fault INTEGER NOT NULL DEFAULT 0,
                service_due INTEGER NOT NULL DEFAULT 0,
                fuel_price_per_liter REAL NOT NULL,
                fuel_kmpl_used REAL NOT NULL,
                estimated_fuel_liters REAL NOT NULL,
                estimated_cost_inr REAL NOT NULL,
                cost_per_km_inr REAL,
                sample_count INTEGER NOT NULL DEFAULT 0,
                csv_log_path TEXT NOT NULL DEFAULT '',
                photo_paths TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_rides_start ON $TABLE_RIDES(start_time_ms DESC)")
        db.execSQL("CREATE INDEX idx_rides_csv_path ON $TABLE_RIDES(csv_log_path)")

        db.execSQL(
            """
            CREATE TABLE $TABLE_FUEL (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                odometer_km REAL NOT NULL,
                liters REAL NOT NULL,
                price_per_liter REAL NOT NULL,
                total_cost REAL NOT NULL,
                is_full_tank INTEGER NOT NULL DEFAULT 1,
                fuel_bars_before INTEGER,
                fuel_bars_after INTEGER,
                notes TEXT NOT NULL DEFAULT '',
                source TEXT NOT NULL DEFAULT 'manual',
                photo_paths TEXT NOT NULL DEFAULT '',
                latitude REAL,
                longitude REAL,
                city TEXT NOT NULL DEFAULT '',
                external_id TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_fuel_ts ON $TABLE_FUEL(timestamp_ms DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE $TABLE_RIDES ADD COLUMN photo_paths TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_FUEL ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_FUEL ADD COLUMN photo_paths TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_FUEL ADD COLUMN latitude REAL") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_FUEL ADD COLUMN longitude REAL") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_FUEL ADD COLUMN city TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_FUEL ADD COLUMN external_id TEXT NOT NULL DEFAULT ''") }
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE $TABLE_RIDES ADD COLUMN avg_ife_kmpl REAL") }
        }
        if (oldVersion < 4) {
            runCatching { db.execSQL("ALTER TABLE $TABLE_RIDES ADD COLUMN min_engine_temp_c INTEGER") }
        }
        if (oldVersion < 5) {
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_rides_csv_path ON $TABLE_RIDES(csv_log_path)") }
        }
    }

    fun upsertRide(record: RideRecord): Long {
        val cv = ContentValues().apply {
            put("title", record.title)
            put("scooter_name", record.scooterName)
            put("scooter_address", record.scooterAddress)
            put("starred", if (record.starred) 1 else 0)
            put("start_time_ms", record.startTimeMs)
            put("end_time_ms", record.endTimeMs)
            put("duration_sec", record.durationSec)
            putNullableDouble("start_odo_km", record.startOdoKm)
            putNullableDouble("end_odo_km", record.endOdoKm)
            put("distance_km", record.distanceKm)
            put("avg_speed_kph", record.avgSpeedKph)
            put("max_speed_kph", record.maxSpeedKph)
            put("avg_rpm", record.avgRpm)
            put("max_rpm", record.maxRpm)
            put("max_throttle_pct", record.maxThrottlePct)
            put("avg_throttle_pct", record.avgThrottlePct)
            putNullableInt("max_engine_load", record.maxEngineLoad)
            putNullableDouble("avg_engine_load", record.avgEngineLoad)
            putNullableInt("start_engine_temp_c", record.startEngineTempC)
            putNullableInt("min_engine_temp_c", record.minEngineTempC)
            putNullableDouble("avg_engine_temp_c", record.avgEngineTempC)
            putNullableInt("max_engine_temp_c", record.maxEngineTempC)
            putNullableInt("max_engine_temp_raw", record.maxEngineTempRaw)
            putNullableInt("min_intake_temp_c", record.minIntakeTempC)
            putNullableDouble("avg_intake_temp_c", record.avgIntakeTempC)
            putNullableInt("max_intake_temp_c", record.maxIntakeTempC)
            putNullableInt("max_intake_temp_raw", record.maxIntakeTempRaw)
            putNullableInt("min_map_raw", record.minMapRaw)
            putNullableInt("max_map_raw", record.maxMapRaw)
            putNullableInt("baro_raw", record.baroRaw)
            putNullableInt("max_inj_time_us", record.maxInjTimeUs)
            putNullableInt("avg_inj_time_us", record.avgInjTimeUs)
            putNullableInt("accum_inj_delta", record.accumInjDelta)
            putNullableInt("max_inj_volume", record.maxInjVolume)
            putNullableDouble("min_battery_v", record.minBatteryV)
            putNullableDouble("max_battery_v", record.maxBatteryV)
            putNullableDouble("avg_battery_v", record.avgBatteryV)
            putNullableInt("start_fuel_bars", record.startFuelBars)
            putNullableInt("end_fuel_bars", record.endFuelBars)
            putNullableInt("start_dte_km", record.startDteKm)
            putNullableInt("end_dte_km", record.endDteKm)
            putNullableDouble("avg_afe_kmpl", record.avgAfeKmpl)
            putNullableDouble("avg_ife_kmpl", record.avgIfeKmpl)
            putNullableInt("best_ife_kmpl", record.bestIfeKmpl)
            put("iss_stop_delta", record.issStopCountDelta)
            put("iss_duration_delta", record.issDurationDelta)
            put("eco_frames", record.ecoFrames)
            put("power_frames", record.powerFrames)
            put("engine_severity", record.engineConditionSeverity.name)
            put("engine_headline", record.engineConditionHeadline)
            put("engine_details", record.engineConditionDetails)
            put("mil_on_any", if (record.milOnAny) 1 else 0)
            put("mil_blink_codes", record.milBlinkCodes)
            put("isg_blink_codes", record.isgBlinkCodes)
            put("fuel_sensor_fault", if (record.fuelSensorFaultAny) 1 else 0)
            put("service_due", if (record.serviceDueAny) 1 else 0)
            put("fuel_price_per_liter", record.fuelPricePerLiter)
            put("fuel_kmpl_used", record.fuelEfficiencyKmplUsed)
            put("estimated_fuel_liters", record.estimatedFuelLiters)
            put("estimated_cost_inr", record.estimatedCostInr)
            putNullableDouble("cost_per_km_inr", record.costPerKmInr)
            put("sample_count", record.sampleCount)
            put("csv_log_path", record.csvLogPath)
            put("photo_paths", encodePhotoList(record.photoPaths))
        }
        return if (record.id > 0L) {
            writableDatabase.update(TABLE_RIDES, cv, "id = ?", arrayOf(record.id.toString()))
            record.id
        } else {
            writableDatabase.insert(TABLE_RIDES, null, cv)
        }
    }

    @Synchronized
    fun listRides(limit: Int? = null): List<RideRecord> {
        val out = mutableListOf<RideRecord>()
        val limitClause = if (limit != null && limit > 0) " LIMIT $limit" else ""
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_RIDES ORDER BY start_time_ms DESC$limitClause",
            null,
        ).use { c ->
            while (c.moveToNext()) out += readRideCursor(c)
        }
        return out
    }

    @Synchronized
    fun listCsvPathsAndStartTimes(): Pair<Set<String>, List<Long>> {
        val paths = HashSet<String>()
        val starts = ArrayList<Long>()
        readableDatabase.rawQuery(
            "SELECT csv_log_path, start_time_ms FROM $TABLE_RIDES",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val p = c.getString(0)?.trim().orEmpty()
                if (p.isNotBlank()) paths += p
                starts += c.getLong(1)
            }
        }
        return paths to starts
    }

    @Synchronized
    fun toggleStar(rideId: Long) {
        writableDatabase.execSQL(
            "UPDATE $TABLE_RIDES SET starred = CASE WHEN starred = 1 THEN 0 ELSE 1 END WHERE id = ?",
            arrayOf(rideId),
        )
    }

    @Synchronized
    fun updateRideFuelMetrics(
        rideId: Long,
        avgIfeKmpl: Double?,
        fuelEfficiencyKmplUsed: Double,
        estimatedFuelLiters: Double,
        estimatedCostInr: Double,
        costPerKmInr: Double?,
    ) {
        val cv = ContentValues().apply {
            putNullableDouble("avg_ife_kmpl", avgIfeKmpl)
            put("fuel_kmpl_used", fuelEfficiencyKmplUsed)
            put("estimated_fuel_liters", estimatedFuelLiters)
            put("estimated_cost_inr", estimatedCostInr)
            putNullableDouble("cost_per_km_inr", costPerKmInr)
        }
        writableDatabase.update(TABLE_RIDES, cv, "id = ?", arrayOf(rideId.toString()))
    }

    @Synchronized
    fun updateRideTelemetryBackfill(
        rideId: Long,
        minEngineTempC: Int?,
        issStopCountDelta: Int,
        issDurationDelta: Int,
    ) {
        val cv = ContentValues().apply {
            putNullableInt("min_engine_temp_c", minEngineTempC)
            put("iss_stop_delta", issStopCountDelta)
            put("iss_duration_delta", issDurationDelta)
        }
        writableDatabase.update(TABLE_RIDES, cv, "id = ?", arrayOf(rideId.toString()))
    }

    @Synchronized
    fun renameRide(rideId: Long, title: String) {
        val cv = ContentValues().apply { put("title", title.trim().ifBlank { "Jupiter Ride" }) }
        writableDatabase.update(TABLE_RIDES, cv, "id = ?", arrayOf(rideId.toString()))
    }

    @Synchronized
    fun addRidePhotos(rideId: Long, newPaths: List<String>) {
        if (newPaths.isEmpty()) return
        val existing = listRides().firstOrNull { it.id == rideId }?.photoPaths.orEmpty()
        val merged = (existing + newPaths).distinct()
        val cv = ContentValues().apply { put("photo_paths", encodePhotoList(merged)) }
        writableDatabase.update(TABLE_RIDES, cv, "id = ?", arrayOf(rideId.toString()))
    }

    @Synchronized
    fun deleteRide(rideId: Long) {
        writableDatabase.delete(TABLE_RIDES, "id = ?", arrayOf(rideId.toString()))
    }

    @Synchronized
    fun insertFuelEntry(entry: FuelFillEntry): Pair<List<FuelFillEntry>, FuelSummaryStats> {
        val cv = fuelContentValues(entry)
        writableDatabase.insert(TABLE_FUEL, null, cv)
        return listFuelEntries()
    }

    @Synchronized
    fun mergeFuelEntries(entries: List<FuelFillEntry>): Triple<Int, Int, Pair<List<FuelFillEntry>, FuelSummaryStats>> {
        val workingExisting = listFuelEntries().first.toMutableList()
        var inserted = 0
        var updated = 0

        for (incoming in entries) {
            val matchIdx = workingExisting.indexOfFirst { ex ->
                (incoming.externalId.isNotBlank() && ex.externalId == incoming.externalId) ||
                    (abs(ex.odometerKm - incoming.odometerKm) <= 0.25 &&
                        abs(ex.timestampMs - incoming.timestampMs) <= 120_000L &&
                        abs(ex.liters - incoming.liters) <= 0.05) ||
                    (abs(ex.odometerKm - incoming.odometerKm) <= 0.15 &&
                        sameCalendarDay(ex.timestampMs, incoming.timestampMs))
            }
            val match = if (matchIdx >= 0) workingExisting[matchIdx] else null
            if (match == null) {
                val newId = writableDatabase.insert(TABLE_FUEL, null, fuelContentValues(incoming))
                if (newId > 0L) {
                    workingExisting += incoming.copy(id = newId)
                    inserted++
                }
            } else {
                val mergedPhotos = (match.photoPaths + incoming.photoPaths).distinct()
                val mergedNotes = match.notes.ifBlank { incoming.notes }
                val mergedCity = match.city.ifBlank { incoming.city }
                val mergedExtId = match.externalId.ifBlank { incoming.externalId }
                if (mergedPhotos != match.photoPaths ||
                    mergedNotes != match.notes ||
                    mergedCity != match.city ||
                    mergedExtId != match.externalId
                ) {
                    val cv = ContentValues().apply {
                        put("photo_paths", encodePhotoList(mergedPhotos))
                        put("notes", mergedNotes)
                        put("city", mergedCity)
                        put("external_id", mergedExtId)
                    }
                    writableDatabase.update(TABLE_FUEL, cv, "id = ?", arrayOf(match.id.toString()))
                    workingExisting[matchIdx] = match.copy(
                        photoPaths = mergedPhotos,
                        notes = mergedNotes,
                        city = mergedCity,
                        externalId = mergedExtId,
                    )
                    updated++
                }
            }
        }
        return Triple(inserted, updated, listFuelEntries())
    }

    @Synchronized
    fun addFuelPhotos(fuelId: Long, newPaths: List<String>): Pair<List<FuelFillEntry>, FuelSummaryStats> {
        if (newPaths.isEmpty()) return listFuelEntries()
        val (existingList, _) = listFuelEntries()
        val existing = existingList.firstOrNull { it.id == fuelId }?.photoPaths.orEmpty()
        val merged = (existing + newPaths).distinct()
        val cv = ContentValues().apply { put("photo_paths", encodePhotoList(merged)) }
        writableDatabase.update(TABLE_FUEL, cv, "id = ?", arrayOf(fuelId.toString()))
        return listFuelEntries()
    }

    @Synchronized
    fun listFuelEntries(): Pair<List<FuelFillEntry>, FuelSummaryStats> {
        val raw = mutableListOf<FuelFillEntry>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_FUEL ORDER BY timestamp_ms ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                raw += FuelFillEntry(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    timestampMs = c.getLong(c.getColumnIndexOrThrow("timestamp_ms")),
                    odometerKm = c.getDouble(c.getColumnIndexOrThrow("odometer_km")),
                    liters = c.getDouble(c.getColumnIndexOrThrow("liters")),
                    pricePerLiter = c.getDouble(c.getColumnIndexOrThrow("price_per_liter")),
                    totalCost = c.getDouble(c.getColumnIndexOrThrow("total_cost")),
                    isFullTank = c.getInt(c.getColumnIndexOrThrow("is_full_tank")) == 1,
                    fuelBarsBefore = c.getOptInt("fuel_bars_before"),
                    fuelBarsAfter = c.getOptInt("fuel_bars_after"),
                    notes = c.getString(c.getColumnIndexOrThrow("notes")) ?: "",
                    source = c.getOptString("source") ?: "manual",
                    photoPaths = decodePhotoList(c.getOptString("photo_paths")),
                    latitude = c.getOptDouble("latitude"),
                    longitude = c.getOptDouble("longitude"),
                    city = c.getOptString("city") ?: "",
                    externalId = c.getOptString("external_id") ?: "",
                )
            }
        }
        return FuelAnalyticsCalculator.recomputeChain(raw)
    }

    @Synchronized
    fun deleteFuelEntry(id: Long): Pair<List<FuelFillEntry>, FuelSummaryStats> {
        writableDatabase.delete(TABLE_FUEL, "id = ?", arrayOf(id.toString()))
        return listFuelEntries()
    }

    fun exportHistoryCsv(context: Context): Pair<File, Uri>? = runCatching {
        val dir = File(context.cacheDir, "snapshots").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "jupiter_rides_and_fuel_$stamp.csv")
        val rides = listRides()
        val (fuels, _) = listFuelEntries()
        file.bufferedWriter().use { w ->
            writeRidesSectionCsv(w, rides)
            w.appendLine()
            w.appendLine("# FUEL_LOGS (${fuels.size})")
            w.appendLine("id,timestamp_ms,date,odometer_km,liters,price_per_liter,total_cost,full_tank,leg_kmpl,leg_cost_per_km,source,city,photos,notes")
            val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            fuels.forEach { f ->
                val photoNames = f.photoPaths.joinToString("|") { File(it).name }
                w.appendLine(
                    "${f.id},${f.timestampMs},${df.format(Date(f.timestampMs))},${fmt1(f.odometerKm)},${fmt2(f.liters)},${fmt2(f.pricePerLiter)}," +
                        "${fmt2(f.totalCost)},${f.isFullTank},${f.computedMileageKmpl?.let(::fmt1) ?: ""}," +
                        "${f.computedCostPerKm?.let(::fmt2) ?: ""},${f.source},${f.city.replace(",", " ")},$photoNames,${f.notes.replace(",", " ")}"
                )
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        RideStateStore.log("SYS", "Exported ${rides.size} rides & ${fuels.size} fill-ups to ${file.name}")
        file to uri
    }.onFailure {
        RideStateStore.log("SYS", "CSV export failed: ${it.message}")
    }.getOrNull()

    fun writeRidesSectionCsv(w: Appendable, rides: List<RideRecord>) {
        w.appendLine("# RIDES (${rides.size})")
        w.appendLine(
            "id,title,start_ms,duration_s,distance_km,max_speed_kph,max_rpm,max_throttle_pct,avg_throttle_pct," +
                "max_engine_load,start_eng_temp_c,min_eng_temp_c,avg_eng_temp_c,max_eng_temp_c,max_eng_raw," +
                "min_intake_c,avg_intake_c,max_intake_c,max_intake_raw,min_map,max_map,baro," +
                "max_inj_us,avg_inj_us,accum_inj_delta,min_batt_v,max_batt_v,est_fuel_l,est_cost_inr," +
                "cost_per_km_inr,kmpl_used,engine_condition,mil_codes,isg_codes,iss_stops,samples,photos"
        )
        rides.forEach { r ->
            val cleanTitle = r.title.replace(",", " ")
            val cleanCond = r.engineConditionDetails.replace(",", ";")
            val photoNames = r.photoPaths.joinToString("|") { File(it).name }
            w.appendLine(
                "${r.id},$cleanTitle,${r.startTimeMs},${r.durationSec},${fmt2(r.distanceKm)}," +
                    "${r.maxSpeedKph},${r.maxRpm},${fmt1(r.maxThrottlePct)},${fmt1(r.avgThrottlePct)}," +
                    "${r.maxEngineLoad ?: ""},${r.startEngineTempC ?: ""},${r.minEngineTempC ?: ""},${r.avgEngineTempC?.let(::fmt1) ?: ""}," +
                    "${r.maxEngineTempC ?: ""},${r.maxEngineTempRaw ?: ""},${r.minIntakeTempC ?: ""}," +
                    "${r.avgIntakeTempC?.let(::fmt1) ?: ""},${r.maxIntakeTempC ?: ""},${r.maxIntakeTempRaw ?: ""}," +
                    "${r.minMapRaw ?: ""},${r.maxMapRaw ?: ""},${r.baroRaw ?: ""},${r.maxInjTimeUs ?: ""}," +
                    "${r.avgInjTimeUs ?: ""},${r.accumInjDelta ?: ""},${r.minBatteryV?.let(::fmt1) ?: ""}," +
                    "${r.maxBatteryV?.let(::fmt1) ?: ""},${fmt2(r.estimatedFuelLiters)},${fmt2(r.estimatedCostInr)}," +
                    "${r.costPerKmInr?.let(::fmt2) ?: ""},${fmt1(r.fuelEfficiencyKmplUsed)},$cleanCond," +
                    "${r.milBlinkCodes},${r.isgBlinkCodes},${r.issStopCountDelta},${r.sampleCount},$photoNames"
            )
        }
    }

    private fun fuelContentValues(entry: FuelFillEntry): ContentValues = ContentValues().apply {
        put("timestamp_ms", entry.timestampMs)
        put("odometer_km", entry.odometerKm)
        put("liters", entry.liters)
        put("price_per_liter", entry.pricePerLiter)
        put("total_cost", entry.totalCost)
        put("is_full_tank", if (entry.isFullTank) 1 else 0)
        putNullableInt("fuel_bars_before", entry.fuelBarsBefore)
        putNullableInt("fuel_bars_after", entry.fuelBarsAfter)
        put("notes", entry.notes)
        put("source", entry.source)
        put("photo_paths", encodePhotoList(entry.photoPaths))
        putNullableDouble("latitude", entry.latitude)
        putNullableDouble("longitude", entry.longitude)
        put("city", entry.city)
        put("external_id", entry.externalId)
    }

    private fun readRideCursor(c: Cursor): RideRecord {
        val sevName = c.getString(c.getColumnIndexOrThrow("engine_severity")) ?: EngineHealthSeverity.OK.name
        val sev = runCatching { EngineHealthSeverity.valueOf(sevName) }.getOrDefault(EngineHealthSeverity.OK)
        return RideRecord(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            title = c.getString(c.getColumnIndexOrThrow("title")) ?: "Ride",
            scooterName = c.getString(c.getColumnIndexOrThrow("scooter_name")) ?: "Jupiter 125",
            scooterAddress = c.getString(c.getColumnIndexOrThrow("scooter_address")) ?: "",
            starred = c.getInt(c.getColumnIndexOrThrow("starred")) == 1,
            startTimeMs = c.getLong(c.getColumnIndexOrThrow("start_time_ms")),
            endTimeMs = c.getLong(c.getColumnIndexOrThrow("end_time_ms")),
            durationSec = c.getLong(c.getColumnIndexOrThrow("duration_sec")),
            startOdoKm = c.getOptDouble("start_odo_km"),
            endOdoKm = c.getOptDouble("end_odo_km"),
            distanceKm = c.getDouble(c.getColumnIndexOrThrow("distance_km")),
            avgSpeedKph = c.getDouble(c.getColumnIndexOrThrow("avg_speed_kph")),
            maxSpeedKph = c.getInt(c.getColumnIndexOrThrow("max_speed_kph")),
            avgRpm = c.getInt(c.getColumnIndexOrThrow("avg_rpm")),
            maxRpm = c.getInt(c.getColumnIndexOrThrow("max_rpm")),
            maxThrottlePct = c.getDouble(c.getColumnIndexOrThrow("max_throttle_pct")),
            avgThrottlePct = c.getDouble(c.getColumnIndexOrThrow("avg_throttle_pct")),
            maxEngineLoad = c.getOptInt("max_engine_load"),
            avgEngineLoad = c.getOptDouble("avg_engine_load"),
            startEngineTempC = c.getOptInt("start_engine_temp_c"),
            minEngineTempC = c.getOptInt("min_engine_temp_c"),
            avgEngineTempC = c.getOptDouble("avg_engine_temp_c"),
            maxEngineTempC = c.getOptInt("max_engine_temp_c"),
            maxEngineTempRaw = c.getOptInt("max_engine_temp_raw"),
            minIntakeTempC = c.getOptInt("min_intake_temp_c"),
            avgIntakeTempC = c.getOptDouble("avg_intake_temp_c"),
            maxIntakeTempC = c.getOptInt("max_intake_temp_c"),
            maxIntakeTempRaw = c.getOptInt("max_intake_temp_raw"),
            minMapRaw = c.getOptInt("min_map_raw"),
            maxMapRaw = c.getOptInt("max_map_raw"),
            baroRaw = c.getOptInt("baro_raw"),
            maxInjTimeUs = c.getOptInt("max_inj_time_us"),
            avgInjTimeUs = c.getOptInt("avg_inj_time_us"),
            accumInjDelta = c.getOptInt("accum_inj_delta"),
            maxInjVolume = c.getOptInt("max_inj_volume"),
            minBatteryV = c.getOptDouble("min_battery_v"),
            maxBatteryV = c.getOptDouble("max_battery_v"),
            avgBatteryV = c.getOptDouble("avg_battery_v"),
            startFuelBars = c.getOptInt("start_fuel_bars"),
            endFuelBars = c.getOptInt("end_fuel_bars"),
            startDteKm = c.getOptInt("start_dte_km"),
            endDteKm = c.getOptInt("end_dte_km"),
            avgAfeKmpl = c.getOptDouble("avg_afe_kmpl"),
            avgIfeKmpl = c.getOptDouble("avg_ife_kmpl"),
            bestIfeKmpl = c.getOptInt("best_ife_kmpl"),
            issStopCountDelta = c.getInt(c.getColumnIndexOrThrow("iss_stop_delta")),
            issDurationDelta = c.getInt(c.getColumnIndexOrThrow("iss_duration_delta")),
            ecoFrames = c.getInt(c.getColumnIndexOrThrow("eco_frames")),
            powerFrames = c.getInt(c.getColumnIndexOrThrow("power_frames")),
            engineConditionSeverity = sev,
            engineConditionHeadline = c.getString(c.getColumnIndexOrThrow("engine_headline")) ?: "Healthy",
            engineConditionDetails = c.getString(c.getColumnIndexOrThrow("engine_details")) ?: "",
            milOnAny = c.getInt(c.getColumnIndexOrThrow("mil_on_any")) == 1,
            milBlinkCodes = c.getString(c.getColumnIndexOrThrow("mil_blink_codes")) ?: "",
            isgBlinkCodes = c.getString(c.getColumnIndexOrThrow("isg_blink_codes")) ?: "",
            fuelSensorFaultAny = c.getInt(c.getColumnIndexOrThrow("fuel_sensor_fault")) == 1,
            serviceDueAny = c.getInt(c.getColumnIndexOrThrow("service_due")) == 1,
            fuelPricePerLiter = c.getDouble(c.getColumnIndexOrThrow("fuel_price_per_liter")),
            fuelEfficiencyKmplUsed = c.getDouble(c.getColumnIndexOrThrow("fuel_kmpl_used")),
            estimatedFuelLiters = c.getDouble(c.getColumnIndexOrThrow("estimated_fuel_liters")),
            estimatedCostInr = c.getDouble(c.getColumnIndexOrThrow("estimated_cost_inr")),
            costPerKmInr = c.getOptDouble("cost_per_km_inr"),
            sampleCount = c.getInt(c.getColumnIndexOrThrow("sample_count")),
            csvLogPath = c.getString(c.getColumnIndexOrThrow("csv_log_path")) ?: "",
            photoPaths = decodePhotoList(c.getOptString("photo_paths")),
        )
    }

    private fun sameCalendarDay(aMs: Long, bMs: Long): Boolean {
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        return df.format(Date(aMs)) == df.format(Date(bMs))
    }

    private fun encodePhotoList(paths: List<String>): String =
        paths.map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n")

    private fun decodePhotoList(raw: String?): List<String> =
        raw?.split("\n")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()

    private fun ContentValues.putNullableDouble(key: String, value: Double?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullableInt(key: String, value: Int?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun Cursor.getOptInt(col: String): Int? {
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) null else getInt(idx)
    }

    private fun Cursor.getOptDouble(col: String): Double? {
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) null else getDouble(idx)
    }

    private fun Cursor.getOptString(col: String): String? {
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) null else getString(idx)
    }

    private fun fmt1(v: Double) = "%.1f".format(Locale.US, v)
    private fun fmt2(v: Double) = "%.2f".format(Locale.US, v)

    companion object {
        private const val DB_NAME = "jupiter_xonnect.db"
        private const val DB_VERSION = 5
        private const val TABLE_RIDES = "rides"
        private const val TABLE_FUEL = "fuel_logs"
    }
}
