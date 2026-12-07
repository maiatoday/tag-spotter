package net.maiatoday.tagspotter.feature.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import app.cash.turbine.test
import net.maiatoday.tagspotter.core.location.FakeLocationProvider
import net.maiatoday.tagspotter.core.model.FilterCenter
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.settings.FakeSettingsRepository
import net.maiatoday.tagspotter.core.database.FakeSpotRepository
import net.maiatoday.tagspotter.core.settings.FilterManager
import net.maiatoday.tagspotter.core.photo.FakePhotoProcessor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.FirebaseUserWrapper
import net.maiatoday.tagspotter.core.sync.SyncManager


@OptIn(ExperimentalCoroutinesApi::class)
class GalleryViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val repository = FakeSpotRepository()
    private val settingsRepository = FakeSettingsRepository()
    private val filterManager = FilterManager()
    private val locationProvider = FakeLocationProvider()
    private val photoProcessor = FakePhotoProcessor()
    private val syncManager = FakeSyncManager()
    private val authService = FakeGalleryAuthService()

    @Test
    fun spotsFilteredByCategoryCorrectly() = runTest {
        // Setup initial spots
        val spot1 = Spot(
            id = 1L,
            latitude = 1.0,
            longitude = 2.0,
            createdAt = 1000L,
            description = "A",
            tags = emptyList(),
            category = "graffiti",
            status = "active"
        )
        val spot2 = Spot(
            id = 2L,
            latitude = 3.0,
            longitude = 4.0,
            createdAt = 2000L,
            description = "B",
            tags = emptyList(),
            category = "sculpture",
            status = "active"
        )
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        val spotDetails2 = SpotDetails(spot2, emptyList(), emptyList())

        repository.setSpots(listOf(spotDetails1, spotDetails2))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        // Collect spots in backgroundScope to trigger WhileSubscribed StateFlow updates
        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        // Default category is "All"
        assertEquals("All", viewModel.selectedCategory.value)
        var spots = viewModel.spots.value
        assertEquals(2, spots.size)

        // Select "graffiti"
        viewModel.selectCategory("graffiti")
        assertEquals("graffiti", viewModel.selectedCategory.value)

        spots = viewModel.spots.value
        assertEquals(1, spots.size)
        assertEquals(1L, spots[0].spot.id)

        // Select "sculpture"
        viewModel.selectCategory("sculpture")
        assertEquals("sculpture", viewModel.selectedCategory.value)
        spots = viewModel.spots.value
        assertEquals(1, spots.size)
        assertEquals(2L, spots[0].spot.id)

        // Select non-existing category
        viewModel.selectCategory("nature")
        assertEquals("nature", viewModel.selectedCategory.value)
        spots = viewModel.spots.value
        assertTrue(spots.isEmpty())
    }

    @Test
    fun spotsFilteredBySearchQueryCorrectly() = runTest {
        val spot1 = Spot(
            id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L,
            description = "A", tags = listOf("milan", "stencil"), category = "graffiti",
            status = "active", artists = listOf("Mr. Brainwash"), photographer = "Alice"
        )
        val spot2 = Spot(
            id = 2L, latitude = 3.0, longitude = 4.0, createdAt = 2000L,
            description = "B", tags = listOf("london"), category = "sculpture",
            status = "active", artists = listOf("Famous Sculptor"), photographer = "Bob"
        )
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        val spotDetails2 = SpotDetails(spot2, emptyList(), emptyList())
        repository.setSpots(listOf(spotDetails1, spotDetails2))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        // Initially no query, returns both
        assertEquals("", viewModel.searchQuery.value)
        assertEquals(2, viewModel.spots.value.size)

        // Search by tag
        viewModel.setSearchQuery("milan")
        assertEquals(1, viewModel.spots.value.size)
        assertEquals(1L, viewModel.spots.value[0].spot.id)

        // Search by artist
        viewModel.setSearchQuery("Famous")
        assertEquals(1, viewModel.spots.value.size)
        assertEquals(2L, viewModel.spots.value[0].spot.id)

        // Search by photographer
        viewModel.setSearchQuery("Alice")
        assertEquals(1, viewModel.spots.value.size)
        assertEquals(1L, viewModel.spots.value[0].spot.id)

        // Non-matching search
        viewModel.setSearchQuery("xyz")
        assertTrue(viewModel.spots.value.isEmpty())
    }

    @Test
    fun locationAndRadiusFilteringWorksCorrectly() = runTest {
        // Milan coordinates: 45.4642, 9.1899
        // London coordinates: 51.5074, -0.1278
        val milanSpot = Spot(
            id = 1L,
            latitude = 45.4640,
            longitude = 9.1890,
            createdAt = 1000L,
            description = "Milan Spot",
            tags = emptyList(),
            category = "graffiti",
            status = "active"
        )
        val londonSpot = Spot(
            id = 2L,
            latitude = 51.5070,
            longitude = -0.1270,
            createdAt = 2000L,
            description = "London Spot",
            tags = emptyList(),
            category = "graffiti",
            status = "active"
        )

        repository.setSpots(
            listOf(
                SpotDetails(milanSpot, emptyList(), emptyList()),
                SpotDetails(londonSpot, emptyList(), emptyList())
            )
        )

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        // Initially no location filter, returns both
        assertEquals(2, viewModel.spots.value.size)

        // Apply Milan filter (radius 5km)
        viewModel.setLocationFilter(
            FilterCenter.FocusCity("Milan", 45.4642, 9.1899),
            5000.0
        )

        assertEquals(1, viewModel.spots.value.size)
        assertEquals(1L, viewModel.spots.value[0].spot.id)

        // Clear location filter
        viewModel.clearLocationFilter()
        assertEquals(2, viewModel.spots.value.size)
    }

    @Test
    fun bulkUpdateStarredAndLimitExceeded() = runTest {
        val spot1 = Spot(
            id = 1L,
            latitude = 1.0,
            longitude = 2.0,
            createdAt = 1000L,
            description = "A",
            tags = emptyList(),
            category = "graffiti",
            status = "active",
            isStarred = false
        )
        val spot2 = Spot(
            id = 2L,
            latitude = 3.0,
            longitude = 4.0,
            createdAt = 2000L,
            description = "B",
            tags = emptyList(),
            category = "sculpture",
            status = "active",
            isStarred = false
        )
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        val spotDetails2 = SpotDetails(spot2, emptyList(), emptyList())
        repository.setSpots(listOf(spotDetails1, spotDetails2))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        // Collect spots StateFlow in backgroundScope
        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        // Initially not starred
        assertEquals(false, viewModel.spots.value.find { it.spot.id == 1L }?.spot?.isStarred)
        assertEquals(false, viewModel.spots.value.find { it.spot.id == 2L }?.spot?.isStarred)

        // Bulk star both spots
        var completed = false
        viewModel.bulkUpdateStarred(listOf(1L, 2L), isStarred = true) {
            completed = true
        }
        assertTrue(completed)
        assertEquals(true, viewModel.spots.value.find { it.spot.id == 1L }?.spot?.isStarred)
        assertEquals(true, viewModel.spots.value.find { it.spot.id == 2L }?.spot?.isStarred)

        // Bulk unstar both spots
        completed = false
        viewModel.bulkUpdateStarred(listOf(1L, 2L), isStarred = false) {
            completed = true
        }
        assertTrue(completed)
        assertEquals(false, viewModel.spots.value.find { it.spot.id == 1L }?.spot?.isStarred)
        assertEquals(false, viewModel.spots.value.find { it.spot.id == 2L }?.spot?.isStarred)

        // Now mock 99 starred spots, and try to bulk star the 2 spots (would exceed 100 limit: 99 + 2 = 101)
        val starredSpots = (1..99).map { i ->
            SpotDetails(
                Spot(
                    id = 1000L + i,
                    latitude = 0.0,
                    longitude = 0.0,
                    createdAt = 0L,
                    description = "",
                    tags = emptyList(),
                    category = "graffiti",
                    status = "active",
                    isStarred = true
                ),
                emptyList(),
                emptyList()
            )
        }
        repository.setSpots(starredSpots + spotDetails1 + spotDetails2)

        viewModel.uiEvent.test {
            // Try to bulk star both (should fail due to 100 limit)
            completed = false
            viewModel.bulkUpdateStarred(listOf(1L, 2L), isStarred = true) {
                completed = true
            }
            assertEquals(false, completed)
            
            // Verify limit exceeded emitted
            val event = awaitItem()
            assertTrue(event is GalleryViewModel.UiEvent.StarLimitExceeded)
            
            cancelAndConsumeRemainingEvents()
        }
        
        assertEquals(false, viewModel.spots.value.find { it.spot.id == 1L }?.spot?.isStarred)
        assertEquals(false, viewModel.spots.value.find { it.spot.id == 2L }?.spot?.isStarred)
    }

    @Test
    fun spotsFilteredByStarredOnlyCorrectly() = runTest {
        val spot1 = Spot(
            id = 1L,
            latitude = 1.0,
            longitude = 2.0,
            createdAt = 1000L,
            description = "A",
            tags = emptyList(),
            category = "graffiti",
            status = "active",
            isStarred = true
        )
        val spot2 = Spot(
            id = 2L,
            latitude = 3.0,
            longitude = 4.0,
            createdAt = 2000L,
            description = "B",
            tags = emptyList(),
            category = "sculpture",
            status = "active",
            isStarred = false
        )
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        val spotDetails2 = SpotDetails(spot2, emptyList(), emptyList())

        repository.setSpots(listOf(spotDetails1, spotDetails2))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        // Initially showStarredOnly is false, so returns both
        assertEquals(false, viewModel.showStarredOnly.value)
        assertEquals(2, viewModel.spots.value.size)

        // Toggle showStarredOnly to true, should only return spot1 (starred)
        viewModel.toggleShowStarredOnly()
        assertEquals(true, viewModel.showStarredOnly.value)
        assertEquals(1, viewModel.spots.value.size)
        assertEquals(1L, viewModel.spots.value[0].spot.id)

        // Toggle showStarredOnly back to false, should return both
        viewModel.toggleShowStarredOnly()
        assertEquals(false, viewModel.showStarredOnly.value)
        assertEquals(2, viewModel.spots.value.size)
    }

    @Test
    fun spotsFilteredByEmojiSearchQueryCorrectly() = runTest {
        val spot1 = Spot(
            id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L,
            description = "A", tags = listOf("milan", "stencil"), category = "graffiti",
            status = "active", artists = listOf("Mr. Brainwash"), photographer = "Alice"
        )
        val spot2 = Spot(
            id = 2L, latitude = 3.0, longitude = 4.0, createdAt = 2000L,
            description = "B", tags = listOf("london"), category = "sculpture",
            status = "active", artists = listOf("Famous Sculptor"), photographer = "Bob"
        )
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        val spotDetails2 = SpotDetails(spot2, emptyList(), emptyList())
        repository.setSpots(listOf(spotDetails1, spotDetails2))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        // Search by graffiti emoji 🎨
        viewModel.setSearchQuery("🎨")
        assertEquals(1, viewModel.spots.value.size)
        assertEquals(1L, viewModel.spots.value[0].spot.id)

        // Search by sculpture emoji 🗿
        viewModel.setSearchQuery("🗿")
        assertEquals(1, viewModel.spots.value.size)
        assertEquals(2L, viewModel.spots.value[0].spot.id)
    }

    @Test
    fun syncNow_callsSyncManager() = runTest {
        var syncCalled = false
        val customSyncManager = object : FakeSyncManager() {
            override suspend fun syncNow() {
                syncCalled = true
            }
        }
        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, customSyncManager, authService)
        viewModel.syncNow()
        assertTrue(syncCalled)
    }

    @Test
    fun sharePack_successCallsOnSuccessWithCode() = runTest {
        val spot1 = Spot(id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L, description = "A", tags = emptyList(), category = "graffiti", status = "active")
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        repository.setSpots(listOf(spotDetails1))

        var sharedTitle = ""
        val customSyncManager = object : FakeSyncManager() {
            override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String {
                sharedTitle = title
                return "PACK123"
            }
        }
        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, customSyncManager, authService)
        
        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        var returnedCode: String? = null
        viewModel.sharePack("My Pack", "Desc", "Author", listOf(1L), onSuccess = { returnedCode = it }, onError = {})
        
        assertEquals("PACK123", returnedCode)
        assertEquals("My Pack", sharedTitle)
    }

    @Test
    fun importPackByCode_successCallsOnSuccess() = runTest {
        val expectedPack = net.maiatoday.tagspotter.core.model.SharedPack("packId", "title", "author", "desc", emptyList())
        val customSyncManager = object : FakeSyncManager() {
            override suspend fun importPackByCode(code: String): net.maiatoday.tagspotter.core.model.SharedPack {
                return expectedPack
            }
        }
        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, customSyncManager, authService)
        
        var returnedPack: net.maiatoday.tagspotter.core.model.SharedPack? = null
        viewModel.importPackByCode("code", onSuccess = { returnedPack = it }, onError = {})
        
        assertEquals(expectedPack, returnedPack)
    }

    @Test
    fun saveImportedPack_savesToRepository() = runTest {
        val sharedPack = net.maiatoday.tagspotter.core.model.SharedPack("packId", "title", "author", "desc", emptyList())
        var saveCalled = false
        val customSyncManager = object : FakeSyncManager() {
            override suspend fun saveImportedPack(pack: net.maiatoday.tagspotter.core.model.SharedPack) {
                saveCalled = true
            }
        }
        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, customSyncManager, authService)
        
        backgroundScope.launch(testDispatcher) {
            viewModel.loadedPacks.collect {}
        }

        var successCalled = false
        viewModel.saveImportedPack(sharedPack, onSuccess = { successCalled = true }, onError = {})
        
        assertTrue(saveCalled)
        assertTrue(successCalled)
        assertEquals(1, viewModel.loadedPacks.value.size)
        assertEquals("packId", viewModel.loadedPacks.value[0].packId)
    }

    @Test
    fun deleteSpots_removesFromRepository() = runTest {
        val spot1 = Spot(id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L, description = "A", tags = emptyList(), category = "graffiti", status = "active")
        val spotDetails1 = SpotDetails(spot1, emptyList(), emptyList())
        repository.setSpots(listOf(spotDetails1))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)
        backgroundScope.launch(testDispatcher) {
            viewModel.spots.collect {}
        }

        assertEquals(1, viewModel.spots.value.size)

        var completed = false
        viewModel.deleteSpots(listOf(1L), onCompleted = { completed = true })
        
        assertTrue(completed)
        assertTrue(viewModel.spots.value.isEmpty())
    }

    @Test
    fun unloadPack_deletesFromRepository() = runTest {
        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)
        
        backgroundScope.launch(testDispatcher) {
            viewModel.loadedPacks.collect {}
        }

        val loadedPack = net.maiatoday.tagspotter.core.model.LoadedPack("packId", "title", "author", "desc", 0L, 0L)
        repository.saveLoadedPack(loadedPack)
        assertEquals(1, viewModel.loadedPacks.value.size)
        
        var completed = false
        viewModel.unloadPack("packId", onCompleted = { completed = true })
        
        assertTrue(completed)
        assertTrue(viewModel.loadedPacks.value.isEmpty())
    }

    @Test
    fun setLocationFilter_GPS_resolvesCurrentLocation() = runTest {
        locationProvider.locationToReturn = net.maiatoday.tagspotter.core.location.LocationData(45.1111, 9.2222, false)
        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)
        
        viewModel.setLocationFilter(FilterCenter.GPS(0.0, 0.0), 1000.0)
        
        val center = viewModel.activeFilterCenter.value as FilterCenter.GPS
        assertEquals(45.1111, center.latitude, 0.0001)
        assertEquals(9.2222, center.longitude, 0.0001)
    }

    @Test
    fun sourceFilteringWithTurbine() = runTest {
        val spot1 = Spot(id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L, description = "A", tags = emptyList(), category = "graffiti", status = "active", isImported = false)
        val spot2 = Spot(id = 2L, latitude = 3.0, longitude = 4.0, createdAt = 2000L, description = "B", tags = emptyList(), category = "sculpture", status = "active", isImported = true)
        repository.setSpots(listOf(SpotDetails(spot1, emptyList(), emptyList()), SpotDetails(spot2, emptyList(), emptyList())))

        val viewModel = GalleryViewModel(repository, filterManager, settingsRepository, locationProvider, photoProcessor, syncManager, authService)

        viewModel.spots.test {
            assertEquals(2, awaitItem().size)

            viewModel.selectSource("My Spots")
            val mySpots = awaitItem()
            assertEquals(1, mySpots.size)
            assertEquals(1L, mySpots[0].spot.id)

            viewModel.selectSource("Imported")
            val importedSpots = awaitItem()
            assertEquals(1, importedSpots.size)
            assertEquals(2L, importedSpots[0].spot.id)

            viewModel.selectSource("All")
            assertEquals(2, awaitItem().size)

            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun showPublicSpotsToggleAndFourSourceFiltersWorkCorrectly() = runTest {
        authService.userFlow.value = FirebaseUserWrapper("viewer-uid", "viewer@test.com", "Viewer")
        var syncPublicSpotsCalled = 0
        val customSyncManager = object : FakeSyncManager() {
            override suspend fun syncPublicSpots() {
                syncPublicSpotsCalled++
            }
        }

        val ownSpot = Spot(
            id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L,
            description = "Own", tags = emptyList(), category = "graffiti", status = "active",
            ownerUid = "viewer-uid", isPublic = true, isImported = false
        )
        val otherPublicSpot = Spot(
            id = 2L, latitude = 3.0, longitude = 4.0, createdAt = 2000L,
            description = "Other Public", tags = emptyList(), category = "graffiti", status = "active",
            ownerUid = "author-other", isPublic = true, isImported = false
        )
        val importedSpot = Spot(
            id = 3L, latitude = 5.0, longitude = 6.0, createdAt = 3000L,
            description = "Imported", tags = emptyList(), category = "graffiti", status = "active",
            ownerUid = "pack-author", isPublic = true, isImported = true, parentPackId = "PACK01"
        )
        repository.setSpots(
            listOf(
                SpotDetails(ownSpot, emptyList(), emptyList()),
                SpotDetails(otherPublicSpot, emptyList(), emptyList()),
                SpotDetails(importedSpot, emptyList(), emptyList())
            )
        )

        val viewModel = GalleryViewModel(
            repository, filterManager, settingsRepository, locationProvider, photoProcessor, customSyncManager, authService
        )
        backgroundScope.launch(testDispatcher) { viewModel.spots.collect {} }
        backgroundScope.launch(testDispatcher) { viewModel.showPublicSpots.collect {} }

        // Default showPublicSpots = true -> All returns all 3
        assertTrue(viewModel.showPublicSpots.value)
        assertEquals(setOf(1L, 2L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())

        // My Spots -> only editable own spot
        viewModel.selectSource("My Spots")
        assertEquals(listOf(1L), viewModel.spots.value.map { it.spot.id })

        // Public -> only other user's public spot (excludes own public and imported)
        viewModel.selectSource("Public")
        assertEquals(listOf(2L), viewModel.spots.value.map { it.spot.id })

        // Imported -> only imported spot
        viewModel.selectSource("Imported")
        assertEquals(listOf(3L), viewModel.spots.value.map { it.spot.id })

        // Select Public, then toggle showPublicSpots OFF -> resets source to All & hides other user's public spot
        viewModel.selectSource("Public")
        assertEquals("Public", viewModel.selectedSource.value)
        viewModel.setShowPublicSpots(false)
        assertEquals(false, viewModel.showPublicSpots.value)
        assertEquals("All", viewModel.selectedSource.value)
        assertEquals(setOf(1L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())

        // Toggle showPublicSpots ON -> triggers syncPublicSpots() and shows other user's public spot again
        viewModel.setShowPublicSpots(true)
        assertEquals(true, viewModel.showPublicSpots.value)
        assertEquals(1, syncPublicSpotsCalled)
        assertEquals(setOf(1L, 2L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())
    }

    @Test
    fun deleteSpots_allowsOwnAndImportedSpots_blocksOtherUsersPublicSpots() = runTest {
        authService.userFlow.value = FirebaseUserWrapper("viewer-uid", "viewer@test.com", "Viewer")
        val deletedRemoteUuids = mutableListOf<String>()
        val customSyncManager = object : FakeSyncManager() {
            override suspend fun deleteSpot(uuid: String) {
                deletedRemoteUuids.add(uuid)
            }
        }

        val ownSpot = Spot(
            id = 1L, uuid = "uuid-own", latitude = 1.0, longitude = 2.0, createdAt = 1000L,
            description = "Own", tags = emptyList(), category = "graffiti", status = "active",
            ownerUid = "viewer-uid", isPublic = false
        )
        val otherPublicSpot = Spot(
            id = 2L, uuid = "uuid-other-pub", latitude = 3.0, longitude = 4.0, createdAt = 2000L,
            description = "Other Public", tags = emptyList(), category = "graffiti", status = "active",
            ownerUid = "author-other", isPublic = true
        )
        val importedSpot = Spot(
            id = 3L, uuid = "uuid-imported", latitude = 5.0, longitude = 6.0, createdAt = 3000L,
            description = "Imported", tags = emptyList(), category = "graffiti", status = "active",
            ownerUid = "pack-author", isImported = true, parentPackId = "PACK01"
        )
        repository.setSpots(
            listOf(
                SpotDetails(ownSpot, emptyList(), emptyList()),
                SpotDetails(otherPublicSpot, emptyList(), emptyList()),
                SpotDetails(importedSpot, emptyList(), emptyList())
            )
        )

        val viewModel = GalleryViewModel(
            repository, filterManager, settingsRepository, locationProvider, photoProcessor, customSyncManager, authService
        )
        backgroundScope.launch(testDispatcher) { viewModel.spots.collect {} }

        var completed = false
        viewModel.deleteSpots(listOf(1L, 2L, 3L)) { completed = true }

        assertTrue(completed)
        // Own spot is deleted locally and remotely; imported spot is deleted locally only; other user's public spot is kept
        assertEquals(listOf("uuid-own"), deletedRemoteUuids)
        assertEquals(listOf(2L), viewModel.spots.value.map { it.spot.id })
    }

    @Test
    fun publicPhotographerFilterAndSearchWorkAndShowPublicSpotsOffOverrides() = runTest {
        authService.userFlow.value = FirebaseUserWrapper("viewer-uid", "viewer@test.com", "Viewer")
        val ownSpot = Spot(
            id = 1L, latitude = 1.0, longitude = 2.0, createdAt = 1000L,
            description = "Own", tags = listOf("mural"), category = "graffiti", status = "active",
            photographer = "Viewer", ownerUid = "viewer-uid", isPublic = true
        )
        val alicePublic = Spot(
            id = 2L, latitude = 3.0, longitude = 4.0, createdAt = 2000L,
            description = "Alice Public", tags = listOf("mural"), category = "graffiti", status = "active",
            photographer = "Alice", ownerUid = "author-alice", isPublic = true, origin = net.maiatoday.tagspotter.core.model.SpotOrigin.PUBLIC_CACHE
        )
        val bobPublic = Spot(
            id = 3L, latitude = 5.0, longitude = 6.0, createdAt = 3000L,
            description = "Bob Public", tags = listOf("mural"), category = "sculpture", status = "active",
            photographer = "Bob", ownerUid = "author-bob", isPublic = true, origin = net.maiatoday.tagspotter.core.model.SpotOrigin.PUBLIC_CACHE
        )
        repository.setSpots(
            listOf(
                SpotDetails(ownSpot, emptyList(), emptyList()),
                SpotDetails(alicePublic, emptyList(), emptyList()),
                SpotDetails(bobPublic, emptyList(), emptyList())
            )
        )

        val viewModel = GalleryViewModel(
            repository, filterManager, settingsRepository, locationProvider, photoProcessor, FakeSyncManager(), authService
        )
        backgroundScope.launch(testDispatcher) { viewModel.spots.collect {} }
        backgroundScope.launch(testDispatcher) { viewModel.publicPhotographers.collect {} }

        // Both public photographers appear in publicPhotographers
        assertEquals(listOf("Alice", "Bob"), viewModel.publicPhotographers.value.map { it.displayName })
        assertEquals(setOf(1L, 2L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())

        // Hide Alice via photographer filter
        viewModel.toggleHiddenPublicAuthor("author-alice")
        assertEquals(setOf(1L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())
        assertTrue(viewModel.publicPhotographers.value.first { it.uid == "author-alice" }.isHidden)

        // Unhide Alice
        viewModel.clearHiddenPublicAuthors()
        assertEquals(setOf(1L, 2L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())

        // Multi-term search with photographer name + exclusion
        viewModel.setSearchQuery("mural alice")
        assertEquals(listOf(2L), viewModel.spots.value.map { it.spot.id })

        viewModel.setSearchQuery("mural -alice")
        assertEquals(setOf(1L, 3L), viewModel.spots.value.map { it.spot.id }.toSet())

        // Show Public Spots OFF overrides search & photographer filter
        viewModel.setSearchQuery("alice")
        assertEquals(listOf(2L), viewModel.spots.value.map { it.spot.id })
        viewModel.setShowPublicSpots(false)
        assertEquals(emptyList(), viewModel.spots.value.map { it.spot.id })
    }
}

open class FakeSyncManager : SyncManager {
    override val isSyncing = kotlinx.coroutines.flow.MutableStateFlow(false)
    open override suspend fun syncNow() {}
    override fun startRealtimeSync(userId: String) {}
    override fun stopRealtimeSync() {}
    open override suspend fun deleteSpot(uuid: String) {}
    open override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
    open override suspend fun importPackByCode(code: String): net.maiatoday.tagspotter.core.model.SharedPack = error("not implemented")
    open override suspend fun saveImportedPack(sharedPack: net.maiatoday.tagspotter.core.model.SharedPack) {}
}

class FakeGalleryAuthService(initialUser: FirebaseUserWrapper? = null) : AuthService {
    val userFlow = kotlinx.coroutines.flow.MutableStateFlow(initialUser)
    override val currentUserFlow = userFlow
    override val isGoogleSignInSupported: Boolean = false
    override suspend fun signInWithGoogle(idToken: String?): Result<Unit> = Result.success(Unit)
    override suspend fun signInWithEmailAndPassword(email: String, password: String): Result<Unit> = Result.success(Unit)
    override suspend fun signUpWithEmailAndPassword(email: String, password: String): Result<Unit> = Result.success(Unit)
    override suspend fun sendPasswordResetEmail(email: String): Result<Unit> = Result.success(Unit)
    override suspend fun signOut() { userFlow.value = null }
}

