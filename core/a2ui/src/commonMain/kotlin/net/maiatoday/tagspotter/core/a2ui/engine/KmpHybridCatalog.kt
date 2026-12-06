package net.maiatoday.tagspotter.core.a2ui.engine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.contextable.a2ui4k.catalog.CoreCatalogItems
import com.contextable.a2ui4k.function.FunctionEvaluator
import com.contextable.a2ui4k.model.Accessibility
import com.contextable.a2ui4k.model.ActionEvent
import com.contextable.a2ui4k.model.Catalog
import com.contextable.a2ui4k.model.CatalogItem
import com.contextable.a2ui4k.model.CheckRule
import com.contextable.a2ui4k.model.ChildrenReference
import com.contextable.a2ui4k.model.DataChangeEvent
import com.contextable.a2ui4k.model.DataContext
import com.contextable.a2ui4k.model.DataReferenceParser
import com.contextable.a2ui4k.model.LiteralString
import com.contextable.a2ui4k.model.PathString
import com.contextable.a2ui4k.render.LocalUiDefinition
import kotlin.time.Clock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.maiatoday.tagspotter.core.ui.components.NeonArtistBioCard
import net.maiatoday.tagspotter.core.ui.components.NeonArtworkThumbnail
import net.maiatoday.tagspotter.core.ui.components.NeonMapPin
import net.maiatoday.tagspotter.core.ui.components.NeonMapPinOverlayWidget
import net.maiatoday.tagspotter.core.ui.components.NeonSpotCard
import net.maiatoday.tagspotter.core.ui.components.NeonTourCard
import net.maiatoday.tagspotter.core.ui.components.NeonTourWaypoint

const val NEON_HYBRID_CATALOG_ID = "https://tagspotter.maiatoday.net/a2ui/neon_hybrid_catalog/v1/catalog.json"

/**
 * Creates the KMP Hybrid Catalog combining standard CoreCatalog primitives
 * (Card, Column, Text, ChoicePicker, Button, etc.) with the 4 custom domain components
 * (SpotCard, TourCard, ArtistBioCard, MapPinOverlay) backed by :core:ui composables.
 */
