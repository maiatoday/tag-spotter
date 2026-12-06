package net.maiatoday.tagspotter.core.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RoomChatRepositoryTest {

    private lateinit var db: TagAlongDatabase
    private lateinit var repository: RoomChatRepository

    @BeforeTest
    fun createDb() {
        db = Room.inMemoryDatabaseBuilder<TagAlongDatabase>()
            .setDriver(BundledSQLiteDriver())
            .build()
        repository = RoomChatRepository(db.chatDao())
    }

    @AfterTest
    fun closeDb() {
        db.close()
    }

    @Test
    fun updatingExistingSessionPreservesExistingMessages() = runTest {
        val sessionId = "session-1"
        val initialSession = ChatSession(
            sessionId = sessionId,
            title = "New Chat",
            createdAt = 1000L,
            lastActiveAt = 1000L
        )
        repository.createOrUpdateSession(initialSession)

        repository.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                sender = "agent",
                text = "Welcome!",
                timestamp = 1000L
            )
        )
        repository.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                sender = "user",
                text = "Show me murals nearby",
                timestamp = 2000L
            )
        )

        // Updating title and lastActiveAt must not trigger ON DELETE CASCADE on chat_messages
        repository.createOrUpdateSession(
            initialSession.copy(
                title = "Nearby Murals",
                lastActiveAt = 2000L
            )
        )

        repository.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                sender = "agent",
                text = "Here are 3 murals near you.",
                timestamp = 3000L
            )
        )

        // Renaming or touching lastActiveAt again must keep all prior messages
        repository.createOrUpdateSession(
            initialSession.copy(
                title = "Berlin Murals",
                lastActiveAt = 4000L
            )
        )

        val messages = repository.getMessagesListForSession(sessionId)
        assertEquals(
            listOf("Welcome!", "Show me murals nearby", "Here are 3 murals near you."),
            messages.map { it.text }
        )
        assertEquals("Berlin Murals", repository.getSessionById(sessionId)?.title)
        assertEquals(4000L, repository.getSessionById(sessionId)?.lastActiveAt)
    }

    @Test
    fun deletingSessionCascadesMessages() = runTest {
        val sessionId = "session-delete"
        repository.createOrUpdateSession(
            ChatSession(
                sessionId = sessionId,
                title = "Temporary Chat",
                createdAt = 1000L,
                lastActiveAt = 1000L
            )
        )
        repository.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                sender = "user",
                text = "Hello",
                timestamp = 1001L
            )
        )

        repository.deleteSession(sessionId)

        assertEquals(emptyList(), repository.getMessagesListForSession(sessionId))
    }
}
