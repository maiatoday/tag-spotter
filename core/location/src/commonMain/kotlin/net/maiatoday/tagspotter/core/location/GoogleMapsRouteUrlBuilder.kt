package net.maiatoday.tagspotter.core.location

import net.maiatoday.tagspotter.core.model.SpotDetails

data class RouteWaypoint(
    val latitude: Double,
    val longitude: Double,
    val title: String? = null
)

/**
 * Builds cross-platform Google Maps Directions URLs for walking tours.
 *
 * Uses `%7C` to separate intermediate waypoints so URLs are safe for strict URI parsers
 * (such as `java.net.URI` on Desktop JVM) as well as Android, iOS, and Web browsers.
 */
object GoogleMapsRouteUrlBuilder {

    const val BASE_DIRECTIONS_URL = "https://www.google.com/maps/dir/?api=1"
    const val MAX_INTERMEDIATE_WAYPOINTS = 9

    fun isValidCoordinate(latitude: Double, longitude: Double): Boolean {
        return latitude.isFinite() &&
            longitude.isFinite() &&
            (latitude != 0.0 || longitude != 0.0) &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0
    }

    fun isAllowedGoogleMapsUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://www.google.com/maps/") ||
            trimmed.startsWith("https://maps.google.com/")
    }

    fun buildWalkingRouteUrl(
        stops: List<RouteWaypoint>,
        origin: RouteWaypoint? = null
    ): String? {
        val validStops = stops.filter { isValidCoordinate(it.latitude, it.longitude) }
        if (validStops.isEmpty()) return null

        val destination = validStops.last()
        val intermediateWaypoints = validStops.dropLast(1).take(MAX_INTERMEDIATE_WAYPOINTS)

        return buildString {
            append(BASE_DIRECTIONS_URL)
            if (origin != null && isValidCoordinate(origin.latitude, origin.longitude)) {
                append("&origin=")
                append(origin.latitude)
                append(',')
                append(origin.longitude)
            }
            append("&destination=")
            append(destination.latitude)
            append(',')
            append(destination.longitude)
            if (intermediateWaypoints.isNotEmpty()) {
                append("&waypoints=")
                append(
                    intermediateWaypoints.joinToString("%7C") { wp ->
                        "${wp.latitude},${wp.longitude}"
                    }
                )
            }
            append("&travelmode=walking")
        }
    }

    fun buildWalkingRouteUrlFromSpots(
        spots: List<SpotDetails>,
        origin: RouteWaypoint? = null
    ): String? {
        val waypoints = spots.map { detail ->
            RouteWaypoint(
                latitude = detail.spot.latitude,
                longitude = detail.spot.longitude,
                title = detail.spot.description.lines().firstOrNull()?.trim()
            )
        }
        return buildWalkingRouteUrl(waypoints, origin)
    }
}
