package net.maiatoday.tagspotter.core.domain

import org.koin.dsl.module

val domainModule = module {
    single {
        StreetArtOperations(
            hybridSpotRepository = get(),
            locationProvider = getOrNull(),
            settingsRepository = getOrNull()
        )
    }
}
