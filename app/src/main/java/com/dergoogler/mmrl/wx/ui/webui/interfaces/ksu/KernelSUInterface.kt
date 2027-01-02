package com.dergoogler.mmrl.wx.ui.webui.interfaces.ksu

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Window
import android.widget.Toast
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dergoogler.mmrl.wx.model.module.killShellWhenBackground
import com.dergoogler.mmrl.wx.ui.webui.deprecatedFunction
import com.dergoogler.mmrl.wx.ui.webui.isRootMode
import com.dergoogler.mmrl.wx.ui.webui.module
import com.dergoogler.mmrl.wx.ui.webui.preferences
import com.dergoogler.mmrl.wx.ui.webui.util.Permissions
import com.dergoogler.mmrl.wx.ui.webui.util.dangerousFunction
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ShellUtils
import dev.mmrlx.webui.JavaScriptFunctionScope
import dev.mmrlx.webui.JavaScriptRegistry
import dev.mmrlx.webui.WebUI
import dev.mmrlx.webui.overlay.isOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private val JS_IDENTIFIER_REGEX = Regex("[A-Za-z_$][A-Za-z0-9_$]*")
private val ENV_KEY_REGEX = Regex("[A-Za-z_][A-Za-z0-9_]*")

private class KernelSUShell(private val webui: WebUI) : WebUI by webui {
    private val config
        get() = module.webrootConfig

    private val commands
        get() = if (!settings.isRootMode) arrayOf("sh") else arrayOf("su")

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val shellLock = Any()
    private val activeShells = ConcurrentHashMap.newKeySet<Shell>()

    init {
        onStop {
            if (config.killShellWhenBackground) {
                closeAllShells()
            }
        }

        onDestroy {
            scope.cancel()
            closeAllShells()
        }
    }

    fun createRootShell(globalMnt: Boolean = false): Shell {
        Shell.enableVerboseLogging = settings.debug

        val builder = Shell.Builder.create()
        if (globalMnt) {
            builder.setFlags(Shell.FLAG_MOUNT_MASTER)
        }

        val newShell = builder.build(*commands)
        synchronized(shellLock) {
            activeShells.add(newShell)
        }
        return newShell
    }

    fun <T> withNewRootShell(
        globalMnt: Boolean = false,
        block: Shell.() -> T,
    ): T {
        val currentShell = createRootShell(globalMnt)
        return try {
            currentShell.block()
        } finally {
            closeShell(currentShell)
        }
    }

    fun closeShell(shell: Shell) {
        synchronized(shellLock) {
            activeShells.remove(shell)
        }
        runCatching { shell.close() }
    }

    private fun closeAllShells() {
        val shells = synchronized(shellLock) {
            activeShells.toList().also { activeShells.clear() }
        }
        shells.forEach { shell ->
            runCatching { shell.close() }
        }
    }

    fun postToMain(runnable: Runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
        } else {
            mainHandler.post(runnable)
        }
    }
}

