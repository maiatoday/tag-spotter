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
    fun buildMobileBrowserSafeWalkingRouteUrls_splitsIntoContinuousLegsOfMaxThreeWaypoints() {
        val stops = (1..6).map { i ->
            RouteWaypoint(52.5 + i * 0.001, 13.4 + i * 0.001, "Stop $i")
        }
        val urls = GoogleMapsRouteUrlBuilder.buildMobileBrowserSafeWalkingRouteUrls(
            stops = stops,
            origin = RouteWaypoint(52.5, 13.4, "Start")
        )
        assertEquals(2, urls.size)
        // Leg 1: origin=52.5,13.4, waypoints=Stop 1..3 (3 intermediate), destination=Stop 4
        assertTrue(urls[0].contains("&origin=52.5,13.4"))
        assertTrue(urls[0].contains("&destination=52.504,13.404"))
        val leg1Waypoints = urls[0].substringAfter("&waypoints=").substringBefore("&travelmode=").split("%7C")
        assertEquals(GoogleMapsRouteUrlBuilder.MAX_MOBILE_WEB_INTERMEDIATE_WAYPOINTS, leg1Waypoints.size)
        // Leg 2: origin=Stop 4 (continuous), waypoint=Stop 5, destination=Stop 6
        assertTrue(urls[1].contains("&origin=52.504,13.404"))
        assertTrue(urls[1].contains("&waypoints=52.505,13.405"))
        assertTrue(urls[1].contains("&destination=52.506,13.406"))
    }

    @Test
    fun buildWalkingRouteUrls_splitsRoutesExceedingTenStops() {
        val stops = (1..12).map { i ->
            RouteWaypoint(52.5 + i * 0.001, 13.4 + i * 0.001, "Stop $i")
        }
        val urls = GoogleMapsRouteUrlBuilder.buildWalkingRouteUrls(stops)
        assertEquals(2, urls.size)
        assertTrue(urls[0].contains("&destination=52.51,13.41"))
        assertTrue(urls[1].contains("&origin=52.51,13.41"))
        assertTrue(urls[1].contains("&destination=52.512,13.412"))
    }

    @Test
    fun isAllowedGoogleMapsUrl_validatesHostPrefix() {
        assertTrue(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("https://www.google.com/maps/dir/?api=1&destination=1,2"))
        assertTrue(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("https://maps.google.com/?q=1,2"))
        assertFalse(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("https://evil.example.com/maps"))
        assertFalse(GoogleMapsRouteUrlBuilder.isAllowedGoogleMapsUrl("javascript:alert(1)"))
    }
}
