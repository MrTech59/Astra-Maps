package com.astramaps.app.data.routing

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astramaps.app.navigation.NavigationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Phase 5 reroute proof: the rider leaves the corridor, the engine flags
 * it, and a replacement route is calculated from the deviation point — all
 * with the radios off.
 *
 * Uses the same `E10_N50` fixture pipeline as `RouteSmokeTest` (push to
 * `/data/local/tmp/astra-routing`, copy into app-private storage, whole suite
 * in airplane mode). The reroute here is a second, real BRouter calculation
 * against the graph, from a point ~200 m off the original corridor to the
 * original destination.
 */
@RunWith(AndroidJUnit4::class)
class RouteRerouteTest {

    private lateinit var routingData: RoutingData

    private val targetContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun installFixtureAndGoOffline() {
        requireOfflineOrSkip()
        copyHostFixtureIntoAppStorage()

        routingData = RoutingDataLocator(targetContext).locateBlocking()
            ?: throw AssertionError(
                "no complete routing dataset under ${targetContext.filesDir}/routing; " +
                    "push the fixture as described in RouteSmokeTest's KDoc",
            )
    }

    @Test
    fun deviationFromTheCorridorIsDetectedAndReroutedOffline() {
        val provider = RouteProvider(routingData, PROFILE_NAME)

        val original =
            provider.routeBlocking(
                start = GeoPoint(latitude = 52.5200, longitude = 13.4050),
                end = GeoPoint(latitude = 52.3989, longitude = 13.0647),
            )
        assertTrue("route too short to deviate from", original.points.size > 40)

        val engine = NavigationEngine(original)
        val mid = original.points.size / 2

        // Ride the route exactly: progress advances, nothing is off corridor.
        for (i in 0 until mid) {
            val snapshot = engine.update(GeoPoint(original.points[i].latitude, original.points[i].longitude))
            if (i > 0) {
                assertTrue(
                    "on-route fix $i measured ${snapshot.offCorridorMeters} m off corridor",
                    snapshot.offCorridorMeters <= engine.corridorToleranceMeters,
                )
            }
        }

        // Leave the corridor: ~200 m north of the midpoint.
        val deviation = GeoPoint(
            latitude = original.points[mid].latitude + DEVIATION_DEGREES,
            longitude = original.points[mid].longitude,
        )
        val snapshot = engine.update(deviation)
        assertTrue(
            "a 200 m deviation measured only ${snapshot.offCorridorMeters} m off corridor",
            snapshot.offCorridorMeters > engine.corridorToleranceMeters,
        )

        // The service would now recalculate from the deviation point — offline.
        val last = original.points.last()
        val rerouted = provider.routeBlocking(start = deviation, end = GeoPoint(last.latitude, last.longitude))
        assertTrue(rerouted.distanceMeters > 0)
        assertEquals(52.3989, rerouted.points.last().latitude, 0.05)
        assertEquals(13.0647, rerouted.points.last().longitude, 0.05)
    }

    private fun copyHostFixtureIntoAppStorage() {
        val host = File(HOST_FIXTURE_DIR)
        Assume.assumeTrue(
            "fixture not pushed: run the adb push commands in RouteSmokeTest's KDoc " +
                "against $HOST_FIXTURE_DIR first",
            host.isDirectory,
        )

        val app = File(targetContext.filesDir, RoutingData.DIRECTORY_NAME)
        host.copyRecursively(app, overwrite = true)
    }

    private fun requireOfflineOrSkip() {
        val connectivity = targetContext.getSystemService(ConnectivityManager::class.java)
        val active = connectivity.activeNetwork
        if (active == null) return

        val detail = buildString {
            append("the device still has an active network (")
            append(connectivity.getNetworkCapabilities(active))
            append("); this test only proves something with the radios off.")
        }
        val strict = InstrumentationRegistry.getArguments()
            .getString(REQUIRE_OFFLINE_ARG)
            .toBoolean()
        if (strict) {
            throw AssertionError(detail)
        } else {
            Assume.assumeTrue(detail, false)
        }
    }

    private companion object {
        const val HOST_FIXTURE_DIR = "/data/local/tmp/astra-routing"
        const val PROFILE_NAME = "trekking"
        const val DEVIATION_DEGREES = 0.002
        const val REQUIRE_OFFLINE_ARG = "astra.requireOffline"
    }
}
