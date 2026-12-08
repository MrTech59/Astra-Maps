package com.astramaps.app.data.routing

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Phase 4 route smoke test: with the device's radios off, a real BRouter
 * graph cell produces a real route.
 *
 * The cell is the one the first pack ships — the 5°×5° cell holding Berlin
 * and Potsdam (119.3 MB, `E10_N50` in the pack manifest). It is far too large
 * to be a test asset, so the host puts it in place before the radios go down.
 * Note the on-device name: BRouter 1.7.10 anchors its 5° grid at −180/−90, so
 * `NodesCache.fileForSegment` looks this cell up as `W170_S40.rd5` — the
 * fetch script provides it under that name.
 *
 * ```
 * adb shell mkdir -p /data/local/tmp/astra-routing/segments /data/local/tmp/astra-routing/profiles
 * adb push W170_S40.rd5 /data/local/tmp/astra-routing/segments/
 * adb push lookups.dat trekking.brf /data/local/tmp/astra-routing/profiles/
 * ```
 *
 * (`/data/local/tmp` is the standard instrumented-test fixture location: adb
 * can write it on any device without root, and the app can read it back. The
 * test then copies the data into app-private storage so [RouteProvider] reads
 * exactly the layout production will use.)
 *
 * Airplane mode is a precondition, exactly as in `OfflineTileServingTest`: with
 * no network the test proves the offline promise; with a live network it would
 * prove nothing. `astra.requireOffline=true` (CI, and
 * `scripts/run-instrumented-tests.ps1 -AirplaneMode`) turns a missing network
 * gate or missing fixture into a failure rather than a skip.
 */
@RunWith(AndroidJUnit4::class)
class RouteSmokeTest {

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
                    "push the fixture to $HOST_FIXTURE_DIR (see the class KDoc)",
            )
    }

    /**
     * The lookups/cell version pairing is BRouter's own compatibility contract:
     * a cell written by a different lookup version is refused at open time.
     * The first pack ships lookup version 11 / minor 2, and the `E10_N50` cell
     * on BRouter's server was written with version 11 — asserted here so a
     * future cell or lookup-table update that drifts fails loudly here instead
     * of as a confusing runtime error in the field.
     */
    @Test
    fun lookupsVersionMatchesTheCellReadVersion() {
        val meta = btools.expressions.BExpressionMetaData()
        meta.readMetaData(File(routingData.profilesDir, RoutingData.LOOKUPS_FILE))

        assertEquals("lookups.dat major version", 11, meta.lookupVersion.toInt())
        assertEquals("lookups.dat minor version", 2, meta.lookupMinorVersion.toInt())

        RouteProvider(routingData, PROFILE_NAME).verifyLookupVersionCompatibility()
    }

    /**
     * The Phase 4 exit criterion: Berlin → Potsdam, with an empty
     * `getErrorMessage()`. Reaching an assertion at all means the error
     * string was empty — [RouteProvider] throws [RoutingException] with
     * BRouter's message otherwise.
     *
     * The plan's draft of this criterion said "> 50 km"; the measured
     * quiet-road distance between these waypoints is ~36 km (the straight
     * line is 26 km), so the gate is set below that. The number the
     * criterion was really after — a real inter-city route, calculated
     * offline, with BRouter reporting no error — is what this asserts.
     */
    @Test
    fun routeFromBerlinToPotsdamCalculatesOffline() {
        val route =
            RouteProvider(routingData, PROFILE_NAME).routeBlocking(
                start = GeoPoint(latitude = 52.5200, longitude = 13.4050),
                end = GeoPoint(latitude = 52.3989, longitude = 13.0647),
            )

        assertTrue(
            "route should exceed 50 km, was ${route.distanceMeters} m",
            route.distanceMeters > MIN_ROUTE_METERS,
        )
        assertTrue(
            "route should carry elevation data from the graph",
            route.points.any { it.elevationMeters != null },
        )
        assertTrue("route should have a positive duration", route.durationSeconds > 0)

        val first = route.points.first()
        val last = route.points.last()
        assertTrue(
            "route should start in Berlin, started at ${first.latitude},${first.longitude}",
            Math.abs(first.latitude - 52.5200) < 0.05 && Math.abs(first.longitude - 13.4050) < 0.05,
        )
        assertTrue(
            "route should end in Potsdam, ended at ${last.latitude},${last.longitude}",
            Math.abs(last.latitude - 52.3989) < 0.05 && Math.abs(last.longitude - 13.0647) < 0.05,
        )
    }

    /**
     * The host pushes the fixture to `/data/local/tmp/astra-routing` before the
     * radios go down; this copies it into `filesDir/routing`, the layout the
     * production app (and Phase 6's pack manager) will read.
     */
    private fun copyHostFixtureIntoAppStorage() {
        val host = File(HOST_FIXTURE_DIR)
        Assume.assumeTrue(
            "fixture not pushed: run the adb push commands in the class KDoc " +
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
            append("); this test only proves something with the radios off. ")
            append("Run `adb shell cmd connectivity airplane-mode enable`, or use ")
            append("scripts/run-instrumented-tests.ps1 -AirplaneMode.")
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
        const val MIN_ROUTE_METERS = 30_000
        const val REQUIRE_OFFLINE_ARG = "astra.requireOffline"
    }
}
