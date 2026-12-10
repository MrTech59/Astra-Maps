package com.astramaps.app.data.search

import android.content.Context
import android.content.SharedPreferences

/**
 * Whether — and where — the optional Photon geocoder is used.
 *
 * An interface rather than a concrete class so [SearchService] and the tests
 * can talk to the setting without dragging Android's [SharedPreferences] into
 * the JVM. The production implementation is a plain `SharedPreferences` file:
 * two booleans-and-a-string do not justify a DataStore dependency, and
 * `apply()` is enough because a stale read only costs one search round trip.
 */
interface SearchSettings {

    /** Master switch. `false` — the default — means Photon is never contacted. */
    val photonEnabled: Boolean

    /** The self-hosted instance base URL, e.g. `http://photon.home.lan:2322`. */
    val photonBaseUrl: String

    companion object {
        const val PREFS_NAME = "astra_settings"
        const val KEY_PHOTON_ENABLED = "photon_enabled"
        const val KEY_PHOTON_BASE_URL = "photon_base_url"
    }
}

/** [SearchSettings] backed by the app's `astra_settings` preferences file. */
class SharedPreferencesSearchSettings(private val prefs: SharedPreferences) : SearchSettings {

    override val photonEnabled: Boolean
        get() = prefs.getBoolean(SearchSettings.KEY_PHOTON_ENABLED, false)

    override val photonBaseUrl: String
        get() = prefs.getString(SearchSettings.KEY_PHOTON_BASE_URL, "").orEmpty().trim()

    /** Persists the user's choice. Both fields change together, atomically. */
    fun setPhoton(enabled: Boolean, baseUrl: String) {
        prefs.edit()
            .putBoolean(SearchSettings.KEY_PHOTON_ENABLED, enabled)
            .putString(SearchSettings.KEY_PHOTON_BASE_URL, baseUrl.trim())
            .apply()
    }

    companion object {
        fun from(context: Context): SharedPreferencesSearchSettings =
            SharedPreferencesSearchSettings(
                context.getSharedPreferences(
                    SearchSettings.PREFS_NAME,
                    Context.MODE_PRIVATE,
                ),
            )
    }
}
