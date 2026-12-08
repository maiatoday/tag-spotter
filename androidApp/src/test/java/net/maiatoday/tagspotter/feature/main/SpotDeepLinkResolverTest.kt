package net.maiatoday.tagspotter.feature.main

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import net.maiatoday.tagspotter.core.database.FakeSpotRepository
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.sync.AuthService
import net.maiatoday.tagspotter.core.sync.FirebaseUserWrapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SpotDeepLinkResolverTest {

    @Test
    fun extractSpotUuidFromUriParsesValidSpotDeepLink() {
        assertEquals(
            "abc-123-uuid",
            MainActivity.extractSpotUuidFromUri("tagspotter://spot/abc-123-uuid")
        )
        assertEquals(
            "abc-123-uuid",
            MainActivity.extractSpotUuidFromUri("tagspotter://spot/abc-123-uuid/")
        )
        assertEquals(
            "abc-123-uuid",
            MainActivity.extractSpotUuidFromUri("tagspotter://spot/abc-123-uuid?source=appfunction")
        )
    }

    @Test
    fun extractSpotUuidFromUriReturnsNullForInvalidOrOtherUris() {
        assertNull(MainActivity.extractSpotUuidFromUri(null))
        assertNull(MainActivity.extractSpotUuidFromUri(""))
        assertNull(MainActivity.extractSpotUuidFromUri("tagspotter://spot"))
        assertNull(MainActivity.extractSpotUuidFromUri("tagspotter://spot/"))
        assertNull(MainActivity.extractSpotUuidFromUri("tagspotter://tagalong"))
        assertNull(MainActivity.extractSpotUuidFromUri("https://example.com/spot/abc-123"))
    }

    @Test
    fun resolveSpotIdByUuidFindsMatchingSpotAndHandlesMissingGracefully() = runTest {
        val repo = FakeSpotRepository()
        val savedId = repo.saveSpot(
            spot = Spot(
                uuid = "spot-uuid-42",
                latitude = 52.52,
                longitude = 13.405,
                createdAt = 1_000L,
                description = "Berlin mural",
                tags = emptyList(),
                category = "Mural",
                status = "Still There"
            ),
            imagePath = "",
            thumbnailPath = ""
        )

        assertEquals(savedId, MainActivity.resolveSpotIdByUuid("spot-uuid-42", repo))
        assertEquals(savedId, MainActivity.resolveSpotIdByUuid("  spot-uuid-42  ", repo))
        assertNull(MainActivity.resolveSpotIdByUuid("unknown-uuid", repo))
        assertNull(MainActivity.resolveSpotIdByUuid("   ", repo))
    }

    @Test
    fun resolveSpotIdByUuidHydratesActiveUidFromAuthServiceWhenUnset() = runTest {
        val repo = FakeSpotRepository()
        val fakeAuth = object : AuthService {
            override val currentUserFlow: StateFlow<FirebaseUserWrapper?> =
                MutableStateFlow(FirebaseUserWrapper("user-99", "user@example.com", "User"))
            override val isGoogleSignInSupported: Boolean = false
            override suspend fun signInWithGoogle(idToken: String?): Result<Unit> = Result.success(Unit)
            override suspend fun signInWithEmailAndPassword(email: String, password: String): Result<Unit> = Result.success(Unit)
            override suspend fun signUpWithEmailAndPassword(email: String, password: String): Result<Unit> = Result.success(Unit)
            override suspend fun sendPasswordResetEmail(email: String): Result<Unit> = Result.success(Unit)
            override suspend fun signOut() {}
        }

        val savedId = repo.saveSpot(
            spot = Spot(
                uuid = "private-uuid-1",
                latitude = 52.52,
                longitude = 13.405,
                createdAt = 2_000L,
                description = "Private mural",
                tags = emptyList(),
                category = "Mural",
                status = "Still There"
            ),
            imagePath = "",
            thumbnailPath = ""
        )
        assertNull(repo.activeUid)

        assertEquals(savedId, MainActivity.resolveSpotIdByUuid("private-uuid-1", repo, fakeAuth))
        assertEquals("user-99", repo.activeUid)
    }
}
