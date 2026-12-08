package net.maiatoday.tagspotter.feature.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.maiatoday.tagspotter.core.settings.FakeSettingsRepository
import net.maiatoday.tagspotter.core.database.FakeSpotRepository
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.SyncManager
import net.maiatoday.tagspotter.core.sync.FirebaseUserWrapper
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class FakeAuthService : AuthService {
    private val _currentUserFlow = MutableStateFlow<FirebaseUserWrapper?>(null)
    override val currentUserFlow = _currentUserFlow.asStateFlow()
    override val isGoogleSignInSupported: Boolean = true

    var signInWithGoogleCalled = false
    var signInWithEmailCalled = false
    var signUpWithEmailCalled = false
    var signOutCalled = false

    var shouldSucceed = true

    override suspend fun signInWithGoogle(idToken: String?): Result<Unit> {
        signInWithGoogleCalled = true
        return if (shouldSucceed) {
            _currentUserFlow.value = FirebaseUserWrapper("google_uid", "google@test.com", "Google User")
            Result.success(Unit)
        } else {
            Result.failure(Exception("Google Sign-In failed"))
        }
    }

    override suspend fun signInWithEmailAndPassword(email: String, password: String): Result<Unit> {
        signInWithEmailCalled = true
        return if (shouldSucceed) {
            _currentUserFlow.value = FirebaseUserWrapper("email_uid", email, "Email User")
            Result.success(Unit)
        } else {
            Result.failure(Exception("Email Sign-In failed"))
        }
    }

    override suspend fun signUpWithEmailAndPassword(email: String, password: String): Result<Unit> {
        signUpWithEmailCalled = true
        return if (shouldSucceed) {
            _currentUserFlow.value = FirebaseUserWrapper("email_uid", email, "Email User")
            Result.success(Unit)
        } else {
            Result.failure(Exception("Email Sign-Up failed"))
        }
    }

    override suspend fun sendPasswordResetEmail(email: String): Result<Unit> {
        return if (shouldSucceed) {
            Result.success(Unit)
        } else {
            Result.failure(Exception("Password reset failed"))
        }
    }

    override suspend fun signOut() {
        signOutCalled = true
        _currentUserFlow.value = null
    }

    fun simulateUserChange(user: FirebaseUserWrapper?) {
        _currentUserFlow.value = user
    }
}

class FakeSyncManager : SyncManager {
    private val _isSyncing = MutableStateFlow(false)
    override val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    var startRealtimeSyncCalledWith: String? = null
    var stopRealtimeSyncCalled = false
    var syncNowCalled = false
    var syncPublicSpotsCalled = false
    val savedProfiles = mutableListOf<Pair<String, net.maiatoday.tagspotter.core.sync.UserProfileSettings>>()

    override suspend fun saveUserProfile(
        userId: String,
        profile: net.maiatoday.tagspotter.core.sync.UserProfileSettings
    ): Result<Unit> {
        savedProfiles.add(userId to profile)
        return Result.success(Unit)
    }

    override suspend fun syncNow() {
        syncNowCalled = true
    }

    override suspend fun syncPublicSpots() {
        syncPublicSpotsCalled = true
    }

    override fun startRealtimeSync(userId: String) {
        startRealtimeSyncCalledWith = userId
    }

    override fun stopRealtimeSync() {
        stopRealtimeSyncCalled = true
    }

    override suspend fun deleteSpot(uuid: String) {}

    override suspend fun sharePack(
        title: String,
        description: String,
        authorName: String,
        spots: List<net.maiatoday.tagspotter.core.model.SpotDetails>
    ): String {
        return "MOCK_CODE"
    }

    override suspend fun importPackByCode(code: String): net.maiatoday.tagspotter.core.model.SharedPack {
        return net.maiatoday.tagspotter.core.model.SharedPack(
            packId = code,
            title = "Mock Pack",
            authorName = "Mock Author",
            description = "Mock Description",
            spots = emptyList()
        )
    }

    override suspend fun saveImportedPack(sharedPack: net.maiatoday.tagspotter.core.model.SharedPack) {
        // No-op
    }

