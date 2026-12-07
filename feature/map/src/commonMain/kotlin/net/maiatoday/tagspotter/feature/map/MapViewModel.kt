package net.maiatoday.tagspotter.feature.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotOrigin
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.model.FilterCenter
import net.maiatoday.tagspotter.core.model.LocationUtils
import net.maiatoday.tagspotter.core.settings.FilterManager
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.SyncManager
import net.maiatoday.tagspotter.core.ui.MapFocusTarget
import net.maiatoday.tagspotter.feature.gallery.PublicPhotographer
import net.maiatoday.tagspotter.feature.gallery.derivePublicPhotographers
import net.maiatoday.tagspotter.feature.gallery.isHiddenByPublicVisibility
import net.maiatoday.tagspotter.feature.gallery.matchesSearchQuery
import kotlin.math.abs
import kotlin.math.roundToInt

class MapViewModel(
    private val repository: SpotRepository,
    private val filterManager: FilterManager,
    private val settingsRepository: SettingsRepository,
    private val authService: AuthService,
    private val syncManager: SyncManager
) : ViewModel() {

    val homeCity: StateFlow<String> = settingsRepository.homeCity
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "Berlin"
        )

    val darkMapEnabled: StateFlow<Boolean> = settingsRepository.darkMapEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    private val _selectedSpot = MutableStateFlow<SpotDetails?>(null)
    val selectedSpot: StateFlow<SpotDetails?> = _selectedSpot.asStateFlow()

    private val _highlightedNonDbTarget = MutableStateFlow<MapFocusTarget?>(null)
    val highlightedNonDbTarget: StateFlow<MapFocusTarget?> = _highlightedNonDbTarget.asStateFlow()

    private var lastHandledFocusRequestId: Long = -1L
    private var focusJob: Job? = null

    val selectedCategory: StateFlow<String> = filterManager.selectedCategory
    val activeFilterCenter: StateFlow<FilterCenter?> = filterManager.activeFilterCenter
    val activeRadiusMeters: StateFlow<Double> = filterManager.activeRadiusMeters
    val selectedSource: StateFlow<String> = filterManager.selectedSource
    val showStarredOnly: StateFlow<Boolean> = filterManager.showStarredOnly
    val searchQuery: StateFlow<String> = filterManager.searchQuery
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

    init {
        viewModelScope.launch {
            combine(
                settingsRepository.showPublicSpots,
                authService.currentUserFlow.map { it?.uid },
                filterManager.hiddenPublicAuthorUids
            ) { showPublic, uid, hiddenUids ->
                Triple(showPublic, uid, hiddenUids)
            }.collect { (showPublic, uid, hiddenUids) ->
                val current = _selectedSpot.value?.spot
                if (current != null && isHiddenByPublicVisibility(current, uid, showPublic, hiddenUids)) {
                    _selectedSpot.value = null
                }
            }
        }
    }

    private data class MapFilterState(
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
            MapFilterState(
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
            val visibilityFiltered = list.filterNot { detail ->
                isHiddenByPublicVisibility(
                    spot = detail.spot,
                    currentUserUid = state.currentUserUid,
                    showPublicSpots = state.showPublicSpots,
                    hiddenPublicAuthorUids = state.hiddenPublicAuthorUids
                )
            }
            val sourceFiltered = when (state.source) {
                "My Spots" -> visibilityFiltered.filter { it.spot.isEditableBy(state.currentUserUid) }
                "Public" -> visibilityFiltered.filter { it.spot.isOtherUsersPublic(state.currentUserUid) }
                "Imported" -> visibilityFiltered.filter { it.spot.effectiveOrigin == SpotOrigin.IMPORTED }
                else -> visibilityFiltered
            }
            val starredFiltered = if (state.showStarredOnly) {
                sourceFiltered.filter { it.spot.isStarred }
            } else {
                sourceFiltered
            }
            val queryFiltered = if (state.query.isBlank()) {
                starredFiltered
            } else {
                starredFiltered.filter { detail -> matchesSearchQuery(detail.spot, state.query) }
            }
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

    fun selectCategory(category: String) {
        filterManager.selectCategory(category)
    }

    fun selectSpot(spot: SpotDetails?) {
        focusJob?.cancel()
        _selectedSpot.value = spot
        _highlightedNonDbTarget.value = null
    }

    fun focusSpot(target: MapFocusTarget) {
        if (target.requestId != 0L && target.requestId == lastHandledFocusRequestId) return
        lastHandledFocusRequestId = target.requestId

        focusJob?.cancel()
        focusJob = viewModelScope.launch {
            val allSpots = repository.getAllSpots().first()
            val trimmedId = target.spotId?.trim()?.takeIf { it.isNotEmpty() }
            val numericId = trimmedId?.toLongOrNull()

            val matchedById = if (trimmedId != null) {
                allSpots.firstOrNull { detail ->
                    (numericId != null && numericId > 0L && detail.spot.id == numericId) ||
                        detail.spot.uuid == trimmedId
                }
            } else {
                null
            }

            val matchedSpot = matchedById ?: allSpots.firstOrNull { detail ->
                abs(detail.spot.latitude - target.latitude) < 1e-5 &&
                    abs(detail.spot.longitude - target.longitude) < 1e-5
            }

            if (matchedSpot != null) {
                _selectedSpot.value = matchedSpot
                _highlightedNonDbTarget.value = null
            } else {
                _selectedSpot.value = null
                _highlightedNonDbTarget.value = target
            }
        }
    }

    fun selectSource(source: String) {
        filterManager.selectSource(source)
    }

    fun setSearchQuery(query: String) {
        filterManager.setSearchQuery(query)
    }

    fun setShowStarredOnly(show: Boolean) {
        filterManager.setShowStarredOnly(show)
    }

    fun toggleShowStarredOnly() {
        filterManager.toggleShowStarredOnly()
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
        filterManager.setLocationFilter(center, radiusMeters)
    }

    fun clearLocationFilter() {
        filterManager.clearLocationFilter()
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

    private fun resolveCityCoordinate(homeCityName: String): MapPoint {
        if (homeCityName.startsWith("Custom:")) {
            try {
                val coords = homeCityName.removePrefix("Custom:").trim().split(",")
                if (coords.size == 2) {
                    val lat = coords[0].trim().toDouble()
                    val lng = coords[1].trim().toDouble()
                    return MapPoint(lat, lng)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        return CITIES[homeCityName] ?: CITIES.getValue(LocationUtils.DEFAULT_CITY)
    }

    val initialMapCenter: StateFlow<MapPoint?> = combine(
        repository.getAllSpots(),
        settingsRepository.homeCity,
        settingsRepository.showPublicSpots,
        authService.currentUserFlow.map { it?.uid },
        filterManager.hiddenPublicAuthorUids
    ) { allSpots, homeCityName, showPublic, uid, hiddenUids ->
        val visibleSpots = allSpots.filterNot { detail ->
            isHiddenByPublicVisibility(detail.spot, uid, showPublic, hiddenUids)
        }
        if (visibleSpots.isNotEmpty()) {
            val groups = visibleSpots.groupBy { spotDetails ->
                Pair(
                    (spotDetails.spot.latitude * 10).roundToInt() / 10.0,
                    (spotDetails.spot.longitude * 10).roundToInt() / 10.0
                )
            }
            val mostPopulatedGroup = groups.maxByOrNull { it.value.size }
            if (mostPopulatedGroup != null) {
                val avgLat = mostPopulatedGroup.value.map { it.spot.latitude }.average()
                val avgLng = mostPopulatedGroup.value.map { it.spot.longitude }.average()
                MapPoint(avgLat, avgLng)
            } else {
                resolveCityCoordinate(homeCityName)
            }
        } else {
            resolveCityCoordinate(homeCityName)
        }
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    companion object {
        val CITIES = LocationUtils.CITIES.mapValues { (_, coords) ->
            MapPoint(coords.first, coords.second)
        }
    }
}
