package net.maiatoday.tagspotter.core.location

import net.maiatoday.tagspotter.core.model.LocationUtils

data class ResolvedCityCoordinate(
    val cityName: String,
    val latitude: Double,
    val longitude: Double
)

object CityCoordinateResolver {
    const val DEFAULT_CITY: String = LocationUtils.DEFAULT_CITY

    val CITIES: Map<String, Pair<Double, Double>>
        get() = LocationUtils.CITIES

    /**
     * Resolves a configured `SettingsRepository.homeCity` value (named city or `"Custom:lat,lon"`)
     * into `(latitude, longitude)` coordinates, defaulting to [DEFAULT_CITY] (Berlin) when
     * unrecognized or invalid.
     */
    fun resolveCoordinates(homeCityName: String): Pair<Double, Double> {
        return LocationUtils.resolveCityCoordinates(homeCityName.trim())
    }

    /**
     * Resolves a configured `SettingsRepository.homeCity` value into coordinates along with the
     * canonical resolved city label (e.g., `"Berlin"`, `"Tokyo"`, or `"Custom:lat,lon"`),
     * falling back to [DEFAULT_CITY] when unrecognized or invalid.
     */
    fun resolve(homeCityName: String): ResolvedCityCoordinate {
        val trimmed = homeCityName.trim()
        if (trimmed.startsWith("Custom:")) {
            val coords = trimmed.removePrefix("Custom:").trim().split(",")
            if (coords.size == 2) {
                val lat = coords[0].trim().toDoubleOrNull()
                val lng = coords[1].trim().toDoubleOrNull()
                if (lat != null && lng != null &&
                    lat.isFinite() && lng.isFinite() &&
                    lat in -90.0..90.0 && lng in -180.0..180.0
                ) {
                    return ResolvedCityCoordinate(
                        cityName = trimmed,
                        latitude = lat,
                        longitude = lng
                    )
                }
            }
        }
        val named = CITIES[trimmed]
        if (named != null) {
            return ResolvedCityCoordinate(
                cityName = trimmed,
                latitude = named.first,
                longitude = named.second
            )
        }
        val fallback = CITIES.getValue(DEFAULT_CITY)
        return ResolvedCityCoordinate(
            cityName = DEFAULT_CITY,
            latitude = fallback.first,
            longitude = fallback.second
        )
    }
}
