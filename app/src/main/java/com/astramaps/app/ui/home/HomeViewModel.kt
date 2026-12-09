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
     */
    private val _mapPack = MutableStateFlow<LocalPack?>(null)
    val mapPack: StateFlow<LocalPack?> = _mapPack.asStateFlow()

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
        viewModelScope.launch { _mapPack.value = packLocator.find() }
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
                _mapPack.value = packLocator.find()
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
