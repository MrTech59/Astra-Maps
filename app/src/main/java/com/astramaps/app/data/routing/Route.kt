package com.astramaps.app.data.routing

/**
 * A geographic coordinate in degrees.
 *
 * The app's own type rather than MapLibre's `LatLng`: the routing layer must
 * stay free of renderer types, and the renderer converts when it draws the
 * route.
 */
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
)

/**
 * One vertex of a calculated route.
 *
 * Coordinates are degrees; elevation comes from the routing graph's built-in
 * SRTM-derived value and is `null` where the graph carries none.
 */
data class RoutePoint(
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Double?,
)

/**
 * A calculated route, in app types.
 *
 * [points] is ordered from start to destination. [distanceMeters] and
 * [ascendMeters] are BRouter's own accumulated values for the track, and
 * [durationSeconds] is BRouter's kinematics-derived riding time for the
 * selected profile — an estimate, not a schedule. [turnInstructions] is
 * BRouter's voice-hint list in app types; empty when the route was
 * calculated without turn instructions.
 */
data class Route(
    val distanceMeters: Int,
    val ascendMeters: Int,
    val durationSeconds: Int,
    val points: List<RoutePoint>,
    val turnInstructions: List<TurnInstruction> = emptyList(),
)

/**
 * A route calculation failed.
 *
 * Carries BRouter's own explanation when there is one (unroutable pair,
 * disconnected island, timeout, corrupt cell). Callers surface this verbatim;
 * the app never guesses a cause BRouter already named.
 */
class RoutingException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
