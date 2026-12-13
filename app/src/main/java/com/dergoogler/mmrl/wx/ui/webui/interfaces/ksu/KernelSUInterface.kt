package com.dergoogler.mmrl.wx.ui.webui.interfaces.ksu

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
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

private class KernelSUShell(private val webui: WebUI) : WebUI by webui {

    private val config
        get() = module.webrootConfig

    private val commands =
        if (!settings.isRootMode) arrayOf("sh") else arrayOf("su")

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

    /**
     * Creates an independently managed shell.
     */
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

    /**
     * Executes a block using a temporary shell.
     * The shell is always closed afterwards.
     */
    fun <T> withNewRootShell(
        globalMnt: Boolean = false,
        block: Shell.() -> T
    ): T {
        val currentShell = createRootShell(globalMnt)

        return try {
            currentShell.block()
        } finally {
            closeShell(currentShell)
        }
    }

    /**
     * Closes and unregisters a shell.
     */
    fun closeShell(shell: Shell) {
        synchronized(shellLock) {
            activeShells.remove(shell)
        }

        runCatching {
            shell.close()
        }
    }

    /**
     * Closes all currently active shells.
     */
    private fun closeAllShells() {
        synchronized(shellLock) {
            val shells = activeShells.toList()
            activeShells.clear()

            shells.forEach { shell ->
                runCatching {
                    shell.close()
                }
            }
        }
    }

    /**
     * Dispatches work asynchronously to the main thread.
     */
    fun postToMain(runnable: Runnable) {
        mainHandler.post(runnable)
    }
}

/**
 * Escapes a string for use as a POSIX shell argument.
 */
private fun shellQuote(value: String): String {
    return "'" + value.replace("'", "'\\''") + "'"
}

private fun processOptions(sb: StringBuilder, opts: JSONObject?) {
    val cwd = opts?.optString("cwd")

    if (!TextUtils.isEmpty(cwd)) {
        sb.append("cd ")
            .append(shellQuote(cwd!!))
            .append(" || exit $?;")
    }

    opts?.optJSONObject("env")?.let { env ->
        env.keys().forEach { key ->
            require(key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                "Invalid environment variable name: $key"
            }

            sb.append("export ")
                .append(key)
                .append("=")
                .append(shellQuote(env.getString(key)))
                .append(";")
        }
    }
}

/**
 * Options may arrive as an object or as a JSON string
 * (old JSON.stringify(options) callers).
 */
private fun JavaScriptFunctionScope.optOptions(index: Int): JSONObject? =
    when (val value = if (isNull(index)) null else arguments.get(index)) {
        null -> null
        is JSONObject -> value
        is String -> JSONObject(value)
        else -> throw IllegalArgumentException(
            "bad argument #${index + 1} (object expected)"
        )
    }

