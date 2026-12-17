package dev.jupiter.xonnect.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import dev.jupiter.xonnect.state.RideStateStore
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs

data class FuelioSyncReport(
    val csvFilesParsed: Int,
    val rowsFound: Int,
    val inserted: Int,
    val updated: Int,
    val photosCopied: Int,
    val photosMatched: Int,
    val ridesImported: Int = 0,
) {
    fun summaryLine(): String {
        val ridePart = if (ridesImported > 0) " • +$ridesImported rides" else ""
        return "Synced $csvFilesParsed CSV ($rowsFound rows: +$inserted new, $updated updated)$ridePart • $photosCopied photos ($photosMatched matched)"
    }
}

/**
 * Bidirectional sync engine for Fuelio CSV backups (`## Vehicle` / `## Log`), receipt/trip photos,
 * and combined JupiterXonnect trip+ECU archives.
 *
 * Works with both local phone folders (`/Fuelio`, `/Download`) and Google Drive via Android's
 * Storage Access Framework (`OpenDocument` / `OpenDocumentTree` / `CreateDocument`).
 */
object FuelioSyncManager {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    fun photoStorageDir(context: Context): File =
        File(context.filesDir, "synced_photos").apply { mkdirs() }

    fun importFromCsvUri(context: Context, csvUri: Uri): FuelioSyncReport {
        val text = context.contentResolver.openInputStream(csvUri)?.bufferedReader()?.use { it.readText() }
            ?: error("Could not open CSV file")
        val entries = parseFuelioCsv(
            csvText = text,
            defaultPricePerLiter = RideStateStore.state.value.settings.fuelPricePerLiter,
        )
        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(entries)
        val report = FuelioSyncReport(
            csvFilesParsed = 1,
            rowsFound = entries.size,
            inserted = ins,
            updated = upd,
            photosCopied = 0,
            photosMatched = 0,
        )
        RideStateStore.log("SYS", "Fuelio CSV sync: ${report.summaryLine()}")
        return report
    }

    fun importFromFolderTreeUri(context: Context, treeUri: Uri): FuelioSyncReport {
        val docs = collectTreeFiles(context, treeUri)
        val csvDocs = docs.filter { it.name.endsWith(".csv", ignoreCase = true) }
        val imageDocs = docs.filter { doc ->
            val ext = doc.name.substringAfterLast('.', "").lowercase()
            ext in IMAGE_EXTENSIONS || doc.mimeType.startsWith("image/")
        }
        val report = importUrisInternal(
            context = context,
            csvUris = csvDocs.map { it.uri },
            imageItems = imageDocs.map { it.name to it.uri },
        )
        RideStateStore.log("SYS", "Fuelio folder sync: ${report.summaryLine()}")
        return report
    }

