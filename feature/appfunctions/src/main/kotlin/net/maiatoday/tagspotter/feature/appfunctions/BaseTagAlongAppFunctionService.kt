package net.maiatoday.tagspotter.feature.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionAccessLevel
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import androidx.appfunctions.ExperimentalAppFunctionsApi
import androidx.appfunctions.metadata.AppFunctionMetadata
import kotlinx.coroutines.flow.first
import net.maiatoday.tagspotter.core.domain.ArtistArtwork
import net.maiatoday.tagspotter.core.domain.ArtistBio
import net.maiatoday.tagspotter.core.domain.SpotSummary
import net.maiatoday.tagspotter.core.domain.StreetArtOperations
import net.maiatoday.tagspotter.core.domain.TourPlan
import net.maiatoday.tagspotter.core.domain.TourStop
import net.maiatoday.tagspotter.core.domain.WalkingRouteResult
import net.maiatoday.tagspotter.core.domain.WalkingRouteStop
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.core.sync.SpotMutationResult
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Android AppFunctions service exposing TagSpotter's read-only street art discovery,
 * walking tour planning, artist bio lookup, and UI handoff capabilities to system assistants.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "TagAlongAppFunctionService",
    appFunctionXmlFileName = "tagalong_app_function_service"
)
abstract class BaseTagAlongAppFunctionService : AppFunctionService(), KoinComponent {

    private val streetArtOperations: StreetArtOperations by inject()
    private val settingsRepository: SettingsRepository by inject()
    private val intentFactory: AppFunctionIntentFactory by inject()
    private val authSyncBridge: AppFunctionAuthSyncBridge by inject()

