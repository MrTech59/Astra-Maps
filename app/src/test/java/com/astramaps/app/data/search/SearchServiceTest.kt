package com.astramaps.app.data.search

import com.astramaps.app.data.local.PoiSearchDao
import com.astramaps.app.data.local.entity.PoiSearchEntity
import com.astramaps.app.data.packs.PackFetcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * The orchestration contract, on the JVM: local results lead and are never
 * lost, Photon runs only when enabled *and* configured, and every Photon
 * failure degrades to the local answer instead of an exception.
 */
class SearchServiceTest {

    private class FakePoiSearchDao(var rows: List<PoiSearchEntity> = emptyList()) : PoiSearchDao {
        override suspend fun insertAll(rows: List<PoiSearchEntity>) {
            this.rows = rows
        }

        override suspend fun clear() {
            rows = emptyList()
        }

        override suspend fun search(query: String, limit: Int): List<PoiSearchEntity> {
            val terms = query.split(" ").filter { it.isNotBlank() }
            return rows.filter { row ->
                val haystack = listOf(row.name, row.nameEn, row.kind).joinToString(" ").lowercase()
                terms.all { term -> haystack.contains(term.removeSuffix("*")) }
            }.take(limit)
        }
    }

    private class FakePackFetcher(
        private val responses: Map<String, ByteArray> = emptyMap(),
        private val failingUrls: Set<String> = emptySet(),
    ) : PackFetcher {
        val fetched = mutableListOf<String>()

        override suspend fun fetchBytes(url: String): ByteArray {
            fetched += url
            if (url in failingUrls) throw IOException("connection refused: $url")
            return responses.getValue(url)
        }

        override suspend fun fetchToFile(url: String, destination: File) {
            throw UnsupportedOperationException("search never downloads files")
        }
    }

    private class FixedSettings(
        override val photonEnabled: Boolean,
        override val photonBaseUrl: String,
    ) : SearchSettings

    private fun localRows() = listOf(
        PoiSearchEntity(1, "Mauerpark", "Mauerpark", "park"),
        PoiSearchEntity(2, "Tempelhofer Feld", "Tempelhof Field", "park"),
        PoiSearchEntity(3, "Berghain", "", "bar"),
    )

    private fun localSource(dao: FakePoiSearchDao) = LocalSearchSource(dao).also {
        runBlocking { dao.insertAll(localRows()) }
    }

    private fun photonBody(vararg names: String): String {
        val features = names.mapIndexed { index, name ->
            """{"geometry": {"coordinates": [13.4${index}, 52.52]},
                "properties": {"name": "$name", "osm_id": ${100 + index}, "osm_type": "N"}}"""
        }
        return """{"features": [${features.joinToString(",")}]}"""
    }

    @Test
    fun `local search answers through the sanitizer`() = runBlocking {
        val dao = FakePoiSearchDao()
        val service = SearchService(localSource(dao), FixedSettings(false, ""), photon = null)

        val results = service.search("MAUERPARK!")

        assertEquals(1, results.size)
        assertEquals("Mauerpark", results.single().name)
        assertEquals(SearchOrigin.LOCAL, results.single().origin)
    }

    @Test
    fun `an unusable query returns nothing without touching the database`() = runBlocking {
        val dao = FakePoiSearchDao()
        val service = SearchService(localSource(dao), FixedSettings(false, ""), photon = null)

        assertTrue(service.search("\" * (").isEmpty())
    }

    @Test
    fun `with default settings photon is never contacted`() = runBlocking {
        val dao = FakePoiSearchDao()
        val fetcher = FakePackFetcher()
        val service = SearchService(
            local = localSource(dao),
            settings = FixedSettings(photonEnabled = false, photonBaseUrl = ""),
            photon = PhotonSearchSource(fetcher),
        )

        val results = service.search("park")

        assertEquals(2, results.size)
        assertTrue(
            "no network request may happen while Photon is disabled",
            fetcher.fetched.isEmpty(),
        )
    }

    @Test
    fun `an enabled but unconfigured photon is skipped`() = runBlocking {
        val dao = FakePoiSearchDao()
        val fetcher = FakePackFetcher()
        val service = SearchService(
            local = localSource(dao),
            settings = FixedSettings(photonEnabled = true, photonBaseUrl = "   "),
            photon = PhotonSearchSource(fetcher),
        )

        service.search("park")

        assertTrue(fetcher.fetched.isEmpty())
    }

    @Test
    fun `photon results are appended after the local ones and capped`() = runBlocking {
        val dao = FakePoiSearchDao()
        val fetcher = FakePackFetcher(
            responses = mapOf(
                "http://photon.test:2322/api/?q=park&lang=en&limit=3" to
                    photonBody("Remote A", "Remote B", "Remote C").toByteArray(),
            ),
        )
        val service = SearchService(
            local = localSource(dao),
            settings = FixedSettings(photonEnabled = true, photonBaseUrl = "http://photon.test:2322/"),
            photon = PhotonSearchSource(fetcher),
        )

        val results = service.search("park", limit = 3)

        assertEquals(listOf("Mauerpark", "Tempelhofer Feld", "Remote A"), results.map { it.name })
        assertEquals(1, fetcher.fetched.size)
    }

    @Test
    fun `an unreachable photon degrades to the local results`() = runBlocking {
        val dao = FakePoiSearchDao()
        val deadUrl = "http://photon.test:2322/api/?q=park&lang=en&limit=20"
        val fetcher = FakePackFetcher(failingUrls = setOf(deadUrl))
        val service = SearchService(
            local = localSource(dao),
            settings = FixedSettings(photonEnabled = true, photonBaseUrl = "http://photon.test:2322"),
            photon = PhotonSearchSource(fetcher),
        )

        val results = service.search("park")

        assertEquals(2, results.size)
        assertTrue(results.all { it.origin == SearchOrigin.LOCAL })
    }

    @Test
    fun `a malformed photon body degrades to the local results`() = runBlocking {
        val dao = FakePoiSearchDao()
        val fetcher = FakePackFetcher(
            responses = mapOf(
                "http://photon.test:2322/api/?q=park&lang=en&limit=20" to
                    "<html>proxy error</html>".toByteArray(),
            ),
        )
        val service = SearchService(
            local = localSource(dao),
            settings = FixedSettings(photonEnabled = true, photonBaseUrl = "http://photon.test:2322"),
            photon = PhotonSearchSource(fetcher),
        )

        val results = service.search("park")

        assertEquals(2, results.size)
        assertTrue(results.all { it.origin == SearchOrigin.LOCAL })
    }

    @Test
    fun `the endpoint url encodes the raw query`() {
        val source = PhotonSearchSource(FakePackFetcher())

        val url = source.endpoint("http://photon.test:2322/", "Brandenburger Tor & Tiergarten")

        assertEquals(
            "http://photon.test:2322/api/?q=Brandenburger+Tor+%26+Tiergarten&lang=en&limit=20",
            url,
        )
    }
}
