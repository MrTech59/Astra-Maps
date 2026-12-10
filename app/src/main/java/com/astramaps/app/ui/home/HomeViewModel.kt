package com.astramaps.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.astramaps.app.data.local.PackDao
import com.astramaps.app.data.map.LocalPack
import com.astramaps.app.data.map.PackLocator
import com.astramaps.app.data.packs.PackManager
import com.astramaps.app.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(
    packDao: PackDao,
    private val packLocator: PackLocator,
    private val packManager: PackManager,
) : ViewModel() {

    val installedPackIds: StateFlow<List<String>> = packDao
        .allPacks()
        .map { packs -> packs.map { it.packId } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    /**
     * The pack the map draws, or `null` while none is installed.
     *
     * Scanning the packs directories touches the filesystem, so it happens on
     * the IO dispatcher inside [PackLocator] rather than during composition.
     * With several regions installed the map shows the one selected (or the
     * first) until the user picks another row on the home panel.
     */
    private val _mapPack = MutableStateFlow<LocalPack?>(null)
    val mapPack: StateFlow<LocalPack?> = _mapPack.asStateFlow()

    /** The pack id whose archive the map currently draws, when known. */
    private val _activePackId = MutableStateFlow<String?>(null)
    val activePackId: StateFlow<String?> = _activePackId.asStateFlow()

    private var packsOnDisk: List<LocalPack> = emptyList()

    /** Lifecycle of one user-initiated pack install. */
    sealed interface InstallState {
        data object Idle : InstallState
        data object FetchingManifest : InstallState
        data class Installing(val packId: String) : InstallState
        data class Failure(val message: String) : InstallState
    }

    private val _installState = MutableStateFlow<InstallState>(InstallState.Idle)
    val installState: StateFlow<InstallState> = _installState.asStateFlow()

    init {
        viewModelScope.launch { refreshPacks() }
    }

    /**
     * Re-scans the packs directories and re-points the map at the active
     * selection, or at the first openable pack when there is none yet.
     */
    private suspend fun refreshPacks() {
        packsOnDisk = packLocator.findAll()
        _mapPack.value = packsOnDisk.firstOrNull { it.file.name == "${_activePackId.value}.pmtiles" }
            ?: packsOnDisk.firstOrNull()
        _activePackId.value = _mapPack.value?.file?.name?.removeSuffix(".pmtiles")
    }

    /**
     * Draws a different installed region. A pack id without a readable
     * archive falls back to the current map rather than blanking it.
     */
    fun selectPack(packId: String) {
        _activePackId.value = packId
        _mapPack.value = packsOnDisk.firstOrNull { it.file.name == "$packId.pmtiles" }
            ?: packsOnDisk.firstOrNull()
        _activePackId.value = _mapPack.value?.file?.name?.removeSuffix(".pmtiles")
    }

    /**
     * Installs the pack a manifest URL points at.
     *
     * PackManager does the heavy lifting (fetch, size + SHA-256 verification,
     * atomic `.part` renames, registry rows); this only sequences the states
     * the screen shows and re-scans for the map pack once the registry rows
     * are in. Every artifact is verified before it is trusted, so a failure
     * here can never leave a half-installed pack behind — the previous
     * install (if any) is untouched.
     */
    fun installPack(manifestUrl: String) {
        val current = _installState.value
        if (current is InstallState.FetchingManifest || current is InstallState.Installing) return

        _installState.value = InstallState.FetchingManifest
        viewModelScope.launch {
            try {
                val manifest = packManager.fetchManifest(manifestUrl)
                _installState.value = InstallState.Installing(manifest.packId)
                packManager.install(manifest)
                refreshPacks()
                _installState.value = InstallState.Idle
            } catch (t: Throwable) {
                _installState.value = InstallState.Failure(t.message ?: t.javaClass.simpleName)
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(HomeViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    return HomeViewModel(
                        packDao = container.database.packDao(),
                        packLocator = container.packLocator,
                        packManager = container.packManager,
                    ) as T
                }
            }
    }
}
