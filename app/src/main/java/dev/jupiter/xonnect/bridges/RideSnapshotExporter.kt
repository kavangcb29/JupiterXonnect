package dev.jupiter.xonnect.bridges

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.FileProvider
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import dev.jupiter.xonnect.state.RideStateStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates a shareable PNG ride & ECU diagnostic card (the JupiterXonnect implementation of the
 * SmartXonnect `captureScreenshot` / `0x11` byte-17 cluster snapshot workflow).
 */
object RideSnapshotExporter {

    private const val WIDTH = 1080
    private const val HEIGHT = 1320

    fun saveSnapshot(
        context: Context,
        telemetry: JupiterTelemetryState,
        scooterName: String,
    ): Pair<File, Uri>? = runCatching {
        val dir = File(context.cacheDir, "snapshots").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "jupiter_ecu_snapshot_$stamp.png")
        val latest = File(dir, "screenshot.png")

        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        drawCard(Canvas(bmp), telemetry, scooterName)

        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        FileOutputStream(latest).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", latest)
        RideStateStore.recordSnapshot(file.absolutePath)
        RideStateStore.log("SYS", "ECU Snapshot PNG saved (${file.name})")
        file to uri
    }.onFailure {
        RideStateStore.log("SYS", "ECU Snapshot export failed: ${it.message}")
    }.getOrNull()

    fun shareSnapshot(context: Context, uri: Uri) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "JupiterXonnect Ride & ECU Snapshot")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(share, "Share Ride & ECU Snapshot").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    /**
     * Generates a shareable PNG summary card for any persisted [RideRecord] in Ride History.
     */
    fun saveRideSummaryCard(
        context: Context,
        ride: RideRecord,
    ): Pair<File, Uri>? = runCatching {
        val dir = File(context.cacheDir, "snapshots").apply { mkdirs() }
        val file = File(dir, "jupiter_ride_card_${ride.id}.png")
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)

        val dateStr = SimpleDateFormat("MMM dd, yyyy • HH:mm", Locale.US).format(Date(ride.startTimeMs))
        val durMin = ride.durationSec / 60L
        val durSec = ride.durationSec % 60L
        val durLabel = if (durMin > 0) "${durMin}m ${durSec}s" else "${durSec}s"
        val rows = listOf(
            listOf(
                "Distance" to "%.2f km".format(Locale.US, ride.distanceKm),
                "Duration" to durLabel,
                "Est. Cost" to "Rs %.2f".format(Locale.US, ride.estimatedCostInr),
            ),
            listOf(
                "Avg / Max Spd" to "%.1f / %d".format(Locale.US, ride.avgSpeedKph, ride.maxSpeedKph),
                "Avg / Max RPM" to "${ride.avgRpm} / ${ride.maxRpm}",
                "Max Throttle" to "%.1f%%".format(Locale.US, ride.maxThrottlePct),
            ),
            listOf(
                "Trip IFE" to (ride.avgIfeKmpl?.let { "%.1f km/L".format(Locale.US, it) } ?: "%.1f km/L".format(Locale.US, ride.fuelEfficiencyKmplUsed)),
                "Cluster AFE" to (ride.avgAfeKmpl?.let { "%.1f km/L".format(Locale.US, it) } ?: "—"),
                "Fuel Used" to "%.2f L".format(Locale.US, ride.estimatedFuelLiters),
            ),
            listOf(
                "Eng Min / Avg" to "${ride.minEngineTempC ?: "—"} / ${ride.avgEngineTempC?.let { "%.0f".format(Locale.US, it) } ?: "—"}°C",
                "Eng Max / Raw" to "${ride.maxEngineTempC ?: "—"}°C / ${ride.maxEngineTempRaw ?: "—"}",
                "Intake Min/Max" to "${ride.minIntakeTempC ?: "—"}..${ride.maxIntakeTempC ?: "—"}°C",
            ),
            listOf(
                "iSS Stops" to if (ride.issDurationDelta > 0) "${ride.issStopCountDelta} (${ride.issDurationDelta}s)" else "${ride.issStopCountDelta}",
                "Battery Avg/Max" to "${ride.avgBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"} / ${ride.maxBatteryV?.let { "%.1f".format(Locale.US, it) } ?: "—"}V",
                "Health" to ride.engineConditionHeadline,
            ),
            listOf(
                "Eco / Power" to "${ride.ecoFrames} / ${ride.powerFrames}",
                "Samples" to "${ride.sampleCount}",
                "Scooter" to ride.scooterName.take(12),
            ),
        )
        drawTileCard(Canvas(bmp), ride.title, dateStr, rows)
        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        file to uri
    }.onFailure {
        RideStateStore.log("SYS", "Ride card export failed: ${it.message}")
    }.getOrNull()

    private fun drawCard(c: Canvas, t: JupiterTelemetryState, scooterName: String) {
        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val rows = listOf(
            listOf(
                "Speed" to (t.speedKph?.let { "$it km/h" } ?: "—"),
                "Engine RPM" to (t.engineRpm?.toString() ?: "—"),
                "Throttle" to (t.throttlePercent?.let { "%.1f%%".format(it) } ?: "—"),
            ),
            listOf(
                "Odometer" to (t.odometerKm?.let { "%.1f km".format(it) } ?: "—"),
                "Trip F" to (t.tripFKm?.let { "%.1f km".format(it) } ?: "—"),
                "DTE / AFE" to "${t.distanceToEmptyKm ?: "—"} km / ${t.averageFuelEconomyKmpl ?: "—"}",
            ),
            listOf(
                "Battery" to (t.batteryVoltage?.let { "%.1f V".format(it) } ?: "—"),
                "Engine Temp" to (t.engineTempC?.let { "$it°C (${t.engineTempRaw})" } ?: "—"),
                "Intake Temp" to (t.intakeAirTempC?.let { "$it°C (${t.intakeAirTempRaw})" } ?: "—"),
            ),
            listOf(
                "Fuel Inj Time" to (t.fuelInjectionTimeUs?.let { "$it us" } ?: "—"),
                "Engine Load" to (t.engineLoad?.toString() ?: "—"),
                "Inj Volume" to (t.fuelInjectionVolume?.toString() ?: "—"),
            ),
            listOf(
                "MIL Fault" to if (t.milCheckEngineOn) "ON (code ${t.milBlinkCode ?: "?"})" else "OK (${t.milBlinkCode ?: 0})",
                "ISG Code" to (t.isgBlinkCode?.toString() ?: "—"),
                "iSS Stops" to (t.issCount?.toString() ?: "—"),
            ),
            listOf(
                "Model / SW" to "${t.vehicleModelId ?: 163} / SW v${t.speedoSwVersion ?: 1}",
                "Theme / OTA" to "${t.clusterTheme ?: 2} / OTA ${t.otaStatus ?: "—"}",
                "Cap SS Bit" to (t.captureScreenshotFlag?.toString() ?: "0"),
            ),
        )
        drawTileCard(c, "JupiterXonnect ECU Snapshot", "$scooterName  •  $timeStr", rows)
    }

    private fun drawTileCard(
        c: Canvas,
        headerTitle: String,
        subtitle: String,
        rows: List<List<Pair<String, String>>>,
    ) {
        c.drawColor(Color.parseColor("#0B1220"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 50f
            isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            textSize = 30f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 25f
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 34f
            isFakeBoldText = true
        }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#131D31")
        }

        c.drawText(headerTitle, 56f, 92f, titlePaint)
        c.drawText(subtitle, 56f, 140f, subPaint)

        var y = 185f
        rows.forEach { row ->
            val cardRect = RectF(48f, y, WIDTH - 48f, y + 160f)
            c.drawRoundRect(cardRect, 24f, 24f, cardPaint)
            val colW = (WIDTH - 96f) / 3f
            row.forEachIndexed { idx, (k, v) ->
                val x = 76f + idx * colW
                c.drawText(k, x, y + 54f, labelPaint)
                c.drawText(v, x, y + 112f, valuePaint)
            }
            y += 180f
        }
    }
}
