package com.astramaps.app.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Photon's GeoJSON is parsed by hand, so the parser's contract is pinned here:
 * structural failures are loud ([PhotonResponseParser.ParseException]) while
 * per-feature noise is skipped, because an empty-but-well-formed answer is a
 * successful query and a malformed one is an outage.
 */
class PhotonResponseParserTest {

    private val sample = """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "geometry": {"type": "Point", "coordinates": [13.40495, 52.52000]},
              "properties": {
                "name": "Brandenburger Tor",
                "osm_key": "tourism",
                "osm_value": "attraction",
                "osm_id": 123456,
                "osm_type": "N",
                "country": "Germany",
                "city": "Berlin"
              }
            },
            {
              "type": "Feature",
              "geometry": {"type": "Point", "coordinates": [13.38, 52.51]},
              "properties": {"osm_id": 789, "osm_type": "W", "name": ""}
            },
            {
              "type": "Feature",
              "geometry": {"type": "Point", "coordinates": [13.39]},
              "properties": {"name": "One coordinate only"}
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `named geocoded features are parsed with lon lat in the right slots`() {
        val results = PhotonResponseParser.parse(sample)

        assertEquals(1, results.size)
        val result = results.single()
        assertEquals("photon:N:123456", result.id)
        assertEquals("Brandenburger Tor", result.name)
        assertEquals("tourism:attraction", result.kind)
        assertEquals(52.52000, result.lat!!, 1e-9)
        assertEquals(13.40495, result.lon!!, 1e-9)
        assertEquals(SearchOrigin.PHOTON, result.origin)
    }

    @Test
    fun `an empty features array is a successful empty answer`() {
        val body = """{"type": "FeatureCollection", "features": []}"""

        assertTrue(PhotonResponseParser.parse(body).isEmpty())
    }

    @Test
    fun `numeric osm ids are accepted`() {
        // osm_id arrives as a JSON number; the id string must not become
        // "photon:N:null".
        val body = """
            {"features": [{"geometry": {"coordinates": [1.0, 2.0]},
                "properties": {"name": "X", "osm_id": 42, "osm_type": "N"}}]}
        """.trimIndent()

        assertEquals("photon:N:42", PhotonResponseParser.parse(body).single().id)
    }

    @Test
    fun `not json is a parse exception`() {
        assertThrows(PhotonResponseParser.ParseException::class.java) {
            PhotonResponseParser.parse("<html>gateway timeout</html>")
        }
    }

    @Test
    fun `json without features is a parse exception`() {
        assertThrows(PhotonResponseParser.ParseException::class.java) {
            PhotonResponseParser.parse("""{"type": "FeatureCollection"}""")
        }
    }

    @Test
    fun `features that is not an array is a parse exception`() {
        assertThrows(PhotonResponseParser.ParseException::class.java) {
            PhotonResponseParser.parse("""{"features": "soon"}""")
        }
    }

    @Test
    fun `an error payload from the server is a parse exception`() {
        // A reverse proxy answering 200 with an error page must not look like
        // "no results" to the orchestrator.
        assertThrows(PhotonResponseParser.ParseException::class.java) {
            PhotonResponseParser.parse("""{"error": "rate limited"}""")
        }
    }
}
