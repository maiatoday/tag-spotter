package net.maiatoday.tagspotter.appfunctions

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import net.maiatoday.tagspotter.core.database.FakeSpotRepository
import net.maiatoday.tagspotter.core.model.SharedPack
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.FirebaseUserWrapper
import net.maiatoday.tagspotter.core.sync.SyncManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidAppFunctionAuthSyncBridgeTest {

    @Test
    fun hydrateActiveUid_populatesRepositoryOnColdStartWhenSignedIn() = runTest {
        val repo = FakeSpotRepository()
        val auth = StubAuthService(FirebaseUserWrapper(uid = "firebase-uid-42", email = "a@b.com", displayName = "Artist"))
        val sync = RecordingSyncManager()
        val bridge = AndroidAppFunctionAuthSyncBridge(repo, auth, sync, syncScope = this)

        assertNull(repo.activeUid)
        val uid = bridge.hydrateActiveUid()

        assertEquals("firebase-uid-42", uid)
        assertEquals("firebase-uid-42", repo.activeUid)
    }

    @Test
    fun hydrateActiveUid_clearsStaleUidWhenSignedOut() = runTest {
        val repo = FakeSpotRepository().apply { activeUid = "stale-uid" }
        val auth = StubAuthService(null)
        val sync = RecordingSyncManager()
        val bridge = AndroidAppFunctionAuthSyncBridge(repo, auth, sync, syncScope = this)

        val uid = bridge.hydrateActiveUid()

        assertNull(uid)
        assertNull(repo.activeUid)
    }

    @Test
    fun triggerBackgroundSync_invokesSyncNowAndSwallowsFailures() = runTest {
        val repo = FakeSpotRepository()
        val auth = StubAuthService(null)
        val sync = RecordingSyncManager(throwOnSync = true)
        val bridge = AndroidAppFunctionAuthSyncBridge(repo, auth, sync, syncScope = this)

        bridge.triggerBackgroundSync()
        advanceUntilIdle()

        assertEquals(1, sync.syncNowCalls)
    }

    private class StubAuthService(user: FirebaseUserWrapper?) : AuthService {
        private val flow = MutableStateFlow(user)
        override val currentUserFlow: Flow<FirebaseUserWrapper?> = flow
        override val isGoogleSignInSupported: Boolean = false
        override suspend fun signInWithGoogle(idToken: String?): Result<Unit> = Result.success(Unit)
        override suspend fun signInWithEmailAndPassword(email: String, password: String): Result<Unit> = Result.success(Unit)
        override suspend fun signUpWithEmailAndPassword(email: String, password: String): Result<Unit> = Result.success(Unit)
        override suspend fun sendPasswordResetEmail(email: String): Result<Unit> = Result.success(Unit)
        override suspend fun signOut() { flow.value = null }
    }

    private class RecordingSyncManager(
        private val throwOnSync: Boolean = false
    ) : SyncManager {
        var syncNowCalls: Int = 0
        override val isSyncing: StateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun syncNow() {
            syncNowCalls += 1
            if (throwOnSync) throw RuntimeException("Network unavailable")
        }
        override fun startRealtimeSync(userId: String) {}
        override fun stopRealtimeSync() {}
        override suspend fun deleteSpot(uuid: String) {}
        override suspend fun sharePack(title: String, description: String, authorName: String, spots: List<SpotDetails>): String = ""
        override suspend fun importPackByCode(code: String): SharedPack = SharedPack("", "", "", "", emptyList())
        override suspend fun saveImportedPack(sharedPack: SharedPack) {}
    }
}
