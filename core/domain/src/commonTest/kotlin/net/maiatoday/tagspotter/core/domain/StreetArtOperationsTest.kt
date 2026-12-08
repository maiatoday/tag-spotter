package net.maiatoday.tagspotter.core.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import net.maiatoday.tagspotter.core.database.SpotRepository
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
import net.maiatoday.tagspotter.core.sync.SpotMutationResult
import net.maiatoday.tagspotter.core.sync.SyncManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreetArtOperationsTest {

    private fun createSpot(
        uuid: String,
        title: String,
        artists: List<String> = listOf("Inkie"),
        lat: Double = 52.5200,
        lon: Double = 13.4050,
        tags: List<String> = listOf("mural"),
        isPublic: Boolean = true,
        ownerUid: String? = null,
        origin: SpotOrigin = SpotOrigin.OWN,
        id: Long = 1L,
        imagePath: String = "/data/user/0/net.maiatoday.tagspotter/files/$uuid.jpg",
        thumbnailPath: String = "/data/user/0/net.maiatoday.tagspotter/files/thumbs/$uuid.jpg",
        remoteThumbnailUrl: String = ""
    ): SpotDetails {
        return SpotDetails(
            spot = Spot(
                id = id,
                uuid = uuid,
                latitude = lat,
                longitude = lon,
                createdAt = 1_700_000_000_000L,
                description = title,
                tags = tags,
                category = "graffiti",
                status = "active",
                artists = artists,
                ownerUid = ownerUid,
                origin = origin,
                isPublic = isPublic
            ),
            images = listOf(
                SpotImage(
                    id = 1L,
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
    }

    private class FakeSpotRepository(
        initialSpots: List<SpotDetails>
    ) : SpotRepository {
        val spots = initialSpots.toMutableList()
        override var activeUid: String? = null
        override fun getAllSpots(): Flow<List<SpotDetails>> = flowOf(spots)
        override fun getSpotsByCategory(category: String): Flow<List<SpotDetails>> = flowOf(emptyList())
        override fun getSpotById(id: Long): Flow<SpotDetails?> = flowOf(spots.find { it.spot.id == id })
        override suspend fun saveSpot(spot: Spot, imagePath: String, thumbnailPath: String, rating: Long, isMain: Boolean): Long {
            val newId = (spots.size + 1).toLong()
            spots.add(SpotDetails(spot.copy(id = newId), emptyList(), emptyList()))
            return newId
        }
        override suspend fun addImageToSpot(spotId: Long, imagePath: String, thumbnailPath: String, timestamp: Long, rating: Long, isMain: Boolean): Long = 1L
        override suspend fun addNoteToSpot(spotId: Long, noteText: String, timestamp: Long): Long {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx < 0) return 0L
            val newId = (spots[idx].notes.size + 1).toLong()
            spots[idx] = spots[idx].copy(
                notes = spots[idx].notes + SpotNote(id = newId, spotId = spotId, noteText = noteText, timestamp = timestamp)
            )
            return newId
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

    private class FakeSyncManager(
        private val publicSpots: List<SpotDetails> = emptyList()
    ) : SyncManager {
        override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun syncNow() {}
        override fun startRealtimeSync(userId: String) {}
        override fun stopRealtimeSync() {}
        override suspend fun deleteSpot(uuid: String) {}
        override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
        override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
        override suspend fun saveImportedPack(sharedPack: SharedPack) {}
        override suspend fun fetchPublicSpots(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<SpotDetails> = publicSpots
    }

    private class FakeSettingsRepository(
        initialHomeCity: String = "Berlin"
    ) : SettingsRepository {
        private val _themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        private val _homeCity = MutableStateFlow(initialHomeCity)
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
    }

    @Test
    fun includePrivateSpotsFalse_filtersOutPrivateSpotsAcrossReadOperations() = runTest {
        val publicSpot = createSpot(
            uuid = "pub-1",
            title = "Public Panther",
            artists = listOf("Inkie"),
            lat = 52.5200,
            lon = 13.4050,
            tags = listOf("panther", "neon"),
            isPublic = true,
            id = 1L,
            remoteThumbnailUrl = "https://cdn.example.com/pub-1.jpg"
        )
        val privateSpot = createSpot(
            uuid = "priv-1",
            title = "Private Panther Sketch",
            artists = listOf("Inkie"),
            lat = 52.5201,
            lon = 13.4051,
            tags = listOf("panther", "secret"),
            isPublic = false,
            id = 2L
        )
        val ops = StreetArtOperations(
            hybridSpotRepository = HybridSpotRepository(
                FakeSpotRepository(listOf(publicSpot, privateSpot)),
                FakeSyncManager()
            )
        )

        // getNearbySpots
        val publicNearby = ops.getNearbySpots(52.5200, 13.4050, 500.0, includePrivateSpots = false)
        assertEquals(listOf("pub-1"), publicNearby.spots.map { it.uuid })
        val allNearby = ops.getNearbySpots(52.5200, 13.4050, 500.0, includePrivateSpots = true)
        assertEquals(2, allNearby.spots.size)

        // generateWalkingTour
        val publicTour = ops.generateWalkingTour(52.5200, 13.4050, maxStops = 4, includePrivateSpots = false)
        assertEquals(listOf("pub-1"), publicTour.stops.map { it.spotId })

        // createGoogleMapsWalkingRoute
        val publicRoute = ops.createGoogleMapsWalkingRoute(
            spotIds = listOf("pub-1", "priv-1"),
            includePrivateSpots = false
        )
        assertTrue(publicRoute.success)
        assertEquals(listOf("pub-1"), publicRoute.stops.map { it.spotId })
        assertEquals(listOf("priv-1"), publicRoute.missingSpotIds)

        // getArtistBio
        val publicBio = ops.getArtistBio("Inkie", includePrivateSpots = false)
        assertEquals(1, publicBio.muralCount)
        assertEquals(listOf("pub-1"), publicBio.artworks.map { it.spotId })

        // identifyMuralByPhoto
        val publicIdentified = ops.identifyMuralByPhoto("secret sketch", 52.5200, 13.4050, includePrivateSpots = false)
        assertFalse(publicIdentified.matched)

        // getSpotByUuid
        assertNull(ops.getSpotByUuid("priv-1", includePrivateSpots = false))
        assertNotNull(ops.getSpotByUuid("priv-1", includePrivateSpots = true))
        assertNotNull(ops.getSpotByUuid("pub-1", includePrivateSpots = false))
    }

    @Test
    fun fallbackToHomeCity_resolvesConfiguredHomeCityWhenGpsIsNull() = runTest {
        val tokyoSpot = createSpot(
            uuid = "tokyo-1",
            title = "Shibuya Dragon",
            lat = 35.6762,
            lon = 139.6503,
            isPublic = true,
            id = 1L
        )
        val nullLocationProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData? = null
        }
        val settings = FakeSettingsRepository(initialHomeCity = "Tokyo")
        val ops = StreetArtOperations(
            hybridSpotRepository = HybridSpotRepository(FakeSpotRepository(listOf(tokyoSpot)), FakeSyncManager()),
            locationProvider = nullLocationProvider,
            settingsRepository = settings
        )

        val nearby = ops.getNearbySpots(
            latitude = null,
            longitude = null,
            radiusMeters = 1000.0,
            fallbackToHomeCity = true
        )
        assertEquals("Tokyo", nearby.usedFallbackCity)
        assertEquals(listOf("tokyo-1"), nearby.spots.map { it.uuid })

        val tour = ops.generateWalkingTour(
            latitude = null,
            longitude = null,
            maxStops = 2,
            fallbackToHomeCity = true
        )
        assertEquals("Tokyo", tour.usedFallbackCity)
        assertEquals(listOf("tokyo-1"), tour.stops.map { it.spotId })

        // Explicit coordinates do NOT trigger fallback city
        val explicitNearby = ops.getNearbySpots(
            latitude = 35.6762,
            longitude = 139.6503,
            radiusMeters = 1000.0,
            fallbackToHomeCity = true
        )
        assertNull(explicitNearby.usedFallbackCity)
        assertEquals(1, explicitNearby.spots.size)
    }

    @Test
    fun fallbackToHomeCity_defaultsToBerlinWhenSettingsMissingOrUnknown() = runTest {
        val berlinSpot = createSpot(
            uuid = "berlin-1",
            title = "East Side Mural",
            lat = 52.5200,
            lon = 13.4050,
            isPublic = true,
            id = 1L
        )
        val ops = StreetArtOperations(
            hybridSpotRepository = HybridSpotRepository(FakeSpotRepository(listOf(berlinSpot)), FakeSyncManager()),
            locationProvider = null,
            settingsRepository = FakeSettingsRepository(initialHomeCity = "UnknownPlace")
        )

        val nearby = ops.getNearbySpots(fallbackToHomeCity = true)
        assertEquals("Berlin", nearby.usedFallbackCity)
        assertEquals(listOf("berlin-1"), nearby.spots.map { it.uuid })
    }

    @Test
    fun resolvePublicImageUrl_rejectsLocalPathsAndReturnsOnlyHttpUrls() {
        val localOnly = createSpot(
            uuid = "local-only",
            title = "Local Photo",
            imagePath = "/data/user/0/net.maiatoday.tagspotter/files/photo.jpg",
            thumbnailPath = "file:///data/user/0/net.maiatoday.tagspotter/files/thumb.jpg",
            remoteThumbnailUrl = ""
        )
        assertNull(StreetArtOperations.resolvePublicImageUrl(localOnly))

        val contentUriOnly = createSpot(
            uuid = "content-only",
            title = "Content URI",
            imagePath = "content://media/external/images/media/42",
            thumbnailPath = "data:image/jpeg;base64,abc123",
            remoteThumbnailUrl = ""
        )
        assertNull(StreetArtOperations.resolvePublicImageUrl(contentUriOnly))

        val withRemote = createSpot(
            uuid = "remote-thumb",
            title = "Synced Photo",
            imagePath = "/data/user/0/net.maiatoday.tagspotter/files/photo.jpg",
            thumbnailPath = "/data/user/0/net.maiatoday.tagspotter/files/thumb.jpg",
            remoteThumbnailUrl = "https://storage.googleapis.com/spots/photo.jpg"
        )
        assertEquals(
            "https://storage.googleapis.com/spots/photo.jpg",
            StreetArtOperations.resolvePublicImageUrl(withRemote)
        )

        val httpThumb = createSpot(
            uuid = "http-thumb",
            title = "HTTP Photo",
            imagePath = "/local/img.jpg",
            thumbnailPath = "http://cdn.example.com/thumb.jpg",
            remoteThumbnailUrl = ""
        )
        assertEquals(
            "http://cdn.example.com/thumb.jpg",
            StreetArtOperations.resolvePublicImageUrl(httpThumb)
        )
    }

    @Test
    fun addNoteToSpot_requireSignedInOwner_rejectsSignedOutAndNonOwnedAndAllowsOwner() = runTest {
        val ownedSpot = createSpot(
            uuid = "owned-spot",
            title = "My Mural",
            ownerUid = "user-1",
            origin = SpotOrigin.OWN,
            id = 10L
        )
        val unownedLocalSpot = createSpot(
            uuid = "unowned-local",
            title = "Local Draft",
            ownerUid = null,
            origin = SpotOrigin.OWN,
            id = 11L
        )
        val otherUserSpot = createSpot(
            uuid = "other-spot",
            title = "Other Mural",
            ownerUid = "user-2",
            origin = SpotOrigin.OWN,
            id = 12L
        )
        val fakeRepo = FakeSpotRepository(listOf(ownedSpot, unownedLocalSpot, otherUserSpot))
        val ops = StreetArtOperations(HybridSpotRepository(fakeRepo, FakeSyncManager()))

        // Signed out -> rejected even for unowned local spot when requireSignedInOwner = true
        fakeRepo.activeUid = null
        assertEquals(
            SpotMutationResult.NotOwner,
            ops.addNoteToSpot("unowned-local", "Note while signed out", requireSignedInOwner = true)
        )
        assertEquals(
            SpotMutationResult.NotOwner,
            ops.addNoteToSpot("owned-spot", "Note while signed out", requireSignedInOwner = true)
        )

        // Signed in as user-1 -> unowned local spot and other user's spot are rejected under strict owner check
        fakeRepo.activeUid = "user-1"
        assertEquals(
            SpotMutationResult.NotOwner,
            ops.addNoteToSpot("unowned-local", "Unowned note", requireSignedInOwner = true)
        )
        assertEquals(
            SpotMutationResult.NotOwner,
            ops.addNoteToSpot("other-spot", "Other user note", requireSignedInOwner = true)
        )

        // Unknown UUID while signed in -> NotFound
        assertEquals(
            SpotMutationResult.NotFound,
            ops.addNoteToSpot("missing-uuid", "Missing note", requireSignedInOwner = true)
        )

        // Blank note -> ValidationError
        assertIs<SpotMutationResult.ValidationError>(
            ops.addNoteToSpot("owned-spot", "   ", requireSignedInOwner = true)
        )

        // Signed-in owner of OWN spot -> Success
        val success = ops.addNoteToSpot("owned-spot", "Fresh coat of paint in 2026.", requireSignedInOwner = true)
        val ok = assertIs<SpotMutationResult.Success>(success)
        assertEquals("owned-spot", ok.spotUuid)
        assertNotNull(ok.noteId)
        assertEquals(1, fakeRepo.spots.first { it.spot.uuid == "owned-spot" }.notes.size)
    }
}
