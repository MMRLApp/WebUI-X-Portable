package com.dergoogler.mmrl.wx.util.analytics

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.dergoogler.mmrl.wx.App
import com.snp.analytics.FlagSnapshot
import com.snp.analytics.SnpAnalytics
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

@OptIn(ExperimentalSerializationApi::class)
abstract class FeatureFlags<T : Any>(
    private val serializer: KSerializer<T>,
    private val defaults: T,
    private val defaultAnalytics: () -> SnpAnalytics = { App.analytics },
) {
    private val keys: List<String> by lazy {
        (0 until serializer.descriptor.elementsCount)
            .map { serializer.descriptor.getElementName(it) }
    }

    private val local = staticCompositionLocalOf { snapshot(defaultAnalytics()) }

    val current: T
        @Composable get() = local.current

    infix fun provides(value: T): ProvidedValue<T> = local provides value

    fun snapshot(analytics: SnpAnalytics = defaultAnalytics()): T =
        decode(analytics) { key, default -> analytics.isEnabled(key, default) }

    suspend fun get(analytics: SnpAnalytics = defaultAnalytics()): T {
        val cached = snapshot(analytics)
        val snap = suspendCancellableCoroutine<FlagSnapshot?> { continuation ->
            analytics.refreshFlags { result ->
                if (!continuation.isActive) return@refreshFlags
                result
                    .onSuccess { continuation.resume(it) }
                    .onFailure { error ->
                        Log.w("Flags", "Refresh failed: ${error.message}")
                        continuation.resume(null)
                    }
            }
        } ?: return cached

        return decode(analytics) { key, _ -> snap.isEnabled(key) }.also {
            Log.d("Flags", "${serializer.descriptor.serialName}=$it")
        }
    }

    @Composable
    fun rememberState(analytics: SnpAnalytics = defaultAnalytics()): State<T> {
        val state = remember(analytics) { mutableStateOf(snapshot(analytics)) }

        DisposableEffect(analytics) {
            val isDisposed = AtomicBoolean(false)
            state.value = snapshot(analytics)

            analytics.refreshFlags { result ->
                if (isDisposed.get()) return@refreshFlags
                result
                    .onSuccess { snap ->
                        val updated = decode(analytics) { key, _ -> snap.isEnabled(key) }
                        Log.d("Flags", "${serializer.descriptor.serialName}=$updated")
                        state.value = updated
                    }
                    .onFailure { error ->
                        Log.w("Flags", "Refresh failed: ${error.message}")
                    }
            }

            onDispose { isDisposed.set(true) }
        }

        return state
    }

    @Composable
    fun Provide(
        analytics: SnpAnalytics = defaultAnalytics(),
        content: @Composable () -> Unit,
    ) {
        val flags by produceState(initialValue = snapshot(analytics), analytics) {
            value = get(analytics)
        }
        CompositionLocalProvider(local provides flags, content = content)
    }

    private fun decode(
        analytics: SnpAnalytics,
        readFlag: (key: String, default: Boolean) -> Boolean,
    ): T {
        val defaultsJson = flagsJson.encodeToJsonElement(serializer, defaults) as JsonObject
        val json = buildJsonObject {
            keys.forEach { key ->
                val defaultValue = (defaultsJson[key] as? JsonPrimitive)
                    ?.content
                    ?.toBooleanStrictOrNull()
                    ?: false
                put(key, JsonPrimitive(readFlag(key, defaultValue)))
            }
        }
        return flagsJson.decodeFromJsonElement(serializer, json)
    }

    private companion object {
        val flagsJson = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
