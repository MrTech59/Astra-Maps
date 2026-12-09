package com.astramaps.app.ui.about

/**
 * The credits the attribution screen displays, as data.
 *
 * This is the in-app mirror of `docs/ATTRIBUTION.md`: every entry the
 * document requires is represented here, and `AttributionContentTest` pins
 * the required names so a credit added to the document without reaching the
 * screen (or dropped from either) fails the build. The screen must render
 * fully offline — the data is static strings, deliberately — because the
 * ODbL disclosure is a legal obligation at the moment the map is shown, not
 * only when the network happens to be up.
 */
object AttributionCredits {

    /** One block on the attribution screen. */
    data class Credit(
        val title: String,
        val lines: List<String>,
    )

    val dataCredits: List<Credit> = listOf(
        Credit(
            title = "OpenStreetMap",
            lines = listOf(
                "© OpenStreetMap contributors, ODbL 1.0",
                "https://www.openstreetmap.org/copyright",
                "All map, place and routing data derives from OpenStreetMap. " +
                    "Source extracts are obtained from Geofabrik.",
            ),
        ),
        Credit(
            title = "Protomaps",
            lines = listOf(
                "PMTiles archive format and tooling — BSD 3-Clause.",
                "Protomaps is not a data source for Astra Maps' tiles; the " +
                    "pmtiles:// scheme is theirs and is credited accordingly.",
            ),
        ),
        Credit(
            title = "OpenMapTiles / MapTiler",
            lines = listOf(
                "Tile-pipeline methodology and schema family — CC BY 4.0. " +
                    "Parts of the upstream schema were evaluated as a baseline.",
            ),
        ),
        Credit(
            title = "CartoDB / Stamen / Paul Norman",
            lines = listOf(
                "© CARTO © Stamen Design © Paul Norman — CC BY 3.0.",
                "The Astra palette is adapted from these basemap styling " +
                    "conventions.",
            ),
        ),
        Credit(
            title = "Committed test fixtures",
            lines = listOf(
                "berlin_mitte.pmtiles and astra_poi_fixture.db are OSM " +
                    "derivatives, offered under the same ODbL terms. They are " +
                    "test data, not shipped app content.",
            ),
        ),
    )

    val softwareCredits: List<Credit> = listOf(
        Credit(
            title = "MapLibre Native for Android",
            lines = listOf(
                "BSD 2-Clause — bundled (org.maplibre.gl:android-sdk-vulkan-opengl).",
                "Renders the map, attribution shown on the map surface.",
            ),
        ),
        Credit(
            title = "BRouter",
            lines = listOf(
                "MIT — vendored in third_party/brouter.",
                "Offline routing engine and the .df5 delta tooling.",
            ),
        ),
        Credit(
            title = "OkHttp",
            lines = listOf("Apache 2.0 — bundled."),
        ),
        Credit(
            title = "kotlinx.serialization",
            lines = listOf("Apache 2.0 — bundled."),
        ),
        Credit(
            title = "AndroidX (Room, Compose, Lifecycle, Activity)",
            lines = listOf("Apache 2.0 — bundled."),
        ),
        Credit(
            title = "Kotlin standard library",
            lines = listOf("Apache 2.0 — bundled."),
        ),
        Credit(
            title = "Planetiler",
            lines = listOf(
                "Apache 2.0 — build-time only; not shipped in the APK.",
            ),
        ),
        Credit(
            title = "Photon",
            lines = listOf(
                "Apache 2.0 — optional self-hosted place-search service; " +
                    "not shipped in the APK.",
            ),
        ),
        Credit(
            title = "Noto Sans",
            lines = listOf("SIL Open Font License 1.1."),
        ),
        Credit(
            title = "Maki",
            lines = listOf("CC0 1.0 (part of the Mapbox Maki icon set, by Mapbox)."),
        ),
    )

    /** Rendered as the screen's footer, per ATTRIBUTION.md's disclosure table. */
    val remoteServices: List<String> = listOf(
        "Pack artifacts are hosted on GitHub Releases.",
        "Optional place search queries your own Photon instance; it is " +
            "disabled unless you enable it in settings.",
        "No request is ever sent to vector.openstreetmap.org or " +
            "tile.openstreetmap.org.",
    )

    /** Every line the screen can show; the test surface for the pinned credits. */
    fun allText(): List<String> =
        (dataCredits + softwareCredits).flatMap { listOf(it.title) + it.lines } + remoteServices
}
