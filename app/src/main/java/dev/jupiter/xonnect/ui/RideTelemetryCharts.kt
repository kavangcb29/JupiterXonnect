package dev.jupiter.xonnect.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.jupiter.xonnect.data.MultiRideChartData
import dev.jupiter.xonnect.data.RideChartAnalyzer
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.data.RideTelemetryChartData
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private enum class MultiTrendCategory(val label: String) {
    SPEED("Avg & Top Speed"),
    ECONOMY("IFE vs AFE"),
    THROTTLE("Throttle"),
    STANDING("Standing & iSS"),
    TEMP("Engine Temp"),
}

private enum class RideGraphCategory(val label: String) {
    SPEED_STANDING("Speed & Standing"),
    FUEL_ECONOMY("IFE & AFE"),
    THROTTLE_TOP("Throttle & Peaks"),
    INSIGHTS("Sweet Spot & Health"),
}

data class ChartSeriesSpec(
    val label: String,
    val values: List<Float>,
    val color: Color,
    val unit: String = "",
    val fillArea: Boolean = false,
)

/**
 * Embedded multi-ride trends card on the Trips & Fuel tab summarizing Avg Speed, Top Speed,
 * Standing/iSS stops, IFE vs AFE mileage, Throttle input, and Peak Engine Temps across recent rides.
 */
