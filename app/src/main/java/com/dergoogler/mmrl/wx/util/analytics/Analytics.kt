package com.dergoogler.mmrl.wx.util.analytics

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.dergoogler.mmrl.wx.App
import com.dergoogler.mmrl.wx.BuildConfig
import com.dergoogler.mmrl.wx.datastore.UserPreferencesRepository
import com.snp.analytics.SnpAnalytics
import com.snp.analytics.SnpEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.serializer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

fun Context.getAnalyticsCountryCode(): String {
    val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    val networkCountry = tm?.networkCountryIso?.takeIf { it.length == 2 }
    val simCountry = tm?.simCountryIso?.takeIf { it.length == 2 }
    val localeCountry = resources.configuration.locales[0]?.country?.takeIf { it.length == 2 }
        ?: Locale.getDefault().country
    return (networkCountry ?: simCountry ?: localeCountry).uppercase(Locale.ROOT)
        .ifBlank { "UNKNOWN" }
}

internal class AppAnalyticsObserver(
    private val context: Context,
    private val analytics: SnpAnalytics,
    private val userPreferencesRepository: UserPreferencesRepository,
) : DefaultLifecycleObserver {

    private var trackJob: Job? = null
    private var hasTrackedColdStart = false
    private var stoppedAtMs: Long? = null
    private val newSessionThresholdMs = 30_000L

    override fun onStart(owner: LifecycleOwner) {
        val now = System.currentTimeMillis()
        val isNewSession = stoppedAtMs?.let { now - it >= newSessionThresholdMs } ?: true
        stoppedAtMs = null

        // For strict once-per-process: replace condition with `if (hasTrackedColdStart) return`
        if (hasTrackedColdStart && !isNewSession) return
        hasTrackedColdStart = true

        trackJob?.cancel()

        trackJob = owner.lifecycleScope.launch(Dispatchers.IO) {
            val prefs = withTimeoutOrNull(2_000L.milliseconds) {
                userPreferencesRepository.data.first()
            }

            analytics.track(
                SnpEvent(
                    name = "app_opened",
                    deviceId = App.deviceId,
                    appVersion = BuildConfig.VERSION_CODE.toString(),
                    osVersion = Build.VERSION.SDK_INT.toString(),
                    country = context.getAnalyticsCountryCode(),
                    device = "${Build.MANUFACTURER} ${Build.MODEL}",
                    properties = mapOf(
                        "selected_root" to (prefs?.workingMode?.toPlatform()?.name ?: "UNKNOWN"),
                        "build_type" to BuildConfig.BUILD_TYPE
                    ),
                )
            )
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        stoppedAtMs = System.currentTimeMillis()
        trackJob?.cancel()
    }
}
