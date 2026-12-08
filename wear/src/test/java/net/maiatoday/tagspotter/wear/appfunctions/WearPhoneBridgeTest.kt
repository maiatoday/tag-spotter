package net.maiatoday.tagspotter.wear.appfunctions

import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearPhoneBridgeTest {

    private class FakeWearSpotCache(
        var entry: CachedSpotsEntry? = null,
    ) : WearSpotCache {
        var writeCount: Int = 0
        var lastWrittenJson: String? = null
        var lastWrittenUpdatedAt: Long? = null

        override fun read(): CachedSpotsEntry? = entry

        override fun write(spotsJson: String, updatedAtMillis: Long) {
            writeCount++
            lastWrittenJson = spotsJson
            lastWrittenUpdatedAt = updatedAtMillis
            val decoded = Json.decodeFromString<List<SpotDetails>>(spotsJson)
            entry = CachedSpotsEntry(spots = decoded, updatedAtMillis = updatedAtMillis)
        }
    }

    private class FakeWearPhoneTransport(
        private val onRequestNearby: suspend () -> Boolean = { true },
        private val onOpenSpot: suspend (Long) -> Boolean = { true },
    ) : WearPhoneTransport {
        var nearbyRequestCount: Int = 0
        val openedSpotIds = mutableListOf<Long>()

        override suspend fun requestNearbySpots(): Boolean {
            nearbyRequestCount++
            return onRequestNearby()
        }

        override suspend fun openSpotOnPhone(spotId: Long): Boolean {
            openedSpotIds.add(spotId)
            return onOpenSpot(spotId)
        }
    }

    private fun sampleSpotDetails(
        id: Long = 42L,
        uuid: String = "spot-uuid-$id",
        description: String = "Neon Fox Mural",
        category: String = "graffiti",
        artists: List<String> = listOf("Maya"),
        tags: List<String> = listOf("mural", "fox"),
        isStarred: Boolean = true,
    ): SpotDetails = SpotDetails(
        spot = Spot(
            id = id,
            latitude = 52.5200,
            longitude = 13.4050,
            createdAt = 1_700_000_000_000L,
            description = description,
            tags = tags,
            category = category,
            status = "active",
            artists = artists,
            isStarred = isStarred,
            uuid = uuid,
        ),
        images = emptyList(),
        notes = emptyList(),
    )

    @Test
    fun freshCacheHitUnder15m_returnsCachedSpotsWithoutPhoneRpc() = runTest {
        val baseTime = 1_700_000_000_000L
        val fiveMinutesAgo = baseTime - (5 * 60 * 1000L)
        val cachedSpot = sampleSpotDetails(id = 1L, description = "Cached Mural")
        val cache = FakeWearSpotCache(
            entry = CachedSpotsEntry(spots = listOf(cachedSpot), updatedAtMillis = fiveMinutesAgo)
        )
        val transport = FakeWearPhoneTransport()
        val responses = MutableSharedFlow<String>(extraBufferCapacity = 4)

        val bridge = WearPhoneBridge(
            cache = cache,
            transport = transport,
            responseFlow = responses,
            clock = { baseTime },
        )

        val result = bridge.getNearbySpots()

        assertEquals("Fresh cache hit must not wake the phone", 0, transport.nearbyRequestCount)
        assertTrue(result.fromCache)
        assertFalse(result.isStale)
        assertEquals(fiveMinutesAgo, result.updatedAtEpochMillis)
        assertEquals(1, result.spots.size)
        assertEquals(1L, result.spots.first().spotId)
        assertEquals("Cached Mural", result.spots.first().description)
    }

    @Test
    fun staleCacheWithPhoneReply_returnsFreshSpotsAndUpdatesCache() = runTest {
        val baseTime = 1_700_000_000_000L
        val twentyMinutesAgo = baseTime - (20 * 60 * 1000L)
        val staleSpot = sampleSpotDetails(id = 1L, description = "Old Cached Mural")
        val freshSpot = sampleSpotDetails(id = 2L, description = "Fresh Phone Mural")
        val freshJson = Json.encodeToString(listOf(freshSpot))

        val cache = FakeWearSpotCache(
            entry = CachedSpotsEntry(spots = listOf(staleSpot), updatedAtMillis = twentyMinutesAgo)
        )
        val responses = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val transport = FakeWearPhoneTransport(
            onRequestNearby = {
                responses.tryEmit(freshJson)
                true
            }
        )

        val bridge = WearPhoneBridge(
            cache = cache,
            transport = transport,
            responseFlow = responses,
            clock = { baseTime },
        )

        val result = bridge.getNearbySpots()

        assertEquals(1, transport.nearbyRequestCount)
        assertFalse(result.fromCache)
        assertFalse(result.isStale)
        assertEquals(baseTime, result.updatedAtEpochMillis)
        assertEquals(1, result.spots.size)
        assertEquals(2L, result.spots.first().spotId)
        assertEquals("Fresh Phone Mural", result.spots.first().description)
        assertEquals(1, cache.writeCount)
        assertEquals(baseTime, cache.lastWrittenUpdatedAt)
    }

    @Test
    fun staleCacheWithPhoneTimeout_fallsBackToCachedSpots() = runTest {
        val baseTime = 1_700_000_000_000L
        val thirtyMinutesAgo = baseTime - (30 * 60 * 1000L)
        val staleSpot = sampleSpotDetails(id = 7L, description = "Stale Fallback Mural")

        val cache = FakeWearSpotCache(
            entry = CachedSpotsEntry(spots = listOf(staleSpot), updatedAtMillis = thirtyMinutesAgo)
        )
        val responses = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val transport = FakeWearPhoneTransport(onRequestNearby = { true })

        val bridge = WearPhoneBridge(
            cache = cache,
            transport = transport,
            responseFlow = responses,
            clock = { baseTime },
        )

        val result = bridge.getNearbySpots(phoneTimeoutMillis = 6_000L)

        assertEquals(1, transport.nearbyRequestCount)
        assertTrue(result.fromCache)
        assertTrue(result.isStale)
        assertEquals(thirtyMinutesAgo, result.updatedAtEpochMillis)
        assertEquals(1, result.spots.size)
        assertEquals(7L, result.spots.first().spotId)
    }

    @Test
    fun staleCacheWhenPhoneDisconnected_fallsBackImmediately() = runTest {
        val baseTime = 1_700_000_000_000L
        val twentyMinutesAgo = baseTime - (20 * 60 * 1000L)
        val staleSpot = sampleSpotDetails(id = 9L, description = "Disconnected Fallback")

        val cache = FakeWearSpotCache(
            entry = CachedSpotsEntry(spots = listOf(staleSpot), updatedAtMillis = twentyMinutesAgo)
        )
        val responses = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val transport = FakeWearPhoneTransport(onRequestNearby = { false })

        val bridge = WearPhoneBridge(
            cache = cache,
            transport = transport,
            responseFlow = responses,
            clock = { baseTime },
        )

        val result = bridge.getNearbySpots()

        assertEquals(1, transport.nearbyRequestCount)
        assertTrue(result.fromCache)
        assertTrue(result.isStale)
        assertEquals(9L, result.spots.first().spotId)
    }

    @Test
    fun emptyCacheWithPhoneTimeout_throwsAppFunctionElementNotFoundException() = runTest {
        val cache = FakeWearSpotCache(entry = null)
        val responses = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val transport = FakeWearPhoneTransport(onRequestNearby = { true })

        val bridge = WearPhoneBridge(
            cache = cache,
            transport = transport,
            responseFlow = responses,
            clock = { 1_700_000_000_000L },
        )

        try {
            bridge.getNearbySpots(phoneTimeoutMillis = 6_000L)
            fail("Expected AppFunctionElementNotFoundException")
        } catch (e: AppFunctionElementNotFoundException) {
            assertEquals(1, transport.nearbyRequestCount)
            assertTrue(e.errorMessage?.contains("No cached nearby spots") == true)
        }
    }

    @Test
    fun openSpotOnPhone_connectedPhone_sendsMessageAndReturnsSuccess() = runTest {
        val cache = FakeWearSpotCache()
        val transport = FakeWearPhoneTransport(onOpenSpot = { true })
        val bridge = WearPhoneBridge(cache = cache, transport = transport)

        val result = bridge.openSpotOnPhone(spotId = 42L)

        assertEquals(listOf(42L), transport.openedSpotIds)
        assertEquals(42L, result.spotId)
        assertTrue(result.opened)
        assertTrue(result.message.contains("42"))
    }

    @Test
    fun openSpotOnPhone_disconnectedPhone_throwsAppFunctionElementNotFoundException() = runTest {
        val cache = FakeWearSpotCache()
        val transport = FakeWearPhoneTransport(onOpenSpot = { false })
        val bridge = WearPhoneBridge(cache = cache, transport = transport)

        try {
            bridge.openSpotOnPhone(spotId = 42L)
            fail("Expected AppFunctionElementNotFoundException")
        } catch (e: AppFunctionElementNotFoundException) {
            assertEquals(listOf(42L), transport.openedSpotIds)
            assertTrue(e.errorMessage?.contains("No connected phone") == true)
        }
    }

    @Test
    fun openSpotOnPhone_nonPositiveSpotId_throwsAppFunctionInvalidArgumentException() = runTest {
        val cache = FakeWearSpotCache()
        val transport = FakeWearPhoneTransport(onOpenSpot = { true })
        val bridge = WearPhoneBridge(cache = cache, transport = transport)

        try {
            bridge.openSpotOnPhone(spotId = 0L)
            fail("Expected AppFunctionInvalidArgumentException")
        } catch (_: AppFunctionInvalidArgumentException) {
            assertTrue(transport.openedSpotIds.isEmpty())
        }
    }

    @Test
    fun sharedPrefsWearSpotCache_persistsSpotsAndTimestamp() {
        val context = RuntimeEnvironment.getApplication()
        val cache = SharedPrefsWearSpotCache(context)
        val spot = sampleSpotDetails(id = 101L, description = "Prefs Mural")
        val json = Json.encodeToString(listOf(spot))
        val timestamp = 1_700_123_456_789L

        cache.write(json, timestamp)
        val readBack = cache.read()

        assertTrue(readBack != null)
        assertEquals(timestamp, readBack!!.updatedAtMillis)
        assertEquals(1, readBack.spots.size)
        assertEquals(101L, readBack.spots.first().spot.id)
        assertEquals("Prefs Mural", readBack.spots.first().spot.description)
    }
}
