package com.dergoogler.mmrl.wx

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.dergoogler.mmrl.wx.app.utils.NotificationUtils
import com.dergoogler.mmrl.wx.datastore.UserPreferencesRepository
import com.dergoogler.mmrl.wx.util.analytics.AppAnalyticsObserver
import com.dergoogler.mmrl.wx.util.currentProcessName
import com.dergoogler.mmrl.wx.util.extractZipFromAssets
import com.dergoogler.mmrl.wx.util.installCrashHandler
import com.snp.analytics.InstallIdStore
import com.snp.analytics.SnpAnalytics
import com.snp.analytics.SnpAnalyticsConfig
import dagger.hilt.android.HiltAndroidApp
import dev.mmrlx.nio.SuFile
import dev.mmrlx.utilities.app.LifecycleApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import javax.inject.Inject

@HiltAndroidApp
class App : LifecycleApplication() {
    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    override fun onCreate() {
        super.onCreate()

        NotificationUtils.init(this)

        lifecycleScope.launch(Dispatchers.IO) {
            SuFile.AutoInit(this@App)

            try {
                val filesDir = applicationContext.filesDir
                // KSU WebUI Demo by KOWX712 @ GitHub
                val output = File(filesDir, "modules/ksuwebui_demo")
                // bad apple by xx (backslashxx) & KOWX712 @ GitHub
                val output2 = File(filesDir, "modules/bad_apple")
                applicationContext.extractZipFromAssets("webuix-demo.zip", output)
                applicationContext.extractZipFromAssets("webuix-demo2.zip", output2)
            } catch (e: Exception) {
                e.printStackTrace()
                Log.e(TAG, "onCreate: $e")
            }
        }

        Companion.deviceId = AppInstanceIdProvider(this).getOrCreateId()
        analytics = SnpAnalytics.create(
            SnpAnalyticsConfig(
                baseUrl = BuildConfig.WINDOWS_BUILD_ID,
                apiKey = BuildConfig.WINDOWS_PUBLISHER_ID,
                appVersion = BuildConfig.VERSION_CODE.toString(),
                debug = BuildConfig.DEBUG,
                installIdStore = SharedPreferencesInstallIdStore(this),
                deviceId = Companion.deviceId,
                tracking = !BuildConfig.IS_SPOOFED_BUILD
            ),
        ).apply {
            if (BuildConfig.IS_SPOOFED_BUILD) return@apply
            lifecycleScope.launch(Dispatchers.IO) {
                userPreferencesRepository.data
                    .map { it.telemetry }
                    .distinctUntilChanged()
                    .collect { enabled ->
                        setTracking(enabled)
                    }
            }
        }

        if (currentProcessName() == applicationInfo.processName) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                AppAnalyticsObserver(
                    this,
                    analytics,
                    userPreferencesRepository
                )
            )
        }

        installCrashHandler()
    }

    companion object {
        const val TAG = "App"
        lateinit var analytics: SnpAnalytics
        lateinit var deviceId: String

        class AppInstanceIdProvider(private val context: Context) {
            private val prefs = context.getSharedPreferences("app_identity", Context.MODE_PRIVATE)

            fun getOrCreateId(): String {
                val existing = prefs.getString(KEY_INSTANCE_ID, null)
                if (existing != null) return existing

                return UUID.randomUUID().toString().also { newId ->
                    prefs.edit { putString(KEY_INSTANCE_ID, newId) }
                }
            }

            private companion object {
                const val KEY_INSTANCE_ID = "instance_id"
            }
        }

        class SharedPreferencesInstallIdStore(context: Context) : InstallIdStore {
            private val prefs = context.getSharedPreferences("snp_analytics", Context.MODE_PRIVATE)

            override fun getOrCreate(): String {
                prefs.getString("install_id", null)?.let { return it }
                val created = "dev_" + UUID.randomUUID().toString().replace("-", "").take(16)
                prefs.edit { putString("install_id", created) }
                return created
            }
        }
    }
}