    /**
     * Finds nearby street art spots around the provided coordinates, the device's current GPS
     * location, or the user's configured home city if live GPS is unavailable in the background.
     *
     * @param latitude Optional WGS84 latitude in degrees (-90.0 to 90.0). Omit together with longitude to use current location or home city fallback.
     * @param longitude Optional WGS84 longitude in degrees (-180.0 to 180.0). Omit together with latitude to use current location or home city fallback.
     * @param radiusMeters Optional search radius in meters (must be greater than 0; defaults to 500 meters).
     * @return Nearby street art spots and the fallback home city name if live GPS was unavailable.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getNearbySpots(
        latitude: Double? = null,
        longitude: Double? = null,
        radiusMeters: Double? = null
    ): NearbySpotsResult {
        validateCoordinates(latitude, longitude, label = "location")
        if (radiusMeters != null && (!radiusMeters.isFinite() || radiusMeters <= 0.0)) {
            throw AppFunctionInvalidArgumentException("radiusMeters must be a positive finite number.")
        }

        val includePrivate = settingsRepository.allowAppFunctionsPrivateSpots.first()
        val domainResult = streetArtOperations.getNearbySpots(
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            includePrivateSpots = includePrivate,
            fallbackToHomeCity = true
        )
        return NearbySpotsResult(
            spots = domainResult.spots.map { it.toAppSpotSummary() },
            usedFallbackCity = domainResult.usedFallbackCity
        )
    }

    /**
     * Generates a curated street art walking tour near the provided coordinates, the device's
     * current GPS location, or the user's configured home city if live GPS is unavailable.
     *
     * @param latitude Optional WGS84 starting latitude in degrees (-90.0 to 90.0). Omit together with longitude to use current location or home city fallback.
     * @param longitude Optional WGS84 starting longitude in degrees (-180.0 to 180.0). Omit together with latitude to use current location or home city fallback.
     * @param maxStops Optional maximum number of stops on the tour (must be greater than 0; defaults to 4).
     * @param maxMinutes Optional target duration of the tour in minutes (must be greater than 0; defaults to 45).
     * @return Walking tour plan containing ordered stops, Google Maps links, and fallback city info if used.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun generateWalkingTour(
        latitude: Double? = null,
        longitude: Double? = null,
        maxStops: Int? = null,
        maxMinutes: Int? = null
    ): AppTourPlan {
        validateCoordinates(latitude, longitude, label = "starting location")
        if (maxStops != null && maxStops <= 0) {
            throw AppFunctionInvalidArgumentException("maxStops must be greater than 0.")
        }
        if (maxMinutes != null && maxMinutes <= 0) {
            throw AppFunctionInvalidArgumentException("maxMinutes must be greater than 0.")
        }

        val includePrivate = settingsRepository.allowAppFunctionsPrivateSpots.first()
        val plan = streetArtOperations.generateWalkingTour(
            latitude = latitude,
            longitude = longitude,
            maxStops = maxStops,
            maxMinutes = maxMinutes,
            includePrivateSpots = includePrivate,
            fallbackToHomeCity = true
        )
        return plan.toAppTourPlan()
    }

    /**
     * Builds a Google Maps walking directions route connecting the specified street art spot IDs.
     *
     * @param spotIds Ordered list of street art spot UUIDs to connect in the walking route (must contain at least one non-blank ID).
     * @param tourTitle Optional custom title for the walking route.
     * @param originLatitude Optional starting WGS84 latitude in degrees (-90.0 to 90.0).
     * @param originLongitude Optional starting WGS84 longitude in degrees (-180.0 to 180.0).
     * @return Google Maps walking route URLs and resolved stop waypoints.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun createGoogleMapsWalkingRoute(
        spotIds: List<String>,
        tourTitle: String? = null,
        originLatitude: Double? = null,
        originLongitude: Double? = null
    ): AppWalkingRoute {
        val cleanedIds = spotIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanedIds.isEmpty()) {
            throw AppFunctionInvalidArgumentException("Provide at least one spot UUID to build a walking route.")
        }
        validateCoordinates(originLatitude, originLongitude, label = "origin")

        val includePrivate = settingsRepository.allowAppFunctionsPrivateSpots.first()
        val route = streetArtOperations.createGoogleMapsWalkingRoute(
            spotIds = cleanedIds,
            tourTitle = tourTitle,
            originLatitude = originLatitude,
            originLongitude = originLongitude,
            includePrivateSpots = includePrivate
        )
        if (!route.success) {
            throw AppFunctionElementNotFoundException(
                route.errorReason ?: "None of the requested street art spots were found with valid GPS coordinates."
            )
        }
        return route.toAppWalkingRoute()
    }

    /**
     * Looks up a street artist's cataloged profile, known styles, active years, and representative artworks.
     *
     * @param artistName Name of the street artist to look up (must not be blank).
     * @return Artist profile summary and cataloged artworks.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getArtistBio(artistName: String): AppArtistBio {
        val trimmed = artistName.trim()
        if (trimmed.isEmpty()) {
            throw AppFunctionInvalidArgumentException("artistName must not be blank.")
        }

        val includePrivate = settingsRepository.allowAppFunctionsPrivateSpots.first()
        val bio = streetArtOperations.getArtistBio(
            artistName = trimmed,
            includePrivateSpots = includePrivate
        )
        if (bio.muralCount == 0) {
            throw AppFunctionElementNotFoundException("No cataloged street art spots found for artist '$trimmed'.")
        }
        return bio.toAppArtistBio()
    }

    /**
     * Returns a UI handoff PendingIntent that opens TagSpotter directly to a specific street art spot.
     *
     * @param spotUuid Unique UUID of the street art spot to open (must not be blank).
     * @return UI handoff result with a PendingIntent targeting the spot's detail screen.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openSpotInApp(spotUuid: String): AppUiHandoffResult {
        val trimmedUuid = spotUuid.trim()
        if (trimmedUuid.isEmpty()) {
            throw AppFunctionInvalidArgumentException("spotUuid must not be blank.")
        }

        val includePrivate = settingsRepository.allowAppFunctionsPrivateSpots.first()
        val spot = streetArtOperations.getSpotByUuid(
            spotUuid = trimmedUuid,
            includePrivateSpots = includePrivate
        ) ?: throw AppFunctionElementNotFoundException(
            "No accessible street art spot found for UUID '$trimmedUuid'."
        )

        return AppUiHandoffResult(
            pendingIntent = intentFactory.createOpenSpotIntent(spot.uuid),
            description = "Open '${spot.title}' in TagSpotter"
        )
    }

    /**
     * Returns a UI handoff PendingIntent that opens TagSpotter directly to the TagAlong AI guide tab.
     *
     * @return UI handoff result with a PendingIntent targeting the TagAlong tab.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openTagAlong(): AppUiHandoffResult {
        return AppUiHandoffResult(
            pendingIntent = intentFactory.createOpenTagAlongIntent(),
            description = "Open TagAlong street art guide in TagSpotter"
        )
    }

    /**
     * Appends a timestamped note to an existing street art spot owned by the currently signed-in
     * TagSpotter account, saving it locally and triggering a best-effort background cloud sync.
     *
     * Requires the user to be signed into TagSpotter and to strictly own the target spot.
     *
     * @param spotUuid Unique UUID of the street art spot to annotate (must not be blank).
     * @param noteText Note text to append to the street art spot (must not be blank).
     * @return Confirmation containing the target spot UUID and newly created note ID.
     */
    @OptIn(ExperimentalAppFunctionsApi::class)
    @AppFunctionAccessLevel(
        level = AppFunctionMetadata.ACCESS_LEVEL_SYSTEM,
        isCompatEnforcementEnabled = false
    )
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun addNoteToSpot(
        spotUuid: String,
        noteText: String
    ): AppAddNoteResult {
        val trimmedUuid = spotUuid.trim()
        if (trimmedUuid.isEmpty()) {
            throw AppFunctionInvalidArgumentException("spotUuid must not be blank.")
        }
        val trimmedNote = noteText.trim()
        if (trimmedNote.isEmpty()) {
            throw AppFunctionInvalidArgumentException("noteText must not be blank.")
        }

        val activeUid = authSyncBridge.hydrateActiveUid()?.takeIf { it.isNotBlank() }
        if (activeUid == null || streetArtOperations.activeUid.isNullOrBlank()) {
            throw AppFunctionPermissionRequiredException(
                "Sign in to TagSpotter to add notes to your spots."
            )
        }

        return when (
            val result = streetArtOperations.addNoteToSpot(
                spotUuid = trimmedUuid,
                noteText = trimmedNote,
                requireSignedInOwner = true
            )
        ) {
            is SpotMutationResult.Success -> {
                val noteId = result.noteId
                    ?: throw AppFunctionInvalidArgumentException("Note could not be persisted.")
                runCatching { authSyncBridge.triggerBackgroundSync() }
                AppAddNoteResult(
                    spotUuid = result.spotUuid,
                    noteId = noteId
                )
            }
            SpotMutationResult.NotFound -> throw AppFunctionElementNotFoundException(
                "No street art spot found for UUID '$trimmedUuid'."
            )
            SpotMutationResult.NotOwner -> throw AppFunctionDeniedException(
                "You can only add notes to street art spots owned by your signed-in TagSpotter account."
            )
            is SpotMutationResult.ValidationError -> throw AppFunctionInvalidArgumentException(
                result.message
            )
        }
    }

