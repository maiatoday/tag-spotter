package net.maiatoday.tagspotter.feature.appfunctions

/**
 * Bridges Android AppFunctions with cold-start authentication hydration and best-effort
 * background cloud sync without coupling `:feature:appfunctions` directly to Firebase Auth
 * or WorkManager.
 */
interface AppFunctionAuthSyncBridge {
    /**
     * Hydrates the signed-in user UID (for example, from Firebase Auth into `SpotRepository.activeUid`
     * when Android wakes `TagSpotterApplication` directly via `AppFunctionService` without opening
     * `MainActivity`) and returns the hydrated UID, or `null` if signed out.
     */
    suspend fun hydrateActiveUid(): String?

    /**
     * Triggers a best-effort background cloud sync after a local mutation succeeds.
     * Implementations should be non-blocking and tolerate offline or transient sync failures.
     */
    fun triggerBackgroundSync()
}