    fun setSyncing(syncing: Boolean) {
        _isSyncing.value = syncing
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val settingsRepository = FakeSettingsRepository("Initial Photographer", "Milan")
    private val spotRepository = FakeSpotRepository()
    private val authService = FakeAuthService()
    private val syncManager = FakeSyncManager()

    @Test
    fun getAndSetPreferencesWorkCorrectly() = runTest {
        val viewModel = SettingsViewModel(settingsRepository, spotRepository, authService, syncManager, net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService())

        // Collect StateFlows in backgroundScope to trigger WhileSubscribed updates
        backgroundScope.launch(testDispatcher) {
            viewModel.photographerName.collect {}
        }
        backgroundScope.launch(testDispatcher) {
            viewModel.homeCity.collect {}
        }
        backgroundScope.launch(testDispatcher) {
            viewModel.showTestData.collect {}
        }
        backgroundScope.launch(testDispatcher) {
            viewModel.darkMapEnabled.collect {}
        }

        // Verify initial state
        assertEquals("Initial Photographer", viewModel.photographerName.value)
        assertEquals("Milan", viewModel.homeCity.value)
        assertFalse(viewModel.showTestData.value)
        assertFalse(viewModel.darkMapEnabled.value)

        // Update photographer name
        viewModel.updatePhotographerName("New Photographer")
        assertEquals("New Photographer", viewModel.photographerName.value)

        // Update home city
        viewModel.updateHomeCity("London")
        assertEquals("London", viewModel.homeCity.value)

        // Toggle mock data on
        viewModel.updateShowTestData(true)
        assertTrue(viewModel.showTestData.value)

        // Toggle mock data off
        viewModel.updateShowTestData(false)
        assertFalse(viewModel.showTestData.value)

        // Toggle dark map off
        viewModel.updateDarkMapEnabled(false)
        assertFalse(viewModel.darkMapEnabled.value)

        // Toggle dark map on
        viewModel.updateDarkMapEnabled(true)
        assertTrue(viewModel.darkMapEnabled.value)
    }

    @Test
    fun authAndSyncIntegrationWorksCorrectly() = runTest {
        val viewModel = SettingsViewModel(settingsRepository, spotRepository, authService, syncManager, net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService())

        backgroundScope.launch(testDispatcher) {
            viewModel.currentUser.collect {}
        }
        backgroundScope.launch(testDispatcher) {
            viewModel.isSyncing.collect {}
        }

        // 1. Initial State
        assertNull(viewModel.currentUser.value)
        assertFalse(viewModel.isSyncing.value)

        // 2. Google Sign-In
        viewModel.signInWithGoogle()
        assertTrue(authService.signInWithGoogleCalled)
        assertEquals("google_uid", viewModel.currentUser.value?.uid)

        // 3. Sign Out
        viewModel.signOut()
        assertTrue(authService.signOutCalled)
        assertTrue(syncManager.stopRealtimeSyncCalled)
        assertNull(viewModel.currentUser.value)

        // 4. Email Sign-In
        var callbackSuccess = false
        viewModel.signInWithEmailAndPassword("test@user.com", "password") { result ->
            callbackSuccess = result.isSuccess
        }
        assertTrue(authService.signInWithEmailCalled)
        assertTrue(callbackSuccess)
        assertEquals("email_uid", viewModel.currentUser.value?.uid)
        assertEquals("email_uid", syncManager.startRealtimeSyncCalledWith)

        // 5. Email Sign-Up
        callbackSuccess = false
        viewModel.signUpWithEmailAndPassword("new@user.com", "password") { result ->
            callbackSuccess = result.isSuccess
        }
        assertTrue(authService.signUpWithEmailCalled)
        assertTrue(callbackSuccess)

        // 6. Password Reset
        var resetSuccess = false
        viewModel.sendPasswordResetEmail("user@test.com") { result ->
            resetSuccess = result.isSuccess
        }
        assertTrue(resetSuccess)

        // 7. Syncing Reactive State
        assertFalse(viewModel.isSyncing.value)
        syncManager.setSyncing(true)
        assertTrue(viewModel.isSyncing.value)
    }

    @Test
    fun artistRecognitionAndOfflineSpotsWork() = runTest {
        val viewModel = SettingsViewModel(
            settingsRepository,
            spotRepository,
            authService,
            syncManager,
            net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService()
        )

        backgroundScope.launch(testDispatcher) { viewModel.artistRecognitionEnabled.collect {} }

        assertFalse(viewModel.isAiSupported)
        assertTrue(viewModel.artistRecognitionEnabled.value)

        viewModel.updateArtistRecognitionEnabled(false)
        assertFalse(viewModel.artistRecognitionEnabled.value)

        // Test sign in and adopt offline spots
        viewModel.signInWithGoogle()
        viewModel.adoptOfflineSpots(backup = true)
        assertEquals("google_uid", spotRepository.activeUid)
    }

    @Test
    fun forcedSyncTriggersSyncNow() = runTest {
        val viewModel = SettingsViewModel(settingsRepository, spotRepository, authService, syncManager, net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService())
        assertFalse(syncManager.syncNowCalled)
        viewModel.syncNow()
        assertTrue(syncManager.syncNowCalled)
    }

    @Test
    fun showPublicSpotsTogglePersistsSyncsAndResetsSourceFilter() = runTest {
        val filterManager = net.maiatoday.tagspotter.core.settings.FilterManager()
        filterManager.selectSource("Public")
        val viewModel = SettingsViewModel(
            settingsRepository,
            spotRepository,
            authService,
            syncManager,
            net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService(),
            filterManager
        )
        backgroundScope.launch(testDispatcher) { viewModel.showPublicSpots.collect {} }

        assertTrue(viewModel.showPublicSpots.value)

        // Turning off persists false and resets "Public" source filter to "All"
        viewModel.updateShowPublicSpots(false)
        assertFalse(viewModel.showPublicSpots.value)
        assertEquals("All", filterManager.selectedSource.value)
        assertFalse(syncManager.syncPublicSpotsCalled)

        // Turning on persists true and triggers syncPublicSpots()
        viewModel.updateShowPublicSpots(true)
        assertTrue(viewModel.showPublicSpots.value)
        assertTrue(syncManager.syncPublicSpotsCalled)
    }

    @Test
    fun saveProfileSettingsPersistsToBackendWhenLoggedInAndIgnoresBlankValues() = runTest {
        val viewModel = SettingsViewModel(
            settingsRepository,
            spotRepository,
            authService,
            syncManager,
            net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService()
        )
        backgroundScope.launch(testDispatcher) { viewModel.photographerName.collect {} }
        backgroundScope.launch(testDispatcher) { viewModel.homeCity.collect {} }

        // 1. Logged out: updates locally only, does not persist to backend
        viewModel.saveProfileSettings("Offline Maia", "Rome")
        assertEquals("Offline Maia", viewModel.photographerName.value)
        assertEquals("Rome", viewModel.homeCity.value)
        assertTrue(syncManager.savedProfiles.isEmpty())

        // 2. Logged in (email): persists non-blank values to backend
        viewModel.signInWithEmailAndPassword("maia@example.com", "secret") {}
        viewModel.saveProfileSettings("Maia", "London")
        assertEquals("Maia", viewModel.photographerName.value)
        assertEquals("London", viewModel.homeCity.value)
        assertEquals(1, syncManager.savedProfiles.size)
        assertEquals(
            "email_uid" to net.maiatoday.tagspotter.core.sync.UserProfileSettings(
                photographerName = "Maia",
                homeCity = "London"
            ),
            syncManager.savedProfiles.last()
        )

        // 3. Blank photographerName does not overwrite local value and sends only non-blank homeCity
        viewModel.saveProfileSettings("   ", "Tokyo")
        assertEquals("Maia", viewModel.photographerName.value)
        assertEquals("Tokyo", viewModel.homeCity.value)
        assertEquals(
            "email_uid" to net.maiatoday.tagspotter.core.sync.UserProfileSettings(
                photographerName = "",
                homeCity = "Tokyo"
            ),
            syncManager.savedProfiles.last()
        )

        // 4. Both blank: neither overwrites local nor calls backend
        val countBefore = syncManager.savedProfiles.size
        viewModel.saveProfileSettings("", "   ")
        assertEquals("Maia", viewModel.photographerName.value)
        assertEquals("Tokyo", viewModel.homeCity.value)
        assertEquals(countBefore, syncManager.savedProfiles.size)

        // 5. Logged in (Google): individual update also persists to backend
        viewModel.signInWithGoogle()
        viewModel.updatePhotographerName("Google Maia")
        assertEquals("Google Maia", viewModel.photographerName.value)
        assertEquals(
            "google_uid" to net.maiatoday.tagspotter.core.sync.UserProfileSettings(
                photographerName = "Google Maia",
                homeCity = ""
            ),
            syncManager.savedProfiles.last()
        )
    }

    @Test
    fun allowAppFunctionsPrivateSpotsDefaultsFalseAndPersistsUpdates() = runTest {
        val viewModel = SettingsViewModel(
            settingsRepository,
            spotRepository,
            authService,
            syncManager,
            net.maiatoday.tagspotter.core.ai.UnsupportedAiRecognitionService()
        )
        backgroundScope.launch(testDispatcher) {
            viewModel.allowAppFunctionsPrivateSpots.collect {}
        }

        assertFalse(viewModel.allowAppFunctionsPrivateSpots.value)

        viewModel.updateAllowAppFunctionsPrivateSpots(true)
        assertTrue(viewModel.allowAppFunctionsPrivateSpots.value)

        viewModel.updateAllowAppFunctionsPrivateSpots(false)
        assertFalse(viewModel.allowAppFunctionsPrivateSpots.value)
    }
}
