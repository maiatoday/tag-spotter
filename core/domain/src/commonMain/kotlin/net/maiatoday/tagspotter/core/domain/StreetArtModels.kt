package net.maiatoday.tagspotter.core.domain

import net.maiatoday.tagspotter.core.location.GoogleMapsRouteUrlBuilder

data class SpotSummary(
    val uuid: String,
    val title: String,
    val artist: String,
    val latitude: Double,
    val longitude: Double,
    val category: String,
    val tags: List<String>,
    val description: String,
    val imageUrl: String = "",
    val publicImageUrl: String? = null,
    val isEditable: Boolean = false,
    val isPublic: Boolean = false
)

data class NearbySpotsResult(
    val spots: List<SpotSummary>,
    val usedFallbackCity: String? = null
)

data class TourStop(
    val stopOrder: Int,
    val spotId: String,
    val title: String,
    val artist: String,
    val latitude: Double,
    val longitude: Double,
    val estimatedMinutes: Int,
    val description: String,
    val imageUrl: String = "",
    val publicImageUrl: String? = null
)

data class TourPlan(
    val tourTitle: String,
    val estimatedDurationMinutes: Int,
    val totalDistanceMeters: Int,
    val stops: List<TourStop>,
    val googleMapsUrl: String? = null,
    val mobileBrowserUrls: List<String> = emptyList(),
    val usedFallbackCity: String? = null
)

data class WalkingRouteStop(
    val stopOrder: Int,
    val spotId: String,
    val title: String,
    val latitude: Double,
    val longitude: Double
)

data class WalkingRouteResult(
    val success: Boolean,
    val googleMapsUrl: String? = null,
    val googleMapsUrls: List<String> = emptyList(),
    val mobileBrowserUrls: List<String> = emptyList(),
    val isSplitRoute: Boolean = false,
    val maxStopsPerLink: Int = GoogleMapsRouteUrlBuilder.MAX_STOPS,
    val maxMobileBrowserStopsPerLink: Int = GoogleMapsRouteUrlBuilder.MAX_MOBILE_WEB_STOPS,
    val tourTitle: String = "Walking Tour",
    val stopCount: Int = 0,
    val stops: List<WalkingRouteStop> = emptyList(),
    val missingSpotIds: List<String> = emptyList(),
    val errorReason: String? = null
)

data class ArtistArtwork(
    val spotId: String,
    val title: String,
    val imageUrl: String = "",
    val publicImageUrl: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0
)

data class ArtistBio(
    val artistName: String,
    val knownStyles: List<String>,
    val muralCount: Int,
    val activeYears: String? = null,
    val artworks: List<ArtistArtwork> = emptyList(),
    val bioSummary: String
)

data class MuralIdentification(
    val matched: Boolean,
    val spotId: String = "",
    val title: String = "",
    val artist: String = "",
    val confidenceScore: Double = 0.0,
    val description: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val imageUrl: String = "",
    val publicImageUrl: String? = null,
    val isEditable: Boolean = false
)

data class SavedSpotConfirmation(
    val uuid: String,
    val title: String,
    val category: String,
    val isSaved: Boolean = true
)
