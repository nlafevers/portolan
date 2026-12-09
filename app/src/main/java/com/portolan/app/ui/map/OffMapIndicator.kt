package com.portolan.app.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.Geodesy
import com.portolan.app.domain.nav.UnitSystem
import com.portolan.app.domain.nav.UnitsFormat
import kotlin.math.atan2

/**
 * The arrow in the top-left corner that points back to the map or to the position:
 * - when [position] is outside [footprint], it points (on the great-circle bearing) to the
 *   nearest footprint point and says how far it is; tapping calls [onShowBoth];
 * - when [position] is inside the map but off screen, it points to the position, with no
 *   distance; tapping calls [onShowPosition];
 * - otherwise nothing is shown.
 *
 * [cameraTick] changes whenever the camera moves; reading it here keeps the recomposition on
 * every camera frame inside this composable.
 */
@Composable
fun OffMapIndicator(
    controller: MapController,
    position: LatLon?,
    footprint: List<LatLon>,
    cameraTick: State<Int>,
    units: UnitSystem,
    onShowBoth: () -> Unit,
    onShowPosition: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nearest = remember(position, footprint) {
        if (position == null || footprint.size < 3 || Geodesy.polygonContains(footprint, position)) {
            null
        } else {
            Geodesy.nearestPointOnPolygon(position, footprint)
        }
    }
    cameraTick.value // read so that every camera move recomposes this
    if (position == null) return
    val camera = controller.camera() ?: return

    if (nearest != null) {
        val bearing = Geodesy.initialBearingDeg(position, nearest)
        val label = "${UnitsFormat.distance(Geodesy.distanceM(position, nearest), units)} to map"
        EdgeArrow(
            angleDeg = (bearing - camera.bearing).toFloat(),
            label = label,
            description = "$label. Show the map and my position",
            onClick = onShowBoth,
            modifier = modifier,
        )
        return
    }

    val (sx, sy) = controller.screenPoint(position.lat, position.lon) ?: return
    val w = controller.mapView.width.toFloat()
    val h = controller.mapView.height.toFloat()
    if (sx in 0f..w && sy in 0f..h) return
    val angle = Math.toDegrees(atan2((sx - w / 2).toDouble(), (h / 2 - sy).toDouble())).toFloat()
    EdgeArrow(
        angleDeg = angle,
        label = null,
        description = "My position is off screen. Center on my position",
        onClick = onShowPosition,
        modifier = modifier,
    )
}

/**
 * A small pill holding an arrow turned [angleDeg] clockwise from screen-up, and [label] if any.
 * It sits where [modifier] puts it (the map screen's top-left corner), so it never covers the
 * body of the map.
 */
@Composable
private fun EdgeArrow(
    angleDeg: Float,
    label: String?,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val arrowColor = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        tonalElevation = 3.dp,
        shadowElevation = 3.dp,
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(modifier = Modifier.size(24.dp)) {
                val s = size.minDimension
                val arrow = Path().apply {
                    moveTo(s * 0.5f, s * 0.08f)
                    lineTo(s * 0.88f, s * 0.9f)
                    lineTo(s * 0.5f, s * 0.7f)
                    lineTo(s * 0.12f, s * 0.9f)
                    close()
                }
                rotate(angleDeg) { drawPath(arrow, arrowColor) }
            }
            if (label != null) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
