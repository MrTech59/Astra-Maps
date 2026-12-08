package com.astramaps.app.data.routing

import android.content.Context
import android.util.Log
import java.io.File

/**
 * A routing dataset found on disk.
 *
 * Mirrors BRouter's own layout: `.rd5` graph cells plus `lookups.dat` under
 * `segments/`, and `.brf` profiles under `profiles/`. `lookups.dat` lives in
 * the *profiles* directory because `ProfileCache.parseProfile` reads it from
 * the profile's parent — a layout inherited from stock BRouter, not a choice
 * made here.
 *
 * Cells are BRouter's fixed 5°×5° grid (`E10_N50` = 10–15°E, 50–55°N), so one
 * cell covers a whole region; see docs/ARCHITECTURE.md.
 */
data class RoutingData(
    val root: File,
    val segmentsDir: File,
    val profilesDir: File,
) {
    /** Every graph cell in the dataset, sorted by name. */
    val rd5Files: List<File> =
        segmentsDir
            .listFiles { file -> file.isFile && file.name.endsWith(RD5_EXTENSION) }
            ?.sortedBy { it.name }
            .orEmpty()

    /**
     * Resolves a profile by name, with or without the `.brf` suffix.
     *
     * @throws RoutingException when the profile is not installed. The names of
     *   the profiles that *are* installed are in the message, because a
     *   profile/reference mismatch is a pack problem, not a user error.
     */
    fun profileFile(profileName: String): File {
        val name = if (profileName.endsWith(PROFILE_EXTENSION)) profileName else profileName + PROFILE_EXTENSION
        val file = File(profilesDir, name)
        if (!file.isFile) {
            val installed =
                profilesDir
                    .listFiles { f -> f.isFile && f.name.endsWith(PROFILE_EXTENSION) }
                    ?.joinToString { it.nameWithoutExtension }
                    .orEmpty()
            throw RoutingException("routing profile '$profileName' is not installed (found: $installed)")
        }
        return file
    }

    fun isComplete(): Boolean =
        rd5Files.isNotEmpty() &&
            File(profilesDir, LOOKUPS_FILE).isFile &&
            profilesDir.listFiles { file -> file.isFile && file.name.endsWith(PROFILE_EXTENSION) }.orEmpty().isNotEmpty()

    companion object {
        const val DIRECTORY_NAME = "routing"
        const val SEGMENTS_DIR_NAME = "segments"
        const val PROFILES_DIR_NAME = "profiles"
        const val LOOKUPS_FILE = "lookups.dat"
        const val RD5_EXTENSION = ".rd5"
        const val PROFILE_EXTENSION = ".brf"
    }
}

/**
 * Locates routing data before the Phase 6 pack manager exists.
 *
 * Same stand-in pattern as [com.astramaps.app.data.map.PackLocator]: scan the
 * two app-private directories a pack can be placed in, validate the layout,
 * and return the first complete dataset. `filesDir/routing` is where downloads
 * will go; `getExternalFilesDir(null)/routing` exists so a development build
 * can be handed a routing cell with `adb push` — the identical workflow
 * `PackLocator` supports for map archives, and what the CI fixture uses.
 */
class RoutingDataLocator(private val context: Context) {

    /** I/O, so callers use this from a background dispatcher. */
    fun locateBlocking(): RoutingData? = roots().firstOrNull(RoutingData::isComplete)

    private fun roots(): List<RoutingData> = buildList {
        add(File(context.filesDir, RoutingData.DIRECTORY_NAME))
        context.getExternalFilesDir(null)?.let { external ->
            add(File(external, RoutingData.DIRECTORY_NAME))
        }
    }.map { root ->
        RoutingData(
            root = root,
            segmentsDir = File(root, RoutingData.SEGMENTS_DIR_NAME),
            profilesDir = File(root, RoutingData.PROFILES_DIR_NAME),
        )
    }.also { candidates ->
        if (candidates.none(RoutingData::isComplete)) {
            Log.i(TAG, "no complete routing dataset under ${candidates.joinToString { it.root.path }}")
        }
    }

    private companion object {
        const val TAG = "RoutingDataLocator"
    }
}
