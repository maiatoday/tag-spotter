package net.maiatoday.tagspotter.appfunctions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.SyncManager
import net.maiatoday.tagspotter.feature.appfunctions.AppFunctionAuthSyncBridge

/**
 * Android implementation of [AppFunctionAuthSyncBridge] that hydrates [SpotRepository.activeUid]
 * from Firebase Auth on cold-start AppFunctionService wake-ups and triggers non-blocking
 * best-effort background sync via [SyncManager].
 */
class AndroidAppFunctionAuthSyncBridge(
    private val spotRepository: SpotRepository,
    private val authService: AuthService,
    private val syncManager: SyncManager,
    private val syncScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : AppFunctionAuthSyncBridge {

    override suspend fun hydrateActiveUid(): String? {
        val hydratedUid = runCatching {
            authService.currentUserFlow.first()?.uid
        }.getOrNull()?.takeIf { it.isNotBlank() }

        spotRepository.activeUid = hydratedUid
        return hydratedUid
    }

    override fun triggerBackgroundSync() {
        syncScope.launch {
            runCatching {
                syncManager.syncNow()
            }
        }
    }
}
