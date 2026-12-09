package com.astramaps.app.data.search

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Parses a Photon geocoder response into [SearchResult]s.
 *
 * Deliberately a pure, dependency-free function over the GeoJSON text: Photon's
 * payload is a small, stable shape (`FeatureCollection` whose features carry
 * `geometry.coordinates = [lon, lat]` and `properties` with `name`, `osm_key`,
 * `osm_value`, `osm_id`, `osm_type`), so a hand-rolled parse against
 * `JsonElement` needs no generated models and is directly testable on the JVM.
 *
 * Contract:
 *
 *  * a body that is not JSON, not an object, or has no `features` array throws
 *    [ParseException] — the orchestrator treats that as "source unavailable";
 *  * a `features` array that is present but empty yields an empty list — that
 *    is a *successful* answer (the geocoder simply knew nothing);
 *  * features without a usable name or without a two-element coordinate array
 *    are skipped, because a result that cannot be named or anchored is noise.
 */
object PhotonResponseParser {

    /** The response was not the Photon GeoJSON shape this parser accepts. */
    class ParseException(message: String, cause: Throwable? = null) :
        RuntimeException(message, cause)

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): List<SearchResult> {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (e: NoSuchElementException) {
            throw ParseException("response is not a JSON object", e)
        } catch (e: IllegalArgumentException) {
            throw ParseException("response is not a JSON object", e)
        }

        val features = try {
            root.getValue("features").jsonArray
        } catch (e: NoSuchElementException) {
            throw ParseException("response has no features array", e)
        } catch (e: IllegalArgumentException) {
            throw ParseException("response has no features array", e)
        }

        return features.mapIndexedNotNull { index, element ->
            val feature = runCatching { element.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
            val properties = runCatching { feature.getValue("properties").jsonObject }.getOrNull()
                ?: return@mapIndexedNotNull null

            val name = properties.textOrNull("name")?.takeIf { it.isNotBlank() }
                ?: return@mapIndexedNotNull null

            val coordinates = runCatching {
                feature.getValue("geometry").jsonObject.getValue("coordinates").jsonArray
                    .mapNotNull { it.jsonPrimitive.doubleOrNull }
            }.getOrNull().takeIf { it != null && it.size == 2 }
                ?: return@mapIndexedNotNull null

            val osmId = properties.textOrNull("osm_id")
            val osmType = properties.textOrNull("osm_type")
            val id = if (osmId != null && osmType != null) {
                "photon:$osmType:$osmId"
            } else {
                "photon:$index"
            }

            val key = properties.textOrNull("osm_key")
            val value = properties.textOrNull("osm_value")
            val kind = listOfNotNull(key, value).takeIf { it.isNotEmpty() }?.joinToString(":")
                ?: properties.textOrNull("type")

            SearchResult(
                id = id,
                name = name,
                kind = kind,
                lat = coordinates[1],
                lon = coordinates[0],
                origin = SearchOrigin.PHOTON,
            )
        }
    }

    private fun JsonObject.textOrNull(field: String): String? {
        val primitive = runCatching { getValue(field).jsonPrimitive }.getOrNull() ?: return null
        if (primitive.isString) return primitive.content
        // Photon sends osm_id as a number; a name is always a string, but be
        // tolerant rather than dropping a result over a type surprise.
        val asLong = primitive.longOrNull ?: return null
        return asLong.toString()
    }
}
