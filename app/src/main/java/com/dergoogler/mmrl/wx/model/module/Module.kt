@file:Suppress("RedundantNullableReturnType")

package com.dergoogler.mmrl.wx.model.module

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.dergoogler.mmrl.wx.R
import com.dergoogler.mmrl.wx.datastore.model.WebUIEngine
import com.dergoogler.mmrl.wx.datastore.providable.LocalUserPreferences
import com.dergoogler.mmrl.wx.model.module.ModulePath.Companion.PROP_FILE
import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile
import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile.Companion.toWebRootFile
import dev.mmrlx.nio.SuFile
import dev.mmrlx.nio.inputStream
import dev.mmrlx.utilities.obj.asOrDefault
import dev.mmrlx.webui.bundle.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import java.io.InputStream
import com.dergoogler.mmrl.wx.ui.webui.activity.NewProcessWebUIActivity as MxWebUIActivity

data class Module(
    val adbPath: AdbPath,
    private val properties: Map<String, Any>,
    private val context: Context? = null,
    private val webuiEngine: WebUIEngine,
) : Comparable<Module> {
    val id: String = properties["id"].asOrDefault("")
    val path: ModulePath = ModulePath(adbPath, id)
    val webrootConfig: WebrootConfig = WebrootConfig(this)
    val name: String = properties.get(NA, "name")
    val version: String = properties.get(NA, "version")
    val versionCode: Int = properties.get(-1, "versionCode")
    val author: String = properties.get(NA, "author")
    val description: String = properties.get(NA, "description")

    private val metaModuleBoolean = properties.get(false, "metamodule")
    private val metaModuleInt = properties.get(0, "metamodule")
    val metaModule: Boolean = metaModuleBoolean || metaModuleInt != 0

    val banner: WebRootFile? by lazy {
        (webrootConfig.cover ?: properties.get<String?>(
            null,
            "banner",
            "cover"
        )).relativeModuleOrWebrootDirOrBundle
    }

    val icon: WebRootFile? by lazy {
        (webrootConfig.icon ?: properties.get<String?>(
            null,
            "webuiIcon",
            "icon"
        )).relativeModuleOrWebrootDirOrBundle
    }

    val hasWebUI: Boolean by lazy {
        val webroot = SuFile(path.webrootDir)
        val index = webroot.resolve("index.html")
        val bundle = webroot.resolve("bundle.mx")
        (bundle.exists() && bundle.isFile) || (webroot.exists() && index.isFile)
    }

    val bundle: Bundle<SuFile>? by lazy {
        try {
            val webroot = SuFile(path.webrootDir)
            val bundle = webroot.resolve("bundle.mx")

            if (!bundle.exists()) return@lazy null

            return@lazy Bundle(bundle)
        } catch (e: Exception) {
            Log.e("Module", "Failed to read bundle.mx", e)
            return@lazy null
        }
    }
//
//    val state: ModuleState by lazy {
//        SuFile(path.removeFile).apply {
//            if (exists()) return@lazy ModuleState.REMOVE
//        }
//
//        SuFile(path.disableFile).apply {
//            if (exists()) return@lazy ModuleState.DISABLE
//        }
//
//        SuFile(path.updateFile).apply {
//            if (exists()) return@lazy ModuleState.UPDATE
//        }
//
//        return@lazy ModuleState.ENABLE
//    }

    val state: com.dergoogler.mmrl.platform.content.State by lazy {
        SuFile(path.removeFile).apply {
            if (exists()) return@lazy com.dergoogler.mmrl.platform.content.State.REMOVE
        }

        SuFile(path.disableFile).apply {
            if (exists()) return@lazy com.dergoogler.mmrl.platform.content.State.DISABLE
        }

        SuFile(path.updateFile).apply {
            if (exists()) return@lazy com.dergoogler.mmrl.platform.content.State.UPDATE
        }

        return@lazy com.dergoogler.mmrl.platform.content.State.ENABLE
    }

    val lastUpdated: Long by lazy {
        path.files.map { SuFile(it) }.forEach {
            if (it.exists()) {
                return@lazy it.lastModified()
            }
        }

        return@lazy 0L
    }

    private val shortcutManager = context?.getSystemService(ShortcutManager::class.java)
    val shortcutId get() = "shortcut_${id}_${webuiEngine.name.lowercase()}"

    fun hasShortcut(): Boolean {
        if (context == null) return false

        if (shortcutManager == null) {
            Toast.makeText(
                context,
                context.getString(R.string.shortcut_not_supported),
                Toast.LENGTH_SHORT
            )
                .show()
            return false
        }

        if (shortcutManager.pinnedShortcuts.any { it.id == shortcutId }) {
            return true
        }

        return false
    }

    fun createShortcut(
        webuiContext: Boolean = false,
        title: String = if (this.webrootConfig.title.isNullOrBlank()) name else this.webrootConfig.title!!,
        iconUri: String? = this.icon?.path,
    ): Boolean {
        if (context == null) return false

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        val shortcutId = "shortcut_${id}"

        if (!shortcutManager.isRequestPinShortcutSupported) {
            Toast.makeText(
                context,
                context.getString(R.string.shortcut_not_supported),
                Toast.LENGTH_SHORT
            )
                .show()
            return false
        }

        if (shortcutManager.pinnedShortcuts.any { it.id == shortcutId }) {
            if (!webuiContext) Toast.makeText(
                context,
                context.getString(R.string.shortcut_already_exists),
                Toast.LENGTH_SHORT
            )
                .show()
            return false
        }

        val bitmap = loadShortcutBitmap(webuiContext, iconUri)
        if (bitmap == null) {
            Toast.makeText(
                context,
                context.getString(R.string.shortcut_icon_invalid),
                Toast.LENGTH_SHORT
            )
                .show()
            return false
        }

        val shortcutIntent = Intent(context, MxWebUIActivity::class.java).apply {
            putExtra("MODULE_ID", id)
            action = Intent.ACTION_VIEW
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }

        val shortcut = ShortcutInfo.Builder(context, shortcutId)
            .setShortLabel(title)
            .setLongLabel(title)
            .setIcon(Icon.createWithAdaptiveBitmap(bitmap))
            .setIntent(shortcutIntent)
            .build()

        shortcutManager.requestPinShortcut(shortcut, null)
        return true
    }

    private fun loadShortcutBitmap(
        webuiContext: Boolean,
        iconUri: String?,
    ) = runCatching {
        if (context == null) return@runCatching null
        if (iconUri != null && !webuiContext) {
            context.contentResolver.openInputStream(iconUri.toUri()).use { input ->
                input?.let { BitmapFactory.decodeStream(it) }
            }
        } else {
            icon?.inputStream()?.buffered()?.use { BitmapFactory.decodeStream(it) }
        }
    }.getOrNull()

    suspend fun calculateSize(): Long = withContext(Dispatchers.IO) {
        val root = SuFile(adbPath.modulesDir, id)

        if (!root.exists() || root.isSymlink()) {
            return@withContext 0L
        }

        calculateSizeFast(root)
    }

    private fun calculateSizeFast(root: SuFile): Long {
        val pending = ArrayDeque<SuFile>()
        pending.add(root)

        var totalSize = 0L

        while (pending.isNotEmpty()) {
            val current = pending.removeLast()

            if (current.isSymlink()) continue

            when {
                current.isFile -> {
                    totalSize += current.length()
                }

                current.isDirectory -> {
                    val children = current.listFiles() ?: continue

                    for (child in children) {
                        if (!child.isSymlink()) {
                            pending.add(child)
                        }
                    }
                }
            }
        }

        return totalSize
    }

    override fun compareTo(other: Module): Int = id.compareTo(other.id)

    private val String?.relativeModuleOrWebrootDirOrBundle: WebRootFile?
        get() {
            if (this.isNullOrBlank()) return null

            val webrootFile = SuFile(path.webrootDir, this)
            if (webrootFile.isFile) return webrootFile.toWebRootFile()

            val moduleFile = SuFile(path.moduleDir, this)
            if (moduleFile.isFile) return moduleFile.toWebRootFile()

            val bundleFile = bundle?.file(this)
            if (bundleFile != null && bundleFile.isFile()) return bundleFile.toWebRootFile()

            return null
        }

    private inline fun <reified T> Map<String, Any>.get(
        defaultValue: T,
        vararg aliases: String,
    ): T {
        for (alias in aliases) {
            this[alias]?.let {
                return it.asOrDefault(defaultValue)
            }
        }

        for (alias in aliases) {
            val value = webrootConfig.get<T?>(alias, defaultValue)
            if (value != null) {
                return value
            }
        }

        return defaultValue
    }

    companion object {
        private const val NA = "N/A"
        internal fun readProps(input: InputStream): Map<String, Any> {
            val result = linkedMapOf<String, Any>()

            input.bufferedReader().useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.trim()

                    if (line.isEmpty()) return@forEach
                    if (line.startsWith("#") || line.startsWith("!")) return@forEach

                    var separatorIndex = -1
                    var escaped = false

                    for (i in line.indices) {
                        val c = line[i]

                        if (escaped) {
                            escaped = false
                            continue
                        }

                        if (c == '\\') {
                            escaped = true
                            continue
                        }

                        if (c == '=' || c == ':') {
                            separatorIndex = i
                            break
                        }
                    }

                    val key: String
                    val rawValue: String

                    if (separatorIndex >= 0) {
                        key = line.substring(0, separatorIndex)
                            .replace("\\=", "=")
                            .replace("\\:", ":")
                            .trim()

                        rawValue = line.substring(separatorIndex + 1).trim()
                    } else {
                        key = line
                        rawValue = ""
                    }

                    result[key] = parseValue(rawValue)
                }
            }

            return result
        }

        private fun parseValue(value: String): Any {
            val v = value.trim()

            return when {
                v.equals("true", ignoreCase = true) -> true
                v.equals("false", ignoreCase = true) -> false

                v.toIntOrNull() != null -> v.toInt()

                v.toLongOrNull() != null -> v.toLong()

                v.toDoubleOrNull() != null -> v.toDouble()

                else -> v
            }
        }

        val Empty get() = Module(AdbPath.Empty, emptyMap(), webuiEngine = WebUIEngine.MX)

        @Composable
        fun rememberBasePath(): State<ModuleUIState> {
            val prefs = LocalUserPreferences.current
            val context = LocalContext.current

            return produceState<ModuleUIState>(
                initialValue = ModuleUIState.Loading,
                prefs.workingMode
            ) {
                val initialized = SuFile.AutoInit(context)

                if (!initialized) {
                    value = ModuleUIState.Error.SuInitFailed()
                    return@produceState
                }

                val basePath: String? = prefs.getAdbPath(context)

                if (basePath == null) {
                    value = ModuleUIState.Error.MissingAdbPath()
                    return@produceState
                }

                val baseFileDir = SuFile(basePath)

                if (!baseFileDir.exists()) {
                    value = ModuleUIState.Error.ModuleNotFound()
                    return@produceState
                }

                value = ModuleUIState.ReadyBasePath(baseFileDir)
            }
        }

        @Composable
        fun rememberCreate(id: String): State<ModuleUIState> {
            val prefs = LocalUserPreferences.current
            val context = LocalContext.current

            return produceState<ModuleUIState>(
                initialValue = ModuleUIState.Loading,
                id,
                prefs.workingMode
            ) {
                val initialized = SuFile.AutoInit(context)

                if (!initialized) {
                    value = ModuleUIState.Error.SuInitFailed()
                    return@produceState
                }

                val basePath: String? = prefs.getAdbPath(context)

                if (basePath == null) {
                    value = ModuleUIState.Error.MissingAdbPath()
                    return@produceState
                }

                val adbPath = AdbPath(basePath)

                val moduleDir = SuFile(adbPath.modulesDir, id)

                if (!moduleDir.exists()) {
                    value = ModuleUIState.Error.ModuleNotFound()
                    return@produceState
                }

                val propsFile = SuFile(moduleDir, "module.prop")

                if (!propsFile.exists()) {
                    value = ModuleUIState.Error.InvalidModule()
                    return@produceState
                }

                val props = propsFile.inputStream()
                    .use { readProps(it) }

                value = ModuleUIState.Ready(
                    Module(adbPath, props, context, prefs.webuiEngine)
                )
            }
        }

        fun fromZip(adbPath: AdbPath, file: File, engine: WebUIEngine): Module? {
            val zipFile = ZipFile.Builder().setFile(file).get()
            val entry = zipFile.getEntry(PROP_FILE) ?: return null
            return zipFile.getInputStream(entry).use {
                Module(adbPath, readProps(it), webuiEngine = engine)
            }
        }
    }
}