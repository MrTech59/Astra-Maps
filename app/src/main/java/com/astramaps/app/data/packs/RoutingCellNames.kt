package com.astramaps.app.data.packs

/**
 * BRouter cell-name derivations the pack manager must reproduce exactly.
 *
 * Two names exist for the same cell (see `docs/PACKS.md` §3 and the Phase 4
 * notes in `docs/PHASES.md`):
 *
 * * the **server name** (`E10_N50`), floor-anchored at 0/0, used in manifests,
 *   pack rows and delta URLs;
 * * the **disk name** (`W170_S40.rd5`), the one `NodesCache.fileForSegment`
 *   derives at runtime. BRouter anchors its grid at −180/−90 and, because it
 *   works in degrees with Java's sign-preserving `%`, a server cell maps to
 *   its disk name differently in each hemisphere:
 *
 * ```
 * diskLon = lonBase - 180        if lonBase >= 0
 *         = lonBase + 5 - 180    if lonBase <  0
 * ```
 *
 * (and the same +5 correction for southern latitudes against the −90 anchor).
 * [diskFileName] is pinned against BRouter's own arithmetic in
 * `RoutingCellNamesTest`, including the empirical Phase 4 case
 * `E10_N50` → `W170_S40.rd5`.
 */
object RoutingCellNames {

    private const val CELL_DEGREES = 5

    /** The name BRouter 1.7.10 looks the cell up under on disk. */
    fun diskFileName(serverCell: String): String = diskBaseName(serverCell) + ".rd5"

    fun diskBaseName(serverCell: String): String {
        val (lonBase, latBase) = parse(serverCell)
        val diskLon = toDiskAxis(lonBase, 180)
        val diskLat = toDiskAxis(latBase, 90)
        return hemisphere(diskLon, positive = "E", negative = "W") +
            "_" + hemisphere(diskLat, positive = "N", negative = "S")
    }

    /**
     * The `.df5` delta URL for a cell, keyed on the MD5 of the *installed*
     * file — BRouter publishes deltas per source file, and keeps only ~9 days
     * of history (a miss is the signal to fall back to a full download).
     */
    fun deltaUrl(serverCell: String, installedMd5: String): String =
        "https://brouter.de/brouter/segments4/diff/$serverCell/$installedMd5.df5"

    private fun toDiskAxis(base: Int, anchor: Int): Int =
        if (base >= 0) base - anchor else base + CELL_DEGREES - anchor

    private fun hemisphere(value: Int, positive: String, negative: String): String =
        if (value < 0) "$negative${-value}" else "$positive$value"

    private fun parse(serverCell: String): Pair<Int, Int> {
        val parts = serverCell.split("_")
        require(parts.size == 2) { "not a BRouter cell name: $serverCell" }
        return parts[0].toCellBase("longitude", serverCell) to
            parts[1].toCellBase("latitude", serverCell)
    }

    private fun String.toCellBase(axis: String, cell: String): Int {
        val hemisphere = first()
        require(hemisphere == 'E' || hemisphere == 'W' || hemisphere == 'N' || hemisphere == 'S') {
            "not a BRouter cell name: $cell"
        }
        val degrees = drop(1).toIntOrNull()
            ?: throw IllegalArgumentException("not a BRouter cell name: $cell")
        return when (hemisphere) {
            'E', 'N' -> degrees
            else -> -degrees
        }.also {
            require(it % CELL_DEGREES == 0) { "$axis base of $cell is not on the $CELL_DEGREES° grid" }
        }
    }
}
