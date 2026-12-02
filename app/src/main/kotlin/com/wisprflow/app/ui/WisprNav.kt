package com.wisprflow.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.wisprflow.app.ui.screens.HistoryScreen
import com.wisprflow.app.ui.screens.HomeScreen
import com.wisprflow.app.ui.screens.ModelsScreen
import com.wisprflow.app.ui.screens.OnboardingScreen
import com.wisprflow.app.ui.screens.SettingsScreen
import com.wisprflow.app.ui.screens.VocabularyScreen
import com.wisprflow.core.AppGraph

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val MODELS = "models"
    const val SETTINGS = "settings"
    const val HISTORY = "history"
    const val VOCABULARY = "vocabulary"

    val titles = mapOf(
        ONBOARDING to "Set up Wisprflow",
        HOME to "Wisprflow",
        MODELS to "Models",
        SETTINGS to "Settings",
        HISTORY to "History",
        VOCABULARY to "Vocabulary",
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WisprNav(graph: AppGraph, pendingRoute: String?, onRouteConsumed: () -> Unit) {
    val nav = rememberNavController()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    // Deep links from the keyboard's "Fix" / settings buttons.
    LaunchedEffect(pendingRoute, settings?.onboardingDone) {
        val target = pendingRoute ?: return@LaunchedEffect
        if (settings == null) return@LaunchedEffect
        when (target) {
            "permissions" -> nav.navigate(Routes.ONBOARDING) { launchSingleTop = true }
            "models" -> nav.navigate(Routes.MODELS) { launchSingleTop = true }
            "settings" -> nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
        }
        onRouteConsumed()
    }

    val s = settings ?: return
    val start = if (s.onboardingDone) Routes.HOME else Routes.ONBOARDING

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(Routes.titles[route] ?: "Wisprflow") },
                navigationIcon = {
                    if (nav.previousBackStackEntry != null) {
                        IconButton(onClick = { nav.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
            )
        },
    ) { padding ->
        NavHost(nav, startDestination = start, modifier = Modifier.padding(padding)) {
            composable(Routes.ONBOARDING) {
                OnboardingScreen(graph, onDone = {
                    nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                })
            }
            composable(Routes.HOME) { HomeScreen(graph, onNavigate = { nav.navigate(it) }) }
            composable(Routes.MODELS) { ModelsScreen(graph) }
            composable(Routes.SETTINGS) { SettingsScreen(graph, onNavigate = { nav.navigate(it) }) }
            composable(Routes.HISTORY) { HistoryScreen(graph) }
            composable(Routes.VOCABULARY) { VocabularyScreen(graph) }
        }
    }
}
