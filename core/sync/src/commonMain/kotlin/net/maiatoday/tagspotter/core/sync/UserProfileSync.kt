package net.maiatoday.tagspotter.core.sync

import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import net.maiatoday.tagspotter.core.settings.SettingsRepository

@Serializable
data class UserProfileSettings(
    val photographerName: String = "",
    val homeCity: String = ""
) {
    fun nonBlankFieldsMap(): Map<String, String> = buildMap {
        val trimmedName = photographerName.trim()
        if (trimmedName.isNotEmpty()) put("photographerName", trimmedName)
        val trimmedCity = homeCity.trim()
        if (trimmedCity.isNotEmpty()) put("homeCity", trimmedCity)
    }

    fun isEmpty(): Boolean = photographerName.isBlank() && homeCity.isBlank()
}

data class UserProfileMergeResult(
    val localToApply: UserProfileSettings,
    val remoteToPush: UserProfileSettings
)

/**
 * Merges local and remote user profile settings so that:
 * - Non-blank remote values restore/update local settings.
 * - Blank/missing remote values never overwrite non-blank local settings; instead,
 *   the non-blank local value is scheduled to be pushed to the backend.
 * - Blank local values never overwrite remote settings.
 */
fun mergeUserProfile(
    local: UserProfileSettings,
    remote: UserProfileSettings?
): UserProfileMergeResult {
    val localName = local.photographerName.trim()
    val localCity = local.homeCity.trim()
    val remoteName = remote?.photographerName?.trim().orEmpty()
    val remoteCity = remote?.homeCity?.trim().orEmpty()

    val applyName = if (remoteName.isNotEmpty() && remoteName != localName) remoteName else ""
    val pushName = if (remoteName.isEmpty() && localName.isNotEmpty()) localName else ""

    val applyCity = if (remoteCity.isNotEmpty() && remoteCity != localCity) remoteCity else ""
    val pushCity = if (remoteCity.isEmpty() && localCity.isNotEmpty()) localCity else ""

    return UserProfileMergeResult(
        localToApply = UserProfileSettings(
            photographerName = applyName,
            homeCity = applyCity
        ),
        remoteToPush = UserProfileSettings(
            photographerName = pushName,
            homeCity = pushCity
        )
    )
}

internal suspend fun syncUserProfileWithSettings(
    userId: String,
    settingsRepository: SettingsRepository?,
    fetchRemote: suspend (String) -> UserProfileSettings?,
    saveRemote: suspend (String, UserProfileSettings) -> Unit
) {
    val repo = settingsRepository ?: return
    val local = UserProfileSettings(
        photographerName = repo.photographerName.first(),
        homeCity = repo.homeCity.first()
    )
    val remote = fetchRemote(userId)
    val merged = mergeUserProfile(local = local, remote = remote)

    if (merged.localToApply.photographerName.isNotBlank()) {
        repo.updatePhotographerName(merged.localToApply.photographerName)
    }
    if (merged.localToApply.homeCity.isNotBlank()) {
        repo.updateHomeCity(merged.localToApply.homeCity)
    }
    if (!merged.remoteToPush.isEmpty()) {
        saveRemote(userId, merged.remoteToPush)
    }
}
