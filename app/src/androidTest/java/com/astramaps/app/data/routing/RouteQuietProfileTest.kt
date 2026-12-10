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
 * Matrix row 6: a route calculated with the quiet profile, offline.
 *
 * There is no quiet profile in upstream BRouter's `misc/profiles2`, so the
 * fixture script derives one from the trekking profile it already pins: same
 * expressions, same lookup-table pairing, with the unpaved cost factors of
 * residential and service ways raised from 1.5/1.6 to 4.0. Deriving keeps
 * the profile on exactly the lookup version the cell was written with —
 * a hand-maintained copy would drift.
 *
 * What this test asserts is the profile *routes*: with the radios off, the
 * same Berlin → Potsdam waypoints produce a real track with the modified
 * profile loaded, no exception, and the endpoints preserved. That the cost
 * factors change routing decisions is BRouter's own semantics; what a test
 * can prove here is that the derived profile parses, pairs with the cell,
 * and completes the same inter-city route the trekking profile does.
 */
@RunWith(AndroidJUnit4::class)
class RouteQuietProfileTest {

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
                    "push the fixture to $HOST_FIXTURE_DIR (see RouteSmokeTest's class KDoc)",
            )

        val quiet = File(routingData.profilesDir, "$PROFILE_NAME.brf")
        assertTrue(
            "$quiet is missing; the fixture was pushed before quiet.brf was added to " +
                "the routing fixture — re-run scripts/fetch-routing-fixture.sh and re-push",
            quiet.isFile,
        )
    }

    @Test
    fun theQuietProfileRoutesBerlinToPotsdamOffline() {
        val route =
            RouteProvider(routingData, PROFILE_NAME).routeBlocking(
                start = GeoPoint(latitude = 52.5200, longitude = 13.4050),
                end = GeoPoint(latitude = 52.3989, longitude = 13.0647),
            )

        assertTrue(
            "route should have a positive distance, was ${route.distanceMeters} m",
            route.distanceMeters > 0,
        )
        assertTrue("route should have a positive duration", route.durationSeconds > 0)

        val first = route.points.first()
        val last = route.points.last()
        assertEquals("route should start in Berlin", 52.5200, first.latitude, 0.05)
        assertEquals("route should start in Berlin", 13.4050, first.longitude, 0.05)
        assertEquals("route should end in Potsdam", 52.3989, last.latitude, 0.05)
        assertEquals("route should end in Potsdam", 13.0647, last.longitude, 0.05)
    }

    private fun copyHostFixtureIntoAppStorage() {
        val host = File(HOST_FIXTURE_DIR)
        Assume.assumeTrue(
            "fixture not pushed: run scripts/fetch-routing-fixture.sh and the adb push " +
                "commands in RouteSmokeTest's class KDoc against $HOST_FIXTURE_DIR first",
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
            .getString("astra.requireOffline")
            .toBoolean()
        if (strict) {
            throw AssertionError(detail)
        } else {
            Assume.assumeTrue(detail, false)
        }
    }

    private companion object {
        const val HOST_FIXTURE_DIR = "/data/local/tmp/astra-routing"
        const val PROFILE_NAME = "quiet"
    }
}
