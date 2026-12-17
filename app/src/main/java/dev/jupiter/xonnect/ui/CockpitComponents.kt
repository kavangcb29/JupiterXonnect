package dev.jupiter.xonnect.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared Hybrid Material 3 Cockpit + OLED color tokens used across all 5 tabs and sheets.
 */
object CockpitPalette {
    val OledBlack = Color(0xFF050811)
    val NavSurface = Color(0xFF0B1220)
    val CardSurface = Color(0xFF0E1628)
    val TileSurface = Color(0xFF152038)
    val WellSurface = Color(0xFF080E1B)
    val BorderSubtle = Color(0xFF1E293B)
    val CyanPrimary = Color(0xFF38BDF8)
    val CyanContainer = Color(0xFF00354A)
    val Emerald = Color(0xFF34D399)
    val EmeraldContainer = Color(0xFF063726)
    val Amber = Color(0xFFF59E0B)
    val AmberContainer = Color(0xFF422704)
    val Coral = Color(0xFFF43F5E)
    val CoralContainer = Color(0xFF4C0519)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
    val TextDim = Color(0xFF64748B)
}

fun tabularMonoStyle(base: TextStyle, color: Color = CockpitPalette.TextPrimary, weight: FontWeight = FontWeight.SemiBold): TextStyle =
    base.copy(
        fontFamily = FontFamily.Monospace,
        fontFeatureSettings = "tnum",
        fontWeight = weight,
        color = color,
    )

/**
 * Standard dark bordered cockpit card (`#0E1628` fill + `1.dp` `#1E293B` outline).
 */
@Composable
fun CockpitCard(
    modifier: Modifier = Modifier,
    containerColor: Color = CockpitPalette.CardSurface,
    borderColor: Color = CockpitPalette.BorderSubtle,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/**
 * Compact inner telemetry tile (`#152038` fill + `1.dp` `#1E293B` outline) with tabular monospace value.
 */
@Composable
fun CockpitMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = CockpitPalette.TextPrimary,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = CockpitPalette.TileSurface,
        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                color = CockpitPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = tabularMonoStyle(
                    MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = valueColor,
                    weight = FontWeight.Bold,
                ),
                softWrap = false,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun StatusPillBadge(
    text: String,
    accentColor: Color,
    containerColor: Color,
    showDot: Boolean = false,
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (showDot) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accentColor))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * 10-segment color-ramped RPM bar (`0..8000` RPM).
 */
@Composable
fun SegmentedRpmBar(rpm: Int?, modifier: Modifier = Modifier) {
    val activeSegments = when {
        rpm == null || rpm <= 0 -> 0
        else -> ((rpm.toFloat() / 8_000f) * 10f).toInt().coerceIn(1, 10)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(CockpitPalette.OledBlack)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (idx in 0 until 10) {
            val segColor = when {
                idx >= activeSegments -> CockpitPalette.TileSurface
                idx < 4 -> CockpitPalette.Emerald
                idx < 7 -> CockpitPalette.CyanPrimary
                idx < 9 -> CockpitPalette.Amber
                else -> CockpitPalette.Coral
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(segColor),
            )
        }
    }
}

/**
 * Segmented fuel bar strip (0..5/6 bars, amber/coral on reserve).
 */
@Composable
fun SegmentedFuelBar(
    fuelBars: Int?,
    reserve: Boolean,
    maxBars: Int = 5,
    modifier: Modifier = Modifier,
) {
    val filled = (fuelBars ?: 0).coerceIn(0, maxBars)
    val fillColor = when {
        reserve || filled <= 1 -> CockpitPalette.Amber
        else -> CockpitPalette.CyanPrimary
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (i in 0 until maxBars) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(7.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (i < filled) fillColor else CockpitPalette.TileSurface),
            )
        }
    }
}

/**
 * Reusable pill segmented selector used for Period (`Per Day / Weekly / Monthly`) and Button Modes.
 */
@Composable
fun <T> PillSegmentedSelector(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = CockpitPalette.OledBlack,
        border = BorderStroke(1.dp, CockpitPalette.BorderSubtle),
    ) {
        Row(
            modifier = Modifier.padding(4.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                if (isSelected) {
                    Button(
                        onClick = { onSelect(option) },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CockpitPalette.CyanPrimary,
                            contentColor = Color(0xFF001E2C),
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(labelOf(option), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                } else {
                    OutlinedButton(
                        onClick = { onSelect(option) },
                        shape = RoundedCornerShape(999.dp),
                        border = null,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(labelOf(option), style = MaterialTheme.typography.labelSmall, color = CockpitPalette.TextMuted, maxLines = 1)
                    }
                }
            }
        }
    }
}
