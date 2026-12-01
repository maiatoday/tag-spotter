package net.maiatoday.tagspotter.core.sync

import net.maiatoday.tagspotter.core.settings.SettingsRepository
import org.koin.core.module.Module
import org.koin.dsl.module

actual val syncModule: Module = module {
    single<AuthService> { WasmAuthService() }
    single<SyncManager> { WasmSyncManager(get(), getOrNull<SettingsRepository>()) }
    single { HybridSpotRepository(get(), get()) }
}
