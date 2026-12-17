package dev.jupiter.xonnect.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import dev.jupiter.xonnect.data.FuelioSyncManager
import dev.jupiter.xonnect.data.FuelioSyncReport
import dev.jupiter.xonnect.data.MaintenanceReminderScheduler
import dev.jupiter.xonnect.state.RideStateStore
import kotlinx.coroutines.tasks.await
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class GoogleDriveBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        RideStateStore.loadPrefs(applicationContext)
        val settings = RideStateStore.state.value.settings
        val forced = inputData.getBoolean(KEY_FORCED, false)
        if (!forced && !settings.driveAutoBackupEnabled) {
            return Result.success()
        }

        val tokenFromUi = inputData.getString(KEY_ACCESS_TOKEN)?.takeIf { it.isNotBlank() }
        val accessToken = tokenFromUi ?: run {
            try {
                val res = Identity.getAuthorizationClient(applicationContext)
                    .authorize(GoogleDriveSyncScheduler.buildAuthorizationRequest())
                    .await()
                if (res.hasResolution() || res.accessToken.isNullOrBlank()) {
                    RideStateStore.setDriveBackupState(
                        inProgress = false,
                        note = "Drive sign-in needed — tap Back Up to Drive Now",
                    )
                    return Result.failure()
                }
                res.accessToken!!
            } catch (api: ApiException) {
                val detail = GoogleDriveSyncScheduler.formatAuthError(api.statusCode, api.message)
                RideStateStore.setDriveBackupState(inProgress = false, note = detail)
                RideStateStore.log("SYS", detail)
                return if (api.statusCode in setOf(7, 8, 15)) Result.retry() else Result.failure()
            } catch (t: Throwable) {
                RideStateStore.setDriveBackupState(
                    inProgress = false,
                    note = "Drive auth retry: ${t.message ?: "error"}",
                )
                return Result.retry()
            }
        }

        RideStateStore.setDriveBackupState(inProgress = true, note = "Uploading backup to Google Drive...")
        val cacheDir = applicationContext.cacheDir
        val stamp = System.currentTimeMillis()
        val zipFile = File(cacheDir, "drive_backup_$stamp.zip")
        val tripsFile = File(cacheDir, "drive_trips_$stamp.csv")
        val fuelFile = File(cacheDir, "drive_fuel_$stamp.csv")

        return try {
            val db = RideStateStore.ensureDatabase(applicationContext)
            val rides = db.listRides()
            val (fuels, _) = db.listFuelEntries()

            FileOutputStream(zipFile).use { os -> FuelioSyncManager.writeCombinedZip(applicationContext, os) }
            FuelioSyncManager.exportRidesSummaryCsvToFile(applicationContext, tripsFile)
            FuelioSyncManager.exportFuelioCsvToFile(applicationContext, fuelFile)

            val client = GoogleDriveRestClient()
            val curSettings = RideStateStore.state.value.settings
            val folderId = client.ensureBackupFolder(accessToken, curSettings.driveFolderId)

            val zipMeta = client.upsertFile(
                accessToken = accessToken,
                folderId = folderId,
                existingFileId = curSettings.driveZipFileId,
                fileName = GoogleDriveRestClient.BACKUP_ZIP_NAME,
                mimeType = "application/zip",
                contentFile = zipFile,
            )
            val tripsMeta = if (tripsFile.exists() && tripsFile.length() > 0L) {
                client.upsertFile(
                    accessToken = accessToken,
                    folderId = folderId,
                    existingFileId = curSettings.driveTripsCsvFileId,
                    fileName = GoogleDriveRestClient.TRIPS_CSV_NAME,
                    mimeType = "text/csv",
                    contentFile = tripsFile,
                )
            } else null

            val fuelMeta = if (fuelFile.exists() && fuelFile.length() > 0L) {
                client.upsertFile(
                    accessToken = accessToken,
                    folderId = folderId,
                    existingFileId = curSettings.driveFuelCsvFileId,
                    fileName = GoogleDriveRestClient.FUEL_CSV_NAME,
                    mimeType = "text/csv",
                    contentFile = fuelFile,
                )
            } else null

            val nowMs = System.currentTimeMillis()
            val kb = ((zipFile.length() + 1023L) / 1024L).coerceAtLeast(1L)
            val timeStr = SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(nowMs))
            val summary = "Backed up ${rides.size} rides • ${fuels.size} fills ($kb KB) at $timeStr"

            RideStateStore.updateSettings(applicationContext) { cur ->
                cur.copy(
                    driveAutoBackupEnabled = true,
                    lastDriveBackupAtMs = nowMs,
                    lastDriveBackupSummary = summary,
                    driveFolderId = folderId,
                    driveZipFileId = zipMeta.id,
                    driveTripsCsvFileId = tripsMeta?.id ?: cur.driveTripsCsvFileId,
                    driveFuelCsvFileId = fuelMeta?.id ?: cur.driveFuelCsvFileId,
                )
            }
            RideStateStore.setDriveBackupState(inProgress = false, note = summary)
            RideStateStore.log("SYS", "Google Drive backup complete: $summary")
            Result.success()
        } catch (unauth: DriveUnauthorizedException) {
            RideStateStore.setDriveBackupState(
                inProgress = false,
                note = "Drive sign-in expired — tap Back Up to Drive Now",
            )
            RideStateStore.log("SYS", unauth.message ?: "Drive 401")
            Result.failure()
        } catch (http: DriveHttpException) {
            val msg = "Drive upload HTTP ${http.statusCode} (will retry)"
            RideStateStore.setDriveBackupState(inProgress = false, note = msg)
            RideStateStore.log("SYS", "${http.message}")
            if (http.statusCode in 400..499 && http.statusCode != 429 && http.statusCode != 408) {
                Result.failure()
            } else {
                Result.retry()
            }
        } catch (t: Throwable) {
            RideStateStore.setDriveBackupState(
                inProgress = false,
                note = "Drive upload retry: ${t.message ?: "network error"}",
            )
            Result.retry()
        } finally {
            zipFile.delete()
            tripsFile.delete()
            fuelFile.delete()
        }
    }

    companion object {
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_FORCED = "forced"
    }
}

