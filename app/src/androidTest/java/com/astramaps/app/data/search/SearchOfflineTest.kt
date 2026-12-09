package com.astramaps.app.data.search

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astramaps.app.data.local.AstraDatabase
import com.astramaps.app.data.local.entity.PoiSearchEntity
import com.astramaps.app.data.packs.PackFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Phase 7's offline gate for search.
 *
 * The claims under test: local search answers with the radios off; with the
 * default settings the search stack performs **zero** network attempts; and a
 * user who *has* enabled a Photon instance but is offline still gets their
 * local results, with the unreachable source degrading silently instead of
 * throwing. Those are exactly the Phase 7 exit criteria in code, and they
 * only prove something without a network — `astra.requireOffline` enforces
 * that, exactly as the routing and pack suites do.
 */
@RunWith(AndroidJUnit4::class)
class SearchOfflineTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext: Context get() = instrumentation.targetContext

    private lateinit var database: AstraDatabase

    @Before
    fun goOfflineAndSeedTheIndex() {
        requireOfflineOrSkip()

        // A leftover setting from a previous run must not turn "Photon is off
        // by default" into a tautology.
        targetContext.deleteSharedPreferences(SETTINGS_NAME)

        database = Room
            .inMemoryDatabaseBuilder(targetContext, AstraDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        runBlocking {
            database.poiSearchDao().insertAll(
                listOf(
                    PoiSearchEntity(1, "Mauerpark", "Mauerpark", "park"),
                    PoiSearchEntity(2, "Tempelhofer Feld", "Tempelhof Field", "park"),
                    PoiSearchEntity(3, "Berghain", "Berghain", "bar"),
                    PoiSearchEntity(4, "Brandenburger Tor", "Brandenburg Gate", "monument"),
                    PoiSearchEntity(5, "Köpenick", "Köpenick", "suburb"),
                ),
            )
        }
    }

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
        targetContext.deleteSharedPreferences(SETTINGS_NAME)
    }

    @Test
    fun localSearchAnswersWithNoNetwork() = runBlocking {
        val source = LocalSearchSource(database.poiSearchDao())

        val results = source.search("berghain")

        assertEquals(1, results.size)
        with(results.single()) {
            assertEquals("Berghain", name)
            assertEquals("bar", kind)
            assertEquals(SearchOrigin.LOCAL, origin)
        }
    }

    @Test
    fun tokensSplitAtNonAsciiStillMatchOnTheDeviceTokenizer() = runBlocking {
        // Room's @Fts4 default is the *simple* tokenizer, which only recognises
        // ASCII: "Köpenick" is indexed as two tokens, 'k' and 'penick'. The
        // search source must still find the place from the part a user can
        // type. (Switching the entity to unicode61 would fold the accent away
        // entirely; that is a schema bump, deliberately not smuggled in here.)
        val source = LocalSearchSource(database.poiSearchDao())

        val results = source.search("penick")

        assertEquals("Köpenick", results.single().name)
    }

    @Test
    fun sanitizerOutputSurvivesTheFtsParser() = runBlocking {
        // Raw user input like `mauer OR` is a malformed MATCH expression and
        // throws SQLiteException out of Room; the sanitized equivalent must
        // query cleanly and still find the place.
        val dao = database.poiSearchDao()
        val raw = "mauer (park"
        runCatching { dao.search(raw, limit = 10) }
            .onSuccess {
                throw AssertionError(
                    "the raw query unexpectedly parsed; this test no longer " +
                        "proves the sanitizer is load-bearing",
                )
            }

        val sanitized = SearchQuerySanitizer.sanitize(raw)!!
        val hits = dao.search(sanitized, limit = 10)

        assertTrue("sanitized '$sanitized' should match Mauerpark", hits.any { it.name == "Mauerpark" })
    }

    @Test
    fun defaultSettingsNeverAttemptANetworkRequest() = runBlocking {
        val settings = SharedPreferencesSearchSettings.from(targetContext)
        assertFalse("Photon must be disabled on a fresh install", settings.photonEnabled)

        val recorder = RecordingFetcher()
        val service = SearchService(
            local = LocalSearchSource(database.poiSearchDao()),
            settings = settings,
            photon = PhotonSearchSource(recorder),
        )

        val results = service.search("park")

        assertEquals(2, results.size)
        assertTrue(
            "with default settings the search stack must make zero network " +
                "attempts, but requested ${recorder.urls}",
            recorder.urls.isEmpty(),
        )
    }

    @Test
    fun offlinePhotonDegradesGracefullyToTheLocalResults() = runBlocking {
        // Real HTTP against a port with no listener: the request genuinely
        // goes out through OkHttp and genuinely fails, which is the state a
        // user with an enabled home geocoder is in on a train.
        val settings = object : SearchSettings {
            override val photonEnabled = true
            override val photonBaseUrl = "http://127.0.0.1:9"
        }
        val fetcher = OkHttpFetcher()
        val service = SearchService(
            local = LocalSearchSource(database.poiSearchDao()),
            settings = settings,
            photon = PhotonSearchSource(fetcher),
        )

        val results = service.search("park")

        assertTrue(
            "offline search must still return the local results, got $results",
            results.map { it.name }.containsAll(listOf("Mauerpark", "Tempelhofer Feld")),
        )
        assertTrue(
            "degraded results must be marked local",
            results.all { it.origin == SearchOrigin.LOCAL },
        )
        assertEquals(1, fetcher.attempts)
    }

    // ---------------------------------------------------------------- helpers

    /** Counts requests; answers nothing, because the device is offline. */
    private class RecordingFetcher : PackFetcher {
        val urls = mutableListOf<String>()

        override suspend fun fetchBytes(url: String): ByteArray {
            urls += url
            throw IOException("test fetcher must not be reached offline")
        }

        override suspend fun fetchToFile(url: String, destination: File) {
            urls += url
            throw IOException("test fetcher must not be reached offline")
        }
    }

    /**
     * A real OkHttp fetcher, so the degradation path is the production path:
     * the request genuinely goes out through OkHttp and genuinely fails
     * against a port with no listener.
     */
    private class OkHttpFetcher : PackFetcher {
        var attempts = 0
            private set

        private val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()

        override suspend fun fetchBytes(url: String): ByteArray =
            withContext(Dispatchers.IO) {
                attempts++
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("fetch failed (${response.code}): $url")
                    requireNotNull(response.body).bytes()
                }
            }

        override suspend fun fetchToFile(url: String, destination: File) {
            destination.writeBytes(fetchBytes(url))
        }
    }

    private fun requireOfflineOrSkip() {
        val connectivity = targetContext.getSystemService(android.net.ConnectivityManager::class.java)
        val active = connectivity.activeNetwork
        if (active == null) return

        val detail = buildString {
            append("the device still has an active network (")
            append(connectivity.getNetworkCapabilities(active))
            append("); this test only proves something with the radios off.")
        }
        val strict = InstrumentationRegistry.getArguments()
            .getString("astra.requireOffline")
            .toBoolean()
        if (strict) {
            throw AssertionError(detail)
        } else {
            Assume.assumeTrue(detail, false)
        }
    }

    private companion object {
        const val SETTINGS_NAME = SearchSettings.PREFS_NAME
    }
}
