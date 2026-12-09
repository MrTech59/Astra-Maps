package com.astramaps.app.map

import androidx.test.core.app.ApplicationProvider
import com.astramaps.app.ui.theme.Palette
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The projection variants of the generated style.
 *
 * Mercator is the permanent fallback, so the default build must carry no
 * `projection` key at all — the style the app has shipped since Phase 3 is
 * byte-for-byte the same shape as before globe support existed. The globe
 * variant must carry exactly the spec's root key and nothing else may change:
 * same single local source, same palette-gated layers.
 */
@RunWith(RobolectricTestRunner::class)
class MapStyleFactoryProjectionTest {

    private companion object {
        const val PACK_URL =
            "pmtiles://file:///data/user/0/com.astramaps.app/files/packs/berlin_mitte.pmtiles"
    }

    private fun theme() = Palette
        .load(ApplicationProvider.getApplicationContext<android.content.Context>())
        .themeFor(false)

    private fun styleJson(projection: Projection) =
        MapStyleFactory.build(theme(), PACK_URL, projection)

    private fun layerIds(json: String): List<String> =
        Regex("\"id\":\"([^\"]+)\"").findAll(json).map { it.groupValues[1] }.toList()

    @Test
    fun `the default build is mercator and carries no projection key`() {
        val json = styleJson(Projection.MERCATOR)

        assertFalse(
            "the default style must not acquire a projection key; the renderer's " +
                "mercator behaviour must stay the untouched fallback",
            json.contains("\"projection\""),
        )
    }

    @Test
    fun `the globe variant requests globe projection`() {
        val root = Json.parseToJsonElement(styleJson(Projection.GLOBE)).jsonObject

        assertEquals(
            "globe",
            root.getValue("projection").jsonObject.getValue("type").jsonPrimitive.content,
        )
    }

    @Test
    fun `both variants address only the local pack`() {
        for (projection in Projection.entries) {
            val root = Json.parseToJsonElement(styleJson(projection)).jsonObject
            val sources = root.getValue("sources").jsonObject

            assertEquals(
                "$projection must address only the pack",
                setOf(MapStyleFactory.SOURCE_ID),
                sources.keys,
            )
            assertTrue(
                sources.getValue(MapStyleFactory.SOURCE_ID).jsonObject
                    .getValue("url").jsonPrimitive.content.startsWith("pmtiles://"),
            )
        }
    }

    @Test
    fun `the globe variant keeps the same layers as mercator`() {
        val mercator = styleJson(Projection.MERCATOR)
        val globe = styleJson(Projection.GLOBE)

        assertEquals(layerIds(mercator), layerIds(globe))
        assertTrue(
            "the style should still carry its road layers",
            layerIds(globe).count { it.startsWith("roads-") } >= 4,
        )
    }
}
