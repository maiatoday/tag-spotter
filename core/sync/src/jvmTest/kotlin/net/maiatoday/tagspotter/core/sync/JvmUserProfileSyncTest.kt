package net.maiatoday.tagspotter.core.sync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.maiatoday.tagspotter.core.database.FakeSpotRepository
import net.maiatoday.tagspotter.core.settings.FakeSettingsRepository
import net.maiatoday.tagspotter.core.settings.SecureStorage
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class ProfileTestSecureStorage : SecureStorage {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String, defaultValue: String): String = map[key] ?: defaultValue
    override fun putString(key: String, value: String) {
        map[key] = value
    }
}

class JvmUserProfileSyncTest {

    @Test
    fun syncUserProfileRestoresFromFirestoreAndSaveUsesUpdateMaskForNonBlankFields(): Unit = runBlocking {
        var getCalled = false
        var patchPathAndQuery: String? = null
        var patchBody: String? = null

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val fullUri = exchange.requestURI.toString()
            when (exchange.requestMethod) {
                "GET" -> {
                    getCalled = true
                    val body = """
                        {
                          "name": "projects/test/databases/(default)/documents/users/user-42/profile/settings",
                          "fields": {
                            "photographerName": { "stringValue": "Maia" },
                            "homeCity": { "stringValue": "Cape Town" }
                          }
                        }
                    """.trimIndent().toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                "PATCH" -> {
                    patchPathAndQuery = fullUri
                    patchBody = exchange.requestBody.bufferedReader().readText()
                    val body = """{"name":"ok"}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
        }
        server.start()
        try {
            val origin = "http://127.0.0.1:${server.address.port}"
            val settingsRepo = FakeSettingsRepository(initialName = "", initialHomeCity = "Berlin")
            val manager = JvmSyncManager(
                repository = FakeSpotRepository(),
                client = JvmFirebaseClient(ProfileTestSecureStorage()),
                firestoreOrigin = origin,
                settingsRepository = settingsRepo
            )

            // 1. Sync restores non-blank remote values locally and does not push back
            manager.syncUserProfile("user-42")
            assertTrue(getCalled)
            assertEquals("Maia", settingsRepo.photographerName.first())
            assertEquals("Cape Town", settingsRepo.homeCity.first())
            assertNull(patchPathAndQuery)

            // 2. Saving with blank photographerName only patches homeCity (does not overwrite remote name)
            manager.saveUserProfile("user-42", UserProfileSettings(photographerName = "", homeCity = "Tokyo"))
            val recordedPatchUri = requireNotNull(patchPathAndQuery)
            val recordedPatchBody = requireNotNull(patchBody)
            assertTrue(recordedPatchUri.contains("/users/user-42/profile/settings"))
            assertTrue(recordedPatchUri.contains("updateMask.fieldPaths=homeCity"))
            assertFalse(recordedPatchUri.contains("photographerName"))
            assertTrue(recordedPatchBody.contains("Tokyo"))
            assertFalse(recordedPatchBody.contains("photographerName"))

            // 3. Saving completely blank profile makes no HTTP request
            patchPathAndQuery = null
            manager.saveUserProfile("user-42", UserProfileSettings(photographerName = " ", homeCity = ""))
            assertNull(patchPathAndQuery)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun syncUserProfileSeedsFirestoreWhenRemoteDocReturns404(): Unit = runBlocking {
        var patchBody: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            when (exchange.requestMethod) {
                "GET" -> exchange.sendResponseHeaders(404, -1)
                "PATCH" -> {
                    patchBody = exchange.requestBody.bufferedReader().readText()
                    val body = """{"name":"ok"}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
        }
        server.start()
        try {
            val origin = "http://127.0.0.1:${server.address.port}"
            val settingsRepo = FakeSettingsRepository(initialName = "Maia", initialHomeCity = "Milan")
            val manager = JvmSyncManager(
                repository = FakeSpotRepository(),
                client = JvmFirebaseClient(ProfileTestSecureStorage()),
                firestoreOrigin = origin,
                settingsRepository = settingsRepo
            )

            manager.syncUserProfile("user-99")
            assertEquals("Maia", settingsRepo.photographerName.first())
            assertEquals("Milan", settingsRepo.homeCity.first())
            val recordedPatchBody = requireNotNull(patchBody)
            assertTrue(recordedPatchBody.contains("Maia"))
            assertTrue(recordedPatchBody.contains("Milan"))
        } finally {
            server.stop(0)
        }
    }
}
