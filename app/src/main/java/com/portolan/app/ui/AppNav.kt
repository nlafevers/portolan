package com.portolan.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.portolan.app.ui.maps.MapListScreen
import com.portolan.app.ui.maps.MapListViewModel

/**
 * The app's navigation graph. [mapListViewModel] defaults to the activity-scoped instance, the
 * same one `MainActivity` hands shared and opened PDFs to.
 */
@Composable
fun AppNav(mapListViewModel: MapListViewModel = viewModel(factory = MapListViewModel.Factory)) {
    val navController = rememberNavController()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        NavHost(navController, startDestination = "maps") {
            composable("maps") {
                MapListScreen(
                    viewModel = mapListViewModel,
                    onOpenMap = { id -> navController.navigate("map/$id") },
                    onOpenTracks = { navController.navigate("tracks") },
                    onOpenSettings = { navController.navigate("settings") },
                )
            }
            composable("map/{id}") { entry -> Placeholder("Map ${entry.arguments?.getString("id").orEmpty()}") }
            composable("sheet/{id}") { entry -> Placeholder("Sheet ${entry.arguments?.getString("id").orEmpty()}") }
            composable("tracks") { Placeholder("Tracks") }
            composable("settings") { Placeholder("Settings") }
        }
    }
}

@Composable
private fun Placeholder(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text)
    }
}
