package com.dergoogler.mmrl.wx.ui.webui.util

import com.dergoogler.mmrl.wx.ui.webui.util.WebRootFile.Companion.extension
import com.dergoogler.mmrl.wx.util.MimeUtil
import dev.mmrlx.nio.SuFile
import dev.mmrlx.utilities.io.emptyInputStream
import dev.mmrlx.webui.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

enum class ResponseStatus(val code: Int, val reasonPhrase: String) {
    OK(200, "OK"),
    NOT_FOUND(404, "Not Found"),
    FORBIDDEN(403, "Forbidden"),
}

private data class FileResource(
    val path: String,
    val extension: String?,
    val exists: () -> Boolean,
    val openStream: () -> InputStream,
)

private fun WebRootFile.toResource() = FileResource(
    path = path,
    extension = extension,
    exists = ::exists,
    openStream = { inputStream() ?: emptyInputStream() },
)

private fun SuFile.toResource() = FileResource(
    path = path,
    extension = name.substringAfterLast('.', "").ifEmpty { null },
    exists = ::exists,
    openStream = ::inputStream,
)

const val encoding = "UTF-8"

val headers
    get() = mapOf(
        "Client-Via" to "MMRL WebUI",
        "Access-Control-Allow-Origin" to "*",
    )

private fun errorResponse(status: ResponseStatus) = WebResourceResponse(
    null,
    encoding,
    status.code,
    status.reasonPhrase,
    headers,
    emptyInputStream(),
)

val notFoundResponse = errorResponse(ResponseStatus.NOT_FOUND)
val forbiddenResponse = errorResponse(ResponseStatus.FORBIDDEN)

private fun ByteArray.indexOfTag(tag: String): Int {
    val target = tag.toByteArray(Charsets.UTF_8)
    if (target.isEmpty() || size < target.size) return -1

    for (i in 0..size - target.size) {
        var matched = true
        for (j in target.indices) {
            val a = this[i + j].toInt().toChar().lowercaseChar()
            val b = target[j].toInt().toChar().lowercaseChar()
            if (a != b) {
                matched = false
                break
            }
        }
        if (matched) return i
    }
    return -1
}

fun InputStream.inject(fromTag: (ByteArray) -> Int, code: String): InputStream {
    val htmlBytes = readBytes()
    val index = fromTag(htmlBytes)
    if (index == -1) return ByteArrayInputStream(htmlBytes)

    val codeBytes = code.toByteArray(Charsets.UTF_8)
    val combined = ByteArray(htmlBytes.size + codeBytes.size).apply {
        htmlBytes.copyInto(this, destinationOffset = 0, startIndex = 0, endIndex = index)
        codeBytes.copyInto(this, destinationOffset = index)
        htmlBytes.copyInto(
            this,
            destinationOffset = index + codeBytes.size,
            startIndex = index,
            endIndex = htmlBytes.size,
        )
    }
    return ByteArrayInputStream(combined)
}

fun InputStream.headInject(code: String): InputStream =
    inject({ it.indexOfTag("</head>") }, code)

fun InputStream.bodyInject(code: String): InputStream =
    inject({ it.indexOfTag("</body>") }, code)

enum class InjectionType {
    HEAD, BODY
}

fun MutableList<Injection>.addInjection(
    type: InjectionType = InjectionType.HEAD,
    code: StringBuilder.() -> Unit,
) = addInjection(buildString(code), type)

fun MutableList<Injection>.addInjection(
    code: String,
    type: InjectionType = InjectionType.HEAD,
) = add(Injection(type, code))

data class Injection(
    val type: InjectionType,
    val code: String,
)

@Throws(IOException::class)
fun WebRootFile.asResponse(injects: List<Injection>? = null): WebResourceResponse =
    toResource().toResponse(injects)

@Throws(IOException::class)
fun SuFile.asResponse(injects: List<Injection>? = null): WebResourceResponse =
    toResource().toResponse(injects)

@Throws(IOException::class)
private fun FileResource.toResponse(injects: List<Injection>?): WebResourceResponse {
    if (!exists()) return notFoundResponse

    val mimeType = MimeUtil.getMimeFromFileName(path)
    val injectedStream = injects?.fold(openStream()) { currentStream, inject ->
        when (inject.type) {
            InjectionType.HEAD -> currentStream.headInject(inject.code)
            InjectionType.BODY -> currentStream.bodyInject(inject.code)
        }
    } ?: openStream()

    val finalStream = if (extension == "svgz") GZIPInputStream(injectedStream) else injectedStream

    return WebResourceResponse(
        mimeType,
        encoding,
        ResponseStatus.OK.code,
        ResponseStatus.OK.reasonPhrase,
        headers,
        finalStream,
    )
}