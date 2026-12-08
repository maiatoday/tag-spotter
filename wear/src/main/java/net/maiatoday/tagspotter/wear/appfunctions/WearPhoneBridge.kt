package net.maiatoday.tagspotter.wear.appfunctions

import android.content.Context
import android.util.Log
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.core.content.edit
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import net.maiatoday.tagspotter.core.model.SpotDetails

/**
 * Snapshot of nearby spots cached in `tagspotter_wear_prefs`.
 */
data class CachedSpotsEntry(
    val spots: List<SpotDetails>,
    val updatedAtMillis: Long,
)

/**
 * Local watch storage for cached nearby spots returned by the paired phone.
 */
interface WearSpotCache {
    fun read(): CachedSpotsEntry?
    fun write(spotsJson: String, updatedAtMillis: Long)
}

/**
 * Transport abstraction for sending Wearable Data Layer messages to the paired phone.
 */
interface WearPhoneTransport {
    /**
     * Sends `/query_nearby_spots` to connected phone node(s).
     * Returns `true` if at least one connected phone node was messaged.
     */
    suspend fun requestNearbySpots(): Boolean

    /**
     * Sends `/open_on_phone` with [spotId] to connected phone node(s).
     * Returns `true` if at least one connected phone node was messaged.
     */
    suspend fun openSpotOnPhone(spotId: Long): Boolean
}

/**
 * In-process relay connecting `WearDataListenerService` `/nearby_spots_response` deliveries
 * to any awaiting [WearPhoneBridge.getNearbySpots] coroutine.
 */
object WearNearbySpotsResponseBus {
    private val _responses = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val responses: Flow<String> = _responses.asSharedFlow()

    fun publish(spotsJson: String) {
        _responses.tryEmit(spotsJson)
    }
}

/**
 * SharedPreferences-backed [WearSpotCache] using `tagspotter_wear_prefs`.
 */
class SharedPrefsWearSpotCache(
    context: Context,
    private val json: Json = DefaultJson,
) : WearSpotCache {

    private val appContext = context.applicationContext

    override fun read(): CachedSpotsEntry? {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawJson = prefs.getString(KEY_CACHED_SPOTS_JSON, null) ?: return null
        val updatedAt = prefs.getLong(KEY_CACHED_SPOTS_UPDATED_AT, 0L)
        return try {
            val spots = json.decodeFromString<List<SpotDetails>>(rawJson)
            CachedSpotsEntry(spots = spots, updatedAtMillis = updatedAt)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse cached_spots_json", e)
            null
        }
    }

    override fun write(spotsJson: String, updatedAtMillis: Long) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putString(KEY_CACHED_SPOTS_JSON, spotsJson)
            putLong(KEY_CACHED_SPOTS_UPDATED_AT, updatedAtMillis)
        }
    }

    companion object {
        const val PREFS_NAME = "tagspotter_wear_prefs"
        const val KEY_CACHED_SPOTS_JSON = "cached_spots_json"
        const val KEY_CACHED_SPOTS_UPDATED_AT = "cached_spots_updated_at"
        private const val TAG = "SharedPrefsWearCache"
        private val DefaultJson = Json { ignoreUnknownKeys = true }
    }
}

/**
 * Play Services Wearable implementation of [WearPhoneTransport].
 */
class PlayServicesWearPhoneTransport(
    context: Context,
) : WearPhoneTransport {

    private val appContext = context.applicationContext

    override suspend fun requestNearbySpots(): Boolean = withContext(Dispatchers.IO) {
        val nodes = Tasks.await(Wearable.getNodeClient(appContext).connectedNodes)
        if (nodes.isEmpty()) {
            return@withContext false
        }
        val messageClient = Wearable.getMessageClient(appContext)
        for (node in nodes) {
            Tasks.await(messageClient.sendMessage(node.id, PATH_QUERY_NEARBY_SPOTS, null))
        }
        true
    }

    override suspend fun openSpotOnPhone(spotId: Long): Boolean = withContext(Dispatchers.IO) {
        val nodes = Tasks.await(Wearable.getNodeClient(appContext).connectedNodes)
        if (nodes.isEmpty()) {
            return@withContext false
        }
        val payload = spotId.toString().toByteArray(Charsets.UTF_8)
        val messageClient = Wearable.getMessageClient(appContext)
        for (node in nodes) {
            Tasks.await(messageClient.sendMessage(node.id, PATH_OPEN_ON_PHONE, payload))
        }
        true
    }

    companion object {
        const val PATH_QUERY_NEARBY_SPOTS = "/query_nearby_spots"
        const val PATH_OPEN_ON_PHONE = "/open_on_phone"
        const val PATH_NEARBY_SPOTS_RESPONSE = "/nearby_spots_response"
    }
}

