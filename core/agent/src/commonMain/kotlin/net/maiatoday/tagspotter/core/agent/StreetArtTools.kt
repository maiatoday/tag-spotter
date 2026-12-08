package net.maiatoday.tagspotter.core.agent

import com.google.adk.kt.annotations.Param
import com.google.adk.kt.annotations.Tool
import com.google.adk.kt.tools.BaseTool
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.maiatoday.tagspotter.core.domain.StreetArtOperations
import net.maiatoday.tagspotter.core.location.GoogleMapsRouteUrlBuilder
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository
import net.maiatoday.tagspotter.core.sync.SpotMutationResult

@Serializable
data class SpotSummaryDto(
    val uuid: String,
    val title: String,
    val artist: String,
    val latitude: Double,
    val longitude: Double,
    val category: String,
    val tags: List<String>,
    val description: String,
    val imageUrl: String = "",
    val isEditable: Boolean = false
)

@Serializable
data class TourStopDto(
    val stopOrder: Int,
    val spotId: String,
    val title: String,
    val artist: String,
    val latitude: Double,
    val longitude: Double,
    val estimatedMinutes: Int,
    val description: String,
    val imageUrl: String = ""
)

@Serializable
data class TourPlanDto(
    val tourTitle: String,
    val estimatedDurationMinutes: Int,
    val totalDistanceMeters: Int,
    val stops: List<TourStopDto>,
    val googleMapsUrl: String? = null,
    val mobileBrowserUrls: List<String> = emptyList()
)

@Serializable
data class GoogleMapsRouteStopDto(
    val stopOrder: Int,
    val spotId: String,
    val title: String,
    val latitude: Double,
    val longitude: Double
)

@Serializable
data class GoogleMapsRouteResultDto(
    val success: Boolean,
    val googleMapsUrl: String? = null,
    val googleMapsUrls: List<String> = emptyList(),
    val mobileBrowserUrls: List<String> = emptyList(),
    val isSplitRoute: Boolean = false,
    val maxStopsPerLink: Int = GoogleMapsRouteUrlBuilder.MAX_STOPS,
    val maxMobileBrowserStopsPerLink: Int = GoogleMapsRouteUrlBuilder.MAX_MOBILE_WEB_STOPS,
    val tourTitle: String = "Walking Tour",
    val stopCount: Int = 0,
    val stops: List<GoogleMapsRouteStopDto> = emptyList(),
    val missingSpotIds: List<String> = emptyList(),
    val errorReason: String? = null
)

@Serializable
data class ArtistArtworkDto(
    val spotId: String,
    val title: String,
    val imageUrl: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0
)

@Serializable
data class ArtistBioDto(
    val artistName: String,
    val knownStyles: List<String>,
    val muralCount: Int,
    val activeYears: String? = null,
    val artworks: List<ArtistArtworkDto> = emptyList(),
    val bioSummary: String
)

@Serializable
data class MuralIdentificationDto(
    val matched: Boolean,
    val spotId: String = "",
    val title: String = "",
    val artist: String = "",
    val confidenceScore: Double = 0.0,
    val description: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val imageUrl: String = "",
    val isEditable: Boolean = false
)

@Serializable
data class SavedSpotConfirmationDto(
    val uuid: String,
    val title: String,
    val category: String,
    val isSaved: Boolean = true
)

@Serializable
data class UpdateSpotResultDto(
    val updated: Boolean,
    val spotUuid: String,
    val updatedFields: List<String> = emptyList(),
    val imageAdded: Boolean = false,
    val errorReason: String? = null
)

@Serializable
data class AddNoteResultDto(
    val added: Boolean,
    val spotUuid: String,
    val noteId: Long? = null,
    val errorReason: String? = null
)

