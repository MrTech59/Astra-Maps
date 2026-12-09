package com.astramaps.app.di

import android.content.Context
import androidx.room.Room
import com.astramaps.app.BuildConfig
import com.astramaps.app.data.local.AstraDatabase
import com.astramaps.app.data.map.PackLocator
import com.astramaps.app.data.packs.AndroidFileSyncer
import com.astramaps.app.data.packs.OkHttpPackFetcher
import com.astramaps.app.data.packs.PackDirectories
import com.astramaps.app.data.packs.PackManager
import com.astramaps.app.data.packs.RoomPackRepository
import com.astramaps.app.data.routing.RoutingData
import com.astramaps.app.data.routing.RoutingDataLocator
import com.astramaps.app.data.search.LocalSearchSource
import com.astramaps.app.data.search.PhotonSearchSource
import com.astramaps.app.data.search.SearchService
import com.astramaps.app.data.search.SearchSettings
import com.astramaps.app.data.search.SharedPreferencesSearchSettings
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manual dependency-injection container.
 *
 * Astra Maps deliberately avoids Hilt/Dagger: the graph is small, the build is
 * faster, and there is no annotation processor in the hot path.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    /**
     * HTTP client used for manifest, pack and (optional) Photon requests.
     *
     * The User-Agent is the one registered for OSMF tile policy and is sent on
     * every request, including the optional online geocoder calls.
     */
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", BuildConfig.TILE_USER_AGENT)
                .build()
            chain.proceed(request)
        }
        .build()

    /**
     * On-device database. Holds installed-pack bookkeeping and, from Phase 2
     * onwards, the local POI/place/street search index.
     *
     * The destructive fallback is the pre-1.0 schema policy; see the KDoc on
     * [AstraDatabase] for why it is safe today and must not survive the first
     * release.
     */
    val database: AstraDatabase = Room
        .databaseBuilder(appContext, AstraDatabase::class.java, AstraDatabase.NAME)
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()

    /**
     * Finds the map pack the renderer should draw.
     *
     * A stand-in for the Phase 6 pack manager: it scans the two app-private
     * directories a pack can be placed in and validates the archive header
     * before the renderer is pointed at it.
     */
    val packLocator: PackLocator = PackLocator(appContext)

    /**
     * Finds the routing dataset (graph cells + profiles) route calculation
     * reads, using the same two-directory scan-and-validate pattern as
     * [packLocator]. Callers build a [com.astramaps.app.data.routing.RouteProvider]
     * from the located dataset; Phase 5's navigation service is the first one.
     */
    val routingDataLocator: RoutingDataLocator = RoutingDataLocator(appContext)

    /**
     * Installs, updates and deletes regional packs per `docs/PACKS.md`.
     *
     * The fetcher rides on [httpClient] (the pack-specific timeouts live
     * there); the syncer is the real fsync, because the `.part` → rename
     * install rule is only as atomic as the flush that precedes it.
     */
    val packManager: PackManager = PackManager(
        dirs = PackDirectories(
            packsDir = File(appContext.filesDir, "packs"),
            routingDir = File(appContext.filesDir, RoutingData.DIRECTORY_NAME),
        ),
        repository = RoomPackRepository(database.packDao()),
        fetcher = OkHttpPackFetcher(httpClient),
        syncer = AndroidFileSyncer,
    )

    /**
     * Whether the optional Photon geocoder is used, and where it lives.
     *
     * Defaults are disabled and empty, so a fresh install makes zero network
     * requests from search — the offline promise is the default state, not a
     * mode the user must find a toggle for.
     */
    val searchSettings: SearchSettings = SharedPreferencesSearchSettings.from(appContext)

    /**
     * Local-first search over the pack index, with the optional self-hosted
     * Photon geocoder appended when the user enables one.
     *
     * The Photon source reuses the pack fetcher's HTTP seam, so the same
     * substitution that lets tests install packs from a local directory lets
     * them drive search without a network.
     */
    val searchService: SearchService = SearchService(
        local = LocalSearchSource(database.poiSearchDao()),
        settings = searchSettings,
        photon = PhotonSearchSource(OkHttpPackFetcher(httpClient)),
    )
}
