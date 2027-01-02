package com.dergoogler.mmrl.wx.util

import android.content.Context
import android.content.Intent
import android.os.Process
import com.dergoogler.mmrl.wx.App
import com.dergoogler.mmrl.wx.R
import com.dergoogler.mmrl.wx.ui.activity.CrashHandlerActivity
import kotlin.system.exitProcess

@Volatile
private var isHandlingCrash = false

@Volatile
private var hasTrackedCrashInSession = false

private const val MAX_CRASH_PROPS_BYTES = 2048

fun Context.installCrashHandler() {
    val appContext = applicationContext
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        if (isHandlingCrash) {
            previousHandler?.uncaughtException(thread, throwable)
            return@setDefaultUncaughtExceptionHandler
        }
        isHandlingCrash = true

        try {
            throwable.printStackTrace()
            trackCrashOncePerSession(thread, throwable)
            appContext.startCrashActivity(thread, throwable)
        } catch (_: Throwable) {
            previousHandler?.uncaughtException(thread, throwable)
        } finally {
            Process.killProcess(Process.myPid())
            exitProcess(1)
        }
    }
}

private fun trackCrashOncePerSession(thread: Thread, throwable: Throwable) {
    try {
        val props = buildBoundedCrashProps(thread, throwable)
        App.analytics.track("crash", props)
    } catch (_: Throwable) {
        // Never block crash activity launch or process teardown on analytics.
    }
}

private fun buildBoundedCrashProps(
    thread: Thread,
    throwable: Throwable,
): Map<String, String> {
    val base = linkedMapOf(
        "thread" to thread.name.take(128),
        "exception" to throwable::class.java.name.take(256),
        "message" to (throwable.message ?: "").take(512),
        "is_brick" to (throwable is BrickException).toString(),
    )

    val stackBudget = (MAX_CRASH_PROPS_BYTES - estimatePropsBytes(base) - 256)
        .coerceAtLeast(0)
    val stack = throwable.stackTraceToString().takeUtf8Bytes(stackBudget)
    if (stack.isNotEmpty()) {
        base["stacktrace"] = stack
    }

    // Trim stacktrace further if key/separator overhead pushes over 2 KB.
    while (estimatePropsBytes(base) > MAX_CRASH_PROPS_BYTES) {
        val current = base["stacktrace"] ?: break
        if (current.isEmpty()) {
            base.remove("stacktrace")
            break
        }
        base["stacktrace"] = current.takeUtf8Bytes(current.encodeToByteArray().size / 2)
    }

    return base
}

private fun estimatePropsBytes(props: Map<String, String>): Int =
    props.entries.sumOf { (k, v) ->
        k.encodeToByteArray().size + v.encodeToByteArray().size + 4
    }

private fun String.takeUtf8Bytes(maxBytes: Int): String {
    if (maxBytes <= 0 || isEmpty()) return ""
    val bytes = encodeToByteArray()
    if (bytes.size <= maxBytes) return this

    var end = maxBytes.coerceAtMost(bytes.size)
    // Back off from UTF-8 continuation bytes (10xxxxxx) to avoid splitting a code point.
    while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
        end--
    }
    return String(bytes, 0, end, Charsets.UTF_8)
}

private fun Context.startCrashActivity(
    thread: Thread,
    throwable: Throwable,
) {
    val intent = Intent(this, CrashHandlerActivity::class.java).apply {
        putExtra("thread", thread.name)
        putExtra("message", throwable.message)
        if (throwable is BrickException) {
            putExtra("help", throwable.help)
        }
        putExtra("stacktrace", formatStackTrace(throwable))
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK
        )
    }
    startActivity(intent)
}

private fun Context.formatStackTrace(
    throwable: Throwable,
    numberOfLines: Int = 88,
): String {
    val lines = throwable.stackTraceToString().lines()

    return if (lines.size > numberOfLines) {
        val trimmed = lines.take(numberOfLines).joinToString("\n")
        val moreCount = lines.size - numberOfLines
        getString(R.string.stack_trace_truncated, trimmed, moreCount)
    } else {
        lines.joinToString("\n")
    }
}