class StreetArtTools(
    private val operations: StreetArtOperations,
    private val json: Json = defaultJson()
) {
    constructor(
        hybridSpotRepository: HybridSpotRepository,
        locationProvider: LocationProvider? = null,
        json: Json = defaultJson()
    ) : this(
        operations = StreetArtOperations(
            hybridSpotRepository = hybridSpotRepository,
            locationProvider = locationProvider,
            localFileExists = ::localFileExists
        ),
        json = json
    )

    @Tool(
        name = "getNearbySpots",
        description = "Searches for urban street art, graffiti, murals, and tags near a specific GPS location."
    )
    suspend fun getNearbySpots(
        @Param(description = "Latitude of the center location (optional; omit or pass 0.0 to use current device GPS)") latitude: Double? = null,
        @Param(description = "Longitude of the center location (optional; omit or pass 0.0 to use current device GPS)") longitude: Double? = null,
        @Param(description = "Radius in meters to search within, defaults to 500") radiusMeters: Double? = null
    ): String {
        val result = operations.getNearbySpots(
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            includePrivateSpots = true,
            fallbackToHomeCity = false
        )
        val summaries = result.spots.map { spot ->
            SpotSummaryDto(
                uuid = spot.uuid,
                title = spot.title,
                artist = spot.artist,
                latitude = spot.latitude,
                longitude = spot.longitude,
                category = spot.category,
                tags = spot.tags,
                description = spot.description,
                imageUrl = spot.imageUrl,
                isEditable = spot.isEditable
            )
        }
        return json.encodeToString(summaries)
    }

    @Tool(
        name = "generateWalkingTour",
        description = "Generates a structured walking tour sequence of street art murals starting from a GPS location."
    )
    suspend fun generateWalkingTour(
        @Param(description = "Starting latitude coordinate (optional; omit or pass 0.0 to use current device GPS)") latitude: Double? = null,
        @Param(description = "Starting longitude coordinate (optional; omit or pass 0.0 to use current device GPS)") longitude: Double? = null,
        @Param(description = "Maximum number of mural stops, default 4") maxStops: Int? = null,
        @Param(description = "Target tour duration in minutes, default 45") maxMinutes: Int? = null
    ): String {
        val tour = operations.generateWalkingTour(
            latitude = latitude,
            longitude = longitude,
            maxStops = maxStops,
            maxMinutes = maxMinutes,
            includePrivateSpots = true,
            fallbackToHomeCity = false
        )
        return json.encodeToString(
            TourPlanDto(
                tourTitle = tour.tourTitle,
                estimatedDurationMinutes = tour.estimatedDurationMinutes,
                totalDistanceMeters = tour.totalDistanceMeters,
                stops = tour.stops.map { stop ->
                    TourStopDto(
                        stopOrder = stop.stopOrder,
                        spotId = stop.spotId,
                        title = stop.title,
                        artist = stop.artist,
                        latitude = stop.latitude,
                        longitude = stop.longitude,
                        estimatedMinutes = stop.estimatedMinutes,
                        description = stop.description,
                        imageUrl = stop.imageUrl
                    )
                },
                googleMapsUrl = tour.googleMapsUrl,
                mobileBrowserUrls = tour.mobileBrowserUrls
            )
        )
    }

    @Tool(
        name = "createGoogleMapsWalkingRoute",
        description = "Builds a Google Maps walking directions URL from an ordered list of street art spot UUIDs so the user can open or share the curated walking tour in Google Maps."
    )
    suspend fun createGoogleMapsWalkingRoute(
        @Param(description = "Ordered list of spot UUIDs to include as stops on the walking tour") spotIds: List<String>,
        @Param(description = "Optional title for the curated walking tour") tourTitle: String? = null,
        @Param(description = "Optional starting latitude (omit to start from the user's current location in Google Maps)") originLatitude: Double? = null,
        @Param(description = "Optional starting longitude (omit to start from the user's current location in Google Maps)") originLongitude: Double? = null
    ): String {
        val route = operations.createGoogleMapsWalkingRoute(
            spotIds = spotIds,
            tourTitle = tourTitle,
            originLatitude = originLatitude,
            originLongitude = originLongitude,
            includePrivateSpots = true
        )
        return json.encodeToString(
            GoogleMapsRouteResultDto(
                success = route.success,
                googleMapsUrl = route.googleMapsUrl,
                googleMapsUrls = route.googleMapsUrls,
                mobileBrowserUrls = route.mobileBrowserUrls,
                isSplitRoute = route.isSplitRoute,
                maxStopsPerLink = route.maxStopsPerLink,
                maxMobileBrowserStopsPerLink = route.maxMobileBrowserStopsPerLink,
                tourTitle = route.tourTitle,
                stopCount = route.stopCount,
                stops = route.stops.map { stop ->
                    GoogleMapsRouteStopDto(
                        stopOrder = stop.stopOrder,
                        spotId = stop.spotId,
                        title = stop.title,
                        latitude = stop.latitude,
                        longitude = stop.longitude
                    )
                },
                missingSpotIds = route.missingSpotIds,
                errorReason = route.errorReason
            )
        )
    }

    @Tool(
        name = "getArtistBio",
        description = "Retrieves background, artistic style, active years, and cataloged artworks for a specific street artist."
    )
    suspend fun getArtistBio(
        @Param(description = "Name of the artist or graffiti crew") artistName: String
    ): String {
        val bio = operations.getArtistBio(
            artistName = artistName,
            includePrivateSpots = true
        )
        return json.encodeToString(
            ArtistBioDto(
                artistName = bio.artistName,
                knownStyles = bio.knownStyles,
                muralCount = bio.muralCount,
                activeYears = bio.activeYears,
                artworks = bio.artworks.map { artwork ->
                    ArtistArtworkDto(
                        spotId = artwork.spotId,
                        title = artwork.title,
                        imageUrl = artwork.imageUrl,
                        latitude = artwork.latitude,
                        longitude = artwork.longitude
                    )
                },
                bioSummary = bio.bioSummary
            )
        )
    }

    @Tool(
        name = "identifyMuralByPhoto",
        description = "Matches and identifies a mural using visual descriptions, style tags, or nearby coordinates."
    )
    suspend fun identifyMuralByPhoto(
        @Param(description = "Visual description, distinctive features, colors, or subjects in the photo") photoDescription: String,
        @Param(description = "Optional latitude coordinate where the photo was taken") latitude: Double? = null,
        @Param(description = "Optional longitude coordinate where the photo was taken") longitude: Double? = null
    ): String {
        val result = operations.identifyMuralByPhoto(
            photoDescription = photoDescription,
            latitude = latitude,
            longitude = longitude,
            includePrivateSpots = true
        )
        return json.encodeToString(
            MuralIdentificationDto(
                matched = result.matched,
                spotId = result.spotId,
                title = result.title,
                artist = result.artist,
                confidenceScore = result.confidenceScore,
                description = result.description,
                latitude = result.latitude,
                longitude = result.longitude,
                imageUrl = result.imageUrl,
                isEditable = result.isEditable
            )
        )
    }

    @Tool(
        name = "saveNewSpot",
        description = "Saves a newly discovered street art mural, sculpture, or graffiti spot to the user's catalog."
    )
    suspend fun saveNewSpot(
        @Param(description = "Title or name of the mural/spot") title: String,
        @Param(description = "Category of the spot (e.g. graffiti, sculpture, nature, architecture, public_place, food)") category: String,
        @Param(description = "Latitude GPS coordinate of the spot (optional; omit or pass 0.0 to use current device GPS)") latitude: Double? = null,
        @Param(description = "Longitude GPS coordinate of the spot (optional; omit or pass 0.0 to use current device GPS)") longitude: Double? = null,
        @Param(description = "Optional artist or crew name") artist: String? = null,
        @Param(description = "Optional detailed description or background notes") description: String? = null,
        @Param(description = "Optional list of style tags or keywords") tags: List<String>? = null,
        @Param(description = "Optional image file path or URL") imageUrl: String? = null
    ): String {
        val saved = operations.saveNewSpot(
            title = title,
            category = category,
            latitude = latitude,
            longitude = longitude,
            artist = artist,
            description = description,
            tags = tags,
            imageUrl = imageUrl
        )
        return json.encodeToString(
            SavedSpotConfirmationDto(
                uuid = saved.uuid,
                title = saved.title,
                category = saved.category,
                isSaved = saved.isSaved
            )
        )
    }

    @Tool(
        name = "updateExistingSpot",
        description = "Updates an existing street art spot's metadata and/or attaches a newly matched photo. Only succeeds if the current user owns the spot."
    )
    suspend fun updateExistingSpot(
        @Param(description = "UUID of the existing spot to update") spotUuid: String,
        @Param(description = "Optional updated title or headline for the spot") title: String? = null,
        @Param(description = "Optional updated description or details for the spot") description: String? = null,
        @Param(description = "Optional updated category (graffiti, sculpture, nature, architecture, public_place, food)") category: String? = null,
        @Param(description = "Optional artist or crew name to add") artist: String? = null,
        @Param(description = "Optional list of artist or crew names to add") artists: List<String>? = null,
        @Param(description = "Optional list of style tags or keywords to add") tags: List<String>? = null,
        @Param(description = "Optional updated status ('active' or 'erased')") status: String? = null,
        @Param(description = "Optional artwork creation date or year (e.g. '2024' or '2024-05')") artworkDate: String? = null,
        @Param(description = "Optional updated latitude GPS coordinate") latitude: Double? = null,
        @Param(description = "Optional updated longitude GPS coordinate") longitude: Double? = null,
        @Param(description = "Optional image file path or URI to attach to the existing spot") imagePath: String? = null,
        @Param(description = "Optional thumbnail file path or URI for the attached photo") thumbnailPath: String? = null
    ): String {
        val result = operations.updateExistingSpot(
            spotUuid = spotUuid,
            title = title,
            description = description,
            category = category,
            artist = artist,
            artists = artists,
            tags = tags,
            status = status,
            artworkDate = artworkDate,
            latitude = latitude,
            longitude = longitude,
            imagePath = imagePath,
            thumbnailPath = thumbnailPath
        )

        val dto = when (result) {
            is SpotMutationResult.Success -> UpdateSpotResultDto(
                updated = true,
                spotUuid = result.spotUuid,
                updatedFields = result.updatedFields,
                imageAdded = result.imageId != null
            )
            SpotMutationResult.NotFound -> UpdateSpotResultDto(
                updated = false,
                spotUuid = spotUuid,
                errorReason = "Spot not found."
            )
            SpotMutationResult.NotOwner -> UpdateSpotResultDto(
                updated = false,
                spotUuid = spotUuid,
                errorReason = "Permission denied: you can only update spots that you own."
            )
            is SpotMutationResult.ValidationError -> UpdateSpotResultDto(
                updated = false,
                spotUuid = spotUuid,
                errorReason = result.message
            )
        }
        return json.encodeToString(dto)
    }

    @Tool(
        name = "addNoteToSpot",
        description = "Adds a timestamped note (such as background info, artist history, or condition updates) to an existing spot owned by the current user."
    )
    suspend fun addNoteToSpot(
        @Param(description = "UUID of the existing spot") spotUuid: String,
        @Param(description = "The note text to append to the spot") noteText: String
    ): String {
        val result = operations.addNoteToSpot(
            spotUuid = spotUuid,
            noteText = noteText,
            requireSignedInOwner = false
        )

        val dto = when (result) {
            is SpotMutationResult.Success -> AddNoteResultDto(
                added = true,
                spotUuid = result.spotUuid,
                noteId = result.noteId
            )
            SpotMutationResult.NotFound -> AddNoteResultDto(
                added = false,
                spotUuid = spotUuid,
                errorReason = "Spot not found."
            )
            SpotMutationResult.NotOwner -> AddNoteResultDto(
                added = false,
                spotUuid = spotUuid,
                errorReason = "Permission denied: you can only add notes to spots that you own."
            )
            is SpotMutationResult.ValidationError -> AddNoteResultDto(
                added = false,
                spotUuid = spotUuid,
                errorReason = result.message
            )
        }
        return json.encodeToString(dto)
    }

    companion object {
        private fun defaultJson(): Json = Json {
            prettyPrint = false
            ignoreUnknownKeys = true
        }
    }
}

expect fun StreetArtTools.toTools(): List<BaseTool>

internal expect fun localFileExists(rawPath: String): Boolean
