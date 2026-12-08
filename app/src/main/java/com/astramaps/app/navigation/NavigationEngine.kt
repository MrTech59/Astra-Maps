package com.astramaps.app.navigation

import com.astramaps.app.data.routing.GeoPoint
import com.astramaps.app.data.routing.Route
import com.astramaps.app.data.routing.RoutePoint
import com.astramaps.app.data.routing.TurnCommand
import com.astramaps.app.data.routing.TurnInstruction
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The state a single location fix produced.
 *
 * [announcement] is the phrase to speak *now*, or `null` when the current fix
 * produces nothing new — the engine deduplicates, so a service can speak it
 * verbatim on every update.
 */
data class NavigationSnapshot(
    val distanceRemainingMeters: Double,
    val offCorridorMeters: Double,
    val nextInstruction: TurnInstruction?,
    val distanceToNextInstructionMeters: Double?,
    val announcement: String?,
)

/**
 * Tracks progress along a calculated route and produces turn-by-turn
 * announcements.
 *
 * Pure geometry and bookkeeping — no Android types, no BRouter types — so the
 * whole guidance decision layer runs in host-side JVM tests. The service owns
 * location, TTS and rerouting; this owns *what* those layers should do.
 *
 * Progress is searched forward from the last matched segment, which both
 * keeps the search cheap and makes the match monotonic: a GPS jump backwards
 * cannot rewind the ride past already-announced manoeuvres. A bounded
 * look-ahead window tolerates GPS noise around sharp switchbacks.
 */