private fun shellQuote(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"

private fun processOptions(sb: StringBuilder, opts: JSONObject?) {
    val cwd = opts?.optString("cwd").orEmpty()
    if (cwd.isNotEmpty()) {
        sb.append("cd ")
            .append(shellQuote(cwd))
            .append(" || exit $?;")
    }

    opts?.optJSONObject("env")?.let { env ->
        env.keys().forEach { key ->
            require(ENV_KEY_REGEX.matches(key)) {
                "Invalid environment variable name: $key"
            }
            sb.append("export ")
                .append(key)
                .append("=")
                .append(shellQuote(env.optString(key, "")))
                .append(";")
        }
    }
}

private fun JavaScriptFunctionScope.optOptions(index: Int): JSONObject? =
    when (val value = if (isNull(index)) null else arguments.get(index)) {
        null -> null
        is JSONObject -> value
        is String -> JSONObject(value)
        else -> throw IllegalArgumentException(
            "bad argument #${index + 1} (object expected)"
        )
    }

/**
 * Validates a dotted JS callback path (e.g. "cb" or "window.__callbacks.exec1")
 * so arbitrary code cannot be injected into generated IIFEs.
 */
private fun requireSafeCallbackPath(callbackFunc: String): String {
    val segments = callbackFunc.split('.')
    require(
        callbackFunc.isNotBlank() &&
                segments.all { JS_IDENTIFIER_REGEX.matches(it) } &&
                segments.none { it in setOf("__proto__", "prototype", "constructor") }
    ) {
        "Invalid JavaScript callback path: $callbackFunc"
    }
    return callbackFunc
}

private fun hideSystemUI(window: Window) {
    WindowInsetsControllerCompat(window, window.decorView).let { controller ->
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

private fun showSystemUI(window: Window) {
    WindowInsetsControllerCompat(window, window.decorView)
        .show(WindowInsetsCompat.Type.systemBars())
}

/**
 * Legacy window.ksu interface.
 */
fun JavaScriptRegistry.kernelSUInterface() = namespace("ksu") {
    val io = KsuIO(this)
    val pm = KsuPM(this)
    val ksu = KernelSUShell(this)

    fun dispatchCallbackJs(
        callbackPath: String,
        bodyJs: String,
        tag: String = "KernelSUInterface",
    ) {
        ksu.postToMain {
            runJs(
                """
                (function() {
                    try {
                        var fn = $callbackPath;
                        if (typeof fn !== 'function' && (!fn || typeof fn.emit !== 'function')) {
                            return;
                        }
                        $bodyJs
                    } catch (e) {
                        console.error(${JSONObject.quote(tag)}, e);
                    }
                })();
                """.trimIndent()
            )
        }
    }

    function("mmrl") { true }

    function("toast") {
        val msg = checkString(0)
        webview.post {
            Toast.makeText(kontext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    activity {
        function("fullScreen") {
            if (isOverlay) {
                console.warn("fullScreen is not supported in overlay mode")
                return@function null
            }
            if (!preferences.allowWebUiFullscreen) {
                return@function null
            }

            val enable = checkBoolean(0)
            webview.post {
                if (enable) hideSystemUI(window) else showSystemUI(window)
            }
        }
    }

    dangerousFunction("execBool", Permissions.KSU.SHELL) {
        val cmd = checkString(0)
        ksu.withNewRootShell {
            ShellUtils.fastCmdResult(this, cmd)
        }
    }

    dangerousFunction("exec", Permissions.KSU.SHELL) {
        val cmd = checkString(0)

        if (size == 1) {
            return@dangerousFunction ksu.withNewRootShell {
                ShellUtils.fastCmd(this, cmd)
            }
        }

        val options = if (size >= 3) optOptions(1) else null
        val callbackFunc = requireSafeCallbackPath(checkString(size - 1))

        val finalCommand = StringBuilder().apply {
            processOptions(this, options)
            append(cmd)
        }

        ksu.scope.launch {
            try {
                val result = ksu.withNewRootShell(globalMnt = true) {
                    newJob()
                        .add(finalCommand.toString())
                        .to(ArrayList(), ArrayList())
                        .exec()
                }

                val stdout = JSONObject.quote(result.out.joinToString("\n"))
                val stderr = JSONObject.quote(result.err.joinToString("\n"))

                dispatchCallbackJs(
                    callbackPath = callbackFunc,
                    bodyJs = "fn(${result.code}, $stdout, $stderr);",
                    tag = "exec"
                )
            } catch (t: Throwable) {
                Log.e("KernelSUInterface", "exec failed", t)
                val error = JSONObject.quote(t.message ?: t.javaClass.simpleName)

                dispatchCallbackJs(
                    callbackPath = callbackFunc,
                    bodyJs = "fn(-1, \"\", $error);",
                    tag = "exec"
                )
            }
        }

        null
    }

    dangerousFunction("spawn", Permissions.KSU.SHELL) {
        val command = checkString(0)
        val args = optString(1, "")
        val options = optOptions(2)
        val callbackFunc = requireSafeCallbackPath(checkString(3))

        val finalCommand = StringBuilder().apply {
            processOptions(this, options)
            if (!TextUtils.isEmpty(args)) {
                append(command).append(" ")
                val argsArray = JSONArray(args)
                for (i in 0 until argsArray.length()) {
                    append(shellQuote(argsArray.getString(i))).append(" ")
                }
            } else {
                append(command)
            }
        }

        fun emitData(streamName: String, data: String) {
            val safeStream = requireSafeCallbackPath(streamName)
            val quotedData = JSONObject.quote(data)
            dispatchCallbackJs(
                callbackPath = "$callbackFunc.$safeStream",
                bodyJs = "fn.emit('data', $quotedData);",
                tag = "emitData"
            )
        }

        val stdout = object : CallbackList<String>({ ksu.postToMain(it) }) {
            override fun onAddElement(s: String) = emitData("stdout", s)
        }

        val stderr = object : CallbackList<String>({ ksu.postToMain(it) }) {
            override fun onAddElement(s: String) = emitData("stderr", s)
        }

        ksu.scope.launch {
            val shell = ksu.createRootShell(globalMnt = true)
            try {
                val result = shell.newJob()
                    .add(finalCommand.toString())
                    .to(stdout, stderr)
                    .enqueue()
                    .get()

                dispatchCallbackJs(
                    callbackPath = callbackFunc,
                    bodyJs = "fn.emit('exit', ${result.code});",
                    tag = "emitExit"
                )

                if (result.code != 0) {
                    val errorMessage = JSONObject.quote(result.err.joinToString("\n"))
                    dispatchCallbackJs(
                        callbackPath = callbackFunc,
                        bodyJs = """
                            var err = new Error($errorMessage);
                            err.exitCode = ${result.code};
                            fn.emit('error', err);
                        """.trimIndent(),
                        tag = "emitErr"
                    )
                }
            } catch (t: Throwable) {
                Log.e("KernelSUInterface", "spawn failed", t)
                val errorMessage = JSONObject.quote(t.message ?: t.javaClass.simpleName)
                dispatchCallbackJs(
                    callbackPath = callbackFunc,
                    bodyJs = """
                        var err = new Error($errorMessage);
                        fn.emit('error', err);
                    """.trimIndent(),
                    tag = "emitErr"
                )
            } finally {
                ksu.closeShell(shell)
            }
        }

        null
    }

    function("moduleInfo") {
        JSONObject()
            .put("moduleDir", module.path.moduleDir)
            .put("id", module.id)
            .toString()
    }

    deprecatedFunction(
        "listPackages",
        replaceWith = "ksu.pm().listPackages(type: string)",
        once = true
    ) {
        listPackages()
    }

    deprecatedFunction(
        "getPackagesInfo",
        replaceWith = "ksu.pm().getPackagesInfo(packages: string | string[])",
        once = true
    ) {
        getPackagesInfo()
    }

    dangerousFunction("io", Permissions.KSU.IO) { io.IoClass() }
    dangerousFunction("pm", Permissions.KSU.PM) { pm.PM() }
}
