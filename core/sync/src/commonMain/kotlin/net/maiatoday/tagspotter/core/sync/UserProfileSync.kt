package net.maiatoday.tagspotter.core.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    fun normalized(): UserProfileSettings = UserProfileSettings(
        photographerName = photographerName.trim(),
        homeCity = homeCity.trim()
    )

    fun isEmpty(): Boolean = photographerName.isBlank() && homeCity.isBlank()
}

data class UserProfileMergeResult(
    val localToApply: UserProfileSettings,
    val remoteToPush: UserProfileSettings
)

/**
 * Tracks failed local profile edits per user so they are retried on subsequent syncs
 * and cannot be overwritten by stale remote values before the write succeeds.
 */
internal class PendingUserProfileEdits {
    private val mutex = Mutex()
    private val pendingByUser = mutableMapOf<String, UserProfileSettings>()

    suspend fun record(userId: String, profile: UserProfileSettings) {
        val normalized = profile.normalized()
        if (normalized.isEmpty()) return
        mutex.withLock {
            val existing = pendingByUser[userId] ?: UserProfileSettings()
            pendingByUser[userId] = UserProfileSettings(
                photographerName = normalized.photographerName.ifEmpty { existing.photographerName },
                homeCity = normalized.homeCity.ifEmpty { existing.homeCity }
            )
        }
    }

    suspend fun get(userId: String): UserProfileSettings? = mutex.withLock {
        pendingByUser[userId]?.takeUnless { it.isEmpty() }
    }

    suspend fun clearIfMatching(userId: String, saved: UserProfileSettings) {
        val normalized = saved.normalized()
        mutex.withLock {
            val existing = pendingByUser[userId] ?: return
            val remainingName = if (normalized.photographerName.isNotEmpty() && existing.photographerName == normalized.photographerName) {
                ""
            } else {
                existing.photographerName
            }
            val remainingCity = if (normalized.homeCity.isNotEmpty() && existing.homeCity == normalized.homeCity) {
                ""
            } else {
                existing.homeCity
            }
            val remaining = UserProfileSettings(
                photographerName = remainingName,
                homeCity = remainingCity
            )
            if (remaining.isEmpty()) {
                pendingByUser.remove(userId)
            } else {
                pendingByUser[userId] = remaining
            }
        }
    }
}

/**
 * Merges local and remote user profile settings so that:
 * - Pending local edits that have not yet succeeded remotely are never overwritten by remote values.
 * - Non-blank remote values restore/update local settings when no pending local edit exists for that field.
 * - Blank/missing remote values never overwrite non-blank local settings; instead,
 *   the non-blank local value is scheduled to be pushed to the backend.
 * - Blank local values never overwrite remote settings.
 */
fun mergeUserProfile(
    local: UserProfileSettings,
    remote: UserProfileSettings?,
    pending: UserProfileSettings? = null
): UserProfileMergeResult {
    val localName = local.photographerName.trim()
    val localCity = local.homeCity.trim()
    val remoteName = remote?.photographerName?.trim().orEmpty()
    val remoteCity = remote?.homeCity?.trim().orEmpty()
    val pendingName = pending?.photographerName?.trim().orEmpty()
    val pendingCity = pending?.homeCity?.trim().orEmpty()

    val applyName = if (pendingName.isNotEmpty()) {
        ""
    } else if (remoteName.isNotEmpty() && remoteName != localName) {
        remoteName
    } else {
        ""
    }
    val pushName = if (pendingName.isNotEmpty()) {
        pendingName
    } else if (remoteName.isEmpty() && localName.isNotEmpty()) {
        localName
    } else {
        ""
    }

    val applyCity = if (pendingCity.isNotEmpty()) {
        ""
    } else if (remoteCity.isNotEmpty() && remoteCity != localCity) {
        remoteCity
    } else {
        ""
    }
    val pushCity = if (pendingCity.isNotEmpty()) {
        pendingCity
    } else if (remoteCity.isEmpty() && localCity.isNotEmpty()) {
        localCity
    } else {
        ""
    }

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

internal suspend fun saveUserProfileWithPending(
    userId: String,
    profile: UserProfileSettings,
    pendingEdits: PendingUserProfileEdits,
    writeRemote: suspend (String, UserProfileSettings) -> Unit
): Result<Unit> {
    val normalized = profile.normalized()
    if (normalized.isEmpty()) return Result.success(Unit)
    pendingEdits.record(userId, normalized)
    return try {
        writeRemote(userId, normalized)
        pendingEdits.clearIfMatching(userId, normalized)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}

/**
 * Reconciles local and remote profile settings.
 * Returns true if reconciliation completed cleanly, false if aborted or failed.
 */
internal suspend fun syncUserProfileWithSettings(
    userId: String,
    settingsRepository: SettingsRepository?,
    pendingEdits: PendingUserProfileEdits = PendingUserProfileEdits(),
    isStillActive: () -> Boolean = { true },
    fetchRemote: suspend (String) -> UserProfileSettings?,
    writeRemote: suspend (String, UserProfileSettings) -> Unit
): Boolean {
    val repo = settingsRepository ?: return true
    if (!isStillActive()) return false

    // 1. Flush any failed local edits before remote values can overwrite them
    val pendingBeforeFetch = pendingEdits.get(userId)
    if (pendingBeforeFetch != null) {
        val flushResult = saveUserProfileWithPending(userId, pendingBeforeFetch, pendingEdits, writeRemote)
        if (flushResult.isFailure) return false
    }

    // 2. Fetch remote profile (throws on network/HTTP/decode errors; returns null ONLY when doc does not exist)
    val remote = fetchRemote(userId)
    if (!isStillActive()) return false

    val local = UserProfileSettings(
        photographerName = repo.photographerName.first(),
        homeCity = repo.homeCity.first()
    )
    val currentPending = pendingEdits.get(userId)
    val merged = mergeUserProfile(local = local, remote = remote, pending = currentPending)

    if (!isStillActive()) return false

    if (merged.localToApply.photographerName.isNotBlank()) {
        repo.updatePhotographerName(merged.localToApply.photographerName)
    }
    if (merged.localToApply.homeCity.isNotBlank()) {
        repo.updateHomeCity(merged.localToApply.homeCity)
    }
    if (!merged.remoteToPush.isEmpty()) {
        val pushResult = saveUserProfileWithPending(userId, merged.remoteToPush, pendingEdits, writeRemote)
        if (pushResult.isFailure) return false
    }
    return true
}