@Composable
fun MultiRideTrendsCard(rides: List<RideRecord>) {
    val trendData: MultiRideChartData = remember(rides) {
        RideChartAnalyzer.buildMultiRideTrends(rides, maxRides = 14)
    }
    var selected by remember { mutableStateOf(MultiTrendCategory.SPEED) }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Ride Analytics Graphs (${trendData.rideLabels.size} recent rides)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MultiTrendCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selected == cat,
                        onClick = { selected = cat },
                        label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            if (trendData.rideLabels.isEmpty()) {
                Text(
                    text = "Complete a ride to unlock multi-ride speed, mileage, throttle, and standing graphs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8),
                )
            } else {
                when (selected) {
                    MultiTrendCategory.SPEED -> {
                        val avgAll = trendData.avgSpeedsKph.average().takeIf { !it.isNaN() } ?: 0.0
                        val peakAll = trendData.topSpeedsKph.maxOrNull() ?: 0f
                        InteractiveLineChart(
                            title = "Average Speed vs Top Speed",
                            subtitle = "Overall avg ${"%.1f".format(Locale.US, avgAll)} km/h • All-time peak ${peakAll.roundToInt()} km/h",
                            xLabels = trendData.rideLabels,
                            series = listOf(
                                ChartSeriesSpec("Top Speed", trendData.topSpeedsKph, Color(0xFFF97316), "km/h", fillArea = true),
                                ChartSeriesSpec("Moving Est.", trendData.movingSpeedIndexKph, Color(0xFF38BDF8), "km/h"),
                                ChartSeriesSpec("Avg Speed", trendData.avgSpeedsKph, Color(0xFF34D399), "km/h"),
                            ),
                            minYFloor = 0f,
                        )
                    }
                    MultiTrendCategory.ECONOMY -> {
                        InteractiveLineChart(
                            title = "Instantaneous (Trip IFE) vs Average (AFE) Mileage",
                            subtitle = "Trip IFE tracks live ride economy vs older cluster AFE baseline",
                            xLabels = trendData.rideLabels,
                            series = listOf(
                                ChartSeriesSpec("IFE (Trip)", trendData.ifeKmpl, Color(0xFF34D399), "km/L", fillArea = true),
                                ChartSeriesSpec("AFE (Cluster)", trendData.afeKmpl, Color(0xFF60A5FA), "km/L"),
                            ),
                            minYFloor = 0f,
                        )
                    }
                    MultiTrendCategory.THROTTLE -> {
                        InteractiveLineChart(
                            title = "Throttle Input (Avg & Peak %)",
                            subtitle = "Peak & mean TPS opening across recent rides",
                            xLabels = trendData.rideLabels,
                            series = listOf(
                                ChartSeriesSpec("Peak Thr", trendData.maxThrottlePct, Color(0xFFF59E0B), "%", fillArea = true),
                                ChartSeriesSpec("Avg Thr", trendData.avgThrottlePct, Color(0xFFA78BFA), "%"),
                            ),
                            minYFloor = 0f,
                            maxYCeil = 100f,
                        )
                    }
                    MultiTrendCategory.STANDING -> {
                        InteractiveLineChart(
                            title = "Standing / Idle Stops & Moving Speed Gap",
                            subtitle = "iSS auto-stops per ride vs Moving-vs-Avg speed spread",
                            xLabels = trendData.rideLabels,
                            series = listOf(
                                ChartSeriesSpec("Moving Spd", trendData.movingSpeedIndexKph, Color(0xFF38BDF8), "km/h", fillArea = true),
                                ChartSeriesSpec("Avg Spd", trendData.avgSpeedsKph, Color(0xFF34D399), "km/h"),
                                ChartSeriesSpec("iSS Stops", trendData.issStopsPerRide, Color(0xFFF43F5E), "stops"),
                            ),
                            minYFloor = 0f,
                        )
                    }
                    MultiTrendCategory.TEMP -> {
                        InteractiveLineChart(
                            title = "Peak Engine Temperature per Ride",
                            subtitle = "Dashed line marks 115°C air-cooled caution threshold",
                            xLabels = trendData.rideLabels,
                            series = listOf(
                                ChartSeriesSpec("Max Eng °C", trendData.maxEngineTempC, Color(0xFFFB7185), "°C", fillArea = true),
                            ),
                            referenceLineValue = 115f,
                            referenceLineLabel = "115°C",
                            referenceLineColor = Color(0xFFF59E0B),
                            minYFloor = 20f,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full-screen/large modal telemetry graph suite for a single ride's 1 Hz CSV log.
 */
@Composable
fun RideGraphsDialog(
    ride: RideRecord,
    onDismiss: () -> Unit,
) {
    var chartData by remember(ride.id, ride.csvLogPath) { mutableStateOf<RideTelemetryChartData?>(null) }
    var loading by remember(ride.id, ride.csvLogPath) { mutableStateOf(true) }
    var category by remember { mutableStateOf(RideGraphCategory.SPEED_STANDING) }

    LaunchedEffect(ride.id, ride.csvLogPath) {
        loading = true
        chartData = withContext(Dispatchers.IO) {
            RideChartAnalyzer.loadFromCsvFile(ride.csvLogPath, targetBuckets = 72)
        }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxSize().padding(12.dp),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${ride.title} • Telemetry Graphs",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${"%.2f".format(Locale.US, ride.distanceKm)} km • Avg ${"%.1f".format(Locale.US, ride.avgSpeedKph)} km/h • Max ${ride.maxSpeedKph} km/h",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close graphs")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RideGraphCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                HorizontalDivider(color = Color(0xFF1E293B))

                when {
                    loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Parsing 1 Hz ride CSV telemetry...", color = Color(0xFF94A3B8))
                        }
                    }
                    chartData == null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "1 Hz CSV log not found for this ride. Summary trends remain available on the main Trips & Fuel chart card.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8),
                            )
                        }
                    }
                    else -> {
                        val d = chartData!!
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (category) {
                                RideGraphCategory.SPEED_STANDING -> {
                                    InteractiveLineChart(
                                        title = "Speed vs Running Average Speed & Top Speed",
                                        subtitle = "Overall Avg ${"%.1f".format(Locale.US, d.overallAvgSpeedKph)} • Moving Avg ${"%.1f".format(Locale.US, d.movingAvgSpeedKph)} • Peak ${d.topSpeedKph} km/h",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("Speed", d.speedKph, Color(0xFF38BDF8), "km/h", fillArea = true),
                                            ChartSeriesSpec("Avg Speed", d.runningAvgSpeedKph, Color(0xFF34D399), "km/h"),
                                            ChartSeriesSpec("Top Spd", d.topSpeedEnvelopeKph, Color(0xFFF97316), "km/h"),
                                        ),
                                        highlightMasks = d.standingSharePerBucket,
                                        minYFloor = 0f,
                                    )

                                    InteractiveLineChart(
                                        title = "Standing Speed / Idle Timeline (0 km/h %)",
                                        subtitle = "Stationary ${d.standingSeconds / 60}m ${d.standingSeconds % 60}s (${"%.1f".format(Locale.US, d.standingPct)}%) vs Moving ${d.movingSeconds / 60}m ${d.movingSeconds % 60}s",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("Standing %", d.standingSharePerBucket, Color(0xFFF43F5E), "%", fillArea = true),
                                        ),
                                        minYFloor = 0f,
                                        maxYCeil = 100f,
                                    )

                                    BarDistributionCard(
                                        title = "Speed Zone Time Share (Standing vs Moving)",
                                        subtitle = "Where your ride minutes were spent",
                                        labels = listOf("Stand 0", "Crawl 1-15", "Eco 16-45", "Fast 46+"),
                                        values = listOf(d.standingPct, d.crawlingPct, d.ecoCruisePct, d.fastPct),
                                        colors = listOf(Color(0xFFF43F5E), Color(0xFFF59E0B), Color(0xFF34D399), Color(0xFF38BDF8)),
                                        unit = "%",
                                    )
                                }

                                RideGraphCategory.FUEL_ECONOMY -> {
                                    InteractiveLineChart(
                                        title = "Instantaneous (IFE) vs Average (AFE) Fuel Economy",
                                        subtitle = "Avg IFE ${"%.1f".format(Locale.US, d.avgIfeKmpl)} km/L • Best IFE ${"%.0f".format(Locale.US, d.bestIfeKmpl)} • Cluster AFE ${"%.0f".format(Locale.US, d.latestAfeKmpl)} km/L",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("IFE", d.ifeKmpl, Color(0xFF34D399), "km/L", fillArea = true),
                                            ChartSeriesSpec("AFE", d.afeKmpl, Color(0xFF60A5FA), "km/L"),
                                        ),
                                        minYFloor = 0f,
                                    )

                                    BarDistributionCard(
                                        title = "Suggested Insight: Speed-to-Economy Sweet Spot",
                                        subtitle = "Real-world Avg IFE (km/L) achieved in each speed band",
                                        labels = d.speedBandLabels,
                                        values = d.speedBandIfeKmpl,
                                        colors = listOf(
                                            Color(0xFFF59E0B),
                                            Color(0xFF34D399),
                                            Color(0xFF10B981),
                                            Color(0xFF38BDF8),
                                            Color(0xFFF97316),
                                        ),
                                        unit = "km/L",
                                    )
                                }

                                RideGraphCategory.THROTTLE_TOP -> {
                                    InteractiveLineChart(
                                        title = "Throttle Input Trace (%)",
                                        subtitle = "Avg ${"%.1f".format(Locale.US, d.avgThrottlePct)}% • Max ${"%.1f".format(Locale.US, d.maxThrottlePct)}% • Coasting (0% thr moving): ${"%.1f".format(Locale.US, d.coastingMovingPct)}%",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("Throttle", d.throttlePct, Color(0xFFF59E0B), "%", fillArea = true),
                                        ),
                                        minYFloor = 0f,
                                        maxYCeil = 100f,
                                    )

                                    InteractiveLineChart(
                                        title = "Top Speed Progression & Speed vs Throttle",
                                        subtitle = "Peak ${d.topSpeedKph} km/h alongside TPS input",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("Top Spd", d.topSpeedEnvelopeKph, Color(0xFFF97316), "km/h"),
                                            ChartSeriesSpec("Speed", d.speedKph, Color(0xFF38BDF8), "km/h", fillArea = true),
                                            ChartSeriesSpec("Throttle", d.throttlePct, Color(0xFFF59E0B), "%"),
                                        ),
                                        minYFloor = 0f,
                                    )
                                }

                                RideGraphCategory.INSIGHTS -> {
                                    InteractiveLineChart(
                                        title = "Suggested: Engine & Intake Thermal Curve",
                                        subtitle = "Tracks cylinder head heat-soak & airbox cooling vs 115°C caution line",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("Engine °C", d.engineTempC, Color(0xFFFB7185), "°C", fillArea = true),
                                            ChartSeriesSpec("Intake °C", d.intakeTempC, Color(0xFF38BDF8), "°C"),
                                        ),
                                        referenceLineValue = 115f,
                                        referenceLineLabel = "115°C",
                                        referenceLineColor = Color(0xFFF59E0B),
                                        minYFloor = 20f,
                                    )

                                    InteractiveLineChart(
                                        title = "Suggested: Battery & ISG Charging Voltage",
                                        subtitle = "Key-off capacitor drops <9V filtered; healthy charge holds 13.5–14.5V",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("Battery V", d.batteryV, Color(0xFF34D399), "V", fillArea = true),
                                        ),
                                        referenceLineValue = 12.6f,
                                        referenceLineLabel = "12.6V",
                                        referenceLineColor = Color(0xFF94A3B8),
                                        minYFloor = 10.5f,
                                        maxYCeil = 15.5f,
                                    )

                                    InteractiveLineChart(
                                        title = "Suggested: Engine RPM & CVT Response",
                                        subtitle = "Inspects clutch engagement (~2100 RPM) & highway cruising RPM",
                                        xLabels = d.bucketLabels,
                                        series = listOf(
                                            ChartSeriesSpec("RPM", d.rpmSeries, Color(0xFFA78BFA), "rpm", fillArea = true),
                                        ),
                                        minYFloor = 0f,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable interactive dark-theme line/area chart with scrub-to-inspect crosshair.
 */
@Composable
fun InteractiveLineChart(
    title: String,
    subtitle: String,
    xLabels: List<String>,
    series: List<ChartSeriesSpec>,
    highlightMasks: List<Float> = emptyList(),
    referenceLineValue: Float? = null,
    referenceLineLabel: String = "",
    referenceLineColor: Color = Color(0xFFF59E0B),
    minYFloor: Float? = null,
    maxYCeil: Float? = null,
) {
    var inspectedIndex by remember(series) { mutableIntStateOf(-1) }
    val allVals = series.flatMap { it.values }
    val rawMin = allVals.minOrNull() ?: 0f
    val rawMax = max(allVals.maxOrNull() ?: 1f, referenceLineValue ?: 0f)
    val minY = minYFloor?.let { minOf(it, rawMin) } ?: rawMin
    val span = max(1f, (maxYCeil?.let { max(it, rawMax) } ?: rawMax) - minY)
    val maxY = minY + span
    val count = series.maxOfOrNull { it.values.size } ?: 0

    Card(
        colors = CardDefaults.cardColors(containerColor = CockpitPalette.CardSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, CockpitPalette.BorderSubtle),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Color(0xFFF8FAFC))
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))

            // Legend
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                series.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(s.color))
                        Text(s.label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
                    }
                }
            }

            if (count == 0) {
                Text("No points to plot.", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                return@Column
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
                    .background(CockpitPalette.OledBlack, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(count) {
                            detectTapGestures { pos ->
                                if (count > 0 && size.width > 0) {
                                    val idx = ((pos.x / size.width.toFloat()) * (count - 1)).roundToInt()
                                        .coerceIn(0, count - 1)
                                    inspectedIndex = idx
                                }
                            }
                        }
                        .pointerInput(count) {
                            detectHorizontalDragGestures(
                                onDragEnd = {},
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    if (count > 0 && size.width > 0) {
                                        val idx = ((change.position.x / size.width.toFloat()) * (count - 1)).roundToInt()
                                            .coerceIn(0, count - 1)
                                        inspectedIndex = idx
                                    }
                                },
                            )
                        },
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@Canvas

                    fun yFor(v: Float): Float =
                        h - (((v - minY) / (maxY - minY)).coerceIn(0f, 1f) * h)

                    fun xFor(i: Int, n: Int): Float =
                        if (n <= 1) w / 2f else (i.toFloat() / (n - 1).toFloat()) * w

                    // Optional standing background shading
                    if (highlightMasks.size == count && count > 1) {
                        val stepW = w / (count - 1).toFloat()
                        highlightMasks.forEachIndexed { idx, pct ->
                            if (pct >= 50f) {
                                val cx = xFor(idx, count)
                                drawRect(
                                    color = Color(0xFFF43F5E).copy(alpha = 0.14f),
                                    topLeft = Offset((cx - stepW / 2f).coerceAtLeast(0f), 0f),
                                    size = Size(stepW, h),
                                )
                            }
                        }
                    }

                    // Horizontal grid lines
                    for (g in 0..3) {
                        val gy = (h * g) / 3f
                        drawLine(
                            color = Color(0xFF1E293B),
                            start = Offset(0f, gy),
                            end = Offset(w, gy),
                            strokeWidth = 1f,
                        )
                    }

                    // Reference dashed line
                    referenceLineValue?.let { refVal ->
                        if (refVal in minY..maxY) {
                            val ry = yFor(refVal)
                            drawLine(
                                color = referenceLineColor.copy(alpha = 0.7f),
                                start = Offset(0f, ry),
                                end = Offset(w, ry),
                                strokeWidth = 2f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                            )
                        }
                    }

                    // Series paths + area fill
                    series.forEach { spec ->
                        val vals = spec.values
                        if (vals.isEmpty()) return@forEach
                        val strokePath = Path()
                        val fillPath = Path()
                        vals.forEachIndexed { i, v ->
                            val x = xFor(i, vals.size)
                            val y = yFor(v)
                            if (i == 0) {
                                strokePath.moveTo(x, y)
                                fillPath.moveTo(x, h)
                                fillPath.lineTo(x, y)
                            } else {
                                strokePath.lineTo(x, y)
                                fillPath.lineTo(x, y)
                            }
                        }
                        if (spec.fillArea && vals.size > 1) {
                            fillPath.lineTo(xFor(vals.lastIndex, vals.size), h)
                            fillPath.close()
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(spec.color.copy(alpha = 0.28f), spec.color.copy(alpha = 0.02f)),
                                ),
                            )
                        }
                        if (vals.size > 1) {
                            drawPath(
                                path = strokePath,
                                color = spec.color,
                                style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        } else {
                            drawCircle(color = spec.color, radius = 6f, center = Offset(xFor(0, 1), yFor(vals[0])))
                        }
                    }

                    // Inspected scrub line + dots
                    if (inspectedIndex in 0 until count) {
                        val ix = xFor(inspectedIndex, count)
                        drawLine(
                            color = Color(0xFFE2E8F0).copy(alpha = 0.55f),
                            start = Offset(ix, 0f),
                            end = Offset(ix, h),
                            strokeWidth = 1.5f,
                        )
                        series.forEach { spec ->
                            val v = spec.values.getOrNull(inspectedIndex) ?: return@forEach
                            drawCircle(
                                color = spec.color,
                                radius = 5.5f,
                                center = Offset(xFor(inspectedIndex, spec.values.size), yFor(v)),
                            )
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "Range: ${formatChartNum(minY)} .. ${formatChartNum(maxY)}" +
                        if (referenceLineLabel.isNotBlank()) " • Ref $referenceLineLabel" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF64748B),
                    fontFamily = FontFamily.Monospace,
                )
                val xEnd = xLabels.lastOrNull().orEmpty()
                val xStart = xLabels.firstOrNull().orEmpty()
                Text(
                    text = "$xStart -> $xEnd",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF64748B),
                    fontFamily = FontFamily.Monospace,
                )
            }

            if (inspectedIndex in 0 until count) {
                val label = xLabels.getOrNull(inspectedIndex) ?: "#${inspectedIndex + 1}"
                val readout = series.joinToString("  •  ") { spec ->
                    val v = spec.values.getOrNull(inspectedIndex)
                    "${spec.label}: ${v?.let { formatChartNum(it) } ?: "—"} ${spec.unit}".trim()
                }
                Text(
                    text = "[$label] $readout",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF7DD3FC),
                )
            } else {
                Text(
                    text = "Tap or drag across the graph to inspect exact values",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF64748B),
                )
            }
        }
    }
}