class NavigationEngine(
    private val route: Route,
    val corridorToleranceMeters: Double = DEFAULT_CORRIDOR_TOLERANCE_METERS,
    private val announceDistanceMeters: Double = DEFAULT_ANNOUNCE_DISTANCE_METERS,
) {

    private var segmentIndex = 0
    private val announced = HashSet<TurnInstruction>()

    /**
     * Ingests one location fix.
     *
     * Returns the current progress and, when the rider has come within
     * [announceDistanceMeters] of an unannounced manoeuvre, the phrase to
     * speak for it.
     */
    fun update(location: GeoPoint): NavigationSnapshot {
        advanceProgress(location)

        val offCorridor = offCorridorMeters(location)
        val next = nextInstruction()
        val distanceToNext = next?.let { metersToInstruction(it) }
        val announcement =
            next
                ?.takeIf {
                    it !in announced && distanceToNext != null && distanceToNext <= announceDistanceMeters
                }
                ?.let { instruction ->
                    announced.add(instruction)
                    announcementFor(instruction, distanceToNext)
                }

        return NavigationSnapshot(
            distanceRemainingMeters = remainingMeters(location),
            offCorridorMeters = offCorridor,
            nextInstruction = next,
            distanceToNextInstructionMeters = distanceToNext,
            announcement = announcement,
        )
    }

    private fun advanceProgress(location: GeoPoint) {
        val lastIndex = route.points.lastIndex
        if (lastIndex < 1) return

        val windowEnd = minOf(segmentIndex + LOOKAHEAD_SEGMENTS, lastIndex - 1)
        var bestIndex = segmentIndex
        var bestDistance = Double.MAX_VALUE
        for (i in segmentIndex..windowEnd) {
            val d = distanceToSegment(location, route.points[i], route.points[i + 1])
            if (d < bestDistance) {
                bestDistance = d
                bestIndex = i
            }
        }
        if (bestIndex > segmentIndex) segmentIndex = bestIndex
    }

    private fun nextInstruction(): TurnInstruction? =
        route.turnInstructions
            .filter { it.indexInTrack >= segmentIndex && it.command != TurnCommand.OFF_ROUTE }
            .minByOrNull { it.indexInTrack }

    private fun offCorridorMeters(location: GeoPoint): Double {
        val lastIndex = route.points.lastIndex
        if (lastIndex < 1) return 0.0
        var best = Double.MAX_VALUE
        for (i in segmentIndex..minOf(segmentIndex + LOOKAHEAD_SEGMENTS, lastIndex - 1)) {
            best = minOf(best, distanceToSegment(location, route.points[i], route.points[i + 1]))
        }
        return best
    }

    private fun distanceToSegment(p: GeoPoint, a: RoutePoint, b: RoutePoint): Double {
        val ax = metersX(a.latitude, a.longitude)
        val ay = metersY(a.latitude)
        val bx = metersX(b.latitude, b.longitude)
        val by = metersY(b.latitude)
        val px = metersX(p.latitude, p.longitude)
        val py = metersY(p.latitude)

        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val t =
            if (lengthSquared == 0.0) {
                0.0
            } else {
                (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0.0, 1.0)
            }
        val ex = px - (ax + t * dx)
        val ey = py - (ay + t * dy)
        return sqrt(ex * ex + ey * ey)
    }

    private fun remainingMeters(location: GeoPoint): Double {
        val lastIndex = route.points.lastIndex
        if (segmentIndex >= lastIndex) return 0.0
        val toProjected = distanceToSegment(location, route.points[segmentIndex], route.points[segmentIndex + 1])
        var rest = 0.0
        for (i in segmentIndex + 1 until lastIndex) {
            rest += segmentMeters(route.points[i], route.points[i + 1])
        }
        return toProjected + rest
    }

    private fun metersToInstruction(instruction: TurnInstruction): Double {
        var travelled = 0.0
        for (i in 0 until segmentIndex) travelled += segmentMeters(route.points[i], route.points[i + 1])
        val instructionAt = metersAtPoint(instruction.indexInTrack)
        return (instructionAt - travelled).coerceAtLeast(0.0)
    }

    private fun metersAtPoint(pointIndex: Int): Double {
        var acc = 0.0
        for (i in 0 until pointIndex.coerceAtMost(route.points.lastIndex)) {
            acc += segmentMeters(route.points[i], route.points[i + 1])
        }
        return acc
    }

    private fun announcementFor(instruction: TurnInstruction, distanceMeters: Double): String {
        val rounded = (distanceMeters / 10.0).roundToInt() * 10
        val lead = "In $rounded meters"
        return when (instruction.command) {
            TurnCommand.ROUNDABOUT, TurnCommand.ROUNDABOUT_LEFT ->
                "$lead, ${instruction.command.spoken.lowercase()}, then take the " +
                    "${ordinal(instruction.exitNumber ?: 1)} exit"
            else -> "$lead, ${instruction.command.spoken.lowercase()}"
        }
    }

    private fun segmentMeters(a: RoutePoint, b: RoutePoint): Double {
        val dx = metersX(a.latitude, a.longitude) - metersX(b.latitude, b.longitude)
        val dy = metersY(a.latitude) - metersY(b.latitude)
        return sqrt(dx * dx + dy * dy)
    }

    private fun metersX(lat: Double, lon: Double): Double = lon * METERS_PER_DEGREE * cos(Math.toRadians(lat))
    private fun metersY(lat: Double): Double = lat * METERS_PER_DEGREE

    private fun ordinal(n: Int): String =
        when (n % 10) {
            1 -> if (n == 11) "${n}th" else "${n}st"
            2 -> if (n == 12) "${n}th" else "${n}nd"
            3 -> if (n == 13) "${n}th" else "${n}rd"
            else -> "${n}th"
        }

    companion object {
        const val METERS_PER_DEGREE = 111_320.0

        /** Corridor half-width: beyond this the rider is treated as off route. */
        const val DEFAULT_CORRIDOR_TOLERANCE_METERS = 30.0

        /** Speak a manoeuvre when it is this close, never earlier. */
        const val DEFAULT_ANNOUNCE_DISTANCE_METERS = 60.0
        const val LOOKAHEAD_SEGMENTS = 30
    }
}
