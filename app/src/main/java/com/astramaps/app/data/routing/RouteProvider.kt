package com.astramaps.app.data.routing

import btools.expressions.BExpressionMetaData
import btools.mapaccess.OsmNode
import btools.mapaccess.PhysicalFile
import btools.router.OsmNodeNamed
import btools.router.OsmTrack
import btools.router.RoutingContext
import btools.router.RoutingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Calculates routes with the vendored BRouter runtime, entirely from local
 * data.
 *
 * This is the seam described in docs/ARCHITECTURE.md §8: everything above it
 * sees only [Route], [GeoPoint] and [RoutingException]; every `btools.*` type
 * stays below it. BRouter's `.rd5` cells, `lookups.dat` and `.brf` profiles
 * are all read from disk by [RoutingData], so a calculation never touches the
 * network — the offline matrix's row 5 depends on that and nothing else.
 *
 * A provider instance is stateless and can be reused; each call builds its own
 * `RoutingContext` and `RoutingEngine`. BRouter's profile cache
 * (`ProfileCache`) deduplicates the parse work underneath, so repeated calls
 * with the same profile pay for the parse once.
 *
 * @param profileName profile name without the `.brf` extension, resolved
 *   against [RoutingData]'s profiles directory
 * @param turnInstructions when true (the default), BRouter runs with turn
 *   instruction mode enabled so the track carries voice hints; the detour
 *   bookkeeping this costs during routing is what gives the commands their
 *   cross-traffic awareness.
 * @param modelClass optional fully-qualified `OsmPathModel` class name. Stock
 *   cycling profiles carry no `---model:` tag and resolve to `StdModel`; a
 *   non-null value selects a model programmatically through the
 *   `RoutingContext.setModel` patch (see third_party/brouter/PATCHES.md).
 * @param memoryClassMb peak heap, in MB, BRouter may use for the routing
 *   graph (`RoutingContext.memoryclass`). Upstream's default is 64; the first
 *   number to tune on a mid-range phone.
 */
class RouteProvider(
    private val routingData: RoutingData,
    private val profileName: String,
    private val turnInstructions: Boolean = true,
    private val modelClass: String? = null,
    private val memoryClassMb: Int = DEFAULT_MEMORY_CLASS_MB,
    private val maxRunningTimeMs: Long = DEFAULT_MAX_RUNNING_TIME_MS,
) {

    /**
     * Calculates a route between two points.
     *
     * Snapping to the road network is BRouter's own (`waypointCatchingRange`);
     * exact snapped geometry arrives with Phase 5's navigation work.
     */
    suspend fun route(start: GeoPoint, end: GeoPoint): Route =
        withContext(Dispatchers.IO) {
            routeBlocking(start, end)
        }

    /** Blocking variant, for tests and background threads. */
    fun routeBlocking(start: GeoPoint, end: GeoPoint): Route {
        val profileFile = routingData.profileFile(profileName)

        val context = RoutingContext().apply {
            localFunction = profileFile.absolutePath
            memoryclass = memoryClassMb
            // 1 = automatic selection from the coordinate source. Without a
            // non-zero mode BRouter never builds the detour map and the track
            // carries no voice hints at all.
            if (turnInstructions) turnInstructionMode = 1
        }

        val waypoints =
            listOf(
                waypoint(FROM_WAYPOINT_NAME, start),
                waypoint(TO_WAYPOINT_NAME, end),
            )

        // outfileBase = null: BRouter writes no result files of its own — the
        // track is consumed in memory. The constructor also parses the profile
        // (ProfileCache.parseProfile), so localFunction must be set first; a
        // bad profile or lookup table throws here, and is reported as the
        // routing failure it is.
        val engine =
            try {
                RoutingEngine(null, null, routingData.segmentsDir, waypoints, context)
            } catch (t: Throwable) {
                throw RoutingException(t.message ?: "profile parse failed for $profileName", t)
            }

        // Stock profiles already resolved to StdModel inside the constructor;
        // this re-selects the model only when a profile-less override is asked
        // for, before any path is built.
        modelClass?.let(context::setModel)

        try {
            engine.doRun(maxRunningTimeMs)
        } catch (t: Throwable) {
            throw RoutingException(engine.getErrorMessage().ifEmpty { t.message ?: "routing failed" }, t)
        }

        val error = engine.getErrorMessage()
        if (!error.isNullOrEmpty()) throw RoutingException(error)

        val track = engine.getFoundTrack()
            ?: throw RoutingException("BRouter returned neither a track nor an error for $profileName")

        return track.toRoute()
    }

    /**
     * The routing graph's lookup-table version paired with the version a cell
     * was written with.
     *
     * BRouter refuses to open a cell whose version differs from the lookup
     * table's, with a message that names both numbers. This check reads the
     * same two values directly so a pack can be validated — and the Phase 4
     * exit criterion exercised — *before* a route is asked for.
     *
     * @throws RoutingException when the versions disagree.
     */
    fun verifyLookupVersionCompatibility() {
        val meta = BExpressionMetaData()
        meta.readMetaData(File(routingData.profilesDir, RoutingData.LOOKUPS_FILE))
        val lookupVersion = meta.lookupVersion.toInt()
        val mismatches =
            routingData.rd5Files
                .map { it to PhysicalFile.checkVersionIntegrity(it) }
                .filter { (_, cellVersion) -> cellVersion != lookupVersion }

        if (mismatches.isNotEmpty()) {
            val detail = mismatches.joinToString { (file, cellVersion) -> "${file.name}=$cellVersion" }
            throw RoutingException(
                "lookup version mismatch: lookups.dat=$lookupVersion but cells report $detail",
            )
        }
    }

    private fun waypoint(name: String, point: GeoPoint): OsmNodeNamed {
        val wp = OsmNodeNamed(OsmNode(toMicroDegrees(point.longitude), toMicroDegrees(point.latitude)))
        wp.name = name
        return wp
    }

    private fun OsmTrack.toRoute(): Route =
        Route(
            distanceMeters = distance,
            ascendMeters = ascend,
            durationSeconds = getTotalSeconds(),
            turnInstructions = extractTurnInstructions(this),
            points =
                nodes.map { node ->
                    val selev = node.getSElev()
                    RoutePoint(
                        latitude = node.getILat() / MICRO_DEGREES.toDouble(),
                        longitude = node.getILon() / MICRO_DEGREES.toDouble(),
                        elevationMeters = if (selev == Short.MIN_VALUE) null else selev / 4.0,
                    )
                },
        )

    private fun toMicroDegrees(degrees: Double): Int = Math.round(degrees * MICRO_DEGREES).toInt()

    private companion object {
        const val MICRO_DEGREES = 1_000_000
        const val FROM_WAYPOINT_NAME = "from"
        const val TO_WAYPOINT_NAME = "to"
        const val DEFAULT_MEMORY_CLASS_MB = 64
        const val DEFAULT_MAX_RUNNING_TIME_MS = 120_000L
    }
}
