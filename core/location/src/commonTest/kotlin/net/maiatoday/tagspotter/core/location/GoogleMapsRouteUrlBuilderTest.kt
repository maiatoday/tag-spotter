package net.maiatoday.tagspotter.core.location

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleMapsRouteUrlBuilderTest {

    @Test
    fun buildWalkingRouteUrl_emptyOrInvalidStops_returnsNull() {
        assertNull(GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(emptyList()))
        assertNull(
            GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(
                listOf(RouteWaypoint(0.0, 0.0, "Zero"))
            )
        )
        assertNull(
            GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(
                listOf(RouteWaypoint(Double.NaN, 13.4, "NaN"))
            )
        )
    }

    @Test
    fun buildWalkingRouteUrl_singleStop_setsDestinationWithoutWaypoints() {
        val url = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(
            listOf(RouteWaypoint(52.5251, 13.4021, "Cyber Samurai"))
        )
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=52.5251,13.4021&travelmode=walking",
            url
        )
    }

    @Test
    fun buildWalkingRouteUrl_multipleStops_encodesWaypointsAndUsesLastAsDestination() {
        val url = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(
            stops = listOf(
                RouteWaypoint(52.5251, 13.4021, "Stop 1"),
                RouteWaypoint(52.5210, 13.4090, "Stop 2"),
                RouteWaypoint(52.5170, 13.4150, "Stop 3")
            ),
            origin = RouteWaypoint(52.5200, 13.4050, "Start")
        )
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&origin=52.52,13.405&destination=52.517,13.415&waypoints=52.5251,13.4021%7C52.521,13.409&travelmode=walking",
            url
        )
    }

    @Test
    fun buildWalkingRouteUrl_capsIntermediateWaypointsAtGoogleMapsLimit() {
        val stops = (1..12).map { i ->
            RouteWaypoint(52.5 + i * 0.001, 13.4 + i * 0.001, "Stop $i")
        }
        val url = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrl(stops)!!
        val waypointsSegment = url.substringAfter("&waypoints=").substringBefore("&travelmode=")
        val waypointCount = waypointsSegment.split("%7C").size
        assertEquals(GoogleMapsRouteUrlBuilder.MAX_INTERMEDIATE_WAYPOINTS, waypointCount)
        assertTrue(url.contains("&destination=52.512,13.412"))
    }

    @Test
    fun isAllowedGoogleMapsUrl_validatesHostPrefix() {
        assertTrue(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("https://www.google.com/maps/dir/?api=1&destination=1,2"))
        assertTrue(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("https://maps.google.com/?q=1,2"))
        assertFalse(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("https://evil.example.com/maps"))
        assertFalse(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("javascript:alert(1)"))
    }
}
