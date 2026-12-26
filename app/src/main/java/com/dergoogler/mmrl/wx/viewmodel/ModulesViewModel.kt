
// ModulesViewModel.kt

package com.dergoogler.mmrl.wx.viewmodel

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dergoogler.mmrl.platform.content.State
import com.dergoogler.mmrl.wx.datastore.UserPreferencesRepository
import com.dergoogler.mmrl.wx.datastore.model.ModulesMenu
import com.dergoogler.mmrl.wx.datastore.model.Option
import com.dergoogler.mmrl.wx.model.module.AdbPath
import com.dergoogler.mmrl.wx.model.module.Module
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mmrlx.nio.SuFile
import dev.mmrlx.nio.SuFileSystemManager
import dev.mmrlx.nio.inputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class ModulesViewModel @Inject constructor(
    private val application: Application,
    private val userPreferencesRepository: UserPreferencesRepository,
) : AndroidViewModel(application) {

    val context: Context
        get() = application.applicationContext

    private val sourceFlow = MutableStateFlow<List<Module>>(emptyList())

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _refreshDone = Channel<Unit>(Channel.CONFLATED)
    val refreshDone = _refreshDone.receiveAsFlow()

    private val keyFlow = MutableStateFlow("")
    val query: StateFlow<String> = keyFlow.asStateFlow()

    private val _isSearch = MutableStateFlow(false)
    val isSearch: StateFlow<Boolean> = _isSearch.asStateFlow()

    private val modulesMenu =
        userPreferencesRepository.data.map { it.modulesMenu }

    /*
     * Module size cache.
     *
     * Key: module ID
     * Value: calculated size in bytes
     *
     * This cache is independent of the UI sorting Flow.
     */
    private val sizeCache = MutableStateFlow<Map<String, Long>>(emptyMap())

    /*
     * Forces recalculation after an explicit module refresh,
     * even if the resulting Module list is equal to the previous list.
     */
    private val sizeGeneration = MutableStateFlow(0)

    /*
     * Prevents simultaneous module refresh operations.
     */
    private val refreshMutex = Mutex()

    /*
     * Module list.
     *
     * This Flow never performs filesystem traversal.
     * It only sorts using already available cached sizes.
     */
    val local: StateFlow<List<Module>> = combine(
        keyFlow,
        sourceFlow,
        modulesMenu,
        sizeCache,
    ) { key, source, menu, sizes ->

        val sorted = source
            .sortedWith(
                comparator(
                    option = menu.option,
                    descending = menu.descending,
                    sizes = sizes,
                )
            )
            .let {
                if (menu.pinEnabled) {
                    it.sortedByDescending { module ->
                        module.state == State.ENABLE
                    }
                } else {
                    it
                }
            }
            .let {
                if (menu.pinWebUI) {
                    it.sortedByDescending { module ->
                        module.hasWebUI
                    }
                } else {
                    it
                }
            }
            .let { list ->
                val pinned = menu.pinnedModules

                list.sortedBy { module ->
                    pinned.indexOf(module.id).let { index ->
                        if (index < 0) Int.MAX_VALUE else index
                    }
                }
            }

        if (key.isBlank()) {
            sorted
        } else {
            val (newKey, prefix) = parseSearchKey(key)

            sorted.filter { module ->
                when (prefix) {
                    "id" -> module.id.equals(newKey, ignoreCase = true)
                    "name" -> module.name.equals(newKey, ignoreCase = true)
                    "author" -> module.author.equals(newKey, ignoreCase = true)

                    else ->
                        module.name.contains(key, ignoreCase = true) ||
                                module.author.contains(key, ignoreCase = true) ||
                                module.description.contains(key, ignoreCase = true)
                }
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    init {
        viewModelScope.launch {
            SuFile.AutoInit(context)

            observeModuleSizes()

            SuFileSystemManager.isAliveFlow.collect { isAlive ->
                if (isAlive) {
                    getLocalAll()
                }
            }
        }
    }

    /*
     * Size calculation worker.
     *
     * - Only runs while Size sorting is selected.
     * - Maximum two concurrent filesystem traversals.
     * - Skips already cached modules.
     * - Cancels obsolete work when modules/menu change.
     */
    private fun observeModuleSizes() {
        viewModelScope.launch {
            combine(
                sourceFlow,
                modulesMenu
                    .map { it.option }
                    .distinctUntilChanged(),
                sizeGeneration,
            ) { modules, option, _ ->
                modules to option
            }.collectLatest { (modules, option) ->

                if (option != Option.Size) {
                    return@collectLatest
                }

                val missing = modules.filter { module ->
                    module.id !in sizeCache.value
                }

                if (missing.isEmpty()) {
                    return@collectLatest
                }

                val semaphore = Semaphore(2)

                coroutineScope {
                    missing.map { module ->
                        async {
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()

                                val size = try {
                                    module.calculateSize()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w(
                                        TAG,
                                        "Failed calculating size for ${module.id}",
                                        e,
                                    )
                                    return@async
                                }

                                currentCoroutineContext().ensureActive()

                                /*
                                 * Atomic update prevents concurrent workers
                                 * from overwriting each other's cache entries.
                                 */
                                sizeCache.update { cache ->
                                    cache + (module.id to size)
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
        }
    }

    fun search(key: String) {
        keyFlow.value = key
    }

    fun openSearch() {
        _isSearch.value = true
    }

    fun closeSearch() {
        _isSearch.value = false
        keyFlow.value = ""
    }

    fun setModulesMenu(value: ModulesMenu) {
        viewModelScope.launch {
            userPreferencesRepository.setModulesMenu(value)
        }
    }

    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())

    val selectedIds: StateFlow<Set<String>> =
        _selectedIds.asStateFlow()

    fun toggleSelection(id: String) {
        _selectedIds.update { selected ->
            if (id in selected) {
                selected - id
            } else {
                selected + id
            }
        }
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    fun pinSelected() {
        viewModelScope.launch {
            val menu = userPreferencesRepository.data.first().modulesMenu

            val existing = sourceFlow.value
                .map { it.id }
                .toSet()

            val pinned = menu.pinnedModules.filter { it in existing }

            val toPin = _selectedIds.value.filter { it !in pinned }

            if (pinned.size + toPin.size > ModulesMenu.MAX_PINNED) {
                return@launch
            }

            userPreferencesRepository.setModulesMenu(
                menu.copy(pinnedModules = pinned + toPin)
            )

            clearSelection()
        }
    }

    fun unpinSelected() {
        viewModelScope.launch {
            val menu = userPreferencesRepository.data.first().modulesMenu
            val selected = _selectedIds.value

            userPreferencesRepository.setModulesMenu(
                menu.copy(
                    pinnedModules = menu.pinnedModules.filter {
                        it !in selected
                    }
                )
            )

            clearSelection()
        }
    }

    fun refreshModules() {
        viewModelScope.launch {
            getLocalAll()
        }
    }

    /*
     * Serialized refresh operation.
     */
    private suspend fun getLocalAll() {
        refreshMutex.withLock {
            _isRefreshing.value = true

            try {
                val modules = getLocalModules()

                /*
                 * Invalidate cached sizes because module contents
                 * may have changed even if module.prop did not.
                 */
                sizeCache.value = emptyMap()
                sizeGeneration.update { it + 1 }

                sourceFlow.value = modules
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error fetching modules", e)
            } finally {
                _isRefreshing.value = false
                _isLoaded.value = true
                _refreshDone.trySend(Unit)
            }
        }
    }

    private fun parseSearchKey(raw: String): Pair<String, String?> {
        val prefix = listOf("id", "name", "author")
            .firstOrNull {
                raw.startsWith("$it:", ignoreCase = true)
            }

        return if (prefix != null) {
            raw.substringAfter(":").trim() to prefix
        } else {
            raw.trim() to null
        }
    }

    private fun comparator(
        option: Option,
        descending: Boolean,
        sizes: Map<String, Long> = emptyMap(),
    ): Comparator<Module> {

        val base: Comparator<Module> = when (option) {
            Option.Name ->
                compareBy { it.name.lowercase() }

            Option.UpdatedTime ->
                compareByDescending { it.lastUpdated }

            Option.Size ->
                compareByDescending { sizes[it.id] ?: 0L }
        }

        return if (descending) base.reversed() else base
    }

    /*
     * Kept for compatibility with existing callers.
     *
     * WARNING:
     * This synchronous getter can block the calling thread.
     * Prefer retrieving the path asynchronously where possible.
     */
    val adbPath: AdbPath
        get() = runBlocking {
            val prefs = userPreferencesRepository.data.first()
            AdbPath(prefs.getAdbPath(context))
        }

    /*
     * Module discovery.
     *
     * All filesystem operations execute on Dispatchers.IO.
     */
    suspend fun getLocalModules(): List<Module> =
        withContext(Dispatchers.IO) {

            val prefs = userPreferencesRepository.data.first()
            val basePath = prefs.getAdbPath(context)
            val adbPath = AdbPath(basePath)

            currentCoroutineContext().ensureActive()

            val modulesDir = SuFile(adbPath.modulesDir)

            if (!modulesDir.exists()) {
                Log.e(TAG, "Modules directory does not exist")
                return@withContext emptyList()
            }

            val dirs = modulesDir.listFiles() ?: run {
                Log.e(TAG, "listFiles() returned null")
                return@withContext emptyList()
            }

            dirs.mapNotNull { dir ->
                currentCoroutineContext().ensureActive()

                try {
                    val propFile = SuFile(dir, "module.prop")

                    if (!propFile.exists()) {
                        Log.w(
                            TAG,
                            "Missing module.prop in ${dir.path}",
                        )
                        return@mapNotNull null
                    }

                    val properties = propFile
                        .inputStream()
                        .use { Module.readProps(it) }

                    Module(
                        adbPath = adbPath,
                        properties = properties,
                        webuiEngine = prefs.webuiEngine,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(
                        TAG,
                        "Failed parsing module ${dir.path}",
                        e,
                    )
                    null
                }
            }
        }

    fun findById(id: String): Module? =
        local.value.find { it.id == id }

    companion object {
        private const val TAG = "ModulesViewModel"
    }
}
