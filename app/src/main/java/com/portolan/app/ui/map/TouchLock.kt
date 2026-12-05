package com.portolan.app.ui.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.portolan.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The touch lock, shared by the map screen (which shows the lock and its padlock) and
 * `MainActivity` (which watches Volume Down). Process-wide; GPS, the track and screen-on are
 * not affected by it.
 */
object TouchLock {
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Uptime of the last counted Volume Down press while locked, or null. */
    private var lastPressMs: Long? = null

    fun lock() {
        lastPressMs = null
        _locked.value = true
    }

    fun unlock() {
        lastPressMs = null
        _locked.value = false
    }

    /**
     * A Volume Down key-down at [timeMs] (uptime). Returns true when the press is consumed, which
     * is exactly while locked; the second press within [DOUBLE_PRESS_MS] unlocks. Auto-repeats
     * ([repeat] > 0) are consumed but not counted.
     */
    fun onVolumeDown(timeMs: Long, repeat: Int = 0): Boolean {
        if (!_locked.value) return false
        if (repeat > 0) return true
        val last = lastPressMs
        if (last != null && timeMs - last in 0..DOUBLE_PRESS_MS) unlock() else lastPressMs = timeMs
        return true
    }

    const val DOUBLE_PRESS_MS = 1_000L
    const val HOLD_TO_UNLOCK_MS = 1_500L
}

/**
 * The lock layer: transparent, over the whole screen, consuming every touch. The padlock at the
 * top unlocks after being held for [TouchLock.HOLD_TO_UNLOCK_MS], with a ring that fills meanwhile.
 */
@Composable
fun TouchLockOverlay(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        val progress = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                // Clear of the status bar and the camera cutout, which hid the hint on some phones.
                .safeDrawingPadding()
                .padding(top = 8.dp)
                .semantics { contentDescription = "Touch locked; hold the padlock to unlock" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false).consume()
                        val fill = scope.launch {
                            progress.animateTo(
                                1f,
                                tween(TouchLock.HOLD_TO_UNLOCK_MS.toInt(), easing = LinearEasing),
                            )
                        }
                        // Null when the hold lasted the full time: the finger is still down.
                        val released = withTimeoutOrNull(TouchLock.HOLD_TO_UNLOCK_MS) {
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                                if (event.changes.none { it.pressed }) break
                            }
                            true
                        }
                        fill.cancel()
                        scope.launch { progress.snapTo(0f) }
                        if (released == null) TouchLock.unlock()
                    }
                },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            shadowElevation = 3.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { progress.value },
                        modifier = Modifier.size(40.dp),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Icon(painterResource(R.drawable.ic_lock), contentDescription = null)
                }
                Text(
                    "Hold to unlock, or press Volume Down twice",
                    modifier = Modifier.padding(start = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
