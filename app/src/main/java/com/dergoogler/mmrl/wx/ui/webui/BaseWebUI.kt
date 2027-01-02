package com.dergoogler.mmrl.wx.ui.webui

import android.net.Uri
import android.os.Build
import android.system.OsConstants.O_RDONLY
import androidx.compose.material3.ColorScheme
import com.dergoogler.mmrl.ext.managerVersion
import com.dergoogler.mmrl.wx.datastore.model.UserPreferences
import com.dergoogler.mmrl.wx.datastore.model.WebUILaunchMode
import com.dergoogler.mmrl.wx.datastore.model.WorkingMode
import com.dergoogler.mmrl.wx.datastore.model.WorkingMode.Companion.isRoot
import com.dergoogler.mmrl.wx.model.flags.LegacyInterfaceFlagsData
import com.dergoogler.mmrl.wx.model.module.Module
import com.dergoogler.mmrl.wx.ui.webui.interfaces.appInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.fileSystemInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.ksu.kernelSUInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.legacy.legacyFileInputInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.legacy.legacyFileOutputInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.legacy.legacyModuleInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.localStorageInterface
import com.dergoogler.mmrl.wx.ui.webui.interfaces.moduleInterface
import com.dergoogler.mmrl.wx.ui.webui.pathHandlers.internalPathHandler
import com.dergoogler.mmrl.wx.ui.webui.pathHandlers.ksu.iconPathHandler
import com.dergoogler.mmrl.wx.ui.webui.pathHandlers.suRoute
import com.dergoogler.mmrl.wx.util.withNewRootShell
import com.topjohnwu.superuser.ShellUtils
import dev.mmrlx.nio.AtomicSuFile
import dev.mmrlx.nio.SuFile
import dev.mmrlx.nio.SuFileInputStream
import dev.mmrlx.nio.SuFileOutputStream
import dev.mmrlx.nio.SuRandomAccessFile
import dev.mmrlx.webui.WebUI
import java.io.File

private fun WebUI.userAgent(prefs: UserPreferences): String {
    val versionCode = kontext.managerVersion.second

    val platform = prefs.workingMode

    val platformVersion = if (platform == WorkingMode.MODE_NON_ROOT) {
        -1
    } else {
        (withNewRootShell { ShellUtils.fastCmd(this, "su -V") }).toIntOrNull() ?: -1
    }

    val osVersion = Build.VERSION.RELEASE
    val deviceModel = Build.MODEL

    return "WebUI X/$versionCode (Linux; Android $osVersion; $deviceModel; ${platform.toString}/$platformVersion)"
}

fun WebUI.base(
    module: Module,
    colorScheme: ColorScheme,
    prefs: UserPreferences,
    isDebug: Boolean = false,
    legacyInterfaceFlags: LegacyInterfaceFlagsData,
): WebUI = this.factories {
    inputStreamFactory { paths ->
        val path = paths.first
        val mode: Int = paths[1, O_RDONLY]
        SuFileInputStream(SuFile(path), mode, 0)
    }

    outputStreamFactory { paths ->
        val path = paths.first
        val append = paths[1, false]
        SuFileOutputStream(path, append)
    }

    randomAccessFileFactory { paths ->
        val path = paths.first
        val mode = paths[1, "r"]
        SuRandomAccessFile(path, mode)
    }

    fileFactory { paths ->
        SuFile(*paths)
    }

    atomicFileFactory { paths ->
        val file = when (val p = paths.first()) {
            is SuFile -> p
            is File -> sufile(p)
            is String -> sufile(p)
            is Uri -> sufile(p.toString())
            else -> throw IllegalArgumentException("Path must be a `java.lang.String`, `java.io.File` or a `android.net.Uri`")
        }

        AtomicSuFile(file)
    }
}
    .settings {
        schemeWhitelist += "ksu"
        useDefaultApplicationInterface = false
        useDefaultFileSystem = false
        debug = isDebug
        forceKillProcess =
            prefs.forceKillWebUIProcess && prefs.webuiLaunchMode == WebUILaunchMode.SEPARATE_PROCESS
        userAgentString = userAgent(prefs)
        darkMode = prefs.isDarkMode()
        showEventPayloadInConsole = prefs.logEventPayload

        extra["module"] = module
        extra["disableGlobalExitConfirm"] = prefs.disableGlobalExitConfirm
        extra["isRootMode"] = prefs.workingMode.isRoot
        extra["workingMode"] = prefs.workingMode
        extra["mdColorScheme"] = colorScheme
        extra["preferences"] = prefs
    }
    .registerJavaScriptInterfaces {
        moduleInterface()
        kernelSUInterface()
        appInterface()
        fileSystemInterface()
        localStorageInterface()
        // legacy
        if (legacyInterfaceFlags.moduleInterface) legacyModuleInterface()
        if (legacyInterfaceFlags.fileInputInterface) legacyFileInputInterface()
        if (legacyInterfaceFlags.fileOutputInterface) legacyFileOutputInterface()
    }
    .backHandlers()
    .client {}
    .chromeClient { }
    .registerRoutes {
        // ksu://icon/
        iconPathHandler()
    }
    .registerRoutes {
        internalPathHandler()
        suRoute(
            "/.${module.id}", module.path.moduleDir
        )
        suRoute(
            "/.adb", module.adbPath.baseDir
        )
        suRoute(
            "/.config", module.path.configDir
        )
        suRoute(
            "/.local", module.adbPath.localDir
        )
    }