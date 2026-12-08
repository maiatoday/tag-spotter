package net.maiatoday.tagspotter.core.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class FakeSettingsRepository(
    initialName: String = "",
    initialHomeCity: String = "Berlin",
    initialThemeMode: ThemeMode = ThemeMode.SYSTEM,
    initialAllowAppFunctionsPrivateSpots: Boolean = false
) : SettingsRepository {
    private val _themeMode = MutableStateFlow(initialThemeMode)
    override val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    override fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
    }

    private val _photographerName = MutableStateFlow(initialName)
    override val photographerName: Flow<String> = _photographerName.asStateFlow()

    private val _homeCity = MutableStateFlow(initialHomeCity)
    override val homeCity: Flow<String> = _homeCity.asStateFlow()

    private val _showTestData = MutableStateFlow(false)
    override val showTestData: Flow<Boolean> = _showTestData.asStateFlow()

    private val _showPublicSpots = MutableStateFlow(true)
    override val showPublicSpots: Flow<Boolean> = _showPublicSpots.asStateFlow()



    private val _darkMapEnabled = MutableStateFlow(false)
    override val darkMapEnabled: Flow<Boolean> = _darkMapEnabled.asStateFlow()

    private val _artistRecognitionEnabled = MutableStateFlow(true)
    override val artistRecognitionEnabled: Flow<Boolean> = _artistRecognitionEnabled.asStateFlow()

    private val _geminiApiKey = MutableStateFlow("")
    override val geminiApiKey: Flow<String> = _geminiApiKey.asStateFlow()

    private val _allowAppFunctionsPrivateSpots = MutableStateFlow(initialAllowAppFunctionsPrivateSpots)
    override val allowAppFunctionsPrivateSpots: Flow<Boolean> = _allowAppFunctionsPrivateSpots.asStateFlow()

    override suspend fun updatePhotographerName(name: String) {
        _photographerName.value = name
    }

    override suspend fun updateHomeCity(city: String) {
        _homeCity.value = city
    }

    override suspend fun updateShowTestData(show: Boolean) {
        _showTestData.value = show
    }

    override suspend fun updateShowPublicSpots(show: Boolean) {
        _showPublicSpots.value = show
    }



    override suspend fun updateDarkMapEnabled(enabled: Boolean) {
        _darkMapEnabled.value = enabled
    }

    override suspend fun updateArtistRecognitionEnabled(enabled: Boolean) {
        _artistRecognitionEnabled.value = enabled
    }

    override suspend fun updateGeminiApiKey(key: String) {
        _geminiApiKey.value = key
    }

    override suspend fun updateAllowAppFunctionsPrivateSpots(allow: Boolean) {
        _allowAppFunctionsPrivateSpots.value = allow
    }
}
