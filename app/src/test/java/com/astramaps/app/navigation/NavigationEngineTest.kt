package com.astramaps.app.navigation

import com.astramaps.app.data.routing.GeoPoint
import com.astramaps.app.data.routing.Route
import com.astramaps.app.data.routing.RoutePoint
import com.astramaps.app.data.routing.TurnCommand
import com.astramaps.app.data.routing.TurnInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/**
 * Guidance decisions against a synthetic 1 km route with one left turn at the
 * halfway mark. Real-route behaviour is covered by the instrumented suite;
 * this pins the decision layer: monotonic progress, the announcement window,
 * corridor measurement and the manoeuvre phrasing.
 */
class NavigationEngineTest {

    private val routePoints: List<RoutePoint> =
        (0..20).map { i ->
            RoutePoint(latitude = 52.5000, longitude = 13.3000 + i * 0.0005, elevationMeters = null)
        }

    private val route =
        Route(
            distanceMeters = 1000,
            ascendMeters = 0,
            durationSeconds = 200,
            points = routePoints,
            turnInstructions =
                listOf(
                    TurnInstruction(
                        command = TurnCommand.TURN_LEFT,
                        latitude = 52.5000,
                        longitude = 13.3050,
                        indexInTrack = 10,
                        distanceToNextMeters = 500.0,
                        exitNumber = null,
                    ),
                ),
        )

    @Test
    fun `distance remaining shrinks as the rider advances`() {
        val engine = NavigationEngine(route)

        var previous = Double.MAX_VALUE
        for (i in 0..19) {
            val snapshot = engine.update(point(i))
            assertTrue(snapshot.distanceRemainingMeters < previous)
            previous = snapshot.distanceRemainingMeters
        }
        assertEquals(0.0, previous, 5.0)
    }

    @Test
    fun `turn is announced once, inside the window, and phrased with the distance`() {
        val engine = NavigationEngine(route)

        var announcement: String? = null
        for (i in 0..8) {
            val snapshot = engine.update(point(i))
            assertNull("announced too early, at fix $i", snapshot.announcement)
        }
        for (i in 9..11) {
            val snapshot = engine.update(point(i))
            if (snapshot.announcement != null) {
                announcement = snapshot.announcement
                break
            }
        }
        assertNotNull("no announcement within the window", announcement)
        assertTrue(
            "announcement should lead with the distance and name the manoeuvre, was: $announcement",
            announcement!!.startsWith("In ") && announcement.contains("turn left"),
        )

        for (i in 11..14) {
            assertNull("announcement repeated", engine.update(point(i)).announcement)
        }
    }

    @Test
    fun `next instruction is exposed with its distance`() {
        val engine = NavigationEngine(route)
        val snapshot = engine.update(point(0))

        assertNotNull(snapshot.nextInstruction)
        assertEquals(TurnCommand.TURN_LEFT, snapshot.nextInstruction!!.command)

        // 10 segments of 0.0005° longitude at 52.5° latitude.
        val segmentMeters = 0.0005 * NavigationEngine.METERS_PER_DEGREE * cos(Math.toRadians(52.5))
        assertEquals(10 * segmentMeters, snapshot.distanceToNextInstructionMeters!!, 5.0)
    }

    @Test
    fun `staying on the corridor is not off route`() {
        val engine = NavigationEngine(route)
        val snapshot = engine.update(point(5))

        assertTrue(
            "on-corridor fix reported ${snapshot.offCorridorMeters} m off",
            snapshot.offCorridorMeters < NavigationEngine.DEFAULT_CORRIDOR_TOLERANCE_METERS,
        )
    }

    @Test
    fun `displacement perpendicular to the route measures as off corridor`() {
        val engine = NavigationEngine(route)

        // ~111 m north of the route line, far beyond the 30 m corridor.
        val snapshot = engine.update(GeoPoint(latitude = 52.5010, longitude = 13.3025))

        assertEquals(
            111.0,
            snapshot.offCorridorMeters,
            5.0,
        )
    }

    @Test
    fun `progress does not rewind on a backwards GPS jump`() {
        val engine = NavigationEngine(route)

        engine.update(point(12))
        val jumpedBack = engine.update(point(4))

        assertTrue(
            "rewound to ${jumpedBack.distanceRemainingMeters} m",
            jumpedBack.distanceRemainingMeters < 650.0,
        )
    }

    private fun point(i: Int) = GeoPoint(routePoints[i].latitude, routePoints[i].longitude)
}
