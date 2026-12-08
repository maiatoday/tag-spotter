package net.maiatoday.tagspotter.feature.appfunctions

import android.app.PendingIntent
import androidx.appfunctions.AppFunctionSerializable

/**
 * Summary of a cataloged street art spot in TagSpotter.
 *
 * @property uuid Unique stable identifier for the street art spot.
 * @property title Short title or headline derived from the spot description.
 * @property artist Primary street artist name, or "Unknown Artist" if unattributed.
 * @property latitude WGS84 latitude of the artwork in degrees.
 * @property longitude WGS84 longitude of the artwork in degrees.
 * @property category Artwork category such as "mural", "graffiti", "stencil", or "pasteup".
 * @property tags Descriptive style or topic tags associated with the artwork.
 * @property description Full description of the street art spot.
 * @property imageUrl Remote HTTPS URL of the artwork's thumbnail or photo, if publicly hosted.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppSpotSummary(
    val uuid: String,
    val title: String,
    val artist: String,
    val latitude: Double,
    val longitude: Double,
    val category: String,
    val tags: List<String>,
    val description: String,
    val imageUrl: String? = null
)

/**
 * Result of searching for nearby street art spots.
 *
 * @property spots Street art spots found near the resolved search location.
 * @property usedFallbackCity Name of the user's configured home city if live GPS coordinates were unavailable and home city fallback was used; null when explicit or live coordinates were used.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class NearbySpotsResult(
    val spots: List<AppSpotSummary>,
    val usedFallbackCity: String? = null
)

/**
 * A single stop along a generated street art walking tour.
 *
 * @property stopOrder 1-based sequence number of this stop in the walking tour.
 * @property spotId Unique UUID of the street art spot.
 * @property title Short title of the mural or artwork at this stop.
 * @property artist Primary street artist name for this stop.
 * @property latitude WGS84 latitude of the stop in degrees.
 * @property longitude WGS84 longitude of the stop in degrees.
 * @property estimatedMinutes Cumulative estimated walking time in minutes to reach this stop.
 * @property description Brief description of the artwork at this stop.
 * @property imageUrl Remote HTTPS URL of the artwork image, if publicly hosted.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppTourStop(
    val stopOrder: Int,
    val spotId: String,
    val title: String,
    val artist: String,
    val latitude: Double,
    val longitude: Double,
    val estimatedMinutes: Int,
    val description: String,
    val imageUrl: String? = null
)

/**
 * A generated street art walking tour plan with ordered stops and Google Maps links.
 *
 * @property tourTitle Human-readable title for the walking tour.
 * @property estimatedDurationMinutes Estimated total duration of the walking tour in minutes.
 * @property totalDistanceMeters Estimated total walking distance in meters.
 * @property stops Ordered list of street art stops on the walking tour.
 * @property googleMapsUrl Google Maps walking directions URL covering the tour stops, if available.
 * @property mobileBrowserUrls Mobile-browser-safe Google Maps URLs split into smaller legs when needed.
 * @property usedFallbackCity Name of the user's configured home city if live GPS coordinates were unavailable and home city fallback was used; null otherwise.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppTourPlan(
    val tourTitle: String,
    val estimatedDurationMinutes: Int,
    val totalDistanceMeters: Int,
    val stops: List<AppTourStop>,
    val googleMapsUrl: String? = null,
    val mobileBrowserUrls: List<String> = emptyList(),
    val usedFallbackCity: String? = null
)

/**
 * A single waypoint stop in a Google Maps walking route.
 *
 * @property stopOrder 1-based order of the stop along the walking route.
 * @property spotId Unique UUID of the street art spot.
 * @property title Short title of the artwork at this waypoint.
 * @property latitude WGS84 latitude of the waypoint in degrees.
 * @property longitude WGS84 longitude of the waypoint in degrees.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppWalkingRouteStop(
    val stopOrder: Int,
    val spotId: String,
    val title: String,
    val latitude: Double,
    val longitude: Double
)

/**
 * A Google Maps walking route built from a specific list of street art spot IDs.
 *
 * @property tourTitle Title for the curated walking route.
 * @property googleMapsUrl Single Google Maps walking directions URL when the route fits in one link; null when split across multiple legs.
 * @property googleMapsUrls Ordered list of Google Maps walking directions URLs covering all stops.
 * @property mobileBrowserUrls Mobile-browser-safe Google Maps URLs split into smaller legs.
 * @property isSplitRoute True when the route had to be split into multiple Google Maps links.
 * @property stopCount Total number of valid resolved stops included in the route.
 * @property stops Ordered list of resolved stops in the walking route.
 * @property missingSpotIds Requested spot IDs that were not found, not accessible, or lacked valid GPS coordinates.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppWalkingRoute(
    val tourTitle: String,
    val googleMapsUrl: String? = null,
    val googleMapsUrls: List<String> = emptyList(),
    val mobileBrowserUrls: List<String> = emptyList(),
    val isSplitRoute: Boolean = false,
    val stopCount: Int,
    val stops: List<AppWalkingRouteStop>,
    val missingSpotIds: List<String> = emptyList()
)

/**
 * Summary of a cataloged artwork created by a street artist.
 *
 * @property spotId Unique UUID of the street art spot.
 * @property title Short title of the artwork.
 * @property imageUrl Remote HTTPS URL of the artwork photo, if publicly hosted.
 * @property latitude WGS84 latitude of the artwork in degrees.
 * @property longitude WGS84 longitude of the artwork in degrees.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppArtistArtwork(
    val spotId: String,
    val title: String,
    val imageUrl: String? = null,
    val latitude: Double,
    val longitude: Double
)

/**
 * Profile and cataloged artwork summary for a street artist in TagSpotter.
 *
 * @property artistName Name of the street artist.
 * @property knownStyles Distinct style and theme tags associated with the artist's spots.
 * @property muralCount Total number of cataloged spots attributed to the artist.
 * @property activeYears Derived active year or year range (for example, "2021-2025"), if known.
 * @property artworks Representative cataloged artworks by the artist.
 * @property bioSummary Concise human-readable summary of the artist's cataloged work.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppArtistBio(
    val artistName: String,
    val knownStyles: List<String>,
    val muralCount: Int,
    val activeYears: String? = null,
    val artworks: List<AppArtistArtwork> = emptyList(),
    val bioSummary: String
)

/**
 * UI handoff result containing a PendingIntent to launch TagSpotter directly to a destination.
 *
 * @property pendingIntent PendingIntent that opens the target screen inside TagSpotter.
 * @property description Human-readable description of the screen that will be opened.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppUiHandoffResult(
    val pendingIntent: PendingIntent,
    val description: String
)

/**
 * Result of appending a timestamped note to a street art spot owned by the signed-in user.
 *
 * @property spotUuid Unique UUID of the street art spot the note was appended to.
 * @property noteId Local identifier of the newly created note.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppAddNoteResult(
    val spotUuid: String,
    val noteId: Long
)
