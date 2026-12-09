package com.astramaps.app.ui.about

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the credits `docs/ATTRIBUTION.md` requires against what the in-app
 * attribution screen actually renders.
 *
 * `docs/ATTRIBUTION.md` calls the About screen "the canonical surface" for
 * the ODbL disclosure and the credit table. A credit added to the document
 * without reaching the app — or dropped from either side during a refactor —
 * is exactly the kind of silent legal gap this test exists to catch, so the
 * required strings are spelled out here rather than derived from
 * [AttributionCredits] itself (which would only prove the object is
 * self-consistent).
 */
class AttributionContentTest {

    private val text: List<String> get() = AttributionCredits.allText()

    @Test
    fun theOpenStreetMapDisclosureIsComplete() {
        assertShown("© OpenStreetMap contributors")
        assertShown("ODbL 1.0")
        assertShown("https://www.openstreetmap.org/copyright")
        assertShown("Geofabrik")
    }

    @Test
    fun everyDataCreditIsNamed() {
        assertShown("OpenStreetMap")
        assertShown("Protomaps")
        assertShown("BSD 3-Clause")
        assertShown("OpenMapTiles")
        assertShown("MapTiler")
        assertShown("CC BY 4.0")
        assertShown("CARTO")
        assertShown("Stamen")
        assertShown("Paul Norman")
        assertShown("CC BY 3.0")
        assertShown("adapted from")
    }

    @Test
    fun everySoftwareCreditIsNamed() {
        assertShown("MapLibre")
        assertShown("BSD 2-Clause")
        assertShown("BRouter")
        assertShown("MIT")
        assertShown("Planetiler")
        assertShown("Photon")
        assertShown("Apache 2.0")
        assertShown("OkHttp")
        assertShown("kotlinx.serialization")
        assertShown("AndroidX")
        assertShown("Kotlin standard library")
        assertShown("Noto Sans")
        assertShown("SIL Open Font License 1.1")
        assertShown("Maki")
        assertShown("CC0 1.0")
    }

    @Test
    fun theTestFixturesAreDisclosedAsOsmDerivatives() {
        assertShown("Committed test fixtures")
        assertShown("ODbL")
    }

    @Test
    fun theRemoteServiceDisclosuresArePresent() {
        assertShown("GitHub Releases")
        assertShown("Photon")
        assertShown("vector.openstreetmap.org")
    }

    private fun assertShown(needle: String) {
        assertTrue(
            "the attribution screen never shows \"$needle\", but docs/ATTRIBUTION.md requires it",
            text.any { it.contains(needle, ignoreCase = true) },
        )
    }
}
