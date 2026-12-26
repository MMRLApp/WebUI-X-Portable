package com.dergoogler.mmrl.wx.model.module

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import java.io.IOException

data class ModuleAnalytics(
    private val context: Context,
    private val local: List<Module>,
    val totalModulesUsageBytes: Long,
) {
    val totalModules = local.size

    private fun getTotalByState(state: com.dergoogler.mmrl.platform.content.State) =
        local.filter { it.state == state }.size

    val totalEnabled = getTotalByState(com.dergoogler.mmrl.platform.content.State.ENABLE)
    val totalDisabled = getTotalByState(com.dergoogler.mmrl.platform.content.State.DISABLE)
    val totalUpdated = getTotalByState(com.dergoogler.mmrl.platform.content.State.UPDATE)

    val totalDeviceStorageBytes: Long
        get() {
            val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager

            return try {
                val storageStatsManager =
                    context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                val uuid = storageManager.getUuidForPath(Environment.getDataDirectory())
                val totalBytes = storageStatsManager.getTotalBytes(uuid)
                totalBytes
            } catch (e: IOException) {
                Log.d("ModuleAnalytics", "totalDeviceStorageBytes: $e")
                0L
            }
        }

    val totalStorageUsage get() = totalModulesUsageBytes.toFloat() / totalDeviceStorageBytes.toFloat()

    companion object {
        @Composable
        fun remember(modules: List<Module>): State<ModuleAnalytics> {
            val context = LocalContext.current
            return produceState(
                initialValue = ModuleAnalytics(context, emptyList(), 0L),
                modules
            ) {
                val totalModulesUsageBytes = modules.sumOf { it.calculateSize() }

                value = ModuleAnalytics(
                    context = context,
                    local = modules,
                    totalModulesUsageBytes = totalModulesUsageBytes
                )
            }
        }
    }
}


