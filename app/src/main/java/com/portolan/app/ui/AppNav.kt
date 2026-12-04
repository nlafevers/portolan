package com.portolan.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.portolan.app.ui.map.MapScreen
import com.portolan.app.ui.maps.MapListScreen
import com.portolan.app.PortolanApplication
import com.portolan.app.ui.maps.MapListViewModel
import com.portolan.app.ui.settings.SettingsScreen
import com.portolan.app.ui.setup.FolderSetupScreen
import com.portolan.app.ui.sheet.SheetScreen
import com.portolan.app.ui.tracks.TracksScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The app's navigation graph. [mapListViewModel] defaults to the activity-scoped instance, the
 * same one `MainActivity` hands shared and opened PDFs to.
 */
@Composable
fun AppNav(mapListViewModel: MapListViewModel = viewModel(factory = MapListViewModel.Factory)) {
    val container = (LocalContext.current.applicationContext as PortolanApplication).container
    val navController = rememberNavController()
    val folderUri by mapListViewModel.folderUri.collectAsState()
    // Null until the first check; then whether a folder is set and its permission still held.
    var folderReady by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(folderUri) { folderReady = container.portolanFolder() != null }
    // Whether the first-launch safety notice was accepted; null until read.
    var safetyAccepted by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { safetyAccepted = container.settingsRepository.settings.first().safetyAccepted }
    val scope = rememberCoroutineScope()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val ready = folderReady ?: return@Surface
        val accepted = safetyAccepted ?: return@Surface
        // Fixed at the first check, so the graph is not rebuilt; later changes navigate instead.
        // Order on first launch: safety notice, then folder setup, then the map list.
        val start = remember {
            when {
                !accepted -> SAFETY
                ready -> "maps"
                else -> SETUP
            }
        }
        LaunchedEffect(ready) {
            val route = navController.currentDestination?.route
            if (!ready && route != SETUP && route != SAFETY) {
                navController.navigate(SETUP) {
                    popUpTo(navController.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
        NavHost(navController, startDestination = start) {
            composable(SAFETY) {
                SafetyScreen(
                    onAccept = {
                        scope.launch {
                            container.settingsRepository.update { it.copy(safetyAccepted = true) }
                            safetyAccepted = true
                            navController.navigate(if (folderReady == true) "maps" else SETUP) {
                                popUpTo(SAFETY) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    },
                )
            }
            composable(SETUP) {
                FolderSetupScreen(
                    onChooseFolder = container::chooseFolder,
                    onDone = {
                        folderReady = true
                        navController.navigate("maps") {
                            popUpTo(SETUP) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable("maps") {
                MapListScreen(
                    viewModel = mapListViewModel,
                    onOpenMap = { id -> navController.navigate("map/$id") },
                    onOpenTracks = { navController.navigate("tracks") },
                    onOpenSettings = { navController.navigate("settings") },
                )
            }
            composable("map/{id}") {
                MapScreen(
                    onBack = { navController.popBackStack() },
                    onOpenSheet = { id -> navController.navigate("sheet/$id") },
                    onOpenSettings = { navController.navigate("settings") },
                    onOpenTracks = { navController.navigate("tracks") },
                )
            }
            composable("sheet/{id}") { entry ->
                SheetScreen(
                    mapId = entry.arguments?.getString("id").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            composable("tracks") {
                TracksScreen(
                    onBack = { navController.popBackStack() },
                    onShowOnMap = { mapId ->
                        // Back to the map the list was opened from; otherwise open a map covering the track.
                        when {
                            navController.previousBackStackEntry?.destination?.route == "map/{id}" ->
                                navController.popBackStack()
                            mapId != null -> {
                                navController.navigate("map/$mapId") { popUpTo("tracks") { inclusive = true } }
                                true
                            }
                            else -> false
                        }
                    },
                )
            }
            composable("settings") { SettingsScreen(onBack = { navController.popBackStack() }) }
        }
    }
}

/** The folder setup route, shown whenever the Portolan folder is unset or its permission is gone. */
private const val SETUP = "setup"

/** The first-launch safety notice, shown before everything else until it is accepted. */
private const val SAFETY = "safety"
