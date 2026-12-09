package com.astramaps.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astramaps.app.MainActivity
import com.astramaps.app.map.MapStyleFactory
import com.astramaps.app.map.Projection
import com.astramaps.app.ui.theme.Palette
import com.astramaps.app.ui.theme.PaletteFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Phase 7's globe evaluation, on a real emulator with the `vulkan-opengl`
 * artifact.
 *
 * A JVM test can assert the style JSON carries `"projection": {"type":
 * "globe"}`, but only the renderer can say what the artifact does with it:
 * render the sphere, or ignore the key and draw flat. This test loads the
 * globe style into the *running app's* map — the same pack, the same palette —
 * and measures what happens:
 *
 *  1. the style must load without a `DidFailLoadingMap` error;
 *  2. the pack's tiles must still decode and paint under the globe style;
 *  3. the land-colour share of a world-view frame is printed for the mercator
 *     and globe styles. Mercator fills the viewport with land; a renderer that
 *     implements the globe leaves the corners void. The two numbers are the
 *     measured outcome recorded in `docs/PHASES.md`.
 *
 * Either outcome is a valid Phase 7 result — that is why Mercator stays the
 * default and the permanent fallback.
 */
@RunWith(AndroidJUnit4::class)
class GlobeRenderTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext: Context get() = instrumentation.targetContext
    private val packsDir: File get() = File(targetContext.filesDir, "packs")

    @Before
    fun installFixture() {
        packsDir.mkdirs()
        packsDir.listFiles()?.forEach { it.delete() }

        val installed = File(packsDir, FIXTURE)
        instrumentation.context.assets.open(FIXTURE).use { input ->
            installed.outputStream().use { output -> input.copyTo(output) }
        }
        assertEquals("fixture copy is incomplete", FIXTURE_BYTES, installed.length())
    }

    @After
    fun removeFixture() {
        packsDir.listFiles()?.forEach { it.delete() }
        packsDir.delete()
    }

    @Test
    fun theGlobeStyleLoadsAndPaintsOnTheVulkanArtifact() {
        val theme = Palette.load(targetContext).theme(PaletteFile.DAYLIGHT)
        val archiveUrl = "pmtiles://file://${File(packsDir, FIXTURE).absolutePath}"
        val globeJson = MapStyleFactory.build(theme, archiveUrl, Projection.GLOBE)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val map = awaitSourceResolved(scenario)

            // World view: under mercator the background fills every pixel; a
            // globe renderer leaves the corners outside the sphere void. This
            // is the measurement, printed for the Phase 7 record.
            moveTo(map, latitude = 0.0, longitude = 0.0, zoom = 0.5)
            val mercatorVoid = voidShare(snapshotOf(scenario, map), theme.land.hex)

            val failure = swapStyle(scenario, map, globeJson)
            assertNull("the globe style was rejected by the renderer: $failure", failure)

            moveTo(map, latitude = 0.0, longitude = 0.0, zoom = 0.5)
            val globeVoid = voidShare(snapshotOf(scenario, map), theme.land.hex)
            val record =
                "ASTRA_GLOBE_PROJECTION mercatorVoidShare=%.4f globeVoidShare=%.4f"
                    .format(mercatorVoid, globeVoid)
            println(record)
            // Test stdout only reaches the JUnit XML, which the CI log does
            // not show; the runner cats this file back for the Phase 7 record.
            runCatching {
                File(targetContext.filesDir, "globe-measurement.txt").writeText(record + "\n")
            }

            // Back at street framing, the globe style must still decode and
            // paint the pack's tiles exactly like the mercator style does.
            moveTo(map, latitude = 52.515, longitude = 13.40, zoom = 13.0)
            val frame = awaitPaintedFrame(scenario, map)

            assertTrue(
                "the 'astra' source did not resolve under the globe style; " +
                    "sources were ${frame.sourceIds}",
                frame.sourceIds.contains(MapStyleFactory.SOURCE_ID),
            )
            assertTrue(
                "no road feature rendered under the globe style, so no tile decoded",
                frame.roadFeatures > 0,
            )
            assertTrue(
                "no water feature rendered under the globe style",
                frame.waterFeatures > 0,
            )
        }
    }

    // --- driving the running app's map ----------------------------------------

    private data class Frame(
        val bitmap: Bitmap,
        val sourceIds: Set<String>,
        val roadFeatures: Int,
        val waterFeatures: Int,
    )

    private fun moveTo(map: MapLibreMap, latitude: Double, longitude: Double, zoom: Double) {
        instrumentation.runOnMainSync {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), zoom))
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(600)
    }

    /**
     * Swaps the running map to [styleJson]; returns the failure reason, if any.
     *
     * A rejected style never fires the style-loaded callback, so a 60 s
     * timeout is the failure signal; the success path settles in seconds.
     */
    private fun swapStyle(
        scenario: ActivityScenario<MainActivity>,
        map: MapLibreMap,
        styleJson: String,
    ): String? {
        val loaded = CountDownLatch(1)

        instrumentation.runOnMainSync {
            map.setStyle(Style.Builder().fromJson(styleJson)) {
                loaded.countDown()
            }
        }

        if (!loaded.await(60, TimeUnit.SECONDS)) {
            return "style load did not settle within 60 s — the renderer likely " +
                "rejected the style (errors land in logcat)"
        }
        return null
    }

    private fun snapshotOf(scenario: ActivityScenario<MainActivity>, map: MapLibreMap): Bitmap {
        val deadline = SystemClock.uptimeMillis() + 90_000
        var last: Bitmap? = null

        while (SystemClock.uptimeMillis() < deadline) {
            val done = CountDownLatch(1)
            scenario.onActivity {
                map.snapshot { bitmap ->
                    last = bitmap
                    done.countDown()
                }
            }
            if (done.await(20, TimeUnit.SECONDS)) {
                val bitmap = last
                if (bitmap != null && bitmap.width > 0) return bitmap
            }
            SystemClock.sleep(400)
        }
        return requireNotNull(last) { "the map never produced a snapshot within 90 s" }
    }

    /**
     * Waits until the `astra` source exists after a style load.
     *
     * A vector source that carries `pmtiles://file://…` only appears once the
     * native file source has answered the TileJSON request, so this is the
     * TileJSON gate rather than a readiness hint.
     */
    private fun awaitSourceResolved(scenario: ActivityScenario<MainActivity>): MapLibreMap {
        val deadline = SystemClock.uptimeMillis() + 90_000
        var resolved: MapLibreMap? = null

        while (SystemClock.uptimeMillis() < deadline && resolved == null) {
            scenario.onActivity { activity ->
                val mapView = requireNotNull(activity.window.decorView.findMapView()) {
                    "MainActivity did not host a MapView; the pack was not picked up"
                }
                mapView.getMapAsync { map ->
                    if (map.style?.sources?.any { it.id == MapStyleFactory.SOURCE_ID } == true) {
                        resolved = map
                    }
                }
            }
            if (resolved == null) SystemClock.sleep(200)
        }

        return requireNotNull(resolved) {
            "the '${MapStyleFactory.SOURCE_ID}' source never appeared within 90 s, so " +
                "pmtiles:// did not resolve into a TileJSON"
        }
    }

    private fun awaitPaintedFrame(
        scenario: ActivityScenario<MainActivity>,
        map: MapLibreMap,
    ): Frame {
        val deadline = SystemClock.uptimeMillis() + 90_000
        var last: Frame? = null

        while (SystemClock.uptimeMillis() < deadline) {
            var candidate: Frame? = null
            val snapshot = CountDownLatch(1)

            scenario.onActivity { activity ->
                val mapView = requireNotNull(activity.window.decorView.findMapView())
                val viewport = RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())

                val roads = map.queryRenderedFeatures(viewport, *ROAD_LAYERS)
                val water = map.queryRenderedFeatures(viewport, "water", "coastline")

                map.snapshot { bitmap ->
                    candidate = Frame(
                        bitmap = bitmap,
                        sourceIds = map.style?.sources?.map { it.id }?.toSet().orEmpty(),
                        roadFeatures = roads.size,
                        waterFeatures = water.size,
                    )
                    snapshot.countDown()
                }
            }

            if (snapshot.await(20, TimeUnit.SECONDS)) {
                candidate?.let { frame ->
                    last = frame
                    val painted = distinctColours(frame.bitmap) > 20 &&
                        frame.roadFeatures > 0 &&
                        frame.waterFeatures > 0
                    if (painted) return frame
                }
            }
            SystemClock.sleep(400)
        }

        return requireNotNull(last) { "the map never produced a snapshot within 90 s" }
    }

    // --- measurement and assertions -------------------------------------------

    /**
     * The share of sampled pixels *not* close to [landHex].
     *
     * Mercator at world zoom paints the background everywhere, so this is
     * ~0. A globe renderer leaves the corners outside the sphere void, so the
     * share rises. The pair of numbers for both styles is the evaluation.
     */
    private fun voidShare(bitmap: Bitmap, landHex: String): Double {
        assertNotNull("snapshot is null", bitmap)
        assertTrue("snapshot has no area", bitmap.width > 0 && bitmap.height > 0)

        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val target = Color.parseColor(landHex)

        var land = 0
        var sampled = 0
        for (index in pixels.indices step 7) {
            sampled++
            val pixel = pixels[index]
            val near = kotlin.math.abs(Color.red(pixel) - Color.red(target)) <= 8 &&
                kotlin.math.abs(Color.green(pixel) - Color.green(target)) <= 8 &&
                kotlin.math.abs(Color.blue(pixel) - Color.blue(target)) <= 8
            if (near) land++
        }
        return 1.0 - land.toDouble() / sampled
    }

    private fun distinctColours(bitmap: Bitmap, stride: Int = 7): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val distinct = HashSet<Int>()
        for (index in pixels.indices step stride) distinct.add(pixels[index])
        return distinct.size
    }

    private fun View.findMapView(): MapView? = when (this) {
        is MapView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findMapView() }
        else -> null
    }

    private companion object {
        const val FIXTURE = "berlin_mitte.pmtiles"
        const val FIXTURE_BYTES = 2_864_441L
        val ROAD_LAYERS = arrayOf(
            "roads-motorway",
            "roads-major",
            "roads-minor",
            "roads-residential",
        )
    }
}
