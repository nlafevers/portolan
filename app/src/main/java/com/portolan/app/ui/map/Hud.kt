package com.portolan.app.ui.map

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.location.Location
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.portolan.app.data.settings.LandUnits
import com.portolan.app.data.settings.NorthReference
import com.portolan.app.data.settings.Profile
import com.portolan.app.data.settings.Settings
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.CogSmoother
import com.portolan.app.domain.nav.CoordinateFormat
import com.portolan.app.domain.nav.CoordinateStyle
import com.portolan.app.domain.nav.Geodesy
import com.portolan.app.domain.nav.UnitSystem
import com.portolan.app.domain.nav.UnitsFormat

/** The units the profile shows: the Land setting, or nautical for Marine. */
fun Settings.unitSystem(): UnitSystem = when (profile) {
    Profile.MARINE -> UnitSystem.NAUTICAL
    Profile.LAND -> if (landUnits == LandUnits.METRIC) UnitSystem.METRIC else UnitSystem.IMPERIAL
}

/** The coordinate readout the profile shows: the Land setting, or DDM for Marine. */
fun Settings.coordinateStyle(): CoordinateStyle = when (profile) {
    Profile.MARINE -> CoordinateStyle.DDM
    Profile.LAND -> CoordinateStyle.valueOf(landCoordinateFormat.name)
}

/**
 * [trueDeg] as the settings' north reference shows it: `045°T`, or `030°M` when the setting is
 * Magnetic and [declinationDeg] is known (magnetic = true − declination). Without a declination
 * the bearing stays true and says so.
 */
fun Settings.formatBearing(trueDeg: Double, declinationDeg: Double?): String =
    if (northReference == NorthReference.MAGNETIC && declinationDeg != null) {
        UnitsFormat.bearing(Geodesy.normalizeDeg(trueDeg - declinationDeg), magnetic = true)
    } else {
        UnitsFormat.bearing(trueDeg, magnetic = false)
    }

/**
 * The bottom strip of the map: the position in the profile's coordinate format, `±accuracy`, the
 * magnetic declination at the position, and
 * speed and course over ground while moving ([sogMps] and [cogDeg], smoothed by the caller; course
 * in the settings' north reference, using [declinationDeg] for magnetic). Tapping the coordinates calls [onCycleFormat]
 * (Land only; Marine is always DDM); a long press copies them to the clipboard.
 */
@Composable
fun Hud(
    fix: Location?,
    hasLocation: Boolean,
    settings: Settings,
    declinationDeg: Double?,
    sogMps: Double?,
    cogDeg: Double?,
    onCycleFormat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val units = settings.unitSystem()
    val coordinates = fix?.takeIf { hasLocation }?.let {
        CoordinateFormat.format(LatLon(it.latitude, it.longitude), settings.coordinateStyle())
    }
    val canCycle = settings.profile == Profile.LAND

    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp, shadowElevation = 3.dp) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = coordinates ?: if (hasLocation) "Waiting for position…" else "Location is off",
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        enabled = coordinates != null,
                        onClickLabel = if (canCycle) "Change coordinate format" else null,
                        onLongClickLabel = "Copy coordinates",
                        onClick = { if (canCycle) onCycleFormat() },
                        onLongClick = { coordinates?.let { copyToClipboard(context, it) } },
                    ),
            )
            if (fix != null && hasLocation) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (fix.hasAccuracy()) {
                        HudValue("±${UnitsFormat.distance(fix.accuracy.toDouble(), units)}")
                    }
                    // Declination at the current fix (World Magnetic Model), always shown.
                    if (declinationDeg != null) {
                        HudValue(UnitsFormat.declination(declinationDeg))
                    }
                    if (sogMps != null && sogMps >= MOVING_MPS) {
                        HudValue("SOG ${UnitsFormat.speed(sogMps, units)}")
                        if (cogDeg != null) {
                            HudValue("COG ${settings.formatBearing(cogDeg, declinationDeg)}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HudValue(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Coordinates", text))
    // Android 13 and later confirm a copy themselves.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "Coordinates copied", Toast.LENGTH_SHORT).show()
    }
}

/** Below this speed over ground (m/s) the HUD treats the position as stationary. */
private const val MOVING_MPS = CogSmoother.MIN_SOG_MPS
