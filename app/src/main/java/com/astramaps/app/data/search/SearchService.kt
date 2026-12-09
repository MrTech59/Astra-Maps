package com.astramaps.app.data.search

/**
 * Orchestrates the search sources.
 *
 * The rules that make this fit an offline-first app:
 *
 *  * **Local first, always.** The on-device FTS4 index is consulted on every
 *    search, and its results lead the list. This is what "local search remains
 *    the default" means in code: with the default settings nothing else even
 *    runs, and with Photon enabled the device answers on its own whenever the
 *    instance is unreachable.
 *  * **Photon only when explicitly enabled *and* configured.** Both conditions
 *    come from [SearchSettings], whose defaults are off and empty. There is no
 *    built-in public geocoder host to fall back to — if the user has not named
 *    an instance, no Photon request exists to make.
 *  * **Any Photon failure degrades, never throws.** An unreachable instance,
 *    an HTTP error, a malformed body or a parse failure all yield the local
 *    results unchanged. A geocoder outage must never turn into an empty
 *    search experience.
 *
 * Remote results are appended after the local ones and the combined list is
 * capped at [search]'s limit, so a populated local index is never pushed off
 * the list by network answers. No cross-source deduplication is attempted:
 * local rows carry rowid ids and Photon rows carry OSM ids, so a name
 * comparison would be guesswork.
 */
class SearchService(
    private val local: SearchSource,
    private val settings: SearchSettings,
    private val photon: PhotonSearchSource?,
) {

    suspend fun search(rawQuery: String, limit: Int = DEFAULT_LIMIT): List<SearchResult> {
        val localResults = local.search(rawQuery, limit)
        if (!settings.photonEnabled) return localResults

        val baseUrl = settings.photonBaseUrl
        if (baseUrl.isEmpty()) return localResults

        val source = photon ?: return localResults

        val remote = runCatching { source.search(baseUrl, rawQuery, limit) }
            .getOrElse { return localResults }

        return (localResults + remote).take(limit)
    }

    private companion object {
        const val DEFAULT_LIMIT = 20
    }
}