fun createKmpHybridCatalog(): Catalog {
    val coreCatalog = CoreCatalogItems.asCatalog()

    val spotCardItem = CatalogItem(
        name = "SpotCard",
        compose = { componentId, data, _, dataContext, onEvent ->
            val title = data["title"].asString(dataContext) ?: ""
            val spotId = data["spotId"].asString(dataContext) ?: componentId
            val artist = data["artist"].asString(dataContext)
            val category = data["category"].asString(dataContext) ?: "graffiti"
            val imageUrl = data["imageUrl"].asString(dataContext)
            val tags = data["tags"].asStringList(dataContext) ?: emptyList()
            val distanceMeters = data["distanceMeters"].asDouble(dataContext)
            val latitude = data["latitude"].asDouble(dataContext)
            val longitude = data["longitude"].asDouble(dataContext)
            val isStarred = data["isStarred"].asBoolean(dataContext) ?: false
            val isSaved = data["isSaved"].asBoolean(dataContext) ?: false

            NeonSpotCard(
                title = title,
                spotId = spotId,
                artist = artist,
                imageUrl = imageUrl,
                tags = tags,
                distanceMeters = distanceMeters,
                latitude = latitude,
                longitude = longitude,
                isStarred = isStarred,
                onStarToggle = {
                    val path = data["isStarred"].asPath()
                    if (path != null) {
                        dataContext.update(path, !isStarred)
                    }
                    onEvent(
                        ActionEvent(
                            name = "toggle_star",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("spotId", spotId)
                                put("isStarred", !isStarred)
                            }
                        )
                    )
                },
                isSaved = isSaved,
                onSaveSpot = {
                    val path = data["isSaved"].asPath()
                    if (path != null) {
                        dataContext.update(path, true)
                    }
                    onEvent(
                        ActionEvent(
                            name = "save_spot",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("spotId", spotId)
                                put("title", title)
                                if (!artist.isNullOrBlank()) put("artist", artist)
                                put("category", category)
                                if (latitude != null) put("latitude", latitude)
                                if (longitude != null) put("longitude", longitude)
                                if (!imageUrl.isNullOrBlank()) put("imageUrl", imageUrl)
                                put("tags", JsonArray(tags.map { JsonPrimitive(it) }))
                            }
                        )
                    )
                },
                onViewOnMap = { lat, lon, t ->
                    onEvent(
                        ActionEvent(
                            name = "view_on_map",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("latitude", lat)
                                put("longitude", lon)
                                put("title", t)
                                put("spotId", spotId)
                            }
                        )
                    )
                },
                onCardClick = {
                    onEvent(
                        ActionEvent(
                            name = "open_spot_detail",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("spotId", spotId)
                            }
                        )
                    )
                }
            )
        }
    )

    val tourCardItem = CatalogItem(
        name = "TourCard",
        compose = { componentId, data, _, dataContext, onEvent ->
            val tourTitle = data["tourTitle"].asString(dataContext)
                ?: data["title"].asString(dataContext)
                ?: ""
            val description = data["description"].asString(dataContext) ?: ""
            val estimatedMinutes = data["estimatedMinutes"].asDouble(dataContext)?.toInt() ?: 0
            val totalDistanceKm = data["totalDistanceKm"].asDouble(dataContext) ?: 0.0

            val rawWaypoints = data["waypoints"]
            val waypoints = when (rawWaypoints) {
                is JsonArray -> rawWaypoints.mapIndexed { idx, element ->
                    val obj = element as? JsonObject
                    val lat = obj?.get("latitude")?.jsonPrimitive?.doubleOrNull ?: 0.0
                    val lon = obj?.get("longitude")?.jsonPrimitive?.doubleOrNull ?: 0.0
                    val wpTitle = obj?.get("title")?.jsonPrimitive?.contentOrNull ?: "Stop ${idx + 1}"
                    val wpAddress = obj?.get("address")?.jsonPrimitive?.contentOrNull
                    val wpImage = obj?.get("imageUrl")?.jsonPrimitive?.contentOrNull
                    val wpCompleted = obj?.get("completed")?.jsonPrimitive?.booleanOrNull ?: false
                    val wpIndex = obj?.get("index")?.jsonPrimitive?.intOrNull ?: (idx + 1)
                    NeonTourWaypoint(
                        index = wpIndex,
                        title = wpTitle,
                        address = wpAddress,
                        latitude = lat,
                        longitude = lon,
                        imageUrl = wpImage,
                        completed = wpCompleted
                    )
                }
                else -> emptyList()
            }

            NeonTourCard(
                tourTitle = tourTitle,
                description = description,
                estimatedMinutes = estimatedMinutes,
                totalDistanceKm = totalDistanceKm,
                waypoints = waypoints,
                onNavigateToStop = { stopIndex, lat, lon, title ->
                    onEvent(
                        ActionEvent(
                            name = "navigate_to_stop",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("stopIndex", stopIndex)
                                put("latitude", lat)
                                put("longitude", lon)
                                put("title", title)
                            }
                        )
                    )
                },
                onOpenInGoogleMaps = { routeWaypoints ->
                    onEvent(
                        ActionEvent(
                            name = "open_tour_in_google_maps",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("tourTitle", tourTitle)
                                put(
                                    "waypoints",
                                    JsonArray(
                                        routeWaypoints.map { wp ->
                                            buildJsonObject {
                                                put("latitude", wp.latitude)
                                                put("longitude", wp.longitude)
                                                put("title", wp.title)
                                            }
                                        }
                                    )
                                )
                            }
                        )
                    )
                }
            )
        }
    )

    val artistBioCardItem = CatalogItem(
        name = "ArtistBioCard",
        compose = { componentId, data, _, dataContext, onEvent ->
            val artistName = data["artistName"].asString(dataContext)
                ?: data["name"].asString(dataContext)
                ?: ""
            val bio = data["bio"].asString(dataContext) ?: ""
            val avatarUrl = data["avatarUrl"].asString(dataContext)
            val activeYears = data["activeYears"].asString(dataContext)
            val styles = data["styles"].asStringList(dataContext) ?: emptyList()

            val rawArtworks = data["artworks"]
            val artworks = when (rawArtworks) {
                is JsonArray -> rawArtworks.mapIndexed { idx, elem ->
                    val obj = elem as? JsonObject
                    val artId = obj?.get("id")?.jsonPrimitive?.contentOrNull ?: "art-$idx"
                    val artTitle = obj?.get("title")?.jsonPrimitive?.contentOrNull ?: ""
                    val artImage = obj?.get("imageUrl")?.jsonPrimitive?.contentOrNull ?: ""
                    NeonArtworkThumbnail(id = artId, title = artTitle, imageUrl = artImage)
                }
                else -> emptyList()
            }

            NeonArtistBioCard(
                artistName = artistName,
                bio = bio,
                avatarUrl = avatarUrl,
                activeYears = activeYears,
                styles = styles,
                artworks = artworks,
                onArtworkClick = { artId, title ->
                    onEvent(
                        ActionEvent(
                            name = "open_spot_detail",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("spotId", artId)
                                put("title", title)
                            }
                        )
                    )
                },
                onStyleClick = { style ->
                    onEvent(
                        ActionEvent(
                            name = "filter_by_style",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("style", style)
                            }
                        )
                    )
                }
            )
        }
    )

    val mapPinOverlayItem = CatalogItem(
        name = "MapPinOverlay",
        compose = { componentId, data, _, dataContext, onEvent ->
            val title = data["title"].asString(dataContext) ?: ""
            val centerLat = data["centerLatitude"].asDouble(dataContext)
                ?: data["latitude"].asDouble(dataContext)
                ?: 0.0
            val centerLon = data["centerLongitude"].asDouble(dataContext)
                ?: data["longitude"].asDouble(dataContext)
                ?: 0.0
            val zoomLevel = data["zoomLevel"].asDouble(dataContext)?.toFloat() ?: 14f

            val rawPins = data["pins"]
            val pins = when (rawPins) {
                is JsonArray -> rawPins.mapIndexed { idx, elem ->
                    val obj = elem as? JsonObject
                    val pId = obj?.get("id")?.jsonPrimitive?.contentOrNull ?: "pin-$idx"
                    val pTitle = obj?.get("title")?.jsonPrimitive?.contentOrNull ?: "Pin ${idx + 1}"
                    val pLat = obj?.get("latitude")?.jsonPrimitive?.doubleOrNull ?: 0.0
                    val pLon = obj?.get("longitude")?.jsonPrimitive?.doubleOrNull ?: 0.0
                    val pCategory = obj?.get("category")?.jsonPrimitive?.contentOrNull
                    NeonMapPin(id = pId, title = pTitle, latitude = pLat, longitude = pLon, category = pCategory)
                }
                else -> emptyList()
            }

            NeonMapPinOverlayWidget(
                title = title,
                centerLatitude = centerLat,
                centerLongitude = centerLon,
                zoomLevel = zoomLevel,
                pins = pins,
                onPinClick = { pinId, lat, lon, pinTitle ->
                    onEvent(
                        ActionEvent(
                            name = "view_on_map",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("spotId", pinId)
                                put("latitude", lat)
                                put("longitude", lon)
                                put("title", pinTitle)
                            }
                        )
                    )
                },
                onFocusCluster = { lat, lon, clusterTitle ->
                    onEvent(
                        ActionEvent(
                            name = "view_on_map",
                            surfaceId = "",
                            sourceComponentId = componentId,
                            timestamp = "",
                            context = buildJsonObject {
                                put("latitude", lat)
                                put("longitude", lon)
                                put("title", clusterTitle)
                            }
                        )
                    )
                }
            )
        }
    )

    val neonCardItem = CatalogItem(
        name = "Card",
        compose = { _, data, buildChild, _, _ ->
            val childId = DataReferenceParser.parseComponentRef(data["child"])?.componentId
            NeonA2uiCard {
                if (childId != null) {
                    buildChild(childId)
                }
            }
        }
    )

    val neonButtonItem = CatalogItem(
        name = "Button",
        compose = { componentId, data, buildChild, dataContext, onEvent ->
            val childId = when (val ref = DataReferenceParser.parseString(data["child"])) {
                is LiteralString -> ref.value
                is PathString -> dataContext.getString(ref.path)
                else -> null
            }
            val labelText = when (val ref = DataReferenceParser.parseString(data["label"])) {
                is LiteralString -> ref.value
                is PathString -> dataContext.getString(ref.path)
                else -> null
            }
            val variantRef = DataReferenceParser.parseString(data["variant"])
                ?: DataReferenceParser.parseString(data["usageHint"])
            val variantStr = when (variantRef) {
                is LiteralString -> variantRef.value
                is PathString -> dataContext.getString(variantRef.path)
                else -> null
            }
            val variant = when (variantStr?.lowercase()) {
                "primary" -> NeonButtonVariant.PRIMARY
                "borderless" -> NeonButtonVariant.BORDERLESS
                else -> NeonButtonVariant.SECONDARY
            }

            val actionElement = data["action"] as? JsonObject
            val eventData = actionElement?.get("event") as? JsonObject
            val functionCall = actionElement?.get("functionCall") as? JsonObject

            val rules = CheckRule.fromJsonArray(data["checks"])
            val checkFailures = CheckRule.evaluateAll(rules, dataContext)
            val enabled = checkFailures.isEmpty()

            val uiDefinition = LocalUiDefinition.current
            val surfaceId = uiDefinition?.surfaceId ?: "default"
            val a11yLabel = Accessibility.fromJson(data["accessibility"])?.resolveLabel(dataContext)

            val onClick: () -> Unit = handler@{
                if (functionCall != null) {
                    val call = functionCall["call"]?.jsonPrimitive?.contentOrNull ?: return@handler
                    val args = functionCall["args"] as? JsonObject
                    FunctionEvaluator.evaluate(call, args, dataContext)
                    return@handler
                }
                val actionName = eventData?.get("name")?.jsonPrimitive?.contentOrNull ?: "click"
                val contextObject = eventData?.get("context") as? JsonObject
                val resolvedContext = resolveKmpActionContext(contextObject, dataContext)
                @OptIn(kotlin.time.ExperimentalTime::class)
                val timestamp = Clock.System.now().toString()
                onEvent(
                    ActionEvent(
                        name = actionName,
                        surfaceId = surfaceId,
                        sourceComponentId = componentId,
                        timestamp = timestamp,
                        context = resolvedContext
                    )
                )
            }

            Column {
                NeonA2uiButton(
                    variant = variant,
                    enabled = enabled,
                    onClick = onClick
                ) {
                    when {
                        childId != null -> buildChild(childId)
                        labelText != null -> Text(labelText)
                        a11yLabel != null -> Text(a11yLabel)
                        else -> Text("Button")
                    }
                }
                checkFailures.firstOrNull()?.let { failure ->
                    Text(
                        text = failure,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    )

    val neonColumnItem = CatalogItem(
        name = "Column",
        compose = { _, data, buildChild, dataContext, _ ->
            val children = (DataReferenceParser.parseChildren(data["children"]) as? ChildrenReference.ExplicitList)
                ?.componentIds ?: emptyList()
            val justifyRef = DataReferenceParser.parseString(data["justify"])
                ?: DataReferenceParser.parseString(data["distribution"])
            val justify = when (justifyRef) {
                is LiteralString -> justifyRef.value
                is PathString -> dataContext.getString(justifyRef.path)
                else -> null
            }
            val alignRef = DataReferenceParser.parseString(data["align"])
                ?: DataReferenceParser.parseString(data["alignment"])
            val align = when (alignRef) {
                is LiteralString -> alignRef.value
                is PathString -> dataContext.getString(alignRef.path)
                else -> null
            }
            val verticalArrangement = when (justify?.lowercase()) {
                "center" -> Arrangement.spacedBy(NEON_A2UI_DEFAULT_SPACING, Alignment.CenterVertically)
                "end" -> Arrangement.spacedBy(NEON_A2UI_DEFAULT_SPACING, Alignment.Bottom)
                "spacebetween" -> Arrangement.SpaceBetween
                "spacearound" -> Arrangement.SpaceAround
                "spaceevenly" -> Arrangement.SpaceEvenly
                else -> Arrangement.spacedBy(NEON_A2UI_DEFAULT_SPACING)
            }
            val horizontalAlignment = when (align?.lowercase()) {
                "center" -> Alignment.CenterHorizontally
                "end" -> Alignment.End
                else -> Alignment.Start
            }
            val needsFullWidth = justify?.lowercase() in listOf(
                "spacebetween", "spacearound", "spaceevenly"
            )
            Column(
                modifier = if (needsFullWidth) Modifier.fillMaxWidth() else Modifier,
                verticalArrangement = verticalArrangement,
                horizontalAlignment = horizontalAlignment
            ) {
                children.forEach { childId -> buildChild(childId) }
            }
        }
    )

    val neonRowItem = CatalogItem(
        name = "Row",
        compose = { _, data, buildChild, dataContext, _ ->
            val children = (DataReferenceParser.parseChildren(data["children"]) as? ChildrenReference.ExplicitList)
                ?.componentIds ?: emptyList()
            val justifyRef = DataReferenceParser.parseString(data["justify"])
                ?: DataReferenceParser.parseString(data["distribution"])
            val justify = when (justifyRef) {
                is LiteralString -> justifyRef.value
                is PathString -> dataContext.getString(justifyRef.path)
                else -> null
            }
            val alignRef = DataReferenceParser.parseString(data["align"])
                ?: DataReferenceParser.parseString(data["alignment"])
            val align = when (alignRef) {
                is LiteralString -> alignRef.value
                is PathString -> dataContext.getString(alignRef.path)
                else -> null
            }
            val horizontalArrangement = when (justify?.lowercase()) {
                "center" -> Arrangement.spacedBy(NEON_A2UI_DEFAULT_SPACING, Alignment.CenterHorizontally)
                "end" -> Arrangement.spacedBy(NEON_A2UI_DEFAULT_SPACING, Alignment.End)
                "spacebetween" -> Arrangement.SpaceBetween
                "spacearound" -> Arrangement.SpaceAround
                "spaceevenly" -> Arrangement.SpaceEvenly
                else -> Arrangement.spacedBy(NEON_A2UI_DEFAULT_SPACING)
            }
            val verticalAlignment = when (align?.lowercase()) {
                "center" -> Alignment.CenterVertically
                "end" -> Alignment.Bottom
                else -> Alignment.Top
            }
            val needsFullWidth = justify?.lowercase() in listOf(
                "spacebetween", "spacearound", "spaceevenly"
            )
            Row(
                modifier = if (needsFullWidth) Modifier.fillMaxWidth() else Modifier,
                horizontalArrangement = horizontalArrangement,
                verticalAlignment = verticalAlignment
            ) {
                children.forEach { childId -> buildChild(childId) }
            }
        }
    )

    val neonChoicePickerItem = CatalogItem(
        name = "ChoicePicker",
        compose = { _, data, _, dataContext, onEvent ->
            val uiDefinition = LocalUiDefinition.current
            val surfaceId = uiDefinition?.surfaceId ?: "default"

            val groupLabel = when (val ref = DataReferenceParser.parseString(data["label"])) {
                is LiteralString -> ref.value
                is PathString -> dataContext.getString(ref.path)
                else -> null
            }
            val variant = data["variant"]?.jsonPrimitive?.contentOrNull
            // Default to mutuallyExclusive (single-select) to match A2UI v0.9 & Jetpack A2UI
            val multipleSelection = variant.equals("multipleSelection", ignoreCase = true)
            val displayStyle = data["displayStyle"]?.jsonPrimitive?.contentOrNull
            val filterable = data["filterable"]?.jsonPrimitive?.booleanOrNull ?: false

            val options = (data["options"] as? JsonArray)?.mapNotNull { optElement ->
                val optObj = optElement as? JsonObject ?: return@mapNotNull null
                val labelResolved = when (val ref = DataReferenceParser.parseString(optObj["label"])) {
                    is LiteralString -> ref.value
                    is PathString -> dataContext.getString(ref.path)
                    else -> null
                } ?: return@mapNotNull null
                val optValue = optObj["value"]?.jsonPrimitive?.contentOrNull ?: labelResolved
                labelResolved to optValue
            } ?: emptyList()

            val valueElement = data["value"]
            val valuePath = (valueElement as? JsonObject)?.get("path")?.jsonPrimitive?.contentOrNull
            val selections = when {
                valuePath != null -> {
                    dataContext.getStringList(valuePath)
                        ?: dataContext.getString(valuePath)?.let { listOf(it) }
                        ?: emptyList()
                }
                valueElement is JsonArray -> valueElement.mapNotNull { it.jsonPrimitive.contentOrNull }
                valueElement is JsonPrimitive && valueElement.isString -> listOf(valueElement.content)
                else -> emptyList()
            }

            var selectedValues by remember(selections) { mutableStateOf(selections.toSet()) }
            val rules = CheckRule.fromJsonArray(data["checks"])
            val checkFailures = CheckRule.evaluateAll(rules, dataContext)

            NeonA2uiChoicePicker(
                label = groupLabel,
                options = options,
                selectedValues = selectedValues,
                multipleSelection = multipleSelection,
                displayStyle = displayStyle,
                filterable = filterable,
                errorMessage = checkFailures.firstOrNull(),
                onSelectionChange = { updated ->
                    selectedValues = updated
                    if (valuePath != null) {
                        dataContext.update(valuePath, updated.toList())
                        onEvent(
                            DataChangeEvent(
                                surfaceId = surfaceId,
                                path = valuePath,
                                value = updated.joinToString(","),
                                jsonValue = JsonArray(updated.map { JsonPrimitive(it) })
                            )
                        )
                    }
                }
            )
        }
    )

    return coreCatalog + Catalog.of(
        NEON_HYBRID_CATALOG_ID,
        neonCardItem,
        neonButtonItem,
        neonColumnItem,
        neonRowItem,
        neonChoicePickerItem,
        spotCardItem,
        tourCardItem,
        artistBioCardItem,
        mapPinOverlayItem
    )
}

internal fun resolveKmpActionContext(contextObject: JsonObject?, dataContext: DataContext): JsonObject? {
    if (contextObject == null || contextObject.isEmpty()) return null
    val resolved = mutableMapOf<String, JsonElement>()
    for ((key, value) in contextObject) {
        val resolvedValue = resolveKmpActionElement(value, dataContext)
        if (resolvedValue != null) {
            resolved[key] = resolvedValue
        }
    }
    return if (resolved.isNotEmpty()) JsonObject(resolved) else null
}

/**
 * Recursively resolves action context values:
 * - `{"path": "..."}` → resolved from [dataContext]
 * - `{"call": "...", "args": ...}` → evaluated via [FunctionEvaluator]
 * - [JsonPrimitive] → preserved verbatim
 * - [JsonArray] → each element resolved recursively (preserving literal arrays such as `waypoints`)
 * - Other [JsonObject] → each entry resolved recursively
 */
private fun resolveKmpActionElement(value: JsonElement, dataContext: DataContext): JsonElement? = when {
    value is JsonObject && value.containsKey("path") -> {
        val path = value["path"]?.jsonPrimitive?.contentOrNull ?: ""
        dataContext.get(path)
    }
    value is JsonObject && value.containsKey("call") -> {
        val call = value["call"]?.jsonPrimitive?.contentOrNull
        val args = value["args"] as? JsonObject
        if (call != null) FunctionEvaluator.evaluate(call, args, dataContext) else null
    }
    value is JsonPrimitive -> value
    value is JsonArray -> JsonArray(value.mapNotNull { resolveKmpActionElement(it, dataContext) })
    value is JsonObject -> {
        val entries = mutableMapOf<String, JsonElement>()
        for ((k, v) in value) {
            val resolvedEntry = resolveKmpActionElement(v, dataContext)
            if (resolvedEntry != null) {
                entries[k] = resolvedEntry
            }
        }
        JsonObject(entries)
    }
    else -> null
}

private fun JsonElement?.asString(dataContext: DataContext): String? = when (this) {
    null -> null
    is JsonPrimitive -> contentOrNull
    is JsonObject -> get("path")?.jsonPrimitive?.contentOrNull?.let { dataContext.getString(it) }
    else -> null
}

private fun JsonElement?.asDouble(dataContext: DataContext): Double? = when (this) {
    null -> null
    is JsonPrimitive -> doubleOrNull ?: contentOrNull?.toDoubleOrNull()
    is JsonObject -> get("path")?.jsonPrimitive?.contentOrNull?.let { dataContext.getNumber(it) }
    else -> null
}

private fun JsonElement?.asBoolean(dataContext: DataContext): Boolean? = when (this) {
    null -> null
    is JsonPrimitive -> booleanOrNull ?: (contentOrNull == "true")
    is JsonObject -> get("path")?.jsonPrimitive?.contentOrNull?.let { dataContext.getBoolean(it) }
    else -> null
}

private fun JsonElement?.asStringList(dataContext: DataContext): List<String>? = when (this) {
    null -> null
    is JsonArray -> mapNotNull { it.jsonPrimitive.contentOrNull }
    is JsonObject -> get("path")?.jsonPrimitive?.contentOrNull?.let { dataContext.getStringList(it) }
    else -> null
}

private fun JsonElement?.asPath(): String? = when (this) {
    is JsonObject -> get("path")?.jsonPrimitive?.contentOrNull
    else -> null
}
