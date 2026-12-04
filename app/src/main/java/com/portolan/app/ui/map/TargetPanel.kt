package com.portolan.app.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.portolan.app.data.settings.NorthReference
import com.portolan.app.data.settings.Settings
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.North
import com.portolan.app.domain.nav.RangeBearing
import com.portolan.app.domain.nav.UnitsFormat

/**
 * The range/bearing strip shown above the HUD while a target is set: distance, bearing in the
 * settings' north reference (`°T`/`°M`), time en route (`h:mm`, only at [sogMps] ≥ 0.5 m/s) and a
 * Clear button. Without a [position] it says the target is waiting for one.
 */
@Composable
fun TargetPanel(
    target: LatLon,
    position: LatLon?,
    sogMps: Double?,
    settings: Settings,
    declinationDeg: Double?,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val north = if (settings.northReference == NorthReference.MAGNETIC) North.MAGNETIC else North.TRUE
    val result = position?.let { RangeBearing.compute(it, target, sogMps, declinationDeg, north) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (result == null) {
                PanelText("Target set · waiting for position", Modifier.weight(1f))
            } else {
                PanelText(UnitsFormat.distance(result.distanceM, settings.unitSystem()))
                PanelText(settings.formatBearing(result.bearingTrueDeg, declinationDeg))
                PanelText(
                    "ETE " + (result.eteSeconds?.let { RangeBearing.formatEte(it) } ?: "–"),
                    Modifier.weight(1f),
                )
            }
            TextButton(onClick = onClear) { Text("Clear") }
        }
    }
}

@Composable
private fun PanelText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
}
