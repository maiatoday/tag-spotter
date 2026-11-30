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
 *
 * Google Maps URL limits:
 * - Maps app & desktop browsers: up to [MAX_INTERMEDIATE_WAYPOINTS] (9) intermediate waypoints ([MAX_STOPS] = 10 stops per link).
 * - Mobile web browsers: up to [MAX_MOBILE_WEB_INTERMEDIATE_WAYPOINTS] (3) intermediate waypoints ([MAX_MOBILE_WEB_STOPS] = 4 stops per link).
 */
object GoogleMapsRouteUrlBuilder {

    const val BASE_DIRECTIONS_URL = "https://www.google.com/maps/dir/?api=1"
    const val MAX_INTERMEDIATE_WAYPOINTS = 9
    const val MAX_STOPS = MAX_INTERMEDIATE_WAYPOINTS + 1
    const val MAX_MOBILE_WEB_INTERMEDIATE_WAYPOINTS = 3
    const val MAX_MOBILE_WEB_STOPS = MAX_MOBILE_WEB_INTERMEDIATE_WAYPOINTS + 1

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

    /**
     * Splits [stops] into one or more continuous Google Maps walking route URLs respecting
     * [maxIntermediateWaypoints] per link. Each subsequent leg starts from the previous leg's
     * destination so no stops are silently dropped.
     */
    fun buildWalkingRouteUrls(
        stops: List<RouteWaypoint>,
        origin: RouteWaypoint? = null,
        maxIntermediateWaypoints: Int = MAX_INTERMEDIATE_WAYPOINTS
    ): List<String> {
        val validStops = stops.filter { isValidCoordinate(it.latitude, it.longitude) }
        if (validStops.isEmpty()) return emptyList()

        val maxStopsPerLeg = maxIntermediateWaypoints.coerceAtLeast(0) + 1
        val legs = validStops.chunked(maxStopsPerLeg)
        var currentOrigin = origin?.takeIf { isValidCoordinate(it.latitude, it.longitude) }

        return legs.map { legStops ->
            val url = buildSingleLegWalkingRouteUrl(legStops, currentOrigin)
            currentOrigin = legStops.last()
            url
        }
    }

    /**
     * Builds mobile-browser-safe walking route URL(s) capped at [MAX_MOBILE_WEB_INTERMEDIATE_WAYPOINTS]
     * intermediate waypoints per link.
     */
    fun buildMobileBrowserSafeWalkingRouteUrls(
        stops: List<RouteWaypoint>,
        origin: RouteWaypoint? = null
    ): List<String> = buildWalkingRouteUrls(
        stops = stops,
        origin = origin,
        maxIntermediateWaypoints = MAX_MOBILE_WEB_INTERMEDIATE_WAYPOINTS
    )

    fun buildWalkingRouteUrl(
        stops: List<RouteWaypoint>,
        origin: RouteWaypoint? = null,
        maxIntermediateWaypoints: Int = MAX_INTERMEDIATE_WAYPOINTS
    ): String? {
        val validStops = stops.filter { isValidCoordinate(it.latitude, it.longitude) }
        if (validStops.isEmpty()) return null

        val destination = validStops.last()
        val intermediateWaypoints = validStops.dropLast(1).take(maxIntermediateWaypoints.coerceAtLeast(0))
        val validOrigin = origin?.takeIf { isValidCoordinate(it.latitude, it.longitude) }
        return buildSingleLegWalkingRouteUrl(intermediateWaypoints + destination, validOrigin)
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

    private fun buildSingleLegWalkingRouteUrl(
        legStops: List<RouteWaypoint>,
        origin: RouteWaypoint?
    ): String {
        val destination = legStops.last()
        val intermediateWaypoints = legStops.dropLast(1)

        return buildString {
            append(BASE_DIRECTIONS_URL)
            if (origin != null) {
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
}
