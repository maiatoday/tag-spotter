package net.maiatoday.tagspotter.core.sync

import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.settings.SecureStorage
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import org.koin.core.module.Module
import org.koin.dsl.module

expect fun getJvmAuthService(secureStorage: SecureStorage): AuthService?
expect fun getJvmSyncManager(
    repository: SpotRepository,
    secureStorage: SecureStorage,
    settingsRepository: SettingsRepository? = null
): SyncManager?

actual val syncModule: Module = module {
    single<AuthService> {
        val secureStorage = get<SecureStorage>()
        getJvmAuthService(secureStorage) ?: NonWebAuthService()
    }
    single<SyncManager> {
        val repository = get<SpotRepository>()
        val secureStorage = get<SecureStorage>()
        val settingsRepository = getOrNull<SettingsRepository>()
        getJvmSyncManager(repository, secureStorage, settingsRepository)
            ?: NonWebSyncManager(repository, settingsRepository)
    }
    single {
        HybridSpotRepository(
            localRepository = get(),
            syncManager = get()
        )
    }
}
