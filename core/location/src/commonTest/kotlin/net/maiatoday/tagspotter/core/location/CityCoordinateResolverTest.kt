package net.maiatoday.tagspotter.core.location

import kotlin.test.Test
import kotlin.test.assertEquals

class CityCoordinateResolverTest {

    @Test
    fun resolve_returnsNamedCityCoordinatesAndName() {
        val resolved = CityCoordinateResolver.resolve("Tokyo")
        assertEquals("Tokyo", resolved.cityName)
        assertEquals(35.6762, resolved.latitude, 0.0001)
        assertEquals(139.6503, resolved.longitude, 0.0001)
    }

    @Test
    fun resolve_parsesValidCustomCoordinates() {
        val resolved = CityCoordinateResolver.resolve("Custom: 48.1351, 11.5820")
        assertEquals("Custom: 48.1351, 11.5820", resolved.cityName)
        assertEquals(48.1351, resolved.latitude, 0.0001)
        assertEquals(11.5820, resolved.longitude, 0.0001)
    }

    @Test
    fun resolve_fallsBackToBerlinForUnknownOrInvalidInput() {
        val berlin = CityCoordinateResolver.CITIES.getValue(CityCoordinateResolver.DEFAULT_CITY)

        val unknown = CityCoordinateResolver.resolve("Atlantis")
        assertEquals(CityCoordinateResolver.DEFAULT_CITY, unknown.cityName)
        assertEquals(berlin.first, unknown.latitude, 0.0001)
        assertEquals(berlin.second, unknown.longitude, 0.0001)

        val invalidCustom = CityCoordinateResolver.resolve("Custom: 95.0, 200.0")
        assertEquals(CityCoordinateResolver.DEFAULT_CITY, invalidCustom.cityName)
        assertEquals(berlin.first, invalidCustom.latitude, 0.0001)
        assertEquals(berlin.second, invalidCustom.longitude, 0.0001)

        val blank = CityCoordinateResolver.resolve("   ")
        assertEquals(CityCoordinateResolver.DEFAULT_CITY, blank.cityName)
        assertEquals(berlin.first, blank.latitude, 0.0001)
        assertEquals(berlin.second, blank.longitude, 0.0001)
    }

    @Test
    fun resolveCoordinates_matchesResolve() {
        assertEquals(Pair(52.5200, 13.4050), CityCoordinateResolver.resolveCoordinates("Berlin"))
        assertEquals(Pair(48.1351, 11.5820), CityCoordinateResolver.resolveCoordinates("Custom:48.1351,11.5820"))
    }
}
