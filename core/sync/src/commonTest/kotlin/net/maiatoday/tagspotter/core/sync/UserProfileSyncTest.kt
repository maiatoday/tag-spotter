package net.maiatoday.tagspotter.core.sync

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.maiatoday.tagspotter.core.settings.FakeSettingsRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserProfileSyncTest {

    @Test
    fun remoteValuesRestoreEmptyLocalAndDefaultCity() {
        val result = mergeUserProfile(
            local = UserProfileSettings(photographerName = "", homeCity = "Berlin"),
            remote = UserProfileSettings(photographerName = "Maia", homeCity = "London")
        )

        assertEquals("Maia", result.localToApply.photographerName)
        assertEquals("London", result.localToApply.homeCity)
        assertTrue(result.remoteToPush.isEmpty())
    }

    @Test
    fun emptyRemoteNeverOverwritesNonBlankLocalAndSchedulesPush() {
        val result = mergeUserProfile(
            local = UserProfileSettings(photographerName = "Maia", homeCity = "Cape Town"),
            remote = UserProfileSettings(photographerName = "", homeCity = "   ")
        )

        assertTrue(result.localToApply.isEmpty())
        assertEquals("Maia", result.remoteToPush.photographerName)
        assertEquals("Cape Town", result.remoteToPush.homeCity)
    }

    @Test
    fun nullRemoteSchedulesLocalNonBlankValuesForPush() {
        val result = mergeUserProfile(
            local = UserProfileSettings(photographerName = "Maia", homeCity = "Milan"),
            remote = null
        )

        assertTrue(result.localToApply.isEmpty())
        assertEquals("Maia", result.remoteToPush.photographerName)
        assertEquals("Milan", result.remoteToPush.homeCity)
    }

    @Test
    fun partialRemoteRestoresRemoteFieldAndPushesMissingLocalField() {
        val result = mergeUserProfile(
            local = UserProfileSettings(photographerName = "", homeCity = "Lisbon"),
            remote = UserProfileSettings(photographerName = "Maia", homeCity = "")
        )

        assertEquals("Maia", result.localToApply.photographerName)
        assertEquals("", result.localToApply.homeCity)
        assertEquals("", result.remoteToPush.photographerName)
        assertEquals("Lisbon", result.remoteToPush.homeCity)
    }

    @Test
    fun matchingLocalAndRemoteProducesNoOps() {
        val result = mergeUserProfile(
            local = UserProfileSettings(photographerName = "Maia", homeCity = "London"),
            remote = UserProfileSettings(photographerName = "Maia", homeCity = "London")
        )

        assertTrue(result.localToApply.isEmpty())
        assertTrue(result.remoteToPush.isEmpty())
    }

    @Test
    fun nonBlankFieldsMapOmitsBlankFieldsAndTrimsValues() {
        val onlyCity = UserProfileSettings(photographerName = "   ", homeCity = " Tokyo ").nonBlankFieldsMap()
        assertEquals(mapOf("homeCity" to "Tokyo"), onlyCity)

        val empty = UserProfileSettings(photographerName = "", homeCity = "").nonBlankFieldsMap()
        assertTrue(empty.isEmpty())
    }

    @Test
    fun syncUserProfileWithSettingsRestoresRemoteWithoutOverwritingWithEmpty() = runTest {
        val settingsRepo = FakeSettingsRepository(initialName = "", initialHomeCity = "Berlin")
        var pushed: UserProfileSettings? = null

        syncUserProfileWithSettings(
            userId = "uid-1",
            settingsRepository = settingsRepo,
            fetchRemote = { UserProfileSettings(photographerName = "Maia", homeCity = "London") },
            saveRemote = { _, profile -> pushed = profile }
        )

        assertEquals("Maia", settingsRepo.photographerName.first())
        assertEquals("London", settingsRepo.homeCity.first())
        assertNull(pushed)
    }

    @Test
    fun syncUserProfileWithSettingsSeedsRemoteWhenRemoteIsEmpty() = runTest {
        val settingsRepo = FakeSettingsRepository(initialName = "Maia", initialHomeCity = "Cape Town")
        var pushedUserId: String? = null
        var pushed: UserProfileSettings? = null

        syncUserProfileWithSettings(
            userId = "uid-2",
            settingsRepository = settingsRepo,
            fetchRemote = { null },
            saveRemote = { uid, profile ->
                pushedUserId = uid
                pushed = profile
            }
        )

        assertEquals("Maia", settingsRepo.photographerName.first())
        assertEquals("Cape Town", settingsRepo.homeCity.first())
        assertEquals("uid-2", pushedUserId)
        assertEquals(UserProfileSettings(photographerName = "Maia", homeCity = "Cape Town"), pushed)
    }
}