object GoogleDriveSyncScheduler {

    const val DEBUG_SHA1 = "7B:4A:DA:EC:B3:77:65:2C:1A:5B:40:07:F5:10:7E:0D:DC:D4:01:74"
    private const val WORK_IMMEDIATE = "jupiter_drive_immediate_backup"
    private const val WORK_PERIODIC = "jupiter_drive_periodic_backup"

    fun buildAuthorizationRequest(): AuthorizationRequest =
        AuthorizationRequest.Builder()
            .setRequestedScopes(listOf(Scope(GoogleDriveRestClient.SCOPE_DRIVE_FILE)))
            .build()

    fun enqueuePostRideBackup(
        context: Context,
        accessToken: String? = null,
        force: Boolean = false,
    ) {
        val enabled = force || RideStateStore.state.value.settings.driveAutoBackupEnabled
        if (!enabled) return

        val data = Data.Builder()
            .putBoolean(GoogleDriveBackupWorker.KEY_FORCED, force)
            .apply {
                if (!accessToken.isNullOrBlank()) {
                    putString(GoogleDriveBackupWorker.KEY_ACCESS_TOKEN, accessToken)
                }
            }
            .build()

        val req = OneTimeWorkRequestBuilder<GoogleDriveBackupWorker>()
            .setInputData(data)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()

        RideStateStore.setDriveBackupState(
            inProgress = false,
            note = if (force) "Queued Google Drive backup..." else "Post-ride Drive backup queued",
        )
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            WORK_IMMEDIATE,
            ExistingWorkPolicy.REPLACE,
            req,
        )
    }

    fun syncPeriodicBackup(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_PERIODIC)
            return
        }
        val req = PeriodicWorkRequestBuilder<GoogleDriveBackupWorker>(24L, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5L, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(
            WORK_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            req,
        )
    }

    fun restoreLatestFromDrive(
        context: Context,
        accessToken: String,
    ): FuelioSyncReport {
        val settings = RideStateStore.state.value.settings
        val tmpZip = File(context.cacheDir, "drive_restore_${System.currentTimeMillis()}.zip")
        return try {
            val client = GoogleDriveRestClient()
            val meta = client.downloadLatestZip(
                accessToken = accessToken,
                cachedFolderId = settings.driveFolderId,
                cachedZipFileId = settings.driveZipFileId,
                destFile = tmpZip,
            ) ?: error("No backup found in Google Drive folder '${GoogleDriveRestClient.BACKUP_FOLDER_NAME}'")

            val rep = FuelioSyncManager.importCombinedBackupZipFile(context, tmpZip)
            RideStateStore.recordFuelioSyncReport(context, rep)
            RideStateStore.updateSettings(context) { cur ->
                cur.copy(
                    driveAutoBackupEnabled = true,
                    driveZipFileId = meta.id,
                )
            }
            MaintenanceReminderScheduler.evaluateAndSchedule(context)
            rep
        } finally {
            tmpZip.delete()
        }
    }

    fun formatAuthError(statusCode: Int, rawMessage: String?): String = when (statusCode) {
        10, 12500 ->
            "OAuth client not configured (code $statusCode). Add Android OAuth Client in Google Cloud Console: pkg=dev.jupiter.xonnect SHA1=$DEBUG_SHA1"
        16 ->
            "Google Drive sign-in canceled"
        else ->
            "Google Drive auth failed (code $statusCode): ${rawMessage ?: "unknown"}"
    }
}
