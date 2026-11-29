package com.dergoogler.mmrl.wx.ui.webui.pathHandlers

import android.util.Log
import com.dergoogler.mmrl.wx.model.module.caching
import com.dergoogler.mmrl.wx.model.module.cachingMaxAge
import com.dergoogler.mmrl.wx.model.module.getFileHeaders
import com.dergoogler.mmrl.wx.model.module.historyFallback
import com.dergoogler.mmrl.wx.model.module.historyFallbackFile
import com.dergoogler.mmrl.wx.ui.webui.module
import com.dergoogler.mmrl.wx.ui.webui.sufile
import com.dergoogler.mmrl.wx.ui.webui.util.Injection
import com.dergoogler.mmrl.wx.ui.webui.util.InjectionType
import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile
import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile.Companion.extension
import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile.Companion.isETagSupported
import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile.Companion.toWebRootFile
import com.dergoogler.mmrl.wx.ui.webui.util.addInjection
import com.dergoogler.mmrl.wx.ui.webui.util.asResponse
import com.dergoogler.mmrl.wx.ui.webui.util.errorResponse
import dev.mmrlx.nio.SuFile
import dev.mmrlx.nio.inputStream
import dev.mmrlx.webui.RouteRegistry
import dev.mmrlx.webui.WebUI
import dev.mmrlx.webui.WebUIInsets
import dev.mmrlx.webui.bundle.Bundle
import dev.mmrlx.webui.extra
import java.io.IOException

private val WebUI.disallowInjections get() = settings.extra("MXBNDL.DISALLOW_INJECTIONS", false)

private fun RouteRegistry.webrootFile(dir: SuFile): WebRootFile {
    val bundleSourceFile = sufile(dir, "bundle.mx")

    if (!bundleSourceFile.exists()) {
        return dir.toWebRootFile()
    }

    val bundleFile = Bundle(bundleSourceFile)
    val env = bundleFile.env()

    val allowDebugMode = env["WEBUI_DEBUG"].toBoolean()
    val allowInjections = env["DISALLOW_INJECTIONS"].toBoolean()
    settings.debug = allowDebugMode
    settings.extra["MXBNDL.DISALLOW_INJECTIONS"] = allowInjections

    return bundleFile.file("").toWebRootFile()
}

fun RouteRegistry.webrootPathHandler(dir: String) {
    val configBase = module.path.configDir
    val configStyleBase = sufile(configBase, "style")
    val configJsBase = sufile(configBase, "js")
    val customJsHead = sufile(configJsBase, "head")
    val customJsBody = sufile(configJsBase, "body")

    SuFile.createDirectories(customJsHead, customJsBody, configStyleBase)

    val directory = sufile(
        sufile(dir).getCanonicalDirPath()
    )

    val f = webrootFile(directory)


    val config = module.webrootConfig

    val jsExtensionRegex = Regex("^[cm]?js$")
    val staticExtensions = listOf(
        "js",
        "cjs",
        "mjs",
        "css",
        "png",
        "jpg",
        "jpeg",
        "gif",
        "svg",
        "woff",
        "woff2",
    )

    /**
     * Adds custom JavaScript files to HTML injections.
     */
    fun MutableList<Injection>.addScriptInjections(
        dir: SuFile,
        type: InjectionType,
    ) {
        val urlBase = "https://mui.kernelsu.org/.config/js/${type.name.lowercase()}"

        dir.exists { d ->
            d.list()
                .map { sufile(d, it) }
                .filter {
                    it.exists() &&
                            jsExtensionRegex.matches(it.extension)
                }
                .forEach {
                    addInjection(type) {
                        append("<script data-user-extension src=\"$urlBase/${it.name}\"")

                        if (it.extension == "mjs") {
                            append(" type=\"module\"")
                        }

                        append("></script>\n")
                    }
                }
        }
    }

    route("/favicon.ico") {
        response(
            module.icon?.inputStream()
        )
    }

    route("/") {
        val path = (
                if (request.path == "/") {
                    "index.html"
                } else {
                    request.path
                }
                ).removePrefix("/")

        try {
            Log.w("webroot", path)
            Log.w("webroot->BundleFile", f.getCanonicalFileIfChild(path).toString())
            Log.w("webroot->SuFile", directory.getCanonicalFileIfChild(path).toString())


            val file =
                f.getCanonicalFileIfChild(path) ?: directory.getCanonicalFileIfChild(path)
                    ?.toWebRootFile() ?: run {
                    return@route errorResponse(
                        title = "Failed",
                        description = {
                            +"The requested file: $path is outside the mounted directory: $f"
                        },
                        errorCode = "FILE_NOT_FOUND",
                    )
                }

            // History fallback.
            val fallbackFile = file.getCanonicalFileIfChild(config.historyFallbackFile)
            if (fallbackFile != null && !file.exists() && config.historyFallback) {
                val fallbackResponse = fallbackFile.asResponse()

                val headers = config.getFileHeaders(
                    baseUri = baseUri,
                    file = fallbackFile,
                    isHtml = true,
                )

                if (fallbackFile.isETagSupported) {
                    headers["ETag"] =
                        "${fallbackFile.length()}-${fallbackFile.lastModified()}"
                }

                fallbackResponse.responseHeaders = headers

                return@route fallbackResponse
            }

            val ext = file.extension
            val isHtml = ext == "html" || ext == "htm"

            val response = if (isHtml) {
                file.asResponse {
                    // Inject WebUI insets. These are required and should not be skipped
                    addInjection(insets.cssInject)

                    if (disallowInjections) return@asResponse

                    // Inject custom CSS files.
                    configStyleBase.exists {
                        it.listFiles { f ->
                            f.exists() && f.extension == "css"
                        }?.forEach { css ->
                            addInjection {
                                appendLine(
                                    "<link data-user-extension rel=\"stylesheet\" href=\"https://mui.kernelsu.org/.config/style/${css.name}\" type=\"text/css\" />"
                                )
                            }
                        }
                    }

                    // Inject custom JavaScript files.
                    addScriptInjections(
                        customJsHead,
                        InjectionType.HEAD,
                    )

                    addScriptInjections(
                        customJsBody,
                        InjectionType.BODY,
                    )

                }
            } else {
                file.asResponse()
            }

            // Resolve custom headers.
            val headers = config.getFileHeaders(
                baseUri = baseUri,
                file = file,
                isHtml = isHtml,
            )

            // Common response headers.
            if (ext in staticExtensions && config.caching) {
                headers["Cache-Control"] =
                    "public, max-age=${config.cachingMaxAge}"
            }

            if (file.isETagSupported) {
                headers["ETag"] =
                    "${file.length()}-${file.lastModified()}"
            }

            response.responseHeaders = headers

            return@route response
        } catch (e: IOException) {
            console.debugError(
                "Error opening webroot path: $path",
                e,
            )

            return@route errorResponse(
                title = "Failed",
                description = {
                    +e.message.toString()
                },
                errorCode = "FILE_NOT_FOUND",
            )
        }
    }
}

val WebUIInsets.cssInject
    get() = buildString {
        val sdg = css
            .replace(Regex("\t"), "\t\t")
            .replace(Regex("\n\\}"), "\n\t}")

        appendLine("<!-- WebUI X: Portable Insets Inject -->")
        appendLine("<style type=\"text/css\">")
        appendLine("\t$sdg")
        appendLine("</style>")
    }
