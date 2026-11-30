package net.maiatoday.tagspotter.core.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.model.LoadedPack
import net.maiatoday.tagspotter.core.model.SharedPack
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotImage
import net.maiatoday.tagspotter.core.model.SpotNote
import net.maiatoday.tagspotter.core.model.SpotOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HybridSpotRepositoryTest {

    private fun createSpotDetail(
        uuid: String,
        lat: Double,
        lon: Double,
        isPublic: Boolean = true,
        localPath: String = "",
        remoteThumbnailUrl: String = ""
    ): SpotDetails {
        return SpotDetails(
            spot = Spot(
                uuid = uuid,
                latitude = lat,
                longitude = lon,
                createdAt = 1000L,
                description = "Spot $uuid",
                tags = listOf("graffiti"),
                category = "graffiti",
                status = "active",
                isPublic = isPublic
            ),
            images = if (localPath.isNotEmpty() || remoteThumbnailUrl.isNotEmpty()) {
                listOf(
                    SpotImage(
                        id = 1L,
                        spotId = 1L,
                        imagePath = localPath,
                        thumbnailPath = remoteThumbnailUrl,
                        timestamp = 1000L,
                        uuid = "img-$uuid"
                    )
                )
            } else {
                emptyList()
            },
            notes = emptyList()
        )
    }

    private class TestSpotRepository(
        initialSpots: List<SpotDetails>
    ) : SpotRepository {
        val spotsList = initialSpots.toMutableList()
        override var activeUid: String? = null
        override fun getAllSpots(): Flow<List<SpotDetails>> = flowOf(spotsList)
        override fun getSpotsByCategory(category: String): Flow<List<SpotDetails>> = flowOf(emptyList())
        override fun getSpotById(id: Long): Flow<SpotDetails?> = flowOf(spotsList.find { it.spot.id == id })
        override suspend fun saveSpot(spot: Spot, imagePath: String, thumbnailPath: String, rating: Long, isMain: Boolean): Long {
            val id = if (spot.id != 0L) spot.id else (spotsList.size + 1).toLong()
            val saved = spot.copy(id = id)
            spotsList.add(
                SpotDetails(
                    spot = saved,
                    images = if (imagePath.isNotEmpty() || thumbnailPath.isNotEmpty()) {
                        listOf(SpotImage(id = 1L, spotId = id, imagePath = imagePath, thumbnailPath = thumbnailPath, timestamp = 1000L))
                    } else emptyList(),
                    notes = emptyList()
                )
            )
            return id
        }
        override suspend fun addImageToSpot(spotId: Long, imagePath: String, thumbnailPath: String, timestamp: Long, rating: Long, isMain: Boolean): Long {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx < 0) return 0L
            val newId = (spotsList[idx].images.size + 1).toLong()
            val newImg = SpotImage(id = newId, spotId = spotId, imagePath = imagePath, thumbnailPath = thumbnailPath, timestamp = timestamp, rating = rating, isMain = isMain)
            spotsList[idx] = spotsList[idx].copy(images = spotsList[idx].images + newImg)
            return newId
        }
        override suspend fun addNoteToSpot(spotId: Long, noteText: String, timestamp: Long): Long {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx < 0) return 0L
            val newId = (spotsList[idx].notes.size + 1).toLong()
            val newNote = SpotNote(id = newId, spotId = spotId, noteText = noteText, timestamp = timestamp)
            spotsList[idx] = spotsList[idx].copy(notes = spotsList[idx].notes + newNote)
            return newId
        }
        override suspend fun updateSpotStatus(spotId: Long, status: String) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(status = status))
        }
        override suspend fun updateSpotCategory(spotId: Long, category: String) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(category = category))
        }
        override suspend fun updateSpotArtists(spotId: Long, artists: List<String>) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(artists = artists))
        }
        override suspend fun updateSpotPhotographer(spotId: Long, photographer: String) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(photographer = photographer))
        }
        override suspend fun updateSpotTags(spotId: Long, tags: List<String>) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(tags = tags))
        }
        override suspend fun updateSpotLocation(spotId: Long, latitude: Double, longitude: Double) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(latitude = latitude, longitude = longitude))
        }
        override suspend fun updateSpotDescription(spotId: Long, description: String) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(description = description))
        }
        override suspend fun deleteSpot(spotDetails: SpotDetails) {}
        override fun getRecentCustomTags(predefinedTags: Set<String>): Flow<List<String>> = flowOf(emptyList())
        override suspend fun loadTestData() {}
        override suspend fun unloadTestData() {}
        override suspend fun saveSpotDetails(spotDetails: SpotDetails): Long = 0L
        override suspend fun importSpots(spots: List<SpotDetails>): Int = 0
        override suspend fun importPack(packFilePath: String, filesDir: String, cacheDir: String, currentPhotographerName: String, createThumbnail: suspend (String) -> String?): Int = 0
        override suspend fun updateSpotStarred(spotId: Long, isStarred: Boolean) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) {
                spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(isStarred = isStarred))
            }
        }
        override suspend fun updateSpotPublic(spotId: Long, isPublic: Boolean) {}
        override suspend fun getStarredSpots(): List<Spot> = emptyList()
        override suspend fun getStarredSpotsCount(): Int = 0
        override suspend fun setMainImage(spotId: Long, imageId: Long) {}
        override suspend fun deleteImage(image: SpotImage) {}
        override suspend fun updateImageRating(imageId: Long, rating: Long) {}
        override suspend fun updateSpotArtworkDate(spotId: Long, artworkDate: String) {
            val idx = spotsList.indexOfFirst { it.spot.id == spotId }
            if (idx >= 0) spotsList[idx] = spotsList[idx].copy(spot = spotsList[idx].spot.copy(artworkDate = artworkDate))
        }
        override suspend fun deleteNote(noteId: Long) {}
        override suspend fun updateNote(noteId: Long, noteText: String) {}
        override suspend fun getUnsyncedSpots(): List<SpotDetails> = emptyList()
        override suspend fun markSpotAsSynced(spotUuid: String) {}
        override suspend fun saveSyncedSpot(spotDetails: SpotDetails) {}
        override suspend fun updateImageRemoteUrl(imageId: Long, remoteUrl: String) {}
        override suspend fun savePublicSpot(spotDetails: SpotDetails) {}
        override suspend fun pruneRemovedPublicSpots(activePublicUuids: Set<String>) {}
        override fun getPublicSpotsByAuthor(ownerUid: String): Flow<List<SpotDetails>> = flowOf(emptyList())
        override suspend fun adoptLocalSpots(userUid: String, backup: Boolean) {}
        override suspend fun clearUserCache(userUid: String) {}
        override suspend fun saveImportedSpot(spotDetails: SpotDetails) {
            val id = if (spotDetails.spot.id != 0L) spotDetails.spot.id else (spotsList.size + 1).toLong()
            spotsList.add(spotDetails.copy(spot = spotDetails.spot.copy(id = id)))
        }
        override fun getAllLoadedPacks(): Flow<List<LoadedPack>> = flowOf(emptyList())
        override suspend fun saveLoadedPack(pack: LoadedPack) {}
        override suspend fun deleteLoadedPack(packId: String) {}
    }

    private class TestSyncManager(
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

        override suspend fun fetchPublicSpots(
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double
        ): List<SpotDetails> {
            return publicSpots.filter { detail ->
                detail.spot.latitude in minLat..maxLat &&
                detail.spot.longitude in minLon..maxLon
            }
        }
    }

    @Test
    fun testGetNearbySpotsMergesAndDeduplicates() = runTest {
        // Base coordinate: Milan Duomo (45.4642, 9.1900)
        val localSpot = createSpotDetail(
            uuid = "spot-local-only",
            lat = 45.4640,
            lon = 9.1910,
            localPath = "/local/path/1.jpg"
        )
        val duplicateLocal = createSpotDetail(
            uuid = "spot-shared",
            lat = 45.4645,
            lon = 9.1905,
            localPath = "/local/path/shared.jpg",
            remoteThumbnailUrl = ""
        )
        val duplicateRemote = createSpotDetail(
            uuid = "spot-shared",
            lat = 45.4645,
            lon = 9.1905,
            localPath = "",
            remoteThumbnailUrl = "https://storage.googleapis.com/public_spots/shared.jpg"
        )
        val remoteSpot = createSpotDetail(
            uuid = "spot-remote-only",
            lat = 45.4650,
            lon = 9.1920,
            remoteThumbnailUrl = "https://storage.googleapis.com/public_spots/remote.jpg"
        )
        val farSpot = createSpotDetail(
            uuid = "spot-far",
            lat = 48.8566,
            lon = 2.3522 // Paris (> 600km away)
        )

        val localRepo = TestSpotRepository(listOf(localSpot, duplicateLocal))
        val syncManager = TestSyncManager(listOf(duplicateRemote, remoteSpot, farSpot))

        val hybridRepo = HybridSpotRepository(localRepo, syncManager)

        val nearby = hybridRepo.getNearbySpots(
            latitude = 45.4642,
            longitude = 9.1900,
            radiusKm = 2.0
        )

        // Must contain local-only, shared (deduplicated), and remote-only; must exclude far spot
        assertEquals(3, nearby.size)
        val uuids = nearby.map { it.spot.uuid }.toSet()
        assertTrue(uuids.contains("spot-local-only"))
        assertTrue(uuids.contains("spot-shared"))
        assertTrue(uuids.contains("spot-remote-only"))

        // For the deduplicated spot, verify it preserves the local imagePath and adopted remote thumbnail URL
        val sharedResult = nearby.first { it.spot.uuid == "spot-shared" }
        assertEquals("/local/path/shared.jpg", sharedResult.images.first().imagePath)
        assertEquals("https://storage.googleapis.com/public_spots/shared.jpg", sharedResult.images.first().thumbnailPath)
    }

    @Test
    fun testGetSpotByUuid() = runTest {
        val localSpot = createSpotDetail(uuid = "local-1", lat = 45.0, lon = 9.0)
        val remoteSpot = createSpotDetail(uuid = "remote-1", lat = 46.0, lon = 10.0)

        val localRepo = TestSpotRepository(listOf(localSpot))
        val syncManager = TestSyncManager(listOf(remoteSpot))

        val hybridRepo = HybridSpotRepository(localRepo, syncManager)

        val foundLocal = hybridRepo.getSpotByUuid("local-1")
        assertNotNull(foundLocal)
        assertEquals("local-1", foundLocal.spot.uuid)

        val foundRemote = hybridRepo.getSpotByUuid("remote-1")
        assertNotNull(foundRemote)
        assertEquals("remote-1", foundRemote.spot.uuid)

        val notFound = hybridRepo.getSpotByUuid("unknown")
        assertNull(notFound)
    }

    @Test
    fun testSaveSpotDelegatesToLocalRepository() = runTest {
        val localRepo = TestSpotRepository(emptyList())
        val syncManager = TestSyncManager(emptyList())
        val hybridRepo = HybridSpotRepository(localRepo, syncManager)

        val spot = Spot(
            uuid = "new-uuid-1",
            latitude = 52.5200,
            longitude = 13.4050,
            createdAt = 12345L,
            description = "Berlin Stencil",
            tags = listOf("stencil", "graffiti"),
            category = "graffiti",
            status = "active"
        )

        val savedId = hybridRepo.saveSpot(spot, imagePath = "/img/1.jpg", thumbnailPath = "/thumb/1.jpg")
        assertTrue(savedId > 0)

        val found = hybridRepo.getSpotByUuid("new-uuid-1")
        assertNotNull(found)
        assertEquals("Berlin Stencil", found.spot.description)
        assertEquals("/img/1.jpg", found.images.first().imagePath)
    }

    @Test
    fun testToggleSpotStarLocalSpot() = runTest {
        val localSpot = createSpotDetail(uuid = "star-local", lat = 45.0, lon = 9.0)
        val localRepo = TestSpotRepository(listOf(localSpot))
        val syncManager = TestSyncManager(emptyList())
        val hybridRepo = HybridSpotRepository(localRepo, syncManager)

        val newStar = hybridRepo.toggleSpotStar("star-local")
        assertTrue(newStar)

        val updated = hybridRepo.getSpotByUuid("star-local")
        assertNotNull(updated)
        assertTrue(updated.spot.isStarred)

        val toggledAgain = hybridRepo.toggleSpotStar("star-local")
        kotlin.test.assertFalse(toggledAgain)
    }

    @Test
    fun testToggleSpotStarRemoteSpotImportsAndStars() = runTest {
        val remoteSpot = createSpotDetail(uuid = "star-remote", lat = 46.0, lon = 10.0)
        val localRepo = TestSpotRepository(emptyList())
        val syncManager = TestSyncManager(listOf(remoteSpot))
        val hybridRepo = HybridSpotRepository(localRepo, syncManager)

        val newStar = hybridRepo.toggleSpotStar("star-remote")
        assertTrue(newStar)

        val imported = hybridRepo.getSpotByUuid("star-remote")
        assertNotNull(imported)
        assertTrue(imported.spot.isStarred)
    }

    @Test
    fun testUpdateSpotSucceedsForOwnerAndMergesMetadataAndPhoto() = runTest {
        val ownedSpot = SpotDetails(
            spot = Spot(
                id = 10L,
                uuid = "owned-1",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Original Title",
                tags = listOf("stencil"),
                category = "graffiti",
                status = "active",
                artists = listOf("Inkie"),
                ownerUid = "user-1",
                origin = SpotOrigin.OWN
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val localRepo = TestSpotRepository(listOf(ownedSpot)).apply { activeUid = "user-1" }
        val hybridRepo = HybridSpotRepository(localRepo, TestSyncManager(emptyList()))

        val result = hybridRepo.updateSpot(
            uuid = "owned-1",
            description = "Updated Title\nMore detail",
            artists = listOf("inkie", "Faith47"),
            tags = listOf("STENCIL", "mural"),
            artworkDate = "2025",
            imagePath = "/photos/new.jpg",
            thumbnailPath = "/thumbs/new.jpg",
            timestamp = 2000L
        )

        val success = assertIs<SpotMutationResult.Success>(result)
        assertEquals("owned-1", success.spotUuid)
        assertTrue(success.updatedFields.containsAll(listOf("description", "artists", "tags", "artworkDate", "image")))
        assertNotNull(success.imageId)

        val updated = hybridRepo.getSpotByUuid("owned-1")
        assertNotNull(updated)
        assertEquals("Updated Title\nMore detail", updated.spot.description)
        assertEquals(listOf("Inkie", "Faith47"), updated.spot.artists)
        assertEquals(listOf("stencil", "mural"), updated.spot.tags)
        assertEquals("2025", updated.spot.artworkDate)
        assertEquals(1, updated.images.size)
        assertEquals("/photos/new.jpg", updated.images.first().imagePath)
        assertEquals("/thumbs/new.jpg", updated.images.first().thumbnailPath)
    }

    @Test
    fun testUpdateSpotRejectsNonOwnerImportedAndPublicSpots() = runTest {
        val otherOwnerSpot = SpotDetails(
            spot = Spot(
                id = 1L,
                uuid = "other-user-spot",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Other User Spot",
                tags = emptyList(),
                category = "graffiti",
                status = "active",
                ownerUid = "user-2",
                origin = SpotOrigin.OWN
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val importedSpot = SpotDetails(
            spot = Spot(
                id = 2L,
                uuid = "imported-spot",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Imported Spot",
                tags = emptyList(),
                category = "graffiti",
                status = "active",
                origin = SpotOrigin.IMPORTED,
                isImported = true
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val publicCacheSpot = SpotDetails(
            spot = Spot(
                id = 3L,
                uuid = "public-cache-spot",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Public Cache Spot",
                tags = emptyList(),
                category = "graffiti",
                status = "active",
                ownerUid = "user-2",
                isPublic = true,
                origin = SpotOrigin.PUBLIC_CACHE
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val remoteOnlySpot = createSpotDetail(uuid = "remote-only", lat = 52.5, lon = 13.4)

        val localRepo = TestSpotRepository(listOf(otherOwnerSpot, importedSpot, publicCacheSpot)).apply {
            activeUid = "user-1"
        }
        val hybridRepo = HybridSpotRepository(localRepo, TestSyncManager(listOf(remoteOnlySpot)))

        assertFalse(hybridRepo.canEdit(otherOwnerSpot.spot))
        assertFalse(hybridRepo.canEdit(importedSpot.spot))
        assertFalse(hybridRepo.canEdit(publicCacheSpot.spot))

        assertEquals(SpotMutationResult.NotOwner, hybridRepo.updateSpot(uuid = "other-user-spot", description = "Hack"))
        assertEquals(SpotMutationResult.NotOwner, hybridRepo.updateSpot(uuid = "imported-spot", description = "Hack"))
        assertEquals(SpotMutationResult.NotOwner, hybridRepo.updateSpot(uuid = "public-cache-spot", description = "Hack"))
        assertEquals(SpotMutationResult.NotOwner, hybridRepo.updateSpot(uuid = "remote-only", description = "Hack"))
        assertEquals(SpotMutationResult.NotFound, hybridRepo.updateSpot(uuid = "missing-uuid", description = "Test"))
    }

    @Test
    fun testAddNoteToSpotEnforcesOwnershipAndValidation() = runTest {
        val localOnlySpot = SpotDetails(
            spot = Spot(
                id = 5L,
                uuid = "local-spot",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Local Mural",
                tags = emptyList(),
                category = "graffiti",
                status = "active",
                ownerUid = null,
                origin = SpotOrigin.OWN
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val otherSpot = SpotDetails(
            spot = Spot(
                id = 6L,
                uuid = "other-spot",
                latitude = 52.5,
                longitude = 13.4,
                createdAt = 1000L,
                description = "Other Mural",
                tags = emptyList(),
                category = "graffiti",
                status = "active",
                ownerUid = "user-2",
                origin = SpotOrigin.OWN
            ),
            images = emptyList(),
            notes = emptyList()
        )
        val localRepo = TestSpotRepository(listOf(localOnlySpot, otherSpot)).apply { activeUid = "user-1" }
        val hybridRepo = HybridSpotRepository(localRepo, TestSyncManager(emptyList()))

        val success = assertIs<SpotMutationResult.Success>(
            hybridRepo.addNoteToSpot(uuid = "local-spot", noteText = "Painted during 2025 festival", timestamp = 3000L)
        )
        assertNotNull(success.noteId)
        assertEquals(1, hybridRepo.getSpotByUuid("local-spot")?.notes?.size)
        assertEquals("Painted during 2025 festival", hybridRepo.getSpotByUuid("local-spot")?.notes?.first()?.noteText)

        assertEquals(SpotMutationResult.NotOwner, hybridRepo.addNoteToSpot(uuid = "other-spot", noteText = "Nope", timestamp = 3000L))
        assertIs<SpotMutationResult.ValidationError>(hybridRepo.addNoteToSpot(uuid = "local-spot", noteText = "   ", timestamp = 3000L))
    }
}