private fun hideSystemUI(window: Window) =
    WindowInsetsControllerCompat(
        window,
        window.decorView
    ).let { controller ->
        controller.hide(WindowInsetsCompat.Type.systemBars())

        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

private fun showSystemUI(window: Window) =
    WindowInsetsControllerCompat(
        window,
        window.decorView
    ).show(WindowInsetsCompat.Type.systemBars())

/**
 * Legacy window.ksu interface.
 */
fun JavaScriptRegistry.kernelSUInterface() = namespace("ksu") {

    val io = KsuIO(this)
    val pm = KsuPM(this)
    val ksu = KernelSUShell(this)

    // Legacy
    function("mmrl") {
        true
    }

    function("toast") {
        val msg = checkString(0)

        webview.post {
            Toast.makeText(
                kontext,
                msg,
                Toast.LENGTH_SHORT
            ).show()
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
                if (enable) {
                    hideSystemUI(window)
                } else {
                    showSystemUI(window)
                }
            }
        }
    }

    /**
     * execBool(cmd)
     */
    dangerousFunction("execBool", Permissions.KSU.SHELL) {
        val cmd = checkString(0)

        ksu.withNewRootShell {
            ShellUtils.fastCmdResult(this, cmd)
        }
    }

    /**
     * exec(cmd) -> String
     * exec(cmd, callback)
     * exec(cmd, options, callback)
     */
    dangerousFunction("exec", Permissions.KSU.SHELL) {
        val cmd = checkString(0)

        if (size == 1) {
            return@dangerousFunction ksu.withNewRootShell {
                ShellUtils.fastCmd(this, cmd)
            }
        }

        val options = if (size >= 3) optOptions(1) else null
        val callbackFunc = checkString(size - 1)

        val finalCommand = StringBuilder()

        processOptions(finalCommand, options)
        finalCommand.append(cmd)

        ksu.scope.launch {
            try {
                val result = ksu.withNewRootShell(globalMnt = true) {
                    newJob()
                        .add(finalCommand.toString())
                        .to(ArrayList(), ArrayList())
                        .exec()
                }

                val stdout = result.out.joinToString("\n")
                val stderr = result.err.joinToString("\n")

                ksu.postToMain(
                    Runnable {
                        runJs(
                            """
                            (function() {
                                try {
                                    $callbackFunc(
                                        ${result.code},
                                        ${JSONObject.quote(stdout)},
                                        ${JSONObject.quote(stderr)}
                                    );
                                } catch(e) {
                                    console.error(e);
                                }
                            })();
                            """.trimIndent()
                        )
                    }
                )
            } catch (t: Throwable) {
                android.util.Log.e(
                    "KernelSUInterface",
                    "exec failed",
                    t
                )

                val error = JSONObject.quote(
                    t.message ?: t.javaClass.simpleName
                )

                ksu.postToMain(
                    Runnable {
                        runJs(
                            """
                            (function() {
                                try {
                                    $callbackFunc(
                                        -1,
                                        "",
                                        $error
                                    );
                                } catch(e) {
                                    console.error(e);
                                }
                            })();
                            """.trimIndent()
                        )
                    }
                )
            }
        }

        null
    }

    /**
     * spawn(command, args, options, callback)
     *
     * callback emits:
     *   stdout -> data
     *   stderr -> data
     *   exit   -> exit code
     *   error  -> Error
     */
    dangerousFunction("spawn", Permissions.KSU.SHELL) {
        val command = checkString(0)
        val args = optString(1, "")
        val options = optOptions(2)
        val callbackFunc = checkString(3)

        val finalCommand = StringBuilder()

        processOptions(finalCommand, options)

        if (!TextUtils.isEmpty(args)) {
            finalCommand.append(command).append(" ")

            val argsArray = JSONArray(args)

            for (i in 0 until argsArray.length()) {
                finalCommand
                    .append(shellQuote(argsArray.getString(i)))
                    .append(" ")
            }
        } else {
            finalCommand.append(command)
        }

        val emitData = fun(name: String, data: String) {
            ksu.postToMain(
                Runnable {
                    runJs(
                        """
                        (function() {
                            try {
                                $callbackFunc.$name.emit(
                                    'data',
                                    ${JSONObject.quote(data)}
                                );
                            } catch(e) {
                                console.error('emitData', e);
                            }
                        })();
                        """.trimIndent()
                    )
                }
            )
        }

        val stdout = object : CallbackList<String>({ runnable ->
            ksu.postToMain(runnable)
        }) {
            override fun onAddElement(s: String) {
                emitData("stdout", s)
            }
        }

        val stderr = object : CallbackList<String>({ runnable ->
            ksu.postToMain(runnable)
        }) {
            override fun onAddElement(s: String) {
                emitData("stderr", s)
            }
        }

        ksu.scope.launch {
            val shell = ksu.createRootShell(globalMnt = true)

            try {
                val future = shell.newJob()
                    .add(finalCommand.toString())
                    .to(stdout, stderr)
                    .enqueue()

                // This runs on Dispatchers.IO, not the main thread.
                val result = future.get()

                ksu.postToMain(
                    Runnable {
                        runJs(
                            """
                            (function() {
                                try {
                                    $callbackFunc.emit(
                                        'exit',
                                        ${result.code}
                                    );
                                } catch(e) {
                                    console.error('emitExit', e);
                                }
                            })();
                            """.trimIndent()
                        )
                    }
                )

                if (result.code != 0) {
                    val errorMessage = JSONObject.quote(
                        result.err.joinToString("\n")
                    )

                    ksu.postToMain(
                        Runnable {
                            runJs(
                                """
                                (function() {
                                    try {
                                        var err = new Error($errorMessage);
                                        err.exitCode = ${result.code};

                                        $callbackFunc.emit('error', err);
                                    } catch(e) {
                                        console.error('emitErr', e);
                                    }
                                })();
                                """.trimIndent()
                            )
                        }
                    )
                }
            } catch (t: Throwable) {
                android.util.Log.e(
                    "KernelSUInterface",
                    "spawn failed",
                    t
                )

                val errorMessage = JSONObject.quote(
                    t.message ?: t.javaClass.simpleName
                )

                ksu.postToMain(
                    Runnable {
                        runJs(
                            """
                            (function() {
                                try {
                                    var err = new Error($errorMessage);
                                    $callbackFunc.emit('error', err);
                                } catch(e) {
                                    console.error('emitErr', e);
                                }
                            })();
                            """.trimIndent()
                        )
                    }
                )
            } finally {
                ksu.closeShell(shell)
            }
        }

        null
    }

    function("moduleInfo") {
        val currentModuleInfo = JSONObject()

        currentModuleInfo.put("moduleDir", module.path.moduleDir)
        currentModuleInfo.put("id", module.id)

        currentModuleInfo.toString()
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

    dangerousFunction("io", Permissions.KSU.IO) {
        io.IoClass()
    }

    dangerousFunction("pm", Permissions.KSU.PM) {
        pm.PM()
    }
}
