package com.dergoogler.mmrl.wx.ui.screens

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import com.dergoogler.mmrl.ext.none
import com.dergoogler.mmrl.ui.providable.LocalNavController
import com.dergoogler.mmrl.wx.datastore.providable.LocalUserPreferences
import com.dergoogler.mmrl.wx.ui.component.events.BloodDripOverlay
import com.dergoogler.mmrl.wx.ui.component.events.SnowfallOverlay
import com.dergoogler.mmrl.wx.ui.providable.LocalModulesViewModel
import com.dergoogler.mmrl.wx.util.rememberFeatureFlag
import com.dergoogler.mmrl.wx.viewmodel.ModulesViewModel
import com.ramcosta.composedestinations.DestinationsNavHost
import com.ramcosta.composedestinations.animations.NavHostAnimatedDestinationStyle
import com.ramcosta.composedestinations.generated.NavGraphs
import dev.mmrlx.compose.ui.scaffold.Scaffold
import java.time.LocalDate

@Composable
fun MainScreen() {
    val snowfall by rememberFeatureFlag("snowfall", false)
    val bloodDrips by rememberFeatureFlag("blooddrips", false)

    val prefs = LocalUserPreferences.current
    val navController = LocalNavController.current
    val snackbarHostState = remember { SnackbarHostState() }

    val modulesViewModel: ModulesViewModel = hiltViewModel()

    CompositionLocalProvider(
        LocalModulesViewModel provides modulesViewModel
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.none
        ) {

            DestinationsNavHost(
                navGraph = NavGraphs.root,
                navController = navController,
                defaultTransitions = object : NavHostAnimatedDestinationStyle() {
                    override val enterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition
                        get() = { fadeIn(animationSpec = tween(340)) }
                    override val exitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition
                        get() = { fadeOut(animationSpec = tween(340)) }
                }
            )
        }
    }

    if (!prefs.optOutAppEvents) {
        if (snowfall) {
            SnowfallOverlay()
        }

        if (bloodDrips) {
            BloodDripOverlay(
                streakCount = LocalDate.now().dayOfMonth * 4,
            )
        }
    }
}