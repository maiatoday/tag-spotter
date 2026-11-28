package net.maiatoday.tagspotter.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.maiatoday.tagspotter.core.ai.AiRecognitionService
import net.maiatoday.tagspotter.core.ai.AiSuggestion
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.database.epochMillis
import net.maiatoday.tagspotter.core.location.WearSyncManager
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotImage
import net.maiatoday.tagspotter.core.settings.SecretsProvider
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.SyncManager

class DetailViewModel(
    private val spotId: Long,
    private val repository: SpotRepository,
    private val settingsRepository: SettingsRepository,
    private val aiRecognitionService: AiRecognitionService,
    private val secretsProvider: SecretsProvider,
    private val wearSyncManager: WearSyncManager,
    private val syncManager: SyncManager,
    private val authService: AuthService,
    draftImagePath: String? = null,
    draftThumbnailPath: String? = null,
    draftLatitude: Double? = null,
    draftLongitude: Double? = null,
    draftCategory: String? = null,
    draftCaptureTime: Long? = null
) : ViewModel() {

    sealed interface UiEvent {
        data object StarLimitExceeded : UiEvent
    }

    private val _uiEvent = MutableSharedFlow<UiEvent>()
    val uiEvent = _uiEvent.asSharedFlow()

    private val _draftDetails = MutableStateFlow(
        if (spotId == -1L) {
            SpotDetails(
                spot = Spot(
                    latitude = draftLatitude ?: 0.0,
                    longitude = draftLongitude ?: 0.0,
                    createdAt = draftCaptureTime ?: epochMillis(),
                    description = "",
                    tags = emptyList(),
                    category = draftCategory ?: "graffiti",
                    status = "active",
                    artists = emptyList(),
                    photographer = ""
                ),
                images = if (draftImagePath != null && draftThumbnailPath != null) {
                    listOf(
                        SpotImage(
                            spotId = 0,
                            imagePath = draftImagePath,
                            thumbnailPath = draftThumbnailPath,
                            timestamp = draftCaptureTime ?: epochMillis()
                        )
                    )
                } else emptyList(),
                notes = emptyList()
            )
        } else null
    )

    private val _isEditing = MutableStateFlow(false)
    val isEditing = _isEditing.asStateFlow()

    fun setEditing(editing: Boolean) {
        if (editing && !isCurrentlyEditable()) return
        _isEditing.value = editing
    }

    private var cachedDetails: SpotDetails? = null
    private val _pendingArtistInput = MutableStateFlow("")
    val pendingArtistInput = _pendingArtistInput.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()

    fun updatePendingArtistInput(input: String) {
        _pendingArtistInput.value = input
    }

    val spotDetails: StateFlow<SpotDetails?> = if (spotId != -1L) {
        kotlinx.coroutines.flow.flow {
            repository.getSpotById(spotId).collect { dbDetails ->
                if (!_isEditing.value || cachedDetails == null) {
                    cachedDetails = dbDetails
                    emit(dbDetails)
                }
            }
        }
    } else {
        _draftDetails
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = if (spotId == -1L) _draftDetails.value else null
    )

    private val currentUserUid: StateFlow<String?> = authService.currentUserFlow
        .map { it?.uid }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    val canEdit: StateFlow<Boolean> = if (spotId == -1L) {
        MutableStateFlow(true)
    } else {
        combine(spotDetails, currentUserUid) { details, uid ->
            details?.spot?.isEditableBy(uid) ?: false
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )
    }

    val canDelete: StateFlow<Boolean> = if (spotId == -1L) {
        MutableStateFlow(false)
    } else {
        combine(spotDetails, currentUserUid) { details, uid ->
            details?.spot?.isDeletableBy(uid) ?: false
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )
    }

    private fun isCurrentlyEditable(): Boolean {
        if (spotId == -1L) return true
        val details = spotDetails.value ?: return false
        return details.spot.isEditableBy(currentUserUid.value)
    }

    private fun isCurrentlyDeletable(): Boolean {
        if (spotId == -1L) return false
        val details = spotDetails.value ?: return false
        return details.spot.isDeletableBy(currentUserUid.value)
    }

    val isArtistRecognitionEnabled: StateFlow<Boolean> = settingsRepository.artistRecognitionEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    val isAiAugmentationAvailable: StateFlow<Boolean> = settingsRepository.artistRecognitionEnabled
        .map { enabled -> enabled && aiRecognitionService.isSupported }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val darkMapEnabled: StateFlow<Boolean> = settingsRepository.darkMapEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    private val _aiState = MutableStateFlow<AiState>(AiState.Idle)
    val aiState: StateFlow<AiState> = _aiState.asStateFlow()

    fun resetAiState() {
        _aiState.value = AiState.Idle
    }

    private val _wikiSearchState = MutableStateFlow<WikiSearchState>(WikiSearchState.Idle)
    val wikiSearchState: StateFlow<WikiSearchState> = _wikiSearchState.asStateFlow()

    fun resetWikiSearchState() {
        _wikiSearchState.value = WikiSearchState.Idle
    }

    fun identifyArtist(imagePath: String) {
        if (!isCurrentlyEditable()) return
        viewModelScope.launch {
            _aiState.value = AiState.Identifying
            try {
                val currentSpot = spotDetails.value?.spot
                val category = currentSpot?.category ?: "graffiti"
                val currentArtist = currentSpot?.artists?.joinToString(", ")
                val currentTitle = currentSpot?.description
                
                val imageObj = spotDetails.value?.images?.firstOrNull { it.imagePath == imagePath }
                val thumbnailPath = imageObj?.thumbnailPath
                
                val suggestion = aiRecognitionService.identifyArtist(
                    imagePath = imagePath,
                    category = category,
                    currentArtist = currentArtist,
                    currentTitle = currentTitle,
                    thumbnailPath = thumbnailPath
                )
                if (suggestion == null) {
                    _aiState.value = AiState.Error.Generic("Failed to load image.")
                    return@launch
                }
                
                _aiState.value = AiState.Success(suggestion)
                
            } catch (e: Exception) {
                e.printStackTrace()
                val message = e.message ?: ""
                val className = e::class.simpleName ?: ""
                if (className.contains("ResponseStoppedException", ignoreCase = true) || message.contains("stopped", ignoreCase = true)) {
                    _aiState.value = AiState.Error.SafetyBlocked
                } else if (className.contains("ServerException", ignoreCase = true) || message.contains("quota", ignoreCase = true) || message.contains("429", ignoreCase = true)) {
                    _aiState.value = AiState.Error.QuotaExceeded
                } else if (className.contains("InvalidAPIKeyException", ignoreCase = true) || message.contains("API key", ignoreCase = true) || message.contains("403", ignoreCase = true)) {
                    _aiState.value = AiState.Error.InvalidKey
                } else if (message.contains("Unable to resolve host", ignoreCase = true) || message.contains("connect", ignoreCase = true)) {
                    _aiState.value = AiState.Error.Generic("No internet connection. Please connect and try again.")
                } else {
                    _aiState.value = AiState.Error.Generic(message.ifEmpty { "An unexpected error occurred." })
                }
            }
        }
    }

    fun searchWikipediaForSpot() {
        if (!isCurrentlyEditable()) return
        val title = spotDetails.value?.spot?.description ?: ""
        if (title.isBlank()) {
            _wikiSearchState.value = WikiSearchState.Error("No title logged. Please set a title/description first.")
            return
        }

        val apiKey = secretsProvider.getGeminiApiKey()
        if (apiKey.isBlank()) {
            _wikiSearchState.value = WikiSearchState.Error("Missing Gemini API Key. Please configure it in Settings.")
            return
        }

        viewModelScope.launch {
            _wikiSearchState.value = WikiSearchState.Searching
            try {
                val category = spotDetails.value?.spot?.category ?: "graffiti"
                val artists = spotDetails.value?.spot?.artists ?: emptyList()

                val url = aiRecognitionService.searchWikipediaForSpot(title, category, artists)
                if (!url.isNullOrBlank()) {
                    _wikiSearchState.value = WikiSearchState.Success(url, title)
                } else {
                    _wikiSearchState.value = WikiSearchState.NotFound
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _wikiSearchState.value = WikiSearchState.Error(e.message ?: "An unexpected error occurred.")
            }
        }
    }

    val defaultPhotographer: StateFlow<String> = settingsRepository.photographerName
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ""
        )

    private val predefinedTags = setOf("mural", "stencil", "throwup", "pasteup", "sticker")
    val recentCustomTags: StateFlow<List<String>> = repository.getRecentCustomTags(predefinedTags)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    init {
        // Initialize photographer from settings repository if in draft mode
        if (spotId == -1L) {
            viewModelScope.launch {
                settingsRepository.photographerName.collect { name ->
                    _draftDetails.value = _draftDetails.value?.let {
                        if (it.spot.photographer.isEmpty()) {
                            it.copy(spot = it.spot.copy(photographer = name))
                        } else {
                            it
                        }
                    }
                }
            }
        } else {
            viewModelScope.launch {
                spotDetails.collect { details ->
                    if (details != null) {
                        wearSyncManager.shareSpotToWatch(details)
                    }
                }
            }
        }
    }

    fun toggleStarred() {
        val details = spotDetails.value ?: return
        val currentStarred = details.spot.isStarred
        viewModelScope.launch {
            if (!currentStarred) {
                val count = repository.getStarredSpotsCount()
                if (count >= 100) {
                    _uiEvent.emit(UiEvent.StarLimitExceeded)
                    return@launch
                }
            }
            if (spotId != -1L) {
                repository.updateSpotStarred(spotId, !currentStarred)
            } else {
                _draftDetails.value = details.copy(spot = details.spot.copy(isStarred = !currentStarred))
            }
        }
    }

    fun togglePublic() {
        if (!isCurrentlyEditable()) return
        val details = spotDetails.value ?: return
        updatePublic(!details.spot.isPublic)
    }

    fun updatePublic(isPublic: Boolean) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotPublic(spotId, isPublic)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(isPublic = isPublic))
            }
        }
    }

    fun updateStatus(status: String) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotStatus(spotId, status)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(status = status))
            }
        }
    }

    fun updateCategory(category: String) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotCategory(spotId, category)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(category = category))
            }
        }
    }

    fun updateArtists(artists: List<String>) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotArtists(spotId, artists)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(artists = artists))
            }
        }
    }

    fun updatePhotographer(photographer: String) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotPhotographer(spotId, photographer)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(photographer = photographer))
            }
        }
    }

    fun updateTags(tags: List<String>) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotTags(spotId, tags)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(tags = tags))
            }
        }
    }

    fun updateLocation(latitude: Double, longitude: Double) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotLocation(spotId, latitude, longitude)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(latitude = latitude, longitude = longitude))
            }
        }
    }

    fun updateDescription(description: String) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotDescription(spotId, description)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(description = description))
            }
        }
    }

    fun updateArtworkDate(artworkDate: String) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateSpotArtworkDate(spotId, artworkDate)
            }
        } else {
            _draftDetails.value = _draftDetails.value?.let {
                it.copy(spot = it.spot.copy(artworkDate = artworkDate))
            }
        }
    }

    fun addNote(noteText: String, timestamp: Long) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.addNoteToSpot(spotId, noteText, timestamp)
            }
        }
    }

    fun deleteNote(noteId: Long) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.deleteNote(noteId)
            }
        }
    }

    fun updateNote(noteId: Long, noteText: String) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateNote(noteId, noteText)
            }
        }
    }

    fun addImage(imagePath: String, thumbnailPath: String, timestamp: Long) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.addImageToSpot(spotId, imagePath, thumbnailPath, timestamp)
            }
        } else {
            val details = _draftDetails.value ?: return
            val newImage = SpotImage(
                id = 0L,
                spotId = 0L,
                imagePath = imagePath,
                thumbnailPath = thumbnailPath,
                timestamp = timestamp
            )
            _draftDetails.value = details.copy(images = details.images + newImage)
        }
    }

    fun setMainImage(imageId: Long) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.setMainImage(spotId, imageId)
            }
        }
    }

    fun deleteImage(image: SpotImage) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            val currentDetails = spotDetails.value
            val shouldDeleteRemote = currentDetails?.spot?.isEditableBy(currentUserUid.value) == true
            val spotUuid = currentDetails?.spot?.uuid.orEmpty()
            viewModelScope.launch {
                repository.deleteImage(image)
                if (shouldDeleteRemote && spotUuid.isNotBlank() && image.uuid.isNotBlank()) {
                    syncManager.deleteSpotThumbnail(spotUuid, image.uuid)
                }
            }
        } else {
            val details = _draftDetails.value ?: return
            val updatedImages = details.images.filter { it.imagePath != image.imagePath }
            _draftDetails.value = details.copy(images = updatedImages)
        }
    }

    fun updateImageRating(image: SpotImage, rating: Long) {
        if (!isCurrentlyEditable()) return
        if (spotId != -1L) {
            viewModelScope.launch {
                repository.updateImageRating(image.id, rating)
            }
        } else {
            val details = _draftDetails.value ?: return
            val updatedImages = details.images.map {
                if (it.imagePath == image.imagePath) {
                    it.copy(rating = rating)
                } else {
                    it
                }
            }
            _draftDetails.value = details.copy(images = updatedImages)
        }
    }

    fun deleteSpot(spotDetails: SpotDetails, onDeleted: () -> Unit) {
        if (!isCurrentlyDeletable()) return
        if (spotId != -1L) {
            val shouldDeleteRemote = spotDetails.spot.isEditableBy(currentUserUid.value)
            viewModelScope.launch {
                repository.deleteSpot(spotDetails)
                if (shouldDeleteRemote) {
                    syncManager.deleteSpotThumbnails(
                        spotDetails.spot.uuid,
                        spotDetails.images.map { it.uuid }
                    )
                    syncManager.deleteSpot(spotDetails.spot.uuid)
                }
                onDeleted()
            }
        }
    }

    fun forceBackupSpotImages(onResult: (net.maiatoday.tagspotter.core.sync.BackupResult) -> Unit) {
        if (!isCurrentlyEditable()) return
        val details = spotDetails.value ?: return
        viewModelScope.launch {
            val result = syncManager.forceBackupSpot(details.spot.uuid)
            onResult(result)
        }
    }

    fun saveSpot(onSaved: (Long) -> Unit) {
        if (_isSaving.value) return
        val details = _draftDetails.value ?: return
        val firstImage = details.images.firstOrNull() ?: return
        val pendingArtist = _pendingArtistInput.value.trim()
        val finalArtists = if (pendingArtist.isNotEmpty() && !details.spot.artists.contains(pendingArtist)) {
            details.spot.artists + pendingArtist
        } else {
            details.spot.artists
        }
        val spotToSave = details.spot.copy(artists = finalArtists)
        _isSaving.value = true
        viewModelScope.launch {
            try {
                val newSpotId = repository.saveSpot(spotToSave, firstImage.imagePath, firstImage.thumbnailPath)

                if (details.images.size > 1) {
                    details.images.drop(1).forEach { extraImage ->
                        repository.addImageToSpot(newSpotId, extraImage.imagePath, extraImage.thumbnailPath, extraImage.timestamp)
                    }
                }

                if (spotToSave.isStarred) {
                    repository.updateSpotStarred(newSpotId, true)
                }
                _pendingArtistInput.value = ""
                onSaved(newSpotId)
            } finally {
                _isSaving.value = false
            }
        }
    }

}

sealed interface AiState {
    object Idle : AiState
    object Identifying : AiState
    data class Success(val suggestion: AiSuggestion) : AiState
    sealed interface Error : AiState {
        object MissingKey : Error
        object InvalidKey : Error
        object QuotaExceeded : Error
        object SafetyBlocked : Error
        data class Generic(val message: String) : Error
    }
}

sealed interface WikiSearchState {
    object Idle : WikiSearchState
    object Searching : WikiSearchState
    data class Success(val url: String, val title: String) : WikiSearchState
    object NotFound : WikiSearchState
    data class Error(val message: String) : WikiSearchState
}
