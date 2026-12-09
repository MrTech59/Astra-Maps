package com.astramaps.app.data.search

import com.astramaps.app.data.packs.PackFetcher
import java.net.URLEncoder

/**
 * The optional online search source: a self-hosted Photon geocoder.
 *
 * Photon is queried at `<base>/api/?q=…`, which is the endpoint the
 * self-hosted instance exposes; nothing here assumes any public service, and
 * [SearchService] only ever points it at a base URL the user configured.
 * Requests ride the shared [PackFetcher] seam, so tests drive every code path
 * without a network.
 *
 * This class deliberately does *not* implement [SearchSource]: a Photon source
 * is meaningless without a base URL, and which base URL to use is the
 * orchestrator's decision (it comes from [SearchSettings] at call time, not
 * from construction time). Errors are reported, not swallowed — an unreachable
 * server, a 404 or a malformed body all throw, and [SearchService] decides to
 * degrade to local-only results.
 */
class PhotonSearchSource(private val fetcher: PackFetcher) {

    /**
     * Builds the endpoint URL.
     *
     * Public so the exact request the source makes can be asserted in unit
     * tests, including the URL-encoding of the raw query.
     */
    fun endpoint(
        baseUrl: String,
        rawQuery: String,
        language: String = "en",
        limit: Int = DEFAULT_LIMIT,
    ): String {
        val base = baseUrl.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) {
            "Photon base URL must be http(s), got '$baseUrl'"
        }
        val q = URLEncoder.encode(rawQuery, "UTF-8")
        return "$base/api/?q=$q&lang=$language&limit=$limit"
    }

    /**
     * Queries the instance at [baseUrl] and parses the GeoJSON answer.
     *
     * Any failure — network, HTTP status, malformed body — propagates.
     */
    suspend fun search(baseUrl: String, rawQuery: String, limit: Int = DEFAULT_LIMIT): List<SearchResult> {
        val url = endpoint(baseUrl, rawQuery, limit = limit)
        val body = fetcher.fetchBytes(url).toString(Charsets.UTF_8)
        return PhotonResponseParser.parse(body)
    }

    private companion object {
        const val DEFAULT_LIMIT = 20
    }
}
