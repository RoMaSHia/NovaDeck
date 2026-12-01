package io.novadeck.control.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.DeckType

/**
 * Smooth rounded progress bar with zero heap allocations.
 */
@Composable
fun SegmentedBarMeter(
    fraction: Float,
    modifier: Modifier = Modifier,
    segments: Int = 20,
    height: Dp = 8.dp,
    activeColor: Color = BrutalistColors.TitaniumTrace,
    warnColor: Color = BrutalistColors.SignalAccent
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val barColor = if (clamped >= 0.85f) warnColor else activeColor
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = BrutalistColors.SteelElevated,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = r
        )
        if (clamped > 0.01f) {
            drawRoundRect(
                color = barColor,
                topLeft = Offset.Zero,
                size = Size((size.width * clamped).coerceAtLeast(size.height), size.height),
                cornerRadius = r
            )
        }
    }
}

/**
 * Clean 240-degree rounded dial gauge with legible central readout.
 */
@Composable
fun BrutalistArcGauge(
    percent: Float,
    valueText: String,
    label: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 108.dp,
    accentColor: Color = BrutalistColors.SignalAccent
) {
    val clamped = (percent / 100f).coerceIn(0f, 1f)
    Box(
        modifier = modifier.size(diameter),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(diameter)) {
            val strokePx = 8.dp.toPx()
            val inset = strokePx * 0.7f
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = BrutalistColors.SteelElevated,
                startAngle = 150f,
                sweepAngle = 240f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            if (clamped > 0.005f) {
                drawArc(
                    color = accentColor,
                    startAngle = 150f,
                    sweepAngle = 240f * clamped,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = valueText, style = DeckType.MetricMono)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = label, style = DeckType.Caption)
        }
    }
}
