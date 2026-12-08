package net.maiatoday.tagspotter.wear.appfunctions

import androidx.appfunctions.AppFunctionSerializable
import net.maiatoday.tagspotter.core.model.SpotDetails

/**
 * Compact summary of a nearby street art spot optimized for Wear OS watch responses.
 *
 * @property spotId Numeric identifier of the spot used with `openSpotOnPhone`.
 * @property spotUuid Stable UUID identifying the spot across devices.
 * @property description Short description or title of the street art spot.
 * @property category Artwork category such as graffiti, sculpture, or architecture.
 * @property artists Artists credited for this artwork, if known.
 * @property tags Descriptive tags associated with the spot.
 * @property latitude Latitude of the spot in decimal degrees.
 * @property longitude Longitude of the spot in decimal degrees.
 * @property isStarred Whether the user has starred this spot.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class WearSpotSummary(
    val spotId: Long,
    val spotUuid: String,
    val description: String,
    val category: String,
    val artists: List<String>,
    val tags: List<String>,
    val latitude: Double,
    val longitude: Double,
    val isStarred: Boolean,
)

/**
 * Result of querying nearby street art spots on Wear OS.
 *
 * @property spots Nearby street art spots available on the watch.
 * @property fromCache True when results were served from the watch's local cache instead of a live phone query.
 * @property isStale True when the cached spots are older than the freshness window and the paired phone could not be reached.
 * @property updatedAtEpochMillis Epoch timestamp in milliseconds when the spot list was last updated from the phone, or 0 if unknown.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class WearNearbySpotsResult(
    val spots: List<WearSpotSummary>,
    val fromCache: Boolean,
    val isStale: Boolean,
    val updatedAtEpochMillis: Long,
)

/**
 * Result of requesting the paired phone to open a specific street art spot in TagSpotter.
 *
 * @property spotId Numeric identifier of the spot requested to open on the phone.
 * @property opened True when the open request was delivered to a connected phone node.
 * @property message Human-readable confirmation message for the watch assistant.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class WearOpenOnPhoneResult(
    val spotId: Long,
    val opened: Boolean,
    val message: String,
)

internal fun SpotDetails.toWearSpotSummary(): WearSpotSummary = WearSpotSummary(
    spotId = spot.id,
    spotUuid = spot.uuid,
    description = spot.description,
    category = spot.category,
    artists = spot.artists,
    tags = spot.tags,
    latitude = spot.latitude,
    longitude = spot.longitude,
    isStarred = spot.isStarred,
)
