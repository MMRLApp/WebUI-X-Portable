package com.dergoogler.mmrl.wx.util

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.dergoogler.mmrl.ui.providable.LocalNavController
import com.dergoogler.mmrl.ui.theme.MMRLAppTheme
import com.dergoogler.mmrl.wx.datastore.UserPreferencesRepository
import com.dergoogler.mmrl.wx.datastore.model.WebUIEngine
import com.dergoogler.mmrl.wx.datastore.providable.LocalUserPreferences
import com.dergoogler.mmrl.wx.model.flags.CoreFeatureFlags
import com.dergoogler.mmrl.wx.ui.providable.LocalBrowser
import com.dergoogler.mmrl.wx.ui.providable.LocalDestinationsNavigator
import com.dergoogler.mmrl.wx.viewmodel.LocalSettings
import com.dergoogler.mmrl.wx.viewmodel.SettingsViewModel
import com.ramcosta.composedestinations.utils.rememberDestinationsNavigator
import dagger.hilt.android.AndroidEntryPoint
import dev.mmrlx.compose.nio.SuFileComposition
import dev.mmrlx.compose.ui.theme.Background
import dev.mmrlx.compose.ui.theme.DarkBackground
import dev.mmrlx.compose.ui.theme.MMRLXTheme
import javax.inject.Inject

@AndroidEntryPoint
open class BaseActivity : ComponentActivity() {
    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
    }

    inline fun <reified A : ComponentActivity> setActivityEnabled(enable: Boolean) {
        val component = ComponentName(
            this, A::class.java
        )

        val state = if (enable) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }

        packageManager.setComponentEnabledSetting(
            component,
            state,
            PackageManager.DONT_KILL_APP
        )
    }
}

fun BaseActivity.setBaseContent(
    parent: CompositionContext? = null,
    preferencesLoaded: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) = this.setContent(
    parent = parent,
) {
    val userPreferences by userPreferencesRepository.data.collectAsStateWithLifecycle(
        initialValue = null
    )

    val settings = hiltViewModel<SettingsViewModel>()

    val navController = rememberNavController()
    val navigator = navController.rememberDestinationsNavigator()

    val preferences = if (userPreferences == null) {
        return@setContent
    } else {
        preferencesLoaded?.invoke()
        checkNotNull(userPreferences)
    }

    // Set engine always to MX
    if (preferences.webuiEngine != WebUIEngine.MX) {
        settings.update { copy(webuiEngine = WebUIEngine.MX) }
    }

    val isDarkMode = preferences.isDarkMode()
    val browserUriHandler = remember(isDarkMode) {
        BrowserUriHandler(
            context = this@setBaseContent,
            color = (if (isDarkMode) DarkBackground else Background).toColor()
        )
    }

    CoreFeatureFlags.Provide {
        SuFileComposition {
            MMRLXTheme(
                darkTheme = isDarkMode
            ) {
                MMRLAppTheme(
                    darkMode = preferences.isDarkMode(),
                    navController = navController,
                    themeColor = preferences.themeColor,
                    providerValues = arrayOf(
                        LocalUserPreferences provides preferences,
                        LocalNavController provides navController,
                        LocalSettings provides settings,
                        LocalBrowser provides browserUriHandler,
                        LocalDestinationsNavigator provides navigator
                    ),
                    content = content
                )
            }
        }
    }
}
