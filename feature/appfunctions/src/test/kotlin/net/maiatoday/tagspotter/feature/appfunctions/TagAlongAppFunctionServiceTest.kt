package net.maiatoday.tagspotter.feature.appfunctions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.appfunctions.AppFunctionData
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import androidx.appfunctions.AppFunctionSearchSpec
import androidx.appfunctions.ExecuteAppFunctionRequest
import androidx.appfunctions.ExecuteAppFunctionResponse
import androidx.appfunctions.testing.AppFunctionTestRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.domain.StreetArtOperations
import net.maiatoday.tagspotter.core.location.LocationData
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.model.LoadedPack
import net.maiatoday.tagspotter.core.model.SharedPack
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotImage
import net.maiatoday.tagspotter.core.model.SpotNote
import net.maiatoday.tagspotter.core.model.SpotOrigin
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.core.settings.ThemeMode
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository
import net.maiatoday.tagspotter.core.sync.SyncManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TagAlongAppFunctionServiceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @get:Rule
    val appFunctionTestRule = AppFunctionTestRule(context)

    private lateinit var settingsRepository: FakeSettingsRepository
    private lateinit var locationProvider: FakeLocationProvider
    private lateinit var spotRepository: FakeSpotRepository
    private lateinit var intentFactory: FakeAppFunctionIntentFactory
    private lateinit var authSyncBridge: FakeAppFunctionAuthSyncBridge

    private val publicSpotBerlin = createSpot(
        id = 1L,
        uuid = "spot-public-berlin",
        title = "Berlin Wall Fox",
        artists = listOf("Inkie"),
        lat = 52.5205,
        lon = 13.4055,
        tags = listOf("mural", "stencil"),
        isPublic = true,
        imagePath = "/data/user/0/net.maiatoday.tagspotter/files/fox.jpg",
        thumbnailPath = "/data/user/0/net.maiatoday.tagspotter/files/thumbs/fox.jpg",
        remoteThumbnailUrl = "https://cdn.example.com/fox.jpg"
    )

    private val publicSpotLocalImageOnly = createSpot(
        id = 2L,
        uuid = "spot-public-local-img",
        title = "Kreuzberg Stencil",
        artists = listOf("Inkie"),
        lat = 52.5210,
        lon = 13.4060,
        tags = listOf("stencil"),
        isPublic = true,
        imagePath = "/data/user/0/net.maiatoday.tagspotter/files/local_only.jpg",
        thumbnailPath = "/data/user/0/net.maiatoday.tagspotter/files/thumbs/local_only.jpg",
        remoteThumbnailUrl = ""
    )

    private val privateSpotBerlin = createSpot(
        id = 3L,
        uuid = "spot-private-berlin",
        title = "Secret Courtyard Piece",
        artists = listOf("ShadowArtist"),
        lat = 52.5202,
        lon = 13.4052,
        tags = listOf("pasteup"),
        isPublic = false,
        imagePath = "/data/user/0/net.maiatoday.tagspotter/files/secret.jpg",
        thumbnailPath = "/data/user/0/net.maiatoday.tagspotter/files/thumbs/secret.jpg",
        remoteThumbnailUrl = "https://cdn.example.com/secret.jpg",
        ownerUid = "owner-uid-1"
    )

    private val otherUsersPublicSpot = createSpot(
        id = 4L,
        uuid = "spot-other-owner",
        title = "Community Mural",
        artists = listOf("GuestArtist"),
        lat = 48.8566,
        lon = 2.3522,
        tags = listOf("mural"),
        isPublic = true,
        imagePath = "",
        thumbnailPath = "",
        remoteThumbnailUrl = "https://cdn.example.com/community.jpg",
        ownerUid = "other-uid-99",
        origin = SpotOrigin.PUBLIC_CACHE
    )

    @Before
    fun setUp() {
        stopKoin()
        settingsRepository = FakeSettingsRepository(homeCity = "Berlin", allowPrivate = false)
        locationProvider = FakeLocationProvider(currentLocation = null)
        spotRepository = FakeSpotRepository(
            listOf(publicSpotBerlin, publicSpotLocalImageOnly, privateSpotBerlin, otherUsersPublicSpot)
        )
        intentFactory = FakeAppFunctionIntentFactory(context)
        authSyncBridge = FakeAppFunctionAuthSyncBridge(spotRepository)

        val hybridRepo = HybridSpotRepository(
            localRepository = spotRepository,
            syncManager = FakeSyncManager()
        )
        val operations = StreetArtOperations(
            hybridSpotRepository = hybridRepo,
            locationProvider = locationProvider,
            settingsRepository = settingsRepository
        )

        startKoin {
            modules(
                module {
                    single<SettingsRepository> { settingsRepository }
                    single { operations }
                    single<AppFunctionIntentFactory> { intentFactory }
                    single<AppFunctionAuthSyncBridge> { authSyncBridge }
                }
            )
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun searchAppFunctions_discoversAllSixReadOnlyAndHandoffFunctions() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()
        val functions = manager.searchAppFunctions(
            AppFunctionSearchSpec(packageNames = setOf(context.packageName))
        )

        val discoveredIds = functions.map { it.name.functionIdentifier }.toSet()
        assertEquals(
            setOf(
                TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS,
                TagAlongAppFunctionService.FUNCTION_ID_GENERATE_WALKING_TOUR,
                TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE,
                TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO,
                TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP,
                TagAlongAppFunctionService.FUNCTION_ID_OPEN_TAG_ALONG,
                TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT
            ),
            discoveredIds
        )
        assertTrue(functions.all { it.response.description.isNotBlank() })
        assertTrue(functions.all { fn -> fn.parameters.all { it.description.isNotBlank() } })
    }

    private suspend fun paramBuilder(functionId: String): AppFunctionData.Builder {
        val manager = appFunctionTestRule.getAppFunctionManager()
        val metadata = manager.searchAppFunctions(
            AppFunctionSearchSpec(packageNames = setOf(context.packageName))
        ).first { it.name.functionIdentifier == functionId }
        return AppFunctionData.Builder(metadata.parameters, metadata.components)
    }

    @Test
    fun getNearbySpots_hidesPrivateSpotsByDefault_andIncludesWhenEnabled() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()
        val params = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS)
            .setDouble("latitude", 52.5200)
            .setDouble("longitude", 13.4050)
            .setDouble("radiusMeters", 1000.0)
            .build()

        // Default allowAppFunctionsPrivateSpots = false
        val responseHidden = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS,
                functionParameters = params
            )
        )
        assertTrue(responseHidden is ExecuteAppFunctionResponse.Success)
        val hiddenResult = (responseHidden as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(NearbySpotsResult::class.java)

        assertNull(hiddenResult.usedFallbackCity)
        assertEquals(
            setOf("spot-public-berlin", "spot-public-local-img"),
            hiddenResult.spots.map { it.uuid }.toSet()
        )

        // Enable private spots
        settingsRepository.updateAllowAppFunctionsPrivateSpots(true)
        val responseVisible = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS,
                functionParameters = params
            )
        )
        assertTrue(responseVisible is ExecuteAppFunctionResponse.Success)
        val visibleResult = (responseVisible as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(NearbySpotsResult::class.java)

        assertEquals(
            setOf("spot-public-berlin", "spot-public-local-img", "spot-private-berlin"),
            visibleResult.spots.map { it.uuid }.toSet()
        )
    }

    @Test
    fun getNearbySpots_fallsBackToHomeCity_andSanitizesImageUrlsToRemoteHttpsOnly() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS,
                functionParameters = AppFunctionData.EMPTY
            )
        )
        assertTrue(response is ExecuteAppFunctionResponse.Success)
        val result = (response as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(NearbySpotsResult::class.java)

        assertEquals("Berlin", result.usedFallbackCity)
        val byUuid = result.spots.associateBy { it.uuid }
        assertEquals("https://cdn.example.com/fox.jpg", byUuid["spot-public-berlin"]?.imageUrl)
        assertNull(byUuid["spot-public-local-img"]?.imageUrl)
    }

    @Test
    fun getNearbySpots_invalidArguments_returnsInvalidArgumentException() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()

        val badRadiusResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS)
                    .setDouble("radiusMeters", -10.0)
                    .build()
            )
        )
        assertTrue(badRadiusResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((badRadiusResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)

        val partialCoordsResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GET_NEARBY_SPOTS)
                    .setDouble("latitude", 52.52)
                    .build()
            )
        )
        assertTrue(partialCoordsResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((partialCoordsResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)
    }

    @Test
    fun generateWalkingTour_usesHomeCityFallback_andRespectsPrivacyAndImageHygiene() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GENERATE_WALKING_TOUR,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GENERATE_WALKING_TOUR)
                    .setInt("maxStops", 3)
                    .setInt("maxMinutes", 30)
                    .build()
            )
        )
        assertTrue(response is ExecuteAppFunctionResponse.Success)
        val plan = (response as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppTourPlan::class.java)

        assertEquals("Berlin", plan.usedFallbackCity)
        assertEquals(2, plan.stops.size)
        assertTrue(plan.stops.none { it.spotId == "spot-private-berlin" })
        assertEquals("https://cdn.example.com/fox.jpg", plan.stops.first { it.spotId == "spot-public-berlin" }.imageUrl)
        assertNull(plan.stops.first { it.spotId == "spot-public-local-img" }.imageUrl)
        assertNotNull(plan.googleMapsUrl)
    }

    @Test
    fun createGoogleMapsWalkingRoute_validAndErrorCases() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()

        // Valid request
        val validResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE)
                    .setStringList("spotIds", listOf("spot-public-berlin", "spot-public-local-img"))
                    .setString("tourTitle", "Berlin Stencil Walk")
                    .build()
            )
        )
        assertTrue(validResponse is ExecuteAppFunctionResponse.Success)
        val route = (validResponse as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppWalkingRoute::class.java)
        assertEquals("Berlin Stencil Walk", route.tourTitle)
        assertEquals(2, route.stopCount)
        assertNotNull(route.googleMapsUrl)

        // Empty spotIds -> AppFunctionInvalidArgumentException
        val emptyResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE)
                    .setStringList("spotIds", emptyList())
                    .build()
            )
        )
        assertTrue(emptyResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((emptyResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)

        // Unknown / private-only spotIds -> AppFunctionElementNotFoundException
        val notFoundResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_CREATE_GOOGLE_MAPS_WALKING_ROUTE)
                    .setStringList("spotIds", listOf("does-not-exist", "spot-private-berlin"))
                    .build()
            )
        )
        assertTrue(notFoundResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((notFoundResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionElementNotFoundException)
    }

    @Test
    fun getArtistBio_validAndErrorCases() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()

        val validResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO)
                    .setString("artistName", "Inkie")
                    .build()
            )
        )
        assertTrue(validResponse is ExecuteAppFunctionResponse.Success)
        val bio = (validResponse as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppArtistBio::class.java)
        assertEquals("Inkie", bio.artistName)
        assertEquals(2, bio.muralCount)
        assertEquals("https://cdn.example.com/fox.jpg", bio.artworks.first { it.spotId == "spot-public-berlin" }.imageUrl)
        assertNull(bio.artworks.first { it.spotId == "spot-public-local-img" }.imageUrl)

        // Blank artist -> AppFunctionInvalidArgumentException
        val blankResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO)
                    .setString("artistName", "   ")
                    .build()
            )
        )
        assertTrue(blankResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((blankResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)

        // Unknown (or private-only) artist -> AppFunctionElementNotFoundException
        val unknownResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_GET_ARTIST_BIO)
                    .setString("artistName", "ShadowArtist")
                    .build()
            )
        )
        assertTrue(unknownResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((unknownResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionElementNotFoundException)
    }

    @Test
    fun openSpotInApp_andOpenTagAlong_returnPendingIntents_andEnforceVisibility() = runTest {
        val manager = appFunctionTestRule.getAppFunctionManager()

        // Public spot succeeds
        val openPublicResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP)
                    .setString("spotUuid", "spot-public-berlin")
                    .build()
            )
        )
        assertTrue(openPublicResponse is ExecuteAppFunctionResponse.Success)
        val openPublicResult = (openPublicResponse as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppUiHandoffResult::class.java)
        assertNotNull(openPublicResult.pendingIntent)
        assertEquals("spot-public-berlin", intentFactory.lastRequestedSpotUuid)

        // Private spot rejected when setting is false
        val openPrivateHiddenResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP)
                    .setString("spotUuid", "spot-private-berlin")
                    .build()
            )
        )
        assertTrue(openPrivateHiddenResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((openPrivateHiddenResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionElementNotFoundException)

        // Private spot succeeds when setting is true
        settingsRepository.updateAllowAppFunctionsPrivateSpots(true)
        val openPrivateVisibleResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP)
                    .setString("spotUuid", "spot-private-berlin")
                    .build()
            )
        )
        assertTrue(openPrivateVisibleResponse is ExecuteAppFunctionResponse.Success)
        assertEquals("spot-private-berlin", intentFactory.lastRequestedSpotUuid)

        // Blank UUID -> AppFunctionInvalidArgumentException
        val blankUuidResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP,
                functionParameters = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_OPEN_SPOT_IN_APP)
                    .setString("spotUuid", "")
                    .build()
            )
        )
        assertTrue(blankUuidResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((blankUuidResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)

        // openTagAlong -> returns PendingIntent
        val openTagAlongResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_OPEN_TAG_ALONG,
                functionParameters = AppFunctionData.EMPTY
            )
        )
        assertTrue(openTagAlongResponse is ExecuteAppFunctionResponse.Success)
        val openTagAlongResult = (openTagAlongResponse as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppUiHandoffResult::class.java)
        assertNotNull(openTagAlongResult.pendingIntent)
        assertTrue(intentFactory.openTagAlongCalled)
    }

    @Test
    fun addNoteToSpot_signedOut_throwsPermissionRequiredException() = runTest {
        authSyncBridge.signedInUid = null
        val manager = appFunctionTestRule.getAppFunctionManager()
        val params = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", privateSpotBerlin.spot.uuid)
            .setString("noteText", "Fresh paint spotted today")
            .build()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = params
            )
        )

        assertTrue(response is ExecuteAppFunctionResponse.Error)
        val error = (response as ExecuteAppFunctionResponse.Error).error
        assertTrue(error is AppFunctionPermissionRequiredException)
        assertTrue(error.errorMessage?.contains("Sign in to TagSpotter") == true)
        assertEquals(0, spotRepository.savedNotes.size)
        assertEquals(0, authSyncBridge.syncTriggerCount)
    }

    @Test
    fun addNoteToSpot_nonOwnedSpot_throwsDeniedException() = runTest {
        authSyncBridge.signedInUid = "owner-uid-1"
        val manager = appFunctionTestRule.getAppFunctionManager()

        // 1. Another user's public spot
        val otherOwnerParams = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", otherUsersPublicSpot.spot.uuid)
            .setString("noteText", "Cannot edit someone else's spot")
            .build()
        val otherOwnerResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = otherOwnerParams
            )
        )
        assertTrue(otherOwnerResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((otherOwnerResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionDeniedException)

        // 2. Unowned local spot (ownerUid == null) must also be rejected under strict ownership
        val unownedParams = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", publicSpotBerlin.spot.uuid)
            .setString("noteText", "Cannot edit unowned local spot")
            .build()
        val unownedResponse = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = unownedParams
            )
        )
        assertTrue(unownedResponse is ExecuteAppFunctionResponse.Error)
        assertTrue((unownedResponse as ExecuteAppFunctionResponse.Error).error is AppFunctionDeniedException)

        assertEquals(0, spotRepository.savedNotes.size)
        assertEquals(0, authSyncBridge.syncTriggerCount)
    }

    @Test
    fun addNoteToSpot_unknownUuid_throwsElementNotFoundException() = runTest {
        authSyncBridge.signedInUid = "owner-uid-1"
        val manager = appFunctionTestRule.getAppFunctionManager()
        val params = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", "does-not-exist-uuid")
            .setString("noteText", "Note for missing spot")
            .build()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = params
            )
        )

        assertTrue(response is ExecuteAppFunctionResponse.Error)
        assertTrue((response as ExecuteAppFunctionResponse.Error).error is AppFunctionElementNotFoundException)
        assertEquals(0, spotRepository.savedNotes.size)
        assertEquals(0, authSyncBridge.syncTriggerCount)
    }

    @Test
    fun addNoteToSpot_blankNote_throwsInvalidArgumentException() = runTest {
        authSyncBridge.signedInUid = "owner-uid-1"
        val manager = appFunctionTestRule.getAppFunctionManager()
        val params = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", privateSpotBerlin.spot.uuid)
            .setString("noteText", "   ")
            .build()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = params
            )
        )

        assertTrue(response is ExecuteAppFunctionResponse.Error)
        assertTrue((response as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)
        assertEquals(0, spotRepository.savedNotes.size)
        assertEquals(0, authSyncBridge.syncTriggerCount)
    }

    @Test
    fun addNoteToSpot_signedInOwner_hydratesUidSavesNoteAndTriggersBackgroundSync() = runTest {
        // Simulate cold start: spotRepository.activeUid starts null before auth hydration
        assertNull(spotRepository.activeUid)
        authSyncBridge.signedInUid = "owner-uid-1"

        val manager = appFunctionTestRule.getAppFunctionManager()
        val params = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", privateSpotBerlin.spot.uuid)
            .setString("noteText", "  Still vibrant after rain!  ")
            .build()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = params
            )
        )

        assertTrue(response is ExecuteAppFunctionResponse.Success)
        val result = (response as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppAddNoteResult::class.java)

        assertEquals(privateSpotBerlin.spot.uuid, result.spotUuid)
        assertEquals(101L, result.noteId)
        assertEquals("owner-uid-1", spotRepository.activeUid)
        assertEquals(1, spotRepository.savedNotes.size)
        assertEquals(privateSpotBerlin.spot.id, spotRepository.savedNotes.first().first)
        assertEquals("Still vibrant after rain!", spotRepository.savedNotes.first().second)
        assertEquals(1, authSyncBridge.syncTriggerCount)
    }

    @Test
    fun addNoteToSpot_syncTriggerFailure_stillSucceedsLocally() = runTest {
        authSyncBridge.signedInUid = "owner-uid-1"
        authSyncBridge.throwOnSync = true

        val manager = appFunctionTestRule.getAppFunctionManager()
        val params = paramBuilder(TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT)
            .setString("spotUuid", privateSpotBerlin.spot.uuid)
            .setString("noteText", "Saved offline")
            .build()

        val response = manager.executeAppFunction(
            ExecuteAppFunctionRequest(
                targetPackageName = context.packageName,
                functionIdentifier = TagAlongAppFunctionService.FUNCTION_ID_ADD_NOTE_TO_SPOT,
                functionParameters = params
            )
        )

        assertTrue(response is ExecuteAppFunctionResponse.Success)
        val result = (response as ExecuteAppFunctionResponse.Success)
            .returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE)!!
            .deserialize(AppAddNoteResult::class.java)

        assertEquals(privateSpotBerlin.spot.uuid, result.spotUuid)
        assertEquals(101L, result.noteId)
        assertEquals(1, spotRepository.savedNotes.size)
        assertEquals(1, authSyncBridge.syncTriggerCount)
    }

    private fun createSpot(
        id: Long,
        uuid: String,
        title: String,
        artists: List<String>,
        lat: Double,
        lon: Double,
        tags: List<String>,
        isPublic: Boolean,
        imagePath: String,
        thumbnailPath: String,
        remoteThumbnailUrl: String,
        ownerUid: String? = null,
        origin: SpotOrigin = SpotOrigin.OWN
    ): SpotDetails = SpotDetails(
        spot = Spot(
            id = id,
            uuid = uuid,
            latitude = lat,
            longitude = lon,
            createdAt = 1_700_000_000_000L,
            description = title,
            tags = tags,
            category = "mural",
            status = "active",
            artists = artists,
            origin = origin,
            ownerUid = ownerUid,
            isPublic = isPublic
        ),
        images = listOf(
            SpotImage(
                id = id,
                spotId = id,
                imagePath = imagePath,
                thumbnailPath = thumbnailPath,
                remoteThumbnailUrl = remoteThumbnailUrl,
                timestamp = 1_700_000_000_000L,
                isMain = true,
                uuid = "img-$uuid"
            )
        ),
        notes = emptyList()
    )

    private class FakeAppFunctionIntentFactory(
        private val context: Context
    ) : AppFunctionIntentFactory {
        var lastRequestedSpotUuid: String? = null
        var openTagAlongCalled: Boolean = false

        override fun createOpenSpotIntent(spotUuid: String): PendingIntent {
            lastRequestedSpotUuid = spotUuid
            val intent = Intent("net.maiatoday.tagspotter.OPEN_SPOT").apply {
                setPackage(context.packageName)
                putExtra("EXTRA_SPOT_UUID", spotUuid)
            }
            return PendingIntent.getActivity(
                context,
                spotUuid.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        override fun createOpenTagAlongIntent(): PendingIntent {
            openTagAlongCalled = true
            val intent = Intent("net.maiatoday.tagspotter.OPEN_TAGALONG").apply {
                setPackage(context.packageName)
            }
            return PendingIntent.getActivity(
                context,
                42,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    private class FakeAppFunctionAuthSyncBridge(
        private val spotRepository: FakeSpotRepository
    ) : AppFunctionAuthSyncBridge {
        var signedInUid: String? = null
        var syncTriggerCount: Int = 0
        var throwOnSync: Boolean = false

        override suspend fun hydrateActiveUid(): String? {
            spotRepository.activeUid = signedInUid
            return signedInUid
        }

        override fun triggerBackgroundSync() {
            syncTriggerCount += 1
            if (throwOnSync) {
                throw IllegalStateException("Offline: background sync unavailable")
            }
        }
    }

    private class FakeLocationProvider(
        var currentLocation: LocationData? = null
    ) : LocationProvider {
        override suspend fun getCurrentLocation(): LocationData? = currentLocation
    }

    private class FakeSettingsRepository(
        homeCity: String = "Berlin",
        allowPrivate: Boolean = false
    ) : SettingsRepository {
        private val _themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        private val _homeCity = MutableStateFlow(homeCity)
        private val _allowAppFunctionsPrivateSpots = MutableStateFlow(allowPrivate)

        override val themeMode: StateFlow<ThemeMode> = _themeMode
        override fun setThemeMode(mode: ThemeMode) { _themeMode.value = mode }
        override val photographerName: Flow<String> = flowOf("")
        override suspend fun updatePhotographerName(name: String) {}
        override val homeCity: Flow<String> = _homeCity
        override suspend fun updateHomeCity(city: String) { _homeCity.value = city }
        override val showTestData: Flow<Boolean> = flowOf(false)
        override suspend fun updateShowTestData(show: Boolean) {}
        override val showPublicSpots: Flow<Boolean> = flowOf(true)
        override suspend fun updateShowPublicSpots(show: Boolean) {}
        override val darkMapEnabled: Flow<Boolean> = flowOf(false)
        override suspend fun updateDarkMapEnabled(enabled: Boolean) {}
        override val artistRecognitionEnabled: Flow<Boolean> = flowOf(true)
        override suspend fun updateArtistRecognitionEnabled(enabled: Boolean) {}
        override val geminiApiKey: Flow<String> = flowOf("")
        override suspend fun updateGeminiApiKey(key: String) {}
        override val allowAppFunctionsPrivateSpots: Flow<Boolean> = _allowAppFunctionsPrivateSpots
        override suspend fun updateAllowAppFunctionsPrivateSpots(allow: Boolean) {
            _allowAppFunctionsPrivateSpots.value = allow
        }
    }

    private class FakeSpotRepository(
        initialSpots: List<SpotDetails>
    ) : SpotRepository {
        private val spots = initialSpots.toMutableList()
        private var nextNoteId: Long = 101L
        val savedNotes = mutableListOf<Triple<Long, String, Long>>()
        override var activeUid: String? = null
        override fun getAllSpots(): Flow<List<SpotDetails>> = flowOf(spots)
        override fun getSpotsByCategory(category: String): Flow<List<SpotDetails>> = flowOf(emptyList())
        override fun getSpotById(id: Long): Flow<SpotDetails?> = flowOf(spots.find { it.spot.id == id })
        override suspend fun saveSpot(spot: Spot, imagePath: String, thumbnailPath: String, rating: Long, isMain: Boolean): Long = 1L
        override suspend fun addImageToSpot(spotId: Long, imagePath: String, thumbnailPath: String, timestamp: Long, rating: Long, isMain: Boolean): Long = 1L
        override suspend fun addNoteToSpot(spotId: Long, noteText: String, timestamp: Long): Long {
            val id = nextNoteId++
            savedNotes.add(Triple(spotId, noteText, timestamp))
            return id
        }
        override suspend fun updateSpotStatus(spotId: Long, status: String) {}
        override suspend fun updateSpotCategory(spotId: Long, category: String) {}
        override suspend fun updateSpotArtists(spotId: Long, artists: List<String>) {}
        override suspend fun updateSpotPhotographer(spotId: Long, photographer: String) {}
        override suspend fun updateSpotTags(spotId: Long, tags: List<String>) {}
        override suspend fun updateSpotLocation(spotId: Long, latitude: Double, longitude: Double) {}
        override suspend fun updateSpotDescription(spotId: Long, description: String) {}
        override suspend fun deleteSpot(spotDetails: SpotDetails) {}
        override fun getRecentCustomTags(predefinedTags: Set<String>): Flow<List<String>> = flowOf(emptyList())
        override suspend fun loadTestData() {}
        override suspend fun unloadTestData() {}
        override suspend fun saveSpotDetails(spotDetails: SpotDetails): Long = 0L
        override suspend fun importSpots(spots: List<SpotDetails>): Int = 0
        override suspend fun importPack(packFilePath: String, filesDir: String, cacheDir: String, currentPhotographerName: String, createThumbnail: suspend (String) -> String?): Int = 0
        override suspend fun updateSpotStarred(spotId: Long, isStarred: Boolean) {}
        override suspend fun updateSpotPublic(spotId: Long, isPublic: Boolean) {}
        override suspend fun getStarredSpots(): List<Spot> = emptyList()
        override suspend fun getStarredSpotsCount(): Int = 0
        override suspend fun setMainImage(spotId: Long, imageId: Long) {}
        override suspend fun deleteImage(image: SpotImage) {}
        override suspend fun updateImageRating(imageId: Long, rating: Long) {}
        override suspend fun updateImageRemoteUrl(imageId: Long, remoteUrl: String) {}
        override suspend fun updateSpotArtworkDate(spotId: Long, artworkDate: String) {}
        override suspend fun deleteNote(noteId: Long) {}
        override suspend fun updateNote(noteId: Long, noteText: String) {}
        override suspend fun getUnsyncedSpots(): List<SpotDetails> = emptyList()
        override suspend fun markSpotAsSynced(spotUuid: String) {}
        override suspend fun saveSyncedSpot(spotDetails: SpotDetails) {}
        override suspend fun savePublicSpot(spotDetails: SpotDetails) {}
        override suspend fun pruneRemovedPublicSpots(activePublicUuids: Set<String>) {}
        override fun getPublicSpotsByAuthor(ownerUid: String): Flow<List<SpotDetails>> = flowOf(emptyList())
        override suspend fun adoptLocalSpots(userUid: String, backup: Boolean) {}
        override suspend fun clearUserCache(userUid: String) {}
        override suspend fun saveImportedSpot(spotDetails: SpotDetails) {}
        override fun getAllLoadedPacks(): Flow<List<LoadedPack>> = flowOf(emptyList())
        override suspend fun saveLoadedPack(pack: LoadedPack) {}
        override suspend fun deleteLoadedPack(packId: String) {}
    }

    private class FakeSyncManager : SyncManager {
        override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun syncNow() {}
        override fun startRealtimeSync(userId: String) {}
        override fun stopRealtimeSync() {}
        override suspend fun deleteSpot(uuid: String) {}
        override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
        override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
        override suspend fun saveImportedPack(sharedPack: SharedPack) {}
        override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = emptyList()
    }
}