/**
 * Cache-first bridge between Wear OS AppFunctions and the paired TagSpotter phone app.
 *
 * Avoids unnecessary phone wake-ups by serving cached spots when they are fresher than
 * [DEFAULT_TTL_MILLIS] (15 minutes). When stale or missing, requests fresh spots via
 * `/query_nearby_spots` and falls back to stale cache if the phone is unreachable or times out.
 */
class WearPhoneBridge(
    private val cache: WearSpotCache,
    private val transport: WearPhoneTransport,
    private val responseFlow: Flow<String> = WearNearbySpotsResponseBus.responses,
    private val clock: () -> Long = System::currentTimeMillis,
    private val json: Json = DefaultJson,
) {

    suspend fun getNearbySpots(
        ttlMillis: Long = DEFAULT_TTL_MILLIS,
        phoneTimeoutMillis: Long = DEFAULT_PHONE_TIMEOUT_MILLIS,
    ): WearNearbySpotsResult {
        val now = clock()
        val cached = cache.read()

        if (cached != null && cached.updatedAtMillis > 0L) {
            val ageMillis = now - cached.updatedAtMillis
            if (ageMillis in 0 until ttlMillis) {
                return WearNearbySpotsResult(
                    spots = cached.spots.map { it.toWearSpotSummary() },
                    fromCache = true,
                    isStale = false,
                    updatedAtEpochMillis = cached.updatedAtMillis,
                )
            }
        }

        val replyJson: String? = coroutineScope {
            val awaitingReply = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(phoneTimeoutMillis) {
                    responseFlow.first()
                }
            }
            val requestSent = try {
                transport.requestNearbySpots()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to send /query_nearby_spots to paired phone", e)
                false
            }
            if (!requestSent) {
                awaitingReply.cancel()
                null
            } else {
                awaitingReply.await()
            }
        }

        if (replyJson != null) {
            val freshSpots = try {
                json.decodeFromString<List<SpotDetails>>(replyJson)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse /nearby_spots_response payload", e)
                null
            }
            if (freshSpots != null) {
                val refreshedAt = clock()
                cache.write(replyJson, refreshedAt)
                return WearNearbySpotsResult(
                    spots = freshSpots.map { it.toWearSpotSummary() },
                    fromCache = false,
                    isStale = false,
                    updatedAtEpochMillis = refreshedAt,
                )
            }
        }

        if (cached != null) {
            return WearNearbySpotsResult(
                spots = cached.spots.map { it.toWearSpotSummary() },
                fromCache = true,
                isStale = true,
                updatedAtEpochMillis = cached.updatedAtMillis,
            )
        }

        throw AppFunctionElementNotFoundException(
            "No cached nearby spots on the watch and the paired phone did not respond in time. " +
                "Check that your watch is connected to your phone and open TagSpotter to refresh nearby spots."
        )
    }

    suspend fun openSpotOnPhone(spotId: Long): WearOpenOnPhoneResult {
        if (spotId <= 0L) {
            throw AppFunctionInvalidArgumentException("spotId must be a positive numeric spot ID.")
        }

        val sent = try {
            transport.openSpotOnPhone(spotId)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send /open_on_phone for spotId=$spotId", e)
            false
        }

        if (!sent) {
            throw AppFunctionElementNotFoundException(
                "No connected phone node is available to open spot $spotId. " +
                    "Make sure your watch is connected to your paired phone."
            )
        }

        return WearOpenOnPhoneResult(
            spotId = spotId,
            opened = true,
            message = "Sent request to open spot $spotId in TagSpotter on your paired phone.",
        )
    }

    companion object {
        const val DEFAULT_TTL_MILLIS = 15 * 60 * 1000L
        const val DEFAULT_PHONE_TIMEOUT_MILLIS = 6_000L
        private const val TAG = "WearPhoneBridge"
        private val DefaultJson = Json { ignoreUnknownKeys = true }

        fun create(context: Context): WearPhoneBridge = WearPhoneBridge(
            cache = SharedPrefsWearSpotCache(context),
            transport = PlayServicesWearPhoneTransport(context),
        )
    }
}
