package dev.jupiter.xonnect.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dev.jupiter.xonnect.ble.ScooterButtonMode
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import dev.jupiter.xonnect.state.BridgeSettings
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.voice.VoiceAssistantTarget
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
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
    val skippedOtherCsvs: Int = 0,
) {
    fun summaryLine(): String {
        val ridePart = if (ridesImported > 0) " • +$ridesImported rides" else ""
        val skipPart = if (skippedOtherCsvs > 0) " • skipped $skippedOtherCsvs non-Jupiter" else ""
        val photoPart = if (photosCopied > 0 || photosMatched > 0) " • $photosCopied photos ($photosMatched matched)" else ""
        if (csvFilesParsed == 0 && skippedOtherCsvs > 0 && ridesImported == 0) {
            return "No Jupiter CSV matched (skipped $skippedOtherCsvs non-Jupiter CSV)"
        }
        return "Synced $csvFilesParsed CSV ($rowsFound rows: +$inserted new, $updated updated)$skipPart$ridePart$photoPart"
    }
}

internal data class FuelioCsvParseResult(
    val entries: List<FuelFillEntry>,
    val matchedJupiterVehicle: Boolean,
    val hasFuelLogData: Boolean,
    val detectedVehicleLabel: String? = null,
)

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
        val fileName = queryDisplayName(context, csvUri)
            ?: csvUri.lastPathSegment?.substringAfterLast('/')
            ?: ""
        val parsed = parseFuelioCsvFiltered(
            csvText = text,
            defaultPricePerLiter = RideStateStore.state.value.settings.fuelPricePerLiter,
            fileNameHint = fileName,
            requireJupiterVehicle = true,
        )
        if (!parsed.matchedJupiterVehicle) {
            val report = FuelioSyncReport(
                csvFilesParsed = 0,
                rowsFound = 0,
                inserted = 0,
                updated = 0,
                photosCopied = 0,
                photosMatched = 0,
                skippedOtherCsvs = if (parsed.hasFuelLogData) 1 else 0,
            )
            RideStateStore.log(
                "SYS",
                "Fuelio CSV skipped ($fileName / vehicle=${parsed.detectedVehicleLabel ?: "unknown"}): does not match 'Jupiter'",
            )
            return report
        }
        val db = RideStateStore.ensureDatabase(context)
        val entriesNoPhotos = parsed.entries.map { it.copy(photoPaths = emptyList()) }
        val (ins, upd, _) = db.mergeFuelEntries(entriesNoPhotos)
        val report = FuelioSyncReport(
            csvFilesParsed = 1,
            rowsFound = entriesNoPhotos.size,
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
        val report = importUrisInternal(
            context = context,
            csvItems = csvDocs.map { it.name to it.uri },
        )
        RideStateStore.log("SYS", "Fuelio folder sync: ${report.summaryLine()}")
        return report
    }

    /**
     * Imports user-selected Fuelio CSV log files (`OpenMultipleDocuments`),
     * bypassing Android Google Drive's `OpenDocumentTree` folder traversal.
     * Receipt photos are intentionally ignored so only fueling & cost logs sync.
     */
    fun importFromMultipleUris(context: Context, uris: List<Uri>): FuelioSyncReport {
        val csvItems = mutableListOf<Pair<String, Uri>>()
        for (uri in uris) {
            val name = queryDisplayName(context, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "file_${System.currentTimeMillis()}"
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (name.endsWith(".csv", ignoreCase = true) || mime.contains("csv", ignoreCase = true)) {
                csvItems += (name to uri)
            }
        }
        val report = importUrisInternal(context, csvItems)
        RideStateStore.log("SYS", "Fuelio multi-file sync: ${report.summaryLine()}")
        return report
    }

    private fun importUrisInternal(
        context: Context,
        csvItems: List<Pair<String, Uri>>,
    ): FuelioSyncReport {
        val defaultPrice = RideStateStore.state.value.settings.fuelPricePerLiter
        val allEntries = mutableListOf<FuelFillEntry>()
        var parsedCsvFiles = 0
        var skippedOtherCsvs = 0

        for ((name, csvUri) in csvItems) {
            val content = runCatching {
                context.contentResolver.openInputStream(csvUri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull() ?: continue
            val res = parseFuelioCsvFiltered(
                csvText = content,
                defaultPricePerLiter = defaultPrice,
                fileNameHint = name,
                requireJupiterVehicle = true,
            )
            if (res.matchedJupiterVehicle) {
                parsedCsvFiles++
                allEntries += res.entries.map { it.copy(photoPaths = emptyList()) }
            } else if (res.hasFuelLogData) {
                skippedOtherCsvs++
                RideStateStore.log(
                    "SYS",
                    "Skipped Fuelio CSV '$name' (vehicle=${res.detectedVehicleLabel ?: "unspecified"}; looking for 'Jupiter')",
                )
            }
        }

        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(allEntries)
        return FuelioSyncReport(
            csvFilesParsed = parsedCsvFiles,
            rowsFound = allEntries.size,
            inserted = ins,
            updated = upd,
            photosCopied = 0,
            photosMatched = 0,
            skippedOtherCsvs = skippedOtherCsvs,
        )
    }

    /**
     * Scans standard local Fuelio backup directories for Jupiter CSV logs when readable.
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
        for (dir in candidateDirs) {
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
            dir.walkTopDown().maxDepth(3).forEach { f ->
                if (f.isFile && f.canRead() && f.extension.equals("csv", true)) {
                    csvFiles += f
                }
            }
        }
        val dl = File(root, "Download")
        if (dl.exists() && dl.canRead()) {
            dl.listFiles()?.forEach { f ->
                if (f.isFile && f.canRead() && f.extension.equals("csv", true) &&
                    (f.name.contains("fuelio", true) ||
                        f.name.contains("vehicle", true) ||
                        f.name.contains("jupiter", true) ||
                        f.name.contains("car", true))
                ) {
                    csvFiles += f
                }
            }
        }
        if (csvFiles.isEmpty()) return null

        val defaultPrice = RideStateStore.state.value.settings.fuelPricePerLiter
        val entries = mutableListOf<FuelFillEntry>()
        var parsedCsvCount = 0
        var skippedOtherCsvs = 0
        for (f in csvFiles) {
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            val res = parseFuelioCsvFiltered(
                csvText = text,
                defaultPricePerLiter = defaultPrice,
                fileNameHint = f.name,
                requireJupiterVehicle = true,
            )
            if (res.matchedJupiterVehicle) {
                parsedCsvCount++
                entries += res.entries.map { it.copy(photoPaths = emptyList()) }
            } else if (res.hasFuelLogData) {
                skippedOtherCsvs++
            }
        }

        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(entries)
        return FuelioSyncReport(
            csvFilesParsed = parsedCsvCount,
            rowsFound = entries.size,
            inserted = ins,
            updated = upd,
            photosCopied = 0,
            photosMatched = 0,
            skippedOtherCsvs = skippedOtherCsvs,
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

    fun exportFuelioCsvToFile(context: Context, destFile: File): Boolean = runCatching {
        val db = RideStateStore.ensureDatabase(context)
        val (fuels, _) = db.listFuelEntries()
        destFile.bufferedWriter(Charsets.UTF_8).use { w -> writeFuelioCsv(w, fuels) }
        true
    }.getOrDefault(false)

    fun exportRidesSummaryCsvToFile(context: Context, destFile: File): Boolean = runCatching {
        val db = RideStateStore.ensureDatabase(context)
        val rides = db.listRides()
        val sb = StringBuilder()
        db.writeRidesSectionCsv(sb, rides)
        destFile.writeText(sb.toString(), Charsets.UTF_8)
        true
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
        val s = RideStateStore.state.value.settings

        ZipOutputStream(outStream).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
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

            // 2b. Maintenance, scooter pairing & bridge settings JSON
            zip.putNextEntry(ZipEntry("jupiter_settings.json"))
            zip.write(buildSettingsBackupJson(s).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 3. All synced Fuelio & attached Ride/Fuel photos (disambiguate duplicate basenames if needed)
            val usedPhotoNames = HashSet<String>()
            val photoFiles = (rides.flatMap { it.photoPaths } + fuels.flatMap { it.photoPaths })
                .map { File(it) }
                .filter { it.exists() && it.isFile }
                .distinctBy { it.absolutePath }
            for (photo in photoFiles) {
                var entryBase = photo.name
                var suffix = 1
                while (!usedPhotoNames.add(entryBase.lowercase())) {
                    val dot = photo.name.lastIndexOf('.')
                    entryBase = if (dot > 0) {
                        "${photo.name.substring(0, dot)}_$suffix${photo.name.substring(dot)}"
                    } else {
                        "${photo.name}_$suffix"
                    }
                    suffix++
                }
                zip.putNextEntry(ZipEntry("photos/$entryBase"))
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
     * receipt/trip photos, settings, and raw 1 Hz ECU CSV telemetry logs) onto this phone.
     */
    fun importCombinedBackupZip(context: Context, zipUri: Uri): FuelioSyncReport {
        return context.contentResolver.openInputStream(zipUri)?.use { raw ->
            importCombinedBackupZipStream(context, raw)
        } ?: error("Could not open backup ZIP")
    }

    fun importCombinedBackupZipFile(context: Context, zipFile: File): FuelioSyncReport {
        return zipFile.inputStream().use { raw ->
            importCombinedBackupZipStream(context, raw)
        }
    }

    internal fun buildSettingsBackupJson(s: BridgeSettings): String {
        return JSONObject().apply {
            put("savedAddress", s.savedAddress)
            put("savedName", s.savedName)
            put("riderName", s.riderName)
            put("fuelPricePerLiter", s.fuelPricePerLiter)
            put("serviceIntervalKm", s.serviceIntervalKm)
            s.lastServiceOdoKm?.let { put("lastServiceOdoKm", it) }
            put("nextServiceDate", s.nextServiceDate)
            put("insuranceExpiry", s.insuranceExpiry)
            put("pucExpiry", s.pucExpiry)
            put("brightnessLevel", s.brightnessLevel)
            put("overspeedLimitKph", s.overspeedLimitKph)
            put("scooterButtonMode", s.scooterButtonMode.id)
            put("voiceAssistantTarget", s.voiceAssistantTarget.id)
        }.toString(2)
    }

    internal fun mergeSettingsFromBackupJson(cur: BridgeSettings, rawJson: String): BridgeSettings {
        val obj = JSONObject(rawJson)
        val savedAddr = obj.optString("savedAddress", "").ifBlank { cur.savedAddress }
        val savedName = obj.optString("savedName", "").ifBlank { cur.savedName }
        val rider = obj.optString("riderName", "").ifBlank { cur.riderName }
        val nextSvcDate = obj.optString("nextServiceDate", "").ifBlank { cur.nextServiceDate }
        val insExp = obj.optString("insuranceExpiry", "").ifBlank { cur.insuranceExpiry }
        val pucExp = obj.optString("pucExpiry", "").ifBlank { cur.pucExpiry }
        val lastSvcOdo = if (obj.has("lastServiceOdoKm") && !obj.isNull("lastServiceOdoKm")) {
            obj.optDouble("lastServiceOdoKm").takeIf { it > 0.0 }
        } else cur.lastServiceOdoKm
        val fuelPrice = obj.optDouble("fuelPricePerLiter", cur.fuelPricePerLiter).takeIf { it > 10.0 } ?: cur.fuelPricePerLiter
        val svcInt = obj.optInt("serviceIntervalKm", cur.serviceIntervalKm).coerceIn(500, 10_000)
        val bright = obj.optInt("brightnessLevel", cur.brightnessLevel).coerceIn(1, 5)
        val overspeed = obj.optInt("overspeedLimitKph", cur.overspeedLimitKph).coerceIn(40, 120)
        val btnMode = ScooterButtonMode.fromId(obj.optString("scooterButtonMode", cur.scooterButtonMode.id))
        val voiceTgt = VoiceAssistantTarget.fromId(obj.optString("voiceAssistantTarget", cur.voiceAssistantTarget.id))
        return cur.copy(
            savedAddress = savedAddr,
            savedName = savedName,
            riderName = rider,
            fuelPricePerLiter = fuelPrice,
            lastServiceOdoKm = lastSvcOdo,
            serviceIntervalKm = svcInt,
            nextServiceDate = nextSvcDate,
            insuranceExpiry = insExp,
            pucExpiry = pucExp,
            brightnessLevel = bright,
            overspeedLimitKph = overspeed,
            scooterButtonMode = btnMode,
            voiceAssistantTarget = voiceTgt,
        )
    }

    private fun importCombinedBackupZipStream(context: Context, raw: InputStream): FuelioSyncReport {
        val outPhotosDir = photoStorageDir(context)
        val outLogsDir = File(context.getExternalFilesDir(null), "logs").apply { mkdirs() }
        val copiedPhotosByName = linkedMapOf<String, String>()
        val fuelioCsvFiles = mutableListOf<Pair<String, String>>()
        var tripsCsvText: String? = null
        var settingsJsonText: String? = null
        var photosCopied = 0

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
                    baseName.equals("jupiter_settings.json", ignoreCase = true) -> {
                        settingsJsonText = zis.readBytes().toString(Charsets.UTF_8)
                    }
                    baseName.equals("jupiter_trips_full_ecu.csv", ignoreCase = true) -> {
                        tripsCsvText = zis.readBytes().toString(Charsets.UTF_8)
                    }
                    ext == "csv" -> {
                        val text = zis.readBytes().toString(Charsets.UTF_8)
                        if (text.contains("Odo", ignoreCase = true) || text.contains("## Log", ignoreCase = true)) {
                            fuelioCsvFiles += (baseName to text)
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        settingsJsonText?.let { rawJson ->
            runCatching {
                RideStateStore.updateSettings(context) { cur ->
                    mergeSettingsFromBackupJson(cur, rawJson)
                }
            }
        }

        val defaultPrice = RideStateStore.state.value.settings.fuelPricePerLiter
        var parsedFuelioCsvs = 0
        var skippedFuelioCsvs = 0
        val allFuelEntries = mutableListOf<FuelFillEntry>()
        for ((csvName, csvText) in fuelioCsvFiles) {
            val res = parseFuelioCsvFiltered(
                csvText = csvText,
                defaultPricePerLiter = defaultPrice,
                fileNameHint = csvName,
                requireJupiterVehicle = true,
            )
            if (res.matchedJupiterVehicle) {
                parsedFuelioCsvs++
                allFuelEntries += res.entries
            } else if (res.hasFuelLogData) {
                skippedFuelioCsvs++
            }
        }
        val (enrichedFuel, matchedPhotos) = attachMatchedPhotos(allFuelEntries, copiedPhotosByName)

        val db = RideStateStore.ensureDatabase(context)
        val (ins, upd, _) = db.mergeFuelEntries(enrichedFuel)

        var ridesImported = 0
        val (_, existingStartsInitial) = db.listCsvPathsAndStartTimes()
        val importedStarts = existingStartsInitial.toMutableList()
        val settings = RideStateStore.state.value.settings
        val scooterName = settings.savedName.ifBlank { "TVS Jupiter 125" }
        val scooterAddr = settings.savedAddress

        tripsCsvText?.let { csv ->
            val parsedRides = parseExportedRidesCsv(csv, scooterName, scooterAddr, copiedPhotosByName)
            for (r in parsedRides) {
                val dup = importedStarts.any { existingStart -> abs(existingStart - r.startTimeMs) <= 30_000L }
                if (!dup) {
                    db.upsertRide(r)
                    importedStarts += r.startTimeMs
                    ridesImported++
                }
            }
        }
        ridesImported += importLegacyRideCsvLogs(context, skipStartTimes = importedStarts)

        val report = FuelioSyncReport(
            csvFilesParsed = parsedFuelioCsvs + if (tripsCsvText != null) 1 else 0,
            rowsFound = enrichedFuel.size,
            inserted = ins,
            updated = upd,
            photosCopied = photosCopied,
            photosMatched = matchedPhotos,
            ridesImported = ridesImported,
            skippedOtherCsvs = skippedFuelioCsvs,
        )
        RideStateStore.log("SYS", "ZIP restore: ${report.summaryLine()}")
        return report
    }

    /**
     * Scans `files/logs/ride_*.csv` (e.g. raw ECU telemetry recorded on earlier app versions)
     * and backfills any substantial rides not yet stored in `jupiter_xonnect.db`.
     */
    fun importLegacyRideCsvLogs(context: Context, skipStartTimes: List<Long> = emptyList()): Int {
        val logDir = File(context.getExternalFilesDir(null), "logs")
        if (!logDir.exists() || !logDir.isDirectory) return 0
        val files = logDir.listFiles { f -> f.isFile && f.name.startsWith("ride_") && f.name.endsWith(".csv") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (files.isEmpty()) return 0

        val db = RideStateStore.ensureDatabase(context)
        val (existingPathsInitial, existingStartsInitial) = db.listCsvPathsAndStartTimes()
        val existingPaths = existingPathsInitial.toMutableSet()
        val existingStarts = (existingStartsInitial + skipStartTimes).distinct().toMutableList()
        val existing = db.listRides()
        val appState = RideStateStore.state.value
        val fullToFull = appState.fuelSummary.latestFullToFullKmpl ?: appState.fuelSummary.averageFullToFullKmpl
        val price = appState.settings.fuelPricePerLiter
        val scooterName = appState.connectedName ?: appState.settings.savedName.ifBlank { "TVS Jupiter 125" }
        val scooterAddress = appState.connectedAddress ?: appState.settings.savedAddress

        var imported = 0
        for (file in files) {
            if (file.absolutePath in existingPaths) continue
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
            if (existingStarts.any { abs(it - record.startTimeMs) <= 30_000L }) continue
            db.upsertRide(record)
            existingPaths += file.absolutePath
            existingStarts += record.startTimeMs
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
        var lastReplayedTs = -1L

        for (line in lines.drop(1)) {
            val cols = parseCsvLine(line)
            val ts = getCol(cols, "timestamp_ms").toLongOrNull() ?: continue
            val spd = getCol(cols, "speed_kph").toIntOrNull()
            val rpm = getCol(cols, "rpm").toIntOrNull()
            val bv = getCol(cols, "battery_v").toDoubleOrNull()
            val igRaw = getCol(cols, "ignition_on")
            val ignitionOn = when {
                igRaw.equals("true", ignoreCase = true) || igRaw == "1" -> true
                igRaw.equals("false", ignoreCase = true) || igRaw == "0" -> false
                else -> null
            }
            // Ignore empty init rows or key-off sleeping cluster rows (< 9.0V idle / decay).
            val isKeyOff = bv != null && bv < 9.0 && (spd ?: 0) == 0 && (rpm ?: 0) == 0
            if (isKeyOff || ignitionOn == false || (spd == null && rpm == null && bv == null)) continue

            // Deduplicate rapid multi-packet bursts (< 850 ms) in legacy logs unless distinct packet data_id is present.
            val rowDataId = getCol(cols, "data_id").removePrefix("0x").toIntOrNull(16)
            if (rowDataId == null && lastReplayedTs >= 0L && (ts - lastReplayedTs) in 0L until 850L) {
                continue
            }

            val t = JupiterTelemetryState(
                speedKph = spd,
                engineRpm = rpm,
                odometerKm = getCol(cols, "odo_km").toDoubleOrNull()?.takeIf { it > 0.0 },
                tripFKm = getCol(cols, "tripf_km").toDoubleOrNull()?.takeIf { it >= 0.0 },
                fuelBars = getCol(cols, "fuel_bars").toIntOrNull(),
                ignitionOn = ignitionOn,
                issActive = getCol(cols, "iss_active").let { it.equals("true", ignoreCase = true) || it == "1" },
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
                issDurationRaw = getCol(cols, "iss_dur_raw").toIntOrNull(),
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
            when (rowDataId) {
                0x10 -> curAcc.onTelemetry(t, 0x10, ts)
                0x11 -> curAcc.onTelemetry(t, 0x11, ts)
                0x18 -> curAcc.onTelemetry(t, 0x18, ts)
                0x19 -> curAcc.onTelemetry(t, 0x19, ts)
                else -> {
                    curAcc.onTelemetry(t, 0x10, ts)
                    if (t.issActive || t.milCheckEngineOn || t.milBlinkCode != null || t.isgBlinkCode != null) {
                        curAcc.onTelemetry(t, 0x11, ts)
                    }
                    if (t.engineTempRaw != null || t.batteryVoltage != null || t.engineLoad != null) {
                        curAcc.onTelemetry(t, 0x18, ts)
                    }
                    if (t.averageFuelEconomyKmpl != null || t.instantFuelEconomyKmpl != null ||
                        t.distanceToEmptyKm != null || t.issCount != null || t.issDurationRaw != null
                    ) {
                        curAcc.onTelemetry(t, 0x19, ts)
                    }
                }
            }
            lastReplayedTs = ts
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
        fileNameHint: String = "",
        requireJupiterVehicle: Boolean = true,
    ): List<FuelFillEntry> = parseFuelioCsvFiltered(
        csvText = csvText,
        defaultPricePerLiter = defaultPricePerLiter,
        fileNameHint = fileNameHint,
        requireJupiterVehicle = requireJupiterVehicle,
    ).entries

    internal fun parseFuelioCsvFiltered(
        csvText: String,
        defaultPricePerLiter: Double,
        fileNameHint: String = "",
        requireJupiterVehicle: Boolean = true,
    ): FuelioCsvParseResult {
        val lines = csvText.lineSequence().map { it.trimEnd('\r') }.toList()
        if (lines.isEmpty()) {
            return FuelioCsvParseResult(emptyList(), matchedJupiterVehicle = false, hasFuelLogData = false)
        }

        val fileNameHasJupiter = fileNameHint.contains("jupiter", ignoreCase = true)
        var section = ""
        var distUnitCode = 0 // 0=km, 1=mi
        var fuelUnitCode = 0 // 0=litres, 1=US gal, 2=UK gal
        var vehicleDateFmt = ""
        var vehicleHeader: List<String>? = null
        var logHeader: List<String>? = null
        var currentSectionMatchesJupiter = fileNameHasJupiter
        var anyVehicleMatchedJupiter = fileNameHasJupiter
        var detectedVehicleLabel: String? = null
        var hasLogRows = false

        val out = mutableListOf<FuelFillEntry>()

        for (rawLine in lines) {
            if (rawLine.isBlank()) continue
            val cols = parseCsvLine(rawLine)
            val first = cols.firstOrNull()?.trim().orEmpty()
            if (first.startsWith("##")) {
                section = first.removePrefix("##").trim().lowercase()
                if (section == "vehicle") {
                    vehicleHeader = null
                } else if (section == "log") {
                    logHeader = null
                }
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

                    val rowLabel = cols.take(2).map { it.trim() }.filter { it.isNotBlank() }.joinToString(" / ")
                    if (rowLabel.isNotBlank() && detectedVehicleLabel == null) {
                        detectedVehicleLabel = rowLabel
                    }
                    val rowHasJupiter = cols.any { it.contains("jupiter", ignoreCase = true) }
                    currentSectionMatchesJupiter = rowHasJupiter || fileNameHasJupiter
                    if (currentSectionMatchesJupiter) {
                        anyVehicleMatchedJupiter = true
                    }
                }
                continue
            }

            if (section == "log" || (section.isEmpty() && (logHeader != null || first.equals("date", true) || first.equals("data", true)))) {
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
                if (entry != null) {
                    hasLogRows = true
                    if (!requireJupiterVehicle || currentSectionMatchesJupiter) {
                        out += entry
                    }
                }
            }
        }
        val matched = if (requireJupiterVehicle) anyVehicleMatchedJupiter else true
        return FuelioCsvParseResult(
            entries = if (matched) out else emptyList(),
            matchedJupiterVehicle = matched,
            hasFuelLogData = hasLogRows || detectedVehicleLabel != null,
            detectedVehicleLabel = detectedVehicleLabel,
        )
    }

    private fun attachMatchedPhotos(
        entries: List<FuelFillEntry>,
        copiedPhotosByName: Map<String, String>,
    ): Pair<List<FuelFillEntry>, Int> {
        if (entries.isEmpty()) return emptyList<FuelFillEntry>() to 0
        var matchedPhotos = 0
        val enriched = entries.map { entry ->
            val matched = mutableListOf<String>()
            entry.photoPaths.forEach { hint ->
                copiedPhotosByName[File(hint).name.lowercase()]?.let { matched += it }
            }
            if (entry.externalId.length >= 4) {
                val extLower = entry.externalId.lowercase()
                copiedPhotosByName.forEach { (nameLower, path) ->
                    if (nameLower.contains(extLower)) matched += path
                }
            }
            val finalPhotos = matched.distinct()
            if (finalPhotos.isNotEmpty()) matchedPhotos += finalPhotos.size
            entry.copy(photoPaths = finalPhotos)
        }
        return enriched to matchedPhotos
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
