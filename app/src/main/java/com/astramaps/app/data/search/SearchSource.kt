package com.astramaps.app.data.search

/**
 * A place-search source.
 *
 * Both implementations ([LocalSearchSource], [PhotonSearchSource]) speak this
 * shape so [SearchService] can merge them without knowing where the answers
 * come from, and JVM tests can substitute fakes for either side.
 */
fun interface SearchSource {

    /**
     * Answers [rawQuery] with at most [limit] results.
     *
     * Implementations decide what an unusable query means: the local source
     * returns an empty list for input the sanitizer cannot tokenise, while the
     * Photon source reports failures by throwing so the orchestrator can
     * degrade to local-only results.
     */
    suspend fun search(rawQuery: String, limit: Int = 20): List<SearchResult>
}
