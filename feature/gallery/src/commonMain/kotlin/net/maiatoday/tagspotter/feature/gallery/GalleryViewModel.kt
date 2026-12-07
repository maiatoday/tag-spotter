package net.maiatoday.tagspotter.feature.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.model.FilterCenter
import net.maiatoday.tagspotter.core.model.LocationUtils
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotOrigin
import net.maiatoday.tagspotter.core.settings.FilterManager
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.core.photo.PhotoProcessor
import kotlinx.coroutines.flow.first

import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.SyncManager

class GalleryViewModel(
    private val repository: SpotRepository,
    private val filterManager: FilterManager,
    private val settingsRepository: SettingsRepository,
    private val locationProvider: LocationProvider,
    private val photoProcessor: PhotoProcessor,
    private val syncManager: SyncManager,
    private val authService: AuthService
) : ViewModel() {

    val photographerName: StateFlow<String> = settingsRepository.photographerName
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ""
        )

    val isSyncing: StateFlow<Boolean> = syncManager.isSyncing

    fun syncNow() {
        viewModelScope.launch {
            try {
                syncManager.syncNow()
            } catch (_: Exception) {
                // Ignore or log sync errors
            }
        }
    }


    val loadedPacks: StateFlow<List<net.maiatoday.tagspotter.core.model.LoadedPack>> = repository.getAllLoadedPacks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun sharePack(
        title: String,
        description: String,
        author: String,
        spotIds: List<Long>,
        onSuccess: (String) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val allSpots = spots.value
                val selectedSpots = allSpots.filter { it.spot.id in spotIds }
                val code = syncManager.sharePack(title, description, author, selectedSpots)
                onSuccess(code)
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }

    fun importPackByCode(
        code: String,
        onSuccess: (net.maiatoday.tagspotter.core.model.SharedPack) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val sharedPack = syncManager.importPackByCode(code.uppercase().trim())
                onSuccess(sharedPack)
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }

    fun saveImportedPack(
        sharedPack: net.maiatoday.tagspotter.core.model.SharedPack,
        onSuccess: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        viewModelScope.launch {
            try {
                syncManager.saveImportedPack(sharedPack)
                val loadedPack = net.maiatoday.tagspotter.core.model.LoadedPack(
                    packId = sharedPack.packId,
                    title = sharedPack.title,
                    authorName = sharedPack.authorName,
                    description = sharedPack.description,
                    importedAt = net.maiatoday.tagspotter.core.database.epochMillis(),
                    lastRefreshedAt = net.maiatoday.tagspotter.core.database.epochMillis()
                )
                repository.saveLoadedPack(loadedPack)
                onSuccess()
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }

    fun refreshPack(
        packId: String,
        onSuccess: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val sharedPack = syncManager.importPackByCode(packId)
                syncManager.saveImportedPack(sharedPack)
                val loadedPack = net.maiatoday.tagspotter.core.model.LoadedPack(
                    packId = sharedPack.packId,
                    title = sharedPack.title,
                    authorName = sharedPack.authorName,
                    description = sharedPack.description,
                    importedAt = net.maiatoday.tagspotter.core.database.epochMillis(),
                    lastRefreshedAt = net.maiatoday.tagspotter.core.database.epochMillis()
                )
                repository.saveLoadedPack(loadedPack)
                onSuccess()
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }

    fun unloadPack(
        packId: String,
        onCompleted: () -> Unit
    ) {
        viewModelScope.launch {
            repository.deleteLoadedPack(packId)
            onCompleted()
        }
    }


    val homeCity: StateFlow<String> = settingsRepository.homeCity
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = LocationUtils.DEFAULT_CITY
        )

    sealed interface UiEvent {
        data object StarLimitExceeded : UiEvent
    }

    private val _uiEvent = MutableSharedFlow<UiEvent>()
    val uiEvent = _uiEvent.asSharedFlow()

    val selectedCategory: StateFlow<String> = filterManager.selectedCategory
    val selectedSource: StateFlow<String> = filterManager.selectedSource
    val searchQuery: StateFlow<String> = filterManager.searchQuery
    val showStarredOnly: StateFlow<Boolean> = filterManager.showStarredOnly
    val activeFilterCenter: StateFlow<FilterCenter?> = filterManager.activeFilterCenter
    val activeRadiusMeters: StateFlow<Double> = filterManager.activeRadiusMeters
    val hiddenPublicAuthorUids: StateFlow<Set<String>> = filterManager.hiddenPublicAuthorUids

    val showPublicSpots: StateFlow<Boolean> = settingsRepository.showPublicSpots
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    val currentUserUid: StateFlow<String?> = authService.currentUserFlow
        .map { it?.uid }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    val publicPhotographers: StateFlow<List<PublicPhotographer>> = combine(
        repository.getAllSpots(),
        authService.currentUserFlow.map { it?.uid },
        filterManager.hiddenPublicAuthorUids
    ) { allSpots, currentUserUid, hiddenUids ->
        derivePublicPhotographers(allSpots, currentUserUid, hiddenUids)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private data class FilterState(
        val category: String,
        val source: String,
        val query: String,
        val filterCenter: FilterCenter?,
        val radiusMeters: Double,
        val showStarredOnly: Boolean,
        val showPublicSpots: Boolean,
        val currentUserUid: String?,
        val hiddenPublicAuthorUids: Set<String> = emptySet()
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val spots: StateFlow<List<SpotDetails>> = combine(
        combine(
            filterManager.selectedCategory,
            filterManager.selectedSource,
            filterManager.searchQuery,
            filterManager.activeFilterCenter,
            filterManager.activeRadiusMeters
        ) { category, source, query, filterCenter, radiusMeters ->
            FilterState(
                category = category,
                source = source,
                query = query,
                filterCenter = filterCenter,
                radiusMeters = radiusMeters,
                showStarredOnly = false,
                showPublicSpots = true,
                currentUserUid = null
            )
        },
        filterManager.showStarredOnly,
        settingsRepository.showPublicSpots,
        authService.currentUserFlow.map { it?.uid },
        filterManager.hiddenPublicAuthorUids
    ) { state, showStarredOnly, showPublicSpots, currentUserUid, hiddenPublicAuthorUids ->
        state.copy(
            showStarredOnly = showStarredOnly,
            showPublicSpots = showPublicSpots,
            currentUserUid = currentUserUid,
            hiddenPublicAuthorUids = hiddenPublicAuthorUids
        )
    }.flatMapLatest { state ->
        repository.getSpotsByCategory(state.category).map { list ->
            // Hide other users' public spots when the toggle is off, or when their author is hidden
            val visibilityFiltered = list.filterNot { detail ->
                isHiddenByPublicVisibility(
                    spot = detail.spot,
                    currentUserUid = state.currentUserUid,
                    showPublicSpots = state.showPublicSpots,
                    hiddenPublicAuthorUids = state.hiddenPublicAuthorUids
                )
            }
            // Apply source filtering
            val sourceFiltered = when (state.source) {
                "My Spots" -> visibilityFiltered.filter { it.spot.isEditableBy(state.currentUserUid) }
                "Public" -> visibilityFiltered.filter { it.spot.isOtherUsersPublic(state.currentUserUid) }
                "Imported" -> visibilityFiltered.filter { it.spot.effectiveOrigin == SpotOrigin.IMPORTED }
                else -> visibilityFiltered
            }
            // Apply starred filtering
            val starredFiltered = if (state.showStarredOnly) {
                sourceFiltered.filter { it.spot.isStarred }
            } else {
                sourceFiltered
            }
            // Then apply search query filtering
            val queryFiltered = if (state.query.isBlank()) {
                starredFiltered
            } else {
                starredFiltered.filter { detail -> matchesSearchQuery(detail.spot, state.query) }
            }
            // Then apply location & radius filtering if active
            val center = state.filterCenter
            if (center != null) {
                queryFiltered.filter { detail ->
                    val distance = LocationUtils.calculateDistance(
                        center.latitude,
                        center.longitude,
                        detail.spot.latitude,
                        detail.spot.longitude
                    )
                    distance <= state.radiusMeters
                }
            } else {
                queryFiltered
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun toggleShowStarredOnly() {
        filterManager.toggleShowStarredOnly()
    }

    fun setShowStarredOnly(show: Boolean) {
        filterManager.setShowStarredOnly(show)
    }

    fun setShowPublicSpots(show: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateShowPublicSpots(show)
            if (show) {
                try {
                    syncManager.syncPublicSpots()
                } catch (_: Exception) {
                    // Ignore sync errors on toggle
                }
            } else if (filterManager.selectedSource.value == "Public") {
                filterManager.selectSource("All")
            }
        }
    }

    fun setLocationFilter(center: FilterCenter?, radiusMeters: Double) {
        if (center is FilterCenter.GPS) {
            viewModelScope.launch {
                val currentLoc = locationProvider.getCurrentLocation()
                val finalCenter = if (currentLoc != null) {
                    FilterCenter.GPS(currentLoc.latitude, currentLoc.longitude)
                } else {
                    val gp = LocationUtils.resolveCityCoordinates(homeCity.value)
                    FilterCenter.GPS(gp.first, gp.second)
                }
                filterManager.setLocationFilter(finalCenter, radiusMeters)
            }
        } else {
            filterManager.setLocationFilter(center, radiusMeters)
        }
    }

    fun clearLocationFilter() {
        filterManager.clearLocationFilter()
    }

    fun selectCategory(category: String) {
        filterManager.selectCategory(category)
    }

    fun selectSource(source: String) {
        filterManager.selectSource(source)
    }

    fun setSearchQuery(query: String) {
        filterManager.setSearchQuery(query)
    }

    fun toggleHiddenPublicAuthor(uid: String) {
        filterManager.toggleHiddenPublicAuthor(uid)
    }

    fun setPublicAuthorHidden(uid: String, hidden: Boolean) {
        filterManager.setPublicAuthorHidden(uid, hidden)
    }

    fun clearHiddenPublicAuthors() {
        filterManager.clearHiddenPublicAuthors()
    }

    fun deleteSpots(ids: List<Long>, onCompleted: () -> Unit) {
        viewModelScope.launch {
            val uid = authService.currentUserFlow.first()?.uid
            val allSpots = spots.value
            ids.forEach { id ->
                allSpots.find { it.spot.id == id }?.let { detail ->
                    if (detail.spot.isDeletableBy(uid)) {
                        repository.deleteSpot(detail)
                        if (detail.spot.isEditableBy(uid)) {
                            syncManager.deleteSpotThumbnails(
                                detail.spot.uuid,
                                detail.images.map { it.uuid }
                            )
                            syncManager.deleteSpot(detail.spot.uuid)
                        }
                    }
                }
            }
            onCompleted()
        }
    }

    fun bulkUpdateStarred(ids: List<Long>, isStarred: Boolean, onCompleted: () -> Unit) {
        viewModelScope.launch {
            if (isStarred) {
                val currentStarredCount = repository.getStarredSpotsCount()
                val spotsList = spots.value
                val newStarsCount = ids.count { id ->
                    val spotDetails = spotsList.find { it.spot.id == id }
                    spotDetails != null && !spotDetails.spot.isStarred
                }
                if (currentStarredCount + newStarsCount > 100) {
                    _uiEvent.emit(UiEvent.StarLimitExceeded)
                    return@launch
                }
            }
            ids.forEach { id ->
                repository.updateSpotStarred(id, isStarred)
            }
            onCompleted()
        }
    }

    fun importPack(
        packFilePath: String,
        filesDir: String,
        cacheDir: String,
        onSuccess: (Int) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val currentPhotographer = settingsRepository.photographerName.first()
                val importedCount = repository.importPack(
                    packFilePath = packFilePath,
                    filesDir = filesDir,
                    cacheDir = cacheDir,
                    currentPhotographerName = currentPhotographer,
                    createThumbnail = { imagePath ->
                        photoProcessor.createThumbnailFromFile(imagePath)
                    }
                )
                onSuccess(importedCount)
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }
}
