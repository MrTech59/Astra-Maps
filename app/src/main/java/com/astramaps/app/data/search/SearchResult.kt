package com.astramaps.app.data.search

/** Where a [SearchResult] came from. */
enum class SearchOrigin {

    /** The on-device FTS4 index over installed packs' places. Always available. */
    LOCAL,

    /** A self-hosted Photon geocoder, used only when the user enables it. */
    PHOTON,
}

/**
 * One answer to a place search, regardless of which source produced it.
 *
 * [lat] and [lon] are nullable because the two sources are not symmetric: a
 * Photon feature carries a geometry by definition, while the Room `poi_search`
 * index (Phase 2) deliberately stores only `rowid/name/nameEn/kind` — the
 * coordinates live in the pack's prebuilt place index, which is joined in when
 * the results surface is built. A result without coordinates is still useful
 * for lists; only map anchoring needs them.
 */
data class SearchResult(
    val id: String,
    val name: String,
    val kind: String?,
    val lat: Double?,
    val lon: Double?,
    val origin: SearchOrigin,
)