    private fun validateCoordinates(latitude: Double?, longitude: Double?, label: String) {
        if ((latitude == null) != (longitude == null)) {
            throw AppFunctionInvalidArgumentException(
                "Both latitude and longitude must be provided together for $label, or both omitted."
            )
        }
        if (latitude != null && (!latitude.isFinite() || latitude < -90.0 || latitude > 90.0)) {
            throw AppFunctionInvalidArgumentException(
                "Invalid $label latitude: $latitude. Must be between -90.0 and 90.0."
            )
        }
        if (longitude != null && (!longitude.isFinite() || longitude < -180.0 || longitude > 180.0)) {
            throw AppFunctionInvalidArgumentException(
                "Invalid $label longitude: $longitude. Must be between -180.0 and 180.0."
            )
        }
    }

    private fun SpotSummary.toAppSpotSummary(): AppSpotSummary = AppSpotSummary(
        uuid = uuid,
        title = title,
        artist = artist,
        latitude = latitude,
        longitude = longitude,
        category = category,
        tags = tags,
        description = description,
        imageUrl = sanitizeRemoteHttpsUrl(publicImageUrl)
    )

    private fun TourStop.toAppTourStop(): AppTourStop = AppTourStop(
        stopOrder = stopOrder,
        spotId = spotId,
        title = title,
        artist = artist,
        latitude = latitude,
        longitude = longitude,
        estimatedMinutes = estimatedMinutes,
        description = description,
        imageUrl = sanitizeRemoteHttpsUrl(publicImageUrl)
    )

    private fun TourPlan.toAppTourPlan(): AppTourPlan = AppTourPlan(
        tourTitle = tourTitle,
        estimatedDurationMinutes = estimatedDurationMinutes,
        totalDistanceMeters = totalDistanceMeters,
        stops = stops.map { it.toAppTourStop() },
        googleMapsUrl = googleMapsUrl,
        mobileBrowserUrls = mobileBrowserUrls,
        usedFallbackCity = usedFallbackCity
    )

    private fun WalkingRouteStop.toAppWalkingRouteStop(): AppWalkingRouteStop = AppWalkingRouteStop(
        stopOrder = stopOrder,
        spotId = spotId,
        title = title,
        latitude = latitude,
        longitude = longitude
    )

    private fun WalkingRouteResult.toAppWalkingRoute(): AppWalkingRoute = AppWalkingRoute(
        tourTitle = tourTitle,
        googleMapsUrl = googleMapsUrl,
        googleMapsUrls = googleMapsUrls,
        mobileBrowserUrls = mobileBrowserUrls,
        isSplitRoute = isSplitRoute,
        stopCount = stopCount,
        stops = stops.map { it.toAppWalkingRouteStop() },
        missingSpotIds = missingSpotIds
    )

    private fun ArtistArtwork.toAppArtistArtwork(): AppArtistArtwork = AppArtistArtwork(
        spotId = spotId,
        title = title,
        imageUrl = sanitizeRemoteHttpsUrl(publicImageUrl),
        latitude = latitude,
        longitude = longitude
    )

    private fun ArtistBio.toAppArtistBio(): AppArtistBio = AppArtistBio(
        artistName = artistName,
        knownStyles = knownStyles,
        muralCount = muralCount,
        activeYears = activeYears,
        artworks = artworks.map { it.toAppArtistArtwork() },
        bioSummary = bioSummary
    )

    companion object {
        internal fun sanitizeRemoteHttpsUrl(url: String?): String? {
            val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return trimmed.takeIf { it.startsWith("https://", ignoreCase = true) }
        }
    }
}
