package net.maiatoday.tagspotter.core.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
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
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository
import net.maiatoday.tagspotter.core.sync.SyncManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreetArtToolsTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun createSpot(
        uuid: String,
        title: String,
        artists: List<String>,
        lat: Double,
        lon: Double,
        tags: List<String> = listOf("mural", "graffiti"),
        category: String = "graffiti",
        artworkDate: String = "",
        createdAt: Long = 1000L,
        thumbnailPath: String = "https://images.streetart/$uuid-thumb.jpg",
        imagePath: String = "/data/images/$uuid.jpg",
        id: Long = 1L,
        ownerUid: String? = null,
        origin: SpotOrigin = SpotOrigin.OWN
    ): SpotDetails {
        return SpotDetails(
            spot = Spot(
                id = id,
                uuid = uuid,
                latitude = lat,
                longitude = lon,
                createdAt = createdAt,
                description = title,
                tags = tags,
                category = category,
                status = "active",
                artists = artists,
                artworkDate = artworkDate,
                ownerUid = ownerUid,
                origin = origin,
                isPublic = true
            ),
            images = listOf(
                SpotImage(
                    id = 1L,
                    spotId = id,
                    imagePath = imagePath,
                    thumbnailPath = thumbnailPath,
                    timestamp = createdAt,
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
        val savedSpots = mutableListOf<Spot>()
        override var activeUid: String? = null
        override fun getAllSpots(): Flow<List<SpotDetails>> = flowOf(spots)
        override fun getSpotsByCategory(category: String): Flow<List<SpotDetails>> = flowOf(emptyList())
        override fun getSpotById(id: Long): Flow<SpotDetails?> = flowOf(spots.find { it.spot.id == id })
        override suspend fun saveSpot(spot: Spot, imagePath: String, thumbnailPath: String, rating: Long, isMain: Boolean): Long {
            savedSpots.add(spot)
            return savedSpots.size.toLong()
        }
        override suspend fun addImageToSpot(spotId: Long, imagePath: String, thumbnailPath: String, timestamp: Long, rating: Long, isMain: Boolean): Long {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx < 0) return 0L
            val newId = (spots[idx].images.size + 1).toLong()
            spots[idx] = spots[idx].copy(
                images = spots[idx].images + SpotImage(id = newId, spotId = spotId, imagePath = imagePath, thumbnailPath = thumbnailPath, timestamp = timestamp)
            )
            return newId
        }
        override suspend fun addNoteToSpot(spotId: Long, noteText: String, timestamp: Long): Long {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx < 0) return 0L
            val newId = (spots[idx].notes.size + 1).toLong()
            spots[idx] = spots[idx].copy(
                notes = spots[idx].notes + SpotNote(id = newId, spotId = spotId, noteText = noteText, timestamp = timestamp)
            )
            return newId
        }
        override suspend fun updateSpotStatus(spotId: Long, status: String) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(status = status))
        }
        override suspend fun updateSpotCategory(spotId: Long, category: String) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(category = category))
        }
        override suspend fun updateSpotArtists(spotId: Long, artists: List<String>) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(artists = artists))
        }
        override suspend fun updateSpotPhotographer(spotId: Long, photographer: String) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(photographer = photographer))
        }
        override suspend fun updateSpotTags(spotId: Long, tags: List<String>) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(tags = tags))
        }
        override suspend fun updateSpotLocation(spotId: Long, latitude: Double, longitude: Double) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(latitude = latitude, longitude = longitude))
        }
        override suspend fun updateSpotDescription(spotId: Long, description: String) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(description = description))
        }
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
        override suspend fun updateSpotArtworkDate(spotId: Long, artworkDate: String) {
            val idx = spots.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spots[idx] = spots[idx].copy(spot = spots[idx].spot.copy(artworkDate = artworkDate))
        }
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
        private val publicSpots: List<SpotDetails>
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

    private val sampleSpots = listOf(
        createSpot("spot-1", "Neon Cyber Panther", listOf("Inkie"), -33.9249, 18.4241, listOf("stencil", "neon")),
        createSpot("spot-2", "District Six Memories", listOf("Falko One"), -33.9260, 18.4250, listOf("elephant", "heritage")),
        createSpot("spot-3", "Geometric Sunset", listOf("Inkie", "Faith47"), -33.9270, 18.4260, listOf("geometric", "abstract")),
        createSpot("spot-4", "Out of Town Far Away", listOf("Mak1one"), -34.5000, 19.5000, listOf("abstract"))
    )

    private fun createTools(): StreetArtTools {
        val repo = HybridSpotRepository(FakeSpotRepository(sampleSpots), FakeSyncManager(emptyList()))
        return StreetArtTools(repo)
    }

    @Test
    fun getNearbySpots_filtersByRadiusAndReturnsFormattedJson() = runTest {
        val tools = createTools()
        val jsonString = tools.getNearbySpots(-33.9250, 18.4240, radiusMeters = 500.0)
        val spots = json.decodeFromString<List<SpotSummaryDto>>(jsonString)

        assertTrue(spots.isNotEmpty())
        assertEquals(3, spots.size)
        assertTrue(spots.none { it.uuid == "spot-4" })
        assertEquals("Neon Cyber Panther", spots[0].title)
        assertEquals("Inkie", spots[0].artist)
        assertEquals("https://images.streetart/spot-1-thumb.jpg", spots[0].imageUrl)
    }

    @Test
    fun generateWalkingTour_createsSequencedStops() = runTest {
        val tools = createTools()
        val jsonString = tools.generateWalkingTour(-33.9250, 18.4240, maxStops = 2, maxMinutes = 30)
        val tour = json.decodeFromString<TourPlanDto>(jsonString)

        assertEquals("Urban Street Art Discovery", tour.tourTitle)
        assertEquals(30, tour.estimatedDurationMinutes)
        assertEquals(2, tour.stops.size)
        assertEquals(1, tour.stops[0].stopOrder)
        assertEquals(2, tour.stops[1].stopOrder)
        assertTrue(tour.totalDistanceMeters >= 400)
        assertTrue(tour.googleMapsUrl != null && tour.googleMapsUrl.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(tour.googleMapsUrl.contains("&origin=-33.925,18.424"))
        assertTrue(tour.googleMapsUrl.endsWith("&travelmode=walking"))
        assertEquals(1, tour.mobileBrowserUrls.size)
    }

    @Test
    fun getArtistBio_aggregatesMuralCountStylesAndStructuredArtworks() = runTest {
        val tools = createTools()
        val jsonString = tools.getArtistBio("Inkie")
        val bio = json.decodeFromString<ArtistBioDto>(jsonString)

        assertEquals("Inkie", bio.artistName)
        assertEquals(2, bio.muralCount)
        assertTrue(bio.knownStyles.contains("neon"))
        assertTrue(bio.knownStyles.contains("stencil"))
        assertEquals(2, bio.artworks.size)
        val panther = bio.artworks.first { it.spotId == "spot-1" }
        assertEquals("Neon Cyber Panther", panther.title)
        assertEquals("https://images.streetart/spot-1-thumb.jpg", panther.imageUrl)
        assertEquals(-33.9249, panther.latitude, 0.0001)
        assertEquals(18.4241, panther.longitude, 0.0001)
    }

    @Test
    fun getArtistBio_derivesActiveYearsFromArtworkDateAndCreatedAt() = runTest {
        val spots = listOf(
            createSpot(
                uuid = "spot-old",
                title = "Early Piece",
                artists = listOf("Volt"),
                lat = 52.5,
                lon = 13.4,
                artworkDate = "circa 2019",
                createdAt = 1_700_000_000_000L
            ),
            createSpot(
                uuid = "spot-new",
                title = "Recent Piece",
                artists = listOf("Volt"),
                lat = 52.51,
                lon = 13.41,
                artworkDate = "",
                // 2025-06-15T00:00:00Z
                createdAt = 1_749_945_600_000L
            )
        )
        val tools = StreetArtTools(HybridSpotRepository(FakeSpotRepository(spots), FakeSyncManager(emptyList())))

        val bio = json.decodeFromString<ArtistBioDto>(tools.getArtistBio("Volt"))
        assertEquals("2019-2025", bio.activeYears)

        // Single-year artist returns single year without range
        val singleSpot = listOf(
            createSpot(
                uuid = "spot-single",
                title = "Solo Mural",
                artists = listOf("Soloist"),
                lat = 52.5,
                lon = 13.4,
                artworkDate = "2024-05"
            )
        )
        val singleTools = StreetArtTools(HybridSpotRepository(FakeSpotRepository(singleSpot), FakeSyncManager(emptyList())))
        val singleBio = json.decodeFromString<ArtistBioDto>(singleTools.getArtistBio("Soloist"))
        assertEquals("2024", singleBio.activeYears)
    }

    @Test
    fun getArtistBio_tightMatchingPreventsShortNameFalsePositives() = runTest {
        val spots = listOf(
            createSpot("spot-blue", "Skyline", listOf("Blue Sky"), 52.5, 13.4, listOf("mural")),
            createSpot("spot-blu", "Concrete Giant", listOf("Blu (Italy)"), 52.51, 13.41, listOf("stencil"))
        )
        val tools = StreetArtTools(HybridSpotRepository(FakeSpotRepository(spots), FakeSyncManager(emptyList())))

        val bluBio = json.decodeFromString<ArtistBioDto>(tools.getArtistBio("Blu"))
        assertEquals(1, bluBio.muralCount)
        assertEquals("spot-blu", bluBio.artworks.single().spotId)

        // Short query with no exact or word-boundary match returns 0 spots
        val noMatchBio = json.decodeFromString<ArtistBioDto>(tools.getArtistBio("Sky"))
        assertEquals(1, noMatchBio.muralCount)
        val noSubstringBio = json.decodeFromString<ArtistBioDto>(tools.getArtistBio("Sk"))
        assertEquals(0, noSubstringBio.muralCount)
    }

    @Test
    fun getArtistBio_unknownArtistReturnsEmptyArtworksAndStyles() = runTest {
        val tools = createTools()
        val bio = json.decodeFromString<ArtistBioDto>(tools.getArtistBio("UnknownPhantom"))

        assertEquals(0, bio.muralCount)
        assertTrue(bio.artworks.isEmpty())
        assertTrue(bio.knownStyles.isEmpty())
        assertNull(bio.activeYears)
    }

    @Test
    fun getArtistBio_fallsBackToImagePathWhenThumbnailBlank() = runTest {
        val spots = listOf(
            createSpot(
                uuid = "spot-img-fallback",
                title = "Alley Ghost",
                artists = listOf("Ghost"),
                lat = 52.5,
                lon = 13.4,
                thumbnailPath = "",
                imagePath = "/local/ghost.jpg"
            )
        )
        val tools = StreetArtTools(HybridSpotRepository(FakeSpotRepository(spots), FakeSyncManager(emptyList())))
        val bio = json.decodeFromString<ArtistBioDto>(tools.getArtistBio("Ghost"))

        assertEquals("/local/ghost.jpg", bio.artworks.single().imageUrl)
    }

    @Test
    fun identifyMuralByPhoto_matchesKeywordsSuccessfully() = runTest {
        val tools = createTools()
        val jsonString = tools.identifyMuralByPhoto("I see an elephant and memories of district six")
        val result = json.decodeFromString<MuralIdentificationDto>(jsonString)

        assertTrue(result.matched)
        assertEquals("spot-2", result.spotId)
        assertEquals("Falko One", result.artist)
        assertTrue(result.confidenceScore > 0.0)
    }

    @Test
    fun identifyMuralByPhoto_returnsUnmatchedWhenNoKeywordsFound() = runTest {
        val tools = createTools()
        val jsonString = tools.identifyMuralByPhoto("flying spaceship in outer space with purple aliens")
        val result = json.decodeFromString<MuralIdentificationDto>(jsonString)

        assertFalse(result.matched)
        assertEquals(0.0, result.confidenceScore)
    }

    @Test
    fun saveNewSpot_validCategory_savesSpotAndReturnsConfirmation() = runTest {
        val fakeRepo = FakeSpotRepository(emptyList())
        val hybridRepo = HybridSpotRepository(fakeRepo, FakeSyncManager(emptyList()))
        val tools = StreetArtTools(hybridRepo)

        val jsonString = tools.saveNewSpot(
            title = "Bronze Panther Statue",
            category = "sculpture",
            latitude = 52.5200,
            longitude = 13.4050,
            artist = "Inkie",
            description = "A striking bronze panther",
            tags = listOf("metal", "outdoor"),
            imageUrl = "/images/panther.jpg"
        )
        val confirmation = json.decodeFromString<SavedSpotConfirmationDto>(jsonString)

        assertTrue(confirmation.isSaved)
        assertEquals("Bronze Panther Statue", confirmation.title)
        assertEquals("sculpture", confirmation.category)
        assertTrue(confirmation.uuid.isNotBlank())

        assertEquals(1, fakeRepo.savedSpots.size)
        val saved = fakeRepo.savedSpots.first()
        assertTrue(saved.description.contains("Bronze Panther Statue"))
        assertTrue(saved.description.contains("A striking bronze panther"))
        assertEquals("sculpture", saved.category)
        assertEquals(listOf("Inkie"), saved.artists)
        assertEquals(listOf("metal", "outdoor"), saved.tags)
    }

    @Test
    fun saveNewSpot_streetArtStyle_mapsToGraffitiAndAppendsToTags() = runTest {
        val fakeRepo = FakeSpotRepository(emptyList())
        val hybridRepo = HybridSpotRepository(fakeRepo, FakeSyncManager(emptyList()))
        val tools = StreetArtTools(hybridRepo)

        val jsonString = tools.saveNewSpot(
            title = "Cosmic Alley Piece",
            category = "mural",
            latitude = 52.5100,
            longitude = 13.4000,
            artist = "Falko One",
            tags = listOf("colorful", "elephant")
        )
        val confirmation = json.decodeFromString<SavedSpotConfirmationDto>(jsonString)

        assertTrue(confirmation.isSaved)
        assertEquals("Cosmic Alley Piece", confirmation.title)
        assertEquals("graffiti", confirmation.category)

        assertEquals(1, fakeRepo.savedSpots.size)
        val saved = fakeRepo.savedSpots.first()
        assertEquals("graffiti", saved.category)
        assertTrue(saved.tags.contains("mural"))
        assertTrue(saved.tags.contains("elephant"))
    }

    @Test
    fun getNearbySpots_fallsBackToLocationProviderWhenCoordinatesAreZero() = runTest {
        val fakeLocationProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = -33.9250, longitude = 18.4240, isFallback = false)
        }
        val repo = HybridSpotRepository(FakeSpotRepository(sampleSpots), FakeSyncManager(emptyList()))
        val tools = StreetArtTools(repo, fakeLocationProvider)

        val jsonString = tools.getNearbySpots(latitude = 0.0, longitude = 0.0, radiusMeters = 500.0)
        val spots = json.decodeFromString<List<SpotSummaryDto>>(jsonString)

        assertEquals(3, spots.size)
        assertEquals("Neon Cyber Panther", spots[0].title)
    }

    @Test
    fun generateWalkingTour_fallsBackToLocationProviderWhenCoordinatesAreZero() = runTest {
        val fakeLocationProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = -33.9250, longitude = 18.4240, isFallback = false)
        }
        val repo = HybridSpotRepository(FakeSpotRepository(sampleSpots), FakeSyncManager(emptyList()))
        val tools = StreetArtTools(repo, fakeLocationProvider)

        val jsonString = tools.generateWalkingTour(latitude = 0.0, longitude = 0.0, maxStops = 2, maxMinutes = 30)
        val tour = json.decodeFromString<TourPlanDto>(jsonString)

        assertEquals(2, tour.stops.size)
        assertEquals("spot-1", tour.stops[0].spotId)
    }

    @Test
    fun saveNewSpot_fallsBackToLocationProviderWhenCoordinatesAreZero() = runTest {
        val fakeLocationProvider = object : LocationProvider {
            override suspend fun getCurrentLocation(): LocationData =
                LocationData(latitude = 52.5200, longitude = 13.4050, isFallback = false)
        }
        val fakeRepo = FakeSpotRepository(emptyList())
        val hybridRepo = HybridSpotRepository(fakeRepo, FakeSyncManager(emptyList()))
        val tools = StreetArtTools(hybridRepo, fakeLocationProvider)

        tools.saveNewSpot(
            title = "GPS Fallback Mural",
            category = "graffiti",
            latitude = 0.0,
            longitude = 0.0
        )

        assertEquals(1, fakeRepo.savedSpots.size)
        assertEquals(52.5200, fakeRepo.savedSpots.first().latitude, 0.0001)
        assertEquals(13.4050, fakeRepo.savedSpots.first().longitude, 0.0001)
    }

    @Test
    fun updateExistingSpot_updatesOwnedSpotAndAttachesPhoto() = runTest {
        val owned = createSpot(
            uuid = "owned-spot",
            title = "Neon Panther",
            artists = listOf("Inkie"),
            lat = 52.52,
            lon = 13.40,
            tags = listOf("stencil"),
            id = 42L,
            ownerUid = "user-1"
        )
        val fakeRepo = FakeSpotRepository(listOf(owned)).apply { activeUid = "user-1" }
        val tools = StreetArtTools(HybridSpotRepository(fakeRepo, FakeSyncManager(emptyList())))

        val resultJson = tools.updateExistingSpot(
            spotUuid = "owned-spot",
            title = "Neon Cyber Panther",
            description = "Repainted in 2025 with extra chrome highlights.",
            artist = "Faith47",
            tags = listOf("chrome"),
            artworkDate = "2025",
            imagePath = "/photos/panther-2.jpg",
            thumbnailPath = "/thumbs/panther-2.jpg"
        )
        val result = json.decodeFromString<UpdateSpotResultDto>(resultJson)

        assertTrue(result.updated)
        assertTrue(result.imageAdded)
        assertNull(result.errorReason)
        assertTrue(result.updatedFields.containsAll(listOf("description", "artists", "tags", "artworkDate", "image")))

        val updated = fakeRepo.spots.single()
        assertEquals("Neon Cyber Panther\nRepainted in 2025 with extra chrome highlights.", updated.spot.description)
        assertEquals(listOf("Inkie", "Faith47"), updated.spot.artists)
        assertEquals(listOf("stencil", "chrome"), updated.spot.tags)
        assertEquals("2025", updated.spot.artworkDate)
        assertEquals(2, updated.images.size)
        assertEquals("/photos/panther-2.jpg", updated.images.last().imagePath)
    }

    @Test
    fun updateExistingSpot_rejectsNonOwnedSpot() = runTest {
        val otherSpot = createSpot(
            uuid = "someone-elses-spot",
            title = "Public Mural",
            artists = listOf("Banksy"),
            lat = 52.52,
            lon = 13.40,
            id = 7L,
            ownerUid = "user-2",
            origin = SpotOrigin.PUBLIC_CACHE
        )
        val fakeRepo = FakeSpotRepository(listOf(otherSpot)).apply { activeUid = "user-1" }
        val tools = StreetArtTools(HybridSpotRepository(fakeRepo, FakeSyncManager(emptyList())))

        val nearby = json.decodeFromString<List<SpotSummaryDto>>(tools.getNearbySpots(52.52, 13.40, 500.0))
        assertFalse(nearby.single().isEditable)

        val resultJson = tools.updateExistingSpot(spotUuid = "someone-elses-spot", artist = "Wrong Artist")
        val result = json.decodeFromString<UpdateSpotResultDto>(resultJson)

        assertFalse(result.updated)
        assertNotNull(result.errorReason)
        assertTrue(result.errorReason.contains("own", ignoreCase = true))
        assertEquals(listOf("Banksy"), fakeRepo.spots.single().spot.artists)
    }

    @Test
    fun addNoteToSpot_addsNoteForOwnerAndRejectsNonOwner() = runTest {
        val owned = createSpot("owned-note-spot", "Alley Fox", listOf("ROA"), 52.5, 13.4, id = 11L, ownerUid = "user-1")
        val other = createSpot("other-note-spot", "Other Fox", listOf("ROA"), 52.5, 13.4, id = 12L, ownerUid = "user-2")
        val fakeRepo = FakeSpotRepository(listOf(owned, other)).apply { activeUid = "user-1" }
        val tools = StreetArtTools(HybridSpotRepository(fakeRepo, FakeSyncManager(emptyList())))

        val okResult = json.decodeFromString<AddNoteResultDto>(
            tools.addNoteToSpot(spotUuid = "owned-note-spot", noteText = "Commissioned for Urban Nation.")
        )
        assertTrue(okResult.added)
        assertNotNull(okResult.noteId)
        assertNull(okResult.errorReason)
        assertEquals(1, fakeRepo.spots.first { it.spot.uuid == "owned-note-spot" }.notes.size)

        val deniedResult = json.decodeFromString<AddNoteResultDto>(
            tools.addNoteToSpot(spotUuid = "other-note-spot", noteText = "Should not save")
        )
        assertFalse(deniedResult.added)
        assertNotNull(deniedResult.errorReason)
        assertEquals(0, fakeRepo.spots.first { it.spot.uuid == "other-note-spot" }.notes.size)
    }

    @Test
    fun resolvePrimaryImageUrl_fallsBackToRemoteThumbnailAndImagePathAcrossTools() = runTest {
        val syncedSpot = SpotDetails(
            spot = Spot(
                id = 99L,
                uuid = "mini-diorama",
                latitude = 52.52,
                longitude = 13.40,
                createdAt = 1000L,
                description = "Mini Diorama",
                tags = listOf("miniature", "diorama"),
                category = "sculpture",
                status = "active",
                artists = listOf("TinyArtist"),
                isPublic = true
            ),
            images = listOf(
                SpotImage(
                    id = 1L,
                    spotId = 99L,
                    imagePath = "/data/user/0/net.maiatoday.tagspotter/files/mini.jpg",
                    thumbnailPath = "/data/user/0/net.maiatoday.tagspotter/files/thumbs/mini.jpg",
                    remoteThumbnailUrl = "https://storage.googleapis.com/spots/mini-diorama.jpg",
                    timestamp = 1000L,
                    isMain = true
                )
            ),
            notes = emptyList()
        )
        val tools = StreetArtTools(HybridSpotRepository(FakeSpotRepository(listOf(syncedSpot)), FakeSyncManager(emptyList())))

        val nearby = json.decodeFromString<List<SpotSummaryDto>>(tools.getNearbySpots(52.52, 13.40, 500.0))
        assertEquals("https://storage.googleapis.com/spots/mini-diorama.jpg", nearby.single().imageUrl)

        val tour = json.decodeFromString<TourPlanDto>(tools.generateWalkingTour(52.52, 13.40, maxStops = 1))
        assertEquals("https://storage.googleapis.com/spots/mini-diorama.jpg", tour.stops.single().imageUrl)

        val identified = json.decodeFromString<MuralIdentificationDto>(tools.identifyMuralByPhoto("mini diorama sculpture", 52.52, 13.40))
        assertTrue(identified.matched)
        assertEquals("https://storage.googleapis.com/spots/mini-diorama.jpg", identified.imageUrl)
    }

    @Test
    fun createGoogleMapsWalkingRoute_buildsOrderedWalkingUrlAndReportsMissingSpots() = runTest {
        val tools = createTools()
        val responseJson = tools.createGoogleMapsWalkingRoute(
            spotIds = listOf("spot-2", "missing-id", "spot-1"),
            tourTitle = "Cape Town Mini Walk"
        )
        val result = json.decodeFromString<GoogleMapsRouteResultDto>(responseJson)

        assertTrue(result.success)
        assertEquals("Cape Town Mini Walk", result.tourTitle)
        assertEquals(2, result.stopCount)
        assertEquals(listOf("spot-2", "spot-1"), result.stops.map { it.spotId })
        assertEquals(listOf("missing-id"), result.missingSpotIds)
        val url = result.googleMapsUrl
        assertTrue(url != null && url.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(url.contains("&destination=-33.9249,18.4241"))
        assertTrue(url.contains("&waypoints=-33.926,18.425"))
        assertTrue(url.endsWith("&travelmode=walking"))
    }

    @Test
    fun createGoogleMapsWalkingRoute_splitsOversizedRouteIntoMultipleLegsWithoutDroppingStops() = runTest {
        val twelveSpots = (1..12).map { i ->
            createSpot("spot-$i", "Mural #$i", listOf("Artist $i"), 52.5 + i * 0.001, 13.4 + i * 0.001, listOf("mural"))
        }
        val tools = StreetArtTools(HybridSpotRepository(FakeSpotRepository(twelveSpots), FakeSyncManager(emptyList())))
        val result = json.decodeFromString<GoogleMapsRouteResultDto>(
            tools.createGoogleMapsWalkingRoute(
                spotIds = (1..12).map { "spot-$it" },
                tourTitle = "Big Berlin Walk"
            )
        )

        assertTrue(result.success)
        assertTrue(result.isSplitRoute)
        assertEquals(null, result.googleMapsUrl)
        assertEquals(2, result.googleMapsUrls.size)
        assertEquals(3, result.mobileBrowserUrls.size)
        assertEquals(12, result.stopCount)
    }

    @Test
    fun createGoogleMapsWalkingRoute_failsWhenNoSpotsMatch() = runTest {
        val tools = createTools()
        val result = json.decodeFromString<GoogleMapsRouteResultDto>(
            tools.createGoogleMapsWalkingRoute(spotIds = listOf("does-not-exist"))
        )

        assertFalse(result.success)
        assertEquals(null, result.googleMapsUrl)
        assertEquals(listOf("does-not-exist"), result.missingSpotIds)
    }

    @Test
    fun toTools_generatesExpectedAdkTools() {
        val tools = createTools()
        val adkTools = tools.toTools()

        assertEquals(8, adkTools.size)
        val toolNames = adkTools.map { it.name }.toSet()
        assertTrue(toolNames.contains("getNearbySpots"))
        assertTrue(toolNames.contains("generateWalkingTour"))
        assertTrue(toolNames.contains("createGoogleMapsWalkingRoute"))
        assertTrue(toolNames.contains("getArtistBio"))
        assertTrue(toolNames.contains("identifyMuralByPhoto"))
        assertTrue(toolNames.contains("saveNewSpot"))
        assertTrue(toolNames.contains("updateExistingSpot"))
        assertTrue(toolNames.contains("addNoteToSpot"))
    }
}
