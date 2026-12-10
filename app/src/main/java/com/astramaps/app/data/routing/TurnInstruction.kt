package com.astramaps.app.data.routing

import btools.router.OsmTrack
import btools.router.VoiceHint
import btools.router.VoiceHintList

/**
 * The 18 navigation commands BRouter's voice-hint processor can emit, each
 * with the phrase voice guidance speaks for it.
 *
 * The codes mirror `VoiceHint`'s package-private constants (1–18); [byCode]
 * is the single place that maps a BRouter command code to an app type, so a
 * future BRouter re-sync that renumbers a code fails loudly in
 * `TurnInstructionTest` instead of speaking the wrong manoeuvre.
 *
 * `OFF_ROUTE` is never spoken verbatim — leaving the corridor triggers
 * recalculation, and the service announces that itself.
 */
enum class TurnCommand(val code: Int, val spoken: String) {
    CONTINUE(1, "Continue straight ahead"),
    TURN_LEFT(2, "Turn left"),
    TURN_SLIGHTLY_LEFT(3, "Turn slightly left"),
    TURN_SHARPLY_LEFT(4, "Turn sharply left"),
    TURN_RIGHT(5, "Turn right"),
    TURN_SLIGHTLY_RIGHT(6, "Turn slightly right"),
    TURN_SHARPLY_RIGHT(7, "Turn sharply right"),
    KEEP_LEFT(8, "Keep left"),
    KEEP_RIGHT(9, "Keep right"),
    U_TURN_LEFT(10, "Make a U-turn"),
    U_TURN_RIGHT(11, "Make a U-turn"),
    OFF_ROUTE(12, "Off route"),
    ROUNDABOUT(13, "Enter the roundabout"),
    ROUNDABOUT_LEFT(14, "Enter the roundabout on the left"),
    U_TURN(15, "Make a 180 degree turn"),
    BEELINE(16, "Follow the beeline"),
    EXIT_LEFT(17, "Exit left"),
    EXIT_RIGHT(18, "Exit right");

    companion object {
        private val byCodeMap = entries.associateBy(TurnCommand::code)

        /** The command with BRouter's code, or `null` for codes we do not speak (`END`). */
        fun byCode(code: Int): TurnCommand? = byCodeMap[code]
    }
}

/**
 * One spoken manoeuvre on a calculated route.
 *
 * [latitude]/[longitude] are the junction the manoeuvre happens at (degrees),
 * [indexInTrack] is the route-point index it applies to, [distanceToNextMeters]
 * is BRouter's own distance to the *following* manoeuvre, and [exitNumber] is
 * the roundabout exit when [command] is a roundabout command.
 */
data class TurnInstruction(
    val command: TurnCommand,
    val latitude: Double,
    val longitude: Double,
    val indexInTrack: Int,
    val distanceToNextMeters: Double,
    val exitNumber: Int?,
)

/**
 * Extracts the turn instructions BRouter attached to a calculated track.
 *
 * Everything BRouter-side here is package-private by design: `VoiceHint`'s
 * fields and `VoiceHintList.list` have no public accessors in v1.7.10
 * (verified in third_party/brouter/PATCHES.md), so the values are read
 * reflectively. `getExitNumber()` is the one public accessor and is used
 * directly.
 *
 * BRouter only populates the hint list when the routing context runs with
 * `turnInstructionMode > 0`, which [RouteProvider] sets — without it the
 * detour map that gives commands their cross-traffic awareness is never
 * built and `processVoiceHints` returns early.
 */
internal fun extractTurnInstructions(track: OsmTrack): List<TurnInstruction> {
    val hintList = track.voiceHints ?: return emptyList()
    @Suppress("UNCHECKED_CAST")
    val hints = voiceHintListField.get(hintList) as List<VoiceHint>

    return hints.mapNotNull { hint ->
        val command = TurnCommand.byCode(cmdField.getInt(hint)) ?: return@mapNotNull null
        TurnInstruction(
            command = command,
            latitude = ilatField.getInt(hint) / MICRO_DEGREES.toDouble(),
            longitude = ilonField.getInt(hint) / MICRO_DEGREES.toDouble(),
            indexInTrack = indexInTrackField.getInt(hint),
            distanceToNextMeters = distanceToNextField.getDouble(hint),
            exitNumber = hint.getExitNumber().takeIf { it != 0 },
        )
    }

}

private const val MICRO_DEGREES = 1_000_000

private val voiceHintListField =
    VoiceHintList::class.java.getDeclaredField("list").apply { isAccessible = true }
private val cmdField =
    VoiceHint::class.java.getDeclaredField("cmd").apply { isAccessible = true }
private val ilonField =
    VoiceHint::class.java.getDeclaredField("ilon").apply { isAccessible = true }
private val ilatField =
    VoiceHint::class.java.getDeclaredField("ilat").apply { isAccessible = true }
private val indexInTrackField =
    VoiceHint::class.java.getDeclaredField("indexInTrack").apply { isAccessible = true }
private val distanceToNextField =
    VoiceHint::class.java.getDeclaredField("distanceToNext").apply { isAccessible = true }
