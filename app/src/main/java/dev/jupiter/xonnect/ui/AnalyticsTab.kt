package dev.jupiter.xonnect.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jupiter.xonnect.data.AnalyticsPeriod
import dev.jupiter.xonnect.data.RideChartAnalyzer
import dev.jupiter.xonnect.data.RideRecord
import dev.jupiter.xonnect.state.AppUiState
import java.util.Locale
import kotlin.math.roundToInt

private enum class AnalyticsChartFocus(val label: String) {
    OVERVIEW("Distance & Speed"),
    ECONOMY("IFE vs AFE"),
    THROTTLE("Throttle"),
    STANDING("Standing & iSS"),
    THERMAL("Engine Temp"),
}

/**
 * Dedicated Analytics tab providing Per-Day, Weekly, and Monthly aggregated ride telemetry,
 * multi-period trend graphs, and 1-tap launchers for any ride's 1 Hz CSV telemetry sheet.
 */
@Composable
fun AnalyticsTab(state: AppUiState) {
    var period by remember { mutableStateOf(AnalyticsPeriod.DAILY) }
    var chartFocus by remember { mutableStateOf(AnalyticsChartFocus.OVERVIEW) }
    var graphTargetRide by remember { mutableStateOf<RideRecord?>(null) }
    var showAllCsvRides by remember { mutableStateOf(false) }

    val report = remember(state.rideHistory, period) {
        RideChartAnalyzer.buildPeriodAnalytics(state.rideHistory, period = period, maxBuckets = 12)
    }
    val chartData = remember(report) {
        RideChartAnalyzer.periodBucketsToChartData(report)
    }
    val allRidesWithCsv = remember(state.rideHistory) {
        state.rideHistory.filter { it.csvLogPath.isNotBlank() || it.sampleCount > 0 }
    }
    val ridesWithCsv = remember(allRidesWithCsv, showAllCsvRides) {
        if (showAllCsvRides) allRidesWithCsv else allRidesWithCsv.take(10)
    }
    val totalFuelLiters = remember(state.rideHistory) {
        state.rideHistory.sumOf { it.estimatedFuelLiters }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Period Switcher + Hero Summary
        item {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Ride Analytics",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${report.period.label} performance (${report.totalRides} rides • ${"%.1f".format(Locale.US, totalFuelLiters)} L est.)",
                            style = MaterialTheme.typography.labelSmall,
                            color = CockpitPalette.TextMuted,
                        )
                    }
                    StatusPillBadge(
                        text = "${report.buckets.size} ${period.label}",
                        accentColor = CockpitPalette.CyanPrimary,
                        containerColor = CockpitPalette.CyanContainer,
                    )
                }

                PillSegmentedSelector(
                    options = AnalyticsPeriod.entries,
                    selected = period,
                    labelOf = { it.label },
                    onSelect = { period = it },
                )

                if (report.totalRides > 0) {
                    val totalMin = report.totalDurationSec / 60L
                    val hrs = totalMin / 60L
                    val mins = totalMin % 60L
                    val durText = if (hrs > 0) "${hrs}h ${mins}m" else "${mins}m"

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CockpitMetricTile(
                            label = "Total Distance",
                            value = "%.2f km".format(Locale.US, report.totalDistanceKm),
                            modifier = Modifier.weight(1f),
                            valueColor = CockpitPalette.CyanPrimary,
                        )
                        CockpitMetricTile(
                            label = "Est. Cost",
                            value = "Rs %.2f".format(Locale.US, report.totalCostInr),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CockpitMetricTile(
                            label = "Avg / Top Speed",
                            value = "${"%.1f".format(Locale.US, report.weightedAvgSpeedKph)} / ${report.overallTopSpeedKph.roundToInt()} km/h",
                            modifier = Modifier.weight(1f),
                        )
                        CockpitMetricTile(
                            label = "Avg Economy",
                            value = "%.1f km/L".format(Locale.US, report.avgEconomyKmpl),
                            modifier = Modifier.weight(1f),
                            valueColor = CockpitPalette.Emerald,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CockpitMetricTile(
                            label = "Ride Time",
                            value = durText,
                            modifier = Modifier.weight(1f),
                        )
                        CockpitMetricTile(
                            label = "iSS Stops",
                            value = "${report.totalIssStops} stops",
                            modifier = Modifier.weight(1f),
                            valueColor = CockpitPalette.Coral,
                        )
                    }
                } else {
                    Text(
                        text = "Connect to your Jupiter 125 and complete a ride to populate Daily, Weekly, and Monthly telemetry analytics.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CockpitPalette.TextMuted,
                    )
                }
            }
        }

        // 2. Period Charts Card (Filter Chips + Graphs)
        if (report.buckets.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AnalyticsChartFocus.entries.forEach { focus ->
                            FilterChip(
                                selected = chartFocus == focus,
                                onClick = { chartFocus = focus },
                                label = { Text(focus.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }

                    when (chartFocus) {
                        AnalyticsChartFocus.OVERVIEW -> {
                            BarDistributionCard(
                                title = "Distance per ${period.label}",
                                subtitle = "Kilometers ridden in each ${period.label.lowercase()} bucket",
                                labels = report.buckets.map { it.label }.takeLast(6),
                                values = report.buckets.map { it.distanceKm.toFloat() }.takeLast(6),
                                colors = List(6) { CockpitPalette.CyanPrimary },
                                unit = "km",
                            )
                            InteractiveLineChart(
                                title = "Average Speed vs Top Speed (${period.label})",
                                subtitle = "Weighted Avg Speed vs Moving Speed Est. vs Peak Speed",
                                xLabels = chartData.rideLabels,
                                series = listOf(
                                    ChartSeriesSpec("Top Speed", chartData.topSpeedsKph, Color(0xFFF97316), "km/h", fillArea = true),
                                    ChartSeriesSpec("Moving Est.", chartData.movingSpeedIndexKph, CockpitPalette.CyanPrimary, "km/h"),
                                    ChartSeriesSpec("Avg Speed", chartData.avgSpeedsKph, CockpitPalette.Emerald, "km/h"),
                                ),
                                minYFloor = 0f,
                            )
                        }
                        AnalyticsChartFocus.ECONOMY -> {
                            InteractiveLineChart(
                                title = "IFE vs AFE Fuel Economy (${period.label})",
                                subtitle = "Trip Instantaneous Fuel Economy vs Cluster Average FE",
                                xLabels = chartData.rideLabels,
                                series = listOf(
                                    ChartSeriesSpec("IFE (Trip)", chartData.ifeKmpl, CockpitPalette.Emerald, "km/L", fillArea = true),
                                    ChartSeriesSpec("AFE (Cluster)", chartData.afeKmpl, CockpitPalette.CyanPrimary, "km/L"),
                                ),
                                minYFloor = 0f,
                            )
                            BarDistributionCard(
                                title = "Estimated Fuel Spend per ${period.label}",
                                subtitle = "Rupees spent per period",
                                labels = report.buckets.map { it.label }.takeLast(6),
                                values = report.buckets.map { it.costInr.toFloat() }.takeLast(6),
                                colors = List(6) { CockpitPalette.Amber },
                                unit = "INR",
                            )
                        }
                        AnalyticsChartFocus.THROTTLE -> {
                            InteractiveLineChart(
                                title = "Throttle Input (${period.label})",
                                subtitle = "Peak & duration-weighted average TPS %",
                                xLabels = chartData.rideLabels,
                                series = listOf(
                                    ChartSeriesSpec("Peak Thr", chartData.maxThrottlePct, CockpitPalette.Amber, "%", fillArea = true),
                                    ChartSeriesSpec("Avg Thr", chartData.avgThrottlePct, Color(0xFFA78BFA), "%"),
                                ),
                                minYFloor = 0f,
                                maxYCeil = 100f,
                            )
                        }
                        AnalyticsChartFocus.STANDING -> {
                            InteractiveLineChart(
                                title = "Standing Speed Proxy & iSS Stops (${period.label})",
                                subtitle = "Moving speed spread vs i-Touchstart idle auto-stops",
                                xLabels = chartData.rideLabels,
                                series = listOf(
                                    ChartSeriesSpec("Moving Spd", chartData.movingSpeedIndexKph, CockpitPalette.CyanPrimary, "km/h", fillArea = true),
                                    ChartSeriesSpec("Avg Spd", chartData.avgSpeedsKph, CockpitPalette.Emerald, "km/h"),
                                    ChartSeriesSpec("iSS Stops", chartData.issStopsPerRide, CockpitPalette.Coral, "stops"),
                                ),
                                minYFloor = 0f,
                            )
                        }
                        AnalyticsChartFocus.THERMAL -> {
                            InteractiveLineChart(
                                title = "Peak Engine Temperature (${period.label})",
                                subtitle = "Dashed amber line marks 115°C air-cooled caution threshold",
                                xLabels = chartData.rideLabels,
                                series = listOf(
                                    ChartSeriesSpec("Max Eng °C", chartData.maxEngineTempC, CockpitPalette.Coral, "°C", fillArea = true),
                                ),
                                referenceLineValue = 115f,
                                referenceLineLabel = "115°C",
                                referenceLineColor = CockpitPalette.Amber,
                                minYFloor = 20f,
                            )
                        }
                    }
                }
            }

            // 3. Period Breakdown Table Card
            item {
                CockpitCard {
                    Text(
                        text = "${period.label} Breakdown",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    report.buckets.reversed().forEach { bucket ->
                        Surface(
                            color = CockpitPalette.TileSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(bucket.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "${bucket.rideCount} ride(s) • ${bucket.issStops} iSS • Max ${bucket.topSpeedKph.roundToInt()} km/h",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CockpitPalette.TextMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "%.2f km".format(Locale.US, bucket.distanceKm),
                                        style = tabularMonoStyle(MaterialTheme.typography.labelLarge, CockpitPalette.CyanPrimary),
                                    )
                                    Text(
                                        text = "${"%.1f".format(Locale.US, bucket.avgIfeKmpl)} km/L • Rs ${"%.2f".format(Locale.US, bucket.costInr)}",
                                        style = tabularMonoStyle(MaterialTheme.typography.labelSmall, CockpitPalette.Emerald),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. 1 Hz Per-Ride Deep-Dive Graph Launcher
        if (allRidesWithCsv.isNotEmpty()) {
            item {
                CockpitCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Inspect 1 Hz Ride Graphs (${allRidesWithCsv.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (allRidesWithCsv.size > 10) {
                            TextButton(onClick = { showAllCsvRides = !showAllCsvRides }) {
                                Text(
                                    text = if (showAllCsvRides) "Recent 10" else "Show All (${allRidesWithCsv.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                    Text(
                        text = "Tap any ride to inspect 1 Hz Speed, Running Avg, Standing Time, IFE vs AFE, Throttle, Top Speeds & Thermal curves.",
                        style = MaterialTheme.typography.labelSmall,
                        color = CockpitPalette.TextMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ridesWithCsv.forEach { ride ->
                            AssistChip(
                                onClick = { graphTargetRide = ride },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Timeline,
                                        contentDescription = null,
                                        tint = CockpitPalette.CyanPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        text = "${ride.title} (${"%.1f".format(Locale.US, ride.distanceKm)} km)",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    graphTargetRide?.let { target ->
        RideGraphsDialog(
            ride = target,
            onDismiss = { graphTargetRide = null },
        )
    }
}
