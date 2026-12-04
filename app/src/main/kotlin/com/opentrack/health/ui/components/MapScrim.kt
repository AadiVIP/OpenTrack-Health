package com.opentrack.health.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * The surface used for anything drawn on top of a map.
 *
 * OpenStreetMap tiles are bright white, and a translucent light-theme surface on top of them is
 * invisible: "880 GPS points", "Cache offline" and the pace legend all washed out. This is a
 * near-opaque dark scrim with light text, so the overlays read the same in both themes and over
 * both bright roads and dark parks.
 */
private val ScrimColor = Color(0xFF121417).copy(alpha = 0.88f)
private val ScrimTextColor = Color(0xFFF2F4F7)
private val ScrimBorderColor = Color.White.copy(alpha = 0.14f)

@Composable
fun MapScrim(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .shadow(3.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(ScrimColor)
            .border(1.dp, ScrimBorderColor, RoundedCornerShape(12.dp)),
    ) {
        content()
    }
}

/** A small scrim pill holding one short label, e.g. the GPS point count. */
@Composable
fun MapScrimLabel(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    MapScrim(modifier = modifier) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall,
            color = ScrimTextColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A scrim pill that acts as a button, for "Cache offline".
 *
 * Deliberately not an [androidx.compose.material3.OutlinedButton]: that one draws the theme's
 * outline and label colours, which vanish on a bright tile. Keeping the same scrim as the labels
 * means the whole overlay layer looks like one thing.
 */
@Composable
fun MapScrimButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MapScrim(
        modifier = modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = ScrimTextColor.copy(alpha = if (enabled) 1f else 0.55f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** One pace band inside the legend scrim: a colour chip and the pace it stands for. */
@Composable
fun MapScrimLegendBand(
    color: Color,
    label: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 14.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = ScrimTextColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * The pace legend, wrapped in its own scrim.
 *
 * Lives here rather than in the detail screen so the dark palette is defined in exactly one
 * place — the same one [MapScrimLabel] uses.
 */
@Composable
fun MapScrimLegend(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    MapScrim(modifier = modifier) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

/** Text colour for anything that must sit directly on a scrim. */
val MapScrimContentColor: Color get() = ScrimTextColor