    /**
     * Imports a user-selected batch of Fuelio CSVs and/or receipt photos (`OpenMultipleDocuments`),
     * bypassing Android Google Drive's broken `OpenDocumentTree` folder traversal.
     */
    fun importFromMultipleUris(context: Context, uris: List<Uri>): FuelioSyncReport {
        val csvUris = mutableListOf<Uri>()
        val imageItems = mutableListOf<Pair<String, Uri>>()
        for (uri in uris) {
            val name = queryDisplayName(context, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "file_${System.currentTimeMillis()}"
            val mime = context.contentResolver.getType(uri).orEmpty()
            val ext = name.substringAfterLast('.', "").lowercase()
            when {
                name.endsWith(".csv", ignoreCase = true) || mime.contains("csv", ignoreCase = true) -> csvUris += uri
                ext in IMAGE_EXTENSIONS || mime.startsWith("image/") -> imageItems += (name to uri)
            }
        }
        val report = importUrisInternal(context, csvUris, imageItems)
        RideStateStore.log("SYS", "Fuelio multi-file sync: ${report.summaryLine()}")
        return report
    }

    private fun importUrisInternal(
        context: Context,
        csvUris: List<Uri>,
        imageItems: List<Pair<String, Uri>>,
    ): FuelioSyncReport {
        val copiedPhotosByName = linkedMapOf<String, String>()
        var photosCopied = 0
        val outDir = photoStorageDir(context)
        for ((name, uri) in imageItems) {
            val safeName = name.ifBlank { "photo_${System.currentTimeMillis()}.jpg" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dest = File(outDir, safeName)
            val ok = runCatching {
                if (!dest.exists() || dest.length() == 0L) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    photosCopied++
                }
                true
            }.getOrDefault(false)
            if (ok && dest.exists()) {
                copiedPhotosByName[name.lowercase()] = dest.absolutePath
                copiedPhotosByName[safeName.lowercase()] = dest.absolutePath
            }
        }

        val defaultPrice = RideStateStore.state.value.settings.fuelPricePerLiter
        val allEntries = mutableListOf<FuelFillEntry>()
        for (csvUri in csvUris) {
            val content = runCatching {
                context.contentResolver.openInputStream(csvUri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull() ?: continue
            allEntries += parseFuelioCsv(content, defaultPrice)
        }

        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val compactDayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        var matchedPhotos = 0
        val enrichedEntries = allEntries.map { entry ->
            val dayKey = dayFmt.format(Date(entry.timestampMs))
            val compactKey = compactDayFmt.format(Date(entry.timestampMs))
            val matched = mutableListOf<String>()

            entry.photoPaths.forEach { hint ->
                copiedPhotosByName[File(hint).name.lowercase()]?.let { matched += it }
            }
            copiedPhotosByName.forEach { (nameLower, path) ->
                val matchesExtId = entry.externalId.isNotBlank() && nameLower.contains(entry.externalId.lowercase())
                val matchesDate = nameLower.contains(dayKey) || nameLower.contains(compactKey)
                if (matchesExtId || matchesDate) {
                    matched += path
                }
            }
            val finalPhotos = matched.distinct()
            if (finalPhotos.isNotEmpty()) matchedPhotos += finalPhotos.size
            entry.copy(photoPaths = finalPhotos)
        }

        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(enrichedEntries)
        return FuelioSyncReport(
            csvFilesParsed = csvUris.size,
            rowsFound = enrichedEntries.size,
            inserted = ins,
            updated = upd,
            photosCopied = photosCopied,
            photosMatched = matchedPhotos,
        )
    }

    /**
     * Scans standard local Fuelio backup directories when readable by Android scoped storage.
     */
    fun scanLocalFuelioFolderIfReadable(context: Context): FuelioSyncReport? {
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: return null
        val candidateDirs = listOf(
            File(root, "Fuelio"),
            File(root, "Fuelio/backup"),
            File(root, "Download/Fuelio"),
            File(root, "Documents/Fuelio"),
        )
        val csvFiles = mutableListOf<File>()
        val imageFiles = mutableListOf<File>()
        for (dir in candidateDirs) {
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
            dir.walkTopDown().maxDepth(3).forEach { f ->
                if (!f.isFile || !f.canRead()) return@forEach
                val ext = f.extension.lowercase()
                when {
                    ext == "csv" -> csvFiles += f
                    ext in IMAGE_EXTENSIONS -> imageFiles += f
                }
            }
        }
        val dl = File(root, "Download")
        if (dl.exists() && dl.canRead()) {
            dl.listFiles()?.forEach { f ->
                if (f.isFile && f.canRead() && f.extension.equals("csv", true) &&
                    (f.name.contains("fuelio", true) || f.name.contains("vehicle", true))
                ) {
                    csvFiles += f
                }
            }
        }
        if (csvFiles.isEmpty()) return null

        val outDir = photoStorageDir(context)
        val copiedPhotosByName = linkedMapOf<String, String>()
        var photosCopied = 0
        for (img in imageFiles) {
            val dest = File(outDir, img.name)
            runCatching {
                if (!dest.exists() || dest.length() == 0L) {
                    img.copyTo(dest, overwrite = true)
                    photosCopied++
                }
                copiedPhotosByName[img.name.lowercase()] = dest.absolutePath
            }
        }

        val defaultPrice = RideStateStore.state.value.settings.fuelPricePerLiter
        val entries = csvFiles.flatMap { f ->
            runCatching { parseFuelioCsv(f.readText(), defaultPrice) }.getOrDefault(emptyList())
        }
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val compactDayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        var matchedPhotos = 0
        val enriched = entries.map { entry ->
            val dayKey = dayFmt.format(Date(entry.timestampMs))
            val compactKey = compactDayFmt.format(Date(entry.timestampMs))
            val matched = copiedPhotosByName.filterKeys { k ->
                k.contains(dayKey) || k.contains(compactKey) ||
                    (entry.externalId.isNotBlank() && k.contains(entry.externalId.lowercase()))
            }.values.toList()
            if (matched.isNotEmpty()) matchedPhotos += matched.size
            entry.copy(photoPaths = (entry.photoPaths + matched).distinct())
        }

        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(enriched)
        return FuelioSyncReport(
            csvFilesParsed = csvFiles.size,
            rowsFound = enriched.size,
            inserted = ins,
            updated = upd,
            photosCopied = photosCopied,
            photosMatched = matchedPhotos,
        )
    }

    fun copyUserPhotosToAppStorage(context: Context, uris: List<Uri>): List<String> {
        val dir = photoStorageDir(context)
        val out = mutableListOf<String>()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        uris.forEachIndexed { idx, uri ->
            val display = queryDisplayName(context, uri) ?: "photo_${stamp}_$idx.jpg"
            val safeName = "${stamp}_${idx}_${display.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
            val dest = File(dir, safeName)
            val ok = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                dest.exists() && dest.length() > 0L
            }.getOrDefault(false)
            if (ok) out += dest.absolutePath
        }
        return out
    }

    fun exportFuelioCsv(context: Context, targetUri: Uri): Boolean = runCatching {
        val db = RideStateStore.ensureDatabase(context)
        val (fuels, _) = db.listFuelEntries()
        context.contentResolver.openOutputStream(targetUri)?.bufferedWriter()?.use { w ->
            writeFuelioCsv(w, fuels)
        } ?: return false
        RideStateStore.log("SYS", "Saved Fuelio CSV (${fuels.size} entries)")
        true
    }.onFailure {
        RideStateStore.log("SYS", "Fuelio CSV save failed: ${it.message}")
    }.getOrDefault(false)

    fun exportCombinedBackupZip(context: Context, targetUri: Uri): Boolean = runCatching {
        context.contentResolver.openOutputStream(targetUri)?.use { os ->
            writeCombinedZip(context, os)
        } ?: return false
        true
    }.onFailure {
        RideStateStore.log("SYS", "Combined ZIP backup failed: ${it.message}")
    }.getOrDefault(false)

    fun writeCombinedZip(context: Context, outStream: OutputStream) {
        val db = RideStateStore.ensureDatabase(context)
        val rides = db.listRides()
        val (fuels, _) = db.listFuelEntries()

        ZipOutputStream(outStream).use { zip ->
            // 1. Fuelio-compatible CSV
            zip.putNextEntry(ZipEntry("fuelio_logs.csv"))
            val fuelWriter = StringBuilder()
            writeFuelioCsv(fuelWriter, fuels)
            zip.write(fuelWriter.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 2. Full ECU Trips CSV
            zip.putNextEntry(ZipEntry("jupiter_trips_full_ecu.csv"))
            val ridesWriter = StringBuilder()
            db.writeRidesSectionCsv(ridesWriter, rides)
            zip.write(ridesWriter.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 3. All synced Fuelio & attached Ride/Fuel photos
            val photoFiles = (rides.flatMap { it.photoPaths } + fuels.flatMap { it.photoPaths })
                .map { File(it) }
                .filter { it.exists() && it.isFile }
                .distinctBy { it.name }
            for (photo in photoFiles) {
                zip.putNextEntry(ZipEntry("photos/${photo.name}"))
                FileInputStream(photo).use { it.copyTo(zip) }
                zip.closeEntry()
            }

            // 4. Raw 1 Hz ECU CSV telemetry logs recorded on the phone
            val logDir = File(context.getExternalFilesDir(null), "logs")
            if (logDir.exists()) {
                logDir.listFiles()?.filter { it.isFile && it.extension.equals("csv", true) }?.forEach { csv ->
                    zip.putNextEntry(ZipEntry("ecu_raw_logs/${csv.name}"))
                    FileInputStream(csv).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        RideStateStore.log("SYS", "Combined ZIP archived (${rides.size} rides, ${fuels.size} fills)")
    }

    /**
     * Restores a combined JupiterXonnect/Fuelio `.zip` backup (Fuelio CSV, rides summary,
     * receipt/trip photos, and raw 1 Hz ECU CSV telemetry logs) onto this phone.
     */
    fun importCombinedBackupZip(context: Context, zipUri: Uri): FuelioSyncReport {
        val outPhotosDir = photoStorageDir(context)
        val outLogsDir = File(context.getExternalFilesDir(null), "logs").apply { mkdirs() }
        val copiedPhotosByName = linkedMapOf<String, String>()
        val fuelioCsvTexts = mutableListOf<String>()
        var tripsCsvText: String? = null
        var photosCopied = 0

        context.contentResolver.openInputStream(zipUri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val entryName = entry.name.replace('\\', '/')
                    val baseName = entryName.substringAfterLast('/')
                    val safeName = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val ext = baseName.substringAfterLast('.', "").lowercase()

                    when {
                        entryName.startsWith("photos/", ignoreCase = true) || ext in IMAGE_EXTENSIONS -> {
                            if (safeName.isNotBlank()) {
                                val dest = File(outPhotosDir, safeName)
                                dest.outputStream().use { os -> zis.copyTo(os) }
                                if (dest.exists() && dest.length() > 0L) {
                                    photosCopied++
                                    copiedPhotosByName[baseName.lowercase()] = dest.absolutePath
                                    copiedPhotosByName[safeName.lowercase()] = dest.absolutePath
                                }
                            }
                        }
                        entryName.startsWith("ecu_raw_logs/", ignoreCase = true) && ext == "csv" -> {
                            if (safeName.isNotBlank()) {
                                val dest = File(outLogsDir, safeName)
                                if (!dest.exists() || dest.length() == 0L) {
                                    dest.outputStream().use { os -> zis.copyTo(os) }
                                }
                            }
                        }
                        baseName.equals("jupiter_trips_full_ecu.csv", ignoreCase = true) -> {
                            tripsCsvText = zis.readBytes().toString(Charsets.UTF_8)
                        }
                        ext == "csv" -> {
                            val text = zis.readBytes().toString(Charsets.UTF_8)
                            if (text.contains("Odo", ignoreCase = true) || text.contains("## Log", ignoreCase = true)) {
                                fuelioCsvTexts += text
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        } ?: error("Could not open backup ZIP")

        val defaultPrice = RideStateStore.state.value.settings.fuelPricePerLiter
        val allFuelEntries = fuelioCsvTexts.flatMap { parseFuelioCsv(it, defaultPrice) }
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val compactDayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        var matchedPhotos = 0
        val enrichedFuel = allFuelEntries.map { entry ->
            val dayKey = dayFmt.format(Date(entry.timestampMs))
            val compactKey = compactDayFmt.format(Date(entry.timestampMs))
            val matched = mutableListOf<String>()
            entry.photoPaths.forEach { hint ->
                copiedPhotosByName[File(hint).name.lowercase()]?.let { matched += it }
            }
            copiedPhotosByName.forEach { (nameLower, path) ->
                if ((entry.externalId.isNotBlank() && nameLower.contains(entry.externalId.lowercase())) ||
                    nameLower.contains(dayKey) || nameLower.contains(compactKey)
                ) {
                    matched += path
                }
            }
            val finalPhotos = matched.distinct()
            if (finalPhotos.isNotEmpty()) matchedPhotos += finalPhotos.size
            entry.copy(photoPaths = finalPhotos)
        }

        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(enrichedFuel)

        var ridesImported = 0
        val existingRides = db.listRides().toMutableList()
        val settings = RideStateStore.state.value.settings
        val scooterName = settings.savedName.ifBlank { "TVS Jupiter 125" }
        val scooterAddr = settings.savedAddress

        tripsCsvText?.let { csv ->
            val parsedRides = parseExportedRidesCsv(csv, scooterName, scooterAddr, copiedPhotosByName)
            for (r in parsedRides) {
                val dup = existingRides.any { ex -> abs(ex.startTimeMs - r.startTimeMs) <= 10_000L }
                if (!dup) {
                    db.upsertRide(r)
                    existingRides += r
                    ridesImported++
                }
            }
        }
        ridesImported += importLegacyRideCsvLogs(context)

        val report = FuelioSyncReport(
            csvFilesParsed = fuelioCsvTexts.size + if (tripsCsvText != null) 1 else 0,
            rowsFound = enrichedFuel.size,
            inserted = ins,
            updated = upd,
            photosCopied = photosCopied,
            photosMatched = matchedPhotos,
            ridesImported = ridesImported,
        )
        RideStateStore.log("SYS", "ZIP restore: ${report.summaryLine()}")
        return report
    }

    /**
     * Scans `files/logs/ride_*.csv` (e.g. raw ECU telemetry recorded on earlier app versions)
     * and backfills any substantial rides not yet stored in `jupiter_xonnect.db`.
     */
    fun importLegacyRideCsvLogs(context: Context): Int {
        val logDir = File(context.getExternalFilesDir(null), "logs")
        if (!logDir.exists() || !logDir.isDirectory) return 0
        val files = logDir.listFiles { f -> f.isFile && f.name.startsWith("ride_") && f.name.endsWith(".csv") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (files.isEmpty()) return 0

        val db = RideStateStore.ensureDatabase(context)
        val existing = db.listRides().toMutableList()
        val appState = RideStateStore.state.value
        val fullToFull = appState.fuelSummary.latestFullToFullKmpl ?: appState.fuelSummary.averageFullToFullKmpl
        val price = appState.settings.fuelPricePerLiter
        val scooterName = appState.connectedName ?: appState.settings.savedName.ifBlank { "TVS Jupiter 125" }
        val scooterAddress = appState.connectedAddress ?: appState.settings.savedAddress

        var imported = 0
        for (file in files) {
            if (existing.any { it.csvLogPath == file.absolutePath }) continue
            val record = runCatching {
                parseRawTelemetryCsv(
                    csvText = file.readText(),
                    csvPath = file.absolutePath,
                    scooterName = scooterName,
                    scooterAddress = scooterAddress,
                    fullToFullKmpl = fullToFull,
                    fuelPricePerLiter = price,
                )
            }.getOrNull() ?: continue
            if (existing.any { abs(it.startTimeMs - record.startTimeMs) <= 10_000L }) continue
            db.upsertRide(record)
            existing += record
            imported++
        }

        var recalculated = 0
        for (ride in existing) {
            val needsIfe = ride.avgIfeKmpl == null
            val needsTelemetryBackfill = ride.minEngineTempC == null || ride.issStopCountDelta == 0
            if (ride.id <= 0L || (!needsIfe && !needsTelemetryBackfill) || ride.csvLogPath.isBlank()) continue
            val csvFile = File(ride.csvLogPath)
            if (!csvFile.exists() || !csvFile.isFile || !csvFile.canRead()) continue
            val parsed = runCatching {
                parseRawTelemetryCsv(
                    csvText = csvFile.readText(),
                    csvPath = csvFile.absolutePath,
                    scooterName = ride.scooterName.ifBlank { scooterName },
                    scooterAddress = ride.scooterAddress.ifBlank { scooterAddress },
                    fullToFullKmpl = fullToFull,
                    fuelPricePerLiter = ride.fuelPricePerLiter,
                )
            }.getOrNull() ?: continue

            var updatedThisRide = false
            val tripIfe = parsed.avgIfeKmpl
            if (needsIfe && tripIfe != null) {
                val effectiveKmpl = tripIfe.coerceAtLeast(5.0)
                val dist = ride.distanceKm
                val estFuel = dist / effectiveKmpl
                val estCost = estFuel * ride.fuelPricePerLiter.coerceAtLeast(0.0)
                val costPerKm = if (dist >= 0.05) estCost / dist else ride.fuelPricePerLiter.coerceAtLeast(0.0) / effectiveKmpl
                db.updateRideFuelMetrics(
                    rideId = ride.id,
                    avgIfeKmpl = tripIfe,
                    fuelEfficiencyKmplUsed = effectiveKmpl,
                    estimatedFuelLiters = estFuel,
                    estimatedCostInr = estCost,
                    costPerKmInr = costPerKm,
                )
                updatedThisRide = true
            }
            val nextMinEng = ride.minEngineTempC ?: parsed.minEngineTempC
            val nextIssStops = if (ride.issStopCountDelta > 0) ride.issStopCountDelta else parsed.issStopCountDelta
            val nextIssDur = if (ride.issDurationDelta > 0) ride.issDurationDelta else parsed.issDurationDelta
            if (nextMinEng != ride.minEngineTempC ||
                nextIssStops != ride.issStopCountDelta ||
                nextIssDur != ride.issDurationDelta
            ) {
                db.updateRideTelemetryBackfill(
                    rideId = ride.id,
                    minEngineTempC = nextMinEng,
                    issStopCountDelta = nextIssStops,
                    issDurationDelta = nextIssDur,
                )
                updatedThisRide = true
            }
            if (updatedThisRide) recalculated++
        }

        if (imported > 0 || recalculated > 0) {
            RideStateStore.log(
                "SYS",
                "Synced local CSV logs (+$imported imported, $recalculated backfilled from CSV)",
            )
        }
        return imported + recalculated
    }

    internal fun parseRawTelemetryCsv(
        csvText: String,
        csvPath: String,
        scooterName: String,
        scooterAddress: String,
        fullToFullKmpl: Double?,
        fuelPricePerLiter: Double,
    ): RideRecord? {
        val lines = csvText.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        if (lines.size < 11) return null
        val header = parseCsvLine(lines.first()).map { it.trim().lowercase() }
        val idxMap = header.withIndex().associate { (i, name) -> name to i }
        fun getCol(cols: List<String>, name: String): String =
            idxMap[name]?.let { idx -> cols.getOrNull(idx)?.trim() }.orEmpty()

        var acc: ActiveRideAccumulator? = null
        var firstValidTs = 0L
        var lastValidTs = 0L

        for (line in lines.drop(1)) {
            val cols = parseCsvLine(line)
            val ts = getCol(cols, "timestamp_ms").toLongOrNull() ?: continue
            val spd = getCol(cols, "speed_kph").toIntOrNull()
            val rpm = getCol(cols, "rpm").toIntOrNull()
            val bv = getCol(cols, "battery_v").toDoubleOrNull()
            // Ignore empty init rows or key-off sleeping cluster rows (e.g. 7.0V idle).
            val isKeyOff = bv != null && bv <= 7.5 && (spd ?: 0) == 0 && (rpm ?: 0) == 0
            if (isKeyOff || (spd == null && rpm == null && bv == null)) continue

            val t = JupiterTelemetryState(
                speedKph = spd,
                engineRpm = rpm,
                odometerKm = getCol(cols, "odo_km").toDoubleOrNull(),
                tripFKm = getCol(cols, "tripf_km").toDoubleOrNull(),
                fuelBars = getCol(cols, "fuel_bars").toIntOrNull(),
                distanceToEmptyKm = getCol(cols, "dte_km").toIntOrNull(),
                averageFuelEconomyKmpl = getCol(cols, "afe_kmpl").toIntOrNull(),
                instantFuelEconomyKmpl = getCol(cols, "ife_kmpl").toIntOrNull(),
                batteryVoltage = bv,
                throttlePercent = getCol(cols, "throttle_pct").toDoubleOrNull(),
                engineLoad = getCol(cols, "engine_load").toIntOrNull(),
                fuelInjectionTimeUs = getCol(cols, "inj_time_us").toIntOrNull(),
                accumulatedFuelInjectionTime = getCol(cols, "accum_inj").toIntOrNull(),
                engineTempC = getCol(cols, "engine_temp_c").toIntOrNull(),
                engineTempRaw = getCol(cols, "engine_temp_raw").toIntOrNull(),
                intakeAirTempC = getCol(cols, "intake_temp_c").toIntOrNull(),
                intakeAirTempRaw = getCol(cols, "intake_temp_raw").toIntOrNull(),
                milCheckEngineOn = getCol(cols, "mil_on").equals("true", ignoreCase = true),
                milBlinkCode = getCol(cols, "mil_blink").toIntOrNull(),
                isgBlinkCode = getCol(cols, "isg_blink").toIntOrNull(),
                issCount = getCol(cols, "iss_count").toIntOrNull(),
            )

            val curAcc = acc ?: ActiveRideAccumulator(
                scooterName = scooterName,
                scooterAddress = scooterAddress,
                startTimeMs = ts,
                csvLogPath = csvPath,
            ).also {
                acc = it
                firstValidTs = ts
            }
            curAcc.onTelemetry(t, 0x10, ts)
            if (t.engineTempRaw != null || t.batteryVoltage != null || t.engineLoad != null) {
                curAcc.onTelemetry(t, 0x18, ts)
            }
            if (t.averageFuelEconomyKmpl != null || t.instantFuelEconomyKmpl != null ||
                t.distanceToEmptyKm != null || t.issCount != null
            ) {
                curAcc.onTelemetry(t, 0x19, ts)
            }
            lastValidTs = ts
        }

        val finalAcc = acc ?: return null
        val durationSec = ((lastValidTs - firstValidTs) / 1000L).coerceAtLeast(0L)
        if (finalAcc.sampleCount < 10 || durationSec < 5L) return null
        return finalAcc.buildRecord(
            fullToFullKmpl = fullToFullKmpl,
            fuelPricePerLiter = fuelPricePerLiter,
            endTimeMs = lastValidTs,
        )
    }

    internal fun parseExportedRidesCsv(
        csvText: String,
        scooterName: String,
        scooterAddress: String,
        copiedPhotosByName: Map<String, String> = emptyMap(),
    ): List<RideRecord> {
        val lines = csvText.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        val headerIdx = lines.indexOfFirst { it.startsWith("id,title,start_ms", ignoreCase = true) }
        if (headerIdx < 0) return emptyList()
        val header = parseCsvLine(lines[headerIdx]).map { it.trim().lowercase() }
        val idxMap = header.withIndex().associate { (i, name) -> name to i }
        val out = mutableListOf<RideRecord>()

        for (line in lines.drop(headerIdx + 1)) {
            if (line.startsWith("#")) break
            val cols = parseCsvLine(line)
            fun col(name: String): String = idxMap[name]?.let { cols.getOrNull(it)?.trim() }.orEmpty()
            val startMs = col("start_ms").toLongOrNull() ?: continue
            val durSec = col("duration_s").toLongOrNull()?.coerceAtLeast(1L) ?: 1L
            val dist = col("distance_km").toDoubleOrNull() ?: 0.0
            val maxSpd = col("max_speed_kph").toIntOrNull() ?: 0
            val maxRpm = col("max_rpm").toIntOrNull() ?: 0
            val maxThr = col("max_throttle_pct").toDoubleOrNull() ?: 0.0
            val avgThr = col("avg_throttle_pct").toDoubleOrNull() ?: 0.0
            val maxLoad = col("max_engine_load").toIntOrNull()
            val startEng = col("start_eng_temp_c").toIntOrNull()
            val minEng = col("min_eng_temp_c").toIntOrNull()
            val avgEng = col("avg_eng_temp_c").toDoubleOrNull()
            val maxEng = col("max_eng_temp_c").toIntOrNull()
            val maxEngRaw = col("max_eng_raw").toIntOrNull()
            val minInt = col("min_intake_c").toIntOrNull()
            val avgInt = col("avg_intake_c").toDoubleOrNull()
            val maxInt = col("max_intake_c").toIntOrNull()
            val maxIntRaw = col("max_intake_raw").toIntOrNull()
            val minMap = col("min_map").toIntOrNull()
            val maxMap = col("max_map").toIntOrNull()
            val baro = col("baro").toIntOrNull()
            val maxInj = col("max_inj_us").toIntOrNull()
            val avgInj = col("avg_inj_us").toIntOrNull()
            val accumInj = col("accum_inj_delta").toIntOrNull()
            val minBatt = col("min_batt_v").toDoubleOrNull()
            val maxBatt = col("max_batt_v").toDoubleOrNull()
            val estFuel = col("est_fuel_l").toDoubleOrNull() ?: 0.0
            val estCost = col("est_cost_inr").toDoubleOrNull() ?: 0.0
            val costPerKm = col("cost_per_km_inr").toDoubleOrNull()
            val kmpl = col("kmpl_used").toDoubleOrNull() ?: RideRecord.DEFAULT_FALLBACK_KMPL
            val condDetails = col("engine_condition").ifBlank { "No engine or sensor alerts" }
            val milCodes = col("mil_codes")
            val isgCodes = col("isg_codes")
            val issStops = col("iss_stops").toIntOrNull() ?: 0
            val samples = col("samples").toIntOrNull() ?: 0
            val photos = col("photos").split("|").mapNotNull { name ->
                val clean = File(name.trim()).name.lowercase()
                if (clean.isBlank()) null else copiedPhotosByName[clean]
            }
            val milSet = milCodes.split("/").mapNotNull { it.trim().toIntOrNull() }.toSet()
            val isgSet = isgCodes.split("/").mapNotNull { it.trim().toIntOrNull() }.toSet()
            val health = EngineHealthEvaluator.evaluate(
                maxEngineTempC = maxEng,
                minBatteryV = minBatt,
                milOn = milSet.isNotEmpty() || condDetails.contains("Check Engine", true),
                milBlinkCodes = milSet,
                isgBlinkCodes = isgSet,
                fuelSensorFault = condDetails.contains("Fuel Sensor", true),
                serviceDue = condDetails.contains("Service Due", true),
            )
            out += RideRecord(
                title = col("title").ifBlank { "Jupiter Ride" },
                scooterName = scooterName,
                scooterAddress = scooterAddress,
                startTimeMs = startMs,
                endTimeMs = startMs + durSec * 1000L,
                durationSec = durSec,
                distanceKm = dist,
                avgSpeedKph = if (durSec > 0L) (dist / (durSec / 3600.0)).coerceIn(0.0, maxSpd.toDouble().coerceAtLeast(1.0)) else 0.0,
                maxSpeedKph = maxSpd,
                maxRpm = maxRpm,
                maxThrottlePct = maxThr,
                avgThrottlePct = avgThr,
                maxEngineLoad = maxLoad,
                startEngineTempC = startEng,
                minEngineTempC = minEng,
                avgEngineTempC = avgEng,
                maxEngineTempC = maxEng,
                maxEngineTempRaw = maxEngRaw,
                minIntakeTempC = minInt,
                avgIntakeTempC = avgInt,
                maxIntakeTempC = maxInt,
                maxIntakeTempRaw = maxIntRaw,
                minMapRaw = minMap,
                maxMapRaw = maxMap,
                baroRaw = baro,
                maxInjTimeUs = maxInj,
                avgInjTimeUs = avgInj,
                accumInjDelta = accumInj,
                minBatteryV = minBatt,
                maxBatteryV = maxBatt,
                engineConditionSeverity = health.severity,
                engineConditionHeadline = health.headline,
                engineConditionDetails = condDetails,
                milOnAny = milSet.isNotEmpty(),
                milBlinkCodes = milCodes,
                isgBlinkCodes = isgCodes,
                fuelSensorFaultAny = condDetails.contains("Fuel Sensor", true),
                serviceDueAny = condDetails.contains("Service Due", true),
                fuelEfficiencyKmplUsed = kmpl,
                estimatedFuelLiters = estFuel,
                estimatedCostInr = estCost,
                costPerKmInr = costPerKm,
                sampleCount = samples,
                photoPaths = photos,
            )
        }
        return out
    }

    fun writeFuelioCsv(w: Appendable, fuels: List<FuelFillEntry>) {
        w.appendLine("## Vehicle")
        w.appendLine("\"Name\",\"Description\",\"DistUnit\",\"FuelUnit\",\"ConsumptionUnit\",\"ImportCSVDateFormat\"")
        w.appendLine("\"Jupiter 125\",\"2025 TVS Jupiter 125 SmartXonnect (U566)\",\"0\",\"0\",\"0\",\"yyyy-MM-dd\"")
        w.appendLine("## Log")
        w.appendLine("\"Data\",\"Odo (km)\",\"Fuel (litres)\",\"Full\",\"Price (optional)\",\"l/100km (optional)\",\"latitude (optional)\",\"longitude (optional)\",\"City (optional)\",\"Notes (optional)\",\"Missed\",\"TankNumber\",\"FuelType\",\"VolumePrice\",\"StationID\",\"ExcludeDistance\",\"UniqueId\",\"Receipt\"")

        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val asc = fuels.sortedBy { it.timestampMs }
        for (f in asc) {
            val dateStr = df.format(Date(f.timestampMs))
            val lPer100 = f.computedMileageKmpl?.takeIf { it > 0.1 }?.let { "%.2f".format(Locale.US, 100.0 / it) } ?: "0.0"
            val receiptName = f.photoPaths.firstOrNull()?.let { File(it).name }.orEmpty()
            val uid = f.externalId.ifBlank { f.id.toString() }
            val cols = listOf(
                dateStr,
                "%.1f".format(Locale.US, f.odometerKm),
                "%.3f".format(Locale.US, f.liters),
                if (f.isFullTank) "1" else "0",
                "%.2f".format(Locale.US, f.totalCost),
                lPer100,
                f.latitude?.toString() ?: "0",
                f.longitude?.toString() ?: "0",
                f.city,
                f.notes,
                "0",
                "1",
                "Petrol",
                "%.2f".format(Locale.US, f.pricePerLiter),
                "0",
                "0",
                uid,
                receiptName,
            )
            w.appendLine(cols.joinToString(",") { csvEscape(it) })
        }
    }

    internal fun parseFuelioCsv(
        csvText: String,
        defaultPricePerLiter: Double,
    ): List<FuelFillEntry> {
        val lines = csvText.lineSequence().map { it.trimEnd('\r') }.toList()
        if (lines.isEmpty()) return emptyList()

        var section = ""
        var distUnitCode = 0 // 0=km, 1=mi
        var fuelUnitCode = 0 // 0=litres, 1=US gal, 2=UK gal
        var vehicleDateFmt = ""
        var vehicleHeader: List<String>? = null
        var logHeader: List<String>? = null

        val out = mutableListOf<FuelFillEntry>()

        for (rawLine in lines) {
            if (rawLine.isBlank()) continue
            val cols = parseCsvLine(rawLine)
            val first = cols.firstOrNull()?.trim().orEmpty()
            if (first.startsWith("##")) {
                section = first.removePrefix("##").trim().lowercase()
                continue
            }

            if (section == "vehicle") {
                if (vehicleHeader == null) {
                    vehicleHeader = cols.map { it.trim().lowercase() }
                } else {
                    val idxDist = vehicleHeader.indexOfFirst { it.contains("distunit") }
                    val idxFuel = vehicleHeader.indexOfFirst { it.contains("fuelunit") }
                    val idxFmt = vehicleHeader.indexOfFirst { it.contains("dateformat") }
                    if (idxDist >= 0) distUnitCode = cols.getOrNull(idxDist)?.toIntOrNull() ?: 0
                    if (idxFuel >= 0) fuelUnitCode = cols.getOrNull(idxFuel)?.toIntOrNull() ?: 0
                    if (idxFmt >= 0) vehicleDateFmt = cols.getOrNull(idxFmt)?.trim().orEmpty()
                }
                continue
            }

            if (section == "log" || (section.isEmpty() && first.equals("date", true) || first.equals("data", true))) {
                if (logHeader == null) {
                    logHeader = cols.map { it.trim().lowercase() }
                    continue
                }
                val entry = parseLogRow(
                    cols = cols,
                    header = logHeader,
                    distUnitCode = distUnitCode,
                    fuelUnitCode = fuelUnitCode,
                    vehicleDateFmt = vehicleDateFmt,
                    defaultPricePerLiter = defaultPricePerLiter,
                )
                if (entry != null) out += entry
            }
        }
        return out
    }

    private fun parseLogRow(
        cols: List<String>,
        header: List<String>,
        distUnitCode: Int,
        fuelUnitCode: Int,
        vehicleDateFmt: String,
        defaultPricePerLiter: Double,
    ): FuelFillEntry? {
        fun col(vararg names: String): String {
            for (name in names) {
                val exact = header.indexOfFirst { it == name || it.substringBefore(" (") == name }
                if (exact >= 0) return cols.getOrNull(exact)?.trim().orEmpty()
            }
            for (name in names) {
                val prefix = header.indexOfFirst { it.startsWith(name) }
                if (prefix >= 0) return cols.getOrNull(prefix)?.trim().orEmpty()
            }
            for (name in names) {
                if (name.length >= 4) {
                    val sub = header.indexOfFirst { it.contains(name) }
                    if (sub >= 0) return cols.getOrNull(sub)?.trim().orEmpty()
                }
            }
            return ""
        }

        val dateStr = col("data", "date").ifBlank { cols.getOrNull(0)?.trim().orEmpty() }
        val odoRaw = col("odo").ifBlank { cols.getOrNull(1)?.trim().orEmpty() }.toDoubleOrNull() ?: return null
        val fuelRaw = col("fuel").ifBlank { cols.getOrNull(2)?.trim().orEmpty() }.toDoubleOrNull() ?: return null
        if (odoRaw <= 0.0 || fuelRaw <= 0.0) return null

        val odoHeaderMiles = header.any { it.contains("odo") && it.contains("mi") }
        val fuelHeaderUsGal = header.any { it.contains("fuel") && it.contains("us gal") }
        val fuelHeaderUkGal = header.any { it.contains("fuel") && (it.contains("uk gal") || it.contains("imp gal")) }

        val odoKm = if (distUnitCode == 1 || odoHeaderMiles) odoRaw * 1.60934 else odoRaw
        val liters = when {
            fuelUnitCode == 1 || fuelHeaderUsGal -> fuelRaw * 3.78541
            fuelUnitCode == 2 || fuelHeaderUkGal -> fuelRaw * 4.54609
            else -> fuelRaw
        }

        val fullStr = col("full").ifBlank { cols.getOrNull(3)?.trim().orEmpty() }
        val isFull = fullStr == "1" || fullStr.equals("true", true) || fullStr.equals("yes", true)

        val priceCol = col("price").ifBlank { cols.getOrNull(4)?.trim().orEmpty() }.toDoubleOrNull()
        val volumePriceCol = col("volumeprice", "unitprice", "priceperliter").toDoubleOrNull()

        val (pricePerLiter, totalCost) = when {
            volumePriceCol != null && volumePriceCol > 0.0 -> {
                val total = priceCol?.takeIf { it > 0.0 } ?: (volumePriceCol * liters)
                volumePriceCol to total
            }
            priceCol != null && priceCol > 0.0 -> {
                // Fuelio's "Price (optional)" can store total cost OR unit price depending on user setting.
                if (liters > 1.5 && priceCol in 40.0..170.0 && priceCol < liters * 45.0) {
                    priceCol to (priceCol * liters)
                } else {
                    (priceCol / liters) to priceCol
                }
            }
            else -> defaultPricePerLiter to (defaultPricePerLiter * liters)
        }

        val lat = col("latitude", "lat").toDoubleOrNull()?.takeIf { it != 0.0 }
        val lon = col("longitude", "lon", "lng").toDoubleOrNull()?.takeIf { it != 0.0 }
        val city = col("city")
        val notes = col("notes", "note")
        val uniqueId = col("uniqueid", "id")
        val receiptHint = col("receipt", "photo", "image", "attachment")
        val tsMs = parseFlexibleDate(dateStr, vehicleDateFmt) ?: System.currentTimeMillis()
        val extId = uniqueId.ifBlank { "fuelio_${tsMs}_${"%.1f".format(Locale.US, odoKm)}" }

        return FuelFillEntry(
            timestampMs = tsMs,
            odometerKm = odoKm,
            liters = liters,
            pricePerLiter = pricePerLiter,
            totalCost = totalCost,
            isFullTank = isFull,
            notes = notes,
            source = "fuelio",
            photoPaths = if (receiptHint.isNotBlank()) listOf(receiptHint) else emptyList(),
            latitude = lat,
            longitude = lon,
            city = city,
            externalId = extId,
        )
    }

    private fun parseFlexibleDate(raw: String, preferredPattern: String): Long? {
        if (raw.isBlank()) return null
        val patterns = buildList {
            if (preferredPattern.isNotBlank()) {
                add("$preferredPattern HH:mm:ss")
                add("$preferredPattern HH:mm")
                add(preferredPattern)
            }
            add("yyyy-MM-dd HH:mm:ss")
            add("yyyy-MM-dd HH:mm")
            add("yyyy-MM-dd")
            add("dd/MM/yyyy HH:mm")
            add("dd/MM/yyyy")
            add("dd-MM-yyyy HH:mm")
            add("dd-MM-yyyy")
            add("MM/dd/yyyy HH:mm")
            add("MM/dd/yyyy")
        }.distinct()
        for (pat in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pat, Locale.US).apply { isLenient = false }.parse(raw)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    internal fun parseCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    out += cur.toString()
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    private fun csvEscape(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    private data class TreeDoc(val uri: Uri, val name: String, val mimeType: String)

    private fun collectTreeFiles(context: Context, treeUri: Uri, maxDepth: Int = 3): List<TreeDoc> {
        val out = mutableListOf<TreeDoc>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        walkTree(context, treeUri, rootDocId, 0, maxDepth, out)
        return out
    }

    private fun walkTree(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        depth: Int,
        maxDepth: Int,
        out: MutableList<TreeDoc>,
    ) {
        if (depth > maxDepth) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0) ?: continue
                    val name = c.getString(1) ?: ""
                    val mime = c.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walkTree(context, treeUri, docId, depth + 1, maxDepth, out)
                    } else {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        out += TreeDoc(docUri, name, mime)
                    }
                }
            }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
