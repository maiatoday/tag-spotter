package net.maiatoday.tagspotter.core.sync

import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.settings.SecureStorage
import net.maiatoday.tagspotter.core.settings.SettingsRepository

actual fun getJvmAuthService(secureStorage: SecureStorage): AuthService? {
    return if (JvmFirebaseConfig.hasCredentials()) {
        val client = JvmFirebaseClient(secureStorage)
        JvmAuthService(client, secureStorage)
    } else {
        null
    }
}

actual fun getJvmSyncManager(
    repository: SpotRepository,
    secureStorage: SecureStorage,
    settingsRepository: SettingsRepository?
): SyncManager? {
    return if (JvmFirebaseConfig.hasCredentials()) {
        val client = JvmFirebaseClient(secureStorage)
        JvmSyncManager(repository, client, settingsRepository = settingsRepository)
    } else {
        null
    }
}
