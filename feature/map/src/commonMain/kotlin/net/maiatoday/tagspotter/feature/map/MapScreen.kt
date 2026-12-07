package net.maiatoday.tagspotter.feature.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import net.maiatoday.tagspotter.core.model.LocationUtils
import net.maiatoday.tagspotter.core.ui.getCategoryInactiveStatusLabel
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.ui.MapFocusTarget
import net.maiatoday.tagspotter.core.ui.SpotMapView
import net.maiatoday.tagspotter.core.ui.MapMarker
import net.maiatoday.tagspotter.core.ui.theme.categoryColors
import net.maiatoday.tagspotter.core.ui.theme.StatusBarAppearanceEffect
import net.maiatoday.tagspotter.feature.gallery.FilterBottomSheet
import net.maiatoday.tagspotter.feature.map.res.MapRes
import net.maiatoday.tagspotter.feature.map.res.stringResource
import net.maiatoday.tagspotter.core.ui.image.SpotAsyncImage
import net.maiatoday.tagspotter.core.ui.image.formatImageModel
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapScreen(
    onSpotClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    initialLatitude: Double? = null,
    initialLongitude: Double? = null,
    focusTarget: MapFocusTarget? = null,
    zoomLevel: Double = 14.0,
    extraMarkers: List<MapMarker> = emptyList(),
    applyStatusBarInsets: Boolean = true,
    showFilterControls: Boolean = true,
    viewModel: MapViewModel = koinViewModel()
) {
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val spots by viewModel.spots.collectAsStateWithLifecycle()
    val selectedSpot by viewModel.selectedSpot.collectAsStateWithLifecycle()
    val highlightedNonDbTarget by viewModel.highlightedNonDbTarget.collectAsStateWithLifecycle()
    val initialCenter by viewModel.initialMapCenter.collectAsStateWithLifecycle()

    LaunchedEffect(focusTarget) {
        if (focusTarget != null) {
            viewModel.focusSpot(focusTarget)
        }
    }

    val activeFilterCenter by viewModel.activeFilterCenter.collectAsStateWithLifecycle()
    val activeRadiusMeters by viewModel.activeRadiusMeters.collectAsStateWithLifecycle()
    val homeCityName by viewModel.homeCity.collectAsStateWithLifecycle()
    val selectedSource by viewModel.selectedSource.collectAsStateWithLifecycle()
    val showStarredOnly by viewModel.showStarredOnly.collectAsStateWithLifecycle()
    val showPublicSpots by viewModel.showPublicSpots.collectAsStateWithLifecycle()
    val hiddenPublicAuthorUids by viewModel.hiddenPublicAuthorUids.collectAsStateWithLifecycle()
    val publicPhotographers by viewModel.publicPhotographers.collectAsStateWithLifecycle()
    val currentUserUid by viewModel.currentUserUid.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val darkMapEnabled by viewModel.darkMapEnabled.collectAsStateWithLifecycle()
    val isSystemDark = isSystemInDarkTheme()
    val useDarkMap = isSystemDark && darkMapEnabled

    if (applyStatusBarInsets) {
        StatusBarAppearanceEffect(darkIcons = !useDarkMap)
    }

    var showFilterBottomSheet by remember { mutableStateOf(false) }

    // Map DB spots to MapMarkers (keeping any active filters, while also showing the selected DB spot if filtered out)
    val currentSelectedSpot = selectedSpot
    val currentNonDbTarget = highlightedNonDbTarget
    val displaySpots = if (currentSelectedSpot != null && spots.none { it.spot.id == currentSelectedSpot.spot.id }) {
        spots + currentSelectedSpot
    } else {
        spots
    }
    val matchedDbIdForNonDb = if (currentSelectedSpot == null && currentNonDbTarget != null) {
        displaySpots.firstOrNull { detail ->
            abs(detail.spot.latitude - currentNonDbTarget.latitude) < 1e-5 &&
                abs(detail.spot.longitude - currentNonDbTarget.longitude) < 1e-5
        }?.spot?.id
    } else {
        null
    }
    val dbMarkers = displaySpots.map { spotDetails ->
        MapMarker(
            id = spotDetails.spot.id,
            latitude = spotDetails.spot.latitude,
            longitude = spotDetails.spot.longitude,
            category = spotDetails.spot.category,
            status = spotDetails.spot.status,
            title = spotDetails.spot.category.replace("_", " ").replaceFirstChar { it.titlecase() },
            isStarred = spotDetails.spot.isStarred,
            isPublicCommunity = spotDetails.spot.isOtherUsersPublic(currentUserUid),
            isSelected = (currentSelectedSpot?.spot?.id == spotDetails.spot.id) ||
                (matchedDbIdForNonDb != null && matchedDbIdForNonDb == spotDetails.spot.id),
            onClick = {
                viewModel.selectSpot(spotDetails)
            }
        )
    }
    val additionalMarkers = extraMarkers.filter { extra ->
        dbMarkers.none { db ->
            abs(db.latitude - extra.latitude) < 1e-5 && abs(db.longitude - extra.longitude) < 1e-5
        }
    }.map { extra ->
        val matchesNonDbHighlight = currentNonDbTarget != null &&
            abs(extra.latitude - currentNonDbTarget.latitude) < 1e-5 &&
            abs(extra.longitude - currentNonDbTarget.longitude) < 1e-5
        if (matchesNonDbHighlight) extra.copy(isSelected = true) else extra
    }
    val nonDbFallbackMarker = if (
        currentNonDbTarget != null &&
        dbMarkers.none { abs(it.latitude - currentNonDbTarget.latitude) < 1e-5 && abs(it.longitude - currentNonDbTarget.longitude) < 1e-5 } &&
        additionalMarkers.none { abs(it.latitude - currentNonDbTarget.latitude) < 1e-5 && abs(it.longitude - currentNonDbTarget.longitude) < 1e-5 }
    ) {
        listOf(
            MapMarker(
                id = -1L,
                latitude = currentNonDbTarget.latitude,
                longitude = currentNonDbTarget.longitude,
                category = "graffiti",
                status = "active",
                title = currentNonDbTarget.title ?: "Selected Spot",
                isSelected = true,
                onClick = {}
            )
        )
    } else {
        emptyList()
    }
    val markers = dbMarkers + additionalMarkers + nonDbFallbackMarker

    val latchedFallbackCenter = remember(initialCenter != null) { initialCenter }

    val initialCenterState = when {
        initialLatitude != null && initialLongitude != null -> MapPoint(initialLatitude, initialLongitude)
        focusTarget != null -> MapPoint(focusTarget.latitude, focusTarget.longitude)
        else -> latchedFallbackCenter
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (initialCenterState != null) {
            SpotMapView(
                latitude = initialCenterState.latitude,
                longitude = initialCenterState.longitude,
                zoomLevel = zoomLevel,
                markers = markers,
                useDarkMap = useDarkMap,
                modifier = Modifier.fillMaxSize(),
                cameraRequestId = focusTarget?.requestId ?: 0L,
                radiusCircleCenterLatitude = activeFilterCenter?.latitude,
                radiusCircleCenterLongitude = activeFilterCenter?.longitude,
                radiusCircleMeters = activeRadiusMeters,
                onMapClick = { lat, lng ->
                    viewModel.selectSpot(null)
                },
                onMapReady = {
                    // map is ready
                }
            )
        }

        // Floating Top Filter Overlay Controls
        if (showFilterControls) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(if (applyStatusBarInsets) Modifier.statusBarsPadding() else Modifier)
                .padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LazyRow(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(28.dp)
                    )
                    .border(
                        width = 1.dp,
                        color = Color.Gray.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(28.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
            val categories = listOf("All") + Spot.CATEGORIES
            items(categories) { category ->
                val isSelected = selectedCategory == category
                val categoryColor = if (category == "All") {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.categoryColors.getColorForCategory(category)
                }

                Box(
                    modifier = Modifier
                        .background(
                            color = if (isSelected) categoryColor.copy(alpha = 0.15f) else Color.Transparent,
                            shape = RoundedCornerShape(20.dp)
                        )
                        .border(
                            width = 1.5.dp,
                            color = if (isSelected) categoryColor else Color.DarkGray,
                            shape = RoundedCornerShape(20.dp)
                        )
                        .clickable { viewModel.selectCategory(category) }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (category == "All") stringResource(MapRes.string.filter_all) else category.replace("_", " ").replaceFirstChar { it.titlecase() },
                        color = if (isSelected) categoryColor else Color.LightGray,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Floating Location/Source/Starred Filter Active Chip Row or [+ Add Filters] button
        val hasHiddenPhotographers = showPublicSpots && hiddenPublicAuthorUids.isNotEmpty()
        val hasMapActiveFilters = selectedSource != "All" || activeFilterCenter != null || showStarredOnly || searchQuery.isNotEmpty() || selectedCategory != "All" || hasHiddenPhotographers
        val mapActiveFiltersCount = (if (selectedSource != "All") 1 else 0) +
                (if (activeFilterCenter != null) 1 else 0) +
                (if (showStarredOnly) 1 else 0) +
                (if (searchQuery.isNotEmpty()) 1 else 0) +
                (if (selectedCategory != "All") 1 else 0) +
                (if (hasHiddenPhotographers) 1 else 0)

        if (hasMapActiveFilters) {
            LazyRow(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(24.dp)
                    )
                    .border(
                        width = 1.dp,
                        color = Color.Gray.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(24.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Category Chip
                if (selectedCategory != "All") {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.categoryColors.getColorForCategory(selectedCategory).copy(alpha = 0.2f), RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.categoryColors.getColorForCategory(selectedCategory).copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                                .clickable { showFilterBottomSheet = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = selectedCategory.replace("_", " ").replaceFirstChar { it.titlecase() },
                                color = MaterialTheme.categoryColors.getColorForCategory(selectedCategory),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(MapRes.string.content_desc_clear_category_filter),
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.selectCategory("All") }
                            )
                        }
                    }
                }

                // Search Query Chip
                if (searchQuery.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                .clickable { showFilterBottomSheet = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = stringResource(MapRes.string.search_query_chip_label, searchQuery),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(MapRes.string.content_desc_clear_search_query),
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.setSearchQuery("") }
                            )
                        }
                    }
                }

                // Source Chip
                if (selectedSource != "All") {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                .clickable { showFilterBottomSheet = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = selectedSource,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(MapRes.string.content_desc_clear_source_filter),
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.selectSource("All") }
                            )
                        }
                    }
                }

                // Location Chip
                if (activeFilterCenter != null) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                .clickable { showFilterBottomSheet = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${activeFilterCenter?.displayName} (${LocationUtils.getRadiusLabel(activeRadiusMeters)})",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(MapRes.string.content_desc_clear_location_filter),
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.clearLocationFilter() }
                            )
                        }
                    }
                }

                // Starred Only Chip
                if (showStarredOnly) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                .clickable { viewModel.toggleShowStarredOnly() }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = Color(0xFFFFD700)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(MapRes.string.starred_only_filter_label),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(MapRes.string.content_desc_clear_starred_filter),
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.setShowStarredOnly(false) }
                            )
                        }
                    }
                }

                // Hidden Photographers Chip
                if (hasHiddenPhotographers) {
                    item {
                        val count = hiddenPublicAuthorUids.size
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                .clickable { showFilterBottomSheet = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (count == 1) "1 photographer hidden" else "$count photographers hidden",
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear hidden photographers filter",
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.clearHiddenPublicAuthors() }
                            )
                        }
                    }
                }

                // Clear All Button
                if (mapActiveFiltersCount > 1) {
                    item {
                        Text(
                            text = stringResource(MapRes.string.clear_all_filters),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable {
                                    viewModel.setSearchQuery("")
                                    viewModel.selectCategory("All")
                                    viewModel.selectSource("All")
                                    viewModel.clearLocationFilter()
                                    viewModel.setShowStarredOnly(false)
                                    viewModel.clearHiddenPublicAuthors()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        } else {
            // Fallback Button
            Row(
                modifier = Modifier
                    .background(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .border(
                        width = 1.dp,
                        color = Color.Gray.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .clickable { showFilterBottomSheet = true }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(MapRes.string.add_filters_btn),
                    color = Color.LightGray,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
        }

        // Overlay Slide-up card for Selected Pin details
        AnimatedVisibility(
            visible = selectedSpot != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp)
        ) {
            val spot = selectedSpot
            if (spot != null) {
                val latestImage = spot.images.firstOrNull { it.isMain } ?: spot.images.maxByOrNull { it.timestamp }
                val isErased = spot.spot.status == "erased"

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (isErased) Color.DarkGray else MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(12.dp)
                        ),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Box(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (latestImage != null) {
                                val imageModel = remember(latestImage.imagePath, latestImage.thumbnailPath, latestImage.remoteThumbnailUrl) {
                                    formatImageModel(latestImage)
                                }
                                SpotAsyncImage(
                                    model = imageModel,
                                    contentDescription = null,
                                    remoteThumbnailUrl = latestImage.remoteThumbnailUrl,
                                    modifier = Modifier
                                        .size(90.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.DarkGray),
                                    contentScale = ContentScale.Crop
                                )
                            }

                            // Detail Info Column
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = spot.spot.category.replace("_", " ").replaceFirstChar { it.titlecase() },
                                        color = if (isErased) Color.Gray else MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (spot.spot.isStarred) {
                                        Icon(
                                            imageVector = Icons.Filled.Star,
                                            contentDescription = stringResource(MapRes.string.content_desc_starred_marker),
                                            tint = Color(0xFFFFD700),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (spot.spot.isOtherUsersPublic(currentUserUid)) {
                                        Row(
                                            modifier = Modifier
                                                .background(
                                                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.88f),
                                                    shape = RoundedCornerShape(4.dp)
                                                )
                                                .padding(horizontal = 5.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Public,
                                                contentDescription = "Public Spot",
                                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.size(11.dp)
                                            )
                                            Text(
                                                text = "PUBLIC",
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    if (isErased) {
                                        Text(
                                            text = "(${stringResource(spot.spot.category.getCategoryInactiveStatusLabel())})",
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                
                                Text(
                                    text = spot.spot.description.ifEmpty { stringResource(MapRes.string.no_description_added) },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                // Display tags
                                if (spot.spot.tags.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        spot.spot.tags.take(3).forEach { tag ->
                                            Text(
                                                text = "#$tag",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Button(
                                    onClick = { onSpotClick(spot.spot.id) },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isErased) Color.DarkGray else MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.background
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(vertical = 4.dp)
                                ) {
                                    Text(stringResource(MapRes.string.view_history_notes), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }

                        // Close icon overlay
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(MapRes.string.content_desc_close_details_overlay),
                            tint = Color.Gray,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(20.dp)
                                .clickable { viewModel.selectSpot(null) }
                        )
                    }
                }
            }
        }
    }

    if (showFilterBottomSheet) {
        FilterBottomSheet(
            onDismissRequest = { showFilterBottomSheet = false },
            currentCenter = activeFilterCenter,
            currentRadiusMeters = activeRadiusMeters,
            homeCityName = homeCityName,
            onApplyFilter = { center, radius ->
                viewModel.setLocationFilter(center, radius)
            },
            selectedSource = selectedSource,
            onApplySourceFilter = { viewModel.selectSource(it) },
            showStarredOnly = showStarredOnly,
            onApplyStarredFilter = { viewModel.setShowStarredOnly(it) },
            showPublicSpots = showPublicSpots,
            onApplyPublicSpotsFilter = { viewModel.setShowPublicSpots(it) },
            publicPhotographers = publicPhotographers,
            onTogglePublicPhotographer = { viewModel.toggleHiddenPublicAuthor(it) },
            onClearHiddenPhotographers = { viewModel.clearHiddenPublicAuthors() }
        )
    }
}
