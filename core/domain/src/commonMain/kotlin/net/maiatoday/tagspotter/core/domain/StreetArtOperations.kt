package net.maiatoday.tagspotter.core.domain

import kotlinx.coroutines.flow.first
import net.maiatoday.tagspotter.core.database.epochMillis
import net.maiatoday.tagspotter.core.location.CityCoordinateResolver
import net.maiatoday.tagspotter.core.location.GoogleMapsRouteUrlBuilder
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.location.RouteWaypoint
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository
import net.maiatoday.tagspotter.core.sync.SpotMutationResult

class StreetArtOperations(
    private val hybridSpotRepository: HybridSpotRepository,
    private val locationProvider: LocationProvider? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val localFileExists: (String) -> Boolean = { false }
) {
    /**
     * Currently signed-in user UID from the underlying repository, or null if signed out.
     */
    val activeUid: String?
        get() = hybridSpotRepository.activeUid

    private data class ResolvedOrigin(
        val latitude: Double,
        val longitude: Double,
        val usedFallbackCity: String?
    )

    private suspend fun resolveCoordinates(
        latitude: Double?,
        longitude: Double?,
        fallbackToHomeCity: Boolean
    ): ResolvedOrigin {
        val lat = latitude ?: 0.0
        val lon = longitude ?: 0.0
        if (lat != 0.0 || lon != 0.0) {
            return ResolvedOrigin(lat, lon, usedFallbackCity = null)
        }

        val current = runCatching { locationProvider?.getCurrentLocation() }.getOrNull()
        if (current != null && (current.latitude != 0.0 || current.longitude != 0.0)) {
            val fallbackCity = if (fallbackToHomeCity && current.isFallback) {
                val configured = runCatching { settingsRepository?.homeCity?.first() }.getOrNull().orEmpty()
                CityCoordinateResolver.resolve(configured).cityName
            } else {
                null
            }
            return ResolvedOrigin(current.latitude, current.longitude, usedFallbackCity = fallbackCity)
        }

        if (fallbackToHomeCity) {
            val configured = runCatching { settingsRepository?.homeCity?.first() }.getOrNull().orEmpty()
            val resolved = CityCoordinateResolver.resolve(configured)
            return ResolvedOrigin(
                latitude = resolved.latitude,
                longitude = resolved.longitude,
                usedFallbackCity = resolved.cityName
            )
        }

        return ResolvedOrigin(lat, lon, usedFallbackCity = null)
    }

    private fun List<SpotDetails>.filterVisibility(includePrivateSpots: Boolean): List<SpotDetails> {
        return if (includePrivateSpots) this else filter { it.spot.isPublic }
    }

    suspend fun getNearbySpots(
        latitude: Double? = null,
        longitude: Double? = null,
        radiusMeters: Double? = null,
        includePrivateSpots: Boolean = true,
        fallbackToHomeCity: Boolean = false
    ): NearbySpotsResult {
        val origin = resolveCoordinates(latitude, longitude, fallbackToHomeCity)
        val effectiveRadiusMeters = radiusMeters ?: 500.0
        val radiusKm = effectiveRadiusMeters / 1000.0
        val spots = hybridSpotRepository.getNearbySpots(origin.latitude, origin.longitude, radiusKm)
            .filterVisibility(includePrivateSpots)

        return NearbySpotsResult(
            spots = spots.map { toSpotSummary(it) },
            usedFallbackCity = origin.usedFallbackCity
        )
    }

    suspend fun generateWalkingTour(
        latitude: Double? = null,
        longitude: Double? = null,
        maxStops: Int? = null,
        maxMinutes: Int? = null,
        includePrivateSpots: Boolean = true,
        fallbackToHomeCity: Boolean = false
    ): TourPlan {
        val origin = resolveCoordinates(latitude, longitude, fallbackToHomeCity)
        val effectiveMaxStops = (maxStops ?: 4).coerceIn(1, 10)
        val effectiveMaxMinutes = (maxMinutes ?: 45).coerceIn(10, 180)
        val spots = hybridSpotRepository.getNearbySpots(origin.latitude, origin.longitude, radiusKm = 3.0)
            .filterVisibility(includePrivateSpots)
            .take(effectiveMaxStops)

        val stops = spots.mapIndexed { index, detail ->
            val stopMinutes = ((index + 1) * (effectiveMaxMinutes / spots.size.coerceAtLeast(1))).coerceAtLeast(5)
            val primaryArtist = detail.spot.artists.firstOrNull()?.ifBlank { "Local Artist" } ?: "Local Artist"
            val derivedTitle = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
                ?.ifBlank { "Mural Stop #${index + 1}" }
                ?: "Mural Stop #${index + 1}"
            TourStop(
                stopOrder = index + 1,
                spotId = detail.spot.uuid,
                title = derivedTitle,
                artist = primaryArtist,
                latitude = detail.spot.latitude,
                longitude = detail.spot.longitude,
                estimatedMinutes = stopMinutes,
                description = detail.spot.description.ifBlank { "Striking street art piece" },
                imageUrl = resolvePrimaryImageUrl(detail),
                publicImageUrl = resolvePublicImageUrl(detail)
            )
        }

        val routeStops = stops.map { RouteWaypoint(it.latitude, it.longitude, it.title) }
        val resolvedOrigin = RouteWaypoint(origin.latitude, origin.longitude)
        val googleMapsUrl = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(
            stops = routeStops,
            origin = resolvedOrigin
        )
        val mobileBrowserUrls = GoogleMapsRouteUrlBuilder.buildMobileBrowserSafeWalkingRouteUrls(
            stops = routeStops,
            origin = resolvedOrigin
        )

        return TourPlan(
            tourTitle = "Urban Street Art Discovery",
            estimatedDurationMinutes = effectiveMaxMinutes,
            totalDistanceMeters = (stops.size * 350).coerceAtLeast(400),
            stops = stops,
            googleMapsUrl = googleMapsUrl,
            mobileBrowserUrls = mobileBrowserUrls,
            usedFallbackCity = origin.usedFallbackCity
        )
    }

    suspend fun createGoogleMapsWalkingRoute(
        spotIds: List<String>,
        tourTitle: String? = null,
        originLatitude: Double? = null,
        originLongitude: Double? = null,
        includePrivateSpots: Boolean = true
    ): WalkingRouteResult {
        val cleanedIds = spotIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val effectiveTitle = tourTitle?.trim()?.takeIf { it.isNotEmpty() } ?: "Curated Street Art Walking Tour"
        if (cleanedIds.isEmpty()) {
            return WalkingRouteResult(
                success = false,
                tourTitle = effectiveTitle,
                errorReason = "Provide at least one spot UUID to build a walking route."
            )
        }

        val allSpots = hybridSpotRepository.getAllSpots().filterVisibility(includePrivateSpots)
        val spotsByUuid = allSpots.associateBy { it.spot.uuid }
        val spotsById = allSpots.associateBy { it.spot.id.toString() }

        val resolvedStops = mutableListOf<WalkingRouteStop>()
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
                WalkingRouteStop(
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
            WalkingRouteResult(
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
        } else {
            WalkingRouteResult(
                success = false,
                tourTitle = effectiveTitle,
                missingSpotIds = missingIds,
                errorReason = "None of the requested spots were found with valid GPS coordinates."
            )
        }
    }

    suspend fun getArtistBio(
        artistName: String,
        includePrivateSpots: Boolean = true
    ): ArtistBio {
        val query = artistName.trim()
        val allSpots = if (query.isNotEmpty()) {
            hybridSpotRepository.getAllSpots().filterVisibility(includePrivateSpots)
        } else {
            emptyList()
        }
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
                ArtistArtwork(
                    spotId = detail.spot.uuid,
                    title = derivedTitle,
                    imageUrl = resolvePrimaryImageUrl(detail),
                    publicImageUrl = resolvePublicImageUrl(detail),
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

        return ArtistBio(
            artistName = query.ifEmpty { artistName },
            knownStyles = tags,
            muralCount = artistSpots.size,
            activeYears = activeYears,
            artworks = artworks,
            bioSummary = summary
        )
    }

    suspend fun identifyMuralByPhoto(
        photoDescription: String,
        latitude: Double? = null,
        longitude: Double? = null,
        includePrivateSpots: Boolean = true
    ): MuralIdentification {
        val origin = resolveCoordinates(latitude, longitude, fallbackToHomeCity = false)
        val candidates = if (origin.latitude != 0.0 || origin.longitude != 0.0) {
            hybridSpotRepository.getNearbySpots(origin.latitude, origin.longitude, radiusKm = 1.0)
        } else {
            hybridSpotRepository.getAllSpots()
        }.filterVisibility(includePrivateSpots)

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
            val derivedTitle = bestMatch.spot.description.lines().firstOrNull()?.trim()?.take(40)
                ?.ifBlank { "Identified Mural" } ?: "Identified Mural"
            MuralIdentification(
                matched = true,
                spotId = bestMatch.spot.uuid,
                title = derivedTitle,
                artist = primaryArtist,
                confidenceScore = 0.85,
                description = bestMatch.spot.description,
                latitude = bestMatch.spot.latitude,
                longitude = bestMatch.spot.longitude,
                imageUrl = resolvePrimaryImageUrl(bestMatch),
                publicImageUrl = resolvePublicImageUrl(bestMatch),
                isEditable = hybridSpotRepository.canEdit(bestMatch.spot)
            )
        } else {
            MuralIdentification(
                matched = false,
                confidenceScore = 0.0,
                description = "No matching mural found for description: $photoDescription"
            )
        }
    }

    suspend fun saveNewSpot(
        title: String,
        category: String,
        latitude: Double? = null,
        longitude: Double? = null,
        artist: String? = null,
        description: String? = null,
        tags: List<String>? = null,
        imageUrl: String? = null
    ): SavedSpotConfirmation {
        val origin = resolveCoordinates(latitude, longitude, fallbackToHomeCity = false)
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
            latitude = origin.latitude,
            longitude = origin.longitude,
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

        return SavedSpotConfirmation(
            uuid = spot.uuid,
            title = title,
            category = finalCategory,
            isSaved = true
        )
    }

    suspend fun updateExistingSpot(
        spotUuid: String,
        title: String? = null,
        description: String? = null,
        category: String? = null,
        artist: String? = null,
        artists: List<String>? = null,
        tags: List<String>? = null,
        status: String? = null,
        artworkDate: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        imagePath: String? = null,
        thumbnailPath: String? = null
    ): SpotMutationResult {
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

        return hybridSpotRepository.updateSpot(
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
    }

    suspend fun addNoteToSpot(
        spotUuid: String,
        noteText: String,
        requireSignedInOwner: Boolean = false
    ): SpotMutationResult {
        return hybridSpotRepository.addNoteToSpot(
            uuid = spotUuid,
            noteText = noteText,
            timestamp = epochMillis(),
            requireSignedInOwner = requireSignedInOwner
        )
    }

    suspend fun getSpotByUuid(
        spotUuid: String,
        includePrivateSpots: Boolean = true
    ): SpotSummary? {
        val cleanUuid = spotUuid.trim()
        if (cleanUuid.isEmpty()) return null
        val detail = hybridSpotRepository.getSpotByUuid(cleanUuid) ?: return null
        if (!includePrivateSpots && !detail.spot.isPublic) return null
        return toSpotSummary(detail)
    }

    /**
     * Resolves a remote-only (`http://` or `https://`) image URL suitable for sharing with
     * external callers (such as Android AppFunctions). Local filesystem paths, `file://`,
     * `content://`, `android.resource://`, and `data:` URIs are strictly excluded.
     */
    fun resolvePublicImageUrl(detail: SpotDetails): String? =
        Companion.resolvePublicImageUrl(detail)

    private fun toSpotSummary(detail: SpotDetails): SpotSummary {
        val primaryArtist = detail.spot.artists.firstOrNull()?.ifBlank { "Unknown Artist" } ?: "Unknown Artist"
        val derivedTitle = detail.spot.description.lines().firstOrNull()?.trim()?.take(40)
            ?.ifBlank { "Untitled Mural" } ?: "Untitled Mural"
        return SpotSummary(
            uuid = detail.spot.uuid,
            title = derivedTitle,
            artist = primaryArtist,
            latitude = detail.spot.latitude,
            longitude = detail.spot.longitude,
            category = detail.spot.category,
            tags = detail.spot.tags,
            description = detail.spot.description,
            imageUrl = resolvePrimaryImageUrl(detail),
            publicImageUrl = resolvePublicImageUrl(detail),
            isEditable = hybridSpotRepository.canEdit(detail.spot),
            isPublic = detail.spot.isPublic
        )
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

    companion object {
        private const val MAX_ARTIST_ARTWORKS = 8
        private const val MILLIS_PER_DAY = 86_400_000L
        // 2000-01-01T00:00:00Z — avoids deriving "1970" from dummy/unset timestamps.
        private const val MIN_REALISTIC_EPOCH_MILLIS = 946_684_800_000L
        private val YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")

        /**
         * Returns the primary remote `http://` or `https://` image URL for [detail], or null
         * if only local file paths or non-HTTP URIs are present.
         */
        fun resolvePublicImageUrl(detail: SpotDetails): String? {
            val primaryImage = detail.images.firstOrNull { it.isMain }
                ?: detail.images.firstOrNull()
                ?: return null
            val candidates = listOf(
                primaryImage.remoteThumbnailUrl.trim(),
                primaryImage.thumbnailPath.trim(),
                primaryImage.imagePath.trim()
            )
            return candidates.firstOrNull { it.isHttpUrl() }
        }

        private fun String.isHttpUrl(): Boolean =
            startsWith("https://", ignoreCase = true) || startsWith("http://", ignoreCase = true)

        private fun String.isRemoteOrDataUrl(): Boolean =
            isHttpUrl() || startsWith("data:", ignoreCase = true)

        private fun String.isPlatformUri(): Boolean =
            startsWith("content://", ignoreCase = true) || startsWith("android.resource://", ignoreCase = true)

        private fun String.isRemoteOrPlatformUri(): Boolean =
            isRemoteOrDataUrl() || isPlatformUri()
    }
}
