package net.maiatoday.tagspotter.core.agent

import com.google.adk.kt.annotations.Param
import com.google.adk.kt.annotations.Tool
import com.google.adk.kt.tools.BaseTool
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.maiatoday.tagspotter.core.database.epochMillis
import net.maiatoday.tagspotter.core.location.GoogleMapsRouteUrlBuilder
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.location.RouteWaypoint
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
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
    private val hybridSpotRepository: HybridSpotRepository,
    private val locationProvider: LocationProvider? = null,
    private val json: Json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }
) {

    private suspend fun resolveCoordinates(latitude: Double?, longitude: Double?): Pair<Double, Double> {
        val lat = latitude ?: 0.0
        val lon = longitude ?: 0.0
        if (lat != 0.0 || lon != 0.0) {
            return lat to lon
        }
        val fallback = runCatching { locationProvider?.getCurrentLocation() }.getOrNull()
        return if (fallback != null && (fallback.latitude != 0.0 || fallback.longitude != 0.0)) {
            fallback.latitude to fallback.longitude
        } else {
            lat to lon
        }
    }

    @Tool(
        name = "getNearbySpots",
        description = "Searches for urban street art, graffiti, murals, and tags near a specific GPS location."
    )
    suspend fun getNearbySpots(
        @Param(description = "Latitude of the center location (optional; omit or pass 0.0 to use current device GPS)") latitude: Double? = null,
        @Param(description = "Longitude of the center location (optional; omit or pass 0.0 to use current device GPS)") longitude: Double? = null,
        @Param(description = "Radius in meters to search within, defaults to 500") radiusMeters: Double? = null
    ): String {
        val (resolvedLat, resolvedLon) = resolveCoordinates(latitude, longitude)
        val effectiveRadiusMeters = radiusMeters ?: 500.0
        val radiusKm = effectiveRadiusMeters / 1000.0
        val spots = hybridSpotRepository.getNearbySpots(resolvedLat, resolvedLon, radiusKm)
        val summaries = spots.map { detail ->
            val primaryArtist = detail.spot.artists.firstOrNull()?.ifBlank { "Unknown Artist" } ?: "Unknown Artist"
            val derivedTitle = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)?.ifBlank { "Untitled Mural" } ?: "Untitled Mural"
            SpotSummaryDto(
                uuid = detail.spot.uuid,
                title = derivedTitle,
                artist = primaryArtist,
                latitude = detail.spot.latitude,
                longitude = detail.spot.longitude,
                category = detail.spot.category,
                tags = detail.spot.tags,
                description = detail.spot.description,
                imageUrl = resolvePrimaryImageUrl(detail),
                isEditable = hybridSpotRepository.canEdit(detail.spot)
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
        val (resolvedLat, resolvedLon) = resolveCoordinates(latitude, longitude)
        val effectiveMaxStops = (maxStops ?: 4).coerceIn(1, 10)
        val effectiveMaxMinutes = (maxMinutes ?: 45).coerceIn(10, 180)
        val spots = hybridSpotRepository.getNearbySpots(resolvedLat, resolvedLon, radiusKm = 3.0)
            .take(effectiveMaxStops)
        val stops = spots.mapIndexed { index, detail ->
            val stopMinutes = ((index + 1) * (effectiveMaxMinutes / spots.size.coerceAtLeast(1))).coerceAtLeast(5)
            val primaryArtist = detail.spot.artists.firstOrNull()?.ifBlank { "Local Artist" } ?: "Local Artist"
            val derivedTitle = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)?.ifBlank { "Mural Stop #${index + 1}" } ?: "Mural Stop #${index + 1}"
            TourStopDto(
                stopOrder = index + 1,
                spotId = detail.spot.uuid,
                title = derivedTitle,
                artist = primaryArtist,
                latitude = detail.spot.latitude,
                longitude = detail.spot.longitude,
                estimatedMinutes = stopMinutes,
                description = detail.spot.description.ifBlank { "Striking street art piece" },
                imageUrl = resolvePrimaryImageUrl(detail)
            )
        }
        val routeStops = stops.map { RouteWaypoint(it.latitude, it.longitude, it.title) }
        val resolvedOrigin = RouteWaypoint(resolvedLat, resolvedLon)
        val googleMapsUrl = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(
            stops = routeStops,
            origin = resolvedOrigin
        )
        val mobileBrowserUrls = GoogleMapsRouteUrlBuilder.buildMobileBrowserSafeWalkingRouteUrls(
            stops = routeStops,
            origin = resolvedOrigin
        )
        return json.encodeToString(
            TourPlanDto(
                tourTitle = "Urban Street Art Discovery",
                estimatedDurationMinutes = effectiveMaxMinutes,
                totalDistanceMeters = (stops.size * 350).coerceAtLeast(400),
                stops = stops,
                googleMapsUrl = googleMapsUrl,
                mobileBrowserUrls = mobileBrowserUrls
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
        val cleanedIds = spotIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val effectiveTitle = tourTitle?.trim()?.takeIf { it.isNotEmpty() } ?: "Curated Street Art Walking Tour"
        if (cleanedIds.isEmpty()) {
            return json.encodeToString(
                GoogleMapsRouteResultDto(
                    success = false,
                    tourTitle = effectiveTitle,
                    errorReason = "Provide at least one spot UUID to build a walking route."
                )
            )
        }

        val allSpots = hybridSpotRepository.getAllSpots()
        val spotsByUuid = allSpots.associateBy { it.spot.uuid }
        val spotsById = allSpots.associateBy { it.spot.id.toString() }

        val resolvedStops = mutableListOf<GoogleMapsRouteStopDto>()
        val missingIds = mutableListOf<String>()
        for (id in cleanedIds) {
            val detail = spotsByUuid[id] ?: spotsById[id]
            if (detail == null) {
                missingIds.add(id)
                continue
            }
            if (!GoogleMapsRouteUrlBuilder.isValidCoordinate(detail.spot.latitude, detail.spot.longitude)) {
                missingIds.add(id)
                continue
            }
            val derivedTitle = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
                ?.ifBlank { "Mural Stop #${resolvedStops.size + 1}" }
                ?: "Mural Stop #${resolvedStops.size + 1}"
            resolvedStops.add(
                GoogleMapsRouteStopDto(
                    stopOrder = resolvedStops.size + 1,
                    spotId = detail.spot.uuid,
                    title = derivedTitle,
                    latitude = detail.spot.latitude,
                    longitude = detail.spot.longitude
                )
            )
        }

        val origin = if (originLatitude != null && originLongitude != null &&
            GoogleMapsRouteUrlBuilder.isValidCoordinate(originLatitude, originLongitude)
        ) {
            RouteWaypoint(originLatitude, originLongitude)
        } else {
            null
        }

        val routeWaypoints = resolvedStops.map { RouteWaypoint(it.latitude, it.longitude, it.title) }
        val routeUrls = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrls(
            stops = routeWaypoints,
            origin = origin
        )
        val mobileBrowserUrls = GoogleMapsRouteUrlBuilder.buildMobileBrowserSafeWalkingRouteUrls(
            stops = routeWaypoints,
            origin = origin
        )
        val isSplitRoute = routeUrls.size > 1

        return if (routeUrls.isNotEmpty()) {
            json.encodeToString(
                GoogleMapsRouteResultDto(
                    success = true,
                    googleMapsUrl = if (isSplitRoute) null else routeUrls.single(),
                    googleMapsUrls = routeUrls,
                    mobileBrowserUrls = mobileBrowserUrls,
                    isSplitRoute = isSplitRoute,
                    tourTitle = effectiveTitle,
                    stopCount = resolvedStops.size,
                    stops = resolvedStops,
                    missingSpotIds = missingIds
                )
            )
        } else {
            json.encodeToString(
                GoogleMapsRouteResultDto(
                    success = false,
                    tourTitle = effectiveTitle,
                    missingSpotIds = missingIds,
                    errorReason = "None of the requested spots were found with valid GPS coordinates."
                )
            )
        }
    }

    @Tool(
        name = "getArtistBio",
        description = "Retrieves background, artistic style, active years, and cataloged artworks for a specific street artist."
    )
    suspend fun getArtistBio(
        @Param(description = "Name of the artist or graffiti crew") artistName: String
    ): String {
        val query = artistName.trim()
        val allSpots = if (query.isNotEmpty()) hybridSpotRepository.getAllSpots() else emptyList()
        val artistSpots = matchSpotsForArtist(allSpots, query)

        val tags = artistSpots.flatMap { it.spot.tags }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

        val artworks = artistSpots
            .distinctBy { it.spot.uuid }
            .take(MAX_ARTIST_ARTWORKS)
            .map { detail ->
                val derivedTitle = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
                    ?.ifBlank { "Untitled Mural" } ?: "Untitled Mural"
                ArtistArtworkDto(
                    spotId = detail.spot.uuid,
                    title = derivedTitle,
                    imageUrl = resolvePrimaryImageUrl(detail),
                    latitude = detail.spot.latitude,
                    longitude = detail.spot.longitude
                )
            }

        val activeYears = deriveActiveYears(artistSpots)
        val summary = if (artistSpots.isNotEmpty()) {
            val stylePhrase = if (tags.isNotEmpty()) {
                ", known for styles including ${tags.take(3).joinToString(", ")}"
            } else ""
            val yearsPhrase = if (activeYears != null) " (active $activeYears)" else ""
            "$query$yearsPhrase is an urban artist with ${artistSpots.size} cataloged piece(s)$stylePhrase."
        } else {
            "No cataloged spots found for $query in the local or public database yet."
        }

        val bio = ArtistBioDto(
            artistName = query.ifEmpty { artistName },
            knownStyles = tags,
            muralCount = artistSpots.size,
            activeYears = activeYears,
            artworks = artworks,
            bioSummary = summary
        )
        return json.encodeToString(bio)
    }

    private fun matchSpotsForArtist(
        allSpots: List<SpotDetails>,
        query: String
    ): List<SpotDetails> {
        if (query.isBlank()) return emptyList()

        // 1. Exact case-insensitive match first.
        val exactMatches = allSpots.filter { detail ->
            detail.spot.artists.any { it.trim().equals(query, ignoreCase = true) }
        }
        if (exactMatches.isNotEmpty()) return exactMatches

        // 2. Word-boundary match so short names like "Blu" don't false-match "Blue Sky".
        val boundaryRegex = Regex("(?:^|\\W)${Regex.escape(query)}(?:$|\\W)", RegexOption.IGNORE_CASE)
        val boundaryMatches = allSpots.filter { detail ->
            detail.spot.artists.any { boundaryRegex.containsMatchIn(it.trim()) }
        }
        if (boundaryMatches.isNotEmpty()) return boundaryMatches

        // 3. Substring fallback only for longer queries to avoid short-name collisions.
        if (query.length >= 4) {
            return allSpots.filter { detail ->
                detail.spot.artists.any { it.contains(query, ignoreCase = true) }
            }
        }
        return emptyList()
    }

    private fun deriveActiveYears(
        spots: List<SpotDetails>
    ): String? {
        if (spots.isEmpty()) return null
        val years = spots.flatMap { detail ->
            val fromArtworkDate = YEAR_REGEX.findAll(detail.spot.artworkDate)
                .mapNotNull { it.value.toIntOrNull() }
                .toList()
            if (fromArtworkDate.isNotEmpty()) {
                fromArtworkDate
            } else {
                epochMillisToUtcYear(detail.spot.createdAt)?.let(::listOf) ?: emptyList()
            }
        }
        if (years.isEmpty()) return null
        val minYear = years.min()
        val maxYear = years.max()
        return if (minYear == maxYear) "$minYear" else "$minYear-$maxYear"
    }

    private fun epochMillisToUtcYear(epochMillis: Long): Int? {
        if (epochMillis < MIN_REALISTIC_EPOCH_MILLIS) return null
        // Howard Hinnant's civil_from_days algorithm (exact UTC Gregorian year, zero deps).
        val days = epochMillis / MILLIS_PER_DAY
        val z = days + 719468L
        val era = (if (z >= 0) z else z - 146096L) / 146097L
        val doe = z - era * 146097L
        val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val month = mp + (if (mp < 10L) 3L else -9L)
        return (y + if (month <= 2L) 1L else 0L).toInt()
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
        val (lat, lon) = resolveCoordinates(latitude, longitude)
        val candidates = if (lat != 0.0 || lon != 0.0) {
            hybridSpotRepository.getNearbySpots(lat, lon, radiusKm = 1.0)
        } else {
            hybridSpotRepository.getAllSpots()
        }

        val keywords = photoDescription.lowercase().split(Regex("[\\s,;.]+")).filter { it.length > 2 }
        val scored = candidates.map { spot ->
            var score = 0
            val text = "${spot.spot.description} ${spot.spot.artists.joinToString(" ")} ${spot.spot.tags.joinToString(" ")}".lowercase()
            keywords.forEach { kw ->
                if (text.contains(kw)) score += 1
            }
            spot to score
        }.sortedByDescending { it.second }

        val bestCandidate = scored.firstOrNull()
        return if (bestCandidate != null && bestCandidate.second > 0) {
            val bestMatch = bestCandidate.first
            val primaryArtist = bestMatch.spot.artists.firstOrNull()?.ifBlank { "Unknown Artist" } ?: "Unknown Artist"
            val derivedTitle = bestMatch.spot.description.lines().firstOrNull()?.trim()?.take(40)?.ifBlank { "Identified Mural" } ?: "Identified Mural"
            json.encodeToString(
                MuralIdentificationDto(
                    matched = true,
                    spotId = bestMatch.spot.uuid,
                    title = derivedTitle,
                    artist = primaryArtist,
                    confidenceScore = 0.85,
                    description = bestMatch.spot.description,
                    latitude = bestMatch.spot.latitude,
                    longitude = bestMatch.spot.longitude,
                    imageUrl = resolvePrimaryImageUrl(bestMatch),
                    isEditable = hybridSpotRepository.canEdit(bestMatch.spot)
                )
            )
        } else {
            json.encodeToString(
                MuralIdentificationDto(
                    matched = false,
                    confidenceScore = 0.0,
                    description = "No matching mural found for description: $photoDescription"
                )
            )
        }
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
        val (resolvedLat, resolvedLon) = resolveCoordinates(latitude, longitude)
        val normalizedCategory = category.trim().lowercase()
        val mutableTags = (tags ?: emptyList()).map { it.trim() }.toMutableList()

        val finalCategory = if (normalizedCategory in Spot.CATEGORIES) {
            normalizedCategory
        } else {
            if (!mutableTags.any { it.equals(category.trim(), ignoreCase = true) }) {
                mutableTags.add(category.trim())
            }
            "graffiti"
        }

        val fullDescription = if (!description.isNullOrBlank() && description.trim() != title.trim()) {
            "${title.trim()}\n${description.trim()}"
        } else {
            title.trim()
        }

        val spot = Spot(
            latitude = resolvedLat,
            longitude = resolvedLon,
            createdAt = epochMillis(),
            description = fullDescription,
            tags = mutableTags,
            category = finalCategory,
            status = "active",
            artists = if (!artist.isNullOrBlank()) listOf(artist.trim()) else emptyList(),
            isPublic = false
        )

        val imagePath = imageUrl ?: ""
        hybridSpotRepository.saveSpot(
            spot = spot,
            imagePath = imagePath,
            thumbnailPath = imagePath
        )

        return json.encodeToString(
            SavedSpotConfirmationDto(
                uuid = spot.uuid,
                title = title,
                category = finalCategory,
                isSaved = true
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
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedDescription = when {
            cleanTitle != null && cleanDescription != null && cleanDescription != cleanTitle ->
                "$cleanTitle\n$cleanDescription"
            cleanTitle != null -> cleanTitle
            cleanDescription != null -> cleanDescription
            else -> null
        }

        val combinedArtists = buildList {
            artist?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            artists?.forEach { name ->
                name.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }.takeIf { it.isNotEmpty() }

        val result = hybridSpotRepository.updateSpot(
            uuid = spotUuid,
            description = resolvedDescription,
            category = category,
            artists = combinedArtists,
            tags = tags,
            status = status,
            artworkDate = artworkDate,
            latitude = latitude,
            longitude = longitude,
            imagePath = imagePath,
            thumbnailPath = thumbnailPath,
            timestamp = epochMillis()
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
        val result = hybridSpotRepository.addNoteToSpot(
            uuid = spotUuid,
            noteText = noteText,
            timestamp = epochMillis()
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

    private fun resolvePrimaryImageUrl(detail: SpotDetails): String {
        val primaryImage = detail.images.firstOrNull { it.isMain } ?: detail.images.firstOrNull() ?: return ""
        val rawThumb = primaryImage.thumbnailPath.trim()
        val rawImg = primaryImage.imagePath.trim()
        val rawRemote = primaryImage.remoteThumbnailUrl.trim()

        if (rawThumb.isNotEmpty() && !rawThumb.isRemoteOrPlatformUri() && localFileExists(rawThumb)) {
            return rawThumb
        }
        if (rawImg.isNotEmpty() && !rawImg.isRemoteOrPlatformUri() && localFileExists(rawImg)) {
            return rawImg
        }
        if (rawRemote.isRemoteOrDataUrl()) return rawRemote
        if (rawThumb.isRemoteOrDataUrl()) return rawThumb
        if (rawImg.isRemoteOrDataUrl()) return rawImg
        if (rawThumb.isPlatformUri()) return rawThumb
        if (rawImg.isPlatformUri()) return rawImg
        return rawThumb.ifBlank { rawImg.ifBlank { rawRemote } }
    }

    private fun String.isRemoteOrDataUrl(): Boolean =
        startsWith("http://") || startsWith("https://") || startsWith("data:")

    private fun String.isPlatformUri(): Boolean =
        startsWith("content://") || startsWith("android.resource://")

    private fun String.isRemoteOrPlatformUri(): Boolean =
        isRemoteOrDataUrl() || isPlatformUri()

    companion object {
        private const val MAX_ARTIST_ARTWORKS = 8
        private const val MILLIS_PER_DAY = 86_400_000L
        // 2000-01-01T00:00:00Z — avoids deriving "1970" from dummy/unset timestamps.
        private const val MIN_REALISTIC_EPOCH_MILLIS = 946_684_800_000L
        private val YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")
    }
}

expect fun StreetArtTools.toTools(): List<BaseTool>

internal expect fun localFileExists(rawPath: String): Boolean
