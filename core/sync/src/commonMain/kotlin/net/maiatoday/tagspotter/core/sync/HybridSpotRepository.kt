package net.maiatoday.tagspotter.core.sync

import kotlinx.coroutines.flow.first
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import kotlin.math.*

sealed interface SpotMutationResult {
    data class Success(
        val spotUuid: String,
        val updatedFields: List<String> = emptyList(),
        val noteId: Long? = null,
        val imageId: Long? = null
    ) : SpotMutationResult

    data object NotFound : SpotMutationResult
    data object NotOwner : SpotMutationResult
    data class ValidationError(val message: String) : SpotMutationResult
}

class HybridSpotRepository(
    private val localRepository: SpotRepository,
    private val syncManager: SyncManager
) {
    /**
     * Currently signed-in user UID from the local repository, or null if signed out.
     */
    val activeUid: String?
        get() = localRepository.activeUid

    /**
     * Returns true if the current active user is allowed to edit [spot].
     */
    fun canEdit(spot: Spot): Boolean = spot.isEditableBy(localRepository.activeUid)

    /**
     * Fetches spots within a given radius in kilometers from the given coordinate,
     * merging local spots with remote public spots and deduplicating by UUID.
     * Prioritizes local image paths when a spot exists in both local and remote.
     */
    suspend fun getNearbySpots(
        latitude: Double,
        longitude: Double,
        radiusKm: Double = 5.0
    ): List<SpotDetails> {
        val deltaLat = radiusKm / 111.0
        val cosLat = max(0.01, cos(latitude.toRadians()))
        val deltaLon = radiusKm / (111.0 * cosLat)

        val minLat = latitude - deltaLat
        val maxLat = latitude + deltaLat
        val minLon = longitude - deltaLon
        val maxLon = longitude + deltaLon

        // 1. Fetch local spots
        val localSpots = localRepository.getAllSpots().first()

        // 2. Fetch remote public spots within bounding box
        val remoteSpots = try {
            syncManager.fetchPublicSpots(minLat, maxLat, minLon, maxLon)
        } catch (e: Exception) {
            emptyList()
        }

        // 3. Deduplicate and merge
        val mergedSpots = mergeSpots(localSpots, remoteSpots)

        // 4. Filter by radius and sort by distance
        return mergedSpots.mapNotNull { detail ->
            val dist = calculateDistanceKm(latitude, longitude, detail.spot.latitude, detail.spot.longitude)
            if (dist <= radiusKm) {
                detail to dist
            } else {
                null
            }
        }.sortedBy { it.second }.map { it.first }
    }

    /**
     * Returns all merged spots (local + public).
     */
    suspend fun getAllSpots(): List<SpotDetails> {
        val localSpots = localRepository.getAllSpots().first()
        val remoteSpots = try {
            syncManager.fetchPublicSpots()
        } catch (e: Exception) {
            emptyList()
        }
        return mergeSpots(localSpots, remoteSpots)
    }

    /**
     * Looks up a spot by its UUID, checking local database first, then remote public spots.
     */
    suspend fun getSpotByUuid(uuid: String): SpotDetails? {
        val local = localRepository.getAllSpots().first().find { it.spot.uuid == uuid }
        if (local != null) return local
        val remote = syncManager.fetchPublicSpots()
        return remote.find { it.spot.uuid == uuid }
    }

    /**
     * Saves a spot to the local repository with optional image and thumbnail paths.
     */
    suspend fun saveSpot(
        spot: Spot,
        imagePath: String = "",
        thumbnailPath: String = ""
    ): Long {
        return localRepository.saveSpot(spot, imagePath, thumbnailPath)
    }

    /**
     * Updates an existing spot owned by the current user.
     *
     * Only non-null/non-blank fields are updated. Tags and artists are merged
     * case-insensitively with existing values so partial updates do not clobber
     * previously cataloged metadata.
     */
    suspend fun updateSpot(
        uuid: String,
        description: String? = null,
        category: String? = null,
        artists: List<String>? = null,
        tags: List<String>? = null,
        status: String? = null,
        artworkDate: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        imagePath: String? = null,
        thumbnailPath: String? = null,
        timestamp: Long = 0L
    ): SpotMutationResult {
        val cleanUuid = uuid.trim()
        if (cleanUuid.isBlank()) {
            return SpotMutationResult.ValidationError("Spot UUID is required.")
        }

        val normalizedStatus = status?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normalizedStatus != null && normalizedStatus != "active" && normalizedStatus != "erased") {
            return SpotMutationResult.ValidationError("Status must be 'active' or 'erased'.")
        }

        val local = resolveEditableLocalSpot(cleanUuid)
        if (local is SpotMutationResult) return local
        val existing = local as SpotDetails
        val spotId = existing.spot.id

        val updatedFields = mutableListOf<String>()
        var addedImageId: Long? = null

        val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDescription != null) {
            localRepository.updateSpotDescription(spotId, cleanDescription)
            updatedFields.add("description")
        }

        val extraTagsFromCategory = mutableListOf<String>()
        val cleanCategory = category?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanCategory != null) {
            val normalizedCategory = cleanCategory.lowercase()
            if (normalizedCategory in Spot.CATEGORIES) {
                localRepository.updateSpotCategory(spotId, normalizedCategory)
                updatedFields.add("category")
            } else {
                extraTagsFromCategory.add(cleanCategory)
            }
        }

        val incomingTags = ((tags ?: emptyList()) + extraTagsFromCategory)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (incomingTags.isNotEmpty()) {
            val mergedTags = mergeCaseInsensitive(existing.spot.tags, incomingTags)
            localRepository.updateSpotTags(spotId, mergedTags)
            updatedFields.add("tags")
        }

        val incomingArtists = (artists ?: emptyList())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (incomingArtists.isNotEmpty()) {
            val mergedArtists = mergeCaseInsensitive(existing.spot.artists, incomingArtists)
            localRepository.updateSpotArtists(spotId, mergedArtists)
            updatedFields.add("artists")
        }

        if (normalizedStatus != null) {
            localRepository.updateSpotStatus(spotId, normalizedStatus)
            updatedFields.add("status")
        }

        val cleanArtworkDate = artworkDate?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanArtworkDate != null) {
            localRepository.updateSpotArtworkDate(spotId, cleanArtworkDate)
            updatedFields.add("artworkDate")
        }

        if (latitude != null && longitude != null && (latitude != 0.0 || longitude != 0.0)) {
            localRepository.updateSpotLocation(spotId, latitude, longitude)
            updatedFields.add("location")
        }

        val cleanImagePath = imagePath?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanImagePath != null) {
            val cleanThumb = thumbnailPath?.trim()?.ifBlank { cleanImagePath } ?: cleanImagePath
            addedImageId = localRepository.addImageToSpot(spotId, cleanImagePath, cleanThumb, timestamp)
            updatedFields.add("image")
        }

        if (updatedFields.isEmpty()) {
            return SpotMutationResult.ValidationError("No fields provided to update.")
        }

        return SpotMutationResult.Success(
            spotUuid = existing.spot.uuid,
            updatedFields = updatedFields,
            imageId = addedImageId
        )
    }

    /**
     * Appends a timestamped note to an existing spot owned by the current user.
     *
     * When [requireSignedInOwner] is true, the caller must be signed in (`activeUid` non-blank)
     * and the target spot must be an [SpotOrigin.OWN] spot whose `ownerUid` strictly equals
     * `activeUid` (unowned local spots and signed-out callers are rejected with [SpotMutationResult.NotOwner]).
     */
    suspend fun addNoteToSpot(
        uuid: String,
        noteText: String,
        timestamp: Long,
        requireSignedInOwner: Boolean = false
    ): SpotMutationResult {
        val cleanUuid = uuid.trim()
        if (cleanUuid.isBlank()) {
            return SpotMutationResult.ValidationError("Spot UUID is required.")
        }
        val cleanNote = noteText.trim()
        if (cleanNote.isBlank()) {
            return SpotMutationResult.ValidationError("Note text cannot be blank.")
        }

        val local = resolveEditableLocalSpot(cleanUuid, requireSignedInOwner = requireSignedInOwner)
        if (local is SpotMutationResult) return local
        val existing = local as SpotDetails

        val noteId = localRepository.addNoteToSpot(existing.spot.id, cleanNote, timestamp)
        return SpotMutationResult.Success(
            spotUuid = existing.spot.uuid,
            updatedFields = listOf("notes"),
            noteId = noteId
        )
    }

    /**
     * Attaches an additional photo to an existing spot owned by the current user.
     */
    suspend fun addImageToSpot(
        uuid: String,
        imagePath: String,
        thumbnailPath: String = "",
        timestamp: Long
    ): SpotMutationResult {
        val cleanUuid = uuid.trim()
        if (cleanUuid.isBlank()) {
            return SpotMutationResult.ValidationError("Spot UUID is required.")
        }
        val cleanImage = imagePath.trim()
        if (cleanImage.isBlank()) {
            return SpotMutationResult.ValidationError("Image path cannot be blank.")
        }

        val local = resolveEditableLocalSpot(cleanUuid)
        if (local is SpotMutationResult) return local
        val existing = local as SpotDetails

        val cleanThumb = thumbnailPath.trim().ifBlank { cleanImage }
        val imageId = localRepository.addImageToSpot(existing.spot.id, cleanImage, cleanThumb, timestamp)
        return SpotMutationResult.Success(
            spotUuid = existing.spot.uuid,
            updatedFields = listOf("image"),
            imageId = imageId
        )
    }

    private suspend fun resolveEditableLocalSpot(
        uuid: String,
        requireSignedInOwner: Boolean = false
    ): Any {
        if (requireSignedInOwner && localRepository.activeUid.isNullOrBlank()) {
            return SpotMutationResult.NotOwner
        }
        val local = localRepository.getAllSpots().first().find { it.spot.uuid == uuid }
        if (local == null) {
            val existsRemotely = try {
                syncManager.fetchPublicSpots().any { it.spot.uuid == uuid }
            } catch (_: Exception) {
                false
            }
            return if (existsRemotely) SpotMutationResult.NotOwner else SpotMutationResult.NotFound
        }
        if (requireSignedInOwner) {
            val uid = localRepository.activeUid
            val isStrictOwner = !uid.isNullOrBlank() &&
                local.spot.effectiveOrigin == net.maiatoday.tagspotter.core.model.SpotOrigin.OWN &&
                local.spot.ownerUid == uid
            if (!isStrictOwner) {
                return SpotMutationResult.NotOwner
            }
        } else if (!canEdit(local.spot)) {
            return SpotMutationResult.NotOwner
        }
        return local
    }

    private fun mergeCaseInsensitive(existing: List<String>, incoming: List<String>): List<String> {
        val result = existing.map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        for (item in incoming) {
            if (result.none { it.equals(item, ignoreCase = true) }) {
                result.add(item)
            }
        }
        return result
    }

    /**
     * Toggles the starred status of a spot by UUID.
     * Looks up the spot locally first. If not found locally, searches remote public spots and imports it.
     * Returns the new isStarred boolean value.
     */
    suspend fun toggleSpotStar(uuid: String): Boolean {
        val localSpots = localRepository.getAllSpots().first()
        val local = localSpots.find { it.spot.uuid == uuid || it.spot.id.toString() == uuid }
        if (local != null) {
            val newStar = !local.spot.isStarred
            localRepository.updateSpotStarred(local.spot.id, newStar)
            return newStar
        }

        val remote = try {
            syncManager.fetchPublicSpots().find { it.spot.uuid == uuid || it.spot.id.toString() == uuid }
        } catch (e: Exception) {
            null
        }

        if (remote != null) {
            localRepository.saveImportedSpot(remote.copy(spot = remote.spot.copy(isImported = true)))
            val imported = localRepository.getAllSpots().first().find { it.spot.uuid == uuid || it.spot.id.toString() == uuid }
            val newStar = !remote.spot.isStarred
            if (imported != null) {
                localRepository.updateSpotStarred(imported.spot.id, newStar)
            }
            return newStar
        }

        return false
    }

    private fun mergeSpots(
        localSpots: List<SpotDetails>,
        remoteSpots: List<SpotDetails>
    ): List<SpotDetails> {
        val localMap = localSpots.associateBy { it.spot.uuid }
        val merged = mutableListOf<SpotDetails>()

        // Add merged local spots, prioritizing local image paths
        localSpots.forEach { local ->
            val remote = remoteSpots.find { it.spot.uuid == local.spot.uuid }
            if (remote != null) {
                val mergedImages = local.images.map { localImg ->
                    val remoteImg = remote.images.find { it.uuid == localImg.uuid }
                    if (remoteImg != null && localImg.thumbnailPath.isEmpty() && remoteImg.thumbnailPath.isNotEmpty()) {
                        localImg.copy(thumbnailPath = remoteImg.thumbnailPath)
                    } else {
                        localImg
                    }
                }
                merged.add(local.copy(images = mergedImages))
            } else {
                merged.add(local)
            }
        }

        // Add remote spots that aren't in local
        remoteSpots.forEach { remote ->
            if (!localMap.containsKey(remote.spot.uuid)) {
                merged.add(remote)
            }
        }

        return merged
    }

    companion object {
        fun calculateDistanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val earthRadiusKm = 6371.0
            val dLat = (lat2 - lat1).toRadians()
            val dLon = (lon2 - lon1).toRadians()
            val a = sin(dLat / 2) * sin(dLat / 2) +
                    cos(lat1.toRadians()) * cos(lat2.toRadians()) *
                    sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return earthRadiusKm * c
        }

        private fun Double.toRadians(): Double = this * PI / 180.0
    }
}
