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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.Geodesy
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The arrow at the screen edge that points back to the map or to the position:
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
        val label = "${formatDistance(Geodesy.distanceM(position, nearest))} to map"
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
 * A small pill holding an arrow turned [angleDeg] clockwise from screen-up (and [label] if any),
 * placed where a ray at that angle from the centre of the box meets the edge inset.
 */
@Composable
private fun EdgeArrow(
    angleDeg: Float,
    label: String?,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val insets = with(density) {
        EdgeInsets(SIDE_INSET.toPx(), TOP_INSET.toPx(), SIDE_INSET.toPx(), BOTTOM_INSET.toPx())
    }
    val arrowColor = MaterialTheme.colorScheme.primary
    Layout(
        modifier = modifier,
        content = {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(50),
                tonalElevation = 3.dp,
                shadowElevation = 3.dp,
                modifier = Modifier.semantics { contentDescription = description },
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
                        Text(label, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val pill = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val (x, y) = edgePoint(w.toFloat(), h.toFloat(), insets, angleDeg.toDouble())
        layout(w, h) {
            pill.place(
                (x.roundToInt() - pill.width / 2).coerceIn(0, (w - pill.width).coerceAtLeast(0)),
                (y.roundToInt() - pill.height / 2).coerceIn(0, (h - pill.height).coerceAtLeast(0)),
            )
        }
    }
}

/** Distances from the box edges, pixels. */
internal data class EdgeInsets(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Where a ray from the centre of a [w] × [h] box, turned [angleDeg] clockwise from up, meets the
 * box shrunk by [insets]. If the insets leave no room, the point is clamped to the box.
 */
internal fun edgePoint(w: Float, h: Float, insets: EdgeInsets, angleDeg: Double): Pair<Float, Float> {
    val cx = w / 2
    val cy = h / 2
    val left = min(insets.left, cx)
    val right = maxOf(w - insets.right, cx)
    val top = min(insets.top, cy)
    val bottom = maxOf(h - insets.bottom, cy)
    val a = Math.toRadians(angleDeg)
    val dx = sin(a)
    val dy = -cos(a)
    val tx = when {
        dx > EPS -> (right - cx) / dx
        dx < -EPS -> (left - cx) / dx
        else -> Double.POSITIVE_INFINITY
    }
    val ty = when {
        dy > EPS -> (bottom - cy) / dy
        dy < -EPS -> (top - cy) / dy
        else -> Double.POSITIVE_INFINITY
    }
    val t = min(tx, ty).coerceAtLeast(0.0)
    return (cx + t * dx).toFloat().coerceIn(0f, w) to (cy + t * dy).toFloat().coerceIn(0f, h)
}

/**
 * Distance for the arrow's label, in miles (feet below 0.1 mi). A stand-in until the units
 * formatter (PT-5.4b) takes the profile's units into account.
 */
internal fun formatDistance(meters: Double): String {
    val miles = meters / METERS_PER_MILE
    return when {
        miles < 0.1 -> "${(meters / METERS_PER_FOOT).roundToInt()} ft"
        miles < 10 -> String.format(Locale.US, "%.1f mi", miles)
        else -> "${miles.roundToInt()} mi"
    }
}

private const val EPS = 1e-9
private const val METERS_PER_MILE = 1609.344
private const val METERS_PER_FOOT = 0.3048

private val SIDE_INSET: Dp = 24.dp
private val TOP_INSET: Dp = 28.dp

/** Leaves the bottom clear for the center-on-me button (and the HUD to come). */
private val BOTTOM_INSET: Dp = 100.dp
