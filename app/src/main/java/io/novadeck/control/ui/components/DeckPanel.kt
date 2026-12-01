package io.novadeck.control.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.DeckType

private val CardShape = RoundedCornerShape(16.dp)
private val ButtonShape = RoundedCornerShape(12.dp)
private val ChipShape = RoundedCornerShape(10.dp)

private fun cleanSectionTitle(raw: String): String {
    val cleaned = if (raw.contains("//")) {
        raw.substringAfter("//").trim()
    } else {
        raw.trim()
    }
    return cleaned
}

@Composable
fun DeckPanel(
    modifier: Modifier = Modifier,
    title: String? = null,
    ledColor: Color? = null,
    headerAction: (@Composable RowScope.() -> Unit)? = null,
    borderColor: Color = BrutalistColors.HairlineBorder,
    backgroundColor: Color = BrutalistColors.CarbonSurface,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(backgroundColor)
            .border(1.dp, borderColor, CardShape)
    ) {
        if (title != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    if (ledColor != null) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(ledColor)
                        )
                        Spacer(modifier = Modifier.width(9.dp))
                    }
                    Text(
                        text = cleanSectionTitle(title),
                        style = DeckType.IndexTag,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (headerAction != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        content = headerAction
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(BrutalistColors.HairlineBorder.copy(alpha = 0.65f))
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun DeckButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true
) {
    val bg = when {
        !enabled -> BrutalistColors.SteelElevated.copy(alpha = 0.45f)
        danger -> BrutalistColors.StatusFault.copy(alpha = 0.16f)
        primary -> BrutalistColors.SignalAccent
        else -> BrutalistColors.SteelElevated
    }
    val fg = when {
        !enabled -> BrutalistColors.GraphiteFaint
        danger -> BrutalistColors.StatusFault
        primary -> BrutalistColors.ObsidianBg
        else -> BrutalistColors.BoneInk
    }
    val border = when {
        !enabled -> BrutalistColors.HairlineBorder
        primary -> BrutalistColors.SignalAccent
        danger -> BrutalistColors.StatusFault.copy(alpha = 0.55f)
        else -> BrutalistColors.ActiveBorder
    }

    Box(
        modifier = modifier
            .clip(ButtonShape)
            .background(bg)
            .border(1.dp, border, ButtonShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun DeckChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = BrutalistColors.SignalAccent
) {
    val bg = if (selected) accent.copy(alpha = 0.18f) else BrutalistColors.SteelElevated.copy(alpha = 0.65f)
    val fg = if (selected) accent else BrutalistColors.TungstenMute
    val border = if (selected) accent.copy(alpha = 0.75f) else BrutalistColors.HairlineBorder

    Box(
        modifier = modifier
            .clip(ChipShape)
            .background(bg)
            .border(1.dp, border, ChipShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.SansSerif,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 12.5.sp,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    valueColor: Color = BrutalistColors.BoneInk
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = DeckType.Body,
            color = BrutalistColors.TungstenMute,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.46f).padding(end = 8.dp)
        )
        Text(
            text = value,
            style = DeckType.DataMono,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
