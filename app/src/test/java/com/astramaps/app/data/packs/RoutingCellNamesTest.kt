package com.astramaps.app.data.packs

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the pack manager's cell-name derivation against BRouter 1.7.10's own
 * arithmetic (`NodesCache.fileForSegment`): for a sample point, BRouter names
 * the file `lonDegree - 180 - (lonDegree % 5)` with Java's sign-preserving
 * remainder. The pack manager only has the manifest's floor-anchored server
 * cell name, so the two conventions must be reconciled exactly — the Phase 4
 * `E10_N50` → `W170_S40` discovery, generalised to every hemisphere.
 */
class RoutingCellNamesTest {

    @Test
    fun `the Berlin cell keeps the name the Phase 4 instrumented run proved`() {
        assertEquals("W170_S40.rd5", RoutingCellNames.diskFileName("E10_N50"))
    }

    @Test
    fun `every sampled point maps its server cell to the name BRouter derives`() {
        for (lonBase in -180..175 step 5) {
            for (latBase in -90..85 step 5) {
                val serverCell = cellName(lonBase, latBase)
                val pointLon = lonBase + 2.4
                val pointLat = latBase + 2.4
                val brouterName = brouterDiskName(pointLon, pointLat)

                assertEquals(
                    "server cell $serverCell (point $pointLon, $pointLat)",
                    brouterName,
                    RoutingCellNames.diskFileName(serverCell),
                )
            }
        }
    }

    @Test
    fun `delta urls are keyed on the installed file's md5`() {
        assertEquals(
            "https://brouter.de/brouter/segments4/diff/E10_N50/deadbeef.df5",
            RoutingCellNames.deltaUrl("E10_N50", "deadbeef"),
        )
    }

    private fun cellName(lonBase: Int, latBase: Int): String =
        (if (lonBase < 0) "W${-lonBase}" else "E$lonBase") + "_" +
            (if (latBase < 0) "S${-latBase}" else "N$latBase")

    /** BRouter's own formula, in degrees with Java's `%` semantics. */
    private fun brouterDiskName(lonDegree: Double, latDegree: Double): String {
        val lon = lonDegree.toInt() - 180 - (lonDegree.toInt() % 5)
        val lat = latDegree.toInt() - 90 - (latDegree.toInt() % 5)
        val slon = if (lon < 0) "W${-lon}" else "E$lon"
        val slat = if (lat < 0) "S${-lat}" else "N$lat"
        return "${slon}_$slat.rd5"
    }
}