@Composable
internal fun BarDistributionCard(
    title: String,
    subtitle: String,
    labels: List<String>,
    values: List<Float>,
    colors: List<Color>,
    unit: String,
) {
    val maxVal = max(1f, values.maxOrNull() ?: 1f)
    Card(
        colors = CardDefaults.cardColors(containerColor = CockpitPalette.CardSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, CockpitPalette.BorderSubtle),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Color(0xFFF8FAFC))
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .background(CockpitPalette.OledBlack, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val n = labels.size.coerceAtLeast(1)
                    val slotW = size.width / n.toFloat()
                    val barW = slotW * 0.56f
                    values.forEachIndexed { idx, v ->
                        val frac = (v / maxVal).coerceIn(0f, 1f)
                        val barH = max(4f, size.height * frac)
                        val left = idx * slotW + (slotW - barW) / 2f
                        val top = size.height - barH
                        drawRoundRect(
                            color = colors.getOrElse(idx) { Color(0xFF38BDF8) },
                            topLeft = Offset(left, top),
                            size = Size(barW, barH),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f),
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                labels.forEachIndexed { idx, lbl ->
                    val v = values.getOrNull(idx) ?: 0f
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${formatChartNum(v)}${if (unit == "%") "%" else ""}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = colors.getOrElse(idx) { Color(0xFFF8FAFC) },
                        )
                        Text(lbl, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8), maxLines = 1)
                    }
                }
            }
            if (unit != "%") {
                Text("Values in $unit", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
            }
        }
    }
}

private fun formatChartNum(v: Float): String {
    val roundedInt = v.roundToInt()
    return if (kotlin.math.abs(v - roundedInt.toFloat()) < 0.05f) {
        roundedInt.toString()
    } else {
        "%.1f".format(Locale.US, v)
    }
}
