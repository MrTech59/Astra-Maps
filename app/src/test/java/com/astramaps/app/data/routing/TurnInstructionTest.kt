package com.astramaps.app.data.routing

import btools.router.OsmTrack
import btools.router.VoiceHint
import btools.router.VoiceHintList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Proves the Phase 5 voice contract: every one of BRouter's 18 navigation
 * codes is understood and speakable, and the reflective extraction from the
 * package-private `VoiceHint` fields produces correct app types.
 *
 * `VoiceHint`'s constants and fields are package-private in v1.7.10 — there
 * are no public accessors — so both the production extractor and this test
 * reach them reflectively. If a BRouter re-sync renumbers a code or renames a
 * field, this fails loudly rather than speaking the wrong manoeuvre.
 */
class TurnInstructionTest {

    @Test
    fun `all 18 navigation codes map to a speakable command`() {
        val codes = voiceHintCodes().filterKeys { it != "END" }
        assertEquals(18, codes.size)

        for ((name, code) in codes) {
            val command = TurnCommand.byCode(code)
            assertNotNull("no TurnCommand for VoiceHint.$name (code $code)", command)
            assertTrue(
                "empty spoken text for $name",
                command!!.spoken.isNotBlank(),
            )
        }
    }

    @Test
    fun `every command's code matches its VoiceHint counterpart by name`() {
        val codes = voiceHintCodes()
        for (command in TurnCommand.entries) {
            val hintName = voiceHintNames[command.name]
            assertNotNull("no VoiceHint mapping declared for TurnCommand.${command.name}", hintName)
            val expected = codes[hintName!!]
            assertNotNull("no VoiceHint.$hintName constant for TurnCommand.${command.name}", expected)
            assertEquals(
                "TurnCommand.${command.name} code ${command.code} disagrees with VoiceHint.$hintName code $expected",
                expected,
                command.code,
            )
        }
    }

    @Test
    fun `END does not map to a spoken command`() {
        val end = voiceHintCodes()["END"] ?: error("no END constant in VoiceHint")
        assertNull(TurnCommand.byCode(end))
    }

    @Test
    fun `extraction maps codes, coordinates, track index and distances`() {
        val track = OsmTrack()
        track.voiceHints = VoiceHintList().apply {
            listField(this).add(hint(cmd = 2, ilon = 13_405_000, ilat = 52_520_000, index = 7, distance = 120.0))
            listField(this).add(hint(cmd = 5, ilon = 13_064_700, ilat = 52_398_900, index = 42, distance = 900.5))
        }

        val instructions = extractTurnInstructions(track)

        assertEquals(2, instructions.size)
        with(instructions[0]) {
            assertEquals(TurnCommand.TURN_LEFT, command)
            assertEquals(13.405, longitude, 1e-9)
            assertEquals(52.520, latitude, 1e-9)
            assertEquals(7, indexInTrack)
            assertEquals(120.0, distanceToNextMeters, 1e-9)
            assertEquals(null, exitNumber)
        }
        with(instructions[1]) {
            assertEquals(TurnCommand.TURN_RIGHT, command)
            assertEquals(42, indexInTrack)
            assertEquals(900.5, distanceToNextMeters, 1e-9)
        }
    }

    @Test
    fun `roundabout exit numbers survive extraction`() {
        val track = OsmTrack()
        track.voiceHints = VoiceHintList().apply {
            listField(this).add(hint(cmd = 13, ilon = 13_400_000, ilat = 52_500_000, index = 3, distance = 0.0, exit = 2))
        }

        val instructions = extractTurnInstructions(track)

        assertEquals(TurnCommand.ROUNDABOUT, instructions.single().command)
        assertEquals(2, instructions.single().exitNumber)
    }

    @Test
    fun `unknown codes are dropped rather than guessed`() {
        val track = OsmTrack()
        track.voiceHints = VoiceHintList().apply {
            listField(this).add(hint(cmd = 100, ilon = 0, ilat = 0, index = 0, distance = 0.0)) // END
        }

        assertTrue(extractTurnInstructions(track).isEmpty())
    }

    private fun hint(cmd: Int, ilon: Int, ilat: Int, index: Int, distance: Double, exit: Int = 0): VoiceHint {
        val hint = VoiceHint()
        field(hint, "cmd").setInt(hint, cmd)
        field(hint, "ilon").setInt(hint, ilon)
        field(hint, "ilat").setInt(hint, ilat)
        field(hint, "indexInTrack").setInt(hint, index)
        field(hint, "distanceToNext").setDouble(hint, distance)
        field(hint, "roundaboutExit").setInt(hint, exit)
        return hint
    }

    private fun listField(list: VoiceHintList): MutableList<VoiceHint> {
        val field = VoiceHintList::class.java.getDeclaredField("list")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return field.get(list) as MutableList<VoiceHint>
    }

    private fun field(target: Any, name: String): Field =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun voiceHintCodes(): Map<String, Int> =
        VoiceHint::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .associate { field ->
                field.isAccessible = true
                field.name to field.getInt(null)
            }

    private val voiceHintNames =
        mapOf(
            "CONTINUE" to "C",
            "TURN_LEFT" to "TL",
            "TURN_SLIGHTLY_LEFT" to "TSLL",
            "TURN_SHARPLY_LEFT" to "TSHL",
            "TURN_RIGHT" to "TR",
            "TURN_SLIGHTLY_RIGHT" to "TSLR",
            "TURN_SHARPLY_RIGHT" to "TSHR",
            "KEEP_LEFT" to "KL",
            "KEEP_RIGHT" to "KR",
            "U_TURN_LEFT" to "TLU",
            "U_TURN_RIGHT" to "TRU",
            "OFF_ROUTE" to "OFFR",
            "ROUNDABOUT" to "RNDB",
            "ROUNDABOUT_LEFT" to "RNLB",
            "U_TURN" to "TU",
            "BEELINE" to "BL",
            "EXIT_LEFT" to "EL",
            "EXIT_RIGHT" to "ER",
        )
}
