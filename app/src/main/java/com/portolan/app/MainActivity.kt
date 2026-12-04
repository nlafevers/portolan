package com.portolan.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.core.content.IntentCompat
import com.portolan.app.ui.AppNav
import com.portolan.app.ui.map.TouchLock
import com.portolan.app.ui.maps.MapListViewModel
import com.portolan.app.ui.theme.PortolanTheme
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    /** Activity-scoped; `AppNav` gets the same instance for the map list. */
    private val mapListViewModel: MapListViewModel by viewModels { MapListViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsRepository = (application as PortolanApplication).container.settingsRepository
        setContent {
            val nightFlow = remember { settingsRepository.settings.map { it.nightMode } }
            val nightMode by nightFlow.collectAsState(initial = false)
            PortolanTheme(nightMode = nightMode) {
                Box(Modifier.fillMaxSize()) {
                    AppNav()
                    // Drawn last over everything; a plain Canvas takes no touches.
                    if (nightMode) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawRect(color = NIGHT_TINT, blendMode = BlendMode.Multiply)
                        }
                    }
                }
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    /**
     * Volume Down is the touch lock's hardware unlock: while locked it is consumed (the volume
     * stays put) and two presses within a second unlock. Unlocked, it controls the volume as usual.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && TouchLock.onVolumeDown(event.eventTime, event.repeatCount)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && TouchLock.locked.value) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Hands a PDF shared to (`ACTION_SEND`) or opened with (`ACTION_VIEW`) Portolan to the importer. */
    private fun handleIntent(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri: Uri = when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return
        when (uri.scheme) {
            "https", "http" -> mapListViewModel.importLink(uri.toString())
            else -> mapListViewModel.importUri(uri)
        }
    }

    private companion object {
        /** Night mode's red filter over the whole activity (design: 0x99FF0000, multiply). */
        val NIGHT_TINT = Color(0x99FF0000)
    }
}
