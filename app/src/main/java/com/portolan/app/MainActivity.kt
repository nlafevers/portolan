package com.portolan.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import com.portolan.app.ui.AppNav
import com.portolan.app.ui.maps.MapListViewModel
import com.portolan.app.ui.theme.PortolanTheme

class MainActivity : ComponentActivity() {
    /** Activity-scoped; `AppNav` gets the same instance for the map list. */
    private val mapListViewModel: MapListViewModel by viewModels { MapListViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PortolanTheme { AppNav() }
        }
        if (savedInstanceState == null) handleIntent(intent)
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
}
