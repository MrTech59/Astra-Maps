package com.astramaps.app.data.search

import com.astramaps.app.data.local.PoiSearchDao

/**
 * The offline search source: the Room FTS4 index over installed packs.
 *
 * This is the default and the fallback — it is the only source
 * [SearchService] consults when Photon is disabled, and the only one whose
 * results are returned when Photon is enabled but unreachable. It performs no
 * I/O beyond the local database, so it cannot violate the offline promise.
 */
class LocalSearchSource(private val dao: PoiSearchDao) : SearchSource {

    /**
     * Runs the sanitised prefix query and maps rows onto [SearchResult]s.
     *
     * The rowid-based ids are stable for a given index state, which is enough
     * for list keys; they are not stable across pack updates, and nothing
     * persists them.
     */
    override suspend fun search(rawQuery: String, limit: Int): List<SearchResult> {
        val query = SearchQuerySanitizer.sanitize(rawQuery) ?: return emptyList()

        return dao.search(query, limit).map { row ->
            SearchResult(
                id = "local:${row.rowId}",
                name = row.name.ifBlank { row.nameEn },
                kind = row.kind.takeIf { it.isNotBlank() },
                lat = null,
                lon = null,
                origin = SearchOrigin.LOCAL,
            )
        }
    }
}
