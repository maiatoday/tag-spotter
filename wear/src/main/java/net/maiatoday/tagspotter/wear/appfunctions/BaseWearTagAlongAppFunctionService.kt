package net.maiatoday.tagspotter.wear.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint

/**
 * Wear OS AppFunctions entry point exposing read-only street art discovery and phone handoff
 * for TagSpotter on watches running Android 16 (API 36) or higher.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "WearTagAlongAppFunctionService",
    appFunctionXmlFileName = "wear_tagalong_app_function_service",
)
abstract class BaseWearTagAlongAppFunctionService : AppFunctionService() {

    protected open fun createBridge(): WearPhoneBridge = WearPhoneBridge.create(applicationContext)

    private val bridge: WearPhoneBridge by lazy { createBridge() }

    /**
     * Returns nearby street art spots for quick watch queries.
     *
     * Uses a cache-first strategy with a 15-minute freshness window to avoid unnecessary phone
     * wake-ups. If the watch cache is older than 15 minutes or missing, queries the paired phone
     * over the Wearable Data Layer and falls back to stale cached spots if the phone is unreachable.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getNearbySpots(): WearNearbySpotsResult = bridge.getNearbySpots()

    /**
     * Opens a specific street art spot on the user's paired phone in the TagSpotter app.
     *
     * @param spotId Numeric ID of the spot (from `getNearbySpots`) to open on the paired phone.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openSpotOnPhone(spotId: Long): WearOpenOnPhoneResult = bridge.openSpotOnPhone(spotId)
}
