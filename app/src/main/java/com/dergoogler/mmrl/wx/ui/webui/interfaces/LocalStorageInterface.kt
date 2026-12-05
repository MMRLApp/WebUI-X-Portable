package com.dergoogler.mmrl.wx.ui.webui.interfaces

import com.dergoogler.mmrl.wx.ui.webui.atomicFile
import com.dergoogler.mmrl.wx.ui.webui.module
import com.dergoogler.mmrl.wx.ui.webui.sufile
import dev.mmrlx.nio.SuFile
import dev.mmrlx.webui.JavaScriptRegistry
import dev.mmrlx.webui.WebUI
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

internal fun JavaScriptRegistry.localStorageInterface() {
    val storage = WebUILocalStorage(
        this,
        sufile(module.path.configDir, "storage.json")
    )

    namespace("localStorage") {
        function("getItem") {
            storage.getItem(checkString(0))
        }

        function("setItem") {
            storage.setItem(checkString(0), checkString(1))
            null
        }

        function("removeItem") {
            storage.removeItem(checkString(0))
            null
        }

        function("clear") {
            storage.clear()
            null
        }

        function("key") {
            val index = checkString(0).toIntOrNull()
                ?: return@function null

            storage.key(index)
        }

        property("length") {
            storage.length()
        }

        property("keys") {
            storage.keys()
        }

        script("function(o){const P=Object.getPrototypeOf(o);Object.setPrototypeOf(o,new Proxy(P,{get(t,p,r){if(typeof p==='symbol'||p in t)return Reflect.get(t,p,r);const x=r.getItem(p);return x===null?void 0:x},set(t,p,v,r){if(typeof p==='symbol'||p in t)return Reflect.set(t,p,v,r);r.setItem(p,String(v));return!0}}))}")
    }
}

private class WebUILocalStorage(
    webui: WebUI,
    private val file: SuFile,
) {
    private val atomicFile = webui.atomicFile(file)

    private val lock = Any()

    // Insertion-ordered so key(index) stays stable.
    private val data = LinkedHashMap<String, String>()

    // Cached key list, invalidated on structural changes (add/remove/clear).
    private var keyCache: List<String>? = null

    // Single background thread for load + persist (daemon, never blocks JS thread).
    private val io: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "WebUILocalStorage-io").apply { isDaemon = true }
        }

    private val loaded = CountDownLatch(1)

    // Guarded by `lock`.
    private var flushScheduled = false

    init {
        io.execute {
            try {
                loadFromDisk()
            } finally {
                loaded.countDown()
            }
        }
    }

    private fun awaitLoaded() {
        if (loaded.count != 0L) loaded.await()
    }

    private fun loadFromDisk() {
        if (!file.exists()) return

        runCatching {
            val json = atomicFile.openRead().bufferedReader(Charsets.UTF_8).use {
                JSONObject(it.readText())
            }

            synchronized(lock) {
                val iterator = json.keys()
                while (iterator.hasNext()) {
                    val k = iterator.next()
                    if (!json.isNull(k)) {
                        data[k] = json.getString(k)
                    }
                }
                keyCache = null
            }
        }
    }

    /**
     * Debounced, coalesced background write. Must be called with [lock] held.
     */
    private fun scheduleFlush() {
        if (flushScheduled) return
        flushScheduled = true
        io.schedule({ flush() }, FLUSH_DELAY_MS, TimeUnit.MILLISECONDS)
    }

    private fun flush() {
        // Copy under lock (fast), serialize + write outside it.
        val snapshot: Map<String, String> = synchronized(lock) {
            flushScheduled = false
            LinkedHashMap(data)
        }

        val bytes = JSONObject().apply {
            snapshot.forEach { (k, v) -> put(k, v) }
        }.toString().toByteArray(Charsets.UTF_8)

        file.parentFile?.mkdirs()

        val output = atomicFile.startWrite()
        try {
            output.write(bytes)
            output.flush()
            atomicFile.finishWrite(output)
        } catch (_: Exception) {
            atomicFile.failWrite(output)
        }
    }

    /** Force a synchronous write of pending changes (call on WebUI destroy if you have a hook). */
    fun flushNow() {
        awaitLoaded()
        io.submit { flush() }.get()
    }

    fun getItem(key: String): String? {
        awaitLoaded()
        return synchronized(lock) { data[key] }
    }

    fun setItem(key: String, value: String) {
        awaitLoaded()
        synchronized(lock) {
            if (data.put(key, value) == null) keyCache = null
            scheduleFlush()
        }
    }

    fun removeItem(key: String) {
        awaitLoaded()
        synchronized(lock) {
            if (data.remove(key) != null) {
                keyCache = null
                scheduleFlush()
            }
        }
    }

    fun clear() {
        awaitLoaded()
        synchronized(lock) {
            data.clear()
            keyCache = null
            scheduleFlush()
        }
    }

    fun key(index: Int): String? {
        awaitLoaded()
        return synchronized(lock) {
            keyList().getOrNull(index)
        }
    }

    fun length(): Int {
        awaitLoaded()
        return synchronized(lock) { data.size }
    }

    fun keys(): JSONArray {
        awaitLoaded()
        return synchronized(lock) {
            JSONArray(keyList())
        }
    }

    // Must be called with [lock] held.
    private fun keyList(): List<String> =
        keyCache ?: data.keys.toList().also { keyCache = it }

    private companion object {
        const val FLUSH_DELAY_MS = 30L
    }
}