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
            writeRemote = { _, profile -> pushed = profile }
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
            writeRemote = { uid, profile ->
                pushedUserId = uid
                pushed = profile
            }
        )

        assertEquals("Maia", settingsRepo.photographerName.first())
        assertEquals("Cape Town", settingsRepo.homeCity.first())
        assertEquals("uid-2", pushedUserId)
        assertEquals(UserProfileSettings(photographerName = "Maia", homeCity = "Cape Town"), pushed)
    }

    @Test
    fun failedSaveIsRetainedAndFlushedBeforeRemoteCanOverwrite() = runTest {
        val settingsRepo = FakeSettingsRepository(initialName = "NewName", initialHomeCity = "Berlin")
        val pendingEdits = PendingUserProfileEdits()
        var failWrites = true
        val written = mutableListOf<UserProfileSettings>()

        val failedResult = saveUserProfileWithPending(
            userId = "uid-3",
            profile = UserProfileSettings(photographerName = "NewName"),
            pendingEdits = pendingEdits,
            writeRemote = { _, profile ->
                if (failWrites) throw IllegalStateException("offline")
                written.add(profile)
            }
        )
        assertTrue(failedResult.isFailure)

        // While offline, sync fails at flushing pending edit and does NOT overwrite local NewName with OldName
        val offlineSyncOk = syncUserProfileWithSettings(
            userId = "uid-3",
            settingsRepository = settingsRepo,
            pendingEdits = pendingEdits,
            fetchRemote = { UserProfileSettings(photographerName = "OldName", homeCity = "London") },
            writeRemote = { _, profile ->
                if (failWrites) throw IllegalStateException("offline")
                written.add(profile)
            }
        )
        assertEquals(false, offlineSyncOk)
        assertEquals("NewName", settingsRepo.photographerName.first())

        // Once online, pending edit is flushed first, then remote homeCity is restored
        failWrites = false
        val onlineSyncOk = syncUserProfileWithSettings(
            userId = "uid-3",
            settingsRepository = settingsRepo,
            pendingEdits = pendingEdits,
            fetchRemote = { UserProfileSettings(photographerName = "NewName", homeCity = "London") },
            writeRemote = { _, profile -> written.add(profile) }
        )
        assertTrue(onlineSyncOk)
        assertEquals(listOf(UserProfileSettings(photographerName = "NewName")), written)
        assertEquals("NewName", settingsRepo.photographerName.first())
        assertEquals("London", settingsRepo.homeCity.first())
        assertNull(pendingEdits.get("uid-3"))
    }

    @Test
    fun syncAbortsWithoutOverwritingLocalSettingsWhenActiveAccountChanges() = runTest {
        val settingsRepo = FakeSettingsRepository(initialName = "AccountB", initialHomeCity = "Paris")
        var activeUid = "account-a"

        val completed = syncUserProfileWithSettings(
            userId = "account-a",
            settingsRepository = settingsRepo,
            isStillActive = { activeUid == "account-a" },
            fetchRemote = {
                // Account switches mid-flight
                activeUid = "account-b"
                UserProfileSettings(photographerName = "AccountA", homeCity = "Rome")
            },
            writeRemote = { _, _ -> error("Should not write after account switch") }
        )

        assertEquals(false, completed)
        assertEquals("AccountB", settingsRepo.photographerName.first())
        assertEquals("Paris", settingsRepo.homeCity.first())
    }
}
