package com.relgraph.app.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.relgraph.app.ui.screens.AddFamilyScreen
import com.relgraph.app.ui.screens.GraphExplorerScreen
import com.relgraph.app.ui.screens.JoinMergeScreen
import com.relgraph.app.ui.screens.PathFinderScreen
import com.relgraph.app.ui.screens.ProfileSwitcherScreen
import com.relgraph.app.ui.screens.SettingsScreen
import com.relgraph.app.ui.state.RelGraphViewModel
import com.relgraph.app.ui.state.UiEvent

private object Routes {
    const val PROFILES = "profiles"
    const val GRAPH = "graph"
    const val ADD_FAMILY = "add_family"
    const val PATH_FINDER = "path_finder?fromId={fromId}"
    const val JOIN_MERGE = "join_merge?tab={tab}&seedId={seedId}"
    const val SETTINGS = "settings"

    fun pathFinder(fromId: String?): String =
        if (fromId.isNullOrBlank()) "path_finder" else "path_finder?fromId=$fromId"

    fun joinMerge(tab: Int, seedId: String?): String =
        if (seedId.isNullOrBlank()) "join_merge?tab=$tab" else "join_merge?tab=$tab&seedId=$seedId"
}

@Composable
fun RelGraphNavHost(
    activity: FragmentActivity,
    viewModel: RelGraphViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.ShowUndoBatch -> {
                    val res = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        viewModel.undoBatch(event.batchId)
                    }
                }
                is UiEvent.ShowSuggestionsPrompt -> {
                    val res = snackbarHostState.showSnackbar(
                        message = "${event.count} predicted link(s) found",
                        actionLabel = "Review",
                        duration = SnackbarDuration.Long
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        viewModel.openPredictionsSheet()
                    }
                }
                is UiEvent.NavigateToGraph -> {
                    navController.navigate(Routes.GRAPH) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                    if (event.fitAll) {
                        viewModel.requestFitAll()
                    }
                }
                UiEvent.NavigateToProfiles -> {
                    navController.navigate(Routes.PROFILES) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
        }
    }

    // Automatically gate locked profiles back to Profile Switcher
    LaunchedEffect(uiState.isInitialized, uiState.activeProfileId, uiState.isProfileLocked) {
        if (uiState.isInitialized && (uiState.activeProfileId == null || uiState.isProfileLocked)) {
            if (navController.currentDestination?.route != Routes.PROFILES) {
                navController.navigate(Routes.PROFILES) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    if (!uiState.isInitialized) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val startDestination = if (uiState.activeProfileId == null || uiState.isProfileLocked) {
        Routes.PROFILES
    } else {
        Routes.GRAPH
    }

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(Routes.PROFILES) {
            ProfileSwitcherScreen(
                activity = activity,
                uiState = uiState,
                viewModel = viewModel
            )
        }

        composable(Routes.GRAPH) {
            GraphExplorerScreen(
                uiState = uiState,
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                onSwitchProfile = {
                    navController.navigate(Routes.PROFILES) {
                        launchSingleTop = true
                    }
                },
                onOpenPathFinder = { fromId ->
                    navController.navigate(Routes.pathFinder(fromId))
                },
                onOpenAddFamily = {
                    navController.navigate(Routes.ADD_FAMILY)
                },
                onOpenJoinMerge = { tab, seedId ->
                    navController.navigate(Routes.joinMerge(tab, seedId))
                },
                onOpenSettings = {
                    navController.navigate(Routes.SETTINGS)
                }
            )
        }

        composable(Routes.ADD_FAMILY) {
            AddFamilyScreen(
                uiState = uiState,
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.PATH_FINDER,
            arguments = listOf(
                navArgument("fromId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val fromId = backStackEntry.arguments?.getString("fromId")
            PathFinderScreen(
                uiState = uiState,
                viewModel = viewModel,
                initialFromNodeId = fromId,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.JOIN_MERGE,
            arguments = listOf(
                navArgument("tab") {
                    type = NavType.IntType
                    defaultValue = 0
                },
                navArgument("seedId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val tab = backStackEntry.arguments?.getInt("tab") ?: 0
            val seedId = backStackEntry.arguments?.getString("seedId")
            JoinMergeScreen(
                uiState = uiState,
                viewModel = viewModel,
                initialTab = tab,
                mergeSeedNodeId = seedId,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                activity = activity,
                uiState = uiState,
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
